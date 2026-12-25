package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwarePlatformContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record DesktopPlatformDefinition(DesktopPlatformKey key, String name, String manufacturer,
                                        List<DesktopSlotDefinition> slots, HardwarePlatformContext context,
                                        DesktopPlatformOrigin origin, boolean obsolete,
                                        Optional<HardwareModelKey> motherboardModel, Optional<HardwareModelKey> caseModel) {
    public DesktopPlatformDefinition(DesktopPlatformKey key, String name, String manufacturer,
                                     List<DesktopSlotDefinition> slots, HardwarePlatformContext context,
                                     DesktopPlatformOrigin origin, boolean obsolete) {
        this(key, name, manufacturer, slots, context, origin, obsolete, Optional.empty(), Optional.empty());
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
}
