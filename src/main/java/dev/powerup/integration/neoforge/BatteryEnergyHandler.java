package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import java.util.Objects;
import net.minecraft.world.level.storage.ValueInput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class BatteryEnergyHandler extends SimpleEnergyHandler {
    private final Runnable changeListener;

    public BatteryEnergyHandler(long initialEnergy, Runnable changeListener) {
        super(Math.toIntExact(EnergyConstants.BATTERY_CAPACITY),
                Math.toIntExact(EnergyConstants.BATTERY_MAX_INPUT),
                Math.toIntExact(EnergyConstants.BATTERY_MAX_OUTPUT),
                checkedInitialEnergy(initialEnergy));
        this.changeListener = Objects.requireNonNull(changeListener, "changeListener");
    }

    @Override
    public void set(int amount) {
        if (amount < 0 || amount > getCapacityAsLong()) {
            throw new IllegalArgumentException("Battery energy exceeds capacity");
        }
        super.set(amount);
    }

    @Override
    public void deserialize(ValueInput input) {
        int stored = input.getIntOr("energy", 0);
        if (stored < 0 || stored > getCapacityAsLong()) {
            throw new IllegalArgumentException("Invalid persisted battery energy");
        }
        set(stored);
    }

    @Override
    protected void onEnergyChanged(int previousAmount) {
        changeListener.run();
    }

    private static int checkedInitialEnergy(long initialEnergy) {
        if (initialEnergy < 0 || initialEnergy > EnergyConstants.BATTERY_CAPACITY) {
            throw new IllegalArgumentException("Invalid initial battery energy");
        }
        return (int) initialEnergy;
    }
}
