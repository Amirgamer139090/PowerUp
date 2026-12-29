package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwareSubtype;
import dev.powerup.hardware.HardwareTechnology;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.manufacturing.ManufacturingCapability;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Comparator;

public record EngineeringConstraintProfile(String profileId, int technologyTier,
                                           Set<HardwareSubtype> supportedSubtypes,
                                           Set<HardwareTechnology> supportedTechnologies,
                                           Set<ManufacturingCapability> supportedCapabilities,
                                           Set<HardwareInterfaceSpec.Protocol> supportedProtocols,
                                           Set<HardwarePhysicalSpec.FormFactor> supportedFormFactors,
                                           Set<HardwarePhysicalSpec.SocketType> supportedSockets,
                                           Set<HardwareMemoryTechnology> supportedMemoryTechnologies,
                                           Map<EngineeringLimitKey, EngineeringQuantity> limits) {
    public EngineeringConstraintProfile {
        profileId = EngineeringSupport.text("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH, false);
        EngineeringSupport.utf8Bound("profileId", profileId, EngineeringLimits.MAX_ID_LENGTH);
        if (technologyTier < 1 || technologyTier > EngineeringLimits.MAX_TECHNOLOGY_TIER) {
            throw new IllegalArgumentException("Invalid engineering technology tier");
        }
        supportedSubtypes = EngineeringSupport.enumSet(supportedSubtypes);
        supportedTechnologies = EngineeringSupport.enumSet(supportedTechnologies);
        supportedCapabilities = EngineeringSupport.orderedSet(supportedCapabilities,
                Comparator.comparing(ManufacturingCapability::id));
        supportedProtocols = EngineeringSupport.enumSet(supportedProtocols);
        supportedFormFactors = EngineeringSupport.enumSet(supportedFormFactors);
        supportedSockets = EngineeringSupport.enumSet(supportedSockets);
        supportedMemoryTechnologies = EngineeringSupport.enumSet(supportedMemoryTechnologies);
        if (supportedSubtypes.isEmpty() || supportedTechnologies.isEmpty() || supportedCapabilities.isEmpty()
                || supportedProtocols.isEmpty() || supportedFormFactors.isEmpty() || supportedSockets.isEmpty()
                || supportedMemoryTechnologies.isEmpty()) {
            throw new IllegalArgumentException("Engineering profile capability sets must not be empty");
        }
        Objects.requireNonNull(limits, "limits");
        if (limits.size() > EngineeringLimitKey.values().length) {
            throw new IllegalArgumentException("Too many engineering profile limits");
        }
        EnumMap<EngineeringLimitKey, EngineeringQuantity> copy = new EnumMap<>(EngineeringLimitKey.class);
        limits.forEach((key, value) -> {
            Objects.requireNonNull(key, "limitKey");
            Objects.requireNonNull(value, "limitValue");
            if (value.unit() != key.unit()) {
                throw new IllegalArgumentException("Engineering limit unit does not match its key");
            }
            if (copy.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Duplicate engineering limit");
            }
        });
        limits = Collections.unmodifiableMap(copy);
    }

    public EngineeringQuantity limit(EngineeringLimitKey key) {
        EngineeringQuantity value = limits.get(key);
        if (value == null) {
            throw new EngineeringException("PROFILE_LIMIT_MISSING", "Missing profile limit: " + key);
        }
        return value;
    }

    public boolean supports(HardwareSubtype subtype) {
        return supportedSubtypes.contains(subtype);
    }
}
