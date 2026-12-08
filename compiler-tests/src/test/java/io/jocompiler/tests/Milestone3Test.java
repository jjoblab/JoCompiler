package io.jocompiler.tests;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.source.SourceManager;
import io.jocompiler.api.source.SourceSnapshot;
import io.jocompiler.cli.JoCompiler;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * M3 end-to-end tests: this, instance fields, constructors, new,
 * inheritance, virtual dispatch, multiple classes per compilation.
 */
public class Milestone3Test {

    /** Compiles several sources together and runs the given main class. */
    private String compileAndRun(String mainClass, String... sources) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sourceManager = new SourceManager();
        Path outputDir = Files.createTempDirectory("jo-m3");
        CompilationRequest.Builder builder = CompilationRequest.builder()
                .outputDirectory(outputDir);
        for (String source : sources) {
            String className = classNameOf(source);
            builder.addSource(sourceManager.virtual(className + ".java", source));
        }
        CompilationResult result = compiler.compile(builder.build());
        assertTrue("compilation failed: " + diagnosticsOf(result), result.success());
        return runJava(outputDir, mainClass);
    }

    private String classNameOf(String source) {
        // first "class X" occurrence
        int index = source.indexOf("class ");
        int start = index + "class ".length();
        int end = start;
        while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
            end++;
        }
        return source.substring(start, end);
    }

    private String diagnosticsOf(CompilationResult result) {
        StringBuilder sb = new StringBuilder();
        for (var d : result.diagnostics()) {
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

    // ------------------------------------------------------------------
    // Instances and fields

    @Test
    public void pointClass() throws Exception {
        assertEquals("3\n4\n13\n24\n", compileAndRun("Point", """
                public class Point {
                    private int x;
                    private int y;

                    public Point(int startX, int startY) {
                        x = startX;
                        y = startY;
                    }

                    public int getX() { return x; }
                    public int getY() { return y; }

                    public void moveBy(int dx, int dy) {
                        x = x + dx;
                        y = y + dy;
                    }

                    public static void main(String[] args) {
                        Point p = new Point(3, 4);
                        System.out.println(p.getX());
                        System.out.println(p.getY());
                        p.moveBy(10, 20);
                        System.out.println(p.getX());
                        System.out.println(p.getY());
                    }
                }
                """));
    }

    @Test
    public void thisExpression() throws Exception {
        assertEquals("5\n", compileAndRun("Counter", """
                public class Counter {
                    private int value;

                    public Counter(int start) {
                        this.value = start;
                    }

                    public int get() {
                        return this.value;
                    }

                    public static void main(String[] args) {
                        Counter c = new Counter(5);
                        System.out.println(c.get());
                    }
                }
                """));
    }

    @Test
    public void implicitThisCall() throws Exception {
        // reference: javac prints 14 (add(2) + add(2) = 7 + 7)
        assertEquals("14\n", compileAndRun("Calc", """
                public class Calc {
                    private int base;

                    public Calc(int base) {
                        this.base = base;
                    }

                    public int add(int other) {
                        return base + other;
                    }

                    public int twice(int other) {
                        return add(other) + add(other);
                    }

                    public static void main(String[] args) {
                        Calc c = new Calc(5);
                        System.out.println(c.twice(2));
                    }
                }
                """));
    }

    @Test
    public void fieldInitializers() throws Exception {
        assertEquals("10\n7\n", compileAndRun("Init", """
                public class Init {
                    private int x = 10;
                    private int y = 3;

                    public Init() {
                        y = y + 4;
                    }

                    public static void main(String[] args) {
                        Init i = new Init();
                        System.out.println(i.x);
                        System.out.println(i.y);
                    }
                }
                """));
    }

    // ------------------------------------------------------------------
    // Inheritance

    @Test
    public void inheritanceAndOverride() throws Exception {
        assertEquals("...\nWoof!\nWoof!\ndone\n", compileAndRun("Main", """
                public class Animal {
                    protected String name;

                    public Animal(String startName) {
                        name = startName;
                    }

                    public String speak() {
                        return "...";
                    }
                }
                """, """
                public class Dog extends Animal {
                    public Dog(String startName) {
                        super(startName);
                    }

                    public String speak() {
                        return "Woof!";
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Animal a = new Animal("generic");
                        Dog d = new Dog("Rex");
                        System.out.println(a.speak());
                        System.out.println(d.speak());
                        Animal ref = d;
                        System.out.println(ref.speak());
                        System.out.println("done");
                    }
                }
                """));
    }

    @Test
    public void inheritedMembers() throws Exception {
        assertEquals("Rex\n", compileAndRun("Main", """
                public class Animal {
                    protected String name;

                    public Animal(String startName) {
                        name = startName;
                    }

                    public String getName() {
                        return name;
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Animal a = new Animal("Rex");
                        System.out.println(a.getName());
                    }
                }
                """));
    }

    @Test
    public void threeLevelHierarchy() throws Exception {
        assertEquals("A\nB\nC\n", compileAndRun("Main", """
                public class A {
                    public String who() { return "A"; }
                }
                """, """
                public class B extends A {
                    public String who() { return "B"; }
                }
                """, """
                public class C extends B {
                    public String who() { return "C"; }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println(new A().who());
                        System.out.println(new B().who());
                        System.out.println(new C().who());
                    }
                }
                """));
    }

    // ------------------------------------------------------------------
    // Error cases

    @Test
    public void unknownFieldError() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Bad.java", """
                public class Bad {
                    private int x;
                    public int get() { return z; }
                }
                """);
        CompilationResult result = compiler.compile(CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jo-m3"))
                .build());
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.message().contains("cannot be resolved")));
    }

    @Test
    public void missingConstructorError() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Bad.java", """
                public class Bad {
                    public int x = 1;
                }
                """);
        // instantiating Bad requires a constructor — compile the usage too
        SourceSnapshot usage = sources.virtual("Use.java", """
                public class Use {
                    public static void main(String[] args) {
                        Bad b = new Bad(42);
                    }
                }
                """);
        CompilationResult result = compiler.compile(CompilationRequest.builder()
                .addSource(snapshot)
                .addSource(usage)
                .outputDirectory(Files.createTempDirectory("jo-m3"))
                .build());
        // Bad compiles (default ctor exists); the usage with an argument fails
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.message().contains("constructor")));
    }

    @Test
    public void staticContextThisError() throws IOException {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sources = new SourceManager();
        SourceSnapshot snapshot = sources.virtual("Bad.java", """
                public class Bad {
                    private int x = 5;
                    public static int get() { return this.x; }
                }
                """);
        CompilationResult result = compiler.compile(CompilationRequest.builder()
                .addSource(snapshot)
                .outputDirectory(Files.createTempDirectory("jo-m3"))
                .build());
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(d ->
                d.message().contains("'this' cannot be used in a static context")));
    }

    @Test
    public void overrideStillDispatchesVirtual() throws Exception {
        assertEquals("sub\n", compileAndRun("Main", """
                public class Base {
                    public String name() { return "base"; }
                }
                """, """
                public class Sub extends Base {
                    public String name() { return "sub"; }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Base b = new Sub();
                        System.out.println(b.name());
                    }
                }
                """));
    }
}
