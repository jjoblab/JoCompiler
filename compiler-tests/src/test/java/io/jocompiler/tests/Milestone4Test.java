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

/** M4 end-to-end tests: arrays, exceptions, foreach, overloading. */
public class Milestone4Test {

    private String compileAndRun(String className, String source) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sourceManager = new SourceManager();
        Path outputDir = Files.createTempDirectory("jo-m4");
        CompilationResult result = compiler.compile(CompilationRequest.builder()
                .addSource(sourceManager.virtual(className + ".java", source))
                .outputDirectory(outputDir)
                .build());
        assertTrue("compilation failed: " + result.diagnostics(), result.success());
        ProcessBuilder pb = new ProcessBuilder(
                System.getProperty("java.home") + "/bin/java", "-Xverify:all",
                "-cp", outputDir.toAbsolutePath().toString(), className);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        process.getInputStream().transferTo(output);
        int code = process.waitFor();
        return code == 0 ? output.toString() : "[exit " + code + "]\n" + output;
    }

    @Test
    public void intArrays() throws Exception {
        assertEquals("30\nalpha\n3\n", compileAndRun("Arrays", """
                public class Arrays {
                    public static void main(String[] args) {
                        int[] numbers = new int[5];
                        for (int i = 0; i < numbers.length; i++) {
                            numbers[i] = i * i;
                        }
                        int sum = 0;
                        for (int i = 0; i < numbers.length; i++) {
                            sum = sum + numbers[i];
                        }
                        System.out.println(sum);
                        String[] names = new String[3];
                        names[0] = "alpha";
                        System.out.println(names[0]);
                        System.out.println(names.length);
                    }
                }
                """));
    }

    @Test
    public void tryCatchThrow() throws Exception {
        assertEquals("before\ncaught\nafter\n", compileAndRun("Exc", """
                public class Exc {
                    public static void main(String[] args) {
                        try {
                            System.out.println("before");
                            throw new RuntimeException("boom");
                        } catch (RuntimeException e) {
                            System.out.println("caught");
                        }
                        System.out.println("after");
                    }
                }
                """));
    }

    @Test
    public void tryFinally() throws Exception {
        assertEquals("try\nfinally\ndone\ncaught\nfin2\n", compileAndRun("Fin", """
                public class Fin {
                    public static void main(String[] args) {
                        try {
                            System.out.println("try");
                        } finally {
                            System.out.println("finally");
                        }
                        System.out.println("done");
                        try {
                            throw new RuntimeException("bang");
                        } catch (RuntimeException e) {
                            System.out.println("caught");
                        } finally {
                            System.out.println("fin2");
                        }
                    }
                }
                """));
    }

    @Test
    public void forEachLoop() throws Exception {
        assertEquals("100\n10\n20\n40\n", compileAndRun("Each", """
                public class Each {
                    public static void main(String[] args) {
                        int[] data = new int[4];
                        data[0] = 10;
                        data[1] = 20;
                        data[2] = 30;
                        data[3] = 40;
                        int total = 0;
                        for (int v : data) {
                            total = total + v;
                        }
                        System.out.println(total);
                        for (int v : data) {
                            if (v == 30) {
                                continue;
                            }
                            System.out.println(v);
                        }
                    }
                }
                """));
    }

    @Test
    public void methodOverloading() throws Exception {
        assertEquals("7\n9\n", compileAndRun("Ovl", """
                public class Ovl {
                    public static int max(int a, int b) {
                        if (a > b) {
                            return a;
                        }
                        return b;
                    }

                    public static int max(int a, int b, int c) {
                        return max(max(a, b), c);
                    }

                    public static void main(String[] args) {
                        System.out.println(max(3, 7));
                        System.out.println(max(3, 7, 9));
                    }
                }
                """));
    }

    @Test
    public void arrayAsFieldAndParameter() throws Exception {
        // reference: javac prints 1, 2, 6 (sum of 1+2+3)
        assertEquals("1\n2\n6\n", compileAndRun("Arr", """
                public class Arr {
                    private int[] items = new int[3];

                    public Arr() {
                        items[0] = 1;
                        items[1] = 2;
                        items[2] = 3;
                    }

                    public int sum(int[] values) {
                        int total = 0;
                        for (int v : values) {
                            total = total + v;
                        }
                        return total;
                    }

                    public static void main(String[] args) {
                        Arr a = new Arr();
                        System.out.println(a.items[0]);
                        System.out.println(a.items[1]);
                        System.out.println(a.sum(a.items));
                    }
                }
                """));
    }
}
