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

/** M6 end-to-end tests: enums, switch over enums, instanceof patterns. */
public class Milestone6Test {

    private String compileAndRun(String mainClass, String... sources) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sourceManager = new SourceManager();
        Path outputDir = Files.createTempDirectory("jo-m6");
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
        if (index == -1) {
            index = source.indexOf("enum ");
        }
        int start = index + "class ".length();
        int end = start;
        while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
            end++;
        }
        return source.substring(start, end);
    }

    @Test
    public void enumBasics() throws Exception {
        assertEquals("0\n1\n2\n3\nGREEN\n", compileAndRun("Main", """
                public enum Color {
                    RED, GREEN, BLUE
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println(Color.RED.ordinal());
                        System.out.println(Color.GREEN.ordinal());
                        System.out.println(Color.BLUE.ordinal());
                        Color[] all = Color.values();
                        System.out.println(all.length);
                        System.out.println(Color.valueOf("GREEN"));
                    }
                }
                """));
    }

    @Test
    public void enumSwitch() throws Exception {
        assertEquals("green\n", compileAndRun("Sw", """
                public enum Color {
                    RED, GREEN, BLUE
                }
                """, """
                public class Sw {
                    public static void main(String[] args) {
                        Color c = Color.GREEN;
                        switch (c) {
                            case RED: System.out.println("red"); break;
                            case GREEN: System.out.println("green"); break;
                            case BLUE: System.out.println("blue"); break;
                        }
                    }
                }
                """));
    }

    @Test
    public void enumSwitchDefault() throws Exception {
        assertEquals("other\n", compileAndRun("Sw", """
                public enum Color {
                    RED, GREEN, BLUE
                }
                """, """
                public class Sw {
                    public static void main(String[] args) {
                        Color c = Color.valueOf("BLUE");
                        switch (c) {
                            case RED: System.out.println("red"); break;
                            default: System.out.println("other"); break;
                        }
                    }
                }
                """));
    }

    @Test
    public void enumReverseOrderCompilation() throws Exception {
        // Main comes before Color alphabetically: the two-pass engine resolves it
        assertEquals("0\n", compileAndRun("Main", """
                public class Main {
                    public static void main(String[] args) {
                        System.out.println(Color.RED.ordinal());
                    }
                }
                """, """
                public enum Color {
                    RED, GREEN, BLUE
                }
                """));
    }

    @Test
    public void instanceofPlain() throws Exception {
        assertEquals("is string\ntrue\n", compileAndRun("Pat", """
                public class Pat {
                    public static void main(String[] args) {
                        Object o = "hello";
                        if (o instanceof String) {
                            System.out.println("is string");
                        }
                        System.out.println(o instanceof String);
                    }
                }
                """));
    }

    @Test
    public void instanceofPatternBinding() throws Exception {
        assertEquals("5\n", compileAndRun("Pat", """
                public class Pat {
                    public static void main(String[] args) {
                        Object o = "hello";
                        if (o instanceof String s) {
                            System.out.println(s.length());
                        }
                    }
                }
                """));
    }

    @Test
    public void instanceofPatternNegative() throws Exception {
        assertEquals("no\n", compileAndRun("Pat", """
                public class Pat {
                    public static void main(String[] args) {
                        Object o = Integer.valueOf(42);
                        if (o instanceof String s) {
                            System.out.println(s.length());
                        } else {
                            System.out.println("no");
                        }
                    }
                }
                """));
    }
}
