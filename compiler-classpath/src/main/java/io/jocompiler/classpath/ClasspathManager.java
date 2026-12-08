package io.jocompiler.classpath;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves class metadata across a list of classpath entries.
 *
 * <p>Metadata is parsed lazily (one class at a time) and cached with a
 * bounded size; nothing is ever executed or given to the JVM's class
 * loaders.</p>
 */
public final class ClasspathManager {

    private final List<ClasspathEntry> entries = new ArrayList<>();
    private final Map<String, ClassMetadata> cache = new LinkedHashMap<>();
    private static final int MAX_CACHE = 512;

    private final ClassFileReader reader = new ClassFileReader();

    /** Adds a classpath entry (first added, first searched). */
    public synchronized void addEntry(ClasspathEntry entry) {
        entries.add(entry);
    }

    /**
     * Looks up one class; returns null when absent from every entry.
     */
    public synchronized ClassMetadata lookup(String internalName) throws IOException {
        ClassMetadata cached = cache.get(internalName);
        if (cached != null) {
            return cached;
        }
        for (ClasspathEntry entry : entries) {
            byte[] bytes = entry.classBytes(internalName);
            if (bytes == null) {
                continue;
            }
            try {
                ClassMetadata metadata = reader.read(bytes);
                if (!metadata.internalName().equals(internalName)) {
                    // entry served a different class: keep looking
                    continue;
                }
                remember(internalName, metadata);
                return metadata;
            } catch (IOException malformed) {
                // Robust malformed-archive handling: skip the entry.
                continue;
            }
        }
        return null;
    }

    private void remember(String internalName, ClassMetadata metadata) {
        cache.put(internalName, metadata);
        if (cache.size() > MAX_CACHE) {
            // Evict the oldest inserted entry (LRU approximation on a
            // linked map in insertion order).
            String oldest = cache.keySet().iterator().next();
            cache.remove(oldest);
        }
    }

    /** Frees every entry and clears the cache. */
    public synchronized void close() {
        for (ClasspathEntry entry : entries) {
            entry.close();
        }
        entries.clear();
        cache.clear();
    }
}
