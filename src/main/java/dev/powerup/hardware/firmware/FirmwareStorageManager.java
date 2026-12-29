package dev.powerup.hardware.firmware;

import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.runtime.storage.StorageBackend;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

public final class FirmwareStorageManager {
    @FunctionalInterface
    public interface BackendFactory {
        StorageBackend create(FirmwareStorageBinding binding);
    }

    private final BackendFactory backendFactory;
    private final FirmwareLimits limits;
    private final TreeMap<UUID, Entry> entries = new TreeMap<>();

    public FirmwareStorageManager(BackendFactory backendFactory, FirmwareLimits limits) {
        this.backendFactory = Objects.requireNonNull(backendFactory, "backendFactory");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    public FirmwareStorage open(DesktopComputer computer, UUID requesterId) {
        FirmwareStorageBinding binding = FirmwareMotherboards.binding(computer, requesterId);
        UUID owner = computer.ownerId().orElseThrow();
        Entry existing = entries.get(binding.motherboardId());
        if (existing != null) {
            if (!existing.storage.binding().equals(binding)) {
                throw new FirmwareException("MOTHERBOARD_BINDING_CONFLICT",
                        "The motherboard is already bound to another computer");
            }
            if (existing.storage.ownerId().equals(owner)) {
                return existing.storage;
            }
            FirmwareStorage reopened = new FirmwareStorage(binding, existing.backend, limits, owner);
            entries.put(binding.motherboardId(), new Entry(existing.backend, reopened));
            return reopened;
        }
        StorageBackend backend = Objects.requireNonNull(backendFactory.create(binding),
                "The firmware backend factory returned null");
        FirmwareStorage storage = new FirmwareStorage(binding, backend, limits, owner);
        entries.put(binding.motherboardId(), new Entry(backend, storage));
        return storage;
    }

    public FirmwareStorage restore(FirmwareStorageBinding binding, StorageBackend backend, UUID ownerId) {
        Objects.requireNonNull(binding, "binding");
        Objects.requireNonNull(backend, "backend");
        Objects.requireNonNull(ownerId, "ownerId");
        if (entries.containsKey(binding.motherboardId())) {
            throw new FirmwareException("DUPLICATE_MOTHERBOARD_IDENTITY",
                    "The firmware restore contains a duplicate motherboard identity");
        }
        FirmwareStorage storage = new FirmwareStorage(binding, backend, limits, ownerId);
        entries.put(binding.motherboardId(), new Entry(backend, storage));
        return storage;
    }

    public Optional<FirmwareStorage> find(UUID motherboardId) {
        Entry entry = entries.get(Objects.requireNonNull(motherboardId, "motherboardId"));
        return entry == null ? Optional.empty() : Optional.of(entry.storage);
    }

    public List<FirmwareStorage> storages() {
        return List.copyOf(new ArrayList<>(entries.values().stream().map(entry -> entry.storage).toList()));
    }

    public int size() {
        return entries.size();
    }

    private record Entry(StorageBackend backend, FirmwareStorage storage) {
    }
}
