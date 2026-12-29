package dev.powerup.hardware;

import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public record HardwarePlatformContext(String platformId, Optional<String> architecture, OptionalInt firmwareVersion,
                                       Optional<Set<HardwareFirmwareCapability>> capabilities,
                                       Optional<Set<HardwareMemoryTechnology>> memoryTechnologies,
                                       Optional<Set<HardwareInterfaceSpec.Protocol>> bootProtocols,
                                       Optional<Boolean> secureBootRequired, Optional<Boolean> secureBootSupported) {
    private static final Comparator<HardwareFirmwareCapability> CAPABILITY_ORDER = Comparator
            .comparing(HardwareFirmwareCapability::identifier).thenComparingInt(HardwareFirmwareCapability::version);

    public HardwarePlatformContext {
        platformId = HardwareSpecSupport.text("platformId", platformId, 128);
        Objects.requireNonNull(architecture, "architecture");
        architecture = architecture.map(value -> HardwareSpecSupport.text("architecture", value, 128));
        Objects.requireNonNull(firmwareVersion, "firmwareVersion");
        if (firmwareVersion.isPresent() && (firmwareVersion.getAsInt() < 1 || firmwareVersion.getAsInt() > 1_000_000)) {
            throw new IllegalArgumentException("Platform firmware version is invalid");
        }
        Objects.requireNonNull(capabilities, "capabilities");
        if (capabilities.isPresent()) {
            capabilities = Optional.of(HardwareSpecSupport.orderedSet(capabilities.orElseThrow(), CAPABILITY_ORDER));
        }
        Objects.requireNonNull(memoryTechnologies, "memoryTechnologies");
        if (memoryTechnologies.isPresent()) {
            memoryTechnologies = Optional.of(HardwareSpecSupport.enumSet(memoryTechnologies.orElseThrow()));
        }
        Objects.requireNonNull(bootProtocols, "bootProtocols");
        if (bootProtocols.isPresent()) {
            bootProtocols = Optional.of(HardwareSpecSupport.enumSet(bootProtocols.orElseThrow()));
        }
        Objects.requireNonNull(secureBootRequired, "secureBootRequired");
        Objects.requireNonNull(secureBootSupported, "secureBootSupported");
    }

    public static HardwarePlatformContext unknown(String platformId) {
        return new HardwarePlatformContext(platformId, Optional.empty(), OptionalInt.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }
}
