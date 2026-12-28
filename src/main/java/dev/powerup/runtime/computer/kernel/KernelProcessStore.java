package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.computer.boot.BootFailureDiagnostic;
import dev.powerup.runtime.computer.boot.BootVolumeBinding;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Generation-checked kernel metadata persistence over the existing
 * {@link StorageBackend} infrastructure. The state is one bounded record at
 * {@code data/kernel/state.bin} inside the host-provided dedicated backend bound
 * to one computer and owner through {@link BootVolumeBinding}.
 *
 * <p>Updates use {@link StorageBackend#atomicReplace} with the expected record
 * generation, followed by read-back decode validation. A failed or conflicting
 * update preserves the previous committed state; an interrupted update never
 * publishes a partially written record because the backend replacement is
 * atomic. Only stable metadata is persisted — never live execution objects.
 * OS-5 volume routing is not implemented here.
 */
public final class KernelProcessStore {
    public static final StorageIdentifier STATE_RECORD = StorageIdentifier.of("data", "kernel/state.bin");

    private final StorageBackend backend;
    private final BootVolumeBinding binding;

    public KernelProcessStore(StorageBackend backend, BootVolumeBinding binding) {
        this.backend = Objects.requireNonNull(backend, "backend");
        this.binding = Objects.requireNonNull(binding, "binding");
    }

    public BootVolumeBinding binding() {
        return binding;
    }

    /** Loads and validates the committed kernel state. Missing and corrupt are explicit. */
    public KernelStateLoadResult load() {
        if (!backend.exists(STATE_RECORD)) {
            return KernelStateLoadResult.missing();
        }
        final byte[] record;
        try {
            record = backend.read(STATE_RECORD);
        } catch (RuntimeException error) {
            return KernelStateLoadResult.corrupt(List.of(
                    BootFailureDiagnostic.of("STORAGE_UNAVAILABLE", "Kernel state could not be read")));
        }
        try {
            return KernelStateLoadResult.found(KernelRecordCodec.decode(record));
        } catch (IllegalArgumentException error) {
            return KernelStateLoadResult.corrupt(List.of(
                    BootFailureDiagnostic.of("KERNEL_STATE_CORRUPT", error.getMessage())));
        }
    }

    /** Current committed record generation, or 0 when no record exists. */
    public long currentGeneration() {
        if (!backend.exists(STATE_RECORD)) {
            return 0;
        }
        return backend.metadata(STATE_RECORD).generation();
    }

    /**
     * Atomically stores kernel state whose domain generation must equal
     * {@code expectedGeneration + 1}. The first record (no existing record) must
     * have generation 1. Read-back validation confirms the committed bytes.
     */
    public KernelStateStoreResult store(KernelRecordCodec.KernelPersistentState state, long expectedGeneration) {
        Objects.requireNonNull(state, "state");
        if (state.generation() != expectedGeneration + 1) {
            return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "GENERATION_MISMATCH", "Kernel state generation must be expected generation + 1")));
        }
        final byte[] encoded;
        try {
            encoded = KernelRecordCodec.encode(state);
        } catch (IllegalArgumentException error) {
            return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "KERNEL_STATE_INVALID", error.getMessage())));
        }
        try {
            if (backend.exists(STATE_RECORD)) {
                if (currentGeneration() != expectedGeneration) {
                    return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                            "GENERATION_CONFLICT", "Kernel state generation conflict")));
                }
                backend.atomicReplace(STATE_RECORD, encoded, expectedGeneration);
            } else {
                if (expectedGeneration != 0) {
                    return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                            "GENERATION_CONFLICT", "Kernel state was created concurrently")));
                }
                backend.write(STATE_RECORD, encoded);
            }
        } catch (StorageException error) {
            return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "STORAGE_WRITE_FAILED", error.code())));
        } catch (RuntimeException error) {
            return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "STORAGE_WRITE_FAILED", "Kernel state write failed")));
        }
        KernelStateLoadResult reload = load();
        if (reload.status() != KernelStateLoadResult.Status.FOUND
                || !reload.state().orElseThrow().equals(state)) {
            return KernelStateStoreResult.failure(List.of(BootFailureDiagnostic.of(
                    "READBACK_MISMATCH", "Committed kernel state failed read-back validation")));
        }
        return KernelStateStoreResult.stored(state);
    }

    /** Result of loading kernel persistent state. */
    public record KernelStateLoadResult(Status status, Optional<KernelRecordCodec.KernelPersistentState> state,
                                        List<BootFailureDiagnostic> diagnostics) {
        public enum Status {
            FOUND,
            MISSING,
            CORRUPT
        }

        public KernelStateLoadResult {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static KernelStateLoadResult found(KernelRecordCodec.KernelPersistentState state) {
            return new KernelStateLoadResult(Status.FOUND, Optional.of(state), List.of());
        }

        static KernelStateLoadResult missing() {
            return new KernelStateLoadResult(Status.MISSING, Optional.empty(), List.of());
        }

        static KernelStateLoadResult corrupt(List<BootFailureDiagnostic> diagnostics) {
            return new KernelStateLoadResult(Status.CORRUPT, Optional.empty(), diagnostics);
        }
    }

    /** Result of an atomic kernel state store. */
    public record KernelStateStoreResult(boolean stored, Optional<KernelRecordCodec.KernelPersistentState> state,
                                         List<BootFailureDiagnostic> diagnostics) {
        public KernelStateStoreResult {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(diagnostics, "diagnostics");
            diagnostics = List.copyOf(diagnostics);
        }

        static KernelStateStoreResult stored(KernelRecordCodec.KernelPersistentState state) {
            return new KernelStateStoreResult(true, Optional.of(state), List.of());
        }

        static KernelStateStoreResult failure(List<BootFailureDiagnostic> diagnostics) {
            return new KernelStateStoreResult(false, Optional.empty(), diagnostics);
        }
    }
}
