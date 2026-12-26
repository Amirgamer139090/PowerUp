package dev.powerup.runtime.device;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class DeviceRegistry {
    private final Map<DeviceId, RegisteredDevice> devices = new LinkedHashMap<>();
    private final Map<DeviceId, Set<DeviceId>> assignments = new HashMap<>();

    public synchronized void register(DeviceAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter");
        register(adapter.metadata(), adapter);
    }

    public synchronized void register(DeviceMetadata metadata, DeviceAdapter adapter) {
        Objects.requireNonNull(metadata, "metadata");
        Objects.requireNonNull(adapter, "adapter");
        DeviceMetadata adapterMetadata = Objects.requireNonNull(adapter.metadata(), "adapter.metadata()");
        if (metadata.state() == DeviceState.REMOVED || adapterMetadata.state() == DeviceState.REMOVED) {
            throw new IllegalArgumentException("Removed devices cannot be registered");
        }
        if (devices.containsKey(metadata.id())) {
            throw new IllegalArgumentException("Device identifier is already registered");
        }
        if (!metadata.id().equals(adapterMetadata.id()) || !metadata.type().equals(adapterMetadata.type())
                || !metadata.apiVersion().matches(adapterMetadata.apiVersion())
                || !metadata.supportedCapabilities().equals(adapterMetadata.supportedCapabilities())) {
            throw new IllegalArgumentException("Device metadata does not match its adapter");
        }
        devices.put(metadata.id(), new RegisteredDevice(metadata, adapter));
    }

    public synchronized Optional<DeviceMetadata> metadata(DeviceId id) {
        RegisteredDevice device = devices.get(id);
        return device == null ? Optional.empty() : Optional.of(device.metadata);
    }

    public synchronized Optional<DeviceAdapter> adapter(DeviceId id) {
        RegisteredDevice device = devices.get(id);
        if (device == null || device.metadata.state() != DeviceState.AVAILABLE || device.adapter == null) {
            return Optional.empty();
        }
        return Optional.of(device.adapter);
    }

    public synchronized boolean remove(DeviceId id) {
        RegisteredDevice device = devices.get(id);
        if (device == null || device.metadata.state() == DeviceState.REMOVED) {
            return false;
        }
        devices.put(id, new RegisteredDevice(device.metadata.withState(DeviceState.REMOVED), null));
        assignments.remove(id);
        assignments.values().forEach(assigned -> assigned.remove(id));
        return true;
    }

    public synchronized void assign(DeviceId owner, DeviceId device) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(device, "device");
        RegisteredDevice ownerDevice = devices.get(owner);
        RegisteredDevice assignedDevice = devices.get(device);
        if (ownerDevice == null || assignedDevice == null || ownerDevice.metadata.state() != DeviceState.AVAILABLE
                || assignedDevice.metadata.state() != DeviceState.AVAILABLE) {
            throw new IllegalArgumentException("Both devices must be registered and available for assignment");
        }
        if (!owner.equals(device)) {
            assignments.computeIfAbsent(owner, ignored -> new HashSet<>()).add(device);
        }
    }

    public synchronized void unassign(DeviceId owner, DeviceId device) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(device, "device");
        Set<DeviceId> assigned = assignments.get(owner);
        if (assigned != null) {
            assigned.remove(device);
            if (assigned.isEmpty()) {
                assignments.remove(owner);
            }
        }
    }

    public synchronized boolean isAssigned(DeviceId owner, DeviceId device) {
        if (owner == null || device == null) {
            return false;
        }
        if (owner.equals(device)) {
            return devices.containsKey(owner);
        }
        Set<DeviceId> assigned = assignments.get(owner);
        return assigned != null && assigned.contains(device);
    }

    public synchronized boolean detach(DeviceId device) {
        Objects.requireNonNull(device, "device");
        boolean removed = devices.remove(device) != null;
        assignments.remove(device);
        assignments.values().forEach(assigned -> assigned.remove(device));
        return removed;
    }

    public synchronized void detachAssigned(DeviceId owner) {
        Objects.requireNonNull(owner, "owner");
        Set<DeviceId> assigned = assignments.remove(owner);
        if (assigned != null) {
            for (DeviceId device : assigned) {
                if (!owner.equals(device)) {
                    devices.remove(device);
                    assignments.values().forEach(other -> other.remove(device));
                }
            }
        }
        assignments.values().forEach(other -> other.remove(owner));
    }

    public synchronized boolean setState(DeviceId id, DeviceState state) {
        Objects.requireNonNull(state, "state");
        RegisteredDevice device = devices.get(id);
        if (device == null || device.metadata.state() == DeviceState.REMOVED || state == DeviceState.REMOVED) {
            return false;
        }
        devices.put(id, new RegisteredDevice(device.metadata.withState(state), device.adapter));
        return true;
    }

    public synchronized boolean revokeCapability(DeviceId id, Capability capability) {
        Objects.requireNonNull(capability, "capability");
        RegisteredDevice device = devices.get(id);
        if (device == null || !device.metadata.supportedCapabilities().contains(capability)) {
            return false;
        }
        EnumSet<Capability> updated = device.metadata.supportedCapabilities().isEmpty()
                ? EnumSet.noneOf(Capability.class) : EnumSet.copyOf(device.metadata.supportedCapabilities());
        updated.remove(capability);
        devices.put(id, new RegisteredDevice(device.metadata.withCapabilities(updated), device.adapter));
        return true;
    }

    public synchronized List<DeviceMetadata> devices() {
        List<DeviceMetadata> result = new ArrayList<>();
        for (RegisteredDevice device : devices.values()) {
            result.add(device.metadata);
        }
        result.sort(Comparator.comparing(metadata -> metadata.id().value()));
        return List.copyOf(result);
    }

    private record RegisteredDevice(DeviceMetadata metadata, DeviceAdapter adapter) {
    }
}
