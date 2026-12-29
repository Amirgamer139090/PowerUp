package dev.powerup.runtime.computer;

import java.nio.charset.StandardCharsets;

public final class SourceEditorLimits {
    public static final int MAX_SOURCE_CHARS = 16_384;
    public static final int MAX_SOURCE_BYTES = 65_536;
    public static final int MAX_FILES = 32;
    public static final int MAX_DIAGNOSTICS = 32;
    public static final int MAX_OUTPUT_LINES = 32;
    public static final int MAX_UNDO = 64;
    public static final int MAX_LINE_CHARS = 512;

    private SourceEditorLimits() {
    }

    public static void validateSource(String source) {
        if (source == null || source.length() > MAX_SOURCE_CHARS
                || source.getBytes(StandardCharsets.UTF_8).length > MAX_SOURCE_BYTES) {
            throw new IllegalArgumentException("Source exceeds the editor size limit");
        }
        for (int index = 0; index < source.length(); index++) {
            char character = source.charAt(index);
            if (Character.isSurrogate(character)) {
                if (Character.isHighSurrogate(character)) {
                    if (index + 1 >= source.length() || !Character.isLowSurrogate(source.charAt(index + 1))) {
                        throw new IllegalArgumentException("Source contains invalid Unicode");
                    }
                    index++;
                } else if (index == 0 || !Character.isHighSurrogate(source.charAt(index - 1))) {
                    throw new IllegalArgumentException("Source contains invalid Unicode");
                }
            }
        }
    }
}
