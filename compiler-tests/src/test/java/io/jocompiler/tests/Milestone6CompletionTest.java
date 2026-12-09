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

/** M6 completion tests: interfaces, switch expressions, records. */
public class Milestone6CompletionTest {

    private String compileAndRun(String mainClass, String... sources) throws Exception {
        JavaCompiler compiler = JoCompiler.create();
        SourceManager sourceManager = new SourceManager();
        Path outputDir = Files.createTempDirectory("jo-m6c");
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
        if (index == -1) {
            index = source.indexOf("record ");
        }
        if (index == -1) {
            index = source.indexOf("interface ");
        }
        String keyword = source.substring(index, index + source.charAt(index) == 'i' ? 10 : 7).trim();
        int keywordLen = keyword.length();
        int start = index + keywordLen;
        int end = start;
        while (end < source.length() && Character.isJavaIdentifierPart(source.charAt(end))) {
            end++;
        }
        return source.substring(start, end);
    }

    // ------------------------------------------------------------------
    // Interfaces

    @Test
    public void interfaceDeclarationAndImplementation() throws Exception {
        assertEquals("bonjour monde\n", compileAndRun("Main", """
                public interface Greeter {
                    String greet(String name);
                }
                """, """
                public class Fr implements Greeter {
                    public String greet(String name) {
                        return "bonjour " + name;
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Greeter g = new Fr();
                        System.out.println(g.greet("monde"));
                    }
                }
                """));
    }

    @Test
    public void interfaceDefaultNotNeededDispatchWorks() throws Exception {
        // interface reference passed as a parameter: dispatch through invokeinterface
        assertEquals("miaou\nouaf\n", compileAndRun("Main", """
                public interface Animal {
                    String cry();
                }
                """, """
                public class Cat implements Animal {
                    public String cry() {
                        return "miaou";
                    }
                }
                """, """
                public class Dog implements Animal {
                    public String cry() {
                        return "ouaf";
                    }
                }
                """, """
                public class Main {
                    public static void main(String[] args) {
                        Animal a = new Cat();
                        System.out.println(a.cry());
                        a = new Dog();
                        System.out.println(a.cry());
                    }
                }
                """));
    }

    // ------------------------------------------------------------------
    // Switch expressions

    @Test
    public void switchExpressionInt() throws Exception {
        assertEquals("20\nmany\n", compileAndRun("SwE", """
                public class SwE {
                    public static void main(String[] args) {
                        int x = 2;
                        int r = switch (x) {
                            case 1 -> 10;
                            case 2 -> 20;
                            default -> 0;
                        };
                        System.out.println(r);
                        String label = switch (x) {
                            case 1 -> "one";
                            default -> "many";
                        };
                        System.out.println(label);
                    }
                }
                """));
    }

    @Test
    public void switchExpressionEnumExhaustive() throws Exception {
        assertEquals("vert\n", compileAndRun("SwC", """
                public enum Color {
                    RED, GREEN, BLUE
                }
                """, """
                public class SwC {
                    public static void main(String[] args) {
                        Color c = Color.GREEN;
                        String name = switch (c) {
                            case RED -> "rouge";
                            case GREEN -> "vert";
                            case BLUE -> "bleu";
                        };
                        System.out.println(name);
                    }
                }
                """));
    }

    // ------------------------------------------------------------------
    // Records

    @Test
    public void recordAccessorsAndToString() throws Exception {
        assertEquals("3\n4\nPoint[x=3, y=4]\n", compileAndRun("Use", """
                public record Point(int x, int y) {
                }
                """, """
                public class Use {
                    public static void main(String[] args) {
                        Point p = new Point(3, 4);
                        System.out.println(p.x());
                        System.out.println(p.y());
                        System.out.println(p.toString());
                    }
                }
                """));
    }

    @Test
    public void recordEqualsAndHashCode() throws Exception {
        assertEquals("true\nfalse\ntrue\n", compileAndRun("Use", """
                public record Point(int x, int y) {
                }
                """, """
                public class Use {
                    public static void main(String[] args) {
                        Point p = new Point(3, 4);
                        Point q = new Point(3, 4);
                        Point r = new Point(5, 6);
                        System.out.println(p.equals(q));
                        System.out.println(p.equals(r));
                        System.out.println(p.hashCode() == q.hashCode());
                    }
                }
                """));
    }

    @Test
    public void recordWithStringComponent() throws Exception {
        assertEquals("Alice\nPerson[name=Alice, age=30]\n", compileAndRun("Use", """
                public record Person(String name, int age) {
                }
                """, """
                public class Use {
                    public static void main(String[] args) {
                        Person p = new Person("Alice", 30);
                        System.out.println(p.name());
                        System.out.println(p.toString());
                    }
                }
                """));
    }
}
