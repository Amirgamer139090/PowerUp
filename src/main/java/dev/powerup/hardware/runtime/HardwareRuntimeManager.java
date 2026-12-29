package dev.powerup.hardware.runtime;

import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.vm.VmModuleLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class HardwareRuntimeManager {
    private final DevicePlatformService platforms;
    private final Map<UUID, HardwareRuntime> runtimes = new LinkedHashMap<>();

    public HardwareRuntimeManager(DevicePlatformService platforms) {
        this.platforms = Objects.requireNonNull(platforms, "platforms");
    }

    public HardwareRuntime create(DesktopComputer computer, UUID requester, StorageBackend storage,
                                  VmModuleLoader moduleLoader) {
        return create(computer, requester, List.of(Objects.requireNonNull(storage, "storage")), moduleLoader);
    }

    public HardwareRuntime create(DesktopComputer computer, UUID requester, List<StorageBackend> storage,
                                  VmModuleLoader moduleLoader) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(requester, "requester");
        platforms.requireOwner(computer, requester);
        if (runtimes.containsKey(computer.id())) {
            throw new HardwareRuntimeException("DUPLICATE_COMPUTER", "A runtime already exists for this computer");
        }
        HardwareRuntime runtime = new HardwareRuntime(computer, platforms, storage, moduleLoader);
        runtimes.put(computer.id(), runtime);
        return runtime;
    }

    public HardwareRuntime get(UUID computerId, UUID requester) {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(requester, "requester");
        HardwareRuntime runtime = runtimes.get(computerId);
        if (runtime == null) {
            throw new HardwareRuntimeException("COMPUTER_NOT_FOUND", "Computer runtime does not exist");
        }
        platforms.requireOwner(runtime.computer(), requester);
        return runtime;
    }

    public HardwareRuntime update(DesktopComputer computer, UUID requester) {
        Objects.requireNonNull(computer, "computer");
        HardwareRuntime runtime = get(computer.id(), requester);
        platforms.requireOwner(computer, requester);
        runtime.updateComputer(computer);
        return runtime;
    }

    public List<HardwareRuntime> computers(UUID requester) {
        Objects.requireNonNull(requester, "requester");
        List<HardwareRuntime> result = new ArrayList<>();
        for (HardwareRuntime runtime : runtimes.values()) {
            if (runtime.computer().ownerId().filter(requester::equals).isPresent()) {
                result.add(runtime);
            }
        }
        result.sort(java.util.Comparator.comparing(runtime -> runtime.computer().id().toString()));
        return List.copyOf(result);
    }

    public HardwareExecutionResult tick(UUID computerId, UUID requester) {
        return get(computerId, requester).tick();
    }

    public void tickAll() {
        for (HardwareRuntime runtime : runtimes.values()) {
            runtime.tick();
        }
    }

    public void remove(UUID computerId, UUID requester) {
        HardwareRuntime runtime = get(computerId, requester);
        runtime.remove();
        runtimes.remove(computerId);
    }

    public void deactivateAll() {
        for (HardwareRuntime runtime : runtimes.values()) {
            runtime.deactivate();
        }
    }

    public void activateAll() {
        for (HardwareRuntime runtime : runtimes.values()) {
            runtime.activate();
        }
    }

    public List<HardwareRuntimeState> snapshots() {
        List<HardwareRuntimeState> result = new ArrayList<>();
        for (HardwareRuntime runtime : runtimes.values()) {
            result.add(runtime.snapshot());
        }
        result.sort(java.util.Comparator.comparing(state -> state.computerId().toString()));
        return List.copyOf(result);
    }

    public void saveSnapshots(HardwareRuntimeStateStore store) {
        Objects.requireNonNull(store, "store");
        for (HardwareRuntimeState state : snapshots()) {
            store.save(state);
        }
    }

    public boolean contains(UUID computerId) {
        return runtimes.containsKey(Objects.requireNonNull(computerId, "computerId"));
    }

    public int size() {
        return runtimes.size();
    }
}
