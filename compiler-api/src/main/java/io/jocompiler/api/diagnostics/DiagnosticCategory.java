package io.jocompiler.api.diagnostics;

/**
 * Category of a diagnostic: syntax errors come from the frontend,
 * semantic errors from attribution, and IO/system errors from the environment.
 */
public enum DiagnosticCategory {
    LEXICAL,
    SYNTAX,
    SEMANTIC,
    CLASSPATH,
    UNSUPPORTED,
    INTERNAL,
    IO
}
