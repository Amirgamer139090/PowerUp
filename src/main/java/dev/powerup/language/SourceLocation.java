package dev.powerup.language;

public record SourceLocation(int offset, int line, int column) {
    public SourceLocation {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must be non-negative");
        }
        if (line < 1) {
            throw new IllegalArgumentException("line must be positive");
        }
        if (column < 1) {
            throw new IllegalArgumentException("column must be positive");
        }
    }
}
