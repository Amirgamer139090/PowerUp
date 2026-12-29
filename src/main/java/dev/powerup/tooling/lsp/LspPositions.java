package dev.powerup.tooling.lsp;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class LspPositions {
    private LspPositions() {
    }

    public record Position(int line, int character) {
        public Position {
            if (line < 0 || character < 0) {
                throw new IllegalArgumentException("LSP positions are zero-based and non-negative");
            }
        }
    }

    public record Range(Position start, Position end) {
        public Range {
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(end, "end");
        }
    }

    private record Line(int start, int contentEnd, int end) {
    }

    public static Position positionAt(String text, int utf16Offset) {
        Objects.requireNonNull(text, "text");
        if (utf16Offset < 0 || utf16Offset > text.length()) {
            throw new IllegalArgumentException("Offset outside document");
        }
        List<Line> lines = lines(text);
        for (int index = 0; index < lines.size(); index++) {
            Line line = lines.get(index);
            if (utf16Offset < line.end || line.end == text.length() && utf16Offset == text.length()) {
                int offset = utf16Offset;
                if (offset > line.contentEnd) {
                    offset = line.contentEnd;
                }
                return new Position(index, offset - line.start);
            }
        }
        Line last = lines.getLast();
        return new Position(lines.size() - 1, utf16Offset - last.start);
    }

    public static int offsetAt(String text, Position position) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(position, "position");
        List<Line> lines = lines(text);
        if (position.line >= lines.size()) {
            return -1;
        }
        Line line = lines.get(position.line);
        int character = position.character;
        if (character > line.contentEnd - line.start) {
            return -1;
        }
        int offset = line.start + character;
        if (offset > line.start && offset < line.contentEnd
                && Character.isLowSurrogate(text.charAt(offset))
                && Character.isHighSurrogate(text.charAt(offset - 1))) {
            return -1;
        }
        return offset;
    }

    public static Range range(String text, int startOffset, int endOffset) {
        if (startOffset < 0 || endOffset < startOffset || endOffset > text.length()) {
            throw new IllegalArgumentException("Invalid source range");
        }
        return new Range(positionAt(text, startOffset), positionAt(text, endOffset));
    }

    public static String replace(String text, Range range, String replacement) {
        Objects.requireNonNull(replacement, "replacement");
        int start = offsetAt(text, range.start);
        int end = offsetAt(text, range.end);
        if (start < 0 || end < start) {
            throw new IllegalArgumentException("Invalid LSP edit range");
        }
        return text.substring(0, start) + replacement + text.substring(end);
    }

    private static List<Line> lines(String text) {
        List<Line> result = new ArrayList<>();
        int start = 0;
        int index = 0;
        while (index < text.length()) {
            if (text.charAt(index) == '\n') {
                int contentEnd = index > start && text.charAt(index - 1) == '\r' ? index - 1 : index;
                result.add(new Line(start, contentEnd, index + 1));
                start = index + 1;
            }
            index++;
        }
        result.add(new Line(start, text.length(), text.length()));
        return result;
    }
}
