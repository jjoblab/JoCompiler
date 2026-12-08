package io.jocompiler.classpath;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Classpath entry backed by a directory of {@code .class} files laid out
 * by package (a compiler output directory, for instance).
 */
public final class DirectoryClasspathEntry implements ClasspathEntry {
    private final Path root;

    public DirectoryClasspathEntry(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    public String description() {
        return root.toString();
    }

    private Path pathOf(String internalName) {
        return root.resolve(internalName + ".class").normalize();
    }

    @Override
    public boolean hasClass(String internalName) {
        Path p = pathOf(internalName);
        return Files.isRegularFile(p);
    }

    @Override
    public byte[] classBytes(String internalName) throws IOException {
        Path p = pathOf(internalName);
        if (!Files.isRegularFile(p)) {
            return null;
        }
        // Refuse path escapes (../) outside the root.
        if (!p.startsWith(root)) {
            return null;
        }
        return Files.readAllBytes(p);
    }

    @Override
    public void close() {
    }
}
