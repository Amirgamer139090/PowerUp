package dev.powerup.runtime.computer.boot;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Host-side interpretation of the guest bootloader's strictly validated result.
 * A selection names a catalog entry; a refusal carries a stable diagnostic code.
 */
public record BootSelectionResult(Status status, Optional<BootEntryId> selectedEntry,
                                  List<BootFailureDiagnostic> diagnostics) {
    public enum Status {
        /** Selection is still in progress; no result has been produced. */
        IN_PROGRESS,
        /** The guest selected a valid entry; the host must still revalidate it. */
        SELECTED,
        /** No valid candidate exists for the applicable policy. */
        NO_VALID_ENTRY,
        /** Recovery was required but no valid recovery entry exists. */
        RECOVERY_UNAVAILABLE,
        /** The guest could not parse or validate the supplied catalog input. */
        INVALID_CATALOG,
        /** The guest returned a result the host could not validate. */
        INVALID_RESULT
    }

    /** Guest refusal codes (negative integers returned by the guest). */
    public static final int REFUSAL_NO_VALID_ENTRY = -1;
    public static final int REFUSAL_RECOVERY_UNAVAILABLE = -2;
    public static final int REFUSAL_INVALID_CATALOG = -3;

    public BootSelectionResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(selectedEntry, "selectedEntry");
        Objects.requireNonNull(diagnostics, "diagnostics");
        diagnostics = List.copyOf(diagnostics);
        if (status == Status.SELECTED && selectedEntry.isEmpty()) {
            throw new IllegalArgumentException("SELECTED requires an entry");
        }
        if (status != Status.SELECTED && selectedEntry.isPresent()) {
            throw new IllegalArgumentException("Only SELECTED may carry an entry");
        }
    }

    public static BootSelectionResult inProgress() {
        return new BootSelectionResult(Status.IN_PROGRESS, Optional.empty(), List.of());
    }

    public static BootSelectionResult selected(BootEntryId entryId) {
        return new BootSelectionResult(Status.SELECTED, Optional.of(entryId), List.of());
    }

    public static BootSelectionResult refused(Status status, String code, String message) {
        return new BootSelectionResult(status, Optional.empty(),
                List.of(BootFailureDiagnostic.of(code, message)));
    }

    /** Maps a guest refusal code to a host selection result. */
    public static BootSelectionResult fromRefusalCode(int code) {
        return switch (code) {
            case REFUSAL_NO_VALID_ENTRY -> refused(Status.NO_VALID_ENTRY,
                    "NO_VALID_ENTRY", "No valid boot entry exists");
            case REFUSAL_RECOVERY_UNAVAILABLE -> refused(Status.RECOVERY_UNAVAILABLE,
                    "RECOVERY_UNAVAILABLE", "Recovery was required but no valid recovery entry exists");
            case REFUSAL_INVALID_CATALOG -> refused(Status.INVALID_CATALOG,
                    "INVALID_CATALOG", "The guest bootloader rejected the catalog input");
            default -> refused(Status.INVALID_RESULT,
                    "INVALID_RESULT", "The guest bootloader returned an unknown refusal code");
        };
    }
}
