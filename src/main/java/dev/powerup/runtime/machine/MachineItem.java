package dev.powerup.runtime.machine;

import java.util.Objects;
import java.util.regex.Pattern;

public record MachineItem(String itemId, long count) {
    private static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public MachineItem {
        Objects.requireNonNull(itemId, "itemId");
        if (itemId.length() > MachineLimits.MAX_ITEM_ID_LENGTH || !ITEM_ID.matcher(itemId).matches()
                || count <= 0 || count > MachineLimits.MAX_ITEM_COUNT) {
            throw new IllegalArgumentException("Invalid machine item");
        }
    }

    public static MachineItem of(String itemId, long count) {
        return new MachineItem(itemId, count);
    }

    public static String requireItemId(String itemId) {
        Objects.requireNonNull(itemId, "itemId");
        if (itemId.length() > MachineLimits.MAX_ITEM_ID_LENGTH || !ITEM_ID.matcher(itemId).matches()) {
            throw new IllegalArgumentException("Invalid machine item ID");
        }
        return itemId;
    }

    public MachineItem withCount(long newCount) {
        return new MachineItem(itemId, newCount);
    }
}
