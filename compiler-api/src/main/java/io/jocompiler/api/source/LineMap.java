package io.jocompiler.api.source;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Maps UTF-16 code unit offsets to (line, column) pairs for one source file.
 *
 * <p>The map is built once from the file content and is immutable
 * afterwards. Line breaks recognised: {@code \n}, {@code \r}, {@code \r\n}
 * (a single line break), and {@code \u000B}, {@code \u000C},
 * {@code \u001C}, {@code \u001D}, {@code \u001E}, {@code \u2028},
 * {@code \u2029} as specified by the Java Language Specification for the
 * purposes of line termination.</p>
 */
public final class LineMap {
    private final SourceId source;
    /** Offset of the first character of each line (line 0 unused). */
    private final int[] lineStarts;

    private LineMap(SourceId source, int[] lineStarts) {
        this.source = source;
        this.lineStarts = lineStarts;
    }

    /** Builds the line map of the given content. */
    public static LineMap of(SourceId source, CharSequence content) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0); // line 1 starts at offset 0
        int length = content.length();
        int i = 0;
        while (i < length) {
            char c = content.charAt(i);
            if (c == '\r') {
                if (i + 1 < length && content.charAt(i + 1) == '\n') {
                    starts.add(i + 2);
                    i += 2;
                } else {
                    starts.add(i + 1);
                    i += 1;
                }
            } else if (c == '\n' || c == '\u000B' || c == '\u000C'
                    || c == '\u001C' || c == '\u001D' || c == '\u001E'
                    || c == '\u2028' || c == '\u2029') {
                starts.add(i + 1);
                i += 1;
            } else {
                i += 1;
            }
        }
        int[] array = new int[starts.size()];
        for (int k = 0; k < array.length; k++) {
            array[k] = starts.get(k);
        }
        return new LineMap(source, array);
    }

    public SourceId source() {
        return source;
    }

    /** One-based line number containing the given offset. */
    public int lineOf(int offset) {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must be >= 0");
        }
        // Binary search for the greatest line index whose start <= offset.
        int lo = 0;
        int hi = lineStarts.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (lineStarts[mid] <= offset) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo + 1;
    }

    /** One-based column of the given offset inside its line. */
    public int columnOf(int offset) {
        int line = lineOf(offset);
        return offset - lineStarts[line - 1] + 1;
    }

    /** Position of the given offset. */
    public SourcePosition positionOf(int offset) {
        return new SourcePosition(source, offset, lineOf(offset), columnOf(offset));
    }

    public int lineCount() {
        return lineStarts.length;
    }

    /** Read-only view of the offsets at which each line starts. */
    public List<Integer> lineStarts() {
        List<Integer> view = new ArrayList<>(lineStarts.length);
        for (int start : lineStarts) {
            view.add(start);
        }
        return Collections.unmodifiableList(view);
    }
}
