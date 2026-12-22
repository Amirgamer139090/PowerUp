package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotHardwareDeviceAdapterTest {
    @Test
    void adapterExposesControlledIdentityHardwareAndEnergyOperations() {
        RobotHardware hardware = RobotHardware.create("robot-adapter-1", "basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"),
                RobotModuleRegistry.withDefaults(), 1_000);
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        DeviceCall statusCall = call(hardware, "status", List.of());
        DictValue status = (DictValue) adapter.robotStatus(statusCall).valueOrThrow();
        ValueRuntime values = statusCall.values();
        assertEquals("robot-adapter-1", ((dev.powerup.runtime.StringValue) status.get(values.string("id"))).value());
        assertEquals(1_000, ((IntValue) status.get(values.string("energy"))).value());
        assertEquals(DeviceState.AVAILABLE, adapter.metadata().state());

        DeviceOperationResult extracted = adapter.energyExtract(call(hardware, "energyExtract",
                List.of(values.integer(500))));
        assertTrue(extracted.isSuccess());
        assertEquals(500, ((IntValue) extracted.valueOrThrow()).value());
        assertEquals(500, hardware.energy().stored());
        assertEquals(DeviceOperationResult.Status.UNSUPPORTED, adapter.robotMove(call(hardware, "move", List.of()))
                .status());

        hardware.damage(1_000);
        assertEquals(DeviceState.UNAVAILABLE, adapter.metadata().state());
        assertFalse(hardware.isOperational());
    }

    private static DeviceCall call(RobotHardware hardware, String function, List<dev.powerup.runtime.Value> arguments) {
        return new DeviceCall(DeviceId.of(hardware.id()), ProgramId.of("program-adapter"), "powerup.robot", function,
                arguments, 0, new ValueRuntime());
    }
}
