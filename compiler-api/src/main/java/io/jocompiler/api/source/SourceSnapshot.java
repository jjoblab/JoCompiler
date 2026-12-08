package io.jocompiler.api.source;

/**
 * Immutable snapshot of a source file: content, line map and version.
 *
 * <p>The snapshot is the unit handed to the frontend; later modifications of
 * the underlying file never mutate a snapshot that was already created.</p>
 */
public final class SourceSnapshot {
    private final SourceFile file;
    private final String content;
    private final LineMap lineMap;
    private final SourceVersion version;

    SourceSnapshot(SourceFile file, String content, LineMap lineMap, SourceVersion version) {
        this.file = file;
        this.content = content;
        this.lineMap = lineMap;
        this.version = version;
    }

    public SourceFile file() {
        return file;
    }

    public String content() {
        return content;
    }

    public LineMap lineMap() {
        return lineMap;
    }

    public SourceVersion version() {
        return version;
    }

    public int length() {
        return content.length();
    }
}
