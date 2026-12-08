package io.jocompiler.frontend.lexer;

import java.util.HashMap;
import java.util.Map;

/**
 * Keyword table: identifier text to token type.
 *
 * <p>{@code var}, {@code yield}, {@code record}, {@code sealed},
 * {@code permits} are contextual: the lexer emits them as
 * {@link TokenType#VAR IDENTIFIER-like} keywords, and the parser decides
 * from context whether they are identifiers or keywords.</p>
 */
final class KeywordTable {
    private static final Map<String, TokenType> KEYWORDS = new HashMap<>();

    static {
        // Real keywords and reserved words.
        KEYWORDS.put("abstract", TokenType.ABSTRACT);
        KEYWORDS.put("assert", TokenType.ASSERT);
        KEYWORDS.put("boolean", TokenType.BOOLEAN);
        KEYWORDS.put("break", TokenType.BREAK);
        KEYWORDS.put("byte", TokenType.BYTE);
        KEYWORDS.put("case", TokenType.CASE);
        KEYWORDS.put("catch", TokenType.CATCH);
        KEYWORDS.put("char", TokenType.CHAR);
        KEYWORDS.put("class", TokenType.CLASS);
        KEYWORDS.put("const", TokenType.CONST);
        KEYWORDS.put("continue", TokenType.CONTINUE);
        KEYWORDS.put("default", TokenType.DEFAULT);
        KEYWORDS.put("do", TokenType.DO);
        KEYWORDS.put("double", TokenType.DOUBLE);
        KEYWORDS.put("else", TokenType.ELSE);
        KEYWORDS.put("enum", TokenType.ENUM);
        KEYWORDS.put("extends", TokenType.EXTENDS);
        KEYWORDS.put("final", TokenType.FINAL);
        KEYWORDS.put("finally", TokenType.FINALLY);
        KEYWORDS.put("float", TokenType.FLOAT);
        KEYWORDS.put("for", TokenType.FOR);
        KEYWORDS.put("goto", TokenType.GOTO);
        KEYWORDS.put("if", TokenType.IF);
        KEYWORDS.put("implements", TokenType.IMPLEMENTS);
        KEYWORDS.put("import", TokenType.IMPORT);
        KEYWORDS.put("instanceof", TokenType.INSTANCEOF);
        KEYWORDS.put("int", TokenType.INT);
        KEYWORDS.put("interface", TokenType.INTERFACE);
        KEYWORDS.put("long", TokenType.LONG);
        KEYWORDS.put("native", TokenType.NATIVE);
        KEYWORDS.put("new", TokenType.NEW);
        KEYWORDS.put("package", TokenType.PACKAGE);
        KEYWORDS.put("private", TokenType.PRIVATE);
        KEYWORDS.put("protected", TokenType.PROTECTED);
        KEYWORDS.put("public", TokenType.PUBLIC);
        KEYWORDS.put("return", TokenType.RETURN);
        KEYWORDS.put("short", TokenType.SHORT);
        KEYWORDS.put("static", TokenType.STATIC);
        KEYWORDS.put("strictfp", TokenType.STRICTFP);
        KEYWORDS.put("super", TokenType.SUPER);
        KEYWORDS.put("switch", TokenType.SWITCH);
        KEYWORDS.put("synchronized", TokenType.SYNCHRONIZED);
        KEYWORDS.put("this", TokenType.THIS);
        KEYWORDS.put("throw", TokenType.THROW);
        KEYWORDS.put("throws", TokenType.THROWS);
        KEYWORDS.put("transient", TokenType.TRANSIENT);
        KEYWORDS.put("try", TokenType.TRY);
        KEYWORDS.put("void", TokenType.VOID);
        KEYWORDS.put("volatile", TokenType.VOLATILE);
        KEYWORDS.put("while", TokenType.WHILE);

        KEYWORDS.put("true", TokenType.TRUE);
        KEYWORDS.put("false", TokenType.FALSE);
        KEYWORDS.put("null", TokenType.NULL);

        // Contextual keywords: emitted as dedicated types so the parser can
        // distinguish them cheaply, but they also remain valid identifiers.
        KEYWORDS.put("var", TokenType.VAR);
        KEYWORDS.put("yield", TokenType.YIELD);
        KEYWORDS.put("record", TokenType.RECORD);
        KEYWORDS.put("sealed", TokenType.SEALED);
        KEYWORDS.put("permits", TokenType.PERMITS);
    }

    private KeywordTable() {
    }

    /** Token type for a keyword, or null when the text is a plain identifier. */
    static TokenType lookup(String text) {
        return KEYWORDS.get(text);
    }
}
