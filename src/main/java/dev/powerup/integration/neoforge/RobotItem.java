package dev.powerup.integration.neoforge;

import dev.powerup.runtime.robot.RobotDeploymentRegistry;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public final class RobotItem extends BlockItem {
    private BlockPos placedPos;

    public RobotItem(Block block, Item.Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        if (context.getLevel().isClientSide()) {
            return super.place(context);
        }
        RobotHardwareSnapshot snapshot = RobotItems.readSnapshot(context.getItemInHand()).orElse(null);
        if (snapshot == null) {
            return InteractionResult.FAIL;
        }
        var assignment = RobotItems.readAssignment(context.getItemInHand(), snapshot);
        if (context.getItemInHand().has(RobotComponents.PROGRAM) && assignment.isEmpty()) {
            return InteractionResult.FAIL;
        }
        var owner = RobotItems.readOwner(context.getItemInHand());
        if (context.getItemInHand().has(RobotComponents.OWNER) && owner.isEmpty()) {
            return InteractionResult.FAIL;
        }
        var direction = RobotItems.readDirection(context.getItemInHand());
        if (context.getItemInHand().has(RobotComponents.DIRECTION) && direction.isEmpty()) {
            return InteractionResult.FAIL;
        }
        MinecraftServer server = context.getLevel().getServer();
        if (server == null) {
            return InteractionResult.FAIL;
        }
        RobotDeploymentRegistry.Reservation reservation = RobotServerRuntime.reserve(server, snapshot);
        if (!reservation.reserved()) {
            return InteractionResult.FAIL;
        }
        int originalCount = context.getItemInHand().getCount();
        placedPos = null;
        InteractionResult result = super.place(context);
        if (!result.consumesAction()) {
            RobotServerRuntime.rollback(server, snapshot.id());
            return result;
        }
        if (placedPos == null) {
            RobotServerRuntime.rollback(server, snapshot.id());
            context.getItemInHand().setCount(originalCount);
            return InteractionResult.FAIL;
        }
        BlockPos pos = placedPos;
        if (!(context.getLevel().getBlockEntity(pos) instanceof RobotBlockEntity robot)) {
            RobotServerRuntime.rollback(server, snapshot.id());
            context.getItemInHand().setCount(originalCount);
            if (context.getLevel().getBlockState(pos).is(getBlock())) {
                context.getLevel().removeBlock(pos, false);
            }
            return InteractionResult.FAIL;
        }
        try {
            robot.restore(snapshot);
            if (owner.isPresent()) {
                robot.restoreOwner(owner.get());
            } else if (context.getPlayer() != null) {
                robot.restoreOwner(context.getPlayer().getUUID());
            }
            direction.ifPresent(d -> robot.restoreFacing(d));
            if (assignment.isPresent() && !robot.restoreProgram(assignment.get()).success()) {
                throw new IllegalArgumentException("Robot program assignment could not be restored");
            }
        } catch (RuntimeException error) {
            RobotServerRuntime.rollback(server, snapshot.id());
            context.getItemInHand().setCount(originalCount);
            robot.removeFromWorld();
            return InteractionResult.FAIL;
        }
        if (!RobotServerRuntime.loaded(server, snapshot.id())) {
            context.getItemInHand().setCount(originalCount);
            robot.removeFromWorld();
            return InteractionResult.FAIL;
        }
        robot.markRegistered();
        robot.syncFacingToBlockState();
        return InteractionResult.SUCCESS_SERVER;
    }

    @Override
    protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
        placedPos = context.getClickedPos();
        return super.placeBlock(context, state);
    }
}
