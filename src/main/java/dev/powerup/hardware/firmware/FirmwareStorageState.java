package dev.powerup.hardware.firmware;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record FirmwareStorageState(FirmwareStorageBinding binding, List<FirmwareImageInstallation> installations,
                                   Optional<FirmwareImageId> activePrimary, Optional<FirmwareImageId> recovery,
                                   Optional<FirmwarePendingUpdate> pendingUpdate) {
    public FirmwareStorageState {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(installations, "installations");
        Objects.requireNonNull(activePrimary, "activePrimary");
        Objects.requireNonNull(recovery, "recovery");
        Objects.requireNonNull(pendingUpdate, "pendingUpdate");
        ArrayList<FirmwareImageInstallation> sorted = new ArrayList<>(installations);
        sorted.sort(Comparator.comparing(installation -> installation.imageId()));
        installations = List.copyOf(sorted);
        Set<FirmwareImageId> ids = new HashSet<>();
        Set<Long> sequences = new HashSet<>();
        int recoveryCount = 0;
        for (FirmwareImageInstallation installation : installations) {
            if (!ids.add(installation.imageId()) || !sequences.add(installation.sequence())
                    || installation.role() == FirmwareImageRole.RECOVERY && ++recoveryCount > 1) {
                throw new IllegalArgumentException("Duplicate or excessive firmware installation identity");
            }
        }
        if (pendingUpdate.isPresent()) {
            FirmwareImageInstallation candidate = pendingUpdate.orElseThrow().installation();
            if (ids.contains(candidate.imageId()) || sequences.contains(candidate.sequence())) {
                throw new IllegalArgumentException("Pending firmware update duplicates an installed identity");
            }
        }
    }

    public FirmwareStorageState withPending(FirmwarePendingUpdate value) {
        return new FirmwareStorageState(binding, installations, activePrimary, recovery, Optional.ofNullable(value));
    }

    public FirmwareStorageState withInstallations(List<FirmwareImageInstallation> value) {
        return new FirmwareStorageState(binding, value, activePrimary, recovery, pendingUpdate);
    }

    public FirmwareStorageState withActivePrimary(Optional<FirmwareImageId> value) {
        return new FirmwareStorageState(binding, installations, value, recovery, pendingUpdate);
    }

    public FirmwareStorageState withRecovery(Optional<FirmwareImageId> value) {
        return new FirmwareStorageState(binding, installations, activePrimary, value, pendingUpdate);
    }
}
