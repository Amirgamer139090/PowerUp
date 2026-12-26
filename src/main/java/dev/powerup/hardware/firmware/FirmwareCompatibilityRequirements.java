package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareFirmwareCapability;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.platform.PlatformFamily;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public record FirmwareCompatibilityRequirements(Optional<HardwareModelKey> motherboardModel,
                                                Optional<DesktopPlatformKey> platform,
                                                Optional<PlatformFamily> platformFamily,
                                                Set<HardwareFirmwareCapability> requiredCapabilities,
                                                OptionalInt minimumFirmwareVersion) {
    private static final Comparator<HardwareFirmwareCapability> CAPABILITY_ORDER = Comparator
            .comparing(HardwareFirmwareCapability::identifier).thenComparingInt(HardwareFirmwareCapability::version);

    public FirmwareCompatibilityRequirements {
        Objects.requireNonNull(motherboardModel, "motherboardModel");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(platformFamily, "platformFamily");
        Objects.requireNonNull(requiredCapabilities, "requiredCapabilities");
        Objects.requireNonNull(minimumFirmwareVersion, "minimumFirmwareVersion");
        if (requiredCapabilities.size() > 64 || minimumFirmwareVersion.isPresent()
                && (minimumFirmwareVersion.getAsInt() < 1 || minimumFirmwareVersion.getAsInt() > 1_000_000)) {
            throw new IllegalArgumentException("Invalid firmware compatibility requirements");
        }
        ArrayList<HardwareFirmwareCapability> sorted = new ArrayList<>(requiredCapabilities);
        sorted.sort(CAPABILITY_ORDER);
        requiredCapabilities = Collections.unmodifiableSet(new LinkedHashSet<>(sorted));
    }

    public static FirmwareCompatibilityRequirements none() {
        return new FirmwareCompatibilityRequirements(Optional.empty(), Optional.empty(), Optional.empty(),
                Set.of(), OptionalInt.empty());
    }

    public boolean isEmpty() {
        return motherboardModel.isEmpty() && platform.isEmpty() && platformFamily.isEmpty()
                && requiredCapabilities.isEmpty() && minimumFirmwareVersion.isEmpty();
    }
}
