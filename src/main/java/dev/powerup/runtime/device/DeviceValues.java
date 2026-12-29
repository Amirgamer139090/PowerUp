package dev.powerup.runtime.device;

import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.DictValue;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;

public final class DeviceValues {
    private static final long MAX_GRAPH_WORK = 1_000_000;

    private DeviceValues() {
    }

    public static boolean matches(DeviceValueType type, Value value) {
        if (value == null || !isSafeGuestValue(value)) {
            return false;
        }
        if (type == DeviceValueType.ANY) {
            return true;
        }
        return switch (type) {
            case NONE -> value instanceof dev.powerup.runtime.NoneValue;
            case BOOL -> value instanceof dev.powerup.runtime.BooleanValue;
            case INT -> value instanceof dev.powerup.runtime.IntValue;
            case FLOAT -> value instanceof dev.powerup.runtime.FloatValue;
            case STRING -> value instanceof dev.powerup.runtime.StringValue;
            case LIST -> value instanceof ListValue;
            case DICT -> value instanceof DictValue;
            case RANGE -> value instanceof dev.powerup.runtime.RangeValue;
            case ANY -> true;
        };
    }

    public static boolean isSafeGuestValue(Value root) {
        if (root == null) {
            return false;
        }
        ArrayDeque<Value> pending = new ArrayDeque<>();
        IdentityHashMap<Value, Boolean> seen = new IdentityHashMap<>();
        pending.add(root);
        long work = 0;
        while (!pending.isEmpty()) {
            work++;
            if (work > MAX_GRAPH_WORK) {
                return false;
            }
            Value value = pending.removeFirst();
            if (seen.put(value, Boolean.TRUE) != null) {
                continue;
            }
            if (value instanceof dev.powerup.runtime.NoneValue || value instanceof dev.powerup.runtime.BooleanValue
                    || value instanceof dev.powerup.runtime.IntValue || value instanceof dev.powerup.runtime.FloatValue
                    || value instanceof dev.powerup.runtime.StringValue || value instanceof dev.powerup.runtime.RangeValue) {
                continue;
            }
            if (value instanceof ListValue list) {
                pending.addAll(list.elements());
            } else if (value instanceof DictValue dictionary) {
                for (DictionaryEntry entry : dictionary.entries()) {
                    pending.add(entry.key());
                    pending.add(entry.value());
                }
            } else {
                return false;
            }
        }
        return true;
    }

    public static long payloadSize(Value root, long limit) {
        if (root == null || limit < 0) {
            return -1;
        }
        ArrayDeque<Value> pending = new ArrayDeque<>();
        IdentityHashMap<Value, Boolean> seen = new IdentityHashMap<>();
        pending.add(root);
        long total = 0;
        long work = 0;
        while (!pending.isEmpty()) {
            work++;
            if (work > MAX_GRAPH_WORK) {
                return -1;
            }
            Value value = pending.removeFirst();
            if (seen.put(value, Boolean.TRUE) != null) {
                continue;
            }
            long bytes = value.resourceBytes();
            if (bytes < 0 || total > limit - bytes) {
                return -1;
            }
            total += bytes;
            if (value instanceof ListValue list) {
                pending.addAll(list.elements());
            } else if (value instanceof DictValue dictionary) {
                for (DictionaryEntry entry : dictionary.entries()) {
                    pending.add(entry.key());
                    pending.add(entry.value());
                }
            }
        }
        return total;
    }
}
