package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;

public final class EnergyCableBlockEntity extends BlockEntity {
    private static final String ENERGY_KEY = "Energy";

    private SimpleEnergyHandler energy;
    private final List<EnergyCableTransfer.Endpoint> adjacent = new ArrayList<>(6);

    public EnergyCableBlockEntity(BlockPos pos, BlockState state) {
        super(EnergyBlocks.cableBlockEntityType(), pos, state);
        this.energy = createEnergyHandler(0);
    }

    public void serverTick() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        adjacent.clear();
        try {
            for (Direction direction : Direction.values()) {
                BlockPos adjacentPos = getBlockPos().relative(direction);
                try {
                    EnergyHandler handler = getLevel().getCapability(
                            Capabilities.Energy.BLOCK, adjacentPos, direction.getOpposite());
                    if (handler != null) {
                        adjacent.add(new EnergyCableTransfer.Endpoint(handler,
                                role(getLevel().getBlockEntity(adjacentPos))));
                    }
                } catch (RuntimeException ignored) {
                    continue;
                }
            }
            if (EnergyCableTransfer.tick(energy, adjacent)) {
                setChanged();
            }
        } finally {
            adjacent.clear();
        }
    }

    private static EnergyCableTransfer.Role role(BlockEntity blockEntity) {
        if (blockEntity instanceof CoalGeneratorBlockEntity) {
            return EnergyCableTransfer.Role.GENERATOR;
        }
        if (blockEntity instanceof EnergyCableBlockEntity) {
            return EnergyCableTransfer.Role.CABLE;
        }
        if (blockEntity instanceof BatteryBlockEntity) {
            return EnergyCableTransfer.Role.BATTERY;
        }
        if (blockEntity instanceof ComputerBlockEntity) {
            return EnergyCableTransfer.Role.COMPUTER;
        }
        return EnergyCableTransfer.Role.OTHER;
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
        if (stored < 0 || stored > EnergyConstants.CABLE_BUFFER_CAPACITY) {
            stored = 0;
        }
        this.energy = createEnergyHandler(stored);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        energy.serialize(output.child(ENERGY_KEY));
    }

    private SimpleEnergyHandler createEnergyHandler(int stored) {
        return new SimpleEnergyHandler(
                (int) EnergyConstants.CABLE_BUFFER_CAPACITY,
                (int) EnergyConstants.CABLE_MAX_TRANSFER,
                (int) EnergyConstants.CABLE_MAX_TRANSFER,
                stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                setChanged();
            }
        };
    }
}
