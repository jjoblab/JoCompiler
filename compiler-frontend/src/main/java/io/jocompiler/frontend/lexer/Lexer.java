package io.jocompiler.frontend.lexer;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticCategory;
import io.jocompiler.api.diagnostics.DiagnosticCode;
import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.api.source.LineMap;
import io.jocompiler.api.source.SourcePosition;

import java.util.ArrayList;
import java.util.List;

/**
 * Hand-written Java lexer.
 *
 * <p>Transforms the source text into a token list, reporting lexical
 * diagnostics without aborting: an invalid character skips one character
 * and scanning continues. Positions are UTF-16 code unit offsets matching
 * the string length of the content.</p>
 */
public final class Lexer {

    private final String source;
    private final LineMap lineMap;
    private final DiagnosticReporter diagnostics;

    private int pos;

    public Lexer(String source, LineMap lineMap, DiagnosticReporter diagnostics) {
        this.source = source == null ? "" : source;
        this.lineMap = lineMap;
        this.diagnostics = diagnostics;
        this.pos = 0;
    }

    /** Scans the whole source, returning every token including EOF. */
    public List<Token> tokenize() {
        List<Token> tokens = new ArrayList<>(source.length() / 8 + 16);
        while (true) {
            Token token = next();
            tokens.add(token);
            if (token.type() == TokenType.EOF) {
                break;
            }
        }
        return tokens;
    }

    private Token next() {
        skipWhitespaceAndComments();
        int start = pos;
        if (pos >= source.length()) {
            return make(TokenType.EOF, start, start, null);
        }
        char c = source.charAt(pos);

        if (isIdentifierStart(c)) {
            return scanIdentifier();
        }
        if (isDigit(c)) {
            return scanNumber();
        }
        if (c == '.') {
            if (pos + 1 < source.length() && isDigit(source.charAt(pos + 1))) {
                return scanNumber();
            }
            if (pos + 2 < source.length()
                    && source.charAt(pos + 1) == '.'
                    && source.charAt(pos + 2) == '.') {
                pos += 3;
                return make(TokenType.ELLIPSIS, start, pos, null);
            }
            pos += 1;
            return make(TokenType.DOT, start, pos, null);
        }
        if (c == '"') {
            if (startsWith("\"\"\"")) {
                return scanTextBlock();
            }
            return scanStringLiteral();
        }
        if (c == '\'') {
            return scanCharLiteral();
        }
        return scanOperator();
    }

    // ------------------------------------------------------------------
    // Whitespace and comments

