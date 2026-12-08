package io.jocompiler.tests;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.api.source.SourceManager;
import io.jocompiler.api.source.SourceSnapshot;
import io.jocompiler.cli.JoCompiler;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * M2 end-to-end tests: locals, arithmetic, control flow, switch —
 * compiled, bytecode-verified (-Xverify:all) and executed.
 */
public class Milestone2Test {

    private String compileAndRun(String className, String source) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual(className + ".java", source);
        Path outputDir = Files.createTempDirectory("jo-m2");
        CompilationRequest request = CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(outputDir)
                .build();
        CompilationResult result = compiler.compile(request);
        assertTrue("compilation failed: " + diagnosticsOf(result),
                result.success());
        return runJava(outputDir, className);
    }

    private String diagnosticsOf(CompilationResult result) {
        StringBuilder sb = new StringBuilder();
        for (Diagnostic d : result.diagnostics()) {
            sb.append("\n  ").append(d);
        }
        return sb.toString();
    }

    private String runJava(Path classDir, String mainClass) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(
                System.getProperty("java.home") + "/bin/java",
                "-Xverify:all",
                "-cp", classDir.toAbsolutePath().toString(),
                mainClass);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        process.getInputStream().transferTo(output);
        int code = process.waitFor();
        String text = output.toString();
        if (code != 0) {
            return "[exit " + code + "]\n" + text;
        }
        return text;
    }

    private CompilationResult compileExpectingError(String source) throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Bad.java", source);
        return compiler.compile(CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jo-m2"))
                .build());
    }

    // ------------------------------------------------------------------
    // Locals and arithmetic

    @Test
    public void localsAndArithmetic() throws Exception {
        assertEquals("10\n21\n4\n2\n1\n", compileAndRun("Arith", """
                public class Arith {
                    public static void main(String[] args) {
                        int a = 7;
                        int b = 3;
                        System.out.println(a + b);
                        System.out.println(a * b);
                        System.out.println(a - b);
                        System.out.println(a / b);
                        System.out.println(a % b);
                    }
                }
                """));
    }

    @Test
    public void longAndDoubleArithmetic() throws Exception {
        assertEquals("20000000000\n10.0\n", compileAndRun("Big", """
                public class Big {
                    public static void main(String[] args) {
                        long big = 10000000000L;
                        System.out.println(big * 2);
                        double d = 2.5;
                        System.out.println(d * 4);
                    }
                }
                """));
    }

    @Test
    public void wideningConversion() throws Exception {
        assertEquals("7\n7.0\n14.0\n", compileAndRun("Widen", """
                public class Widen {
                    public static void main(String[] args) {
                        int i = 7;
                        long l = i;
                        System.out.println(l);
                        double d = i;
                        System.out.println(d);
                        System.out.println(d + d);
                    }
                }
                """));
    }

    @Test
    public void unaryOperators() throws Exception {
        // reference: javac on the same program prints -7, -8, -7
        assertEquals("-7\n-8\n-7\n", compileAndRun("Un", """
                public class Un {
                    public static void main(String[] args) {
                        int x = 7;
                        System.out.println(-x);
                        int y = -x;
                        System.out.println(--y);
                        int z = y;
                        System.out.println(++z);
                    }
                }
                """));
    }

    @Test
    public void postfixIncrementValue() throws Exception {
        // reference: javac prints 5, 6, 6 (x-- returns the OLD value)
        assertEquals("5\n6\n6\n", compileAndRun("Post", """
                public class Post {
                    public static void main(String[] args) {
                        int x = 5;
                        System.out.println(x++);
                        System.out.println(x);
                        int y = x--;
                        System.out.println(y);
                    }
                }
                """));
    }

    // ------------------------------------------------------------------
    // Control flow

    @Test
    public void ifElseChain() throws Exception {
        assertEquals("B\n", compileAndRun("Grade", """
                public class Grade {
                    public static void main(String[] args) {
                        int grade = 85;
                        if (grade >= 90) {
                            System.out.println("A");
                        } else if (grade >= 80) {
                            System.out.println("B");
                        } else {
                            System.out.println("C");
                        }
                    }
                }
                """));
    }

    @Test
    public void whileLoop() throws Exception {
        assertEquals("0\n1\n2\n3\n4\n", compileAndRun("Wh", """
                public class Wh {
                    public static void main(String[] args) {
                        int i = 0;
                        while (i < 5) {
                            System.out.println(i);
                            i = i + 1;
                        }
                    }
                }
                """));
    }

    @Test
    public void doWhileLoop() throws Exception {
        assertEquals("3\n", compileAndRun("DoW", """
                public class DoW {
                    public static void main(String[] args) {
                        int count = 0;
                        do {
                            count = count + 1;
                        } while (count < 3);
                        System.out.println(count);
                    }
                }
                """));
    }

    @Test
    public void forLoopSum() throws Exception {
        assertEquals("55\n", compileAndRun("Sum", """
                public class Sum {
                    public static void main(String[] args) {
                        int total = 0;
                        for (int i = 1; i <= 10; i++) {
                            total = total + i;
                        }
                        System.out.println(total);
                    }
                }
                """));
    }

    @Test
    public void breakAndContinue() throws Exception {
        assertEquals("1\n2\n4\n", compileAndRun("Brk", """
                public class Brk {
                    public static void main(String[] args) {
                        for (int i = 1; i <= 10; i++) {
                            if (i == 3) {
                                continue;
                            }
                            if (i == 5) {
                                break;
                            }
                            System.out.println(i);
                        }
                    }
                }
                """));
    }

    @Test
    public void switchStatement() throws Exception {
        assertEquals("Wednesday\n", compileAndRun("Sw", """
                public class Sw {
                    public static void main(String[] args) {
                        int day = 3;
                        switch (day) {
                            case 1: System.out.println("Monday"); break;
                            case 3: System.out.println("Wednesday"); break;
                            default: System.out.println("Other"); break;
                        }
                    }
                }
                """));
    }

    @Test
    public void switchDefaultCase() throws Exception {
        assertEquals("Other\n", compileAndRun("SwD", """
                public class SwD {
                    public static void main(String[] args) {
                        int day = 9;
                        switch (day) {
                            case 1: System.out.println("Monday"); break;
                            default: System.out.println("Other"); break;
                        }
                    }
                }
                """));
    }

    @Test
    public void ternaryExpression() throws Exception {
        // 55 is odd: (55 % 2 == 0) is false; javac agrees
        assertEquals("false\n4\n", compileAndRun("Ter", """
                public class Ter {
                    public static void main(String[] args) {
                        int total = 55;
                        boolean even = (total % 2 == 0) ? true : false;
                        System.out.println(even);
                        int y = 2;
                        int z = y > 0 && y < 10 ? y * 2 : 0;
                        System.out.println(z);
                    }
                }
                """));
    }

    @Test
    public void shortCircuitOperators() throws Exception {
        assertEquals("true\nfalse\ntrue\n", compileAndRun("Sc", """
                public class Sc {
                    public static void main(String[] args) {
                        int a = 5;
                        boolean r1 = a > 0 && a < 10;
                        System.out.println(r1);
                        boolean r2 = a < 0 || a > 100;
                        System.out.println(r2);
                        boolean r3 = a > 0 || a > 100;
                        System.out.println(r3);
                    }
                }
                """));
    }

    @Test
    public void compoundAssignmentAndIncrement() throws Exception {
        assertEquals("15\n16\n40\n", compileAndRun("Comp", """
                public class Comp {
                    public static void main(String[] args) {
                        int x = 10;
                        x += 5;
                        System.out.println(x);
                        x++;
                        System.out.println(x);
                        int y = 5;
                        y *= 8;
                        System.out.println(y);
                    }
                }
                """));
    }

    @Test
    public void stringConcatenationWithLocals() throws Exception {
        assertEquals("loop 0\nloop 1\nloop 2\n", compileAndRun("Cat", """
                public class Cat {
                    public static void main(String[] args) {
                        int i = 0;
                        while (i < 3) {
                            System.out.println("loop " + i);
                            i = i + 1;
                        }
                    }
                }
                """));
    }

    @Test
    public void mixedProgram() throws Exception {
        assertEquals("55\nB\nfalse\n15\n16\n4\n", compileAndRun("Mix", """
                public class Mix {
                    public static void main(String[] args) {
                        int total = 0;
                        for (int i = 1; i <= 10; i++) {
                            total = total + i;
                        }
                        System.out.println(total);
                        int grade = 85;
                        if (grade >= 90) {
                            System.out.println("A");
                        } else if (grade >= 80) {
                            System.out.println("B");
                        } else {
                            System.out.println("C");
                        }
                        boolean even = (total % 2 == 0) ? true : false;
                        System.out.println(even);
                        int x = 10;
                        x += 5;
                        System.out.println(x);
                        x++;
                        System.out.println(x);
                        int y = 2;
                        int z = y > 0 && y < 10 ? y * 2 : 0;
                        System.out.println(z);
                    }
                }
                """));
    }

    // ------------------------------------------------------------------
    // Scope and error cases

    @Test
    public void scopeErrorDuplicateLocal() throws IOException {
        CompilationResult result = compileExpectingError("""
                public class Bad {
                    public static void main(String[] args) {
                        int x = 1;
                        int x = 2;
                    }
                }
                """);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.message().contains("duplicate local variable")));
    }

    @Test
    public void definiteAssignmentError() throws IOException {
        CompilationResult result = compileExpectingError("""
                public class Bad {
                    public static void main(String[] args) {
                        int x;
                        System.out.println(x);
                    }
                }
                """);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.message().contains("might not have been initialized")));
    }

    @Test
    public void typeMismatchError() throws IOException {
        CompilationResult result = compileExpectingError("""
                public class Bad {
                    public static void main(String[] args) {
                        int x = "hello";
                    }
                }
                """);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.message().contains("cannot assign")));
    }

    @Test
    public void conditionMustBeBoolean() throws IOException {
        CompilationResult result = compileExpectingError("""
                public class Bad {
                    public static void main(String[] args) {
                        int x = 5;
                        if (x + 1) {
                            System.out.println("hi");
                        }
                    }
                }
                """);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream()
                .anyMatch(d -> d.message().contains("condition must be boolean")));
    }

    @Test
    public void unknownVariable() throws IOException {
        CompilationResult result = compileExpectingError("""
                public class Bad {
                    public static void main(String[] args) {
                        System.out.println(missing);
                    }
                }
                """);
        assertFalse(result.success());
        List<Diagnostic> errors = result.diagnostics();
        assertTrue(errors.stream().anyMatch(d ->
                d.severity() == DiagnosticSeverity.ERROR
                        && d.message().contains("cannot be resolved")));
    }

    @Test
    public void parserTernaryAndCompound() throws IOException {
        // parsed and compiled fine: compound assignment + ternary
        CompilationResult result = compileExpectingError("""
                public class Ok {
                    public static void main(String[] args) {
                        int x = 1;
                        x *= 3;
                        int y = x > 2 ? 10 : 20;
                        System.out.println(y);
                    }
                }
                """);
        assertTrue("should compile: " + diagnosticsOf(result), result.success());
    }
}
