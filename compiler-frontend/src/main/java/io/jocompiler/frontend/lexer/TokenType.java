package io.jocompiler.frontend.lexer;

/**
 * Token kinds produced by the lexer.
 */
public enum TokenType {
    // Literals
    INT_LITERAL,
    LONG_LITERAL,
    FLOAT_LITERAL,
    DOUBLE_LITERAL,
    CHAR_LITERAL,
    STRING_LITERAL,
    TEXT_BLOCK,
    TRUE,
    FALSE,
    NULL,

    // Identifiers and keywords
    IDENTIFIER,

    // M1 keywords (full Java 17 keyword set)
    ABSTRACT, ASSERT, BOOLEAN, BREAK, BYTE, CASE, CATCH, CHAR, CLASS, CONST,
    CONTINUE, DEFAULT, DO, DOUBLE, ELSE, ENUM, EXTENDS, FINAL, FINALLY, FLOAT,
    FOR, GOTO, IF, IMPLEMENTS, IMPORT, INSTANCEOF, INT, INTERFACE, LONG,
    NATIVE, NEW, PACKAGE, PRIVATE, PROTECTED, PUBLIC, RETURN, SHORT, STATIC,
    STRICTFP, SUPER, SWITCH, SYNCHRONIZED, THIS, THROW, THROWS, TRANSIENT,
    TRY, VOID, VOLATILE, WHILE,

    // Contextual (reserved type names)
    VAR, YIELD, RECORD, SEALED, PERMITS,

    // Operators (longest-match)
    ASSIGN,          // =
    PLUS, MINUS, STAR, SLASH, PERCENT,          // + - * / %
    PLUS_ASG, MINUS_ASG, STAR_ASG, SLASH_ASG, PERCENT_ASG, // += -= *= /= %=
    EQ, NE, LT, GT, LE, GE,                     // == != < > <= >=
    AND, OR, XOR, NOT, BIT_NOT,                    // & | ^ ! ~
    AND_ASG, OR_ASG, XOR_ASG,                   // &= |= ^=
    INCR, DECR,                                  // ++ --
    SHL, SHR, USHR,                              // << >> >>>
    SHL_ASG, SHR_ASG, USHR_ASG,                  // <<= >>= >>>=
    LOGICAL_AND, LOGICAL_OR,                     // && ||
    ARROW,                                       // ->
    COLON, COLON_COLON,                          // : ::
    DOT, COMMA, SEMICOLON, QUESTION,            // . , ; ?
    AT,                                          // @
    ELLIPSIS,                                    // ...

    // Separators
    LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET,

    // Control
    EOF,
    ERROR
}
