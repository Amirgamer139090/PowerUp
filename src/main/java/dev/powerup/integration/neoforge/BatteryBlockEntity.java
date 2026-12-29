package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class BatteryBlockEntity extends BlockEntity {
    private static final String ENERGY_KEY = "Energy";

    private BatteryEnergyHandler energy;

    public BatteryBlockEntity(BlockPos pos, BlockState state) {
        super(EnergyBlocks.batteryBlockEntityType(), pos, state);
        this.energy = new BatteryEnergyHandler(0, this::energyChanged);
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

    public BatteryEnergyHandler energyCapability() {
        return energy;
    }

    private void sendStatus(Player player) {
        player.displayClientMessage(Component.literal("Battery | energy=" + energyStored() + "/"
                + energyCapacity()), false);
    }

    private void energyChanged() {
        setChanged();
        if (getLevel() != null && !getLevel().isClientSide()) {
            getLevel().sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        ValueInput energyData = input.childOrEmpty(ENERGY_KEY);
        int stored = energyData.getInt("energy").orElse(0);
        if (stored < 0 || stored > EnergyConstants.BATTERY_CAPACITY) {
            stored = 0;
        }
        this.energy = new BatteryEnergyHandler(stored, this::energyChanged);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        energy.serialize(output.child(ENERGY_KEY));
    }
}