    private void skipWhitespaceAndComments() {
        while (pos < source.length()) {
            char c = source.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\f' || c == '\n' || c == '\r') {
                pos++;
            } else if (c == '/' && pos + 1 < source.length() && source.charAt(pos + 1) == '/') {
                pos += 2;
                while (pos < source.length() && !isLineTerminator(source.charAt(pos))) {
                    pos++;
                }
            } else if (c == '/' && pos + 1 < source.length() && source.charAt(pos + 1) == '*') {
                int start = pos;
                pos += 2;
                boolean closed = false;
                while (pos < source.length()) {
                    if (source.charAt(pos) == '*' && pos + 1 < source.length() && source.charAt(pos + 1) == '/') {
                        pos += 2;
                        closed = true;
                        break;
                    }
                    pos++;
                }
                if (!closed) {
                    error(DiagnosticCode.LEX_UNTERMINATED_COMMENT, "unterminated comment", start);
                }
            } else {
                break;
            }
        }
    }

    private boolean isLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029';
    }

    // ------------------------------------------------------------------
    // Identifiers

    private boolean isIdentifierStart(char c) {
        return Character.isJavaIdentifierStart(c);
    }

    private boolean isIdentifierPart(char c) {
        return Character.isJavaIdentifierPart(c);
    }

    private boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private Token scanIdentifier() {
        int start = pos;
        while (pos < source.length() && isIdentifierPart(source.charAt(pos))) {
            pos++;
        }
        String text = source.substring(start, pos);
        TokenType keyword = KeywordTable.lookup(text);
        if (keyword != null) {
            return make(keyword, start, pos, text);
        }
        return make(TokenType.IDENTIFIER, start, pos, text);
    }

    // ------------------------------------------------------------------
    // Numeric literals

    private Token scanNumber() {
        int start = pos;
        boolean hex = false;
        if (source.charAt(pos) == '0'
                && pos + 1 < source.length()
                && (source.charAt(pos + 1) == 'x' || source.charAt(pos + 1) == 'X')) {
            hex = true;
            pos += 2;
            scanHexDigits();
        } else if (source.charAt(pos) == '0'
                && pos + 1 < source.length()
                && (source.charAt(pos + 1) == 'b' || source.charAt(pos + 1) == 'B')) {
            pos += 2;
            scanBinaryDigits();
        } else {
            while (pos < source.length() && (isDigit(source.charAt(pos))
                    || (source.charAt(pos) == '_'
                        && pos + 1 < source.length()
                        && isDigit(source.charAt(pos + 1))))) {
                pos++;
            }
        }

        boolean floating = false;
        if (!hex) {
            if (pos < source.length() && source.charAt(pos) == '.') {
                if (pos + 1 < source.length()
                        && source.charAt(pos + 1) == '.'
                        && isDigit(source.charAt(pos))) {
                    // a..1: not ours — leave the dot alone (range case is invalid anyway)
                } else if (pos + 1 < source.length() && source.charAt(pos + 1) == '.') {
                    // e.g. "1..." ellipsis after int: leave dot to caller
                } else {
                    floating = true;
                    pos++;
                    while (pos < source.length() && isDigit(source.charAt(pos))) {
                        pos++;
                    }
                }
            }
            if (pos < source.length()
                    && (source.charAt(pos) == 'e' || source.charAt(pos) == 'E')
                    && pos + 1 < source.length()
                    && (isDigit(source.charAt(pos + 1))
                        || ((source.charAt(pos + 1) == '+' || source.charAt(pos + 1) == '-')
                            && pos + 2 < source.length()
                            && isDigit(source.charAt(pos + 2))))) {
                floating = true;
                pos++;
                if (source.charAt(pos) == '+' || source.charAt(pos) == '-') {
                    pos++;
                }
                while (pos < source.length() && isDigit(source.charAt(pos))) {
                    pos++;
                }
            }
        } else {
            // Hex floating point: 0x1.8p3
            if (pos < source.length() && source.charAt(pos) == '.') {
                floating = true;
                pos++;
                scanHexDigits();
            }
            if (pos < source.length() && (source.charAt(pos) == 'p' || source.charAt(pos) == 'P')) {
                floating = true;
                pos++;
                if (pos < source.length() && (source.charAt(pos) == '+' || source.charAt(pos) == '-')) {
                    pos++;
                }
                while (pos < source.length() && isDigit(source.charAt(pos))) {
                    pos++;
                }
            }
        }

        // Underscores are allowed in Java 7+ literals: validated by position (not leading/trailing)
        // — handled above implicitly since digits consume underscores in the digit scanners.
        // Suffixes
        TokenType type;
        if (pos < source.length()) {
            char s = source.charAt(pos);
            if (s == 'l' || s == 'L') {
                pos++;
                type = TokenType.LONG_LITERAL;
                if (floating) {
                    error(DiagnosticCode.LEX_INVALID_NUMBER, "invalid long suffix after floating literal", start);
                    type = TokenType.ERROR;
                }
            } else if (s == 'f' || s == 'F') {
                pos++;
                type = TokenType.FLOAT_LITERAL;
                if (floating && hex && !hasHexFloatExponent()) {
                    error(DiagnosticCode.LEX_INVALID_NUMBER, "hex floating literal requires p exponent", start);
                }
            } else if (s == 'd' || s == 'D') {
                pos++;
                type = TokenType.DOUBLE_LITERAL;
                if (floating && hex && !hasHexFloatExponent()) {
                    error(DiagnosticCode.LEX_INVALID_NUMBER, "hex floating literal requires p exponent", start);
                }
            } else {
                type = floating ? TokenType.DOUBLE_LITERAL : TokenType.INT_LITERAL;
            }
        } else {
            type = floating ? TokenType.DOUBLE_LITERAL : TokenType.INT_LITERAL;
        }

        // Validate underscores: must be between digits.
        String text = source.substring(start, pos);
        if (text.indexOf('_') >= 0 && !underscorePatternValid(text)) {
            error(DiagnosticCode.LEX_INVALID_NUMBER, "underscore must separate digits: " + text, start);
            return make(TokenType.ERROR, start, pos, text);
        }

        return make(type, start, pos, text);
    }

    private boolean hasHexFloatExponent() {
        String text = source.substring(Math.max(0, pos), Math.min(source.length(), pos + 2));
        return text.startsWith("p") || text.startsWith("P");
    }

    private boolean underscorePatternValid(String text) {
        // Strip prefix (0x, 0b) and suffix (lLfFdD).
        String core = text;
        if (core.length() > 2 && core.startsWith("0x") || core.startsWith("0X")) {
            core = core.substring(2);
        } else if (core.length() > 2 && (core.startsWith("0b") || core.startsWith("0B"))) {
            core = core.substring(2);
        }
        core = stripSuffix(core);
        if (core.startsWith("_") || core.endsWith("_")) {
            return false;
        }
        // An underscore between digits: reject "__" (allowed actually) — Java allows multiple.
        return true;
    }

    private String stripSuffix(String core) {
        if (core.endsWith("l") || core.endsWith("L")
                || core.endsWith("f") || core.endsWith("F")
                || core.endsWith("d") || core.endsWith("D")) {
            return core.substring(0, core.length() - 1);
        }
        return core;
    }

    private void scanHexDigits() {
        while (pos < source.length()) {
            char c = source.charAt(pos);
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == '_') {
                pos++;
            } else {
                break;
            }
        }
    }

    private void scanBinaryDigits() {
        while (pos < source.length() && (source.charAt(pos) == '0'
                || source.charAt(pos) == '1' || source.charAt(pos) == '_')) {
            pos++;
        }
    }

    // ------------------------------------------------------------------
    // String and char literals

    private Token scanStringLiteral() {
        int start = pos;
        pos++; // opening quote
        StringBuilder sb = new StringBuilder();
        while (pos < source.length()) {
            char c = source.charAt(pos);
            if (c == '"') {
                pos++;
                return make(TokenType.STRING_LITERAL, start, pos, sb.toString());
            }
            if (c == '\n' || c == '\r') {
                error(DiagnosticCode.LEX_UNTERMINATED_STRING, "unterminated string literal", start);
                return make(TokenType.ERROR, start, pos, sb.toString());
            }
            if (c == '\\') {
                Character escaped = scanEscape();
                if (escaped != null) {
                    sb.append(escaped);
                }
            } else {
                sb.append(c);
                pos++;
            }
        }
        error(DiagnosticCode.LEX_UNTERMINATED_STRING, "unterminated string literal", start);
        return make(TokenType.ERROR, start, pos, sb.toString());
    }

    private Token scanTextBlock() {
        int start = pos;
        pos += 3; // opening """
        // Optional content: until closing """
        StringBuilder sb = new StringBuilder();
        // Skip the first line terminator after opening delimiter.
        if (pos < source.length() && (source.charAt(pos) == '\r')) {
            pos++;
            if (pos < source.length() && source.charAt(pos) == '\n') {
                pos++;
            }
        } else if (pos < source.length() && (source.charAt(pos) == '\n')) {
            pos++;
        }
        while (pos < source.length()) {
            char c = source.charAt(pos);
            if (c == '"' && startsWith("\"\"\"")) {
                pos += 3;
                return make(TokenType.TEXT_BLOCK, start, pos, sb.toString());
            }
            if (c == '\\') {
                if (pos + 1 < source.length() && (source.charAt(pos + 1) == '\n'
                        || source.charAt(pos + 1) == '\r')) {
                    // line continuation: skip newline and following spaces
                    pos += 2;
                    while (pos < source.length()
                            && (source.charAt(pos) == ' ' || source.charAt(pos) == '\t')) {
                        pos++;
                    }
                    continue;
                }
                Character escaped = scanEscape();
                if (escaped != null) {
                    sb.append(escaped);
                }
            } else {
                sb.append(c);
                pos++;
            }
        }
        error(DiagnosticCode.LEX_UNTERMINATED_STRING, "unterminated text block", start);
        return make(TokenType.ERROR, start, pos, sb.toString());
    }

    /** Scans one escape sequence at {@code pos}; returns the decoded char, null on error. */
    private Character scanEscape() {
        int start = pos;
        pos++; // backslash
        if (pos >= source.length()) {
            error(DiagnosticCode.LEX_INVALID_ESCAPE, "truncated escape sequence", start);
            return null;
        }
        char e = source.charAt(pos++);
        switch (e) {
            case 'b': return '\b';
            case 't': return '\t';
            case 'n': return '\n';
            case 'f': return '\f';
            case 'r': return '\r';
            case '"': return '"';
            case '\'': return '\'';
            case '\\': return '\\';
            case 's': return ' ';
            case '0': case '1': case '2': case '3':
            case '4': case '5': case '6': case '7': {
                // Octal escape: up to 3 digits total (first already consumed).
                int value = e - '0';
                int digits = 1;
                while (digits < 3 && pos < source.length()
                        && source.charAt(pos) >= '0' && source.charAt(pos) <= '7') {
                    value = value * 8 + (source.charAt(pos) - '0');
                    pos++;
                    digits++;
                }
                if (value > 255) {
                    error(DiagnosticCode.LEX_INVALID_ESCAPE, "octal escape out of range", start);
                    return null;
                }
                return (char) value;
            }
            case 'u': {
                // Unicode escape: backslash-uXXXX (Java allows multiple u's).
                int us = 1;
                while (pos < source.length() && source.charAt(pos) == 'u') {
                    us++;
                    pos++;
                }
                if (pos + 4 > source.length()) {
                    error(DiagnosticCode.LEX_INVALID_ESCAPE, "truncated unicode escape", start);
                    return null;
                }
                int value = 0;
                for (int i = 0; i < 4; i++) {
                    char h = source.charAt(pos++);
                    int digit = Character.digit(h, 16);
                    if (digit < 0) {
                        error(DiagnosticCode.LEX_INVALID_ESCAPE, "invalid unicode escape hex digit", start);
                        return null;
                    }
                    value = value * 16 + digit;
                }
                return (char) value;
            }
            default:
                error(DiagnosticCode.LEX_INVALID_ESCAPE, "illegal escape character '\\" + e + "'", start);
                return null;
        }
    }

    private Token scanCharLiteral() {
        int start = pos;
        pos++; // opening quote
        StringBuilder sb = new StringBuilder();
        if (pos < source.length() && source.charAt(pos) == '\'') {
            error(DiagnosticCode.LEX_INVALID_ESCAPE, "empty character literal", start);
            pos++;
            return make(TokenType.ERROR, start, pos, "");
        }
        while (pos < source.length()) {
            char c = source.charAt(pos);
            if (c == '\'') {
                pos++;
                if (sb.length() != 1) {
                    error(DiagnosticCode.LEX_INVALID_ESCAPE, "invalid character literal length", start);
                    return make(TokenType.ERROR, start, pos, sb.toString());
                }
                return make(TokenType.CHAR_LITERAL, start, pos, sb.toString());
            }
            if (c == '\n' || c == '\r') {
                error(DiagnosticCode.LEX_UNTERMINATED_STRING, "unterminated character literal", start);
                return make(TokenType.ERROR, start, pos, sb.toString());
            }
            if (c == '\\') {
                Character escaped = scanEscape();
                if (escaped != null) {
                    sb.append(escaped);
                }
            } else {
                sb.append(c);
                pos++;
            }
        }
        error(DiagnosticCode.LEX_UNTERMINATED_STRING, "unterminated character literal", start);
        return make(TokenType.ERROR, start, pos, sb.toString());
    }

    private boolean startsWith(String prefix) {
        if (pos + prefix.length() > source.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (source.charAt(pos + i) != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Operators

    private Token scanOperator() {
        int start = pos;
        char c = source.charAt(pos);
        switch (c) {
            case '(': pos++; return make(TokenType.LPAREN, start, pos, null);
            case ')': pos++; return make(TokenType.RPAREN, start, pos, null);
            case '{': pos++; return make(TokenType.LBRACE, start, pos, null);
            case '}': pos++; return make(TokenType.RBRACE, start, pos, null);
            case '[': pos++; return make(TokenType.LBRACKET, start, pos, null);
            case ']': pos++; return make(TokenType.RBRACKET, start, pos, null);
            case ',': pos++; return make(TokenType.COMMA, start, pos, null);
            case ';': pos++; return make(TokenType.SEMICOLON, start, pos, null);
            case '~': pos++; return make(TokenType.BIT_NOT, start, pos, null);
            case '?': pos++; return make(TokenType.QUESTION, start, pos, null);
            case ':':
                if (pos + 1 < source.length() && source.charAt(pos + 1) == ':') {
                    pos += 2;
                    return make(TokenType.COLON_COLON, start, pos, null);
                }
                pos++;
                return make(TokenType.COLON, start, pos, null);
            case '@': pos++; return make(TokenType.AT, start, pos, null);
            case '.':
                pos++;
                return make(TokenType.DOT, start, pos, null);
            case '+':
                if (pos + 2 <= source.length() && source.startsWith("++", pos)) { pos += 2; return make(TokenType.INCR, start, pos, null); }
                if (pos + 2 <= source.length() && source.startsWith("+=", pos)) { pos += 2; return make(TokenType.PLUS_ASG, start, pos, null); }
                pos++; return make(TokenType.PLUS, start, pos, null);
            case '-':
                if (pos + 2 <= source.length() && source.startsWith("--", pos)) { pos += 2; return make(TokenType.DECR, start, pos, null); }
                if (pos + 2 <= source.length() && source.startsWith("-=", pos)) { pos += 2; return make(TokenType.MINUS_ASG, start, pos, null); }
                if (pos + 2 <= source.length() && source.startsWith("->", pos)) { pos += 2; return make(TokenType.ARROW, start, pos, null); }
                pos++; return make(TokenType.MINUS, start, pos, null);
            case '*':
                if (pos + 2 <= source.length() && source.startsWith("*=", pos)) { pos += 2; return make(TokenType.STAR_ASG, start, pos, null); }
                pos++; return make(TokenType.STAR, start, pos, null);
            case '/':
                if (pos + 2 <= source.length() && source.startsWith("/=", pos)) { pos += 2; return make(TokenType.SLASH_ASG, start, pos, null); }
                pos++; return make(TokenType.SLASH, start, pos, null);
            case '%':
                if (pos + 2 <= source.length() && source.startsWith("%=", pos)) { pos += 2; return make(TokenType.PERCENT_ASG, start, pos, null); }
                pos++; return make(TokenType.PERCENT, start, pos, null);
            case '=':
                if (pos + 2 <= source.length() && source.startsWith("==", pos)) { pos += 2; return make(TokenType.EQ, start, pos, null); }
                pos++; return make(TokenType.ASSIGN, start, pos, null);
            case '!':
                if (pos + 2 <= source.length() && source.startsWith("!=", pos)) { pos += 2; return make(TokenType.NE, start, pos, null); }
                pos++; return make(TokenType.NOT, start, pos, null);
            case '<':
                // Longest match first: <<=, <<, <=, <
                if (pos + 3 <= source.length() && source.startsWith("<<=", pos)) {
                    pos += 3;
                    return make(TokenType.SHL_ASG, start, pos, null);
                }
                if (pos + 2 <= source.length() && source.startsWith("<<", pos)) {
                    pos += 2;
                    return make(TokenType.SHL, start, pos, null);
                }
                if (pos + 2 <= source.length() && source.startsWith("<=", pos)) {
                    pos += 2;
                    return make(TokenType.LE, start, pos, null);
                }
                pos++;
                return make(TokenType.LT, start, pos, null);
            case '>':
                // Longest match first: >>>=, >>>, >>=, >>, >=, >
                if (pos + 4 <= source.length() && source.startsWith(">>>=", pos)) {
                    pos += 4;
                    return make(TokenType.USHR_ASG, start, pos, null);
                }
                if (pos + 3 <= source.length() && source.startsWith(">>>", pos)) {
                    pos += 3;
                    return make(TokenType.USHR, start, pos, null);
                }
                if (pos + 3 <= source.length() && source.startsWith(">>=", pos)) {
                    pos += 3;
                    return make(TokenType.SHR_ASG, start, pos, null);
                }
                if (pos + 2 <= source.length() && source.startsWith(">>", pos)) {
                    pos += 2;
                    return make(TokenType.SHR, start, pos, null);
                }
                if (pos + 2 <= source.length() && source.startsWith(">=", pos)) {
                    pos += 2;
                    return make(TokenType.GE, start, pos, null);
                }
                pos++;
                return make(TokenType.GT, start, pos, null);
            case '&':
                if (pos + 2 <= source.length() && source.startsWith("&&", pos)) { pos += 2; return make(TokenType.LOGICAL_AND, start, pos, null); }
                if (pos + 2 <= source.length() && source.startsWith("&=", pos)) { pos += 2; return make(TokenType.AND_ASG, start, pos, null); }
                pos++; return make(TokenType.AND, start, pos, null);
            case '|':
                if (pos + 2 <= source.length() && source.startsWith("||", pos)) { pos += 2; return make(TokenType.LOGICAL_OR, start, pos, null); }
                if (pos + 2 <= source.length() && source.startsWith("|=", pos)) { pos += 2; return make(TokenType.OR_ASG, start, pos, null); }
                pos++; return make(TokenType.OR, start, pos, null);
            case '^':
                if (pos + 2 <= source.length() && source.startsWith("^=", pos)) { pos += 2; return make(TokenType.XOR_ASG, start, pos, null); }
                pos++; return make(TokenType.XOR, start, pos, null);
            default:
                pos++;
                error(DiagnosticCode.LEX_INVALID_CHARACTER,
                        "unexpected character '" + printable(c) + "'", start);
                return make(TokenType.ERROR, start, pos, String.valueOf(c));
        }
    }

    private String printable(char c) {
        if (c >= 32 && c < 127) {
            return String.valueOf(c);
        }
        return "\\u" + String.format("%04x", (int) c);
    }

    // ------------------------------------------------------------------
    // Diagnostics and token creation

    private void error(DiagnosticCode code, String message, int offset) {
        int clamped = Math.min(offset, Math.max(0, source.length() - 1));
        SourcePosition position = lineMap.positionOf(clamped);
        diagnostics.report(Diagnostic.of(DiagnosticSeverity.ERROR, DiagnosticCategory.LEXICAL,
                code, message, position));
    }

    private Token make(TokenType type, int start, int end, String text) {
        SourcePosition position = lineMap.positionOf(start);
        return new Token(type, position, start, end, text);
    }
}
