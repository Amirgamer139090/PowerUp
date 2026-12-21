package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class BatteryBlockEntity extends BlockEntity {
    private static final String ENERGY_KEY = "Energy";

    private SimpleEnergyHandler energy;

    public BatteryBlockEntity(BlockPos pos, BlockState state) {
        super(EnergyBlocks.batteryBlockEntityType(), pos, state);
        this.energy = createEnergyHandler(0);
    }

    public InteractionResult interact(Player player) {
        if (getLevel() == null || getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        sendStatus(player);
        return InteractionResult.SUCCESS_SERVER;
    }

    public long energyStored() {
        return energy.getAmountAsLong();
    }

    public long energyCapacity() {
        return energy.getCapacityAsLong();
    }

    public SimpleEnergyHandler energyCapability() {
        return energy;
    }

    private void sendStatus(Player player) {
        player.displayClientMessage(Component.literal("Battery | energy=" + energyStored() + "/"
                + energyCapacity()), false);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        ValueInput energyData = input.childOrEmpty(ENERGY_KEY);
        int stored = energyData.getInt("energy").orElse(0);
        if (stored < 0 || stored > EnergyConstants.BATTERY_CAPACITY) {
            stored = 0;
        }
        this.energy = createEnergyHandler(stored);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        energy.serialize(output.child(ENERGY_KEY));
    }

    private SimpleEnergyHandler createEnergyHandler(int stored) {
        return new SimpleEnergyHandler(
                (int) EnergyConstants.BATTERY_CAPACITY,
                (int) EnergyConstants.BATTERY_MAX_INPUT,
                (int) EnergyConstants.BATTERY_MAX_OUTPUT,
                stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                setChanged();
            }
        };
    }
}
