package io.jocompiler.classpath;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Classpath engine tests: jrt:/ reading and class-file parsing. */
public class ClasspathTest {

    @Test
    public void readsJavaLangObject() throws IOException {
        ClasspathManager manager = new ClasspathManager();
        manager.addEntry(new JdkClasspathEntry());
        ClassMetadata object = manager.lookup("java/lang/Object");
        assertNotNull(object);
        assertEquals("java/lang/Object", object.internalName());
        assertNull(object.superName());
        assertTrue(object.methods().size() > 5); // equals, hashCode, toString...
        manager.close();
    }

    @Test
    public void readsSystemAndPrintStream() throws IOException {
        ClasspathManager manager = new ClasspathManager();
        manager.addEntry(new JdkClasspathEntry());
        ClassMetadata system = manager.lookup("java/lang/System");
        assertNotNull(system);
        assertNotNull(system.findField("out"));
        assertNotNull(system.findField("err"));
        assertNotNull(system.findField("in"));

        ClassMetadata printStream = manager.lookup("java/io/PrintStream");
        assertNotNull(printStream);
        assertNotNull(printStream.findMethod("println", "(Ljava/lang/String;)V"));
        assertNotNull(printStream.findMethod("println", "()V"));
        manager.close();
    }

    @Test
    public void unknownClassIsNull() throws IOException {
        ClasspathManager manager = new ClasspathManager();
        manager.addEntry(new JdkClasspathEntry());
        assertNull(manager.lookup("java/lang/NoSuchClassHere"));
        manager.close();
    }

    @Test
    public void memberFlagsAreParsed() throws IOException {
        ClasspathManager manager = new ClasspathManager();
        manager.addEntry(new JdkClasspathEntry());
        ClassMetadata system = manager.lookup("java/lang/System");
        ClassMetadata.Member out = system.findField("out");
        assertNotNull(out);
        assertTrue(out.isPublic());
        assertTrue(out.isStatic());
        assertEquals("Ljava/io/PrintStream;", out.descriptor());
        manager.close();
    }

    @Test
    public void malformedClassBytesAreSkipped() throws IOException {
        ClasspathManager manager = new ClasspathManager();
        // garbage bytes: the reader must throw, the manager must not explode
        boolean threw = false;
        try {
            new ClassFileReader().read(new byte[]{1, 2, 3, 4});
        } catch (IOException expected) {
            threw = true;
        }
        assertTrue(threw);
        manager.close();
    }
}
