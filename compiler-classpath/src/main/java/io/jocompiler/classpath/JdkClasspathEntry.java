package io.jocompiler.classpath;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Classpath entry for the JDK runtime image, read through the {@code jrt:/}
 * file system — the replacement of {@code rt.jar} since Java 9.
 *
 * <p>Class files inside the image are located by directory lookup in
 * {@code /modules/<module>/<package>/<Class>.class} and parsed by our own
 * {@link ClassFileReader}: no class is executed and none is loaded through
 * the JVM's own class loaders. When several modules contain the same class
 * name the first hit in alphabetical module order wins (java.* modules
 * take priority over jdk.* ones in practice because of that order).</p>
 */
public final class JdkClasspathEntry implements ClasspathEntry {

    private final FileSystem jrt;
    private final Map<String, byte[]> cache = new HashMap<>();
    private final java.util.List<Path> moduleDirs;

    /** Opens the JDK runtime image of the running JVM. */
    public JdkClasspathEntry() throws IOException {
        Map<String, Object> env = new HashMap<>();
        this.jrt = FileSystems.newFileSystem(java.net.URI.create("jrt:/"), env);
        this.moduleDirs = discoverModuleDirs();
    }

    @Override
    public String description() {
        return "jrt:/ (JDK runtime image)";
    }

    @Override
    public boolean hasClass(String internalName) {
        return findPath(internalName) != null;
    }

    @Override
    public byte[] classBytes(String internalName) throws IOException {
        synchronized (cache) {
            byte[] cached = cache.get(internalName);
            if (cached != null) {
                return cached;
            }
        }
        Path path = findPath(internalName);
        if (path == null) {
            return null;
        }
        byte[] bytes = Files.readAllBytes(path);
        synchronized (cache) {
            cache.put(internalName, bytes);
        }
        return bytes;
    }

    /**
     * Locates the class file by probing each module directory under
     * {@code /modules}. The module list is read once and cached.
     */
    private Path findPath(String internalName) {
        String relative = internalName + ".class";
        synchronized (moduleDirs) {
            for (Path moduleDir : moduleDirs) {
                Path candidate = moduleDir.resolve(relative);
                if (Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private java.util.List<Path> discoverModuleDirs() {
        java.util.List<Path> dirs = new java.util.ArrayList<>();
        try (java.util.stream.Stream<Path> modules = Files.list(jrt.getPath("/modules"))) {
            modules.sorted().forEach(dirs::add);
        } catch (IOException e) {
            // jrt:/ without module listing: fall back to java.base only.
            dirs.add(jrt.getPath("/modules", "java.base"));
        }
        return java.util.List.copyOf(dirs);
    }

    @Override
    public void close() {
        // Nothing to close on jrt:/ — it is the JVM's own view.
    }
}
