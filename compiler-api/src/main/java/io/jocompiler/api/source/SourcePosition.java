package io.jocompiler.api.source;

/**
 * A precise location inside a source file.
 *
 * <p>{@code offset} is a zero-based index into the UTF-16 code unit sequence
 * of the file content. Line and column are one-based; column counts UTF-16
 * code units, not bytes.</p>
 */
public final class SourcePosition {
    private final SourceId source;
    private final int offset;
    private final int line;
    private final int column;

    public SourcePosition(SourceId source, int offset, int line, int column) {
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        if (offset < 0 || line < 1 || column < 1) {
            throw new IllegalArgumentException("invalid position: offset=" + offset + " line=" + line + " column=" + column);
        }
        this.source = source;
        this.offset = offset;
        this.line = line;
        this.column = column;
    }

    public SourceId source() {
        return source;
    }

    /** Zero-based UTF-16 code unit offset. */
    public int offset() {
        return offset;
    }

    /** One-based line number. */
    public int line() {
        return line;
    }

    /** One-based column (in UTF-16 code units). */
    public int column() {
        return column;
    }

    @Override
    public String toString() {
        return source.path() + ":" + line + ":" + column;
    }
}
