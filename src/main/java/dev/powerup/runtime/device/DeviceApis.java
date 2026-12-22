package dev.powerup.runtime.device;

import java.util.List;

public final class DeviceApis {
    private DeviceApis() {
    }

    public static List<DeviceOperationDefinition> operations() {
        return List.of(
                op("powerup.system", "info", Capability.SYSTEM, List.of(), DeviceValueType.DICT, 1, false, true),
                op("powerup.system", "capabilities", Capability.SYSTEM, List.of(), DeviceValueType.LIST, 1, false, true),
                op("powerup.system", "program", Capability.SYSTEM, List.of(), DeviceValueType.STRING, 1, false, true),
                op("powerup.system", "diagnostics", Capability.SYSTEM, List.of(), DeviceValueType.STRING, 1, false, true),
                op("powerup.time", "logicalTime", Capability.TIME, List.of(), DeviceValueType.INT, 1, false, true),
                op("powerup.time", "wait", Capability.TIME, List.of(DeviceValueType.INT), DeviceValueType.INT, 0, true, true),
                op("powerup.time", "ticksToMillis", Capability.TIME, List.of(DeviceValueType.INT), DeviceValueType.INT, 1, false, true),
                op("powerup.energy", "state", Capability.ENERGY, List.of(), DeviceValueType.LIST, 1, false, true),
                op("powerup.energy", "extract", Capability.ENERGY, List.of(DeviceValueType.INT), DeviceValueType.INT, 2, false, false),
                op("powerup.energy", "insert", Capability.ENERGY, List.of(DeviceValueType.INT), DeviceValueType.INT, 2, false, false),
                op("powerup.energy", "transfer", Capability.ENERGY, List.of(DeviceValueType.STRING, DeviceValueType.INT), DeviceValueType.INT, 2, false, false),
                op("powerup.machine", "state", Capability.MACHINE, List.of(), DeviceValueType.STRING, 1, false, true),
                op("powerup.machine", "start", Capability.MACHINE, List.of(), DeviceValueType.STRING, 2, false, false),
                op("powerup.machine", "stop", Capability.MACHINE, List.of(), DeviceValueType.STRING, 2, false, false),
                op("powerup.machine", "progress", Capability.MACHINE, List.of(), DeviceValueType.INT, 1, false, true),
                op("powerup.machine", "configure", Capability.MACHINE,
                        List.of(DeviceValueType.STRING, DeviceValueType.STRING), DeviceValueType.BOOL, 2, false, false),
                op("powerup.machine", "identity", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.DICT, 1, false, true),
                op("powerup.machine", "inputs", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.DICT, 1, false, true),
                op("powerup.machine", "outputs", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.DICT, 1, false, true),
                op("powerup.machine", "energy", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.LIST, 1, false, true),
                op("powerup.machine", "stateFor", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.STRING, 1, false, true),
                op("powerup.machine", "startFor", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.STRING, 2, false, false),
                op("powerup.machine", "stopFor", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.STRING, 2, false, false),
                op("powerup.machine", "progressFor", Capability.MACHINE, List.of(DeviceValueType.STRING), DeviceValueType.INT, 1, false, true),
                op("powerup.machine", "configureFor", Capability.MACHINE,
                        List.of(DeviceValueType.STRING, DeviceValueType.STRING, DeviceValueType.STRING), DeviceValueType.BOOL, 2, false, false),
                op("powerup.sensor", "read", Capability.SENSOR, List.of(), DeviceValueType.DICT, 1, false, true),
                op("powerup.robot", "move", Capability.ROBOT,
                        List.of(DeviceValueType.INT, DeviceValueType.INT, DeviceValueType.INT), DeviceValueType.LIST, 2, false, false),
                op("powerup.robot", "orientation", Capability.ROBOT, List.of(), DeviceValueType.STRING, 1, false, true),
                op("powerup.robot", "setOrientation", Capability.ROBOT, List.of(DeviceValueType.STRING), DeviceValueType.STRING, 2, false, false),
                op("powerup.robot", "inventory", Capability.ROBOT, List.of(), DeviceValueType.DICT, 1, false, true),
                op("powerup.robot", "addItem", Capability.ROBOT, List.of(DeviceValueType.STRING, DeviceValueType.INT), DeviceValueType.INT, 2, false, false),
                op("powerup.robot", "status", Capability.ROBOT, List.of(), DeviceValueType.DICT, 1, false, true),
                op("powerup.network", "send", Capability.NETWORK, List.of(DeviceValueType.STRING, DeviceValueType.ANY), DeviceValueType.INT, 2, false, false),
                op("powerup.network", "receive", Capability.NETWORK, List.of(), DeviceValueType.ANY, 1, false, true),
                op("powerup.network", "address", Capability.NETWORK, List.of(), DeviceValueType.STRING, 1, false, true),
                op("powerup.network", "scan", Capability.NETWORK, List.of(), DeviceValueType.LIST, 1, false, true),
                op("powerup.network", "pending", Capability.NETWORK, List.of(), DeviceValueType.INT, 1, false, true),
                op("powerup.network", "connected", Capability.NETWORK, List.of(), DeviceValueType.BOOL, 1, false, true),
                op("powerup.storage", "read", Capability.STORAGE, List.of(DeviceValueType.STRING), DeviceValueType.ANY, 3, false, true),
                op("powerup.storage", "write", Capability.STORAGE, List.of(DeviceValueType.STRING, DeviceValueType.ANY), DeviceValueType.BOOL, 3, false, false),
                op("powerup.storage", "delete", Capability.STORAGE, List.of(DeviceValueType.STRING), DeviceValueType.BOOL, 3, false, false),
                op("powerup.storage", "list", Capability.STORAGE, List.of(DeviceValueType.STRING), DeviceValueType.LIST, 3, false, true));
    }

    private static DeviceOperationDefinition op(String module, String function, Capability capability,
                                                List<DeviceValueType> parameters, DeviceValueType returnType,
                                                long cost, boolean blocking, boolean checkpointable) {
        return new DeviceOperationDefinition(module, function, capability, ApiVersion.V1_0, parameters, returnType,
                cost, blocking, checkpointable);
    }
}
