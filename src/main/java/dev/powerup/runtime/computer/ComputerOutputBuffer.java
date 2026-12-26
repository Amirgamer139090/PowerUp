package dev.powerup.runtime.computer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class ComputerOutputBuffer {
    public static final int MAX_ENTRIES = 64;
    public static final int MAX_ENTRY_CHARS = 512;
    public static final int MAX_TOTAL_CHARS = 8_192;

    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private int totalChars;

    public void append(String value) {
        if (value == null) {
            return;
        }
        String sanitized = sanitize(value);
        if (!sanitized.isEmpty()) {
            appendSanitized(sanitized);
        }
    }

    public void appendLine(String value) {
        if (value != null) {
            appendSanitized(sanitize(value));
        }
    }

    private void appendSanitized(String sanitized) {
        if (sanitized.length() > MAX_ENTRY_CHARS) {
            sanitized = sanitized.substring(0, MAX_ENTRY_CHARS);
        }
        while (!entries.isEmpty() && totalChars + sanitized.length() > MAX_TOTAL_CHARS) {
            removeFirst();
        }
        entries.addLast(sanitized);
        totalChars += sanitized.length();
        while (entries.size() > MAX_ENTRIES) {
            removeFirst();
        }
    }

    public List<String> entries() {
        return List.copyOf(entries);
    }

    public List<String> recent(int maximum) {
        if (maximum <= 0) {
            return List.of();
        }
        int count = Math.min(maximum, entries.size());
        List<String> result = new ArrayList<>(count);
        int start = entries.size() - count;
        int index = 0;
        for (String entry : entries) {
            if (index++ >= start) {
                result.add(entry);
            }
        }
        return List.copyOf(result);
    }

    public void clear() {
        entries.clear();
        totalChars = 0;
    }

    private void removeFirst() {
        totalChars -= entries.removeFirst().length();
    }

    private static String sanitize(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            result.append(Character.isISOControl(character) ? ' ' : character);
        }
        return result.toString().trim();
    }
}
