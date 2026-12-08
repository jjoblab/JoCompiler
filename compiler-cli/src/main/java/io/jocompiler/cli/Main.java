package io.jocompiler.cli;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.CompilerOptions;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticFormatter;

import java.nio.file.Path;
import java.util.List;

/**
 * Command-line entry point.
 *
 * <pre>
 * joc [-d outputDir] [--release 8|11|17] sources...
 * </pre>
 */
public final class Main {

    public static void main(String[] args) {
        if (args.length == 0) {
            usage();
            return;
        }
        Path output = Path.of(".");
        int target = 17;
        int firstSource = 0;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "-d" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: -d requires a directory");
                        System.exit(2);
                    }
                    output = Path.of(args[++i]);
                }
                case "--release" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: --release requires 8, 11 or 17");
                        System.exit(2);
                    }
                    target = Integer.parseInt(args[++i]);
                }
                case "-h", "--help" -> {
                    usage();
                    System.exit(0);
                }
                default -> {
                    firstSource = i;
                    i = args.length; // stop option parsing
                }
            }
        }

        JavaCompiler compiler = JoCompiler.create();
        CompilerOptions options = CompilerOptions.builder()
                .sourceVersion(17)
                .targetVersion(target)
                .debugInfo(true)
                .build();
        CompilationRequest request = CompilationRequest.builder()
                .sourceDirectory(Path.of(args[firstSource]))
                .outputDirectory(output)
                .options(options)
                .build();

        CompilationResult result = compiler.compile(request);
        for (Diagnostic d : result.diagnostics()) {
            System.err.println(DiagnosticFormatter.format(d));
        }
        if (result.success()) {
            System.out.println("Compiled " + result.generatedClassFiles().size()
                    + " class file(s) in " + result.durationMillis() + " ms");
            System.exit(0);
        } else {
            List<Diagnostic> errors = result.diagnostics().stream()
                    .filter(d -> d.severity() == io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR)
                    .toList();
            System.out.println("Compilation failed with " + errors.size() + " error(s)");
            System.exit(1);
        }
    }

    private static void usage() {
        System.out.println("joc — JoCompiler command line");
        System.out.println();
        System.out.println("Usage: joc [-d OUTPUT_DIR] [--release 8|11|17] SOURCE_DIR");
        System.out.println();
        System.out.println("Compiles the Java sources under SOURCE_DIR with JoCompiler");
        System.out.println("(independent compiler: custom lexer, parser, semantic engine");
        System.out.println("and bytecode writer). Output class files land in OUTPUT_DIR.");
    }
}
