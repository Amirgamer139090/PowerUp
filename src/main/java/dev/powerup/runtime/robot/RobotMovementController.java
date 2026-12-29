package dev.powerup.runtime.robot;

import java.util.Objects;
import java.util.Optional;

public final class RobotMovementController {
    public static final long MOVE_ENERGY_COST = 5;
    public static final long TURN_ENERGY_COST = 1;
    public static final int MOVE_COOLDOWN_TICKS = 5;
    public static final int TURN_COOLDOWN_TICKS = 2;

    private final RobotHardware hardware;
    private final RobotMovementWorld world;
    private final RobotMovementSink sink;
    private RobotMovementPose pose;
    private int cooldownTicks;
    private boolean stopped;
    private boolean removed;
    private RobotMovementResult lastResult;
    private PendingMove pendingMove;

    public RobotMovementController(RobotHardware hardware, RobotMovementWorld world, RobotMovementSink sink,
                                   RobotMovementPose initialPose) {
        this.hardware = Objects.requireNonNull(hardware, "hardware");
        this.world = Objects.requireNonNull(world, "world");
        this.sink = sink;
        this.pose = Objects.requireNonNull(initialPose, "initialPose");
        this.lastResult = RobotMovementResult.success(pose, 0, "READY");
    }

    public RobotMovementResult request(RobotMovementAction action) {
        Objects.requireNonNull(action, "action");
        if (removed || !hardware.isOperational()) {
            return record(RobotMovementResult.fail("ROBOT_UNAVAILABLE", pose));
        }
        if (!hasMotor()) {
            return record(RobotMovementResult.fail("MOTOR_REQUIRED", pose));
        }
        if (action == RobotMovementAction.STOP) {
            return stop();
        }
        if (stopped) {
            return record(RobotMovementResult.fail("ROBOT_STOPPED", pose));
        }
        if (cooldownTicks > 0 || pendingMove != null) {
            return record(RobotMovementResult.fail("MOVEMENT_COOLDOWN", pose));
        }
        if (!world.isLoaded(pose.dimension(), pose.x(), pose.y(), pose.z())) {
            return safeStop("WORLD_UNLOADED");
        }
        final RobotMovementPose target;
        final long cost;
        if (action == RobotMovementAction.TURN_LEFT || action == RobotMovementAction.TURN_RIGHT) {
            target = pose.withDirection(action == RobotMovementAction.TURN_LEFT ? pose.direction().left()
                    : pose.direction().right());
            cost = TURN_ENERGY_COST;
        } else {
            RobotMovementDirection direction = action == RobotMovementAction.FORWARD ? pose.direction()
                    : pose.direction().opposite();
            try {
                target = pose.offset(direction, 1);
            } catch (RuntimeException error) {
                return record(RobotMovementResult.fail("MOVEMENT_OUT_OF_BOUNDS", pose));
            }
            cost = MOVE_ENERGY_COST;
            if (!world.isLoaded(target.dimension(), target.x(), target.y(), target.z())) {
                return safeStop("WORLD_UNLOADED");
            }
            if (world.isSolid(target.dimension(), target.x(), target.y(), target.z())) {
                return record(RobotMovementResult.fail("COLLISION", pose));
            }
            if (sink == null || !sink.isAvailable()) {
                return record(RobotMovementResult.fail("WORLD_MOVEMENT_UNAVAILABLE",
                        "Robot block translation requires an entity or block-relocation integration", pose));
            }
        }
        long extracted = hardware.energy().extract(cost);
        if (extracted != cost) {
            if (extracted > 0) {
                hardware.energy().setStored(hardware.energy().stored() + extracted);
            }
            return safeStop("INSUFFICIENT_ENERGY");
        }
        if (action == RobotMovementAction.FORWARD || action == RobotMovementAction.BACKWARD) {
            pendingMove = new PendingMove(pose, target, cost);
        }
        pose = target;
        cooldownTicks = action == RobotMovementAction.TURN_LEFT || action == RobotMovementAction.TURN_RIGHT
                ? TURN_COOLDOWN_TICKS : MOVE_COOLDOWN_TICKS;
        return record(RobotMovementResult.success(pose, cost));
    }

