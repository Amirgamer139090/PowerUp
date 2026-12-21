package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;

public final class EnergyCableBlockEntity extends BlockEntity {
    private static final String ENERGY_KEY = "Energy";

    private SimpleEnergyHandler energy;

    public EnergyCableBlockEntity(BlockPos pos, BlockState state) {
        super(EnergyBlocks.cableBlockEntityType(), pos, state);
        this.energy = createEnergyHandler(0);
    }

    public void serverTick() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        boolean dirty = false;
        // First, try to extract energy from adjacent providers
        for (Direction direction : Direction.values()) {
            if (energy.getAmountAsLong() >= EnergyConstants.CABLE_BUFFER_CAPACITY) {
                break;
            }
            BlockPos adjacent = getBlockPos().relative(direction);
            EnergyHandler storage = getLevel().getCapability(
                    Capabilities.Energy.BLOCK, adjacent, direction.getOpposite());
            if (storage == null) {
                continue;
            }
            long space = EnergyConstants.CABLE_BUFFER_CAPACITY - energy.getAmountAsLong();
            int requested = (int) Math.min(EnergyConstants.CABLE_MAX_TRANSFER, space);
            if (requested <= 0) {
                continue;
            }
            try (Transaction transaction = Transaction.openRoot()) {
                int extracted = storage.extract(requested, transaction);
                if (extracted > 0) {
                    int inserted = energy.insert(extracted, transaction);
                    if (inserted < extracted) {
                        storage.insert(extracted - inserted, transaction);
                    }
                    transaction.commit();
                    if (inserted > 0) {
                        dirty = true;
                    }
                }
            } catch (RuntimeException ignored) {
                // Skip blocks that fail during capability access
            }
        }
        // Then, try to insert energy into adjacent consumers
        for (Direction direction : Direction.values()) {
            if (energy.getAmountAsLong() <= 0) {
                break;
            }
            BlockPos adjacent = getBlockPos().relative(direction);
            EnergyHandler storage = getLevel().getCapability(
                    Capabilities.Energy.BLOCK, adjacent, direction.getOpposite());
            if (storage == null) {
                continue;
            }
            int available = (int) Math.min(EnergyConstants.CABLE_MAX_TRANSFER, energy.getAmountAsLong());
            if (available <= 0) {
                continue;
            }
            try (Transaction transaction = Transaction.openRoot()) {
                int inserted = storage.insert(available, transaction);
                if (inserted > 0) {
                    int extracted = energy.extract(inserted, transaction);
                    if (extracted < inserted) {
                        energy.insert(inserted - extracted, transaction);
                    }
                    transaction.commit();
                    if (extracted > 0) {
                        dirty = true;
                    }
                }
            } catch (RuntimeException ignored) {
                // Skip blocks that fail during capability access
            }
        }
        if (dirty) {
            setChanged();
        }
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
