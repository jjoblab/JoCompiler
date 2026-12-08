package io.jocompiler.api;

/**
 * Factory of {@link JavaCompiler} instances.
 *
 * <p>The API module only defines the contract; the concrete wiring of the
 * frontend, classpath, semantic and backend modules lives in the assembly
 * entry point {@code JoCompiler} (compiler-cli/backend assembly), which
 * provides {@code JoCompiler.create()}.</p>
 */
public final class CompilerFactory {

    private CompilerFactory() {
    }
}

