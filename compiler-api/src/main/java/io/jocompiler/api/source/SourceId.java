package io.jocompiler.api.source;

/**
 * Identity of a source file: an opaque, stable identifier assigned by the
 * {@link SourceManager} when a file is registered. Offsets in positions refer
 * to the UTF-16 code unit sequence of the file's content, matching the
 * convention used by the lexer and the Java Language Specification character
 * terminology.
 */
public final class SourceId {
    private final String path;

    public SourceId(String path) {
        if (path == null) {
            throw new IllegalArgumentException("source path must not be null");
        }
        this.path = path;
    }

    public String path() {
        return path;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SourceId other && path.equals(other.path);
    }

    @Override
    public int hashCode() {
        return path.hashCode();
    }

    @Override
    public String toString() {
        return path;
    }
}
