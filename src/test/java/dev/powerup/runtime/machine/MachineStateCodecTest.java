package dev.powerup.runtime.machine;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.MachineState;
import dev.powerup.runtime.energy.EnergyStore;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MachineStateCodecTest {
    @Test
    void codecRoundTripIsDeterministicAndPreservesProcessingState() {
        ProgrammableMachine machine = ProgrammableMachine.create(DeviceId.of("codec-machine"), MachineKind.PROCESSOR,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
        machine.insertInput("minecraft:stone", 1);
        machine.start();
        machine.tick();
        byte[] encoded = MachineStateCodec.encode(machine.snapshot());
        MachineData decoded = MachineStateCodec.decode(encoded);
        assertEquals("codec-machine", decoded.id());
        assertEquals(MachineKind.PROCESSOR, decoded.kind());
        assertEquals(MachineState.PAUSED, decoded.state());
        assertEquals(25, decoded.lastProgress());
        assertEquals(1, decoded.operation().progress());
        assertArrayEquals(encoded, MachineStateCodec.encode(decoded));
    }

    @Test
    void codecRejectsCrcCorruptionTruncationAndTrailingBytes() {
        byte[] encoded = MachineStateCodec.encode(machine(MachineKind.SORTER).snapshot());
        byte[] corrupted = encoded.clone();
        corrupted[10] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> MachineStateCodec.decode(corrupted));
        assertThrows(IllegalArgumentException.class,
                () -> MachineStateCodec.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(IllegalArgumentException.class, () -> MachineStateCodec.decode(trailing));
        assertThrows(IllegalArgumentException.class, () -> MachineStateCodec.decode(new byte[4]));
    }

    @Test
    void operationRejectsDuplicateInputsAndOutputs() {
        List<MachineItem> duplicateInputs = List.of(MachineItem.of("minecraft:stone", 1),
                MachineItem.of("minecraft:stone", 1));
        assertThrows(IllegalArgumentException.class, () -> new MachineOperation("recipe", duplicateInputs,
                List.of(MachineItem.of("minecraft:cobblestone", 1)), 4, 2, 0));
        List<MachineItem> duplicateOutputs = List.of(MachineItem.of("minecraft:cobblestone", 1),
                MachineItem.of("minecraft:cobblestone", 1));
        assertThrows(IllegalArgumentException.class, () -> new MachineOperation("recipe",
                List.of(MachineItem.of("minecraft:stone", 1)), duplicateOutputs, 4, 2, 0));
    }

    @Test
    void dataValidationRejectsInvalidEnergyAndProgress() {
        MachineInventory inventory = new MachineInventory(8, 64);
        assertThrows(IllegalArgumentException.class, () -> new MachineData("machine", MachineKind.PROCESSOR,
                MachineState.IDLE, -1, 100, 10, 10, inventory, inventory, List.of(), "recipe", 1, Map.of(),
                "hold", null, 0, "ready"));
        assertThrows(IllegalArgumentException.class, () -> new MachineData("machine", MachineKind.PROCESSOR,
                MachineState.IDLE, 0, 100, 10, 10, inventory, inventory, List.of(), "recipe", 1, Map.of(),
                "hold", null, 101, "ready"));
    }

    @Test
    void codecRejectsOversizedState() {
        ProgrammableMachine machine = machine(MachineKind.SORTER);
        MachineData data = machine.snapshot();
        java.util.TreeMap<String, String> rules = new java.util.TreeMap<>();
        for (int index = 0; index < MachineLimits.MAX_CONFIG_ENTRIES; index++) {
            rules.put("minecraft:" + index + "_" + "a".repeat(190), "b".repeat(200));
        }
        MachineData oversized = new MachineData(data.id(), data.kind(), data.state(), data.energyStored(),
                data.energyCapacity(), data.maxEnergyInput(), data.maxEnergyOutput(), data.input(), data.output(),
                data.destinations(), data.selectedRecipe(), data.speed(), rules, data.defaultDestination(),
                data.operation(), data.lastProgress(), data.diagnostic());
        assertThrows(IllegalArgumentException.class, () -> MachineStateCodec.encode(oversized));
    }

    private static ProgrammableMachine machine(MachineKind kind) {
        return ProgrammableMachine.create(DeviceId.of("codec-" + kind.id()), kind,
                new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 100)));
    }
}
