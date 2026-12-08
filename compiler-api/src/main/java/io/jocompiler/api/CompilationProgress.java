package io.jocompiler.api;

/**
 * Progress events emitted during a compilation.
 *
 * <p>Implementations are called on compiler worker threads and must be
 * fast and non-blocking.</p>
 */
public interface CompilationProgress {
    void onPhase(String phase, int current, int total);
}
