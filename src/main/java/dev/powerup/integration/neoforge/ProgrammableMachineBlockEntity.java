package dev.powerup.integration.neoforge;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.MachineState;
import dev.powerup.runtime.machine.MachineData;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.machine.MachineInventory;
import dev.powerup.runtime.machine.MachineItem;
import dev.powerup.runtime.machine.MachineLimits;
import dev.powerup.runtime.machine.MachineRecipeRegistry;
import dev.powerup.runtime.machine.MachineStateCodec;
import dev.powerup.runtime.machine.MachineTickResult;
import dev.powerup.runtime.machine.ProgrammableMachine;
import dev.powerup.runtime.machine.ProgrammableMachineDeviceAdapter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class ProgrammableMachineBlockEntity extends BlockEntity {
    private static final String STATE_KEY = "PowerUpMachineState";
    private static final String PERSISTENCE_VALID_KEY = "PowerUpMachinePersistenceValid";
    private static final int SYNC_INTERVAL_TICKS = 20;
    private static final int MAX_ENCODED_STATE_CHARS = 22_000;
    private static final int MAX_EXTRACTION_STACKS_PER_ITEM = 8;
    private static final int MAX_DROP_STACKS_PER_ITEM = 64;

    private final MachineKind kind;
    private DeviceId machineId;
    private ProgrammableMachine machine;
    private ProgrammableMachineDeviceAdapter adapter;
    private SimpleEnergyHandlerMachineEnergy energy;
    private boolean loaded;
    private boolean persistenceValid = true;
    private String persistenceDiagnostic = "";
    private long ticks;
    private MachineState lastState = MachineState.IDLE;
    private String lastDiagnostic = "";

    public ProgrammableMachineBlockEntity(BlockPos pos, BlockState state, MachineKind kind) {
        super(MachineBlocks.blockEntityType(kind), pos, state);
        this.kind = kind;
        this.machineId = DeviceId.of("machine-" + UUID.randomUUID());
        initializeNew(machineId);
    }

    @Override
    public void onLoad() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        applySensorContext();
        loaded = persistenceValid;
        invalidateCapabilities();
    }

    private void applySensorContext() {
        if (adapter != null && getLevel() != null) {
            BlockPos pos = getBlockPos();
            adapter.setSensorContext(new LevelSensorWorld(this), RobotBlockEntity.dimensionId(getLevel()),
                    pos.getX(), pos.getY(), pos.getZ());
        }
    }

    @Override
    public void onChunkUnloaded() {
        loaded = false;
        if (adapter != null) {
            adapter.clearSensorCache();
        }
        if (getLevel() != null && !getLevel().isClientSide()) {
            invalidateCapabilities();
        }
    }

    @Override
    public void setRemoved() {
        if (machine != null && getLevel() != null && !getLevel().isClientSide()) {
            machine.remove();
            dropContents();
        }
        loaded = false;
        if (getLevel() != null && !getLevel().isClientSide()) {
            invalidateCapabilities();
        }
        super.setRemoved();
    }

    public void serverShutdown() {
        loaded = false;
        if (getLevel() != null) {
            invalidateCapabilities();
        }
    }

    public void serverTick() {
        if (!isDeviceLoaded()) {
            return;
        }
        MachineTickResult result = machine.tick();
        if (result.energyUsed() > 0 || result.itemsMoved() > 0 || result.completed()
                || machine.state() != lastState || !result.diagnostic().equals(lastDiagnostic)) {
            setChanged();
        }
        lastState = machine.state();
        lastDiagnostic = result.diagnostic();
        ticks++;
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
            player.displayClientMessage(Component.literal("Programmable machine is unavailable: "
                    + persistenceDiagnostic), false);
            return InteractionResult.FAIL;
        }
        if (player.isSecondaryUseActive()) {
            extractOutputs(player);
            setChanged();
            sendStatus(player);
            return InteractionResult.SUCCESS_SERVER;
        }
        ItemStack held = player.getMainHandItem();
        if (!held.isEmpty()) {
            Identifier identifier = BuiltInRegistries.ITEM.getKey(held.getItem());
            if (identifier != null) {
                long inserted = machine.insertInput(identifier.toString(), held.getCount());
                if (inserted > 0) {
                    held.shrink((int) inserted);
                    setChanged();
                    player.displayClientMessage(Component.literal("Inserted " + inserted + " items into "
                            + machine.id().value()), false);
                    return InteractionResult.SUCCESS_SERVER;
                }
            }
            player.displayClientMessage(Component.literal("Input is full or the machine is processing"), false);
            return InteractionResult.SUCCESS_SERVER;
        }
        sendStatus(player);
        return InteractionResult.SUCCESS_SERVER;
    }

    public boolean isDeviceLoaded() {
        return loaded && persistenceValid && getLevel() != null && !getLevel().isClientSide() && !isRemoved();
    }

    public boolean persistenceValid() {
        return persistenceValid;
    }

    public String persistenceDiagnostic() {
        return persistenceDiagnostic;
    }

    public DeviceId machineId() {
        return machineId;
    }

    public MachineKind kind() {
        return kind;
    }

    public ProgrammableMachine machine() {
        return machine;
    }

    public ProgrammableMachineDeviceAdapter deviceAdapter() {
        return adapter;
    }

    public SimpleEnergyHandler energyCapability() {
        return isDeviceLoaded() ? energy.handler() : null;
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
        if (!input.getBooleanOr(PERSISTENCE_VALID_KEY, true)) {
            invalidatePersistence();
            return;
        }
        String encoded = input.getStringOr(STATE_KEY, "");
        if (encoded.isEmpty()) {
            initializeNew(machineId);
            return;
        }
        try {
            if (encoded.length() > MAX_ENCODED_STATE_CHARS) {
                throw new IllegalArgumentException("Machine state is too large");
            }
            MachineData data = MachineStateCodec.decode(Base64.getDecoder().decode(encoded));
            if (data.kind() != kind) {
                throw new IllegalArgumentException("Machine kind does not match its block entity");
            }
            initializeRestored(data);
        } catch (RuntimeException error) {
            invalidatePersistence();
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean(PERSISTENCE_VALID_KEY, persistenceValid);
        if (!persistenceValid) {
            output.putString(STATE_KEY, "");
            return;
        }
        String encoded = Base64.getEncoder().encodeToString(MachineStateCodec.encode(machine.snapshot()));
        if (encoded.length() > MAX_ENCODED_STATE_CHARS) {
            throw new IllegalArgumentException("Machine state exceeds its NBT budget");
        }
        output.putString(STATE_KEY, encoded);
    }

    private void initializeNew(DeviceId id) {
        machineId = id;
        energy = new SimpleEnergyHandlerMachineEnergy(newEnergyHandler(10_000, 1_000, 1_000, 0), 1_000, 1_000);
        machine = ProgrammableMachine.create(id, kind, energy);
        adapter = new ProgrammableMachineDeviceAdapter(machine, this::setChanged);
        applySensorContext();
        lastState = machine.state();
        lastDiagnostic = machine.diagnostic();
    }

    private void initializeRestored(MachineData data) {
        if (data.energyCapacity() > Integer.MAX_VALUE || data.maxEnergyInput() > Integer.MAX_VALUE
                || data.maxEnergyOutput() > Integer.MAX_VALUE || data.energyStored() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Machine energy exceeds the NeoForge handler limit");
        }
        machineId = DeviceId.of(data.id());
        energy = new SimpleEnergyHandlerMachineEnergy(newEnergyHandler((int) data.energyCapacity(),
                (int) data.maxEnergyInput(), (int) data.maxEnergyOutput(), (int) data.energyStored()),
                data.maxEnergyInput(), data.maxEnergyOutput());
        machine = ProgrammableMachine.restore(data, MachineRecipeRegistry.withVanillaRecipes(), energy);
        adapter = new ProgrammableMachineDeviceAdapter(machine, this::setChanged);
        applySensorContext();
        lastState = machine.state();
        lastDiagnostic = machine.diagnostic();
    }

    private SimpleEnergyHandler newEnergyHandler(int capacity, int maxInput, int maxOutput, int stored) {
        return new SimpleEnergyHandler(capacity, maxInput, maxOutput, stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                if (!isRemoved()) {
                    setChanged();
                }
            }
        };
    }

    private void invalidatePersistence() {
        persistenceValid = false;
        persistenceDiagnostic = "PERSISTENCE_INVALID";
        initializeNew(machineId);
    }

    private void syncToClient() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            getLevel().sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
        }
    }

    private void sendStatus(Player player) {
        player.displayClientMessage(Component.literal(machine.id().value() + " | kind=" + kind.id()
                + " | state=" + machine.state().id() + " | energy=" + machine.energy().stored() + "/"
                + machine.energy().capacity() + " | progress=" + machine.progressPercent() + "% | diagnostic="
                + machine.diagnostic()), false);
    }

    private void extractOutputs(Player player) {
        if (kind == MachineKind.SORTER) {
            for (int index = 0; index < machine.destinations().size(); index++) {
                extractInventory(player, machine.destinations().get(index));
            }
        } else {
            extractInventory(player, machine.input());
            extractInventory(player, machine.output());
        }
    }

    private void dropContents() {
        List<MachineInventory> inventories = new ArrayList<>();
        inventories.add(machine.input());
        if (machine.output() != null) {
            inventories.add(machine.output());
        }
        inventories.addAll(machine.destinations());
        for (MachineInventory inventory : inventories) {
            for (Map.Entry<String, Long> entry : inventory.contents().entrySet()) {
                dropItem(entry.getKey(), entry.getValue());
            }
        }
        if (machine.operation() != null) {
            for (MachineItem item : machine.operation().reservedInputs()) {
                dropItem(item.itemId(), item.count());
            }
        }
    }

    private void dropItem(String itemId, long count) {
        Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
        if (item == null || item == Items.AIR || count <= 0) {
            return;
        }
        long remaining = count;
        int stacks = 0;
        int maximumStackSize = Math.max(1, item.getDefaultMaxStackSize());
        while (remaining > 0 && stacks < MAX_DROP_STACKS_PER_ITEM) {
            int stackSize = (int) Math.min(remaining, maximumStackSize);
            Containers.dropItemStack(getLevel(), getBlockPos().getX() + 0.5, getBlockPos().getY() + 0.5,
                    getBlockPos().getZ() + 0.5, new ItemStack(item, stackSize));
            remaining -= stackSize;
            stacks++;
        }
        if (remaining > 0) {
            Containers.dropItemStack(getLevel(), getBlockPos().getX() + 0.5, getBlockPos().getY() + 0.5,
                    getBlockPos().getZ() + 0.5, new ItemStack(item, (int) remaining));
        }
    }

    private void extractInventory(Player player, dev.powerup.runtime.machine.MachineInventory inventory) {
        for (Map.Entry<String, Long> entry : inventory.contents().entrySet()) {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(entry.getKey()));
            if (item == null || item == Items.AIR) {
                continue;
            }
            long maximum = (long) item.getDefaultMaxStackSize() * MAX_EXTRACTION_STACKS_PER_ITEM;
            long remaining = inventory.extract(entry.getKey(), Math.min(entry.getValue(), maximum));
            while (remaining > 0) {
                int stackSize = (int) Math.min(remaining, item.getDefaultMaxStackSize());
                giveOrDrop(player, new ItemStack(item, stackSize));
                remaining -= stackSize;
            }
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
