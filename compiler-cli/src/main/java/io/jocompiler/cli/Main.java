package io.jocompiler.cli;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.CompilerOptions;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticFormatter;

import io.jocompiler.api.source.SourceManager;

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
        boolean verbose = false;
        java.util.List<Path> sourcePaths = new java.util.ArrayList<>();
        java.util.List<Path> classpathExtra = new java.util.ArrayList<>();
        boolean androidTarget = false;
        int minApi = 24;
        Path androidJar = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "-d" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: -d requires a directory");
                        System.exit(2);
                    }
                    output = Path.of(args[++i]);
                }
                case "-cp", "--classpath" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: -cp requires a path list");
                        System.exit(2);
                    }
                    for (String entry : args[++i].split(":")) {
                        if (!entry.isBlank()) {
                            classpathExtra.add(Path.of(entry));
                        }
                    }
                }
                case "-v", "--verbose" -> verbose = true;
                case "--release" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: --release requires 8, 11 or 17");
                        System.exit(2);
                    }
                    target = Integer.parseInt(args[++i]);
                }
                case "--target" -> {
                    if (i + 1 >= args.length || !"android".equals(args[i + 1])) {
                        System.err.println("error: --target expects 'android'");
                        System.exit(2);
                    }
                    androidTarget = true;
                    i++;
                }
                case "--min-api" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: --min-api requires a number");
                        System.exit(2);
                    }
                    minApi = Integer.parseInt(args[++i]);
                }
                case "--android-jar" -> {
                    if (i + 1 >= args.length) {
                        System.err.println("error: --android-jar requires a path");
                        System.exit(2);
                    }
                    androidJar = Path.of(args[++i]);
                    i++;
                }
                case "-h", "--help" -> {
                    usage();
                    System.exit(0);
                }
                default -> {
                    sourcePaths.add(Path.of(args[i]));
                }
            }
        }
        if (sourcePaths.isEmpty()) {
            System.err.println("error: no source files or directories given");
            System.exit(2);
        }
        if (verbose) {
            System.out.println("joc: sources=" + sourcePaths + " output=" + output
                    + " release=" + (androidTarget ? "android min-api " + minApi : target)
                    + (classpathExtra.isEmpty() ? "" : " classpath=" + classpathExtra));
        }

        JavaCompiler compiler = JoCompiler.create();
        int effectiveTarget = target;
        if (androidTarget) {
            // ART/D8 class-file version caps: minSdk 24..35 maps to
            // class-file versions 52 (8) .. 55 (11) — we emit 8 for <26,
            // else 11; d8 desugars the rest
            effectiveTarget = minApi < 26 ? 8 : 11;
        }
        CompilerOptions options = CompilerOptions.builder()
                .sourceVersion(17)
                .targetVersion(effectiveTarget)
                .debugInfo(true)
                .build();
        CompilationRequest.Builder requestBuilder = CompilationRequest.builder()
                .outputDirectory(output)
                .options(options);
        // source roots: directories are walked; single files compile alone
        for (Path sourcePath : sourcePaths) {
            if (java.nio.file.Files.isDirectory(sourcePath)) {
                requestBuilder.sourceDirectory(sourcePath);
            } else if (sourcePath.toString().endsWith(".java")) {
                try {
                    SourceManager sources = new SourceManager();
                    requestBuilder.addSource(sources.load(sourcePath));
                } catch (java.io.IOException e) {
                    System.err.println("error: cannot read " + sourcePath + ": " + e.getMessage());
                    System.exit(2);
                }
            }
        }
        for (Path entry : classpathExtra) {
            requestBuilder.addClasspath(entry);
        }
        if (androidJar != null) {
            requestBuilder.addClasspath(androidJar);
        }
        CompilationRequest request = requestBuilder.build();

        CompilationResult result = compiler.compile(request);
        for (Diagnostic d : result.diagnostics()) {
            System.err.println(DiagnosticFormatter.format(d));
        }
        if (result.success()) {
            System.out.println("Compiled " + result.generatedClassFiles().size()
                    + " class file(s) in " + result.durationMillis() + " ms");
            if (androidTarget) {
                runD8(output, minApi);
            }
            System.exit(0);
        } else {
            List<Diagnostic> errors = result.diagnostics().stream()
                    .filter(d -> d.severity() == io.jocompiler.api.diagnostics.DiagnosticSeverity.ERROR)
                    .toList();
            System.out.println("Compilation failed with " + errors.size() + " error(s)");
            System.exit(1);
        }
    }

    /**
     * Android post-processing: dex the generated classes with d8 when the
     * build-tools are available; otherwise print the exact command to run.
     */
    private static void runD8(Path classesDir, int minApi) {
        Path d8 = findD8();
        if (d8 == null) {
            System.out.println("android: class files written (bytecode " + (minApi < 26 ? 8 : 11)
                    + " for min-api " + minApi + ")");
            System.out.println("android: d8 not found — produce classes.dex with:");
            System.out.println("  d8 --min-api " + minApi + " --output "
                    + classesDir.toAbsolutePath().getParent() + " "
                    + classesDir.toAbsolutePath() + "/**/*.class");
            return;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(d8.toString(),
                    "--min-api", String.valueOf(minApi),
                    "--output", classesDir.toAbsolutePath().toString());
            pb.command().addAll(classFilesOf(classesDir));
            pb.inheritIO();
            int code = pb.start().waitFor();
            if (code == 0) {
                System.out.println("android: dexed with " + d8 + " (min-api " + minApi + ")");
            } else {
                System.out.println("android: d8 failed with exit " + code);
                System.exit(1);
            }
        } catch (Exception e) {
            System.out.println("android: d8 invocation failed: " + e.getMessage());
        }
    }

    /** Locates d8 in ANDROID_HOME build-tools or on the PATH. */
    private static Path findD8() {
        String home = System.getenv("ANDROID_HOME");
        if (home != null) {
            Path tools = Path.of(home, "build-tools");
            if (java.nio.file.Files.isDirectory(tools)) {
                try (var stream = java.nio.file.Files.list(tools)) {
                    var candidates = stream.sorted(java.util.Comparator.reverseOrder()).toList();
                    for (var candidate : candidates) {
                        Path d8 = candidate.resolve("d8");
                        if (java.nio.file.Files.isExecutable(d8)) {
                            return d8;
                        }
                    }
                } catch (Exception ignored) {
                    // fall through to PATH
                }
            }
        }
        String onPath = System.getenv("PATH");
        if (onPath != null) {
            for (String dir : onPath.split(":")) {
                Path d8 = Path.of(dir, "d8");
                if (java.nio.file.Files.isExecutable(d8)) {
                    return d8;
                }
            }
        }
        return null;
    }

    /** All .class files under the output directory. */
    private static java.util.List<String> classFilesOf(Path dir) {
        java.util.List<String> files = new java.util.ArrayList<>();
        try (var walk = java.nio.file.Files.walk(dir)) {
            walk.filter(p -> p.toString().endsWith(".class"))
                    .forEach(p -> files.add(p.toAbsolutePath().toString()));
        } catch (Exception ignored) {
            // no class files
        }
        return files;
    }

    private static void usage() {
        System.out.println("joc — JoCompiler command line");
        System.out.println();
        System.out.println("Usage: joc [-d OUTPUT_DIR] [--release 8|11|17]"
                + " [--target android [--min-api N] [--android-jar PATH]] SOURCE_DIR");
        System.out.println();
        System.out.println("Compiles the Java sources under SOURCE_DIR with JoCompiler");
        System.out.println("(independent compiler: custom lexer, parser, semantic engine");
        System.out.println("and bytecode writer). Output class files land in OUTPUT_DIR.");
        System.out.println();
        System.out.println("Android: --target android emits ART-compatible bytecode");
        System.out.println("(class-file version 8 below min-api 26, else 11) and runs");
        System.out.println("d8 from ANDROID_HOME/build-tools when present to produce");
        System.out.println("classes.dex; otherwise prints the exact d8 command.");
    }
}
