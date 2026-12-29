package dev.powerup.runtime.pkg;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class PackageArchive {
    public record Entry(String path, byte[] content) {
        public Entry {
            path = validateEntryPath(path);
            Objects.requireNonNull(content, "content");
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }

    private final PackageManifest manifest;
    private final List<Entry> entries;

    public PackageArchive(PackageManifest manifest, List<Entry> entries) {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(entries, "entries");
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparing(Entry::path));
        Map<String, String> hashes = new HashMap<>();
        for (int index = 0; index < sorted.size(); index++) {
            Entry entry = sorted.get(index);
            if (index > 0 && sorted.get(index - 1).path().equals(entry.path())) {
                throw new IllegalArgumentException("Duplicate package archive entry");
            }
            hashes.put(entry.path(), sha256Hex(entry.content()));
        }
        if (!manifest.integrity().isEmpty() && !manifest.integrity().equals(hashes)) {
            throw new IllegalArgumentException("Package manifest integrity does not match archive entries");
        }
        this.manifest = manifest.integrity().isEmpty() ? manifest.withIntegrity(hashes) : manifest;
        this.entries = List.copyOf(sorted);
        for (String exported : this.manifest.exports()) {
            entryForModule(exported);
        }
    }

    public static PackageArchive of(PackageManifest manifest, List<Entry> entries) {
        return new PackageArchive(manifest, entries);
    }

    public PackageManifest manifest() {
        return manifest;
    }

    public List<Entry> entries() {
        return entries;
    }

    public Optional<Entry> entry(String path) {
        for (Entry entry : entries) {
            if (entry.path().equals(path)) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    public Entry entryForModule(String moduleName) {
        PackageId.module(moduleName);
        String base = PackageId.module(moduleName).path();
        Entry source = entry(base + ".pu").orElse(null);
        Entry bytecode = entry(base + ".pbc").orElse(null);
        if (source != null && bytecode != null) {
            throw new PackageException("PACKAGE_AMBIGUOUS_MODULE", "Both source and bytecode forms exist for " + moduleName);
        }
        if (source != null) {
            return source;
        }
        if (bytecode != null) {
            return bytecode;
        }
        throw new PackageException("PACKAGE_MODULE_MISSING", "Package does not contain module " + moduleName);
    }

    public byte[] content() {
        return PackageArchiveCodec.encode(this);
    }

    public String hash() {
        return sha256Hex(content());
    }

    public static String sha256Hex(byte[] content) {
        Objects.requireNonNull(content, "content");
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    public static String validateEntryPath(String path) {
        Objects.requireNonNull(path, "path");
        if (path.isEmpty() || path.length() > 160 || path.startsWith("/") || path.endsWith("/")
                || path.contains("\\") || path.contains(":") || path.contains("//")) {
            throw new IllegalArgumentException("Invalid package entry path");
        }
        for (int index = 0; index < path.length(); index++) {
            char character = path.charAt(index);
            if (Character.isISOControl(character)) {
                throw new IllegalArgumentException("Package entry path contains a control character");
            }
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= path.length() || !Character.isLowSurrogate(path.charAt(++index))) {
                    throw new IllegalArgumentException("Package entry path contains an unpaired surrogate");
                }
            } else if (Character.isLowSurrogate(character)) {
                throw new IllegalArgumentException("Package entry path contains an unpaired surrogate");
            }
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Package entry path is not confined");
            }
        }
        return path;
    }
}
