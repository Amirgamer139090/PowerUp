package dev.powerup.integration.neoforge;

import java.util.ArrayList;
import java.util.List;

public final class ComputerTickSchedule {
    private int nextIndex;

    public List<Integer> select(int computerCount, int maximumCycles) {
        if (computerCount < 0 || maximumCycles < 0) {
            throw new IllegalArgumentException("Tick schedule limits must be non-negative");
        }
        if (computerCount == 0 || maximumCycles == 0) {
            return List.of();
        }
        int cycles = Math.min(computerCount, maximumCycles);
        List<Integer> selected = new ArrayList<>(cycles);
        for (int index = 0; index < cycles; index++) {
            selected.add((nextIndex + index) % computerCount);
        }
        return List.copyOf(selected);
    }

    public void advance(int computerCount, int cycles) {
        if (computerCount <= 0 || cycles < 0) {
            throw new IllegalArgumentException("Invalid tick schedule advance");
        }
        nextIndex = (nextIndex + cycles) % computerCount;
    }

    public void reset() {
        nextIndex = 0;
    }
}
