package io.jocompiler.frontend.lexer;

import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.source.LineMap;
import io.jocompiler.api.source.SourceId;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Lexer unit tests. */
public class LexerTest {

    private List<Token> lex(String source) {
        DiagnosticReporter reporter = new DiagnosticReporter();
        LineMap lineMap = LineMap.of(new SourceId("Test.java"), source);
        return new Lexer(source, lineMap, reporter).tokenize();
    }

    @Test
    public void keywordsAreRecognised() {
        List<Token> tokens = lex("class public static void int");
        assertEquals(TokenType.CLASS, tokens.get(0).type());
        assertEquals(TokenType.PUBLIC, tokens.get(1).type());
        assertEquals(TokenType.STATIC, tokens.get(2).type());
        assertEquals(TokenType.VOID, tokens.get(3).type());
        assertEquals(TokenType.INT, tokens.get(4).type());
        assertEquals(TokenType.EOF, tokens.get(5).type());
    }

    @Test
    public void identifiersAndLiterals() {
        List<Token> tokens = lex("hello 42 3.14 'a' \"str\" true false null");
        assertEquals(TokenType.IDENTIFIER, tokens.get(0).type());
        assertEquals("hello", tokens.get(0).text());
        assertEquals(TokenType.INT_LITERAL, tokens.get(1).type());
        assertEquals(TokenType.DOUBLE_LITERAL, tokens.get(2).type());
        assertEquals(TokenType.CHAR_LITERAL, tokens.get(3).type());
        assertEquals("a", tokens.get(3).text());
        assertEquals(TokenType.STRING_LITERAL, tokens.get(4).type());
        assertEquals("str", tokens.get(4).text());
        assertEquals(TokenType.TRUE, tokens.get(5).type());
        assertEquals(TokenType.FALSE, tokens.get(6).type());
        assertEquals(TokenType.NULL, tokens.get(7).type());
    }

    @Test
    public void stringEscapes() {
        List<Token> tokens = lex("\"a\\tb\\nc\\\\\"");
        assertEquals("a\tb\nc\\", tokens.get(0).text());
    }

    @Test
    public void unicodeEscape() {
        List<Token> tokens = lex("\"\\u0041\"");
        assertEquals("A", tokens.get(0).text());
    }

    @Test
    public void longestMatchOperators() {
        List<Token> tokens = lex(">>> >>= >> >>>= << <= == != ++ -- -> += <<=");
        assertEquals(TokenType.USHR, tokens.get(0).type());
        assertEquals(TokenType.SHR_ASG, tokens.get(1).type());
        assertEquals(TokenType.SHR, tokens.get(2).type());
        assertEquals(TokenType.USHR_ASG, tokens.get(3).type());
        assertEquals(TokenType.SHL, tokens.get(4).type());
        assertEquals(TokenType.LE, tokens.get(5).type());
        assertEquals(TokenType.EQ, tokens.get(6).type());
        assertEquals(TokenType.NE, tokens.get(7).type());
        assertEquals(TokenType.INCR, tokens.get(8).type());
        assertEquals(TokenType.DECR, tokens.get(9).type());
        assertEquals(TokenType.ARROW, tokens.get(10).type());
        assertEquals(TokenType.PLUS_ASG, tokens.get(11).type());
        assertEquals(TokenType.SHL_ASG, tokens.get(12).type());
    }

    @Test
    public void numericSuffixesAndUnderscores() {
        List<Token> tokens = lex("0x1F 0b1010 100L 1_000 1.5f 1.5d 017");
        assertEquals(TokenType.INT_LITERAL, tokens.get(0).type());
        assertEquals(TokenType.INT_LITERAL, tokens.get(1).type());
        assertEquals(TokenType.LONG_LITERAL, tokens.get(2).type());
        assertEquals(TokenType.INT_LITERAL, tokens.get(3).type());
        assertEquals("1_000", tokens.get(3).text());
        assertEquals(TokenType.FLOAT_LITERAL, tokens.get(4).type());
        assertEquals(TokenType.DOUBLE_LITERAL, tokens.get(5).type());
        assertEquals(TokenType.INT_LITERAL, tokens.get(6).type());
    }

    @Test
    public void commentsAreSkipped() {
        List<Token> tokens = lex("// line\n/* block /* nested */ int x");
        assertEquals(TokenType.INT, tokens.get(0).type());
        assertEquals(TokenType.IDENTIFIER, tokens.get(1).type());
    }

    @Test
    public void positionsArePreserved() {
        String source = "int x;";
        LineMap lineMap = LineMap.of(new SourceId("Test.java"), source);
        List<Token> tokens = new Lexer(source, lineMap, new DiagnosticReporter()).tokenize();
        Token x = tokens.get(1);
        assertEquals(1, x.position().line());
        assertEquals(5, x.position().column());
        assertEquals(4, x.offset());
    }

    @Test
    public void multiLinePositions() {
        String source = "int a;\nint b;";
        List<Token> tokens = lex(source);
        // token 3 is 'int' on line 2
        assertEquals(TokenType.INT, tokens.get(3).type());
        assertEquals(2, tokens.get(3).position().line());
        assertEquals(1, tokens.get(3).position().column());
    }

    @Test
    public void invalidCharacterReportsDiagnostic() {
        DiagnosticReporter reporter = new DiagnosticReporter();
        LineMap lineMap = LineMap.of(new SourceId("T.java"), "int # x;");
        new Lexer("int # x;", lineMap, reporter).tokenize();
        assertTrue(reporter.hasErrors());
    }

    @Test
    public void unterminatedString() {
        DiagnosticReporter reporter = new DiagnosticReporter();
        LineMap lineMap = LineMap.of(new SourceId("T.java"), "\"abc");
        new Lexer("\"abc", lineMap, reporter).tokenize();
        assertTrue(reporter.hasErrors());
    }

    @Test
    public void textBlock() {
        List<Token> tokens = lex("\"\"\"\nhello\n\"\"\"");
        assertEquals(TokenType.TEXT_BLOCK, tokens.get(0).type());
        assertEquals("hello\n", tokens.get(0).text());
    }

    @Test
    public void contextualKeywords() {
        List<Token> tokens = lex("var record sealed permits yield");
        assertEquals(TokenType.VAR, tokens.get(0).type());
        assertEquals(TokenType.RECORD, tokens.get(1).type());
        assertEquals(TokenType.SEALED, tokens.get(2).type());
        assertEquals(TokenType.PERMITS, tokens.get(3).type());
        assertEquals(TokenType.YIELD, tokens.get(4).type());
    }
}
