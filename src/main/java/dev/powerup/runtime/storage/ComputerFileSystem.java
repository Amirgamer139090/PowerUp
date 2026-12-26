package dev.powerup.runtime.storage;

import dev.powerup.runtime.device.ProgramId;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class ComputerFileSystem {
    private static final String DATA_PREFIX = "vfs";
    private static final String DIRECTORY_PREFIX = "vfs/d/";
    private static final String FILE_PREFIX = "vfs/f/";
    private static final Set<String> DEFAULT_DIRECTORIES = Set.of("/system", "/programs", "/data", "/config", "/logs");
    private static final VirtualPath PROGRAMS_DIRECTORY = VirtualPath.parse("/programs");
    private static final int RECORD_OVERHEAD = 32;

    private final StorageBackend storage;
    private final StorageProfile profile;
    private final ProgramRepository programs;
    private final long maximumFileBytes;

    public ComputerFileSystem(StorageBackend storage, StorageProfile profile, ProgramRepository programs) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.profile = Objects.requireNonNull(profile, "profile");
        this.programs = Objects.requireNonNull(programs, "programs");
        this.maximumFileBytes = Math.max(0, Math.min(profile.maxRecordBytes(), profile.maxWriteBytes() - RECORD_OVERHEAD));
    }

    public void createDirectory(String path) {
        VirtualPath directory = VirtualPath.parse(path);
        requireRemovable(directory);
        requireParent(directory);
        if (locate(directory).kind() != Kind.MISSING) {
            throw failure("ALREADY_EXISTS", "Virtual path already exists");
        }
        storage.write(recordId(directory, true), new byte[0]);
    }

    public List<VirtualEntry> list(String path) {
        VirtualPath directory = VirtualPath.parse(path);
        Location location = locate(directory);
        if (location.kind() != Kind.DIRECTORY) {
            throw failure(location.kind() == Kind.MISSING ? "NOT_FOUND" : "NOT_A_DIRECTORY",
                    location.kind() == Kind.MISSING ? "Virtual directory does not exist" : "Virtual path is not a directory");
        }
        TreeMap<String, VirtualEntry> children = new TreeMap<>();
        if (directory.isRoot() || DEFAULT_DIRECTORIES.contains(directory.value())) {
            for (String defaultDirectory : DEFAULT_DIRECTORIES) {
                VirtualPath candidate = VirtualPath.parse(defaultDirectory);
                if (candidate.parent().equals(directory)) {
                    children.put(candidate.name(), new VirtualEntry(candidate, true, 0, 0));
                }
            }
        }
        for (VirtualEntry entry : allEntries()) {
            if (entry.path().parent().equals(directory)) {
                children.putIfAbsent(entry.name(), entry);
            }
        }
        if (children.size() > profile.maxListRecords()) {
            throw failure("LIMIT_EXCEEDED", "Virtual directory listing exceeds its limit");
        }
        return List.copyOf(children.values());
    }

    public byte[] read(String path) {
        VirtualPath file = VirtualPath.parse(path);
        Location location = locate(file);
        if (location.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Virtual file does not exist");
        }
        if (location.kind() == Kind.DIRECTORY) {
            throw failure("IS_A_DIRECTORY", "Virtual path is a directory");
        }
        if (location.kind() == Kind.PROGRAM) {
            programs.load(StorageIdentifier.of("program", location.programId()));
        }
        return storage.read(location.id());
    }

    public void write(String path, byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        VirtualPath file = VirtualPath.parse(path);
        requireWritable(file);
        checkPayload(payload.length);
        Location current = locate(file);
        if (current.kind() == Kind.DIRECTORY) {
            throw failure("IS_A_DIRECTORY", "Virtual path is a directory");
        }
        String programId = programId(file);
        if (programId != null) {
            StorageIdentifier id = StorageIdentifier.of("program", programId);
            if (current.kind() == Kind.PROGRAM) {
                programs.replaceEncoded(id, payload, storage.metadata(id).generation());
            } else {
                programs.storeEncoded(id, payload);
            }
            return;
        }
        StorageIdentifier id = current.kind() == Kind.FILE ? current.id() : recordId(file, false);
        if (current.kind() == Kind.FILE) {
            storage.atomicReplace(id, payload, storage.metadata(id).generation());
        } else {
            storage.write(id, payload);
        }
    }

    public void writeRevised(String path, byte[] payload, long expectedRevision) {
        Objects.requireNonNull(payload, "payload");
        if (expectedRevision < -1) {
            throw failure("CONFLICT", "Invalid expected revision");
        }
        VirtualPath file = VirtualPath.parse(path);
        requireWritable(file);
        checkPayload(payload.length);
        Location current = locate(file);
        if (current.kind() == Kind.DIRECTORY) {
            throw failure("IS_A_DIRECTORY", "Virtual path is a directory");
        }
        if (current.kind() == Kind.PROGRAM) {
            throw failure("INVALID_PATH", "Use program publication for PBC records");
        }
        StorageIdentifier id = current.kind() == Kind.FILE ? current.id() : recordId(file, false);
        if (expectedRevision == -1) {
            if (current.kind() != Kind.MISSING) {
                throw failure("CONFLICT", "Virtual file already exists");
            }
            storage.write(id, payload);
            return;
        }
        if (current.kind() != Kind.FILE || storage.metadata(id).generation() != expectedRevision) {
            throw failure("CONFLICT", "Virtual file revision does not match");
        }
        storage.atomicReplace(id, payload, expectedRevision);
    }

    public long publishProgram(String programId, byte[] payload, long expectedRevision) {
        Objects.requireNonNull(payload, "payload");
        if (expectedRevision < -1) {
            throw failure("CONFLICT", "Invalid expected program revision");
        }
        StorageIdentifier id = StorageIdentifier.of("program", ProgramId.of(programId).value());
        boolean exists = storage.exists(id);
        if (expectedRevision == -1) {
            if (exists) {
                throw failure("CONFLICT", "Compiled program already exists", id);
            }
            programs.storeEncoded(id, payload);
        } else {
            if (!exists || storage.metadata(id).generation() != expectedRevision) {
                throw failure("CONFLICT", "Compiled program revision does not match", id);
            }
            programs.replaceEncoded(id, payload, expectedRevision);
        }
        return storage.metadata(id).generation();
    }

    public void append(String path, byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        VirtualPath file = VirtualPath.parse(path);
        Location current = locate(file);
        if (current.kind() == Kind.MISSING) {
            write(file.value(), payload);
            return;
        }
        if (current.kind() == Kind.DIRECTORY) {
            throw failure("IS_A_DIRECTORY", "Virtual path is a directory");
        }
        byte[] existing = read(file.value());
        final long combinedLength;
        try {
            combinedLength = Math.addExact(existing.length, payload.length);
        } catch (ArithmeticException error) {
            throw failure("OVERFLOW", "Virtual file size overflow");
        }
        if (combinedLength > maximumFileBytes) {
            throw failure("LIMIT_EXCEEDED", "Virtual file exceeds its size limit");
        }
        byte[] combined = new byte[(int) combinedLength];
        System.arraycopy(existing, 0, combined, 0, existing.length);
        System.arraycopy(payload, 0, combined, existing.length, payload.length);
        write(file.value(), combined);
    }

    public void touch(String path) {
        VirtualPath file = VirtualPath.parse(path);
        Location current = locate(file);
        if (current.kind() == Kind.MISSING) {
            write(file.value(), new byte[0]);
        } else if (current.kind() == Kind.DIRECTORY) {
            throw failure("IS_A_DIRECTORY", "Virtual path is a directory");
        }
    }

    public void deleteFile(String path) {
        VirtualPath file = VirtualPath.parse(path);
        requireRemovable(file);
        Location location = locate(file);
        if (location.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Virtual file does not exist");
        }
        if (location.kind() == Kind.DIRECTORY) {
            throw failure("IS_A_DIRECTORY", "Virtual path is a directory");
        }
        if (location.kind() == Kind.PROGRAM) {
            programs.delete(location.id());
        } else if (!storage.delete(location.id())) {
            throw failure("NOT_FOUND", "Virtual file does not exist");
        }
    }

    public void deleteDirectory(String path) {
        VirtualPath directory = VirtualPath.parse(path);
        requireRemovable(directory);
        Location location = locate(directory);
        if (location.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Virtual directory does not exist");
        }
        if (location.kind() != Kind.DIRECTORY) {
            throw failure("NOT_A_DIRECTORY", "Virtual path is not a directory");
        }
        if (!list(directory.value()).isEmpty()) {
            throw failure("DIRECTORY_NOT_EMPTY", "Virtual directory is not empty");
        }
        if (!storage.delete(location.id())) {
            throw failure("NOT_FOUND", "Virtual directory does not exist");
        }
    }

    public void rename(String sourcePath, String destinationPath) {
        VirtualPath source = VirtualPath.parse(sourcePath);
        VirtualPath destination = VirtualPath.parse(destinationPath);
        if (source.equals(destination)) {
            throw failure("ALREADY_EXISTS", "Source and destination are identical");
        }
        requireRemovable(source);
        Location sourceLocation = locate(source);
        if (sourceLocation.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Virtual source does not exist");
        }
        requireDestination(destination, source);
        if (sourceLocation.kind() == Kind.DIRECTORY) {
            if (destination.value().startsWith(source.value() + "/")) {
                throw failure("INVALID_PATH", "A directory cannot be moved inside itself");
            }
            createDirectory(destination.value());
            for (VirtualEntry child : list(source.value())) {
                rename(child.path().value(), destination.child(child.name()).value());
            }
            deleteDirectory(source.value());
            return;
        }
        byte[] payload = read(source.value());
        write(destination.value(), payload);
        if (sourceLocation.kind() == Kind.PROGRAM) {
            programs.delete(sourceLocation.id());
        } else {
            storage.delete(sourceLocation.id());
        }
    }

    public void copy(String sourcePath, String destinationPath) {
        VirtualPath source = VirtualPath.parse(sourcePath);
        VirtualPath destination = VirtualPath.parse(destinationPath);
        if (source.equals(destination)) {
            throw failure("ALREADY_EXISTS", "Source and destination are identical");
        }
        if (source.isRoot()) {
            throw failure("PERMISSION_DENIED", "The filesystem root cannot be copied");
        }
        Location sourceLocation = locate(source);
        if (sourceLocation.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Virtual source does not exist");
        }
        requireDestination(destination, source);
        if (sourceLocation.kind() == Kind.DIRECTORY) {
            if (destination.value().startsWith(source.value() + "/")) {
                throw failure("INVALID_PATH", "A directory cannot be copied inside itself");
            }
            createDirectory(destination.value());
            for (VirtualEntry child : list(source.value())) {
                copy(child.path().value(), destination.child(child.name()).value());
            }
            return;
        }
        write(destination.value(), read(source.value()));
    }

    public boolean exists(String path) {
        return locate(VirtualPath.parse(path)).kind() != Kind.MISSING;
    }

    public VirtualEntry stat(String path) {
        VirtualPath virtualPath = VirtualPath.parse(path);
        Location location = locate(virtualPath);
        if (location.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Virtual path does not exist");
        }
        if (location.kind() == Kind.DIRECTORY) {
            return new VirtualEntry(virtualPath, true, 0, location.id() == null ? 0 : storage.metadata(location.id()).generation());
        }
        StorageMetadata metadata = storage.metadata(location.id());
        return new VirtualEntry(virtualPath, false, metadata.payloadSize(), metadata.generation());
    }

    public long usage(String path) {
        VirtualPath root = VirtualPath.parse(path);
        long used = 0;
        for (VirtualEntry entry : allEntries()) {
            if (entry.path().equals(root) || entry.path().value().startsWith(root.value() + "/")) {
                try {
                    long recordBytes = Math.addExact(entry.size(), RECORD_OVERHEAD);
                    used = Math.addExact(used, recordBytes);
                } catch (ArithmeticException error) {
                    throw failure("OVERFLOW", "Virtual storage usage overflow");
                }
            }
        }
        return used;
    }

    public StorageQuota quota() {
        return storage.quota();
    }

    public StorageBackend storage() {
        return storage;
    }

    public List<String> programIds() {
        TreeSet<String> result = new TreeSet<>();
        for (StorageMetadata metadata : listRecords("program", "")) {
            if (metadata.id().path().contains("/")) {
                throw failure("CORRUPT_RECORD", "Invalid program storage identifier");
            }
            try {
                result.add(ProgramId.of(metadata.id().path()).value());
            } catch (IllegalArgumentException error) {
                throw failure("CORRUPT_RECORD", "Invalid program storage identifier");
            }
        }
        return List.copyOf(result);
    }

    public LoadedProgram loadProgram(String programId) {
        return programs.load(StorageIdentifier.of("program", ProgramId.of(programId).value()));
    }

    public void recover() {
        storage.recover();
    }

    private void requireWritable(VirtualPath file) {
        requireRemovable(file);
        requireParent(file);
    }

    private void requireParent(VirtualPath path) {
        VirtualPath parent = path.parent();
        if (parent == null) {
            throw failure("PERMISSION_DENIED", "The filesystem root is not writable");
        }
        Location parentLocation = locate(parent);
        if (parentLocation.kind() == Kind.MISSING) {
            throw failure("NOT_FOUND", "Parent virtual directory does not exist");
        }
        if (parentLocation.kind() != Kind.DIRECTORY) {
            throw failure("NOT_A_DIRECTORY", "Parent virtual path is not a directory");
        }
    }

    private void requireDestination(VirtualPath destination, VirtualPath source) {
        requireParent(destination);
        if (locate(destination).kind() != Kind.MISSING) {
            throw failure("ALREADY_EXISTS", "Virtual destination already exists");
        }
        if (source.isRoot()) {
            throw failure("PERMISSION_DENIED", "The filesystem root cannot be moved");
        }
    }

    private void requireRemovable(VirtualPath path) {
        if (path.isRoot() || DEFAULT_DIRECTORIES.contains(path.value())) {
            throw failure("PERMISSION_DENIED", "Reserved virtual directories cannot be removed");
        }
    }

    private Location locate(VirtualPath path) {
        if (path.isRoot() || DEFAULT_DIRECTORIES.contains(path.value())) {
            return new Location(path, Kind.DIRECTORY, null, null);
        }
        String programId = programId(path);
        StorageIdentifier programRecord = programId == null ? null : StorageIdentifier.of("program", programId);
        if (programRecord != null && storage.exists(programRecord)) {
            return new Location(path, Kind.PROGRAM, programRecord, programId);
        }
        final List<StorageIdentifier> directoryIds;
        final List<StorageIdentifier> fileIds;
        try {
            directoryIds = recordIds(path, true);
            fileIds = recordIds(path, false);
        } catch (StorageException error) {
            if (programId != null && error.code().equals("INVALID_PATH")) {
                return new Location(path, Kind.MISSING, null, null);
            }
            throw error;
        }
        StorageIdentifier directoryId = existing(directoryIds);
        StorageIdentifier fileId = existing(fileIds);
        if (existingCount(directoryIds) > 1 || existingCount(fileIds) > 1 || directoryId != null && fileId != null) {
            throw failure("CORRUPT_RECORD", "Conflicting virtual file records");
        }
        if (directoryId != null) {
            return new Location(path, Kind.DIRECTORY, directoryId, null);
        }
        if (fileId != null) {
            if (programId != null) {
                throw failure("CORRUPT_RECORD", "Program path uses a non-program record");
            }
            return new Location(path, Kind.FILE, fileId, null);
        }
        return new Location(path, Kind.MISSING, null, null);
    }

    private StorageIdentifier existing(List<StorageIdentifier> identifiers) {
        for (StorageIdentifier identifier : identifiers) {
            if (storage.exists(identifier)) {
                return identifier;
            }
        }
        return null;
    }

    private int existingCount(List<StorageIdentifier> identifiers) {
        int count = 0;
        for (StorageIdentifier identifier : identifiers) {
            if (storage.exists(identifier)) {
                count++;
            }
        }
        return count;
    }

    private List<VirtualEntry> allEntries() {
        List<VirtualEntry> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (StorageMetadata metadata : listRecords("data", DATA_PREFIX)) {
            String path = metadata.id().path();
            final boolean directory;
            final String encoded;
            if (path.startsWith(DIRECTORY_PREFIX)) {
                directory = true;
                encoded = path.substring(DIRECTORY_PREFIX.length());
            } else if (path.startsWith(FILE_PREFIX)) {
                directory = false;
                encoded = path.substring(FILE_PREFIX.length());
            } else {
                continue;
            }
            VirtualPath virtualPath = decodePath(encoded);
            if (!recordId(virtualPath, directory).equals(metadata.id())
                    && !legacyRecordId(virtualPath, directory).equals(metadata.id())) {
                throw failure("CORRUPT_RECORD", "Non-canonical virtual storage identifier");
            }
            if (!seen.add((directory ? "d:" : "f:") + virtualPath.value())) {
                throw failure("CORRUPT_RECORD", "Duplicate virtual storage records");
            }
            result.add(new VirtualEntry(virtualPath, directory, directory ? 0 : metadata.payloadSize(),
                    metadata.generation()));
        }
        for (StorageMetadata metadata : listRecords("program", "")) {
            if (metadata.id().path().contains("/")) {
                throw failure("CORRUPT_RECORD", "Invalid program storage identifier");
            }
            final String programId;
            try {
                programId = ProgramId.of(metadata.id().path()).value();
            } catch (IllegalArgumentException error) {
                throw failure("CORRUPT_RECORD", "Invalid program storage identifier");
            }
            VirtualPath path = programPath(programId);
            result.add(new VirtualEntry(path, false, metadata.payloadSize(), metadata.generation()));
        }
        return result;
    }

    private List<StorageMetadata> listRecords(String namespace, String prefix) {
        List<StorageMetadata> result = new ArrayList<>();
        StorageIdentifier after = null;
        while (true) {
            List<StorageMetadata> page = storage.list(namespace, prefix, after, profile.maxListRecords());
            result.addAll(page);
            if (page.size() < profile.maxListRecords()) {
                return result;
            }
            after = page.getLast().id();
        }
    }

    private StorageIdentifier recordId(VirtualPath path, boolean directory) {
        if (path.isRoot()) {
            throw failure("INVALID_PATH", "The filesystem root has no storage record");
        }
        String encoded = "v1" + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(path.value().getBytes(StandardCharsets.UTF_8));
        try {
            return StorageIdentifier.of("data", (directory ? DIRECTORY_PREFIX : FILE_PREFIX) + encoded);
        } catch (IllegalArgumentException error) {
            return legacyRecordId(path, directory);
        }
    }

    private StorageIdentifier legacyRecordId(VirtualPath path, boolean directory) {
        if (path.isRoot()) {
            throw failure("INVALID_PATH", "The filesystem root has no storage record");
        }
        StringBuilder encoded = new StringBuilder(directory ? DIRECTORY_PREFIX : FILE_PREFIX);
        for (String segment : path.segments()) {
            encoded.append(encodeSegment(segment));
            encoded.append('/');
        }
        encoded.setLength(encoded.length() - 1);
        try {
            return StorageIdentifier.of("data", encoded.toString());
        } catch (IllegalArgumentException error) {
            throw failure("INVALID_PATH", "Virtual path cannot be represented in bounded storage");
        }
    }

    private List<StorageIdentifier> recordIds(VirtualPath path, boolean directory) {
        StorageIdentifier current = recordId(path, directory);
        StorageIdentifier legacy = legacyRecordId(path, directory);
        return current.equals(legacy) ? List.of(current) : List.of(current, legacy);
    }

    private static String encodeSegment(String segment) {
        byte[] bytes = segment.getBytes(StandardCharsets.UTF_8);
        return "s" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static VirtualPath decodePath(String encodedPath) {
        if (encodedPath.isEmpty()) {
            throw failure("CORRUPT_RECORD", "Empty virtual storage path");
        }
        if (encodedPath.startsWith("v1") && !encodedPath.contains("/")) {
            try {
                byte[] decoded = Base64.getUrlDecoder().decode(encodedPath.substring(2));
                String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(decoded)).toString();
                VirtualPath parsed = VirtualPath.parse(value);
                String canonical = "v1" + Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(parsed.value().getBytes(StandardCharsets.UTF_8));
                if (!canonical.equals(encodedPath)) {
                    throw failure("CORRUPT_RECORD", "Non-canonical virtual path encoding");
                }
                return parsed;
            } catch (IllegalArgumentException | CharacterCodingException error) {
                throw failure("CORRUPT_RECORD", "Invalid virtual path encoding");
            }
        }
        List<String> segments = new ArrayList<>();
        for (String encoded : encodedPath.split("/", -1)) {
            if (encoded.length() < 2 || encoded.charAt(0) != 's') {
                throw failure("CORRUPT_RECORD", "Invalid virtual path segment");
            }
            final byte[] decoded;
            try {
                decoded = Base64.getUrlDecoder().decode(encoded.substring(1));
            } catch (IllegalArgumentException error) {
                throw failure("CORRUPT_RECORD", "Invalid virtual path encoding");
            }
            if (!encodeSegment(new String(decoded, StandardCharsets.UTF_8)).equals(encoded)) {
                throw failure("CORRUPT_RECORD", "Non-canonical virtual path encoding");
            }
            final String segment;
            try {
                segment = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(decoded)).toString();
            } catch (CharacterCodingException error) {
                throw failure("CORRUPT_RECORD", "Invalid virtual path UTF-8");
            }
            if (!encodeSegment(segment).equals(encoded)) {
                throw failure("CORRUPT_RECORD", "Non-canonical virtual path UTF-8");
            }
            segments.add(segment);
        }
        try {
            return VirtualPath.parse("/" + String.join("/", segments));
        } catch (IllegalArgumentException error) {
            throw failure("CORRUPT_RECORD", "Invalid decoded virtual path");
        }
    }

    private static String programId(VirtualPath path) {
        if (!PROGRAMS_DIRECTORY.equals(path.parent())) {
            return null;
        }
        String name = path.name();
        if (!name.endsWith(".pbc")) {
            return null;
        }
        String id = name.substring(0, name.length() - 4);
        try {
            return ProgramId.of(id).value();
        } catch (IllegalArgumentException error) {
            throw failure("INVALID_PATH", "Invalid program file name");
        }
    }

    private static VirtualPath programPath(String programId) {
        return VirtualPath.parse("/programs/" + programId + ".pbc");
    }

    private void checkPayload(int length) {
        if (length > maximumFileBytes) {
            throw failure("LIMIT_EXCEEDED", "Virtual file exceeds its size limit");
        }
    }

    private static StorageException failure(String code, String message) {
        return new StorageException(code, message);
    }

    private static StorageException failure(String code, String message, StorageIdentifier identifier) {
        return new StorageException(code, message, identifier);
    }

    private enum Kind {
        MISSING,
        DIRECTORY,
        FILE,
        PROGRAM
    }

    private record Location(VirtualPath path, Kind kind, StorageIdentifier id, String programId) {
    }
}
