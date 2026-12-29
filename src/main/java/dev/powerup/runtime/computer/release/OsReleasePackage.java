package dev.powerup.runtime.computer.release;

import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Immutable OS release package artifact (ADR-F: reuses the existing {@link PackageId},
 * {@link SemanticVersion}, and archive entry/hash model). Distinct from an installed package
 * instance. Files use the existing canonical archive entry path validation (no absolute paths, no
 * traversal, no duplicate paths) and per-file SHA-256 integrity; the package content hash is computed
 * deterministically over the sorted path/hash manifest. Executable entries use the canonical PBC
 * representation and are verified by {@link OsReleaseValidator} — no parallel kernel or executable
 * format is introduced. Integrity hashes do not establish publisher authenticity.
 */
public final class OsReleasePackage {
    public static final int MAX_FILES = 64;
    public static final int MAX_FILE_BYTES = 1_048_576; // 1 MiB per entry
    public static final int MAX_TOTAL_BYTES = 16_777_216; // 16 MiB per package
    public static final String LOADER_ENTRY_FILE = "loader.pbc";
    public static final String KERNEL_ENTRY_FILE = "kernel.pbc";

    private final PackageId id;
    private final String name;
    private final SemanticVersion version;
    private final OsReleaseMetadata metadata;
    private final List<PackageArchive.Entry> files;
    private final String contentHash;
    private final long totalBytes;

    public OsReleasePackage(PackageId id, String name, SemanticVersion version,
                            OsReleaseMetadata metadata, List<PackageArchive.Entry> files) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        this.version = Objects.requireNonNull(version, "version");
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(files, "files");
        if (name.isBlank() || name.length() > 128) {
            throw new IllegalArgumentException("Invalid package name");
        }
        if (files.isEmpty() || files.size() > MAX_FILES) {
            throw new IllegalArgumentException("OS release package must contain 1 to " + MAX_FILES + " files");
        }
        List<PackageArchive.Entry> sorted = new ArrayList<>(files);
        sorted.sort(Comparator.comparing(PackageArchive.Entry::path));
        long total = 0;
        StringBuilder manifest = new StringBuilder();
        for (int index = 0; index < sorted.size(); index++) {
            PackageArchive.Entry entry = sorted.get(index);
            if (index > 0 && sorted.get(index - 1).path().equals(entry.path())) {
                throw new IllegalArgumentException("Duplicate package entry path: " + entry.path());
            }
            byte[] content = entry.content();
            if (content.length > MAX_FILE_BYTES) {
                throw new IllegalArgumentException("Package entry too large: " + entry.path());
            }
            try {
                total = Math.addExact(total, content.length);
            } catch (ArithmeticException overflow) {
                throw new IllegalArgumentException("Package size accounting overflow");
            }
            if (total > MAX_TOTAL_BYTES) {
                throw new IllegalArgumentException("Package exceeds total size limit");
            }
            manifest.append(entry.path()).append('\0').append(sha256Hex(content)).append('\n');
        }
        if (!sorted.stream().anyMatch(e -> e.path().equals(LOADER_ENTRY_FILE))) {
            throw new IllegalArgumentException("OS release package requires " + LOADER_ENTRY_FILE);
        }
        if (!sorted.stream().anyMatch(e -> e.path().equals(KERNEL_ENTRY_FILE))) {
            throw new IllegalArgumentException("OS release package requires " + KERNEL_ENTRY_FILE);
        }
        this.files = List.copyOf(sorted);
        this.totalBytes = total;
        this.contentHash = sha256Hex(manifest.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public static OsReleasePackage of(PackageId id, String name, SemanticVersion version,
                                      OsReleaseMetadata metadata, List<PackageArchive.Entry> files) {
        return new OsReleasePackage(id, name, version, metadata, files);
    }

    public PackageId id() {
        return id;
    }

    public String name() {
        return name;
    }

    public SemanticVersion version() {
        return version;
    }

    public OsReleaseMetadata metadata() {
        return metadata;
    }

    public List<PackageArchive.Entry> files() {
        return files;
    }

    public String contentHash() {
        return contentHash;
    }

    public long totalBytes() {
        return totalBytes;
    }

    public java.util.Optional<PackageArchive.Entry> file(String path) {
        return files.stream().filter(e -> e.path().equals(path)).findFirst();
    }

    static String sha256Hex(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(64);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }
}
