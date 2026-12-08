package io.jocompiler.api;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticListener;

import java.util.List;

/**
 * Public entry point of the JoCompiler engine.
 *
 * <p>Thread-safety contract: a single compiler instance may be used from
 * multiple threads provided each thread uses its own {@link CompilationRequest}
 * (requests and results are immutable and never share mutable state).
 * Cancellation is per-compiler: calling {@link #cancel()} aborts the
 * in-flight compilation at the next safe point.</p>
 */
public interface JavaCompiler {

    /**
     * Compiles the sources of a request into class files under the request's
     * output directory.
     */
    CompilationResult compile(CompilationRequest request);

    /**
     * Runs lexing, parsing and attribution only, producing diagnostics
     * without emitting bytecode.
     */
    List<Diagnostic> analyze(CompilationRequest request);

    /** Requests cancellation of the in-flight compilation. */
    void cancel();

    /** Drops every cached internal structure. */
    void clearCache();

    /** Frees resources; the instance must not be used afterwards. */
    void close();
}
