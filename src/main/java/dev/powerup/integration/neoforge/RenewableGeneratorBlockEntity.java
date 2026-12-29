package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyDiagnostics;
import dev.powerup.runtime.energy.RenewableEnvironment;
import dev.powerup.runtime.energy.RenewableGeneratorState;
import dev.powerup.runtime.energy.RenewableGeneratorStateCodec;
import dev.powerup.runtime.energy.RenewableGeneratorType;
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
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class RenewableGeneratorBlockEntity extends BlockEntity {
    private static final String STATE_KEY = "RenewableState";
    private static final String PERSISTENCE_VALID_KEY = "PersistenceValid";
    private static final long SYNC_INTERVAL_TICKS = 20;

    private final RenewableGeneratorType type;
    private SimpleEnergyHandler energy;
    private long generationTick;
    private long lastGeneration;
    private long requestedGeneration;
    private long lastTransferRate;
    private long observedStored = -1;
    private String networkState = "IDLE";
    private boolean overloaded;
    private boolean persistenceValid = true;
    private String persistenceDiagnostic = "";

    public RenewableGeneratorBlockEntity(BlockPos pos, BlockState state, RenewableGeneratorType type,
                                         BlockEntityType<RenewableGeneratorBlockEntity> blockEntityType) {
        super(blockEntityType, pos, state);
        this.type = type;
        this.energy = createEnergyHandler(0);
    }

    public void serverTick() {
        if (getLevel() == null || getLevel().isClientSide() || !persistenceValid) {
            return;
        }
        final RenewableEnvironment environment;
        try {
            environment = RenewableEnvironmentSampler.sample(getLevel(), getBlockPos(), type);
        } catch (RuntimeException error) {
            requestedGeneration = 0;
            lastGeneration = 0;
            lastTransferRate = 0;
            networkState = "ENVIRONMENT_UNAVAILABLE";
            return;
        }
        long current = energy.getAmountAsLong();
        lastTransferRate = observedStored >= 0 && current < observedStored ? observedStored - current : 0;
        requestedGeneration = type.output(environment, generationTick);
        int before = energy.getAmountAsInt();
        int produced = (int) Math.min(requestedGeneration, energy.getCapacityAsLong() - before);
        if (produced > 0) {
            energy.set(before + produced);
        }
        lastGeneration = produced;
        if (generationTick < Long.MAX_VALUE) {
            generationTick++;
        }
        observedStored = energy.getAmountAsLong();
        overloaded = energy.getAmountAsLong() >= energy.getCapacityAsLong() && requestedGeneration > 0;
        networkState = lastGeneration > 0 ? "GENERATING" : overloaded ? "BUFFER_FULL"
                : lastTransferRate > 0 ? "DISCHARGING" : "IDLE";
        if (produced > 0 || generationTick % SYNC_INTERVAL_TICKS == 0) {
            setChanged();
        }
        if (generationTick % SYNC_INTERVAL_TICKS == 0) {
            syncToClient();
        }
    }

    public InteractionResult interact(Player player) {
        if (getLevel() == null || getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        String status = energyDiagnostics().format(displayName());
        if (!persistenceValid) {
            status += " | " + persistenceDiagnostic;
        }
        player.displayClientMessage(Component.literal(status), false);
        return InteractionResult.SUCCESS_SERVER;
    }

    public EnergyDiagnostics energyDiagnostics() {
        return new EnergyDiagnostics(energyStored(), energyCapacity(), lastGeneration, lastTransferRate, 0,
                persistenceValid ? networkState : "PERSISTENCE_INVALID", overloaded);
    }

    public RenewableGeneratorType type() {
        return type;
    }

    public long generationTick() {
        return generationTick;
    }

    public long lastGeneration() {
        return lastGeneration;
    }

    public boolean persistenceValid() {
        return persistenceValid;
    }

    public long energyStored() {
        return energy.getAmountAsLong();
    }

    public long energyCapacity() {
        return energy.getCapacityAsLong();
    }

    public SimpleEnergyHandler energyCapability() {
        return persistenceValid ? energy : null;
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
        persistenceValid = input.getBooleanOr(PERSISTENCE_VALID_KEY, true);
        persistenceDiagnostic = persistenceValid ? "" : "PERSISTENCE_INVALID";
        int[] encoded = input.getIntArray(STATE_KEY).orElse(null);
        if (!persistenceValid) {
            markPersistenceInvalid();
            return;
        }
        if (encoded == null) {
            reset(0, 0, 0);
            return;
        }
        try {
            RenewableGeneratorState state = RenewableGeneratorStateCodec.decode(decodeBytes(encoded));
            if (state.stored() > type.capacity() || state.lastGeneration() > type.maxOutput()) {
                throw new IllegalArgumentException("Renewable state exceeds generator limits");
            }
            reset(state.stored(), state.generationTick(), state.lastGeneration());
        } catch (RuntimeException error) {
            markPersistenceInvalid();
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean(PERSISTENCE_VALID_KEY, persistenceValid);
        if (persistenceValid) {
            RenewableGeneratorState state = new RenewableGeneratorState(energyStored(), generationTick, lastGeneration);
            output.putIntArray(STATE_KEY, encodeBytes(RenewableGeneratorStateCodec.encode(state)));
        } else {
            output.putIntArray(STATE_KEY, new int[0]);
        }
    }

    private void reset(long stored, long tick, long last) {
        this.energy = createEnergyHandler(Math.toIntExact(stored));
        this.generationTick = tick;
        this.lastGeneration = last;
        this.requestedGeneration = 0;
        this.lastTransferRate = 0;
        this.observedStored = stored;
        this.overloaded = false;
        this.networkState = "IDLE";
    }

    private void markPersistenceInvalid() {
        reset(0, 0, 0);
        persistenceValid = false;
        persistenceDiagnostic = "PERSISTENCE_INVALID";
        networkState = "PERSISTENCE_INVALID";
    }

    private void syncToClient() {
        if (getLevel() != null && !getLevel().isClientSide()) {
            getLevel().sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 3);
        }
    }

    private String displayName() {
        return switch (type) {
            case SOLAR_PANEL -> "Solar Panel";
            case WIND_TURBINE -> "Wind Turbine";
            case HYDROELECTRIC -> "Hydroelectric Generator";
        };
    }

    private SimpleEnergyHandler createEnergyHandler(int stored) {
        return new SimpleEnergyHandler(Math.toIntExact(type.capacity()), 0, type.maxOutput(), stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                setChanged();
            }
        };
    }

    private static int[] encodeBytes(byte[] bytes) {
        int[] result = new int[bytes.length];
        for (int index = 0; index < bytes.length; index++) {
            result[index] = bytes[index] & 0xFF;
        }
        return result;
    }

    private static byte[] decodeBytes(int[] values) {
        byte[] result = new byte[values.length];
        for (int index = 0; index < values.length; index++) {
            if (values[index] < 0 || values[index] > 255) {
                throw new IllegalArgumentException("Invalid renewable state byte");
            }
            result[index] = (byte) values[index];
        }
        return result;
    }
}
