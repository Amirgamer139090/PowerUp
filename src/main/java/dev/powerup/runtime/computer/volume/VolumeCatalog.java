package dev.powerup.runtime.computer.volume;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Persistent, generation-aware volume catalog. Bounded, deterministically ordered by volume id,
 * with duplicate and sequence-uniqueness detection. A catalog with generation 0 is the explicit
 * empty initial state; a missing or corrupt persisted record is never interpreted as an empty catalog.
 */
public record VolumeCatalog(long generation, List<VolumeRecord> volumes) {
    public static final int MAX_VOLUMES = 64;
    public static final int MAX_CATALOG_BYTES = 65_536;

    public VolumeCatalog {
        if (generation < 0) {
            throw new IllegalArgumentException("Catalog generation must be non-negative");
        }
        Objects.requireNonNull(volumes, "volumes");
        if (volumes.size() > MAX_VOLUMES) {
            throw new IllegalArgumentException("Too many volumes in catalog");
        }
        List<VolumeRecord> sorted = new ArrayList<>(volumes);
        sorted.sort(Comparator.comparing((VolumeRecord v) -> v.volumeId().value()));
        for (int index = 0; index < sorted.size(); index++) {
            if (index > 0) {
                VolumeRecord previous = sorted.get(index - 1);
                VolumeRecord current = sorted.get(index);
                if (previous.volumeId().equals(current.volumeId())) {
                    throw new IllegalArgumentException("Duplicate volume id in catalog");
                }
                if (previous.sequence() == current.sequence()) {
                    throw new IllegalArgumentException("Duplicate volume sequence in catalog");
                }
            }
        }
        volumes = List.copyOf(sorted);
    }

    public static VolumeCatalog empty() {
        return new VolumeCatalog(0, List.of());
    }

    public Optional<VolumeRecord> volume(VolumeId id) {
        return volumes.stream().filter(v -> v.volumeId().equals(id)).findFirst();
    }

    public Optional<VolumeRecord> activeVolume(VolumeId id) {
        return volume(id).filter(v -> v.state() == VolumeState.ACTIVE);
    }

    public long nextSequence() {
        return volumes.stream().mapToLong(VolumeRecord::sequence).max().orElse(-1) + 1;
    }

    public VolumeCatalog withVolumes(List<VolumeRecord> newVolumes, long newGeneration) {
        return new VolumeCatalog(newGeneration, newVolumes);
    }
}
