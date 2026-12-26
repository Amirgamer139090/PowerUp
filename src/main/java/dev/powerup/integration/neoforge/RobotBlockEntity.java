package dev.powerup.integration.neoforge;

import dev.powerup.runtime.computer.ComputerOutputBuffer;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.network.WirelessLimits;
import dev.powerup.runtime.network.WirelessNetworkService;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareDeviceAdapter;
import dev.powerup.runtime.robot.RobotBehaviorController;
import dev.powerup.runtime.robot.RobotBehaviorPlan;
import dev.powerup.runtime.robot.RobotBehaviorStatus;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotHardwareSnapshotCodec;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.robot.RobotMovementController;
import dev.powerup.runtime.robot.RobotMovementDirection;
import dev.powerup.runtime.robot.RobotMovementPose;
import dev.powerup.runtime.robot.RobotMovementPoseCodec;
import dev.powerup.runtime.robot.RobotMovementResult;
import dev.powerup.runtime.robot.RobotMovementWorld;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import dev.powerup.runtime.robot.RobotProgramAssignmentCodec;
import dev.powerup.runtime.robot.RobotProgramController;
import dev.powerup.runtime.robot.RobotProgramExecutionState;
import dev.powerup.runtime.robot.RobotProgramResult;
import dev.powerup.runtime.robot.RobotProgramStateCodec;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class RobotBlockEntity extends BlockEntity {
    private static final String STATE_KEY = "PowerUpRobotHardware";
    private static final String VALID_KEY = "PowerUpRobotPersistenceValid";
    private static final String PROGRAM_KEY = "PowerUpRobotProgram";
    private static final String PROGRAM_STATE_KEY = "PowerUpRobotProgramState";
    private static final String OWNER_KEY = "PowerUpRobotOwner";
    private static final String POSE_KEY = "PowerUpRobotPose";
    private static final String CHANNEL_KEY = "PowerUpRobotChannel";
    private static final int MAX_ENCODED_STATE_CHARS = 5_500;
    private static final int MAX_ENCODED_PROGRAM_CHARS = 1_400_000;
    private static final int SYNC_INTERVAL_TICKS = 20;

    private RobotHardware hardware;
    private SimpleEnergyHandler energyHandler;
    private SimpleEnergyHandlerMachineEnergy robotEnergy;
    private RobotHardwareDeviceAdapter adapter;
    private WirelessNetworkService wirelessService;
    private String loadedChannel;    private RobotProgramController programController;
    private RobotMovementController movementController;
    private RobotBehaviorController behaviorController;
    private final ComputerOutputBuffer output = new ComputerOutputBuffer();
    private UUID owner;
    private String programmingDiagnostic = "";
    private boolean loaded;
    private boolean registered;
    private boolean persistenceValid;
    private boolean pickupClaimed;
    private boolean suppressItemDrop;
    private String persistenceDiagnostic = "AWAITING_HARDWARE";
    private long ticks;

    public RobotBlockEntity(BlockPos pos, BlockState state) {
        super(RobotBlocks.robotBlockEntityType(), pos, state);
        initializeEmpty();
    }

    @Override
    public void onLoad() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        if (registered && loaded) {
            invalidateCapabilities();
            return;
        }
        if (hardware == null || !persistenceValid) {
            registered = false;
            loaded = false;
            invalidateCapabilities();
            return;
        }
        if (programController == null) {
            initializeProgramming();
        }
        programController.activate();
        loaded = true;
        if (!RobotServerRuntime.register(getLevel().getServer(), hardware.snapshot())) {
            invalidatePersistence("DUPLICATE_ROBOT");
            return;
        }
        registered = true;
        syncFacingToBlockState();
        refreshWirelessService();
        invalidateCapabilities();
    }

    @Override
    public void onChunkUnloaded() {
        if (adapter != null) {
            adapter.clearSensorCache();
        }
        if (hardware != null) {
            WirelessServerRuntime.removeEndpoint(getLevel(), DeviceId.of(hardware.id()));
        }
        if (programController != null) {
            programController.deactivate();
        }
        if (movementController != null) {
            movementController.deactivate();
        }
        if (behaviorController != null) {
            behaviorController.stop();
        }
        if (hardware != null && getLevel() != null && !getLevel().isClientSide()) {
            RobotServerRuntime.unloaded(getLevel().getServer(), hardware.id());
        }
        loaded = false;
        registered = false;
        invalidateCapabilities();
    }

    @Override
    public void setRemoved() {
        if (hardware != null) {
            WirelessServerRuntime.removeEndpoint(getLevel(), DeviceId.of(hardware.id()));
        }
        if (programController != null) {
            programController.remove();
        }
        if (movementController != null) {
            movementController.remove();
        }
        if (behaviorController != null) {
            behaviorController.stop();
        }
        if (getLevel() != null && !getLevel().isClientSide() && hardware != null && !suppressItemDrop
                && !pickupClaimed) {
            dropRobotItem();
        }
        loaded = false;
        registered = false;
        invalidateCapabilities();
        super.setRemoved();
    }

    public void serverShutdown() {
        if (programController != null) {
            programController.deactivate();
        }
        if (movementController != null) {
            movementController.deactivate();
        }
        if (behaviorController != null) {
            behaviorController.stop();
        }
        if (hardware != null && getLevel() != null && !getLevel().isClientSide()) {
            RobotServerRuntime.unloaded(getLevel().getServer(), hardware.id());
        }
        loaded = false;
        registered = false;
        invalidateCapabilities();
    }

    public void serverTick() {
        if (!isDeviceLoaded()) {
            return;
        }
        ticks++;
        if (hardware != null && getLevel() != null && !getLevel().isClientSide()) {
            WirelessServerRuntime.setEndpointAvailable(getLevel(), DeviceId.of(hardware.id()),
                    hardware.isOperational());
        }
        if (programController != null) {
            programController.tick();
        }
        if (behaviorController != null) {
            behaviorController.tick();
        } else if (movementController != null) {
            movementController.tick();
        }
        if (movementController != null) {
            movementController.applyPendingMove();
            if (movementController.isRemoved()) {
                return;
            }
            syncFacingToBlockState();
        }
        if (ticks % SYNC_INTERVAL_TICKS == 0) {
            setChanged();
            syncToClient();
        }
    }

    public InteractionResult interact(Player player) {
        if (getLevel() == null || getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player == null) {
            return InteractionResult.FAIL;
        }
        if (!isDeviceLoaded()) {
            player.displayClientMessage(Component.literal("Robot is unavailable: " + persistenceDiagnostic), false);
            return InteractionResult.FAIL;
        }
        if (owner != null && !owner.equals(player.getUUID())) {
            player.displayClientMessage(Component.literal("Robot is owned by another player"), false);
            return InteractionResult.FAIL;
        }
        if (player.getMainHandItem().isEmpty()) {
            return pickup(player);
        }
        sendStatus(player);
        return InteractionResult.SUCCESS_SERVER;
    }

    public boolean isDeviceLoaded() {
        return loaded && persistenceValid && hardware != null && getLevel() != null && !getLevel().isClientSide()
                && !isRemoved();
    }

    public RobotHardware hardware() {
        return hardware;
    }

    public RobotHardwareDeviceAdapter deviceAdapter() {
        return isDeviceLoaded() ? adapter : null;
    }

    public void markRegistered() {
        if (isDeviceLoaded()) {
            registered = true;
        }
    }

    public SimpleEnergyHandler energyCapability() {
        return isDeviceLoaded() && hardware.capabilities().contains(Capability.ENERGY) ? energyHandler : null;
    }

    public RobotHardwareSnapshot snapshot() {
        if (hardware == null) {
            throw new IllegalStateException("Robot hardware is not initialized");
        }
        return hardware.snapshot();
    }

    public void restore(RobotHardwareSnapshot snapshot) {
        if (snapshot == null) {
            throw new NullPointerException("snapshot");
        }
        if (programController != null) {
            programController.remove();
        }
        if (movementController != null) {
            movementController.remove();
        }
        if (behaviorController != null) {
            behaviorController.stop();
        }
        int capacity = Math.toIntExact(snapshot.energyCapacity());
        int maxInput = Math.toIntExact(snapshot.maxEnergyInput());
        int maxOutput = Math.toIntExact(snapshot.maxEnergyOutput());
        int stored = Math.toIntExact(snapshot.energyStored());
        SimpleEnergyHandler handler = new SimpleEnergyHandler(capacity, maxInput, maxOutput, stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                if (!isRemoved()) {
                    setChanged();
                }
            }
        };
        SimpleEnergyHandlerMachineEnergy energy = new SimpleEnergyHandlerMachineEnergy(handler, maxInput, maxOutput);
        RobotHardware restored = RobotHardware.restore(snapshot, RobotModuleRegistry.withDefaults(), energy);
        this.energyHandler = handler;
        this.robotEnergy = energy;
        this.hardware = restored;
        this.adapter = new RobotHardwareDeviceAdapter(restored, this::setChanged);
        initializeProgramming();
        refreshWirelessService();
        this.persistenceValid = true;
        this.persistenceDiagnostic = "";
        this.pickupClaimed = false;
        this.registered = false;
        this.loaded = getLevel() != null && !getLevel().isClientSide() && !isRemoved();
        setChanged();
    }

    public RobotProgramResult assignProgram(RobotProgramAssignment assignment, UUID requestingOwner) {
        if (programController == null) {
            return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
        }
        if (requestingOwner == null) {
            return RobotProgramResult.fail("OWNER_REQUIRED");
        }
        if (owner != null && !owner.equals(requestingOwner)) {
            return RobotProgramResult.fail("ROBOT_OWNERSHIP_REQUIRED");
        }
        RobotProgramResult result = programController.assign(assignment);
        if (result.success()) {
            if (behaviorController != null) {
                behaviorController.stop();
            }
            owner = requestingOwner;
            programmingDiagnostic = "";
            setChanged();
        }
        return result;
    }

    public void restoreOwner(UUID restoredOwner) {
        if (restoredOwner != null) {
            owner = restoredOwner;
            setChanged();
        }
    }

    public RobotProgramResult restoreProgram(RobotProgramAssignment assignment) {
        if (programController == null) {
            return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
        }
        RobotProgramResult result = programController.assign(assignment);
        if (result.success()) {
            if (behaviorController != null) {
                behaviorController.stop();
            }
            programController.stop();
        }
        return result;
    }

    public RobotProgramResult startProgram(UUID requestingOwner) {
        if (behaviorController != null && behaviorController.isRunning()) {
            return RobotProgramResult.fail("BEHAVIOR_ACTIVE");
        }
        return control(() -> programController.start(), requestingOwner);
    }

    public RobotProgramResult stopProgram(UUID requestingOwner) {
        return control(() -> programController.stop(), requestingOwner);
    }

    public RobotProgramResult pauseProgram(UUID requestingOwner) {
        return control(() -> programController.pause(), requestingOwner);
    }

    public RobotProgramResult resumeProgram(UUID requestingOwner) {
        return control(() -> programController.resume(), requestingOwner);
    }

    public RobotProgramResult programStatus(UUID requestingOwner) {
        if (!isOwner(requestingOwner)) {
            return RobotProgramResult.fail(requestingOwner == null ? "OWNER_REQUIRED" : "ROBOT_OWNERSHIP_REQUIRED");
        }
        if (programController == null) {
            return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
        }
        String program = programController.assignment().map(assignment -> assignment.programId().value() + "#"
                + assignment.fingerprint()).orElse("none");
        return RobotProgramResult.ok(hardware.id() + " | program=" + program + " | state=" + programController.state()
                + " | diagnostic=" + programController.diagnostic() + " | energy=" + hardware.energy().stored() + "/"
                + hardware.energy().capacity());
    }

    public boolean isOwnedBy(UUID requestingOwner) {
        return isOwner(requestingOwner);
    }

    public boolean isUnowned() {
        return owner == null;
    }

    public UUID ownerId() {
        return owner;
    }

    public RobotProgramAssignment programAssignment() {
        return programController == null ? null : programController.assignment().orElse(null);
    }

    public RobotMovementPose movementPose() {
        return movementController == null ? null : movementController.pose();
    }

    public int movementCooldownTicks() {
        return movementController == null ? 0 : movementController.cooldownTicks();
    }

    public boolean movementStopped() {
        return movementController != null && movementController.isStopped();
    }

    public RobotMovementResult movementLastResult() {
        return movementController == null ? null : movementController.lastResult().orElse(null);
    }

    public boolean isProgramActive() {
        return programController != null && (programController.isRunning() || programController.isPaused());
    }

    public boolean isProgramPaused() {
        return programController != null && programController.isPaused();
    }

    public void syncFacingToBlockState() {
        if (movementController == null || getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof RobotBlock)) {
            return;
        }
        net.minecraft.core.Direction facing = switch (movementController.pose().direction()) {
            case NORTH -> net.minecraft.core.Direction.NORTH;
            case SOUTH -> net.minecraft.core.Direction.SOUTH;
            case EAST -> net.minecraft.core.Direction.EAST;
            case WEST -> net.minecraft.core.Direction.WEST;
        };
        if (state.getValue(RobotBlock.FACING) != facing) {
            getLevel().setBlock(getBlockPos(), state.setValue(RobotBlock.FACING, facing), 3);
        }
    }

    public RobotBehaviorPlan behaviorPlan() {
        return behaviorController == null ? null : behaviorController.plan();
    }

    public RobotBehaviorStatus behaviorStatus() {
        return behaviorController == null ? null : behaviorController.status();
    }

    public Optional<byte[]> checkpointExecution() {
        return programController == null ? Optional.empty()
                : programController.checkpointExecution(dev.powerup.runtime.vm.VmCheckpointProfile.defaults());
    }

    public boolean restoreExecution(byte[] record, boolean wasPaused) {
        return programController != null && programController.restoreExecution(record, wasPaused,
                dev.powerup.runtime.vm.VmCheckpointProfile.defaults());
    }

    public void markExecutionInterrupted() {
        if (programController != null) {
            programController.markExecutionInterrupted();
        }
    }

    public void restoreMotionState(RobotMovementPose pose, int cooldownTicks, boolean stopped,
                                   RobotMovementResult lastResult) {
        if (movementController != null) {
            movementController.restoreMotionState(pose, cooldownTicks, stopped, lastResult);
        }
    }

    public void restoreFacing(RobotMovementDirection direction) {
        if (movementController != null && direction != null) {
            movementController.restorePose(movementController.pose().withDirection(direction));
        }
    }

    public void restoreBehaviorState(RobotBehaviorPlan plan, int actionIndex, int completedRepetitions,
                                     boolean running) {
        if (behaviorController != null) {
            behaviorController.restorePlan(plan, actionIndex, completedRepetitions, running);
        }
    }

    public boolean removeFromWorld() {
        if (getLevel() == null) {
            return false;
        }
        suppressItemDrop = true;
        try {
            return getLevel().removeBlock(getBlockPos(), false);
        } finally {
            suppressItemDrop = false;
        }
    }

    public void dropRobotItem() {
        if (pickupClaimed || hardware == null || getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        final ItemStack stack;
        try {
            RobotProgramAssignment assignment = programController == null ? null
                    : programController.assignment().orElse(null);
            stack = RobotItems.createStack(hardware.snapshot(), assignment, owner, currentDirection());
        } catch (RuntimeException error) {
            return;
        }
        pickupClaimed = true;
        if (getLevel().getServer() != null) {
            RobotServerRuntime.remove(getLevel().getServer(), hardware.id());
        }
        Containers.dropItemStack(getLevel(), getBlockPos().getX() + 0.5, getBlockPos().getY() + 0.5,
                getBlockPos().getZ() + 0.5, stack);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = saveWithoutMetadata(registries);
        tag.remove(PROGRAM_KEY);
        tag.remove(PROGRAM_STATE_KEY);
        tag.remove(OWNER_KEY);
        return tag;
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        persistenceValid = true;
        persistenceDiagnostic = "";
        programmingDiagnostic = "";
        if (!input.getBooleanOr(VALID_KEY, true)) {
            invalidatePersistence("PERSISTENCE_INVALID");
            return;
        }
        String encoded = input.getStringOr(STATE_KEY, "");
        if (encoded.isEmpty()) {
            invalidatePersistence("HARDWARE_MISSING");
            return;
        }
        loadedChannel = input.getStringOr(CHANNEL_KEY, "");
        try {
            if (encoded.length() > MAX_ENCODED_STATE_CHARS) {
                throw new IllegalArgumentException("Robot hardware state is too large");
            }
            restore(RobotHardwareSnapshotCodec.decodeBase64(encoded));
            loadProgramming(input);
        } catch (RuntimeException error) {
            invalidatePersistence("PERSISTENCE_INVALID");
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        boolean valid = persistenceValid && hardware != null;
        output.putBoolean(VALID_KEY, valid);
        output.putString(STATE_KEY, valid ? Base64.getEncoder().encodeToString(
                RobotHardwareSnapshotCodec.encode(hardware.snapshot())) : "");
        if (owner != null) {
            output.putString(OWNER_KEY, owner.toString());
        }
        if (valid && wirelessService != null) {
            output.putString(CHANNEL_KEY, wirelessService.channel());
        } else {
            output.putString(CHANNEL_KEY, "");
        }
        if (valid && movementController != null) {
            output.putString(POSE_KEY, RobotMovementPoseCodec.encode(movementController.pose()));
        } else {
            output.putString(POSE_KEY, "");
        }
        if (valid && programController != null && programController.assignment().isPresent()) {
            output.putString(PROGRAM_KEY, RobotProgramAssignmentCodec.encodeBase64(
                    programController.assignment().orElseThrow()));
            output.putString(PROGRAM_STATE_KEY, RobotProgramStateCodec.encodeBase64(
                    new RobotProgramExecutionState(programController.state(), programController.diagnostic())));
        } else {
            output.putString(PROGRAM_KEY, "");
            output.putString(PROGRAM_STATE_KEY, RobotProgramStateCodec.encodeBase64(
                    new RobotProgramExecutionState(dev.powerup.runtime.robot.RobotExecutionState.UNASSIGNED,
                            "UNASSIGNED")));
        }
    }

    private InteractionResult pickup(Player player) {
        if (pickupClaimed) {
            return InteractionResult.FAIL;
        }
        if (RobotServerRuntime.pickup(getLevel().getServer(), hardware.id()).isEmpty()) {
            return InteractionResult.FAIL;
        }
        if (owner == null) {
            owner = player.getUUID();
            setChanged();
        }
        final ItemStack stack;
        try {
            RobotProgramAssignment assignment = programController == null ? null
                    : programController.assignment().orElse(null);
            stack = RobotItems.createStack(hardware.snapshot(), assignment, owner, currentDirection());
        } catch (RuntimeException error) {
            RobotServerRuntime.register(getLevel().getServer(), hardware.snapshot());
            return InteractionResult.FAIL;
        }
        pickupClaimed = true;
        boolean removed = removeFromWorld();
        if (!removed) {
            RobotServerRuntime.register(getLevel().getServer(), hardware.snapshot());
            pickupClaimed = false;
            return InteractionResult.FAIL;
        }
        giveOrDrop(player, stack);
        return InteractionResult.SUCCESS_SERVER;
    }

    private void refreshWirelessService() {
        if (adapter == null || hardware == null || getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        int tier = adapter.wirelessTier();
        String channel = loadedChannel != null && WirelessLimits.validChannel(loadedChannel)
                ? loadedChannel : WirelessLimits.DEFAULT_CHANNEL;
        loadedChannel = null;
        if (tier <= 0) {
            adapter.setWirelessService(null);
            wirelessService = null;
            WirelessServerRuntime.removeEndpoint(getLevel(), DeviceId.of(hardware.id()));
            return;
        }
        if (!WirelessServerRuntime.registerEndpoint(getLevel(), DeviceId.of(hardware.id()), tier, channel, getBlockPos())) {
            adapter.setWirelessService(null);
            wirelessService = null;
            return;
        }
        WirelessNetworkService service = WirelessServerRuntime.service(getLevel(),
                DeviceId.of(hardware.id()), this::chargeWireless);
        if (service == null) {
            return;
        }
        adapter.setWirelessService(service);
        wirelessService = service;
    }

    private boolean chargeWireless(long amount) {
        return hardware != null && hardware.energy().stored() >= amount && hardware.energy().extract(amount) == amount;
    }

    private void initializeProgramming() {
        movementController = new RobotMovementController(hardware, new LevelMovementWorld(), new LevelMovementSink(this),
                initialPose());
        adapter.setMovementController(movementController);
        adapter.setSensorWorld(new LevelSensorWorld(this));
        behaviorController = new RobotBehaviorController(movementController);
        adapter.setBehaviorController(behaviorController);
        programController = new RobotProgramController(hardware, adapter, line -> {
            output.appendLine(line);
            return true;
        });
        programController.activate();
    }

    private void loadProgramming(ValueInput input) {
        owner = null;
        try {
            owner = input.getString(OWNER_KEY).map(UUID::fromString).orElse(null);
        } catch (RuntimeException error) {
            programmingDiagnostic = "OWNER_PERSISTENCE_INVALID";
        }
        String encodedPose = input.getStringOr(POSE_KEY, "");
        if (!encodedPose.isEmpty() && movementController != null) {
            try {
                RobotMovementPose saved = RobotMovementPoseCodec.decode(encodedPose);
                BlockPos pos = getBlockPos();
                long dimension = getLevel() == null ? saved.dimension() : dimensionId(getLevel());
                movementController.restorePose(new RobotMovementPose(dimension, pos.getX(), pos.getY(), pos.getZ(),
                        saved.direction()));
            } catch (RuntimeException error) {
                programmingDiagnostic = "POSE_PERSISTENCE_INVALID";
            }
        }
        String encoded = input.getStringOr(PROGRAM_KEY, "");
        if (encoded.isEmpty()) {
            return;
        }
        try {
            if (encoded.length() > MAX_ENCODED_PROGRAM_CHARS) {
                throw new IllegalArgumentException("Robot program assignment is too large");
            }
            RobotProgramAssignment assignment = RobotProgramAssignmentCodec.decodeBase64(encoded,
                    adapter.metadata().supportedCapabilities());
            RobotProgramExecutionState savedState = RobotProgramStateCodec.decodeBase64(
                    input.getStringOr(PROGRAM_STATE_KEY, ""));
            RobotProgramResult result = programController.assign(assignment);
            if (!result.success()) {
                throw new IllegalArgumentException("Robot program assignment is incompatible");
            }
            if (savedState.state() == dev.powerup.runtime.robot.RobotExecutionState.RUNNING
                    || savedState.state() == dev.powerup.runtime.robot.RobotExecutionState.PAUSED) {
                programmingDiagnostic = "INTERRUPTED_EXECUTION";
            }
        } catch (RuntimeException error) {
            programmingDiagnostic = "PROGRAM_PERSISTENCE_INVALID";
            programController.stop();
        }
    }

    private void initializeEmpty() {
        energyHandler = new SimpleEnergyHandler(0, 0, 0, 0);
        robotEnergy = new SimpleEnergyHandlerMachineEnergy(energyHandler, 0, 0);
        hardware = null;
        adapter = null;
        wirelessService = null;
        programController = null;
        movementController = null;
        behaviorController = null;
        owner = null;
        programmingDiagnostic = "";
        persistenceValid = false;
        persistenceDiagnostic = "AWAITING_HARDWARE";
        pickupClaimed = false;
        registered = false;
    }

    private void invalidatePersistence(String diagnostic) {
        if (programController != null) {
            programController.remove();
        }
        if (movementController != null) {
            movementController.remove();
        }
        if (behaviorController != null) {
            behaviorController.stop();
        }
        initializeEmpty();
        persistenceDiagnostic = diagnostic;
        loaded = false;
        invalidateCapabilities();
    }

    private RobotProgramResult control(java.util.function.Supplier<RobotProgramResult> operation, UUID requestingOwner) {
        if (!isOwner(requestingOwner)) {
            return RobotProgramResult.fail(requestingOwner == null ? "OWNER_REQUIRED" : "ROBOT_OWNERSHIP_REQUIRED");
        }
        if (programController == null) {
            return RobotProgramResult.fail("ROBOT_UNAVAILABLE");
        }
        RobotProgramResult result = operation.get();
        setChanged();
        return result;
    }

    private boolean isOwner(UUID requestingOwner) {
        return requestingOwner != null && owner != null && owner.equals(requestingOwner);
    }

    private RobotMovementDirection currentDirection() {
        return movementController == null ? null : movementController.pose().direction();
    }

    private RobotMovementPose initialPose() {
        long dimension = getLevel() == null ? 0 : dimensionId(getLevel());
        return new RobotMovementPose(dimension, getBlockPos().getX(), getBlockPos().getY(), getBlockPos().getZ(),
                RobotMovementDirection.NORTH);
    }

    static long dimensionId(Level level) {
        return level.dimension().identifier().toString().hashCode() & 0x7fffffffL;
    }

    private void sendStatus(Player player) {
        String program = programController == null || programController.assignment().isEmpty() ? "none"
                : programController.assignment().orElseThrow().programId().value();
        player.displayClientMessage(Component.literal(hardware.id() + " | chassis=" + hardware.chassisId()
                + " | energy=" + hardware.energy().stored() + "/" + hardware.energy().capacity()
                + " | durability=" + hardware.durability() + "/" + hardware.maxDurability()
                + " | operational=" + hardware.isOperational() + " | program=" + program
                + (movementController == null ? "" : " | facing=" + movementController.pose().direction())
                + (programController == null ? "" : " | state=" + programController.state())), false);
    }

    private void syncToClient() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            getLevel().sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
        }
    }

    private static void giveOrDrop(Player player, ItemStack stack) {
        ItemStack remaining = stack.copy();
        player.getInventory().add(remaining);
        if (!remaining.isEmpty()) {
            player.drop(remaining, false);
        }
    }

    private final class LevelMovementWorld implements RobotMovementWorld {
        @Override
        public boolean isLoaded(long dimension, int x, int y, int z) {
            Level level = getLevel();
            return level != null && !level.isClientSide() && dimension == dimensionId(level)
                    && level.isLoaded(new BlockPos(x, y, z));
        }

        @Override
        public boolean isSolid(long dimension, int x, int y, int z) {
            Level level = getLevel();
            if (!isLoaded(dimension, x, y, z)) {
                return true;
            }
            return level.getBlockState(new BlockPos(x, y, z)).isSolid();
        }
    }
}
