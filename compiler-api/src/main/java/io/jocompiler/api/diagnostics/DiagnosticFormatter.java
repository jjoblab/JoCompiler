package io.jocompiler.api.diagnostics;

import io.jocompiler.api.source.SourcePosition;

/**
 * Renders diagnostics in the conventional single-line form:
 * {@code path:line:column: severity [code] message}.
 */
public final class DiagnosticFormatter {

    private DiagnosticFormatter() {
    }

    public static String format(Diagnostic d) {
        SourcePosition position = d.position();
        StringBuilder sb = new StringBuilder();
        if (position != null) {
            sb.append(position.source().path())
              .append(':').append(position.line())
              .append(':').append(position.column())
              .append(": ");
        }
        sb.append(severityText(d.severity()))
          .append(" [").append(d.code().code()).append("] ")
          .append(d.message());
        return sb.toString();
    }

    private static String severityText(DiagnosticSeverity severity) {
        return switch (severity) {
            case ERROR -> "error";
            case WARNING -> "warning";
            case NOTE -> "note";
        };
    }
}
