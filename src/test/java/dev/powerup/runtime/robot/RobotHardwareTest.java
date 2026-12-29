package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.Capability;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotHardwareTest {
    private final RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();

    @Test
    void hardwareCreatesStableIdentityCapabilitiesAndEnergy() {
        RobotHardware hardware = RobotHardware.create("robot-test-1", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), registry, 1_800);
        assertEquals("robot-test-1", hardware.id());
        assertEquals(100, hardware.durability());
        assertEquals(100, hardware.maxDurability());
        assertEquals(2_000, hardware.energy().capacity());
        assertTrue(hardware.capabilities().contains(Capability.ROBOT));
        assertTrue(hardware.capabilities().contains(Capability.ENERGY));
        assertTrue(hardware.isOperational());
        assertEquals(100, hardware.energy().insert(100));
        assertEquals(1_900, hardware.energy().stored());
        assertEquals(500, hardware.energy().extract(500));
        assertEquals(1_400, hardware.energy().stored());
        hardware.damage(1_000);
        assertEquals(0, hardware.durability());
        assertFalse(hardware.isOperational());
    }

    @Test
    void snapshotCodecRoundTripsAndRejectsCorruption() {
        RobotHardware hardware = RobotHardware.create("robot-test-2", "advanced_chassis",
                List.of("advanced_processor", "advanced_battery", "advanced_motor", "generic_tool_module"), registry,
                500);
        RobotHardwareSnapshot snapshot = hardware.snapshot();
        byte[] encoded = RobotHardwareSnapshotCodec.encode(snapshot);
        assertEquals(snapshot, RobotHardwareSnapshotCodec.decode(encoded));
        assertEquals(snapshot, RobotHardwareSnapshotCodec.decodeBase64(RobotHardwareSnapshotCodec.encodeBase64(snapshot)));
        byte[] corrupted = encoded.clone();
        corrupted[8] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> RobotHardwareSnapshotCodec.decode(corrupted));
        assertThrows(IllegalArgumentException.class,
                () -> RobotHardwareSnapshotCodec.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(IllegalArgumentException.class, () -> RobotHardwareSnapshotCodec.decode(trailing));
    }

    @Test
    void restoreRevalidatesModulesAndDerivedHardwareValues() {
        RobotHardwareSnapshot snapshot = RobotHardware.create("robot-test-3", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), registry, 100).snapshot();
        RobotHardware restored = RobotHardware.restore(snapshot, registry);
        assertEquals(snapshot, restored.snapshot());
        RobotHardwareSnapshot incompatible = new RobotHardwareSnapshot(snapshot.id(), snapshot.chassisId(),
                List.of("advanced_processor", "basic_battery", "basic_motor"), snapshot.energyStored(),
                snapshot.energyCapacity(), snapshot.maxEnergyInput(), snapshot.maxEnergyOutput(), snapshot.durability(),
                snapshot.maxDurability(), snapshot.hardwareVersion());
        assertThrows(IllegalArgumentException.class, () -> RobotHardware.restore(incompatible, registry));
        RobotHardwareSnapshot wrongEnergy = new RobotHardwareSnapshot(snapshot.id(), snapshot.chassisId(),
                snapshot.moduleIds(), snapshot.energyStored(), snapshot.energyCapacity() - 1,
                snapshot.maxEnergyInput(), snapshot.maxEnergyOutput(), snapshot.durability(), snapshot.maxDurability(),
                snapshot.hardwareVersion());
        assertThrows(IllegalArgumentException.class, () -> RobotHardware.restore(wrongEnergy, registry));
    }

    @Test
    void deploymentRegistryPreventsDuplicatesAndPreservesIdentityAcrossLifecycle() {
        RobotDeploymentRegistry deployments = new RobotDeploymentRegistry();
        RobotHardwareSnapshot snapshot = RobotHardware.create("robot-test-4", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), registry).snapshot();
        assertTrue(deployments.reserve(snapshot).reserved());
        assertEquals("DUPLICATE_ROBOT", deployments.reserve(snapshot).code());
        assertTrue(deployments.loaded(snapshot.id()));
        deployments.unloaded(snapshot.id());
        assertTrue(deployments.pickup(snapshot.id()).isEmpty());
        assertTrue(deployments.loaded(snapshot.id()));
        assertEquals(snapshot, deployments.pickup(snapshot.id()).orElseThrow());
        assertTrue(deployments.pickup(snapshot.id()).isEmpty());
        assertTrue(deployments.reserve(snapshot).reserved());
        deployments.rollbackReservation(snapshot.id());
        assertTrue(deployments.reserve(snapshot).reserved());
    }
}
