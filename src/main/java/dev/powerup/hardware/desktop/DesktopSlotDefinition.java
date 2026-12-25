package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareClearance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwareSlotAssignment;
import dev.powerup.hardware.HardwareSlotKind;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public record DesktopSlotDefinition(DesktopSlotKey key, HardwareComponentRole role, boolean required, boolean bootDevice,
                                    HardwareSlotAssignment assignment,
                                    Optional<Set<HardwareMemoryTechnology>> memoryTechnologies,
                                    Optional<Set<HardwareInterfaceSpec.Protocol>> protocols,
                                    OptionalInt requiredLanes,
                                    Set<HardwareInterfaceSpec.Capability> requiredCapabilities,
                                    Set<HardwarePhysicalSpec.FormFactor> supportedFormFactors,
                                    Optional<DesktopElectricalRequirements> electrical) {
    public DesktopSlotDefinition {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(assignment, "assignment");
        Objects.requireNonNull(memoryTechnologies, "memoryTechnologies");
        Objects.requireNonNull(protocols, "protocols");
        Objects.requireNonNull(requiredLanes, "requiredLanes");
        Objects.requireNonNull(requiredCapabilities, "requiredCapabilities");
        Objects.requireNonNull(supportedFormFactors, "supportedFormFactors");
        Objects.requireNonNull(electrical, "electrical");
        if (!assignment.id().equals(key.id()) || assignment.capacity() < 1 || assignment.capacity() > 1_000) {
            throw new IllegalArgumentException("Desktop slot assignment does not match its typed key");
        }
        if (assignment.exclusive() && assignment.capacity() != 1) {
            throw new IllegalArgumentException("An exclusive desktop slot must have capacity one");
        }
        if (requiredLanes.isPresent() && requiredLanes.getAsInt() < 1) {
            throw new IllegalArgumentException("Desktop slot lane requirement is invalid");
        }
        memoryTechnologies = memoryTechnologies.map(value -> Optional.of(DesktopSupport.enumSet(value))).orElse(Optional.empty());
        protocols = protocols.map(value -> Optional.of(DesktopSupport.enumSet(value))).orElse(Optional.empty());
        requiredCapabilities = DesktopSupport.enumSet(requiredCapabilities);
        supportedFormFactors = DesktopSupport.enumSet(supportedFormFactors);
        if (requiredCapabilities.size() > DesktopLimits.MAX_PORTS || supportedFormFactors.size() > 64) {
            throw new IllegalArgumentException("Desktop slot metadata exceeds its bound");
        }
    }

    public static DesktopSlotDefinition of(DesktopSlotKey key, HardwareComponentRole role, boolean required,
                                           HardwareSlotAssignment assignment) {
        return new DesktopSlotDefinition(key, role, required, false, assignment, Optional.empty(), Optional.empty(),
                OptionalInt.empty(), Set.of(), Set.of(), Optional.empty());
    }

    public HardwareSlotKind kind() {
        return assignment.kind();
    }

    public int capacity() {
        return assignment.capacity();
    }

    public boolean exclusive() {
        return assignment.exclusive();
    }

    public Optional<HardwareClearance> clearance() {
        return assignment.clearance();
    }
}
