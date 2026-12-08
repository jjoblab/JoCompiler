package io.jocompiler.api.source;

/**
 * A registered source file.
 *
 * <p>Keeps the file's identity ({@link SourceId}) and caches the latest
 * snapshot read from disk. The class performs no I/O itself; loading is
 * coordinated by the {@link SourceManager}.</p>
 */
public final class SourceFile {
    private final SourceId id;

    public SourceFile(SourceId id) {
        if (id == null) {
            throw new IllegalArgumentException("source id must not be null");
        }
        this.id = id;
    }

    public SourceId id() {
        return id;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SourceFile other && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "SourceFile[" + id + "]";
    }
}
