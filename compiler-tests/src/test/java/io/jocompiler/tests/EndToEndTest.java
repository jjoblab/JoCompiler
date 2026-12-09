package io.jocompiler.tests;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.CompilerOptions;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.source.SourceManager;
import io.jocompiler.api.source.SourceSnapshot;
import io.jocompiler.cli.JoCompiler;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end pipeline tests: source → class file → JVM execution.
 *
 * <p>Generated classes are executed with verification enabled
 * ({@code -Xverify:all}) and their output compared with expectations.</p>
 */
public class EndToEndTest {

    private Path compile(String name, String source) throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual(name + ".java", source);
        Path outputDir = Files.createTempDirectory("jocompiler-test");
        CompilationRequest request = CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(outputDir)
                .options(CompilerOptions.builder().sourceVersion(17).targetVersion(17).build())
                .build();
        CompilationResult result = compiler.compile(request);
        assertTrue("compilation should succeed, diagnostics: " + result.diagnostics(),
                result.success());
        assertEquals(name + ".class", outputDir.resolve(name + ".class").getFileName().toString(),
                result.generatedClassFiles().get(0).getFileName().toString());
        return outputDir;
}

    private String runJava(Path classDir, String mainClass) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(
                System.getProperty("java.home") + "/bin/java",
                "-Xverify:all",
                "-cp", classDir.toAbsolutePath().toString(),
                mainClass);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        process.getInputStream().transferTo(output);
        int code = process.waitFor();
        if (code != 0) {
            output.write("\n[exit code ".getBytes());
            output.write(String.valueOf(code).getBytes());
            output.write("]".getBytes());
        }
        return output.toString();
    }

    @Test
    public void helloWorldCompilesAndRuns() throws Exception {
        Path dir = compile("HelloWorld", """
                public class HelloWorld {
                    public static void main(String[] args) {
                        System.out.println("Hello JoCompiler!");
                    }
                }
                """);
        String output = runJava(dir, "HelloWorld");
        assertEquals("Hello JoCompiler!\n", output);
    }

    @Test
    public void verifierAcceptsGeneratedClass() throws Exception {
        // -Xverify:all already forces bytecode verification; this test makes
        // it explicit as an acceptance criterion.
        Path dir = compile("VerifyMe", """
                public class VerifyMe {
                    public static void main(String[] args) {
                        System.out.println("verified");
                    }
                }
                """);
        String output = runJava(dir, "VerifyMe");
        assertTrue(output.contains("verified"));
        assertFalse(output.contains("VerifyError"));
    }

    @Test
    public void packageNameBecomesDirectory() throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Packed.java", """
                package pkg;
                public class Packed {
                    public static void main(String[] args) {
                        System.out.println("in package");
                    }
                }
                """);
        Path dir = Files.createTempDirectory("jocompiler-test");
        CompilationResult result = compiler.compile(CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(dir)
                .build());
        assertTrue(result.success());
        assertTrue(Files.isRegularFile(dir.resolve("pkg/Packed.class")));
        assertEquals("in package\n", runJava(dir, "pkg.Packed"));
    }

    @Test
    public void stringConcatenation() throws Exception {
        Path dir = compile("Concat", """
                public class Concat {
                    public static void main(String[] args) {
                        System.out.println("Hello " + "Jo" + "Compiler" + "!");
                    }
                }
                """);
        assertEquals("Hello JoCompiler!\n", runJava(dir, "Concat"));
    }

    @Test
    public void syntaxErrorIsReported() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Broken.java",
                "public class Broken { void m() { int = ; } }");
        CompilationRequest request = CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jocompiler-test"))
                .build();
        CompilationResult result = compiler.compile(request);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.severity() == io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR
                        && d.category() == io.jocompiler.api.diagnostics.DiagnosticCategory.SYNTAX));
    }

    @Test
    public void semanticErrorIsReported() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Unknown.java",
                "public class Unknown { void m() { System.notAField.println(\"x\"); } }");
        CompilationRequest request = CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jocompiler-test"))
                .build();
        CompilationResult result = compiler.compile(request);
        assertFalse(result.success());
        List<Diagnostic> errors = result.diagnostics();
        assertTrue(errors.stream().anyMatch(d -> d.message().contains("notAField")));
    }

    @Test
    public void unsupportedConstructIsExplicit() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        // annotations remain unsupported with an explicit diagnostic
        SourceSnapshot snapshot = sources.virtual("Ann.java",
                "public @interface Ann { }");
        CompilationRequest request = CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jocompiler-test"))
                .build();
        CompilationResult result = compiler.compile(request);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.message().contains("not supported")));
    }

    @Test
    public void interfaceNowCompiles() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        // interfaces are supported since M6: this must compile cleanly
        SourceSnapshot snapshot = sources.virtual("Iface.java",
                "public interface Iface { void m(); }");
        CompilationRequest request = CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jocompiler-test"))
                .build();
        CompilationResult result = compiler.compile(request);
        assertTrue("interface should compile: " + result.diagnostics(), result.success());
    }

    @Test
    public void analyzeOnlyProducesDiagnostics() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("An.java", "public class An { }");
        List<Diagnostic> diagnostics = compiler.analyze(CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jocompiler-test"))
                .build());
        assertEquals(0, diagnostics.size());
    }
}
