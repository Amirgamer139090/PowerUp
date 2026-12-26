package dev.powerup.hardware.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

public final class HardwareRuntimeStateStore {
    private static final int MAX_STATES = 128;
    private final TreeMap<UUID, HardwareRuntimeState> states = new TreeMap<>();

    public void save(HardwareRuntimeState state) {
        Objects.requireNonNull(state, "state");
        if (!states.containsKey(state.computerId()) && states.size() >= MAX_STATES) {
            throw new IllegalStateException("Hardware runtime state store is full");
        }
        states.put(state.computerId(), state);
    }

    public Optional<HardwareRuntimeState> find(UUID computerId) {
        return Optional.ofNullable(states.get(Objects.requireNonNull(computerId, "computerId")));
    }

    public List<HardwareRuntimeState> states() {
        return List.copyOf(new ArrayList<>(states.values()));
    }

    public void restore(Collection<HardwareRuntimeState> restored) {
        Objects.requireNonNull(restored, "restored");
        if (restored.size() > MAX_STATES) {
            throw new IllegalArgumentException("Too many hardware runtime states");
        }
        TreeMap<UUID, HardwareRuntimeState> decoded = new TreeMap<>();
        for (HardwareRuntimeState state : restored) {
            Objects.requireNonNull(state, "state");
            if (decoded.putIfAbsent(state.computerId(), state) != null) {
                throw new IllegalArgumentException("Duplicate hardware runtime state identity");
            }
        }
        states.clear();
        states.putAll(decoded);
    }

    public void remove(UUID computerId) {
        states.remove(Objects.requireNonNull(computerId, "computerId"));
    }

    public int size() {
        return states.size();
    }
}
