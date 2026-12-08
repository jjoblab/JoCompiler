package io.jocompiler.api;

import io.jocompiler.api.diagnostics.DiagnosticListener;

import java.util.Optional;

/**
 * Compiler configuration applied when creating a {@link JavaCompiler}
 * instance.
 *
 * <p>Holds the wiring that does not vary per compilation: diagnostic
 * listener, progress listener and optional runtime profile.</p>
 */
public final class CompilerConfiguration {
    private final DiagnosticListener diagnosticListener;
    private final CompilationProgress progress;

    private CompilerConfiguration(Builder builder) {
        this.diagnosticListener = builder.diagnosticListener;
        this.progress = builder.progress;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Optional<DiagnosticListener> diagnosticListener() {
        return Optional.ofNullable(diagnosticListener);
    }

    public Optional<CompilationProgress> progress() {
        return Optional.ofNullable(progress);
    }

    /** Builder of {@link CompilerConfiguration}. */
    public static final class Builder {
        private DiagnosticListener diagnosticListener;
        private CompilationProgress progress;

        private Builder() {
        }

        public Builder diagnosticListener(DiagnosticListener listener) {
            this.diagnosticListener = listener;
            return this;
        }

        public Builder progress(CompilationProgress progress) {
            this.progress = progress;
            return this;
        }

        public CompilerConfiguration build() {
            return new CompilerConfiguration(this);
        }
    }
}
