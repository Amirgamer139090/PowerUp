package dev.powerup.integration.neoforge;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import java.util.Objects;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class ComputerEnergyHandler extends SimpleEnergyHandler {
    private final Runnable changeListener;

    public ComputerEnergyHandler(ComputerHardwareProfile profile, long initialEnergy, Runnable changeListener) {
        super(checkedCapacity(profile), checkedTransfer(profile), checkedTransfer(profile), checkedInitialEnergy(profile,
                initialEnergy));
        this.changeListener = Objects.requireNonNull(changeListener, "changeListener");
    }

    @Override
    protected void onEnergyChanged(int previousAmount) {
        changeListener.run();
    }

    private static int checkedCapacity(ComputerHardwareProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return (int) profile.energyCapacity();
    }

    private static int checkedTransfer(ComputerHardwareProfile profile) {
        return (int) profile.maxEnergyTransfer();
    }

    private static int checkedInitialEnergy(ComputerHardwareProfile profile, long initialEnergy) {
        if (initialEnergy < 0 || initialEnergy > profile.energyCapacity()) {
            throw new IllegalArgumentException("Invalid initial computer energy");
        }
        return (int) initialEnergy;
    }
}
