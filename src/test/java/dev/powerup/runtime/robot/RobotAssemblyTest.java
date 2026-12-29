package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.energy.EnergyStore;
import dev.powerup.runtime.machine.EnergyStoreMachineEnergy;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotAssemblyTest {
    private final RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();

    @Test
    void assemblyValidatesComponentsAndRejectsInvalidChangesWithoutConsumption() {
        RobotAssembly assembly = assembly(1_000);
        assertTrue(assembly.insert("powerup:basic_chassis").success());
        assertTrue(assembly.insert("powerup:basic_processor").success());
        assertTrue(assembly.insert("powerup:basic_battery").success());
        assertTrue(assembly.insert("powerup:basic_motor").success());
        assertFalse(assembly.insert("powerup:unknown").success());
        assertFalse(assembly.insert("powerup:advanced_processor").success());
        assertEquals(4, assembly.components().size());
        assertTrue(assembly.start("robot-assembly-1").success());
    }

    @Test
    void missingConfigurationCannotStartAndCancellationReturnsEveryComponent() {
        RobotAssembly assembly = assembly(1_000);
        assertFalse(assembly.start("robot-assembly-2").success());
        assembly.insert("powerup:basic_chassis");
        assembly.insert("powerup:basic_processor");
        assembly.insert("powerup:basic_battery");
        assembly.insert("powerup:basic_motor");
        RobotAssemblyResult cancelled = assembly.cancel();
        assertTrue(cancelled.success());
        assertEquals(4, cancelled.components().size());
        assertTrue(assembly.components().isEmpty());
        assertEquals(RobotAssemblyState.CANCELLED, assembly.state());
    }

    @Test
    void assemblyCompletesOnceAndCompletionCanOnlyBeClaimedOnce() {
        RobotAssembly assembly = assembly(1_000);
        insertBasic(assembly);
        assertTrue(assembly.start("robot-assembly-3").success());
        for (int index = 0; index < RobotAssembly.DEFAULT_DURATION_TICKS; index++) {
            assembly.tick();
        }
        assertEquals(RobotAssemblyState.COMPLETE, assembly.state());
        RobotHardwareSnapshot completed = assembly.completedRobot().orElseThrow();
        assertEquals("robot-assembly-3", completed.id());
        assertEquals(completed, assembly.claimCompletedRobot().orElseThrow());
        assertTrue(assembly.claimCompletedRobot().isEmpty());
        assertTrue(assembly.components().isEmpty());
    }

    @Test
    void energyShortagePausesWithoutLosingProgressAndResumeUsesSameIdentity() {
        RobotAssembly assembly = new RobotAssembly(
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 10)), registry, 2, 10);
        insertBasic(assembly);
        assertTrue(assembly.start("robot-assembly-4").success());
        assembly.tick();
        assertEquals(1, assembly.progress());
        assembly.tick();
        assertEquals(RobotAssemblyState.PAUSED, assembly.state());
        assertEquals(1, assembly.progress());
        assertEquals(1_000, assembly.energy().insert(1_000));
        assertTrue(assembly.start("robot-assembly-4").success());
        assembly.tick();
        assembly.tick();
        assertEquals(RobotAssemblyState.COMPLETE, assembly.state());
        assertEquals("robot-assembly-4", assembly.completedRobot().orElseThrow().id());
    }

    @Test
    void assemblySnapshotRoundTripRestoresPausedAndCompletedStates() {
        RobotAssembly assembly = new RobotAssembly(
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)), registry, 2, 10);
        insertBasic(assembly);
        assembly.start("robot-assembly-5");
        assembly.tick();
        RobotAssemblySnapshot paused = assembly.snapshot();
        byte[] encoded = RobotAssemblySnapshotCodec.encode(paused);
        assertEquals(paused, RobotAssemblySnapshotCodec.decode(encoded));
        RobotAssembly restored = RobotAssembly.restore(RobotAssemblySnapshotCodec.decode(encoded), registry,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 90)));
        assertEquals(RobotAssemblyState.PAUSED, restored.state());
        assertEquals(1, restored.progress());
        restored.start("robot-assembly-5");
        restored.tick();
        RobotAssemblySnapshot complete = restored.snapshot();
        RobotAssembly completed = RobotAssembly.restore(complete, registry,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 80)));
        assertEquals(RobotAssemblyState.COMPLETE, completed.state());
        assertEquals("robot-assembly-5", completed.claimCompletedRobot().orElseThrow().id());
        byte[] corrupted = encoded.clone();
        corrupted[4] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> RobotAssemblySnapshotCodec.decode(corrupted));
        assertThrows(IllegalArgumentException.class,
                () -> RobotAssemblySnapshotCodec.decode(Arrays.copyOf(encoded, encoded.length - 1)));
    }

    private RobotAssembly assembly(long energy) {
        return new RobotAssembly(new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, energy)), registry);
    }

    private static void insertBasic(RobotAssembly assembly) {
        assertTrue(assembly.insert("powerup:basic_chassis").success());
        assertTrue(assembly.insert("powerup:basic_processor").success());
        assertTrue(assembly.insert("powerup:basic_battery").success());
        assertTrue(assembly.insert("powerup:basic_motor").success());
    }
}
