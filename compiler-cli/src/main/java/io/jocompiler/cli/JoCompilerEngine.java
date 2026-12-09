package io.jocompiler.cli;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.CompilerOptions;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.TargetPlatform;
import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticFormatter;
import io.jocompiler.api.source.SourceManager;
import io.jocompiler.api.source.SourceSnapshot;
import io.jocompiler.classpath.ClasspathManager;
import io.jocompiler.classpath.JdkClasspathEntry;
import io.jocompiler.frontend.lexer.Lexer;
import io.jocompiler.frontend.lexer.Token;
import io.jocompiler.frontend.parser.Parser;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.semantic.Attribution;
import io.jocompiler.semantic.SemanticAnalyzer;
import io.jocompiler.backend.jvm.JvmBytecodeGenerator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Assembly of the full pipeline: the concrete {@link JavaCompiler}.
 *
 * <p>Compiles every source of a request through lexing, parsing,
 * attribution and bytecode generation, then writes the class files under
 * the output directory. One instance serves several requests; the
 * classpath engine is rebuilt per compilation (caches arrive with
 * incremental compilation, after v1).</p>
 */
public final class JoCompilerEngine implements JavaCompiler {

    private volatile boolean cancelled;

    @Override
    public CompilationResult compile(CompilationRequest request) {
        cancelled = false;
        long start = System.nanoTime();
        io.jocompiler.api.diagnostics.DiagnosticReporter reporter =
                new io.jocompiler.api.diagnostics.DiagnosticReporter();

        Map<String, byte[]> classes = new LinkedHashMap<>();
        List<Path> writtenFiles = new ArrayList<>();
        ClasspathManager classpath = new ClasspathManager();
        io.jocompiler.classpath.InMemoryClasspathEntry inMemory =
                new io.jocompiler.classpath.InMemoryClasspathEntry();
        try {
            try {
                classpath.addEntry(new JdkClasspathEntry());
                for (Path entry : request.classpathEntries()) {
                    classpath.addEntry(new io.jocompiler.classpath.DirectoryClasspathEntry(entry));
                }
                classpath.addEntry(inMemory);
            } catch (IOException e) {
                reporter.report(Diagnostic.of(io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR,
                        io.jocompiler.api.diagnostics.DiagnosticCategory.CLASSPATH,
                        io.jocompiler.api.diagnostics.DiagnosticCode.CP_READ_ERROR,
                        "cannot open classpath: " + e.getMessage(), null));
                return new CompilationResult(false, reporter.all(), writtenFiles, classes,
                        (System.nanoTime() - start) / 1_000_000);
            }

            SourceManager sources = new SourceManager();
            List<SourceSnapshot> snapshots = new ArrayList<>();
            try {
                for (Path dir : request.sourceDirectories()) {
                    sources.addSourceRoot(dir);
                    for (Path file : sources.listJavaFiles(dir)) {
                        snapshots.add(sources.load(file));
                    }
                }
            } catch (IOException e) {
                reporter.report(Diagnostic.of(io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR,
                        io.jocompiler.api.diagnostics.DiagnosticCategory.IO,
                        io.jocompiler.api.diagnostics.DiagnosticCode.IO_ERROR,
                        "cannot read sources: " + e.getMessage(), null));
                return new CompilationResult(false, reporter.all(), writtenFiles, classes,
                        (System.nanoTime() - start) / 1_000_000);
            }
            snapshots.addAll(request.explicitSources());

            if (snapshots.isEmpty()) {
                reporter.report(Diagnostic.of(io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR,
                        io.jocompiler.api.diagnostics.DiagnosticCategory.IO,
                        io.jocompiler.api.diagnostics.DiagnosticCode.IO_ERROR,
                        "no source files found", null));
                return new CompilationResult(false, reporter.all(), writtenFiles, classes,
                        (System.nanoTime() - start) / 1_000_000);
            }

            java.util.List<SourceSnapshot> deferred = new java.util.ArrayList<>();
            for (SourceSnapshot snapshot : snapshots) {
                if (cancelled) {
                    break;
                }
                String internalName = null;
                byte[] bytes = null;
                // ---- frontend
                Lexer lexer = new Lexer(snapshot.content(), snapshot.lineMap(), reporter);
                List<Token> tokens = lexer.tokenize();
                Parser parser = new Parser(tokens, snapshot.lineMap(), reporter);
                CompilationUnit unit = parser.parseCompilationUnit();
                if (unit.type() == null) {
                    continue; // syntax errors already reported
                }
                internalName = (unit.packageName().isEmpty() ? "" : unit.packageName().replace('.', '/') + "/")
                        + unit.type().name();

                // ---- semantics
                Attribution attribution = new Attribution();
                SemanticAnalyzer analyzer = new SemanticAnalyzer(classpath, reporter, internalName);
                int errorsBefore = reporter.all().size();
                boolean ok = analyzer.analyze(unit, attribution);
                if (!ok) {
                    // unresolved symbols may refer to units later in this
                    // batch: defer and retry once after the first pass
                    reporter.truncate(errorsBefore);
                    deferred.add(snapshot);
                    continue;
                }

                // ---- bytecode generation
                JvmBytecodeGenerator generator = new JvmBytecodeGenerator(attribution, reporter,
                        request.options().targetVersion());
                String fileName = Path.of(snapshot.file().id().path()).getFileName().toString();
                bytes = generator.generate(unit, fileName);
                if (bytes == null) {
                    continue;
                }
                // make this class available to the units compiled afterwards
                inMemory.register(internalName, bytes);

                // ---- output
                try {
                    String relative = SourceManager.classFilePath(unit.packageName(), unit.type().name());
                    Path target = request.outputDirectory().resolve(relative);
                    Files.createDirectories(target.getParent());
                    Files.write(target, bytes);
                    writtenFiles.add(target);
                    classes.put(internalName, bytes);
                } catch (IOException e) {
                    reporter.report(Diagnostic.of(io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR,
                            io.jocompiler.api.diagnostics.DiagnosticCategory.IO,
                            io.jocompiler.api.diagnostics.DiagnosticCode.IO_ERROR,
                            "cannot write class file: " + e.getMessage(), null));
                }
            }

            // second pass: units deferred for unresolved symbols are retried
            // now that every other class of the batch is registered
            for (SourceSnapshot snapshot : deferred) {
                String internalName = null;
                byte[] bytes = null;
                Lexer lexer = new Lexer(snapshot.content(), snapshot.lineMap(), reporter);
                List<Token> tokens = lexer.tokenize();
                Parser parser = new Parser(tokens, snapshot.lineMap(), reporter);
                CompilationUnit unit = parser.parseCompilationUnit();
                if (unit.type() == null) {
                    continue;
                }
                internalName = (unit.packageName().isEmpty() ? "" : unit.packageName().replace('.', '/') + "/")
                        + unit.type().name();
                Attribution attribution = new Attribution();
                SemanticAnalyzer analyzer = new SemanticAnalyzer(classpath, reporter, internalName);
                if (!analyzer.analyze(unit, attribution)) {
                    continue;
                }
                JvmBytecodeGenerator generator = new JvmBytecodeGenerator(attribution, reporter,
                        request.options().targetVersion());
                String fileName = Path.of(snapshot.file().id().path()).getFileName().toString();
                bytes = generator.generate(unit, fileName);
                if (bytes == null) {
                    continue;
                }
                inMemory.register(internalName, bytes);
                try {
                    String relative = SourceManager.classFilePath(unit.packageName(), unit.type().name());
                    Path target = request.outputDirectory().resolve(relative);
                    Files.createDirectories(target.getParent());
                    Files.write(target, bytes);
                    writtenFiles.add(target);
                    classes.put(internalName, bytes);
                } catch (IOException writeFailure) {
                    reporter.report(Diagnostic.of(io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR,
                            io.jocompiler.api.diagnostics.DiagnosticCategory.IO,
                            io.jocompiler.api.diagnostics.DiagnosticCode.IO_ERROR,
                            "cannot write " + internalName + ": " + writeFailure.getMessage(), null));
                }
            }
        } finally {
            classpath.close();
        }

        boolean success = !reporter.hasErrors() && !cancelled;
        return new CompilationResult(success, reporter.all(), writtenFiles, classes,
                (System.nanoTime() - start) / 1_000_000);
    }

