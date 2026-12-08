package io.jocompiler.api;

/**
 * One compilation session: ties a {@link JavaCompiler} to a stable
 * classpath and caches across multiple requests.
 *
 * <p>Sessions exist so that embedded users (IDE) can reuse loaded class
 * metadata between compilations of the same project.</p>
 */
public interface CompilationSession {

    /** The compiler backing this session. */
    JavaCompiler compiler();

    /** Compiles within the session (reusing caches). */
    CompilationResult compile(CompilationRequest request);

    /** Closes the session, releasing cached classpath structures. */
    void close();
}
