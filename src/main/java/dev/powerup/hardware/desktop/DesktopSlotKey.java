package dev.powerup.hardware.desktop;

import java.util.Objects;

public record DesktopSlotKey(DesktopSlotType type, int index) implements Comparable<DesktopSlotKey> {
    public DesktopSlotKey {
        Objects.requireNonNull(type, "type");
        if (index < 0 || index > DesktopLimits.MAX_POSITION) {
            throw new IllegalArgumentException("Desktop slot index is outside its bounds");
        }
    }

    public static DesktopSlotKey of(DesktopSlotType type, int index) {
        return new DesktopSlotKey(type, index);
    }

    public static DesktopSlotKey singleton(DesktopSlotType type) {
        return new DesktopSlotKey(type, 0);
    }

    public String id() {
        return index == 0 ? type.name() : type.name() + "-" + index;
    }

    @Override
    public int compareTo(DesktopSlotKey other) {
        int byType = type.compareTo(other.type);
        return byType != 0 ? byType : Integer.compare(index, other.index);
    }
}
