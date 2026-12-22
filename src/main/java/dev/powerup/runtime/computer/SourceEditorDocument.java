package dev.powerup.runtime.computer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

public final class SourceEditorDocument {
    private String text;
    private String savedText;
    private int cursor;
    private int anchor;
    private final Deque<Snapshot> undo = new ArrayDeque<>();
    private final Deque<Snapshot> redo = new ArrayDeque<>();

    public SourceEditorDocument(String initialText) {
        this.text = normalize(initialText);
        this.savedText = this.text;
        this.cursor = this.text.length();
        this.anchor = this.cursor;
    }

    public String text() {
        return text;
    }

    public int cursor() {
        return cursor;
    }

    public int anchor() {
        return anchor;
    }

    public boolean dirty() {
        return !text.equals(savedText);
    }

    public boolean hasSelection() {
        return cursor != anchor;
    }

    public int selectionStart() {
        return Math.min(cursor, anchor);
    }

    public int selectionEnd() {
        return Math.max(cursor, anchor);
    }

    public int line() {
        return lineAt(cursor);
    }

    public int column() {
        return columnAt(cursor);
    }

    public int lineCount() {
        return lines().size();
    }

    public List<String> lines() {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int index = 0; index <= text.length(); index++) {
            if (index == text.length() || text.charAt(index) == '\n') {
                result.add(text.substring(start, index));
                start = index + 1;
            }
        }
        return List.copyOf(result);
    }

    public int historySize() {
        return undo.size();
    }

    public void reload(String newText) {
        this.text = normalize(newText);
        this.savedText = this.text;
        this.cursor = this.text.length();
        this.anchor = this.cursor;
        undo.clear();
        redo.clear();
    }

    public void markSaved() {
        savedText = text;
    }

    public void insert(String value) {
        String normalized = normalize(value);
        if (normalized.isEmpty()) {
            deleteSelection();
            return;
        }
        int start = selectionStart();
        int end = selectionEnd();
        Snapshot before = snapshot();
        String updated = text.substring(0, start) + normalized + text.substring(end);
        SourceEditorLimits.validateSource(updated);
        record(before);
        text = updated;
        cursor = start + normalized.length();
        anchor = cursor;
        redo.clear();
    }

    public void deleteSelection() {
        if (!hasSelection()) {
            return;
        }
        int start = selectionStart();
        int end = selectionEnd();
        Snapshot before = snapshot();
        record(before);
        text = text.substring(0, start) + text.substring(end);
        cursor = start;
        anchor = start;
        redo.clear();
    }

    public void deleteBackward() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        if (cursor == 0) {
            return;
        }
        int start = text.offsetByCodePoints(cursor, -1);
        Snapshot before = snapshot();
        record(before);
        text = text.substring(0, start) + text.substring(cursor);
        cursor = start;
        anchor = start;
        redo.clear();
    }

    public void deleteForward() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        if (cursor >= text.length()) {
            return;
        }
        int end = text.offsetByCodePoints(cursor, 1);
        Snapshot before = snapshot();
        record(before);
        text = text.substring(0, cursor) + text.substring(end);
        anchor = cursor;
        redo.clear();
    }

    public void moveLeft(boolean extend) {
        moveTo(cursor == 0 ? 0 : text.offsetByCodePoints(cursor, -1), extend);
    }

    public void moveRight(boolean extend) {
        moveTo(cursor >= text.length() ? text.length() : text.offsetByCodePoints(cursor, 1), extend);
    }

    public void moveHome(boolean extend) {
        moveTo(lineStart(cursor), extend);
    }

    public void moveEnd(boolean extend) {
        moveTo(lineEnd(cursor), extend);
    }

    public void moveVertical(int direction, boolean extend) {
        if (direction == 0) {
            return;
        }
        int currentLine = lineAt(cursor);
        int targetLine = currentLine + Integer.signum(direction);
        List<String> lines = lines();
        if (targetLine < 1 || targetLine > lines.size()) {
            return;
        }
        int targetStart = lineStart(lines, targetLine);
        int targetEnd = lineEnd(lines, targetLine);
        int desiredColumn = columnAt(cursor) - 1;
        String target = text.substring(targetStart, targetEnd);
        int targetOffset = targetStart + target.offsetByCodePoints(0, Math.min(desiredColumn, target.codePointCount(0, target.length())));
        moveTo(targetOffset, extend);
    }

    public void selectAll() {
        anchor = 0;
        cursor = text.length();
    }

    public void clearSelection() {
        anchor = cursor;
    }

    public void setCursor(int offset, boolean extend) {
        if (offset < 0 || offset > text.length() || !isCodePointBoundary(offset)) {
            throw new IllegalArgumentException("Invalid cursor offset");
        }
        moveTo(offset, extend);
    }

    public boolean undo() {
        if (undo.isEmpty()) {
            return false;
        }
        Snapshot current = snapshot();
        Snapshot previous = undo.removeLast();
        pushRedo(current);
        restore(previous);
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) {
            return false;
        }
        Snapshot current = snapshot();
        Snapshot next = redo.removeLast();
        pushUndo(current);
        restore(next);
        return true;
    }

    private void moveTo(int offset, boolean extend) {
        if (!extend) {
            anchor = offset;
        }
        cursor = offset;
    }

    private Snapshot snapshot() {
        return new Snapshot(text, cursor, anchor);
    }

    private void restore(Snapshot snapshot) {
        text = snapshot.text();
        cursor = snapshot.cursor();
        anchor = snapshot.anchor();
    }

    private void record(Snapshot before) {
        pushUndo(before);
    }

    private void pushUndo(Snapshot snapshot) {
        undo.addLast(snapshot);
        while (undo.size() > SourceEditorLimits.MAX_UNDO) {
            undo.removeFirst();
        }
    }

    private void pushRedo(Snapshot snapshot) {
        redo.addLast(snapshot);
        while (redo.size() > SourceEditorLimits.MAX_UNDO) {
            redo.removeFirst();
        }
    }

    private int lineAt(int offset) {
        int line = 1;
        for (int index = 0; index < offset; index++) {
            if (text.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }

    private int columnAt(int offset) {
        int start = lineStart(offset);
        return text.codePointCount(start, offset) + 1;
    }

    private int lineStart(int offset) {
        return lineStart(lines(), lineAt(offset));
    }

    private static int lineStart(List<String> lines, int line) {
        int start = 0;
        for (int index = 1; index < line; index++) {
            start += lines.get(index - 1).length() + 1;
        }
        return start;
    }

    private int lineEnd(int offset) {
        return lineEnd(lines(), lineAt(offset));
    }

    private static int lineEnd(List<String> lines, int line) {
        return lineStart(lines, line) + lines.get(line - 1).length();
    }

    private boolean isCodePointBoundary(int offset) {
        return offset >= 0 && offset <= text.length()
                && (offset == 0 || offset == text.length()
                || !Character.isLowSurrogate(text.charAt(offset)) || !Character.isHighSurrogate(text.charAt(offset - 1)));
    }

    private static String normalize(String value) {
        Objects.requireNonNull(value, "value");
        String normalized = value.replace("\r\n", "\n").replace('\r', '\n');
        SourceEditorLimits.validateSource(normalized);
        return normalized;
    }

    private record Snapshot(String text, int cursor, int anchor) {
    }
}
