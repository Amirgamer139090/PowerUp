package dev.powerup.runtime.device;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public record CapabilityProfile(Set<Capability> grantedCapabilities, Map<DeviceId, Set<Capability>> deviceGrants) {
    public CapabilityProfile {
        Objects.requireNonNull(grantedCapabilities, "grantedCapabilities");
        Objects.requireNonNull(deviceGrants, "deviceGrants");
        EnumSet<Capability> global = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        grantedCapabilities = Collections.unmodifiableSet(global);
        TreeMap<DeviceId, Set<Capability>> devices = new TreeMap<>((left, right) -> left.value().compareTo(right.value()));
        for (Map.Entry<DeviceId, Set<Capability>> entry : deviceGrants.entrySet()) {
            Objects.requireNonNull(entry.getKey(), "device");
            Objects.requireNonNull(entry.getValue(), "deviceGrants");
            EnumSet<Capability> granted = entry.getValue().isEmpty() ? EnumSet.noneOf(Capability.class)
                    : EnumSet.copyOf(entry.getValue());
            devices.put(entry.getKey(), Collections.unmodifiableSet(granted));
        }
        deviceGrants = Collections.unmodifiableMap(devices);
    }

    public static CapabilityProfile empty() {
        return new CapabilityProfile(Set.of(), Map.of());
    }

    public static CapabilityProfile of(Capability... capabilities) {
        return new CapabilityProfile(Set.of(capabilities), Map.of());
    }

    public boolean grants(DeviceId device, Capability capability) {
        if (!grantedCapabilities.contains(capability)) {
            return false;
        }
        Set<Capability> deviceGrant = deviceGrants.get(device);
        return deviceGrant == null || deviceGrant.contains(capability);
    }

    public Set<Capability> effectiveCapabilities(DeviceId device) {
        EnumSet<Capability> result = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        Set<Capability> deviceGrant = deviceGrants.get(device);
        if (deviceGrant != null) {
            result.retainAll(deviceGrant);
        }
        return Collections.unmodifiableSet(result);
    }

    public CapabilityProfile withGrant(Capability capability) {
        Objects.requireNonNull(capability, "capability");
        EnumSet<Capability> updated = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        updated.add(capability);
        return new CapabilityProfile(updated, deviceGrants);
    }

    public CapabilityProfile without(Capability capability) {
        Objects.requireNonNull(capability, "capability");
        EnumSet<Capability> updated = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        updated.remove(capability);
        TreeMap<DeviceId, Set<Capability>> devices = new TreeMap<>((left, right) -> left.value().compareTo(right.value()));
        devices.putAll(deviceGrants);
        return new CapabilityProfile(updated, devices);
    }

    public CapabilityProfile withDeviceGrant(DeviceId device, Set<Capability> capabilities) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(capabilities, "capabilities");
        TreeMap<DeviceId, Set<Capability>> devices = new TreeMap<>((left, right) -> left.value().compareTo(right.value()));
        devices.putAll(deviceGrants);
        devices.put(device, capabilities);
        return new CapabilityProfile(grantedCapabilities, devices);
    }
}
