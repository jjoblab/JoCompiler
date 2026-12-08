package io.jocompiler.classpath;

import java.io.IOException;

/**
 * One classpath entry able to serve raw class-file bytes.
 *
 * <p>Entries are read-only providers; they never execute or load classes
 * into the JVM.</p>
 */
public interface ClasspathEntry extends AutoCloseable {

    /** Human-readable description for diagnostics. */
    String description();

    /** True when the entry contains a class of that internal name. */
    boolean hasClass(String internalName);

    /**
     * Raw bytes of the class file, or null when the entry does not contain
     * the class.
     */
    byte[] classBytes(String internalName) throws IOException;

    @Override
    void close();
}
