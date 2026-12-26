package dev.powerup.integration.neoforge;

import dev.powerup.runtime.robot.RobotAssembly;
import dev.powerup.runtime.robot.RobotAssemblyResult;
import dev.powerup.runtime.robot.RobotAssemblySnapshot;
import dev.powerup.runtime.robot.RobotAssemblySnapshotCodec;
import dev.powerup.runtime.robot.RobotAssemblyState;
import dev.powerup.runtime.robot.RobotAssemblyTickResult;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotModuleRegistry;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class RobotAssemblyStationBlockEntity extends BlockEntity {
    private static final String STATE_KEY = "PowerUpRobotAssembly";
    private static final String VALID_KEY = "PowerUpRobotAssemblyValid";
    private static final int MAX_ENCODED_STATE_CHARS = 2_800;
    private static final int ENERGY_CAPACITY = 10_000;
    private static final int MAX_ENERGY_FLOW = 1_000;
    private static final int DURATION_TICKS = 20;
    private static final int ENERGY_PER_TICK = 10;

    private RobotAssembly assembly;
    private SimpleEnergyHandler energyHandler;
    private SimpleEnergyHandlerMachineEnergy machineEnergy;
    private boolean persistenceValid;
    private boolean loaded;
    private boolean contentsDropped;
    private String persistenceDiagnostic = "";
    private RobotAssemblyState lastState = RobotAssemblyState.EMPTY;
    private int lastProgress = -1;

    public RobotAssemblyStationBlockEntity(BlockPos pos, BlockState state) {
        super(RobotBlocks.assemblyStationBlockEntityType(), pos, state);
        resetAssembly();
    }

    @Override
    public void onLoad() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            loaded = persistenceValid;
            invalidateCapabilities();
        }
    }

    @Override
    public void onChunkUnloaded() {
        loaded = false;
        invalidateCapabilities();
    }

    @Override
    public void setRemoved() {
        loaded = false;
        if (getLevel() != null && !getLevel().isClientSide()) {
            dropContents();
        }
        invalidateCapabilities();
        super.setRemoved();
    }

    public void serverTick() {
        if (!loaded || !persistenceValid) {
            return;
        }
        RobotAssemblyTickResult result = assembly.tick();
        if (result.state() != lastState || result.progress() != lastProgress) {
            lastState = result.state();
            lastProgress = result.progress();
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
        if (!loaded || !persistenceValid) {
            player.displayClientMessage(Component.literal("Assembly station is unavailable: "
                    + persistenceDiagnostic), false);
            return InteractionResult.FAIL;
        }
        ItemStack held = player.getMainHandItem();
        if (!held.isEmpty()) {
            Optional<String> componentId = RobotItems.componentId(held);
            if (componentId.isEmpty()) {
                player.displayClientMessage(Component.literal("Unknown robot component"), false);
                return InteractionResult.FAIL;
            }
            return player.isShiftKeyDown() ? removeComponent(player, componentId.get())
                    : insertComponent(player, held, componentId.get());
        }
        if (player.isShiftKeyDown()) {
            return cancelAssembly(player);
        }
        if (assembly.state() == RobotAssemblyState.COMPLETE) {
            return claimRobot(player);
        }
        return startAssembly(player);
    }

    public SimpleEnergyHandler energyCapability() {
        return loaded && persistenceValid ? energyHandler : null;
    }

    public RobotAssembly assembly() {
        return assembly;
    }

    public boolean isPersistenceValid() {
        return persistenceValid;
    }

    public void dropContents() {
        if (contentsDropped || getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        contentsDropped = true;
        Optional<RobotHardwareSnapshot> completed = assembly.completedRobot();
        if (completed.isPresent()) {
            Containers.dropItemStack(getLevel(), getBlockPos().getX() + 0.5, getBlockPos().getY() + 0.5,
                    getBlockPos().getZ() + 0.5, RobotItems.createStack(completed.get()));
            return;
        }
        for (String componentId : assembly.components()) {
            dropComponent(componentId);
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
        persistenceValid = true;
        persistenceDiagnostic = "";
        contentsDropped = false;
        if (!input.getBooleanOr(VALID_KEY, true)) {
            invalidatePersistence("PERSISTENCE_INVALID");
            return;
        }
        String encoded = input.getStringOr(STATE_KEY, "");
        if (input.getString(STATE_KEY).isEmpty()) {
            resetAssembly();
            return;
        }
        if (encoded.isEmpty()) {
            invalidatePersistence("ASSEMBLY_MISSING");
            return;
        }
        try {
            if (encoded.length() > MAX_ENCODED_STATE_CHARS) {
                throw new IllegalArgumentException("Robot assembly state is too large");
            }
            RobotAssemblySnapshot snapshot = RobotAssemblySnapshotCodec.decodeBase64(encoded);
            if (snapshot.energyStored() > ENERGY_CAPACITY) {
                throw new IllegalArgumentException("Robot assembly energy is out of range");
            }
            SimpleEnergyHandler handler = new SimpleEnergyHandler(ENERGY_CAPACITY, MAX_ENERGY_FLOW, MAX_ENERGY_FLOW,
                    Math.toIntExact(snapshot.energyStored())) {
                @Override
                protected void onEnergyChanged(int previousAmount) {
                    if (!isRemoved()) {
                        setChanged();
                    }
                }
            };
            SimpleEnergyHandlerMachineEnergy energy = new SimpleEnergyHandlerMachineEnergy(handler,
                    MAX_ENERGY_FLOW, MAX_ENERGY_FLOW);
            this.energyHandler = handler;
            this.machineEnergy = energy;
            this.assembly = RobotAssembly.restore(snapshot, RobotModuleRegistry.withDefaults(), energy);
            this.lastState = assembly.state();
            this.lastProgress = assembly.progress();
        } catch (RuntimeException error) {
            invalidatePersistence("PERSISTENCE_INVALID");
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean(VALID_KEY, persistenceValid);
        output.putString(STATE_KEY, persistenceValid ? Base64.getEncoder().encodeToString(
                RobotAssemblySnapshotCodec.encode(assembly.snapshot())) : "");
    }

    private InteractionResult insertComponent(Player player, ItemStack held, String componentId) {
        RobotAssemblyResult result = assembly.insert(componentId);
        if (!result.success()) {
            player.displayClientMessage(Component.literal("Cannot insert component: " + result.code()), false);
            return InteractionResult.FAIL;
        }
        held.shrink(1);
        player.displayClientMessage(Component.literal("Inserted " + componentId + " | "
                + assembly.state() + " | " + assembly.components().size() + " components"), false);
        setChanged();
        syncToClient();
        return InteractionResult.SUCCESS_SERVER;
    }

    private InteractionResult removeComponent(Player player, String componentId) {
        RobotAssemblyResult result = assembly.remove(componentId);
        if (!result.success()) {
            player.displayClientMessage(Component.literal("Cannot remove component: " + result.code()), false);
            return InteractionResult.FAIL;
        }
        giveOrDrop(player, RobotItems.createComponentStack(componentId));
        player.displayClientMessage(Component.literal("Removed " + componentId), false);
        setChanged();
        syncToClient();
        return InteractionResult.SUCCESS_SERVER;
    }

    private InteractionResult startAssembly(Player player) {
        if (assembly.state() != RobotAssemblyState.CONFIGURING && assembly.state() != RobotAssemblyState.PAUSED) {
            sendStatus(player);
            return InteractionResult.SUCCESS_SERVER;
        }
        String robotId = assembly.state() == RobotAssemblyState.PAUSED ? assembly.robotId()
                : "robot-" + UUID.randomUUID();
        RobotAssemblyResult result = assembly.start(robotId);
        if (!result.success()) {
            player.displayClientMessage(Component.literal("Cannot start assembly: " + result.code()), false);
            sendStatus(player);
            return InteractionResult.FAIL;
        }
        player.displayClientMessage(Component.literal("Assembly started: " + robotId), false);
        setChanged();
        syncToClient();
        return InteractionResult.SUCCESS_SERVER;
    }

    private InteractionResult cancelAssembly(Player player) {
        RobotAssemblyResult result = assembly.cancel();
        if (!result.success()) {
            player.displayClientMessage(Component.literal("Cannot cancel assembly: " + result.code()), false);
            return InteractionResult.FAIL;
        }
        for (String componentId : result.components()) {
            giveOrDrop(player, RobotItems.createComponentStack(componentId));
        }
        player.displayClientMessage(Component.literal("Assembly cancelled; components returned"), false);
        setChanged();
        syncToClient();
        return InteractionResult.SUCCESS_SERVER;
    }

    private InteractionResult claimRobot(Player player) {
        Optional<RobotHardwareSnapshot> claimed = assembly.claimCompletedRobot();
        if (claimed.isEmpty()) {
            return InteractionResult.FAIL;
        }
        giveOrDrop(player, RobotItems.createStack(claimed.get()));
        player.displayClientMessage(Component.literal("Robot assembled: " + claimed.get().id()), false);
        setChanged();
        syncToClient();
        return InteractionResult.SUCCESS_SERVER;
    }

    private void resetAssembly() {
        energyHandler = new SimpleEnergyHandler(ENERGY_CAPACITY, MAX_ENERGY_FLOW, MAX_ENERGY_FLOW, 0) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                if (!isRemoved()) {
                    setChanged();
                }
            }
        };
        machineEnergy = new SimpleEnergyHandlerMachineEnergy(energyHandler, MAX_ENERGY_FLOW, MAX_ENERGY_FLOW);
        assembly = new RobotAssembly(machineEnergy, RobotModuleRegistry.withDefaults(), DURATION_TICKS, ENERGY_PER_TICK);
        persistenceValid = true;
        persistenceDiagnostic = "";
        contentsDropped = false;
        lastState = assembly.state();
        lastProgress = assembly.progress();
    }

    private void invalidatePersistence(String diagnostic) {
        resetAssembly();
        loaded = false;
        persistenceValid = false;
        persistenceDiagnostic = diagnostic;
    }

    private void sendStatus(Player player) {
        player.displayClientMessage(Component.literal(assembly.state() + " | progress=" + assembly.progress() + "/"
                + assembly.durationTicks() + " | energy=" + assembly.energy().stored() + "/"
                + assembly.energy().capacity() + " | components=" + String.join(",", assembly.components())
                + " | " + assembly.diagnostic()), false);
    }

    private void dropComponent(String componentId) {
        Containers.dropItemStack(getLevel(), getBlockPos().getX() + 0.5, getBlockPos().getY() + 0.5,
                getBlockPos().getZ() + 0.5, RobotItems.createComponentStack(componentId));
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
}
