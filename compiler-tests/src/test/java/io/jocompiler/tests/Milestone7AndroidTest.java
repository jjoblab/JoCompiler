package io.jocompiler.tests;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.source.SourceManager;
import io.jocompiler.cli.JoCompiler;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * M7 tests: Android target emits ART-compatible bytecode (class-file
 * versions mapped from min-api) — verified through the public API and
 * through the CLI flag path.
 */
public class Milestone7AndroidTest {

    /** Compiles with a given target version and reads back the major version. */
    private int compileAndReadMajor(String source, int targetVersion) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        Path outputDir = Files.createTempDirectory("jo-m7");
        CompilationResult result = compiler.compile(CompilationRequest.builder()
                .addSource(sources.virtual("Hello.java", source))
                .outputDirectory(outputDir)
                .options(io.jocompiler.api.CompilerOptions.builder()
                        .sourceVersion(17)
                        .targetVersion(targetVersion)
                        .debugInfo(true)
                        .build())
                .build());
        assertTrue("compilation failed: " + result.diagnostics(), result.success());
        Path classFile = outputDir.resolve("Hello.class");
        byte[] bytes = Files.readAllBytes(classFile);
        // magic(4) minor(2) major(2)
        return ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
    }

    @Test
    public void classFileVersion8() throws Exception {
        // min-api below 26 -> class file version 52 (Java 8) for ART
        assertEquals(52, compileAndReadMajor("""
                public class Hello {
                    public static void main(String[] args) {
                        System.out.println("hi");
                    }
                }
                """, 8));
    }

    @Test
    public void classFileVersion17() throws Exception {
        // JVM default stays 61 (Java 17)
        assertEquals(61, compileAndReadMajor("""
                public class Hello {
                    public static void main(String[] args) {
                        System.out.println("hi");
                    }
                }
                """, 17));
    }

    /** Runs the CLI main and captures its output. */
    private String runCli(String... cliArgs) throws Exception {
        String cp = System.getProperty("java.class.path");
        java.util.List<String> command = new java.util.ArrayList<>();
        command.add(System.getProperty("java.home") + "/bin/java");
        command.add("-cp");
        command.add(joCliClasspath());
        command.add("io.jocompiler.cli.Main");
        command.addAll(List.of(cliArgs));
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        process.getInputStream().transferTo(output);
        process.waitFor();
        return output.toString();
    }

    /** Classpath of the compiled modules, absolute from the project root. */
    private String joCliClasspath() {
        Path cwd = Path.of(System.getProperty("user.dir"));
        // tests run inside a module dir: resolve the project root upwards
        Path root = cwd;
        while (!Files.isDirectory(root.resolve("compiler-api"))
                && root.getParent() != null) {
            root = root.getParent();
        }
        StringBuilder sb = new StringBuilder();
        for (String module : List.of("compiler-api", "compiler-frontend", "compiler-classpath",
                "compiler-semantic", "compiler-backend", "compiler-cli")) {
            if (sb.length() > 0) {
                sb.append(":");
            }
            sb.append(root.resolve(module).resolve("build/classes/java/main")
                    .toAbsolutePath().toString());
        }
        return sb.toString();
    }

    @Test
    public void androidTargetEmitsBytecode8() throws Exception {
        Path out = Files.createTempDirectory("jo-m7-cli");
        String output = runCli("-d", out.toAbsolutePath().toString(),
                "--target", "android", "--min-api", "24", helloSourcesDir());
        assertTrue(output.contains("bytecode 8 for min-api 24"));
        byte[] bytes = Files.readAllBytes(out.resolve("HelloCli.class"));
        int major = ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
        assertEquals(52, major);
    }

    @Test
    public void androidTargetEmitsBytecode11() throws Exception {
        Path out = Files.createTempDirectory("jo-m7-cli");
        String output = runCli("-d", out.toAbsolutePath().toString(),
                "--target", "android", "--min-api", "26", helloSourcesDir());
        assertTrue(output.contains("bytecode 11 for min-api 26"));
        byte[] bytes = Files.readAllBytes(out.resolve("HelloCli.class"));
        int major = ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
        assertEquals(55, major);
    }

    @Test
    public void androidD8GuidanceWhenAbsent() throws Exception {
        Path out = Files.createTempDirectory("jo-m7-cli");
        String output = runCli("-d", out.toAbsolutePath().toString(),
                "--target", "android", "--min-api", "24", helloSourcesDir());
        // no d8 in this sandbox: the exact command must be printed
        assertTrue(output.contains("d8 --min-api 24"));
    }

    /** A directory with one HelloCli.java source. */
    private String helloSourcesDir() throws IOException {
        Path dir = Files.createTempDirectory("jo-m7-src");
        Files.write(dir.resolve("HelloCli.java"), """
                public class HelloCli {
                    public static void main(String[] args) {
                        System.out.println("android ready");
                    }
                }
                """.getBytes());
        return dir.toAbsolutePath().toString();
    }
}
