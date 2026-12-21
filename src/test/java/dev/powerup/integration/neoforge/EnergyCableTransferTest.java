package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.energy.EnergyConstants;
import java.util.List;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import org.junit.jupiter.api.Test;

class EnergyCableTransferTest {
    @Test
    void generatorCableAndBatteryChargeBeyondTenWithoutEnergyLoss() {
        SimpleEnergyHandler generator = new SimpleEnergyHandler(1_000, 0, 8, 0);
        SimpleEnergyHandler cable = cable();
        BatteryEnergyHandler battery = new BatteryEnergyHandler(0, () -> {
        });
        List<EnergyCableTransfer.Endpoint> adjacent = List.of(
                endpoint(generator, EnergyCableTransfer.Role.GENERATOR),
                endpoint(battery, EnergyCableTransfer.Role.BATTERY));
        long generated = 0;
        for (int tick = 0; tick < 200 && battery.getAmountAsLong() < 1_000; tick++) {
            int before = generator.getAmountAsInt();
            produce(generator);
            generated += generator.getAmountAsInt() - before;
            EnergyCableTransfer.tick(cable, adjacent);
            if (tick == 1) {
                assertTrue(battery.getAmountAsLong() > 10);
            }
        }
        assertEquals(1_000, battery.getAmountAsLong());
        assertEquals(generated, generator.getAmountAsLong() + cable.getAmountAsLong()
                + battery.getAmountAsLong());
        int before = generator.getAmountAsInt();
        produce(generator);
        generated += generator.getAmountAsInt() - before;
        EnergyCableTransfer.tick(cable, adjacent);
        assertEquals(1_000, battery.getAmountAsLong());
        assertEquals(generated, generator.getAmountAsLong() + cable.getAmountAsLong()
                + battery.getAmountAsLong());
    }

    @Test
    void batteryCableAndComputerTransferConservesEnergy() {
        BatteryEnergyHandler battery = new BatteryEnergyHandler(100, () -> {
        });
        SimpleEnergyHandler cable = cable();
        SimpleEnergyHandler computer = new SimpleEnergyHandler(1_000, 1_000, 0, 0);
        List<EnergyCableTransfer.Endpoint> adjacent = List.of(
                endpoint(battery, EnergyCableTransfer.Role.BATTERY),
                endpoint(computer, EnergyCableTransfer.Role.COMPUTER));
        for (int tick = 0; tick < 10; tick++) {
            EnergyCableTransfer.tick(cable, adjacent);
        }
        assertEquals(0, battery.getAmountAsLong());
        assertEquals(100, computer.getAmountAsLong());
        assertEquals(100, battery.getAmountAsLong() + cable.getAmountAsLong()
                + computer.getAmountAsLong());
    }

    @Test
    void multipleCablesConserveEnergyDuringRepeatedTransfers() {
        SimpleEnergyHandler generator = new SimpleEnergyHandler(1_000, 0, 8, 80);
        SimpleEnergyHandler firstCable = cable();
        SimpleEnergyHandler secondCable = cable();
        BatteryEnergyHandler battery = new BatteryEnergyHandler(0, () -> {
        });
        List<EnergyCableTransfer.Endpoint> firstAdjacent = List.of(
                endpoint(generator, EnergyCableTransfer.Role.GENERATOR),
                endpoint(secondCable, EnergyCableTransfer.Role.CABLE));
        List<EnergyCableTransfer.Endpoint> secondAdjacent = List.of(
                endpoint(firstCable, EnergyCableTransfer.Role.CABLE),
                endpoint(battery, EnergyCableTransfer.Role.BATTERY));
        for (int tick = 0; tick < 20; tick++) {
            EnergyCableTransfer.tick(firstCable, firstAdjacent);
            EnergyCableTransfer.tick(secondCable, secondAdjacent);
        }
        assertTrue(battery.getAmountAsLong() > 10);
        assertEquals(80, generator.getAmountAsLong() + firstCable.getAmountAsLong()
                + secondCable.getAmountAsLong() + battery.getAmountAsLong());
    }

    @Test
    void failedTransferRollsBackSimulationAndActualMutation() {
        SimpleEnergyHandler source = new SimpleEnergyHandler(100, 100, 100, 100);
        SimpleEnergyHandler full = new SimpleEnergyHandler(100, 100, 100, 100);
        assertEquals(0, EnergyHandlerUtil.move(source, full, 10, null));
        assertEquals(100, source.getAmountAsLong());
        assertEquals(100, full.getAmountAsLong());
    }

    private static SimpleEnergyHandler cable() {
        return new SimpleEnergyHandler((int) EnergyConstants.CABLE_BUFFER_CAPACITY,
                (int) EnergyConstants.CABLE_MAX_TRANSFER, (int) EnergyConstants.CABLE_MAX_TRANSFER, 0);
    }

    private static EnergyCableTransfer.Endpoint endpoint(EnergyHandler handler,
                                                          EnergyCableTransfer.Role role) {
        return new EnergyCableTransfer.Endpoint(handler, role);
    }

    private static void produce(SimpleEnergyHandler generator) {
        long space = generator.getCapacityAsLong() - generator.getAmountAsLong();
        if (space > 0) {
            generator.set(generator.getAmountAsInt()
                    + (int) Math.min(EnergyConstants.GENERATOR_PRODUCTION_RATE, space));
        }
    }
}
