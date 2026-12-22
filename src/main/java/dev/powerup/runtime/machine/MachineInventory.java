package dev.powerup.runtime.machine;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class MachineInventory {
    private final int slots;
    private final int maxCount;
    private final TreeMap<String, Long> contents = new TreeMap<>();

    public MachineInventory(int slots, int maxCount) {
        if (slots <= 0 || slots > MachineLimits.MAX_INVENTORY_SLOTS || maxCount <= 0
                || maxCount > MachineLimits.MAX_ITEM_COUNT) {
            throw new IllegalArgumentException("Invalid machine inventory limits");
        }
        this.slots = slots;
        this.maxCount = maxCount;
    }

    public int slots() {
        return slots;
    }

    public int maxCount() {
        return maxCount;
    }

    public int size() {
        return contents.size();
    }

    public long totalCount() {
        long total = 0;
        for (long count : contents.values()) {
            total += count;
        }
        return total;
    }

    public boolean isEmpty() {
        return contents.isEmpty();
    }

    public Map<String, Long> contents() {
        return Collections.unmodifiableMap(new TreeMap<>(contents));
    }

    public long get(String itemId) {
        MachineItem.requireItemId(itemId);
        return contents.getOrDefault(itemId, 0L);
    }

    public boolean canInsert(String itemId, long count) {
        return accepted(itemId, count) == count;
    }

    public long insert(String itemId, long count) {
        long accepted = accepted(itemId, count);
        if (accepted <= 0) {
            return 0;
        }
        contents.merge(itemId, accepted, Long::sum);
        return accepted;
    }

    public boolean insertExact(String itemId, long count) {
        if (!canInsert(itemId, count)) {
            return false;
        }
        contents.merge(itemId, count, Long::sum);
        return true;
    }

    public boolean canExtract(String itemId, long count) {
        if (count <= 0 || count > MachineLimits.MAX_ITEM_COUNT) {
            return false;
        }
        MachineItem.requireItemId(itemId);
        return contents.getOrDefault(itemId, 0L) >= count;
    }

    public boolean removeExact(String itemId, long count) {
        if (!canExtract(itemId, count)) {
            return false;
        }
        long remaining = contents.get(itemId) - count;
        if (remaining == 0) {
            contents.remove(itemId);
        } else {
            contents.put(itemId, remaining);
        }
        return true;
    }

    public long extract(String itemId, long count) {
        if (count <= 0 || count > MachineLimits.MAX_ITEM_COUNT) {
            return 0;
        }
        MachineItem.requireItemId(itemId);
        long extracted = Math.min(count, contents.getOrDefault(itemId, 0L));
        if (extracted <= 0) {
            return 0;
        }
        long remaining = contents.get(itemId) - extracted;
        if (remaining == 0) {
            contents.remove(itemId);
        } else {
            contents.put(itemId, remaining);
        }
        return extracted;
    }

    public void clear() {
        contents.clear();
    }

    public MachineInventory copy() {
        MachineInventory copy = new MachineInventory(slots, maxCount);
        copy.contents.putAll(contents);
        return copy;
    }

    private long accepted(String itemId, long count) {
        if (count <= 0 || count > MachineLimits.MAX_ITEM_COUNT) {
            return 0;
        }
        MachineItem.requireItemId(itemId);
        Long existing = contents.get(itemId);
        if (existing == null) {
            if (contents.size() >= slots) {
                return 0;
            }
            return Math.min(count, maxCount);
        }
        return Math.min(count, maxCount - existing);
    }
}