    @Override
    public List<Diagnostic> analyze(CompilationRequest request) {
        // analysis-only run: same pipeline, no code emission
        io.jocompiler.api.diagnostics.DiagnosticReporter reporter =
                new io.jocompiler.api.diagnostics.DiagnosticReporter();
        ClasspathManager classpath = new ClasspathManager();
        try {
            classpath.addEntry(new JdkClasspathEntry());
            SourceManager sources = new SourceManager();
            List<SourceSnapshot> snapshots = new ArrayList<>();
            for (Path dir : request.sourceDirectories()) {
                for (Path file : sources.listJavaFiles(dir)) {
                    snapshots.add(sources.load(file));
                }
            }
            snapshots.addAll(request.explicitSources());
            for (SourceSnapshot snapshot : snapshots) {
                Lexer lexer = new Lexer(snapshot.content(), snapshot.lineMap(), reporter);
                List<Token> tokens = lexer.tokenize();
                Parser parser = new Parser(tokens, snapshot.lineMap(), reporter);
                CompilationUnit unit = parser.parseCompilationUnit();
                if (unit.type() == null) {
                    continue;
                }
                String internalName = snapshot.file().id().path();
                SemanticAnalyzer analyzer = new SemanticAnalyzer(classpath, reporter, internalName);
                analyzer.analyze(unit, new Attribution());
            }
        } catch (IOException e) {
            reporter.report(Diagnostic.of(io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR,
                    io.jocompiler.api.diagnostics.DiagnosticCategory.IO,
                    io.jocompiler.api.diagnostics.DiagnosticCode.IO_ERROR,
                    "analysis failed: " + e.getMessage(), null));
        } finally {
            classpath.close();
        }
        return reporter.all();
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    @Override
    public void clearCache() {
        // caches arrive with incremental compilation (after v1)
    }

    @Override
    public void close() {
    }
}
