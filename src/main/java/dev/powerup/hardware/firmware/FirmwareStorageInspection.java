package dev.powerup.hardware.firmware;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record FirmwareStorageInspection(FirmwareStorageBinding binding, long capacityBytes, long usedBytes,
                                        List<FirmwareImageInspection> images,
                                        Optional<FirmwareImageId> activePrimary, Optional<FirmwareImageId> recovery,
                                        Optional<FirmwarePendingUpdate> pendingUpdate,
                                        List<FirmwareDiagnostic> diagnostics, boolean valid) {
    public FirmwareStorageInspection {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(images, "images");
        Objects.requireNonNull(activePrimary, "activePrimary");
        Objects.requireNonNull(recovery, "recovery");
        Objects.requireNonNull(pendingUpdate, "pendingUpdate");
        Objects.requireNonNull(diagnostics, "diagnostics");
        if (capacityBytes <= 0 || usedBytes < 0 || images.size() > 1_024
                || diagnostics.size() > FirmwareLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Invalid firmware storage inspection");
        }
        ArrayList<FirmwareImageInspection> sortedImages = new ArrayList<>(images);
        sortedImages.sort(Comparator.comparing(inspection -> inspection.installation().imageId()));
        images = List.copyOf(sortedImages);
        ArrayList<FirmwareDiagnostic> sortedDiagnostics = new ArrayList<>(diagnostics);
        sortedDiagnostics.sort(Comparator.comparing(FirmwareDiagnostic::code)
                .thenComparing(FirmwareDiagnostic::message).thenComparingLong(FirmwareDiagnostic::offset));
        diagnostics = List.copyOf(sortedDiagnostics);
    }
}
