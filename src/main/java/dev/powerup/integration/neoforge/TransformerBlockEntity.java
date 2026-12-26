package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import dev.powerup.runtime.energy.EnergyDiagnostics;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class TransformerBlockEntity extends BlockEntity {
    private static final String ENERGY_KEY = "Energy";
    private static final Set<Integer> VOLTAGE_TIERS = Set.of(1, 2);

    private SimpleEnergyHandler energy;
    private final EnergyCableTransfer.TransferState transferState = new EnergyCableTransfer.TransferState();
    private long lastTransferRate;
    private String networkState = "IDLE";
    private boolean overloaded;

    public TransformerBlockEntity(BlockPos pos, BlockState state) {
        super(AdvancedEnergyBlocks.transformerBlockEntityType(), pos, state);
        this.energy = createEnergyHandler(0);
    }

    public void serverTick() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        List<EnergyCableTransfer.Endpoint> adjacent = EnergyEndpointSupport.adjacent(getLevel(), getBlockPos());
        EnergyCableTransfer.Result result = EnergyCableTransfer.tickWithResult(
                endpoint(energy), adjacent, transferState, getLevel().getGameTime());
        lastTransferRate = Math.max(result.pulled(), result.pushed());
        networkState = lastTransferRate > 0 ? "ACTIVE" : energy.getAmountAsLong() > 0 ? "BUFFERED" : "IDLE";
        overloaded = energy.getAmountAsLong() >= energy.getCapacityAsLong() && adjacent.stream().anyMatch(endpoint ->
                endpoint.handler().getAmountAsLong() > 0 && endpoint.role() != EnergyCableTransfer.Role.COMPUTER);
        if (result.changed()) {
            setChanged();
        }
    }

    public EnergyCableTransfer.Endpoint endpoint(EnergyHandler handler) {
        return new EnergyCableTransfer.Endpoint(handler, EnergyCableTransfer.Role.TRANSFORMER, VOLTAGE_TIERS, transferState);
    }

    public InteractionResult interact(Player player) {
        if (getLevel() == null || getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        player.displayClientMessage(Component.literal(energyDiagnostics().format("Transformer")), false);
        return InteractionResult.SUCCESS_SERVER;
    }

    public EnergyDiagnostics energyDiagnostics() {
        return new EnergyDiagnostics(energyStored(), energyCapacity(), 0, lastTransferRate, 0, networkState, overloaded);
    }

    public long energyStored() {
        return energy.getAmountAsLong();
    }

    public long energyCapacity() {
        return energy.getCapacityAsLong();
    }

    public SimpleEnergyHandler energyCapability() {
        return energy;
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        ValueInput energyData = input.childOrEmpty(ENERGY_KEY);
        int stored = energyData.getInt("energy").orElse(0);
        if (stored < 0 || stored > EnergyConstants.TRANSFORMER_BUFFER_CAPACITY) {
            stored = 0;
        }
        this.energy = createEnergyHandler(stored);
        lastTransferRate = 0;
        networkState = "IDLE";
        overloaded = false;
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        energy.serialize(output.child(ENERGY_KEY));
    }

    private SimpleEnergyHandler createEnergyHandler(int stored) {
        return new SimpleEnergyHandler((int) EnergyConstants.TRANSFORMER_BUFFER_CAPACITY,
                EnergyConstants.TRANSFORMER_MAX_TRANSFER, EnergyConstants.TRANSFORMER_MAX_TRANSFER, stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                setChanged();
            }
        };
    }
}