    /**
     * Applies a queued physical translation through the movement sink. Must be
     * called from the owning block entity at a point where removing and
     * relocating the block entity is safe (after program and behavior ticks).
     * A rejected or failed sink operation reverts the logical pose and refunds
     * the energy so logical and physical state stay consistent.
     */
    public void applyPendingMove() {
        if (removed || pendingMove == null) {
            return;
        }
        PendingMove pending = pendingMove;
        pendingMove = null;
        final boolean moved;
        try {
            moved = sink != null && sink.move(pending.from(), pending.to());
        } catch (RuntimeException error) {
            revert(pending);
            record(RobotMovementResult.fail("MOVEMENT_FAILED", pose));
            return;
        }
        if (moved) {
            record(RobotMovementResult.success(pose, pending.cost()));
            return;
        }
        revert(pending);
        record(RobotMovementResult.fail("MOVEMENT_REJECTED", pose));
    }

    public RobotMovementResult setOrientation(String direction) {
        final RobotMovementDirection requested;
        try {
            requested = RobotMovementDirection.fromId(direction);
        } catch (RuntimeException error) {
            return record(RobotMovementResult.fail("INVALID_ORIENTATION", pose));
        }
        if (requested == pose.direction()) {
            return record(RobotMovementResult.success(pose, 0, "ORIENTATION_UNCHANGED"));
        }
        RobotMovementAction action = requested == pose.direction().left() ? RobotMovementAction.TURN_LEFT
                : requested == pose.direction().right() ? RobotMovementAction.TURN_RIGHT : null;
        if (action == null) {
            return record(RobotMovementResult.fail("INVALID_ORIENTATION", pose));
        }
        return request(action);
    }

    public RobotMovementResult stop() {
        stopped = true;
        cooldownTicks = 0;
        cancelPending();
        return record(RobotMovementResult.success(pose, 0, "STOPPED"));
    }

    public RobotMovementResult start() {
        if (removed || !hardware.isOperational()) {
            return record(RobotMovementResult.fail("ROBOT_UNAVAILABLE", pose));
        }
        stopped = false;
        return record(RobotMovementResult.success(pose, 0, "STARTED"));
    }

    public RobotMovementResult tick() {
        if (cooldownTicks > 0) {
            cooldownTicks--;
        }
        if (removed || !hardware.isOperational()) {
            stopped = true;
            return record(RobotMovementResult.fail("ROBOT_UNAVAILABLE", pose));
        }
        return lastResult;
    }

    public void deactivate() {
        stopped = true;
        cooldownTicks = 0;
        cancelPending();
    }

    public void remove() {
        removed = true;
        stopped = true;
        cooldownTicks = 0;
        cancelPending();
    }

    public RobotMovementPose pose() {
        return pose;
    }

    public int cooldownTicks() {
        return cooldownTicks;
    }

    public boolean isStopped() {
        return stopped;
    }

    public boolean isRemoved() {
        return removed;
    }

    public boolean hasPendingMove() {
        return pendingMove != null;
    }

    public void restorePose(RobotMovementPose restoredPose) {
        if (restoredPose != null && !removed) {
            this.pose = restoredPose;
        }
    }

    public void restoreMotionState(RobotMovementPose restoredPose, int restoredCooldownTicks, boolean restoredStopped,
                                   RobotMovementResult restoredLastResult) {
        if (removed) {
            return;
        }
        if (restoredPose != null) {
            this.pose = restoredPose;
        }
        this.cooldownTicks = Math.max(0, restoredCooldownTicks);
        this.stopped = restoredStopped;
        if (restoredLastResult != null) {
            this.lastResult = restoredLastResult;
        }
    }

    public boolean hasMotor() {
        for (String moduleId : hardware.moduleIds()) {
            if (hardware.registry().findModule(moduleId).orElseThrow().category() == RobotModuleCategory.MOVEMENT) {
                return true;
            }
        }
        return false;
    }

    public Optional<RobotMovementResult> lastResult() {
        return Optional.ofNullable(lastResult);
    }

    private RobotMovementResult safeStop(String code) {
        stopped = true;
        cooldownTicks = 0;
        cancelPending();
        return record(RobotMovementResult.fail(code, pose));
    }

    private void cancelPending() {
        if (pendingMove != null) {
            refund(pendingMove.cost());
            pose = pendingMove.from();
            pendingMove = null;
        }
    }

    private void revert(PendingMove pending) {
        refund(pending.cost());
        pose = pending.from();
        cooldownTicks = 0;
    }

    private void refund(long cost) {
        if (cost > 0) {
            hardware.energy().setStored(hardware.energy().stored() + cost);
        }
    }

    private RobotMovementResult record(RobotMovementResult result) {
        lastResult = result;
        return result;
    }

    private record PendingMove(RobotMovementPose from, RobotMovementPose to, long cost) {
    }
}
