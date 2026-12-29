package dev.powerup.integration.neoforge;

import com.mojang.serialization.MapCodec;
import dev.powerup.runtime.energy.RenewableGeneratorType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

public final class RenewableGeneratorBlock extends BaseEntityBlock {
    private final RenewableGeneratorType type;
    private final MapCodec<RenewableGeneratorBlock> codec;

    public RenewableGeneratorBlock(Properties properties, RenewableGeneratorType type) {
        super(properties);
        this.type = type;
        this.codec = BlockBehaviour.simpleCodec(ignored -> new RenewableGeneratorBlock(ignored, type));
    }

    @Override
    protected MapCodec<? extends RenewableGeneratorBlock> codec() {
        return codec;
    }

    public RenewableGeneratorType type() {
        return type;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return AdvancedEnergyBlocks.newGeneratorBlockEntity(type, pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                    BlockEntityType<T> type) {
        if (level.isClientSide()) {
            return null;
        }
        return (lvl, pos, blockState, blockEntity) -> {
            if (blockEntity instanceof RenewableGeneratorBlockEntity generator) {
                generator.serverTick();
            }
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                BlockHitResult hit) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof RenewableGeneratorBlockEntity generator)) {
            return InteractionResult.FAIL;
        }
        return generator.interact(player);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }
}
