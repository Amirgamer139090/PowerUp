package dev.powerup.integration.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class NetworkCableBlockEntity extends BlockEntity {
    public NetworkCableBlockEntity(BlockPos pos, BlockState state) {
        super(NetworkBlocks.cableBlockEntityType(), pos, state);
    }

    @Override
    public void onLoad() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            ComputerServerRuntime.registerCable(getLevel(), getBlockPos());
        }
    }

    @Override
    public void onChunkUnloaded() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            ComputerServerRuntime.unregisterCable(getLevel(), getBlockPos());
        }
    }

    @Override
    public void setRemoved() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            ComputerServerRuntime.unregisterCable(getLevel(), getBlockPos());
        }
        super.setRemoved();
    }
}
