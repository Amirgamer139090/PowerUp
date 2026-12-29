package dev.powerup.runtime.storage;

import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcDiagnostic;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.zip.CRC32;

public final class ProgramRepository {
    private final StorageBackend storage;
    private final PbcVerificationProfile verificationProfile;

    public ProgramRepository(StorageBackend storage, PbcVerificationProfile verificationProfile) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.verificationProfile = Objects.requireNonNull(verificationProfile, "verificationProfile");
    }

    public ProgramMetadata store(StorageIdentifier id, PbcModule module) {
        requireProgramId(id);
        Objects.requireNonNull(module, "module");
        PbcEncodingResult encoded = PbcCodec.encode(module, verificationProfile);
        if (!encoded.isSuccess()) {
            throw failure("VERIFICATION_FAILED", encoded.diagnostics(), id);
        }
        byte[] bytes = encoded.bytesOrThrow();
        storage.write(id, bytes);
        return metadata(id, bytes, module);
    }

    public ProgramMetadata storeEncoded(StorageIdentifier id, byte[] bytes) {
        requireProgramId(id);
        Objects.requireNonNull(bytes, "bytes");
        PbcDecodingResult decoded = PbcCodec.decode(bytes, verificationProfile);
        if (!decoded.isSuccess()) {
            throw failure("CORRUPT_RECORD", decoded.diagnostics(), id);
        }
        storage.write(id, bytes);
        return metadata(id, bytes, decoded.moduleOrThrow());
    }

    public ProgramMetadata replace(StorageIdentifier id, PbcModule module, long expectedGeneration) {
        requireProgramId(id);
        Objects.requireNonNull(module, "module");
        PbcEncodingResult encoded = PbcCodec.encode(module, verificationProfile);
        if (!encoded.isSuccess()) {
            throw failure("VERIFICATION_FAILED", encoded.diagnostics(), id);
        }
        byte[] bytes = encoded.bytesOrThrow();
        storage.atomicReplace(id, bytes, expectedGeneration);
        return metadata(id, bytes, module);
    }

    public ProgramMetadata replaceEncoded(StorageIdentifier id, byte[] bytes, long expectedGeneration) {
        requireProgramId(id);
        Objects.requireNonNull(bytes, "bytes");
        PbcDecodingResult decoded = PbcCodec.decode(bytes, verificationProfile);
        if (!decoded.isSuccess()) {
            throw failure("CORRUPT_RECORD", decoded.diagnostics(), id);
        }
        storage.atomicReplace(id, bytes, expectedGeneration);
        return metadata(id, bytes, decoded.moduleOrThrow());
    }

    public LoadedProgram load(StorageIdentifier id) {
        requireProgramId(id);
        StorageMetadata stored = storage.metadata(id);
        byte[] bytes = storage.read(id);
        if (bytes.length != stored.payloadSize() || crc32(bytes) != stored.crc32()) {
            throw new StorageException("CORRUPT_RECORD", "Stored program integrity metadata does not match", id);
        }
        PbcDecodingResult decoded = PbcCodec.decode(bytes, verificationProfile);
        if (!decoded.isSuccess()) {
            throw failure("CORRUPT_RECORD", decoded.diagnostics(), id);
        }
        PbcModule module = decoded.moduleOrThrow();
        return new LoadedProgram(id, module, metadata(stored, module));
    }

    public ProgramMetadata metadata(StorageIdentifier id) {
        return load(id).metadata();
    }

    public boolean delete(StorageIdentifier id) {
        requireProgramId(id);
        return storage.delete(id);
    }

    public List<ProgramMetadata> list(String prefix, StorageIdentifier after, int limit) {
        List<StorageMetadata> stored = storage.list("program", prefix, after, limit);
        List<ProgramMetadata> result = new ArrayList<>(stored.size());
        for (StorageMetadata metadata : stored) {
            result.add(load(metadata.id()).metadata());
        }
        return List.copyOf(result);
    }

    private ProgramMetadata metadata(StorageIdentifier id, byte[] bytes, PbcModule module) {
        StorageMetadata stored = storage.metadata(id);
        return metadata(stored, module);
    }

    private ProgramMetadata metadata(StorageMetadata stored, PbcModule module) {
        return new ProgramMetadata(stored.id(), module.header().formatVersion(), module.header().languageVersion(),
                module.header().compilerVersion(), stored.payloadSize(), stored.crc32(), stored.generation());
    }

    private static void requireProgramId(StorageIdentifier id) {
        Objects.requireNonNull(id, "id");
        if (!id.isProgram() || id.path().contains("/")) {
            throw new StorageException("INVALID_ID", "Program identifiers must use program/<id>", id);
        }
    }

    private static long crc32(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length);
        return crc.getValue();
    }

    private static StorageException failure(String code, List<PbcDiagnostic> diagnostics, StorageIdentifier id) {
        List<StorageDiagnostic> converted = new ArrayList<>(diagnostics.size());
        for (PbcDiagnostic diagnostic : diagnostics) {
            converted.add(new StorageDiagnostic(diagnostic.code(), diagnostic.message(), diagnostic.offset()));
        }
        return new StorageException(code, "Stored PBC validation failed", id, converted);
    }
}
