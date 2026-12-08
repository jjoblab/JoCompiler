package io.jocompiler.frontend.lexer;

import io.jocompiler.api.source.SourcePosition;

/**
 * A single token: kind, exact source range and extracted value.
 *
 * <p>Text is stored as a string only for literals and identifiers; other
 * tokens share no per-token allocation beyond this record-like object.</p>
 */
public final class Token {
    private final TokenType type;
    private final int offset;
    private final int endOffset;
    private final String text;
    private final SourcePosition position;

    public Token(TokenType type, SourcePosition position, int offset, int endOffset, String text) {
        this.type = type;
        this.position = position;
        this.offset = offset;
        this.endOffset = endOffset;
        this.text = text;
    }

    public TokenType type() {
        return type;
    }

    public int offset() {
        return offset;
    }

    public int endOffset() {
        return endOffset;
    }

    public int length() {
        return endOffset - offset;
    }

    /** Literal value or identifier name; null for punctuation/keywords. */
    public String text() {
        return text;
    }

    public SourcePosition position() {
        return position;
    }

    @Override
    public String toString() {
        return type + (text == null ? "" : "('" + text + "')") + "@" + offset;
    }
}
