package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.computer.ComputerHardwareProfile;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.Test;

class ComputerEnergyHandlerTest {
    @Test
    void transactionsRespectCapacityTransferLimitsAndZeroEnergy() {
        ComputerHardwareProfile profile = new ComputerHardwareProfile(100, 1_000, 1_000, 1, 1, 10,
                100, 10, Set.of(Capability.ENERGY));
        AtomicInteger changes = new AtomicInteger();
        ComputerEnergyHandler energy = new ComputerEnergyHandler(profile, 40, changes::incrementAndGet);
        try (Transaction transaction = Transaction.openRoot()) {
            assertEquals(10, energy.insert(20, transaction));
            transaction.commit();
        }
        assertEquals(50, energy.getAmountAsLong());
        assertTrue(changes.get() > 0);
        energy.set(95);
        try (Transaction transaction = Transaction.openRoot()) {
            assertEquals(5, energy.insert(10, transaction));
            transaction.commit();
        }
        assertEquals(100, energy.getAmountAsLong());
        try (Transaction transaction = Transaction.openRoot()) {
            assertEquals(0, energy.insert(1, transaction));
            transaction.commit();
        }
        energy.set(0);
        try (Transaction transaction = Transaction.openRoot()) {
            assertEquals(0, energy.extract(1, transaction));
            transaction.commit();
        }
        assertEquals(0, energy.getAmountAsLong());
        assertThrows(IllegalArgumentException.class, () -> energy.extract(-1, null));
        assertThrows(IllegalArgumentException.class, () -> new ComputerEnergyHandler(profile, 101, () -> {
        }));
    }
}
