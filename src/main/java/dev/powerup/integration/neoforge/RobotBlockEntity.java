package dev.powerup.integration.neoforge;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareDeviceAdapter;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotHardwareSnapshotCodec;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import java.util.Base64;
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

public final class RobotBlockEntity extends BlockEntity {
    private static final String STATE_KEY = "PowerUpRobotHardware";
    private static final String VALID_KEY = "PowerUpRobotPersistenceValid";
    private static final int MAX_ENCODED_STATE_CHARS = 5_500;
    private static final int SYNC_INTERVAL_TICKS = 20;

    private RobotHardware hardware;
    private SimpleEnergyHandler energyHandler;
    private SimpleEnergyHandlerMachineEnergy robotEnergy;
    private RobotHardwareDeviceAdapter adapter;
    private boolean loaded;
    private boolean registered;
    private boolean persistenceValid;
    private boolean pickupClaimed;
    private boolean removingForPickup;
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
        loaded = true;
        if (!RobotServerRuntime.register(getLevel().getServer(), hardware.snapshot())) {
            invalidatePersistence("DUPLICATE_ROBOT");
            return;
        }
        registered = true;
        invalidateCapabilities();
    }

    @Override
    public void onChunkUnloaded() {
        if (hardware != null && getLevel() != null && !getLevel().isClientSide()) {
            RobotServerRuntime.unloaded(getLevel().getServer(), hardware.id());
        }
        loaded = false;
        registered = false;
        invalidateCapabilities();
    }

    @Override
    public void setRemoved() {
        if (getLevel() != null && !getLevel().isClientSide() && hardware != null && !removingForPickup
                && !pickupClaimed) {
            dropRobotItem();
        }
        loaded = false;
        registered = false;
        invalidateCapabilities();
        super.setRemoved();
    }

    public void serverShutdown() {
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
        if (ticks % SYNC_INTERVAL_TICKS == 0) {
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
        this.persistenceValid = true;
        this.persistenceDiagnostic = "";
        this.pickupClaimed = false;
        this.registered = false;
        this.loaded = getLevel() != null && !getLevel().isClientSide() && !isRemoved();
        setChanged();
    }

    public void dropRobotItem() {
        if (pickupClaimed || hardware == null || getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        final ItemStack stack;
        try {
            stack = RobotItems.createStack(hardware.snapshot());
        } catch (RuntimeException error) {
            return;
        }
        pickupClaimed = true;
        if (RobotServerRuntime.remove(getLevel().getServer(), hardware.id()).isEmpty()) {
            return;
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
        return saveWithoutMetadata(registries);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        persistenceValid = true;
        persistenceDiagnostic = "";
        if (!input.getBooleanOr(VALID_KEY, true)) {
            invalidatePersistence("PERSISTENCE_INVALID");
            return;
        }
        String encoded = input.getStringOr(STATE_KEY, "");
        if (encoded.isEmpty()) {
            invalidatePersistence("HARDWARE_MISSING");
            return;
        }
        try {
            if (encoded.length() > MAX_ENCODED_STATE_CHARS) {
                throw new IllegalArgumentException("Robot hardware state is too large");
            }
            restore(RobotHardwareSnapshotCodec.decodeBase64(encoded));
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
    }

    private InteractionResult pickup(Player player) {
        if (pickupClaimed) {
            return InteractionResult.FAIL;
        }
        final ItemStack stack;
        try {
            stack = RobotItems.createStack(hardware.snapshot());
        } catch (RuntimeException error) {
            return InteractionResult.FAIL;
        }
        if (RobotServerRuntime.pickup(getLevel().getServer(), hardware.id()).isEmpty()) {
            return InteractionResult.FAIL;
        }
        pickupClaimed = true;
        removingForPickup = true;
        boolean removed = getLevel().removeBlock(getBlockPos(), false);
        removingForPickup = false;
        if (!removed) {
            RobotServerRuntime.register(getLevel().getServer(), hardware.snapshot());
            pickupClaimed = false;
            return InteractionResult.FAIL;
        }
        giveOrDrop(player, stack);
        return InteractionResult.SUCCESS_SERVER;
    }

    private void initializeEmpty() {
        energyHandler = new SimpleEnergyHandler(0, 0, 0, 0);
        robotEnergy = new SimpleEnergyHandlerMachineEnergy(energyHandler, 0, 0);
        hardware = null;
        adapter = null;
        persistenceValid = false;
        persistenceDiagnostic = "AWAITING_HARDWARE";
        pickupClaimed = false;
        registered = false;
    }

    private void invalidatePersistence(String diagnostic) {
        initializeEmpty();
        persistenceDiagnostic = diagnostic;
        loaded = false;
        invalidateCapabilities();
    }

    private void sendStatus(Player player) {
        player.displayClientMessage(Component.literal(hardware.id() + " | chassis=" + hardware.chassisId()
                + " | energy=" + hardware.energy().stored() + "/" + hardware.energy().capacity()
                + " | durability=" + hardware.durability() + "/" + hardware.maxDurability()
                + " | operational=" + hardware.isOperational()), false);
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
