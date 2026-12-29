package dev.powerup.standalone;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

public record CapabilityPolicy(Set<Capability> grantedCapabilities) {
    public enum Capability {
        STDIN,
        STDOUT,
        STDERR,
        SYSTEM,
        TIME,
        VIRTUAL_STORAGE,
        HOST_FILESYSTEM,
        ENVIRONMENT,
        NETWORK,
        PROCESS
    }

    public CapabilityPolicy {
        Objects.requireNonNull(grantedCapabilities, "grantedCapabilities");
        EnumSet<Capability> copy = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        grantedCapabilities = Collections.unmodifiableSet(copy);
    }

    public static CapabilityPolicy none() {
        return new CapabilityPolicy(Set.of());
    }

    public static CapabilityPolicy defaults() {
        return of(Capability.STDOUT, Capability.STDERR);
    }

    public static CapabilityPolicy of(Capability... capabilities) {
        Objects.requireNonNull(capabilities, "capabilities");
        return new CapabilityPolicy(Set.of(capabilities));
    }

    public boolean allows(Capability capability) {
        return grantedCapabilities.contains(Objects.requireNonNull(capability, "capability"));
    }

    public CapabilityPolicy with(Capability... capabilities) {
        Objects.requireNonNull(capabilities, "capabilities");
        EnumSet<Capability> updated = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        updated.addAll(Set.of(capabilities));
        return new CapabilityPolicy(updated);
    }

    public CapabilityPolicy without(Capability... capabilities) {
        Objects.requireNonNull(capabilities, "capabilities");
        EnumSet<Capability> updated = grantedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(grantedCapabilities);
        updated.removeAll(Set.of(capabilities));
        return new CapabilityPolicy(updated);
    }

    public Set<Capability> granted() {
        return grantedCapabilities;
    }
}
