package dev.powerup.runtime.storage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

public class FileStorageBackend implements StorageBackend {
    private static final int RECORD_MAGIC = 0x504B5352;
    private static final int RECORD_FOOTER_MAGIC = 0x504B5345;
    private static final int RECORD_VERSION = 1;
    private static final int HEADER_SIZE = 24;
    private static final int FOOTER_SIZE = 8;
    private static final int OVERHEAD = HEADER_SIZE + FOOTER_SIZE;

    private final Path root;
    private final Path recordsRoot;
    private final Path temporaryRoot;
    private final Path backupRoot;
    private final StorageProfile profile;
    private final StorageFaultInjector faultInjector;
    private long artifactCounter;

    public FileStorageBackend(Path root) {
        this(root, StorageProfile.defaults(), id -> {
        });
    }

    public FileStorageBackend(Path root, StorageProfile profile) {
        this(root, profile, id -> {
        });
    }

    public FileStorageBackend(Path root, StorageProfile profile, StorageFaultInjector faultInjector) {
        this.root = Objects.requireNonNull(root, "root").toAbsolutePath().normalize();
        this.profile = Objects.requireNonNull(profile, "profile");
        this.faultInjector = Objects.requireNonNull(faultInjector, "faultInjector");
        this.recordsRoot = this.root.resolve("records");
        this.temporaryRoot = this.root.resolve("tmp");
        this.backupRoot = this.root.resolve("backup");
        try {
            Files.createDirectories(recordsRoot);
            Files.createDirectories(temporaryRoot);
            Files.createDirectories(backupRoot);
        } catch (IOException exception) {
            throw new StorageException("IO_ERROR", "Cannot initialize storage backend", null);
        }
    }

    @Override
    public synchronized byte[] read(StorageIdentifier id) {
        Record record = readRecord(target(id), id);
        if (record.payload.length > profile.maxReadBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Record exceeds the read budget", id);
        }
        return record.payload.clone();
    }

    @Override
    public synchronized void write(StorageIdentifier id, byte[] payload) {
        put(id, payload, false, 0);
    }

