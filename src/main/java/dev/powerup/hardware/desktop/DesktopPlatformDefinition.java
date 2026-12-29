package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwarePlatformContext;
import dev.powerup.hardware.platform.DevicePinDefinition;
import dev.powerup.hardware.platform.DevicePlatformMetadata;
import dev.powerup.hardware.platform.IntegratedComponentDefinition;
import dev.powerup.hardware.platform.PlatformCapability;
import dev.powerup.hardware.platform.PlatformFamily;
import dev.powerup.hardware.platform.PlatformPortDefinition;
import dev.powerup.hardware.platform.PlatformPowerSpec;
import dev.powerup.hardware.platform.PlatformThermalSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record DesktopPlatformDefinition(DesktopPlatformKey key, String name, String manufacturer,
                                        List<DesktopSlotDefinition> slots, HardwarePlatformContext context,
                                        DesktopPlatformOrigin origin, boolean obsolete,
                                        Optional<HardwareModelKey> motherboardModel, Optional<HardwareModelKey> caseModel,
                                        Optional<DevicePlatformMetadata> devicePlatform) {
    public DesktopPlatformDefinition(DesktopPlatformKey key, String name, String manufacturer,
                                     List<DesktopSlotDefinition> slots, HardwarePlatformContext context,
                                     DesktopPlatformOrigin origin, boolean obsolete) {
        this(key, name, manufacturer, slots, context, origin, obsolete, Optional.empty(), Optional.empty());
    }

    public DesktopPlatformDefinition(DesktopPlatformKey key, String name, String manufacturer,
                                     List<DesktopSlotDefinition> slots, HardwarePlatformContext context,
                                     DesktopPlatformOrigin origin, boolean obsolete,
                                     Optional<HardwareModelKey> motherboardModel, Optional<HardwareModelKey> caseModel) {
        this(key, name, manufacturer, slots, context, origin, obsolete, motherboardModel, caseModel, Optional.empty());
    }

    public DesktopPlatformDefinition {
        Objects.requireNonNull(key, "key");
        name = DesktopSupport.text("name", name, 128);
        manufacturer = DesktopSupport.text("manufacturer", manufacturer, 128);
        Objects.requireNonNull(slots, "slots");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(motherboardModel, "motherboardModel");
        Objects.requireNonNull(caseModel, "caseModel");
        Objects.requireNonNull(devicePlatform, "devicePlatform");
        if (!context.platformId().equals(key.platformId())) {
            throw new IllegalArgumentException("Desktop platform context does not match its key");
        }
        if (slots.isEmpty() || slots.size() > DesktopLimits.MAX_SLOTS) {
            throw new IllegalArgumentException("Desktop platform must define a bounded nonempty slot set");
        }
        List<DesktopSlotDefinition> sorted = new ArrayList<>(slots);
        sorted.sort(java.util.Comparator.comparing(DesktopSlotDefinition::key));
        for (int index = 1; index < sorted.size(); index++) {
            if (sorted.get(index - 1).key().equals(sorted.get(index).key())) {
                throw new IllegalArgumentException("Duplicate desktop slot definition");
            }
        }
        slots = List.copyOf(sorted);
        if (devicePlatform.isPresent()) {
            DevicePlatformMetadata metadata = devicePlatform.orElseThrow();
            for (IntegratedComponentDefinition component : metadata.integratedComponents()) {
                DesktopSlotDefinition slot = slots.stream().filter(candidate -> candidate.key().equals(component.slot()))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException(
                                "Integrated component references an unknown slot"));
                if (slot.role() != component.role() || component.position() >= slot.capacity()) {
                    throw new IllegalArgumentException("Integrated component does not match its slot");
                }
            }
            for (PlatformPortDefinition port : metadata.ports()) {
                DesktopSlotDefinition slot = slots.stream().filter(candidate -> candidate.key().equals(port.slot()))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException(
                                "Platform port references an unknown slot"));
                if (port.position() >= slot.capacity()) {
                    throw new IllegalArgumentException("Platform port references an invalid component position");
                }
            }
        }
    }

    public Optional<DesktopSlotDefinition> slot(DesktopSlotKey key) {
        return slots.stream().filter(value -> value.key().equals(key)).findFirst();
    }

    public List<DesktopSlotDefinition> requiredSlots() {
        return slots.stream().filter(DesktopSlotDefinition::required).toList();
    }

    public List<DesktopSlotDefinition> bootSlots() {
        return slots.stream().filter(DesktopSlotDefinition::bootDevice).toList();
    }

    public PlatformFamily family() {
        return devicePlatform.map(DevicePlatformMetadata::family).orElse(PlatformFamily.DESKTOP);
    }

    public List<IntegratedComponentDefinition> integratedComponents() {
        return devicePlatform.map(DevicePlatformMetadata::integratedComponents).orElse(List.of());
    }

    public List<PlatformPortDefinition> devicePorts() {
        return devicePlatform.map(DevicePlatformMetadata::ports).orElse(List.of());
    }

    public List<DevicePinDefinition> pins() {
        return devicePlatform.map(DevicePlatformMetadata::pins).orElse(List.of());
    }

    public PlatformPowerSpec power() {
        return devicePlatform.map(DevicePlatformMetadata::power).orElseGet(PlatformPowerSpec::unknown);
    }

    public PlatformThermalSpec thermal() {
        return devicePlatform.map(DevicePlatformMetadata::thermal).orElseGet(PlatformThermalSpec::unknown);
    }

    public Set<PlatformCapability> capabilities() {
        return devicePlatform.map(DevicePlatformMetadata::capabilities).orElse(Set.of());
    }
}
