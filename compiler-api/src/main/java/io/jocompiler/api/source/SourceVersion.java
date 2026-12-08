package io.jocompiler.api.source;

/**
 * Content version of a source file, used to detect modifications between
 * compilation rounds. The value combines file size and a hash of the content;
 * equal versions imply identical content.
 */
public final class SourceVersion {
    private final long value;

    private SourceVersion(long value) {
        this.value = value;
    }

    public static SourceVersion of(long size, int hash) {
        return new SourceVersion((size << 32) ^ (hash & 0xFFFFFFFFL));
    }

    public long value() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SourceVersion other && value == other.value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return Long.toHexString(value);
    }
}
