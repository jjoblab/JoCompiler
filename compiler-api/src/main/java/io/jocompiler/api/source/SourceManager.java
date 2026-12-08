package io.jocompiler.api.source;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Loads, tracks and snapshots Java source files.
 *
 * <p>Files are read as UTF-8 and kept in memory as Java strings; offsets
 * produced by the frontend therefore index UTF-16 code units, never bytes.
 * Each file is identified by an opaque {@link SourceId}. The manager also
 * tracks source roots so that a file's location can be derived from its
 * package declaration when the compiler lays out output classes.</p>
 *
 * <p>Thread-safety: loading and snapshotting a file is safe from multiple
 * threads; each thread gets its own immutable snapshot.</p>
 */
public final class SourceManager {
    private final List<Path> roots;
    private final List<String> rootStrings;

    public SourceManager() {
        this.roots = new ArrayList<>();
        this.rootStrings = new ArrayList<>();
    }

    /** Registers an additional source root. Idempotent per path. */
    public synchronized void addSourceRoot(Path root) {
        Objects.requireNonNull(root, "root");
        String key = root.toAbsolutePath().normalize().toString();
        if (!rootStrings.contains(key)) {
            rootStrings.add(key);
            roots.add(root.toAbsolutePath().normalize());
        }
    }

    /** Unmodifiable view of the registered source roots. */
    public synchronized List<Path> sourceRoots() {
        return Collections.unmodifiableList(new ArrayList<>(roots));
    }

    /** Creates a source handle for a file without reading it yet. */
    public SourceFile fileOf(Path path) {
        Objects.requireNonNull(path, "path");
        return new SourceFile(new SourceId(path.toAbsolutePath().normalize().toString()));
    }

    /**
     * Reads the file, producing an immutable snapshot with a version stamp.
     *
     * @throws IOException when the file cannot be read
     */
    public SourceSnapshot load(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        Path absolute = path.toAbsolutePath().normalize();
        byte[] bytes = Files.readAllBytes(absolute);
        String content = new String(bytes, StandardCharsets.UTF_8);
        SourceId id = new SourceId(absolute.toString());
        SourceFile file = new SourceFile(id);
        LineMap lineMap = LineMap.of(id, content);
        SourceVersion version = SourceVersion.of(bytes.length, content.hashCode());
        return new SourceSnapshot(file, content, lineMap, version);
    }

    /**
     * Creates an in-memory source (used by tests and by tooling embedding
     * the compiler). The path acts as the display identity only.
     */
    public SourceSnapshot virtual(String path, String content) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(content, "content");
        SourceId id = new SourceId(path);
        LineMap lineMap = LineMap.of(id, content);
        SourceVersion version = SourceVersion.of(content.length(), content.hashCode());
        return new SourceSnapshot(new SourceFile(id), content, lineMap, version);
    }

    /**
     * Lists the {@code .java} files under the given directory (recursively,
     * following nothing but the file tree).
     */
    public List<Path> listJavaFiles(Path directory) throws IOException {
        Objects.requireNonNull(directory, "directory");
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        Files.walk(directory)
                .filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                .sorted()
                .forEach(files::add);
        return files;
    }

    /**
     * Derives the output-relative path of a class: {@code a/b/C.class} for
     * package {@code a.b}, class {@code C}.
     */
    public static String classFilePath(String packageName, String simpleName) {
        if (packageName == null || packageName.isEmpty()) {
            return simpleName + ".class";
        }
        return packageName.replace('.', '/') + "/" + simpleName + ".class";
    }
}
