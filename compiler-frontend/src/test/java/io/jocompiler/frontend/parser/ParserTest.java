package io.jocompiler.frontend.parser;

import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.source.LineMap;
import io.jocompiler.api.source.SourceId;
import io.jocompiler.frontend.ast.ClassDeclaration;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.frontend.lexer.Lexer;
import io.jocompiler.frontend.lexer.Token;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Parser unit tests. */
public class ParserTest {

    private CompilationUnit parse(String source) {
        return parse(source, new DiagnosticReporter());
    }

    private CompilationUnit parse(String source, DiagnosticReporter reporter) {
        LineMap lineMap = LineMap.of(new SourceId("Test.java"), source);
        List<Token> tokens = new Lexer(source, lineMap, reporter).tokenize();
        return new Parser(tokens, lineMap, reporter).parseCompilationUnit();
    }

    @Test
    public void parsesHelloWorld() {
        CompilationUnit unit = parse("""
                public class HelloWorld {
                    public static void main(String[] args) {
                        System.out.println("Hello!");
                    }
                }
                """);
        assertNotNull(unit.type());
        assertEquals("HelloWorld", unit.type().name());
        assertEquals(1, unit.type().methods().size());
        assertEquals("main", unit.type().methods().get(0).name());
        assertEquals(1, unit.type().methods().get(0).parameters().size());
    }

    @Test
    public void packageAndImports() {
        CompilationUnit unit = parse("""
                package demo.app;
                import java.util.List;
                class C { }
                """);
        assertEquals("demo.app", unit.packageName());
        assertEquals("demo.app.C", unit.qualifiedName());
    }

    @Test
    public void fieldsAndConstructors() {
        CompilationUnit unit = parse("""
                class Point {
                    private int x, y;
                    public Point(int a, int b) { }
                    public int get() { return 1; }
                }
                """);
        ClassDeclaration type = unit.type();
        assertEquals(1, type.fields().size());
        assertEquals(2, type.fields().get(0).variables().size());
        assertEquals(1, type.constructors().size());
        assertEquals(2, type.constructors().get(0).parameters().size());
        assertEquals(1, type.methods().size());
    }

    @Test
    public void localVariablesAndExpressions() {
        CompilationUnit unit = parse("""
                class C {
                    void m() {
                        String s = "a" + "b";
                        System.out.println(s);
                    }
                }
                """);
        assertEquals(1, unit.type().methods().size());
        assertTrue(unit.type().methods().get(0).body().statements().size() >= 2);
    }

    @Test
    public void controlFlowStatements() {
        CompilationUnit unit = parse("""
                class C {
                    void m(int n) {
                        if (n > 0) { }
                        else { }
                        while (n < 10) { n = n + 1; }
                        for (int i = 0; i < n; i++) { }
                        do { } while (false);
                    }
                }
                """, new DiagnosticReporter());
        assertNotNull(unit.type());
    }

    @Test
    public void syntaxErrorReportsDiagnostic() {
        DiagnosticReporter reporter = new DiagnosticReporter();
        CompilationUnit unit = parse("class {", reporter);
        // The parser recovers and still produces a class node, but the
        // syntax error must be reported.
        assertTrue(reporter.hasErrors());
        assertTrue(reporter.all().stream()
                .anyMatch(d -> d.category() == io.jocompiler.api.diagnostics.DiagnosticCategory.SYNTAX));
        assertNotNull(unit);
    }

    @Test
    public void unsupportedConstructGetsExplicitDiagnostic() {
        DiagnosticReporter reporter = new DiagnosticReporter();
        // records are supported since M6; annotations stay unsupported
        // with an explicit diagnostic
        parse("@interface Ann { }", reporter);
        boolean hasUnsupported = reporter.all().stream()
                .anyMatch(d -> d.message().contains("not supported"));
        assertTrue("expected an explicit unsupported-feature message", hasUnsupported);
    }

    @Test
    public void recoveryContinuesAfterError() {
        DiagnosticReporter reporter = new DiagnosticReporter();
        // one bad method (missing type), then a valid one
        CompilationUnit unit = parse("""
                class C {
                    void bad( { }
                    void good() { }
                }
                """, reporter);
        assertTrue(reporter.hasErrors());
        // the class itself was still built
        assertNotNull(unit.type());
    }

    @Test
    public void errorPositionIsReported() {
        DiagnosticReporter reporter = new DiagnosticReporter();
        parse("class C {\n  void m() { int = ; }\n}", reporter);
        assertTrue(reporter.hasErrors());
        assertTrue(reporter.all().stream().anyMatch(d -> d.position() != null));
    }
}
