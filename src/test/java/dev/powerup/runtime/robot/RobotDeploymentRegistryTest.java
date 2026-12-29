package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RobotDeploymentRegistryTest {
    private final RobotModuleRegistry modules = RobotModuleRegistry.withDefaults();

    @Test
    void persistentSnapshotsRestoreAsUnloadedAndPreventDuplicateDeployment() {
        RobotHardwareSnapshot snapshot = snapshot("robot-persistent-1");
        RobotDeploymentRegistry original = new RobotDeploymentRegistry();
        assertTrue(original.reserve(snapshot).reserved());
        assertTrue(original.loaded(snapshot.id()));
        original.unloaded(snapshot.id());
        assertEquals(List.of(snapshot), original.persistentSnapshots());

        RobotDeploymentRegistry restored = new RobotDeploymentRegistry();
        assertTrue(restored.restorePersistent(original.persistentSnapshots()));
        assertFalse(restored.pickup(snapshot.id()).isPresent());
        assertEquals("DUPLICATE_ROBOT", restored.reserve(snapshot).code());
        assertTrue(restored.loaded(snapshot.id()));
        assertEquals(snapshot, restored.pickup(snapshot.id()).orElseThrow());
        assertTrue(restored.reserve(snapshot).reserved());
    }

    @Test
    void corruptPersistentIndexFailsClosed() {
        RobotDeploymentRegistry registry = new RobotDeploymentRegistry();
        registry.invalidatePersistent();
        assertFalse(registry.isPersistentValid());
        assertEquals("REGISTRY_INVALID", registry.reserve(snapshot("robot-persistent-2")).code());
        assertFalse(registry.registerExisting(snapshot("robot-persistent-2")));
        assertFalse(registry.restorePersistent(List.of(snapshot("robot-persistent-2"),
                snapshot("robot-persistent-2"))));
        assertFalse(registry.isPersistentValid());
    }

    @Test
    void loadedDuplicatesAreRejectedAndUnloadedSnapshotsRefresh() {
        RobotHardwareSnapshot original = snapshot("robot-persistent-3");
        RobotDeploymentRegistry registry = new RobotDeploymentRegistry();
        assertTrue(registry.reserve(original).reserved());
        assertTrue(registry.loaded(original.id()));
        assertFalse(registry.registerExisting(original));
        registry.unloaded(original.id());
        RobotHardwareSnapshot changed = new RobotHardwareSnapshot(original.id(), original.chassisId(), original.moduleIds(),
                original.energyStored() + 1, original.energyCapacity(), original.maxEnergyInput(), original.maxEnergyOutput(),
                original.durability(), original.maxDurability(), original.hardwareVersion());
        assertTrue(registry.registerExisting(changed));
        assertEquals(changed, registry.get(original.id()).orElseThrow());
        assertEquals(changed, registry.remove(original.id()).orElseThrow());
        assertTrue(registry.get(original.id()).isEmpty());
    }

    private RobotHardwareSnapshot snapshot(String id) {
        return RobotHardware.create(id, "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), modules).snapshot();
    }
}
