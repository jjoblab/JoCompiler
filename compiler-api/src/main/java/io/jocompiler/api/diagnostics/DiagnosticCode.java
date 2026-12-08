package io.jocompiler.api.diagnostics;

/**
 * Stable machine-readable diagnostic codes.
 *
 * <p>Codes are structured as {@code jo.<area>.<n>} where area is one of
 * {@code lex}, {@code parse}, {@code semantic}, {@code classpath},
 * {@code lower}, {@code gen}, {@code unsupported} or {@code internal}.</p>
 */
public enum DiagnosticCode {
    // Lexical diagnostics
    LEX_INVALID_CHARACTER("jo.lex.1"),
    LEX_UNTERMINATED_STRING("jo.lex.2"),
    LEX_UNTERMINATED_COMMENT("jo.lex.3"),
    LEX_INVALID_ESCAPE("jo.lex.4"),
    LEX_INVALID_NUMBER("jo.lex.5"),

    // Syntax diagnostics
    PARSE_EXPECTED("jo.parse.1"),
    PARSE_UNEXPECTED_TOKEN("jo.parse.2"),
    PARSE_UNTERMINATED_BLOCK("jo.parse.3"),

    // Semantic diagnostics
    SEM_UNDEFINED_SYMBOL("jo.semantic.1"),
    SEM_TYPE_MISMATCH("jo.semantic.2"),
    SEM_UNDEFINED_TYPE("jo.semantic.3"),
    SEM_INVALID_METHOD_CALL("jo.semantic.4"),
    SEM_UNREACHABLE_STATEMENT("jo.semantic.5"),

    // Classpath diagnostics
    CP_CLASS_NOT_FOUND("jo.classpath.1"),
    CP_READ_ERROR("jo.classpath.2"),

    // Unsupported constructs (v1 scope)
    UNSUPPORTED_CONSTRUCT("jo.unsupported.1"),

    // Internal
    INTERNAL_ERROR("jo.internal.1"),

    // IO
    IO_ERROR("jo.io.1");

    private final String code;

    DiagnosticCode(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
