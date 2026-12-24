package dev.powerup.runtime.storage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public record VirtualPath(String value) {
    public static final int MAX_PATH_CHARS = 160;
    public static final int MAX_SEGMENT_BYTES = 68;

    public VirtualPath {
        Objects.requireNonNull(value, "value");
        if (!value.equals(normalize(value))) {
            throw new IllegalArgumentException("Virtual path is not normalized");
        }
    }

    public static VirtualPath root() {
        return new VirtualPath("/");
    }

    public static VirtualPath parse(String input) {
        return new VirtualPath(normalize(input));
    }

    public static VirtualPath parseGuest(String input) {
        Objects.requireNonNull(input, "input");
        if (input.equals("/")) {
            return root();
        }
        if (!input.startsWith("/") || input.startsWith("//")) {
            throw new IllegalArgumentException("Guest paths must be absolute virtual paths");
        }
        for (String segment : input.substring(1).split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Guest paths must be canonical and confined");
            }
        }
        VirtualPath parsed = parse(input);
        if (!parsed.value().equals(input)) {
            throw new IllegalArgumentException("Guest path is not canonical");
        }
        return parsed;
    }

    public static VirtualPath resolve(VirtualPath workingDirectory, String input) {
        Objects.requireNonNull(workingDirectory, "workingDirectory");
        Objects.requireNonNull(input, "input");
        if (input.startsWith("/")) {
            return parse(input);
        }
        return parse(workingDirectory.isRoot() ? "/" + input : workingDirectory.value() + "/" + input);
    }

    public boolean isRoot() {
        return value.equals("/");
    }

    public String name() {
        if (isRoot()) {
            return "/";
        }
        return value.substring(value.lastIndexOf('/') + 1);
    }

    public VirtualPath parent() {
        if (isRoot()) {
            return null;
        }
        int separator = value.lastIndexOf('/');
        return separator == 0 ? root() : new VirtualPath(value.substring(0, separator));
    }

    public VirtualPath child(String segment) {
        if (isRoot()) {
            return parse("/" + segment);
        }
        return parse(value + "/" + segment);
    }

    public List<String> segments() {
        if (isRoot()) {
            return List.of();
        }
        return List.of(value.substring(1).split("/", -1));
    }

    private static String normalize(String input) {
        Objects.requireNonNull(input, "input");
        if (input.isEmpty() || input.length() > MAX_PATH_CHARS || !input.startsWith("/") || input.startsWith("//")) {
            throw new IllegalArgumentException("Virtual paths must be absolute and bounded");
        }
        for (int index = 0; index < input.length(); index++) {
            char character = input.charAt(index);
            if (character == '\\' || character == ':' || Character.isISOControl(character)) {
                throw new IllegalArgumentException("Virtual path contains a forbidden character");
            }
        }
        List<String> segments = new ArrayList<>();
        for (String segment : input.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".")) {
                continue;
            }
            if (segment.equals("..")) {
                if (segments.isEmpty()) {
                    throw new IllegalArgumentException("Virtual path escapes its root");
                }
                segments.removeLast();
                continue;
            }
            if (segment.getBytes(StandardCharsets.UTF_8).length > MAX_SEGMENT_BYTES) {
                throw new IllegalArgumentException("Virtual path segment is too long");
            }
            segments.add(segment);
        }
        if (segments.isEmpty()) {
            return "/";
        }
        String normalized = "/" + String.join("/", segments);
        if (normalized.length() > MAX_PATH_CHARS) {
            throw new IllegalArgumentException("Virtual path is too long");
        }
        return normalized;
    }
}
