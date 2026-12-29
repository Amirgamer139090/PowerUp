package dev.powerup.integration.neoforge;

import dev.powerup.runtime.machine.MachineEnergy;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;

final class SimpleEnergyHandlerMachineEnergy implements MachineEnergy {
    private final SimpleEnergyHandler handler;
    private final long maxInput;
    private final long maxOutput;

    SimpleEnergyHandlerMachineEnergy(SimpleEnergyHandler handler, long maxInput, long maxOutput) {
        this.handler = handler;
        this.maxInput = maxInput;
        this.maxOutput = maxOutput;
    }

    @Override
    public long stored() {
        return handler.getAmountAsLong();
    }

    @Override
    public long capacity() {
        return handler.getCapacityAsLong();
    }

    @Override
    public long maxInput() {
        return maxInput;
    }

    @Override
    public long maxOutput() {
        return maxOutput;
    }

    @Override
    public long insert(long amount) {
        if (amount <= 0) {
            return 0;
        }
        try (Transaction transaction = Transaction.openRoot()) {
            int inserted = handler.insert((int) Math.min(Integer.MAX_VALUE, amount), transaction);
            transaction.commit();
            return inserted;
        }
    }

    @Override
    public long extract(long amount) {
        if (amount <= 0) {
            return 0;
        }
        try (Transaction transaction = Transaction.openRoot()) {
            int extracted = handler.extract((int) Math.min(Integer.MAX_VALUE, amount), transaction);
            transaction.commit();
            return extracted;
        }
    }

    @Override
    public void setStored(long amount) {
        if (amount < 0 || amount > handler.getCapacityAsLong() || amount > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid machine energy value");
        }
        handler.set((int) amount);
    }

    SimpleEnergyHandler handler() {
        return handler;
    }
}
