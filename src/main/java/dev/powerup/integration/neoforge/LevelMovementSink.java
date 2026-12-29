package dev.powerup.integration.neoforge;

import dev.powerup.runtime.robot.RobotBehaviorPlan;
import dev.powerup.runtime.robot.RobotBehaviorStatus;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotMovementPose;
import dev.powerup.runtime.robot.RobotMovementResult;
import dev.powerup.runtime.robot.RobotMovementSink;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Server-authoritative robot translation sink. A movement request is validated
 * by the movement controller and queued; this sink performs the physical
 * relocation of the robot block and its block entity at the end of the robot
 * tick, when no robot runtime is on the stack. The robot identity, hardware,
 * energy, ownership, assigned program, live execution checkpoint, behavior
 * plan, pose, and orientation are transferred to the relocated block entity.
 * Chunks are never force-loaded: an unloaded destination rejects the move.
 */
public final class LevelMovementSink implements RobotMovementSink {
    private final RobotBlockEntity robot;

    public LevelMovementSink(RobotBlockEntity robot) {
        this.robot = robot;
    }

    @Override
    public boolean isAvailable() {
        Level level = robot.getLevel();
        return level != null && !level.isClientSide() && robot.isDeviceLoaded();
    }

    @Override
    public boolean move(RobotMovementPose from, RobotMovementPose to) {
        Level level = robot.getLevel();
        if (level == null || level.isClientSide() || !robot.isDeviceLoaded()) {
            return false;
        }
        if (from.dimension() != to.dimension() || from.dimension() != RobotBlockEntity.dimensionId(level)) {
            return false;
        }
        BlockPos fromPos = robot.getBlockPos();
        if (fromPos.getX() != from.x() || fromPos.getY() != from.y() || fromPos.getZ() != from.z()) {
            return false;
        }
        BlockPos toPos = new BlockPos(to.x(), to.y(), to.z());
        if (!level.isLoaded(toPos) || !level.getWorldBorder().isWithinBounds(toPos)
                || toPos.getY() < level.getMinY() || toPos.getY() >= level.getMaxY()) {
            return false;
        }
        BlockState target = level.getBlockState(toPos);
        if (!target.isAir() && !target.canBeReplaced()) {
            return false;
        }
        if (level.getBlockEntity(toPos) != null) {
            return false;
        }

        RobotHardwareSnapshot snapshot = robot.snapshot();
        UUID owner = robot.ownerId();
        RobotProgramAssignment assignment = robot.programAssignment();
        RobotMovementPose pose = robot.movementPose();
        if (pose == null || pose.x() != to.x() || pose.y() != to.y() || pose.z() != to.z()) {
            return false;
        }
        int cooldown = robot.movementCooldownTicks();
        boolean stopped = robot.movementStopped();
        RobotMovementResult lastResult = robot.movementLastResult();
        RobotBehaviorPlan plan = robot.behaviorPlan();
        RobotBehaviorStatus behaviorStatus = robot.behaviorStatus();
        boolean behaviorRunning = plan != null && behaviorStatus != null && behaviorStatus.running();
        boolean executionActive = robot.isProgramActive();
        boolean wasPaused = robot.isProgramPaused();
        Optional<byte[]> checkpoint = robot.checkpointExecution();
        if (executionActive && checkpoint.isEmpty()) {
            return false;
        }

        if (!robot.removeFromWorld()) {
            return false;
        }
        BlockState robotState = RobotBlocks.robotBlock().defaultBlockState();
        level.setBlock(toPos, robotState, 3);
        if (!(level.getBlockEntity(toPos) instanceof RobotBlockEntity relocated)) {
            return rollback(level, fromPos, toPos, snapshot, owner, assignment);
        }
        try {
            relocated.restore(snapshot);
            if (owner != null) {
                relocated.restoreOwner(owner);
            }
            if (assignment != null && !relocated.restoreProgram(assignment).success()) {
                return rollback(level, fromPos, toPos, snapshot, owner, assignment);
            }
            relocated.restoreMotionState(to, cooldown, stopped, lastResult);
            if (behaviorRunning) {
                relocated.restoreBehaviorState(plan, behaviorStatus.actionIndex(),
                        behaviorStatus.completedRepetitions(), true);
            }
            if (checkpoint.isPresent() && !relocated.restoreExecution(checkpoint.get(), wasPaused)) {
                relocated.markExecutionInterrupted();
            }
            if (!RobotServerRuntime.loaded(level.getServer(), snapshot.id())) {
                return rollback(level, fromPos, toPos, snapshot, owner, assignment);
            }
            relocated.markRegistered();
            relocated.syncFacingToBlockState();
            level.sendBlockUpdated(toPos, robotState, robotState, 3);
            return true;
        } catch (RuntimeException error) {
            return rollback(level, fromPos, toPos, snapshot, owner, assignment);
        }
    }

    /**
     * Best-effort recovery for the rare case where the relocation cannot be
     * completed after the origin block was removed: the robot is restored at
     * its origin with its captured state instead of being lost.
     */
    private boolean rollback(Level level, BlockPos fromPos, BlockPos toPos, RobotHardwareSnapshot snapshot,
                             UUID owner, RobotProgramAssignment assignment) {
        if (level.getBlockEntity(toPos) instanceof RobotBlockEntity relocated) {
            relocated.removeFromWorld();
        } else {
            level.removeBlock(toPos, false);
        }
        level.setBlock(fromPos, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (level.getBlockEntity(fromPos) instanceof RobotBlockEntity restored) {
            try {
                restored.restore(snapshot);
                if (owner != null) {
                    restored.restoreOwner(owner);
                }
                if (assignment != null) {
                    restored.restoreProgram(assignment);
                }
                if (level.getServer() != null) {
                    RobotServerRuntime.loaded(level.getServer(), snapshot.id());
                }
                restored.markRegistered();
            } catch (RuntimeException error) {
                return false;
            }
        }
        return false;
    }
}
