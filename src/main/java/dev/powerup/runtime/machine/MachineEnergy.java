package dev.powerup.runtime.machine;

public interface MachineEnergy {
    long stored();

    long capacity();

    long maxInput();

    long maxOutput();

    long insert(long amount);

    long extract(long amount);

    void setStored(long amount);
}
