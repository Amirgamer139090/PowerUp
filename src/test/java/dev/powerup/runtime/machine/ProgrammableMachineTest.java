package dev.powerup.runtime.machine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.MachineState;
import dev.powerup.runtime.energy.EnergyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class ProgrammableMachineTest {
    @Test
    void processorReservesInputsAndProducesDeterministicOutputs() {
        ProgrammableMachine machine = machine("processor-1", MachineKind.PROCESSOR, 100);
        assertEquals(2, machine.insertInput("minecraft:stone", 2));
        assertTrue(machine.start().success());
        assertEquals(MachineState.RUNNING, machine.state());
        assertEquals(1, machine.input().get("minecraft:stone"));
        assertEquals(0, machine.output().get("minecraft:cobblestone"));
        tick(machine, 4);
        assertEquals(MachineState.IDLE, machine.state());
        assertEquals(1, machine.output().get("minecraft:cobblestone"));
        assertEquals(1, machine.input().get("minecraft:stone"));
        assertEquals(92, machine.energy().stored());
        assertTrue(machine.start().success());
        tick(machine, 4);
        assertEquals(2, machine.output().get("minecraft:cobblestone"));
        assertEquals(0, machine.input().get("minecraft:stone"));
    }

    @Test
    void invalidStartAndFullOutputPreserveInputsAndEnergy() {
        ProgrammableMachine machine = machine("processor-2", MachineKind.PROCESSOR, 100);
        assertEquals("INPUT_MISSING", machine.start().code());
        assertEquals(100, machine.energy().stored());
        assertEquals(1, machine.insertInput("minecraft:stone", 1));
        assertEquals(64, machine.output().insert("minecraft:cobblestone", 64));
        MachineResult result = machine.start();
        assertEquals("OUTPUT_FULL", result.code());
        assertEquals(MachineState.IDLE, machine.state());
        assertEquals(1, machine.input().get("minecraft:stone"));
        assertEquals(100, machine.energy().stored());
        assertEquals(64, machine.output().get("minecraft:cobblestone"));
    }

    @Test
    void energyPauseRetainsReservationAndResumeCompletes() {
        ProgrammableMachine machine = machine("processor-3", MachineKind.PROCESSOR, 2);
        machine.insertInput("minecraft:stone", 1);
        assertTrue(machine.start().success());
        tick(machine, 1);
        assertEquals(MachineState.PAUSED, machine.state());
        assertEquals(0, machine.energy().stored());
        assertEquals(0, machine.input().get("minecraft:stone"));
        assertEquals(25, machine.progressPercent());
        assertEquals(100, machine.energy().insert(100));
        assertTrue(machine.start().success());
        tick(machine, 3);
        assertEquals(MachineState.IDLE, machine.state());
        assertEquals(1, machine.output().get("minecraft:cobblestone"));
        assertEquals(100, machine.progressPercent());
    }

    @Test
    void stopRefundsReservedInputsWithoutCreatingOutputs() {
        ProgrammableMachine machine = machine("processor-4", MachineKind.PROCESSOR, 100);
        machine.insertInput("minecraft:stone", 1);
        assertTrue(machine.start().success());
        tick(machine, 1);
        assertTrue(machine.stop().success());
        assertEquals(MachineState.STOPPED, machine.state());
        assertEquals(1, machine.input().get("minecraft:stone"));
        assertEquals(0, machine.output().get("minecraft:cobblestone"));
        assertNull(machine.operation());
    }

    @Test
    void fabricatorRequiresAllMaterialsAndCompletesAtomically() {
        ProgrammableMachine machine = machine("fabricator-1", MachineKind.FABRICATOR, 100);
        assertTrue(machine.configure("recipe", "fabricate_torch").success());
        machine.insertInput("minecraft:coal", 1);
        assertEquals("INPUT_MISSING", machine.start().code());
        machine.insertInput("minecraft:stick", 1);
        assertTrue(machine.start().success());
        tick(machine, 4);
        assertEquals(0, machine.output().get("minecraft:torch"));
        tick(machine, 1);
        assertEquals(4, machine.output().get("minecraft:torch"));
        assertEquals(0, machine.input().get("minecraft:coal"));
        assertEquals(0, machine.input().get("minecraft:stick"));
        assertEquals(90, machine.energy().stored());
    }

    @Test
    void speedConfigurationIsBoundedAndChangesProcessingRate() {
        ProgrammableMachine machine = machine("processor-5", MachineKind.PROCESSOR, 100);
        assertTrue(machine.configure("speed", "4").success());
        assertEquals("CONFIG_INVALID", machine.configure("speed", "0").code());
        assertEquals("CONFIG_INVALID", machine.configure("speed", "5").code());
        assertEquals("CONFIG_INVALID", machine.configure("recipe", "missing").code());
        machine.insertInput("minecraft:stone", 1);
        assertTrue(machine.start().success());
        tick(machine, 1);
        assertEquals(1, machine.output().get("minecraft:cobblestone"));
        assertEquals(92, machine.energy().stored());
    }

    @Test
    void sorterRoutesFiltersAndHoldWithoutLoss() {
        ProgrammableMachine machine = machine("sorter-1", MachineKind.SORTER, 100);
        assertTrue(machine.configure("route", "minecraft:stone=output-1").success());
        assertTrue(machine.configure("route", "minecraft:coal=hold").success());
        machine.insertInput("minecraft:stone", 3);
        machine.insertInput("minecraft:coal", 2);
        assertTrue(machine.start().success());
        tick(machine, 1);
        assertEquals(2, machine.input().get("minecraft:coal"));
        assertEquals(0, machine.input().get("minecraft:stone"));
        assertEquals(3, machine.destinations().get(1).get("minecraft:stone"));
        assertEquals(0, machine.destinations().get(0).get("minecraft:stone"));
        assertEquals(97, machine.energy().stored());
        assertEquals("CONFIG_INVALID", machine.configure("route", "minecraft:stone=output-9").code());
    }

    @Test
    void fullSorterDestinationPausesWithoutLossOrEnergyUse() {
        ProgrammableMachine machine = machine("sorter-2", MachineKind.SORTER, 100);
        machine.insertInput("minecraft:stone", 1);
        machine.destinations().get(0).insert("minecraft:stone", 64);
        assertTrue(machine.start().success());
        tick(machine, 1);
        assertEquals(MachineState.PAUSED, machine.state());
        assertEquals(1, machine.input().get("minecraft:stone"));
        assertEquals(64, machine.destinations().get(0).get("minecraft:stone"));
        assertEquals(100, machine.energy().stored());
    }

    @Test
    void snapshotRestoreRecoversPausedOperationAndConservesItems() {
        ProgrammableMachine machine = machine("processor-6", MachineKind.PROCESSOR, 100);
        machine.insertInput("minecraft:stone", 1);
        assertTrue(machine.start().success());
        tick(machine, 1);
        byte[] encoded = MachineStateCodec.encode(machine.snapshot());
        MachineData data = MachineStateCodec.decode(encoded);
        assertEquals(MachineState.PAUSED, data.state());
        ProgrammableMachine restored = ProgrammableMachine.restore(data, MachineRecipeRegistry.withVanillaRecipes());
        assertEquals(MachineState.PAUSED, restored.state());
        assertEquals(25, restored.progressPercent());
        assertTrue(restored.start().success());
        tick(restored, 3);
        assertEquals(1, restored.output().get("minecraft:cobblestone"));
        assertEquals(0, restored.input().get("minecraft:stone"));
        assertEquals(92, restored.energy().stored());
    }

    @Test
    void machinesHaveIndependentIdentityConfigurationAndState() {
        ProgrammableMachine first = machine("machine-a", MachineKind.PROCESSOR, 100);
        ProgrammableMachine second = machine("machine-b", MachineKind.PROCESSOR, 100);
        assertNotEquals(first.id(), second.id());
        assertTrue(first.configure("speed", "4").success());
        assertEquals(1, second.speed());
        first.insertInput("minecraft:stone", 1);
        second.insertInput("minecraft:iron_ingot", 1);
        assertTrue(first.start().success());
        tick(first, 4);
        assertEquals(1, first.output().get("minecraft:cobblestone"));
        assertEquals(0, second.output().get("minecraft:iron_nugget"));
        assertEquals(1, second.input().get("minecraft:iron_ingot"));
    }

    @Test
    void inventoryLimitsRejectOverflowAndInvalidItemIdentifiers() {
        MachineInventory inventory = new MachineInventory(2, 64);
        assertEquals(64, inventory.insert("minecraft:stone", 100));
        assertEquals(0, inventory.insert("minecraft:stone", 1));
        assertEquals(64, inventory.insert("minecraft:dirt", 64));
        assertEquals(0, inventory.insert("minecraft:coal", 1));
        assertThrows(IllegalArgumentException.class, () -> inventory.insert("../escape", 1));
        assertThrows(IllegalArgumentException.class, () -> new MachineItem("bad id", 1));
    }

    @Test
    void constructorDefensivelyCopiesInventories() {
        MachineInventory input = new MachineInventory(8, 64);
        MachineInventory output = new MachineInventory(8, 64);
        ProgrammableMachine machine = new ProgrammableMachine(DeviceId.of("defensive-machine"), MachineKind.PROCESSOR,
                input, output, List.of(), new EnergyStoreMachineEnergy(new EnergyStore(100, 10, 10, 100)),
                MachineRecipeRegistry.withVanillaRecipes());
        input.insert("minecraft:stone", 1);
        output.insert("minecraft:dirt", 1);
        assertEquals(0, machine.input().get("minecraft:stone"));
        assertEquals(0, machine.output().get("minecraft:dirt"));
    }

    @Test
    void multipleMachinesCanProcessConcurrently() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                String id = "concurrent-" + index;
                futures.add(executor.submit(() -> {
                    ProgrammableMachine machine = machine(id, MachineKind.PROCESSOR, 100);
                    machine.insertInput("minecraft:stone", 1);
                    assertTrue(machine.start().success());
                    tick(machine, 4);
                    assertEquals(1, machine.output().get("minecraft:cobblestone"));
                    assertEquals(0, machine.input().get("minecraft:stone"));
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static ProgrammableMachine machine(String id, MachineKind kind, long energy) {
        return ProgrammableMachine.create(DeviceId.of(id), kind,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, energy)));
    }

    private static void tick(ProgrammableMachine machine, int count) {
        for (int index = 0; index < count; index++) {
            machine.tick();
        }
    }
}
