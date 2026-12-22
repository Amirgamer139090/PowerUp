package dev.powerup.runtime.robot;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.EnergyDeviceAdapter;
import dev.powerup.runtime.device.RobotDeviceAdapter;
import java.util.Objects;
import java.util.Set;

public final class RobotHardwareDeviceAdapter implements RobotDeviceAdapter, EnergyDeviceAdapter {
    private final RobotHardware hardware;
    private final DeviceMetadata metadata;
    private final Runnable changeListener;

    public RobotHardwareDeviceAdapter(RobotHardware hardware) {
        this(hardware, () -> {
        });
    }

    public RobotHardwareDeviceAdapter(RobotHardware hardware, Runnable changeListener) {
        this.hardware = Objects.requireNonNull(hardware, "hardware");
        this.changeListener = Objects.requireNonNull(changeListener, "changeListener");
        this.metadata = new DeviceMetadata(dev.powerup.runtime.device.DeviceId.of(hardware.id()), "powerup.robot",
                "Power Up! Robot", hardware.capabilities(),
                hardware.isOperational() ? DeviceState.AVAILABLE : DeviceState.UNAVAILABLE,
                DeviceResourceProfile.defaults(), ApiVersion.V1_0);
    }

    @Override
    public DeviceMetadata metadata() {
        return metadata.withState(hardware.isOperational() ? DeviceState.AVAILABLE : DeviceState.UNAVAILABLE);
    }

    @Override
    public DeviceOperationResult robotStatus(DeviceCall call) {
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(hardware.id()));
        put(call, result, "chassis", call.values().string(hardware.chassisId()));
        ListValue modules = call.values().list();
        for (String moduleId : hardware.moduleIds()) {
            modules.add(call.values().string(moduleId));
        }
        put(call, result, "modules", modules);
        put(call, result, "hardwareVersion", call.values().integer(hardware.hardwareVersion()));
        put(call, result, "energy", call.values().integer(hardware.energy().stored()));
        put(call, result, "energyCapacity", call.values().integer(hardware.energy().capacity()));
        put(call, result, "durability", call.values().integer(hardware.durability()));
        put(call, result, "maxDurability", call.values().integer(hardware.maxDurability()));
        put(call, result, "operational", call.values().bool(hardware.isOperational()));
        ListValue capabilities = call.values().list();
        for (Capability capability : hardware.capabilities()) {
            capabilities.add(call.values().string(capability.id()));
        }
        put(call, result, "capabilities", capabilities);
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotInventory(DeviceCall call) {
        DictValue result = call.values().dictionary();
        put(call, result, "chassis", call.values().string(hardware.chassisId()));
        for (String moduleId : hardware.moduleIds()) {
            RobotModuleDefinition module = hardware.registry().findModule(moduleId).orElseThrow();
            put(call, result, module.category().id(), call.values().string(module.id()));
        }
        ListValue tools = call.values().list();
        for (String moduleId : hardware.moduleIds()) {
            RobotModuleDefinition module = hardware.registry().findModule(moduleId).orElseThrow();
            if (module.category() == RobotModuleCategory.TOOL) {
                tools.add(call.values().string(module.id()));
            }
        }
        put(call, result, "tools", tools);
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotOrientation(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string("NONE"));
    }

    @Override
    public DeviceOperationResult energyState(DeviceCall call) {
        if (!hardware.capabilities().contains(Capability.ENERGY)) {
            return DeviceOperationResult.unsupported();
        }
        return DeviceOperationResult.success(energyList(call));
    }

    @Override
    public DeviceOperationResult energyExtract(DeviceCall call) {
        if (!hardware.capabilities().contains(Capability.ENERGY)) {
            return DeviceOperationResult.unsupported();
        }
        long amount = intArgument(call, 0);
        if (amount < 0 || amount > Integer.MAX_VALUE || amount > hardware.energy().maxOutput()) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy amount is outside the transfer limit");
        }
        long extracted = hardware.energy().extract(amount);
        changeListener.run();
        return DeviceOperationResult.success(call.values().integer(extracted));
    }

    @Override
    public DeviceOperationResult energyInsert(DeviceCall call) {
        if (!hardware.capabilities().contains(Capability.ENERGY)) {
            return DeviceOperationResult.unsupported();
        }
        long amount = intArgument(call, 0);
        if (amount < 0 || amount > Integer.MAX_VALUE || amount > hardware.energy().maxInput()) {
            return invalid("DEVICE_ENERGY_LIMIT", "Energy amount is outside the transfer limit");
        }
        long inserted = hardware.energy().insert(amount);
        changeListener.run();
        return DeviceOperationResult.success(call.values().integer(inserted));
    }

    private ListValue energyList(DeviceCall call) {
        ListValue result = call.values().list();
        result.add(call.values().integer(hardware.energy().stored()));
        result.add(call.values().integer(hardware.energy().capacity()));
        result.add(call.values().integer(hardware.energy().maxOutput()));
        return result;
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static long intArgument(DeviceCall call, int index) {
        return ((IntValue) call.arguments().get(index)).value();
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }
}
