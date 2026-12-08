package io.jocompiler.classpath;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Classpath entry backed by in-memory class bytes: the classes produced
 * during the current compilation, offered to the semantic engine for the
 * units compiled afterwards.
 */
public final class InMemoryClasspathEntry implements ClasspathEntry {

    private final Map<String, byte[]> classes = new ConcurrentHashMap<>();

    /** Registers a compiled class so following units can resolve it. */
    public void register(String internalName, byte[] bytes) {
        classes.put(internalName, bytes);
    }

    @Override
    public String description() {
        return "in-memory compilation units";
    }

    @Override
    public boolean hasClass(String internalName) {
        return classes.containsKey(internalName);
    }

    @Override
    public byte[] classBytes(String internalName) {
        return classes.get(internalName);
    }

    @Override
    public void close() {
        classes.clear();
    }
}
