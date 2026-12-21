package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Simulates the M22 energy flow: generator -> cable -> battery -> computer
 * using the platform-independent EnergyStore model.
 */
class EnergyFlowSimulationTest {

    @Test
    void generatorToCableToBatteryToComputer() {
        // Generator: 1000 capacity, produces 8/t while burning
        EnergyStore generator = new EnergyStore(
                EnergyConstants.GENERATOR_CAPACITY,
                EnergyConstants.GENERATOR_CAPACITY, // internal insert allowed
                EnergyConstants.GENERATOR_MAX_OUTPUT,
                0);
        // Cable: 100 buffer, 10/t transfer
        EnergyStore cable = new EnergyStore(
                EnergyConstants.CABLE_BUFFER_CAPACITY,
                EnergyConstants.CABLE_MAX_TRANSFER,
                EnergyConstants.CABLE_MAX_TRANSFER,
                0);
        // Battery: 10000 capacity, 100/t in/out
        EnergyStore battery = new EnergyStore(
                EnergyConstants.BATTERY_CAPACITY,
                EnergyConstants.BATTERY_MAX_INPUT,
                EnergyConstants.BATTERY_MAX_OUTPUT,
                0);
        // Computer: 10000 capacity, 1000/t transfer
        EnergyStore computer = new EnergyStore(
                EnergyConstants.COMPUTER_DEFAULT_CAPACITY,
                EnergyConstants.COMPUTER_DEFAULT_MAX_TRANSFER,
                0, // computer only consumes
                0);

        long totalEnergyBefore = generator.getStored() + cable.getStored()
                + battery.getStored() + computer.getStored();

        // Simulate 100 ticks of generation (generator burning coal)
        for (int tick = 0; tick < 100; tick++) {
            // Generator produces energy
            if (generator.getStored() < EnergyConstants.GENERATOR_CAPACITY) {
                generator.insert(EnergyConstants.GENERATOR_PRODUCTION_RATE);
            }
            // Cable extracts from generator
            long fromGen = generator.extract(EnergyConstants.CABLE_MAX_TRANSFER);
            cable.insert(fromGen);
            // Cable extracts from itself and inserts into battery
            long fromCable = cable.extract(EnergyConstants.CABLE_MAX_TRANSFER);
            battery.insert(fromCable);
            // Battery supplies computer
            long fromBattery = battery.extract(EnergyConstants.BATTERY_MAX_OUTPUT);
            computer.insert(fromBattery);
        }

        // Verify energy was generated
        assertTrue(generator.getStored() + cable.getStored() + battery.getStored()
                + computer.getStored() > totalEnergyBefore,
                "Energy should have been generated from fuel");

        // Verify energy reached the computer
        assertTrue(computer.getStored() > 0, "Computer should have received energy");

        // Verify energy conservation (generated energy = 100 ticks * 8/t = 800)
        long totalAfter = generator.getStored() + cable.getStored()
                + battery.getStored() + computer.getStored();
        assertEquals(totalEnergyBefore + 800, totalAfter,
                "Total energy should equal initial + generated (100 ticks * 8/t)");
    }

    @Test
    void cableTransferRespectsRateLimits() {
        EnergyStore generator = new EnergyStore(1_000, 1_000, EnergyConstants.GENERATOR_MAX_OUTPUT, 800);
        EnergyStore cable = new EnergyStore(100, 10, 10, 0);

        // Generator can only output 8/t (its max output limit)
        long extracted = generator.extract(10);
        assertEquals(EnergyConstants.GENERATOR_MAX_OUTPUT, extracted);
        long inserted = cable.insert(extracted);
        assertEquals(EnergyConstants.GENERATOR_MAX_OUTPUT, inserted);
        assertEquals(EnergyConstants.GENERATOR_MAX_OUTPUT, cable.getStored());

        // Cable can only output 10/t (its max transfer)
        long output = cable.extract(10);
        assertEquals(EnergyConstants.GENERATOR_MAX_OUTPUT, output);
        assertEquals(0, cable.getStored());
    }

    @Test
    void batteryFullStopsAcceptance() {
        EnergyStore battery = new EnergyStore(
                EnergyConstants.BATTERY_CAPACITY,
                EnergyConstants.BATTERY_MAX_INPUT,
                EnergyConstants.BATTERY_MAX_OUTPUT,
                EnergyConstants.BATTERY_CAPACITY - 50);

        // Battery can only accept up to its remaining capacity
        long inserted = battery.insert(100);
        assertEquals(50, inserted, "Battery should only accept up to remaining capacity");
        assertTrue(battery.isFull());

        // Once full, no more inserts
        assertEquals(0, battery.insert(100));
    }

    @Test
    void computerEmptyCannotRun() {
        EnergyStore computer = new EnergyStore(
                EnergyConstants.COMPUTER_DEFAULT_CAPACITY,
                EnergyConstants.COMPUTER_DEFAULT_MAX_TRANSFER,
                0,
                0);

        assertTrue(computer.isEmpty(), "Computer starts empty");
        assertEquals(0, computer.extract(100), "Empty computer cannot provide energy");

        // After inserting energy, computer can consume it
        computer.insert(500);
        assertEquals(500, computer.getStored());
        // Computer "consumes" energy by extracting it for its own use
        // (in the real system, the computer extracts energy to power its VM)
    }
}
