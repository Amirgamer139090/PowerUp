package dev.powerup.runtime.storage;

import java.util.Objects;
import java.util.regex.Pattern;

public record StorageIdentifier(String namespace, String path) {
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    public StorageIdentifier {
        namespace = Objects.requireNonNull(namespace, "namespace");
        path = Objects.requireNonNull(path, "path");
        if (!namespace.equals("program") && !namespace.equals("data") && !namespace.equals("checkpoint")) {
            throw new IllegalArgumentException("Invalid or reserved storage namespace");
        }
        if (path.isEmpty() || path.length() > 200 || path.startsWith("/") || path.endsWith("/")) {
            throw new IllegalArgumentException("Invalid storage identifier path");
        }
        for (String segment : path.split("/", -1)) {
            if (!SEGMENT.matcher(segment).matches() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Invalid storage identifier segment");
            }
        }
        if ((namespace + "/" + path).length() > 255) {
            throw new IllegalArgumentException("Storage identifier is too long");
        }
    }

    public static StorageIdentifier of(String value) {
        Objects.requireNonNull(value, "value");
        int separator = value.indexOf('/');
        if (separator <= 0) {
            throw new IllegalArgumentException("Storage identifier requires a namespace");
        }
        return new StorageIdentifier(value.substring(0, separator), value.substring(separator + 1));
    }

    public static StorageIdentifier of(String namespace, String path) {
        return new StorageIdentifier(namespace, path);
    }

    public String name() {
        return path;
    }

    public String value() {
        return namespace + "/" + path;
    }

    public boolean isProgram() {
        return namespace.equals("program");
    }

    public boolean isData() {
        return namespace.equals("data");
    }

    public boolean isCheckpoint() {
        return namespace.equals("checkpoint");
    }

    public StorageIdentifier child(String segment) {
        return new StorageIdentifier(namespace, path + "/" + segment);
    }
}
