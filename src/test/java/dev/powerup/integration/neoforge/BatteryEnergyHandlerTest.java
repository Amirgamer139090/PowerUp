package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.stream.Stream;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.Test;

class BatteryEnergyHandlerTest {
    @Test
    void accumulatesAcrossOperationsToConfiguredCapacity() {
        BatteryEnergyHandler battery = new BatteryEnergyHandler(0, () -> {
        });
        assertEquals(1_000, battery.getCapacityAsLong());
        assertEquals(10, insert(battery, 10, 10));
        assertEquals(10, battery.getAmountAsLong());
        assertEquals(10, insert(battery, 10, 10));
        assertEquals(20, battery.getAmountAsLong());
        while (battery.getAmountAsLong() < battery.getCapacityAsLong()) {
            long remaining = battery.getCapacityAsLong() - battery.getAmountAsLong();
            insert(battery, 100, (int) Math.min(100, remaining));
        }
        assertEquals(1_000, battery.getAmountAsLong());
        assertEquals(0, insert(battery, 1, 0));
    }

    @Test
    void extractsOnlyAvailableEnergyAndHonorsOutputLimit() {
        BatteryEnergyHandler battery = new BatteryEnergyHandler(500, () -> {
        });
        assertEquals(100, extract(battery, 500, 100));
        assertEquals(400, battery.getAmountAsLong());
        assertEquals(100, extract(battery, 1_000, 100));
        assertEquals(300, battery.getAmountAsLong());
        battery.set(5);
        assertEquals(5, extract(battery, 10, 5));
        assertEquals(0, battery.getAmountAsLong());
        assertEquals(0, extract(battery, 1, 0));
    }

    @Test
    void simulatedTransactionsDoNotChangeStoredEnergy() {
        BatteryEnergyHandler battery = new BatteryEnergyHandler(40, () -> {
        });
        try (Transaction transaction = Transaction.openRoot()) {
            assertEquals(10, battery.insert(10, transaction));
            assertEquals(50, battery.getAmountAsLong());
        }
        assertEquals(40, battery.getAmountAsLong());
        try (Transaction transaction = Transaction.openRoot()) {
            assertEquals(10, battery.extract(10, transaction));
            assertEquals(30, battery.getAmountAsLong());
        }
        assertEquals(40, battery.getAmountAsLong());
    }

    @Test
    void rejectsNegativeAmountsAndHandlesOverflowBoundaries() {
        BatteryEnergyHandler battery = new BatteryEnergyHandler(999, () -> {
        });
        assertEquals(0, insert(battery, 0, 0));
        assertEquals(1, insert(battery, Integer.MAX_VALUE, 1));
        assertEquals(1_000, battery.getAmountAsLong());
        assertThrows(IllegalArgumentException.class, () -> battery.set(1_001));
        assertThrows(IllegalArgumentException.class, () -> battery.set(Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> battery.insert(-1, null));
        assertThrows(IllegalArgumentException.class, () -> battery.extract(-1, null));
        assertThrows(IllegalArgumentException.class, () -> new BatteryEnergyHandler(-1, () -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> new BatteryEnergyHandler(1_001, () -> {
        }));
    }

    @Test
    void serializationRoundTripPreservesStoredEnergy() {
        BatteryEnergyHandler battery = new BatteryEnergyHandler(750, () -> {
        });
        TagValueOutput output = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
        battery.serialize(output.child("Energy"));
        CompoundTag tag = output.buildResult();
        BatteryEnergyHandler restored = new BatteryEnergyHandler(0, () -> {
        });
        restored.deserialize(TagValueInput.create(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()), tag).childOrEmpty("Energy"));
        assertEquals(750, restored.getAmountAsLong());
        assertEquals(1_000, restored.getCapacityAsLong());
    }

    private static int insert(SimpleEnergyHandler handler, int amount, int expected) {
        try (Transaction transaction = Transaction.openRoot()) {
            int inserted = handler.insert(amount, transaction);
            assertEquals(expected, inserted);
            transaction.commit();
            return inserted;
        }
    }

    private static int extract(SimpleEnergyHandler handler, int amount, int expected) {
        try (Transaction transaction = Transaction.openRoot()) {
            int extracted = handler.extract(amount, transaction);
            assertEquals(expected, extracted);
            transaction.commit();
            return extracted;
        }
    }
}
