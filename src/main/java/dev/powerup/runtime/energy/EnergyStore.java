package dev.powerup.runtime.energy;

import java.util.Objects;

/**
 * Platform-independent bounded energy store. Energy is measured in abstract
 * units (1 unit = 1 RF-equivalent). All operations are checked for overflow,
 * negative values, and capacity limits.
 */
public final class EnergyStore {
    private final long capacity;
    private final long maxInput;
    private final long maxOutput;
    private long stored;

    public EnergyStore(long capacity, long maxInput, long maxOutput, long initialStored) {
        if (capacity < 0 || capacity > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Capacity must be between 0 and Integer.MAX_VALUE");
        }
        if (maxInput < 0 || maxInput > capacity) {
            throw new IllegalArgumentException("Max input must be between 0 and capacity");
        }
        if (maxOutput < 0 || maxOutput > capacity) {
            throw new IllegalArgumentException("Max output must be between 0 and capacity");
        }
        if (initialStored < 0 || initialStored > capacity) {
            throw new IllegalArgumentException("Initial stored energy must be between 0 and capacity");
        }
        this.capacity = capacity;
        this.maxInput = maxInput;
        this.maxOutput = maxOutput;
        this.stored = initialStored;
    }

    public long insert(long amount) {
        if (amount <= 0) {
            return 0;
        }
        long accepted = Math.min(amount, maxInput);
        long space = capacity - stored;
        long inserted = Math.min(accepted, space);
        stored += inserted;
        return inserted;
    }

    public long extract(long amount) {
        if (amount <= 0) {
            return 0;
        }
        long requested = Math.min(amount, maxOutput);
        long extracted = Math.min(requested, stored);
        stored -= extracted;
        return extracted;
    }

    public long generate(long amount) {
        if (amount <= 0) {
            return 0;
        }
        long generated = Math.min(amount, capacity - stored);
        stored += generated;
        return generated;
    }

    public long consume(long amount) {
        if (amount <= 0) {
            return 0;
        }
        long consumed = Math.min(amount, stored);
        stored -= consumed;
        return consumed;
    }

    public long transferTo(EnergyStore destination, long amount) {
        Objects.requireNonNull(destination, "destination");
        if (destination == this || amount <= 0) {
            return 0;
        }
        long transferred = Math.min(amount, Math.min(maxOutput, stored));
        transferred = Math.min(transferred, Math.min(destination.maxInput, destination.capacity - destination.stored));
        stored -= transferred;
        destination.stored += transferred;
        return transferred;
    }

    public long getStored() {
        return stored;
    }

    public long getCapacity() {
        return capacity;
    }

    public long getMaxInput() {
        return maxInput;
    }

    public long getMaxOutput() {
        return maxOutput;
    }

    public boolean isEmpty() {
        return stored <= 0;
    }

    public boolean isFull() {
        return stored >= capacity;
    }

    public void setStored(long value) {
        if (value < 0 || value > capacity) {
            throw new IllegalArgumentException("Stored energy must be between 0 and capacity");
        }
        this.stored = value;
    }
}
