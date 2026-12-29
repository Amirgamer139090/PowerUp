package dev.powerup.hardware.desktop;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

public final class DesktopComputerStore {
    private final TreeMap<UUID, DesktopComputer> computers = new TreeMap<>();

    public void save(DesktopComputer computer) {
        Objects.requireNonNull(computer, "computer");
        if (!computers.containsKey(computer.id()) && computers.size() >= DesktopLimits.MAX_COMPUTERS) {
            throw new DesktopException("TOO_MANY_COMPUTERS", "The desktop computer store is at its bound");
        }
        computers.put(computer.id(), computer);
    }

    public Optional<DesktopComputer> find(UUID id) {
        return Optional.ofNullable(computers.get(Objects.requireNonNull(id, "id")));
    }

    public DesktopComputer require(UUID id) {
        return find(id).orElseThrow(() -> new DesktopException("COMPUTER_NOT_FOUND", "The desktop computer does not exist"));
    }

    public List<DesktopComputer> computers() {
        return List.copyOf(new ArrayList<>(computers.values()));
    }

    public void restore(Collection<DesktopComputer> restored) {
        Objects.requireNonNull(restored, "restored");
        if (restored.size() > DesktopLimits.MAX_COMPUTERS) {
            throw new DesktopException("TOO_MANY_COMPUTERS", "The desktop restore exceeds its bound");
        }
        TreeMap<UUID, DesktopComputer> decoded = new TreeMap<>();
        for (DesktopComputer computer : restored) {
            Objects.requireNonNull(computer, "computer");
            if (decoded.putIfAbsent(computer.id(), computer) != null) {
                throw new DesktopException("DUPLICATE_COMPUTER_ID", "The desktop restore contains a duplicate identity");
            }
        }
        computers.clear();
        computers.putAll(decoded);
    }

    public int size() {
        return computers.size();
    }
}
