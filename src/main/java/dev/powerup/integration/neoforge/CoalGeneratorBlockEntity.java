package dev.powerup.integration.neoforge;

import dev.powerup.runtime.energy.EnergyConstants;
import dev.powerup.runtime.energy.FuelValues;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;

public final class CoalGeneratorBlockEntity extends BlockEntity {
    private static final String ENERGY_KEY = "Energy";
    private static final String BURN_TICKS_KEY = "BurnTicks";
    private static final String BURN_TOTAL_KEY = "BurnTotal";
    private static final String FUEL_ID_KEY = "FuelId";

    private SimpleEnergyHandler energy;
    private int burnTicksRemaining;
    private int burnTicksTotal;
    private String currentFuelId = "";

    public CoalGeneratorBlockEntity(BlockPos pos, BlockState state) {
        super(EnergyBlocks.generatorBlockEntityType(), pos, state);
        this.energy = createEnergyHandler(0);
    }

    public void serverTick() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        if (burnTicksRemaining <= 0) {
            return;
        }
        burnTicksRemaining--;
        long space = EnergyConstants.GENERATOR_CAPACITY - energy.getAmountAsLong();
        if (space > 0) {
            int toAdd = (int) Math.min(EnergyConstants.GENERATOR_PRODUCTION_RATE, space);
            try (Transaction transaction = Transaction.openRoot()) {
                int added = energy.insert(toAdd, transaction);
                transaction.commit();
                if (added > 0) {
                    setChanged();
                }
            }
        }
        if (burnTicksRemaining == 0) {
            currentFuelId = "";
            burnTicksTotal = 0;
            setChanged();
        }
    }

    public InteractionResult interact(Player player) {
        if (getLevel() == null || getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        ItemStack held = player.getMainHandItem();
        if (!held.isEmpty() && tryInsertFuel(held, player)) {
            return InteractionResult.SUCCESS_SERVER;
        }
        sendStatus(player);
        return InteractionResult.SUCCESS_SERVER;
    }

    private boolean tryInsertFuel(ItemStack stack, Player player) {
        var item = stack.getItem();
        var key = BuiltInRegistries.ITEM.getKey(item);
        if (key == null) {
            return false;
        }
        String fuelId = key.toString();
        FuelValues.FuelValue fuel = FuelValues.get(fuelId);
        if (fuel == null) {
            return false;
        }
        if (burnTicksRemaining > 0) {
            player.displayClientMessage(Component.literal("Generator is already burning fuel."), false);
            return true;
        }
        currentFuelId = fuelId;
        burnTicksRemaining = fuel.burnTicks();
        burnTicksTotal = fuel.burnTicks();
        stack.shrink(1);
        player.displayClientMessage(Component.literal("Generator started burning "
                + currentFuelId + " (" + fuel.totalEnergy() + " energy)."), false);
        setChanged();
        return true;
    }

    public long energyStored() {
        return energy.getAmountAsLong();
    }

    public long energyCapacity() {
        return energy.getCapacityAsLong();
    }

    public boolean isBurning() {
        return burnTicksRemaining > 0;
    }

    public int burnTicksRemaining() {
        return burnTicksRemaining;
    }

    public int burnTicksTotal() {
        return burnTicksTotal;
    }

    public String currentFuelId() {
        return currentFuelId;
    }

    public SimpleEnergyHandler energyCapability() {
        return energy;
    }

    private void sendStatus(Player player) {
        String status = isBurning()
                ? "burning " + currentFuelId + " (" + burnTicksRemaining + "/" + burnTicksTotal + " ticks)"
                : "idle";
        player.displayClientMessage(Component.literal("Coal Generator | energy=" + energyStored() + "/"
                + energyCapacity() + " | " + status), false);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        ValueInput energyData = input.childOrEmpty(ENERGY_KEY);
        int stored = energyData.getInt("energy").orElse(0);
        if (stored < 0 || stored > EnergyConstants.GENERATOR_CAPACITY) {
            stored = 0;
        }
        this.energy = createEnergyHandler(stored);
        burnTicksRemaining = input.getInt(BURN_TICKS_KEY).orElse(0);
        burnTicksTotal = input.getInt(BURN_TOTAL_KEY).orElse(0);
        currentFuelId = input.getString(FUEL_ID_KEY).orElse("");
        if (burnTicksRemaining < 0 || burnTicksRemaining > 72_000 || burnTicksTotal < 0
                || burnTicksTotal > 72_000 || burnTicksRemaining > burnTicksTotal) {
            burnTicksRemaining = 0;
            burnTicksTotal = 0;
            currentFuelId = "";
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        energy.serialize(output.child(ENERGY_KEY));
        output.putInt(BURN_TICKS_KEY, burnTicksRemaining);
        output.putInt(BURN_TOTAL_KEY, burnTicksTotal);
        if (!currentFuelId.isEmpty()) {
            output.putString(FUEL_ID_KEY, currentFuelId);
        }
    }

    private SimpleEnergyHandler createEnergyHandler(int stored) {
        return new SimpleEnergyHandler(
                (int) EnergyConstants.GENERATOR_CAPACITY,
                (int) EnergyConstants.GENERATOR_CAPACITY,
                (int) EnergyConstants.GENERATOR_MAX_OUTPUT,
                stored) {
            @Override
            protected void onEnergyChanged(int previousAmount) {
                setChanged();
            }
        };
    }
}