    @Override
    public synchronized void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration) {
        if (expectedGeneration < 0) {
            throw new StorageException("INVALID_ID", "Expected generation must be non-negative", id);
        }
        put(id, payload, true, expectedGeneration);
    }

    private void put(StorageIdentifier id, byte[] payload, boolean replace, long expectedGeneration) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        byte[] envelope = envelope(payload, 1);
        Path target = target(id);
        StorageMetadata current = null;
        if (replace) {
            current = metadata(id);
            if (current.generation() != expectedGeneration) {
                throw new StorageException("CONFLICT", "Storage generation does not match", id);
            }
        } else if (Files.exists(target)) {
            throw new StorageException("ALREADY_EXISTS", "Storage record already exists", id);
        }
        long generation = current == null ? 1 : current.generation() + 1;
        if (generation <= 0) {
            throw new StorageException("OVERFLOW", "Storage generation overflow", id);
        }
        envelope = envelope(payload, generation);
        long oldSize = current == null ? 0 : current.recordSize();
        StorageQuota quota = quota();
        long projected;
        try {
            projected = Math.addExact(Math.subtractExact(quota.usedBytes(), oldSize), envelope.length);
        } catch (ArithmeticException exception) {
            throw new StorageException("OVERFLOW", "Storage quota arithmetic overflow", id);
        }
        if (projected > profile.quotaBytes()) {
            throw new StorageException("QUOTA_EXCEEDED", "Storage quota exceeded", id);
        }

        Path temporary = artifactPath(temporaryRoot, id, "tmp");
        Path backup = artifactPath(backupRoot, id, "bak");
        boolean backedUp = false;
        try {
            Files.createDirectories(temporary.getParent());
            Files.createDirectories(target.getParent());
            Files.createDirectories(backup.getParent());
            Files.write(temporary, envelope, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            readRecord(temporary, id);
            faultInjector.beforeBackup(id);
            if (current != null) {
                Files.move(target, backup);
                backedUp = true;
            }
            faultInjector.beforePublish(id);
            publish(temporary, target);
            if (backedUp) {
                deleteQuietly(backup);
            }
        } catch (StorageException exception) {
            if (exception.code().equals("INTERRUPTED_WRITE")) {
                throw exception;
            }
            restoreAfterFailure(target, backup, backedUp);
            throw exception;
        } catch (IOException | RuntimeException exception) {
            restoreAfterFailure(target, backup, backedUp);
            throw new StorageException("IO_ERROR", "Storage write failed: " + exception.getClass().getSimpleName(), id);
        }
    }

    @Override
    public synchronized boolean delete(StorageIdentifier id) {
        Path target = target(id);
        boolean deleted = false;
        try {
            deleted = Files.deleteIfExists(target);
            deleteArtifacts(temporaryRoot, id);
            deleteArtifacts(backupRoot, id);
            return deleted;
        } catch (IOException exception) {
            throw new StorageException("IO_ERROR", "Storage delete failed", id);
        }
    }

    @Override
    public synchronized boolean exists(StorageIdentifier id) {
        return Files.isRegularFile(target(id));
    }

    @Override
    public synchronized StorageMetadata metadata(StorageIdentifier id) {
        Record record = readRecord(target(id), id);
        return record.metadata(id);
    }

    @Override
    public synchronized StorageQuota quota() {
        long used = 0;
        int count = 0;
        for (Path path : scan(recordsRoot)) {
            StorageIdentifier id = identifier(recordsRoot, path);
            Record record = readRecord(path, id);
            used = Math.addExact(used, record.payload.length + OVERHEAD);
            count++;
            if (count > profile.maxRecords()) {
                throw new StorageException("LIMIT_EXCEEDED", "Too many storage records", id);
            }
        }
        if (used > profile.quotaBytes()) {
            throw new StorageException("QUOTA_EXCEEDED", "Stored records exceed the storage quota");
        }
        return new StorageQuota(used, profile.quotaBytes(), count, profile.maxRecords());
    }

    @Override
    public synchronized List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit) {
        if (!namespace.equals("program") && !namespace.equals("data") && !namespace.equals("checkpoint")) {
            throw new StorageException("INVALID_ID", "Invalid storage namespace");
        }
        validatePrefix(prefix);
        if (limit <= 0 || limit > profile.maxListRecords()) {
            throw new StorageException("LIMIT_EXCEEDED", "Invalid storage listing limit");
        }
        if (after != null && !after.namespace().equals(namespace)) {
            throw new StorageException("INVALID_ID", "Pagination identifier has another namespace");
        }
        List<StorageMetadata> matches = new ArrayList<>();
        for (Path path : scan(recordsRoot)) {
            StorageIdentifier id = identifier(recordsRoot, path);
            boolean prefixMatches = prefix.isEmpty() || id.path().equals(prefix) || id.path().startsWith(prefix + "/");
            if (!id.namespace().equals(namespace) || !prefixMatches) {
                continue;
            }
            matches.add(metadata(id));
        }
        matches.sort(Comparator.comparing(metadata -> metadata.id().value()));
        List<StorageMetadata> result = new ArrayList<>();
        for (StorageMetadata metadata : matches) {
            if (after != null && metadata.id().value().compareTo(after.value()) <= 0) {
                continue;
            }
            result.add(metadata);
            if (result.size() == limit) {
                break;
            }
        }
        return List.copyOf(result);
    }

    @Override
    public synchronized void recover() {
        for (Path backup : scan(backupRoot)) {
            StorageIdentifier id = identifier(backupRoot, backup, true);
            Optional<Record> valid = validRecord(backup, id);
            if (valid.isEmpty()) {
                deleteQuietly(backup);
                continue;
            }
            Path target = target(id);
            if (!Files.exists(target) || validRecord(target, id).isEmpty()
                    || valid.get().generation > validRecord(target, id).orElseThrow().generation) {
                replaceValid(backup, target, id);
            } else {
                deleteQuietly(backup);
            }
        }
        for (Path temporary : scan(temporaryRoot)) {
            StorageIdentifier id = identifier(temporaryRoot, temporary, true);
            Optional<Record> valid = validRecord(temporary, id);
            if (valid.isEmpty()) {
                deleteQuietly(temporary);
                continue;
            }
            Path target = target(id);
            Optional<Record> current = validRecord(target, id);
            if (current.isEmpty() || valid.get().generation > current.get().generation) {
                replaceValid(temporary, target, id);
            } else {
                deleteQuietly(temporary);
            }
        }
    }

    private void putRecordDirect(Path source, Path target, StorageIdentifier id) {
        try {
            publish(source, target);
        } catch (IOException exception) {
            throw new StorageException("IO_ERROR", "Cannot publish recovered record", id);
        }
    }

    private void replaceValid(Path source, Path target, StorageIdentifier id) {
        Path backup = null;
        try {
            if (Files.exists(target)) {
                backup = artifactPath(backupRoot, id, "recovery-bak");
                Files.move(target, backup, StandardCopyOption.REPLACE_EXISTING);
            }
            publish(source, target);
            if (backup != null) {
                Files.deleteIfExists(backup);
            }
        } catch (IOException exception) {
            if (backup != null && !Files.exists(target)) {
                try {
                    Files.move(backup, target, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    // Recovery will retry from the remaining valid artifact.
                }
            }
            throw new StorageException("IO_ERROR", "Cannot recover storage record", id);
        }
    }

    private void publish(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void restoreAfterFailure(Path target, Path backup, boolean backedUp) {
        if (!backedUp || Files.exists(target)) {
            return;
        }
        try {
            Files.move(backup, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // The backup remains available to recover().
        }
    }

    private Record readRecord(Path path, StorageIdentifier id) {
        final byte[] bytes;
        try {
            long size = Files.size(path);
            if (size < OVERHEAD || size - OVERHEAD > profile.maxRecordBytes()
                    || size - OVERHEAD > profile.maxReadBytes()) {
                throw new StorageException("LIMIT_EXCEEDED", "Stored record exceeds the I/O limit", id);
            }
            bytes = Files.readAllBytes(path);
        } catch (IOException exception) {
            throw new StorageException("NOT_FOUND", "Storage record does not exist", id);
        }
        try {
            Cursor cursor = new Cursor(bytes);
            if (cursor.u32() != RECORD_MAGIC || cursor.u16() != RECORD_VERSION || cursor.u16() != 0) {
                throw new StorageException("CORRUPT_RECORD", "Invalid storage record header", id);
            }
            long generation = cursor.u64();
            long payloadLength = cursor.u32();
            long payloadCrc = cursor.u32();
            if (generation < 0 || payloadLength > profile.maxRecordBytes()
                    || payloadLength != bytes.length - OVERHEAD) {
                throw new StorageException("CORRUPT_RECORD", "Invalid storage record length or generation", id);
            }
            int payloadOffset = HEADER_SIZE;
            int footerOffset = payloadOffset + (int) payloadLength;
            if (cursor.u32At(footerOffset) != RECORD_FOOTER_MAGIC) {
                throw new StorageException("CORRUPT_RECORD", "Invalid storage record footer", id);
            }
            long expectedRecordCrc = cursor.u32At(footerOffset + 4);
            if (crc32(bytes, 0, footerOffset + 4) != expectedRecordCrc || crc32(bytes, payloadOffset,
                    (int) payloadLength) != payloadCrc) {
                throw new StorageException("CORRUPT_RECORD", "Storage record CRC mismatch", id);
            }
            byte[] payload = new byte[(int) payloadLength];
            System.arraycopy(bytes, payloadOffset, payload, 0, payload.length);
            return new Record(payload, generation, payloadCrc);
        } catch (IndexOutOfBoundsException exception) {
            throw new StorageException("CORRUPT_RECORD", "Truncated storage record", id);
        }
    }

    private Optional<Record> validRecord(Path path, StorageIdentifier id) {
        if (!Files.exists(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(readRecord(path, id));
        } catch (StorageException exception) {
            return Optional.empty();
        }
    }

    private byte[] envelope(byte[] payload, long generation) {
        if (payload.length > profile.maxRecordBytes() || payload.length > profile.maxWriteBytes()
                || (long) payload.length + OVERHEAD > profile.maxWriteBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Storage write exceeds the configured limit");
        }
        RecordWriter output = new RecordWriter(Math.toIntExact((long) payload.length + OVERHEAD));
        output.u32(RECORD_MAGIC);
        output.u16(RECORD_VERSION);
        output.u16(0);
        output.u64(generation);
        output.u32(payload.length);
        output.u32(crc32(payload, 0, payload.length));
        output.bytes(payload);
        output.u32(RECORD_FOOTER_MAGIC);
        byte[] prefix = output.toByteArray();
        output.u32(crc32(prefix, 0, prefix.length));
        return output.toByteArray();
    }

    private Path target(StorageIdentifier id) {
        return resolve(recordsRoot, id);
    }

    private Path artifactPath(Path root, StorageIdentifier id, String extension) {
        long suffix = nextSuffix();
        Path base = resolve(root, id);
        Path file = base.getFileName();
        if (file == null) {
            throw new StorageException("INVALID_ID", "Invalid storage artifact path", id);
        }
        return base.resolveSibling(file + "." + suffix + "." + extension);
    }

    private long nextSuffix() {
        if (artifactCounter <= 0 || artifactCounter == Long.MAX_VALUE) {
            artifactCounter = 1;
        } else {
            artifactCounter++;
        }
        return artifactCounter;
    }

    private Path resolve(Path root, StorageIdentifier id) {
        Path result = root.resolve(id.namespace());
        for (String segment : id.path().split("/")) {
            result = result.resolve(segment);
        }
        result = result.normalize();
        if (!result.startsWith(root)) {
            throw new StorageException("INVALID_ID", "Storage identifier escapes its root", id);
        }
        Path current = root;
        for (Path segment : root.relativize(result)) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)) {
                throw new StorageException("INVALID_ID", "Storage path contains a symbolic link", id);
            }
        }
        return result;
    }

    private StorageIdentifier identifier(Path root, Path path) {
        return identifier(root, path, false);
    }

    private StorageIdentifier identifier(Path root, Path path, boolean artifact) {
        Path relative = root.relativize(path);
        if (relative.getNameCount() < 2) {
            throw new StorageException("CORRUPT_RECORD", "Invalid storage artifact path");
        }
        String namespace = relative.getName(0).toString();
        StringBuilder pathValue = new StringBuilder();
        for (int index = 1; index < relative.getNameCount(); index++) {
            if (pathValue.length() > 0) {
                pathValue.append('/');
            }
            pathValue.append(relative.getName(index).toString());
        }
        String value = pathValue.toString();
        if (artifact) {
            value = value.replaceFirst("\\.[0-9]+\\.(tmp|bak|recovery-bak)$", "");
        }
        try {
            return new StorageIdentifier(namespace, value);
        } catch (IllegalArgumentException exception) {
            throw new StorageException("CORRUPT_RECORD", "Invalid storage artifact identifier");
        }
    }

    private List<Path> scan(Path root) {
        if (!Files.exists(root)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(root, 130)) {
            List<Path> paths = stream.filter(Files::isRegularFile).sorted().limit(profile.maxRecords() + 1L).toList();
            for (Path path : paths) {
                if (Files.isSymbolicLink(path)) {
                    throw new StorageException("INVALID_ID", "Storage scan contains a symbolic link");
                }
            }
            if (paths.size() > profile.maxRecords()) {
                throw new StorageException("LIMIT_EXCEEDED", "Too many storage artifacts");
            }
            return paths;
        } catch (IOException exception) {
            throw new StorageException("IO_ERROR", "Cannot scan storage backend");
        }
    }

    private void deleteArtifacts(Path root, StorageIdentifier id) throws IOException {
        for (Path path : scan(root)) {
            if (identifier(root, path, true).equals(id)) {
                Files.deleteIfExists(path);
            }
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static void validatePrefix(String prefix) {
        if (prefix == null || prefix.length() > 200 || prefix.startsWith("/") || prefix.endsWith("/")
                || prefix.contains("..") || prefix.contains("\\")) {
            throw new StorageException("INVALID_ID", "Invalid storage listing prefix");
        }
        if (!prefix.isEmpty()) {
            for (String segment : prefix.split("/", -1)) {
                if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                    throw new StorageException("INVALID_ID", "Invalid storage listing prefix");
                }
            }
        }
    }

    private static long crc32(byte[] bytes, int offset, int length) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private record Record(byte[] payload, long generation, long crc32) {
        private StorageMetadata metadata(StorageIdentifier id) {
            return new StorageMetadata(id, payload.length, payload.length + OVERHEAD, crc32, generation);
        }
    }

    private static final class Cursor {
        private final byte[] bytes;
        private int position;

        private Cursor(byte[] bytes) {
            this.bytes = bytes;
        }

        private int u16() {
            if (position + 2 > bytes.length) {
                throw new IndexOutOfBoundsException();
            }
            int value = (bytes[position] & 0xFF) << 8 | bytes[position + 1] & 0xFF;
            position += 2;
            return value;
        }

        private long u32() {
            long value = u32At(position);
            position += 4;
            return value;
        }

        private long u32At(int offset) {
            if (offset < 0 || offset + 4 > bytes.length) {
                throw new IndexOutOfBoundsException();
            }
            return (long) (bytes[offset] & 0xFF) << 24 | (long) (bytes[offset + 1] & 0xFF) << 16
                    | (long) (bytes[offset + 2] & 0xFF) << 8 | (long) (bytes[offset + 3] & 0xFF);
        }

        private long u64() {
            if (position + 8 > bytes.length) {
                throw new IndexOutOfBoundsException();
            }
            long value = 0;
            for (int index = 0; index < 8; index++) {
                value = value << 8 | bytes[position + index] & 0xFFL;
            }
            position += 8;
            return value;
        }
    }

    private static final class RecordWriter {
        private final ByteArrayOutputStream output;

        private RecordWriter(int size) {
            output = new ByteArrayOutputStream(size);
        }

        private void u16(int value) {
            output.write(value >>> 8);
            output.write(value);
        }

        private void u32(long value) {
            output.write((int) (value >>> 24));
            output.write((int) (value >>> 16));
            output.write((int) (value >>> 8));
            output.write((int) value);
        }

        private void u64(long value) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                output.write((int) (value >>> shift));
            }
        }

        private void bytes(byte[] value) {
            output.writeBytes(value);
        }

        private byte[] toByteArray() {
            return output.toByteArray();
        }
    }
}
