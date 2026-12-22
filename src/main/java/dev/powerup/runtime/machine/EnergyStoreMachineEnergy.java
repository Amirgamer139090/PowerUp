package dev.powerup.runtime.machine;

import dev.powerup.runtime.energy.EnergyStore;
import java.util.Objects;

public final class EnergyStoreMachineEnergy implements MachineEnergy {
    private final EnergyStore store;

    public EnergyStoreMachineEnergy(EnergyStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public long stored() {
        return store.getStored();
    }

    @Override
    public long capacity() {
        return store.getCapacity();
    }

    @Override
    public long maxInput() {
        return store.getMaxInput();
    }

    @Override
    public long maxOutput() {
        return store.getMaxOutput();
    }

    @Override
    public long insert(long amount) {
        return store.insert(amount);
    }

    @Override
    public long extract(long amount) {
        return store.extract(amount);
    }

    @Override
    public void setStored(long amount) {
        store.setStored(amount);
    }
}
