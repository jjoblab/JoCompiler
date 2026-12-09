package io.jocompiler.tests;

import io.jocompiler.api.CompilationRequest;
import io.jocompiler.api.CompilationResult;
import io.jocompiler.api.JavaCompiler;
import io.jocompiler.api.source.SourceManager;
import io.jocompiler.cli.JoCompiler;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * M5 end-to-end tests: generics with erasure, boxing, casts and the
 * diamond operator — all executed under -Xverify:all.
 */
public class Milestone5Test {

    private String compileAndRun(String mainClass, String... sources) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sourceManager = new SourceManager();
        Path outputDir = Files.createTempDirectory("jo-m5");
        CompilationRequest.Builder builder = CompilationRequest.builder()
                .outputDirectory(outputDir);
        for (String source : sources) {
            String className = classNameOf(source);
            builder.addSource(sourceManager.virtual(className + ".java", source));
        }
        CompilationResult result = compiler.compile(builder.build());
        assertTrue("compilation failed: " + result.diagnostics(), result.success());
        ProcessBuilder pb = new ProcessBuilder(
                System.getProperty("java.home") + "/bin/java", "-Xverify:all",
                "-cp", outputDir.toAbsolutePath().toString(), mainClass);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        process.getInputStream().transferTo(output);
        int code = process.waitFor();
        return code == 0 ? output.toString() : "[exit " + code + "]\n" + output;
    }

    private String classNameOf(String source) {
        int index = source.indexOf("class ");
        int start = index + "class ".length();
        int end = start;
        while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
            end++;
        }
        return source.substring(start, end);
    }

    @Test
    public void genericUserClass() throws Exception {
        assertEquals("hi\nyo\n", compileAndRun("Main", """
                public class Box<T> {
                    private T value;

                    public Box(T start) {
                        value = start;
                    }

                    public T get() {
                        return value;
                    }

                    public void set(T newValue) {
                        value = newValue;
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Box<String> b = new Box<>("hi");
                        System.out.println(b.get());
                        b.set("yo");
                        System.out.println(b.get());
                    }
                }
                """));
    }

    @Test
    public void genericBoxing() throws Exception {
        assertEquals("42\n", compileAndRun("Main", """
                public class Box<T> {
                    private T value;

                    public Box(T start) {
                        value = start;
                    }

                    public T get() {
                        return value;
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Box<Integer> n = new Box<>(42);
                        System.out.println(n.get());
                    }
                }
                """));
    }

    @Test
    public void arrayListUsage() throws Exception {
        assertEquals("hello\nworld\n2\n", compileAndRun("Gen", """
                public class Gen {
                    public static void main(String[] args) {
                        java.util.ArrayList<String> list = new java.util.ArrayList<>();
                        list.add("hello");
                        list.add("world");
                        System.out.println(list.get(0));
                        System.out.println(list.get(1));
                        System.out.println(list.size());
                    }
                }
                """));
    }

    @Test
    public void arrayListGenericGetWithCast() throws Exception {
        assertEquals("hello\n1\n", compileAndRun("Gen2", """
                public class Gen2 {
                    public static void main(String[] args) {
                        java.util.ArrayList<String> list = new java.util.ArrayList<>();
                        list.add("hello");
                        String s = list.get(0);
                        System.out.println(s);
                        int n = list.size();
                        System.out.println(n);
                    }
                }
                """));
    }

    @Test
    public void twoTypeParameters() throws Exception {
        assertEquals("5\nhello\n", compileAndRun("Main", """
                public class Pair<A, B> {
                    private A first;
                    private B second;

                    public Pair(A first, B second) {
                        this.first = first;
                        this.second = second;
                    }

                    public A getFirst() {
                        return first;
                    }

                    public B getSecond() {
                        return second;
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Pair<Integer, String> p = new Pair<>(5, "hello");
                        System.out.println(p.getFirst());
                        System.out.println(p.getSecond());
                    }
                }
                """));
    }
}
