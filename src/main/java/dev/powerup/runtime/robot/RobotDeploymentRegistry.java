package dev.powerup.runtime.robot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class RobotDeploymentRegistry {
    public static final int MAX_DEPLOYED_ROBOTS = 1_024;

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private boolean persistentValid = true;

    public synchronized Reservation reserve(RobotHardwareSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (!persistentValid) {
            return new Reservation(false, "REGISTRY_INVALID");
        }
        if (entries.containsKey(snapshot.id())) {
            return new Reservation(false, "DUPLICATE_ROBOT");
        }
        if (entries.size() >= MAX_DEPLOYED_ROBOTS) {
            return new Reservation(false, "DEPLOYMENT_LIMIT");
        }
        entries.put(snapshot.id(), new Entry(snapshot, State.RESERVED));
        return new Reservation(true, "OK");
    }

    public synchronized boolean registerExisting(RobotHardwareSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (!persistentValid) {
            return false;
        }
        Entry existing = entries.get(snapshot.id());
        if (existing == null) {
            if (entries.size() >= MAX_DEPLOYED_ROBOTS) {
                return false;
            }
            entries.put(snapshot.id(), new Entry(snapshot, State.LOADED));
            return true;
        }
        if (existing.state() == State.LOADED) {
            return false;
        }
        if (existing.state() == State.RESERVED && !existing.snapshot().equals(snapshot)) {
            return false;
        }
        entries.put(snapshot.id(), new Entry(snapshot, State.LOADED));
        return true;
    }

    public synchronized boolean loaded(String robotId) {
        Entry entry = entries.get(robotId);
        if (entry == null) {
            return false;
        }
        if (entry.state() == State.LOADED) {
            return true;
        }
        entries.put(robotId, new Entry(entry.snapshot(), State.LOADED));
        return true;
    }

    public synchronized void unloaded(String robotId) {
        Entry entry = entries.get(robotId);
        if (entry != null && entry.state() == State.LOADED) {
            entries.put(robotId, new Entry(entry.snapshot(), State.UNLOADED));
        }
    }

    public synchronized Optional<RobotHardwareSnapshot> pickup(String robotId) {
        Entry entry = entries.get(robotId);
        if (entry == null || entry.state() != State.LOADED) {
            return Optional.empty();
        }
        entries.remove(robotId);
        return Optional.of(entry.snapshot());
    }

    public synchronized Optional<RobotHardwareSnapshot> remove(String robotId) {
        Entry entry = entries.remove(robotId);
        return entry == null ? Optional.empty() : Optional.of(entry.snapshot());
    }

    public synchronized void rollbackReservation(String robotId) {
        Entry entry = entries.get(robotId);
        if (entry != null && entry.state() == State.RESERVED) {
            entries.remove(robotId);
        }
    }

    public synchronized List<RobotHardwareSnapshot> persistentSnapshots() {
        List<RobotHardwareSnapshot> snapshots = new ArrayList<>();
        for (Entry entry : entries.values()) {
            if (entry.state() != State.RESERVED) {
                snapshots.add(entry.snapshot());
            }
        }
        return List.copyOf(snapshots);
    }

    public synchronized boolean restorePersistent(Collection<RobotHardwareSnapshot> snapshots) {
        Objects.requireNonNull(snapshots, "snapshots");
        if (snapshots.size() > MAX_DEPLOYED_ROBOTS) {
            persistentValid = false;
            return false;
        }
        Map<String, Entry> restored = new LinkedHashMap<>();
        for (RobotHardwareSnapshot snapshot : snapshots) {
            if (snapshot == null || restored.putIfAbsent(snapshot.id(), new Entry(snapshot, State.UNLOADED)) != null) {
                persistentValid = false;
                return false;
            }
        }
        entries.clear();
        entries.putAll(restored);
        persistentValid = true;
        return true;
    }

    public synchronized void invalidatePersistent() {
        persistentValid = false;
    }

    public synchronized boolean isPersistentValid() {
        return persistentValid;
    }

    public synchronized Optional<RobotHardwareSnapshot> get(String robotId) {
        Entry entry = entries.get(robotId);
        return entry == null ? Optional.empty() : Optional.of(entry.snapshot());
    }

    public synchronized int size() {
        return entries.size();
    }

    public record Reservation(boolean reserved, String code) {
    }

    private enum State {
        RESERVED,
        LOADED,
        UNLOADED
    }

    private record Entry(RobotHardwareSnapshot snapshot, State state) {
    }
}
