package io.jocompiler.api.diagnostics;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Collects diagnostics during a compilation.
 *
 * <p>Thread-safe: modules may report from worker threads.</p>
 */
public final class DiagnosticReporter {
    private final List<Diagnostic> diagnostics = new CopyOnWriteArrayList<>();
    private final List<DiagnosticListener> listeners = new CopyOnWriteArrayList<>();

    /** Registers a listener notified on every report. */
    public void addListener(DiagnosticListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Records a diagnostic and notifies listeners. */
    public void report(Diagnostic diagnostic) {
        diagnostics.add(diagnostic);
        for (DiagnosticListener listener : listeners) {
            listener.onDiagnostic(diagnostic);
        }
    }

    public List<Diagnostic> all() {
        return List.copyOf(diagnostics);
    }

    /** Drops diagnostics beyond the given count (deferred-retry support). */
    public void truncate(int count) {
        while (diagnostics.size() > count) {
            diagnostics.remove(diagnostics.size() - 1);
        }
    }

    public int errorCount() {
        int count = 0;
        for (Diagnostic d : diagnostics) {
            if (d.severity() == DiagnosticSeverity.ERROR) {
                count++;
            }
        }
        return count;
    }

    public int warningCount() {
        int count = 0;
        for (Diagnostic d : diagnostics) {
            if (d.severity() == DiagnosticSeverity.WARNING) {
                count++;
            }
        }
        return count;
    }

    public boolean hasErrors() {
        return errorCount() > 0;
    }

    /** Removes all recorded diagnostics (new compilation round). */
    public void clear() {
        diagnostics.clear();
    }
}
