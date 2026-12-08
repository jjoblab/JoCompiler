package io.jocompiler.api.diagnostics;

/**
 * Callback notified by a {@link DiagnosticReporter} whenever a diagnostic
 * is produced. Implementations must not block: they are invoked inline.
 */
@FunctionalInterface
public interface DiagnosticListener {
    void onDiagnostic(Diagnostic diagnostic);
}
