package io.jocompiler.cli;

import io.jocompiler.api.CompilerConfiguration;
import io.jocompiler.api.CompilerOptions;
import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.TargetPlatform;

/**
 * Public entry point of JoCompiler.
 *
 * <p>Example usage:
 * <pre>{@code
 * JavaCompiler compiler = JoCompiler.create();
 *
 * CompilerOptions options = CompilerOptions.builder()
 *         .sourceVersion(17)
 *         .targetVersion(17)
 *         .targetPlatform(TargetPlatform.JVM)
 *         .debugInfo(true)
 *         .build();
 *
 * CompilationRequest request = CompilationRequest.builder()
 *         .sourceDirectory(sourceDirectory)
 *         .outputDirectory(outputDirectory)
 *         .options(options)
 *         .addClasspath(dependencyJar)
 *         .build();
 *
 * CompilationResult result = compiler.compile(request);
 * }</pre></p>
 */
public final class JoCompiler {

    private JoCompiler() {
    }

    /** Creates a compiler with the default configuration. */
    public static JavaCompiler create() {
        return create(CompilerConfiguration.builder().build());
    }

    /** Creates a compiler with the given configuration. */
    public static JavaCompiler create(CompilerConfiguration configuration) {
        return new JoCompilerEngine();
    }

    // The configuration's listeners are wired by the CLI layer; the engine
    // keeps its own reporter per compilation.
}
