package io.jocompiler.api.source;

/**
 * A half-open range of source text: [start, end).
 */
public final class SourceRange {
    private final SourcePosition start;
    private final SourcePosition end;

    public SourceRange(SourcePosition start, SourcePosition end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("range bounds must not be null");
        }
        this.start = start;
        this.end = end;
    }

    public SourcePosition start() {
        return start;
    }

    public SourcePosition end() {
        return end;
    }

    public int startOffset() {
        return start.offset();
    }

    public int endOffset() {
        return end.offset();
    }

    /** True when this range lies inside the given source file. */
    public boolean in(SourceId source) {
        return start.source().equals(source);
    }

    @Override
    public String toString() {
        return start + ".." + end;
    }
}
