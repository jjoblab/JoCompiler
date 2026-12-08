package io.jocompiler.api.diagnostics;

import io.jocompiler.api.source.SourcePosition;
import io.jocompiler.api.source.SourceRange;

import java.util.Objects;

/**
 * One structured diagnostic produced by the compiler.
 *
 * <p>Diagnostics are immutable and never tied to a particular formatting:
 * translation to user-facing text is the job of {@link DiagnosticFormatter}
 * and of IDE tooling.</p>
 */
public final class Diagnostic {
    private final DiagnosticSeverity severity;
    private final DiagnosticCategory category;
    private final DiagnosticCode code;
    private final String message;
    private final SourcePosition position;

    private Diagnostic(DiagnosticSeverity severity, DiagnosticCategory category,
                       DiagnosticCode code, String message, SourcePosition position) {
        this.severity = Objects.requireNonNull(severity, "severity");
        this.category = Objects.requireNonNull(category, "category");
        this.code = Objects.requireNonNull(code, "code");
        this.message = Objects.requireNonNull(message, "message");
        this.position = position;
    }

    public static Diagnostic of(DiagnosticSeverity severity, DiagnosticCategory category,
                               DiagnosticCode code, String message, SourcePosition position) {
        return new Diagnostic(severity, category, code, message, position);
    }

    public DiagnosticSeverity severity() {
        return severity;
    }

    public DiagnosticCategory category() {
        return category;
    }

    public DiagnosticCode code() {
        return code;
    }

    /** Human-readable message without position prefix. */
    public String message() {
        return message;
    }

    /** Position of the offending construct, or null for global diagnostics. */
    public SourcePosition position() {
        return position;
    }

    /** Range version of {@link #position()} when available. */
    public SourceRange range() {
        return position == null ? null : new SourceRange(position, position);
    }

    @Override
    public String toString() {
        return DiagnosticFormatter.format(this);
    }
}
