package dev.powerup.runtime.robot;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.EnergyDeviceAdapter;
import dev.powerup.runtime.device.NetworkDeviceAdapter;
import dev.powerup.runtime.device.RobotDeviceAdapter;
import dev.powerup.runtime.device.TimeDeviceAdapter;
import dev.powerup.runtime.device.SensorDeviceAdapter;
import dev.powerup.runtime.device.WirelessNetworkDeviceSupport;
import dev.powerup.runtime.network.NetworkAddress;
import dev.powerup.runtime.network.Transport;
import dev.powerup.runtime.network.WirelessNetworkService;
import dev.powerup.runtime.sensor.SensorBlockState;
import dev.powerup.runtime.sensor.SensorDeviceSupport;
import dev.powerup.runtime.sensor.SensorException;
import dev.powerup.runtime.sensor.SensorSupport;
import dev.powerup.runtime.sensor.SensorWorld;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class RobotHardwareDeviceAdapter implements RobotDeviceAdapter, EnergyDeviceAdapter, TimeDeviceAdapter,
        SensorDeviceAdapter, NetworkDeviceAdapter {
    private final RobotHardware hardware;
    private final DeviceMetadata metadata;
    private final Runnable changeListener;
    private final Map<Long, String> sensorScanCache = new HashMap<>();
    private RobotProgramController programController;
    private RobotMovementController movementController;
    private RobotBehaviorController behaviorController;
    private SensorWorld sensorWorld;
    private WirelessNetworkService wirelessService;

    public RobotHardwareDeviceAdapter(RobotHardware hardware) {
        this(hardware, () -> {
        });
    }

    public RobotHardwareDeviceAdapter(RobotHardware hardware, Runnable changeListener) {
        this.hardware = Objects.requireNonNull(hardware, "hardware");
        this.changeListener = Objects.requireNonNull(changeListener, "changeListener");
        this.metadata = new DeviceMetadata(dev.powerup.runtime.device.DeviceId.of(hardware.id()), "powerup.robot",
                "Power Up! Robot", deviceCapabilities(hardware),
                hardware.isOperational() ? DeviceState.AVAILABLE : DeviceState.UNAVAILABLE,
                DeviceResourceProfile.defaults(), ApiVersion.V1_0);
    }

    public void setProgramController(RobotProgramController programController) {
        this.programController = programController;
    }

    public void setMovementController(RobotMovementController movementController) {
        this.movementController = movementController;
    }

    public void setBehaviorController(RobotBehaviorController behaviorController) {
        this.behaviorController = behaviorController;
    }

    public void setSensorWorld(SensorWorld sensorWorld) {
        this.sensorWorld = sensorWorld;
        clearSensorCache();
    }

    public void setWirelessService(WirelessNetworkService wirelessService) {
        this.wirelessService = wirelessService;
    }

    public int wirelessTier() {
        int tier = 0;
        for (String moduleId : hardware.moduleIds()) {
            RobotModuleDefinition module = hardware.registry().findModule(moduleId).orElseThrow();
            if (module.category() == RobotModuleCategory.TOOL && module.capabilities().contains(Capability.NETWORK)) {
                tier = Math.max(tier, module.tier());
            }
        }
        return tier;
    }

    public void clearSensorCache() {
        sensorScanCache.clear();
    }

    public int sensorTier() {
        int tier = 0;
        for (String moduleId : hardware.moduleIds()) {
            RobotModuleDefinition module = hardware.registry().findModule(moduleId).orElseThrow();
            if (module.category() == RobotModuleCategory.TOOL && module.capabilities().contains(Capability.SENSOR)) {
                tier = Math.max(tier, module.tier());
            }
        }
        return tier;
    }

    @Override
    public DeviceOperationResult sensorAvailable(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.available(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorBlock(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.block(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorScan(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.scan(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier(), sensorScanCache);
    }

    @Override
    public DeviceOperationResult sensorEntities(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.entities(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorDistance(DeviceCall call) {
        return SensorDeviceSupport.distance(call);
    }

    @Override
    public DeviceOperationResult sensorEnergy(DeviceCall call) {
        if (!hardware.capabilities().contains(Capability.ENERGY)) {
            return DeviceOperationResult.unsupported();
        }
        return SensorDeviceSupport.energy(call, hardware.energy().stored(), hardware.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorEnvironment(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.environment(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorRead(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null || sensorTier() <= 0) {
            return invalid("SENSOR_UNAVAILABLE", "No sensor hardware is installed on this robot");
        }
        RobotMovementDirection direction = pose.direction();
        boolean hasEnergy = hardware.capabilities().contains(Capability.ENERGY);
        return SensorDeviceSupport.read(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier(), direction.dx(), 0, direction.dz(), hasEnergy ? hardware.energy().stored() : null,
                hasEnergy ? hardware.energy().capacity() : null);
    }

    @Override
    public DeviceOperationResult sensorRobotState(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null || sensorTier() <= 0) {
            return invalid("SENSOR_UNAVAILABLE", "No sensor hardware is installed on this robot");
        }
        ValueRuntime values = call.values();
        DictValue result = values.dictionary();
        put(call, result, "operational", values.bool(hardware.isOperational()));
        put(call, result, "direction", values.string(pose.direction().name()));
        ListValue position = values.list();
        position.add(values.integer(pose.x()));
        position.add(values.integer(pose.y()));
        position.add(values.integer(pose.z()));
        put(call, result, "position", position);
        ListValue capabilities = values.list();
        for (Capability capability : hardware.capabilities()) {
            capabilities.add(values.string(capability.id()));
        }
        put(call, result, "capabilities", capabilities);
        if (hardware.capabilities().contains(Capability.ENERGY)) {
            put(call, result, "energy",
                    SensorDeviceSupport.energyValue(values, hardware.energy().stored(), hardware.energy().capacity()));
        }
        put(call, result, "durability", values.integer(hardware.durability()));
        put(call, result, "maxDurability", values.integer(hardware.maxDurability()));
        boolean hasMotor = movementController.hasMotor();
        put(call, result, "movementAvailable", values.bool(hasMotor && !movementController.isStopped()));
        boolean obstacleAhead = false;
        try {
            SensorBlockState ahead = SensorSupport.block(sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                    pose.direction().dx(), 0, pose.direction().dz(),
                    SensorDeviceSupport.maxBlockOffset(sensorTier()));
            obstacleAhead = ahead.solid() && !ahead.replaceable();
        } catch (SensorException error) {
            obstacleAhead = true;
        }
        put(call, result, "obstacleAhead", values.bool(obstacleAhead));
        String program = programController == null || programController.assignment().isEmpty() ? ""
                : programController.assignment().orElseThrow().programId().value();
        put(call, result, "program", values.string(program));
        put(call, result, "programState", values.string(programController == null ? "UNASSIGNED"
                : programController.state().name()));
        put(call, result, "behaviorRunning", values.bool(behaviorController != null && behaviorController.isRunning()));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult sensorBlockId(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.blockId(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorBlockSolid(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.blockSolid(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorEntityCount(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.entityCount(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorEnergyPercent(DeviceCall call) {
        if (!hardware.capabilities().contains(Capability.ENERGY)) {
            return DeviceOperationResult.unsupported();
        }
        return SensorDeviceSupport.energyPercent(call, hardware.energy().stored(), hardware.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorEnergyLow(DeviceCall call) {
        if (!hardware.capabilities().contains(Capability.ENERGY)) {
            return DeviceOperationResult.unsupported();
        }
        return SensorDeviceSupport.energyLow(call, hardware.energy().stored(), hardware.energy().capacity());
    }

    @Override
    public DeviceOperationResult sensorIsDay(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.isDay(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public DeviceOperationResult sensorIsRaining(DeviceCall call) {
        RobotMovementPose pose = movementController == null ? null : movementController.pose();
        if (pose == null || sensorWorld == null) {
            return invalid("SENSOR_UNAVAILABLE", "Sensor world is unavailable on this robot");
        }
        return SensorDeviceSupport.isRaining(call, sensorWorld, pose.dimension(), pose.x(), pose.y(), pose.z(),
                sensorTier());
    }

    @Override
    public boolean networkAddressBased() {
        return true;
    }

    @Override
    public DeviceOperationResult networkSend(DeviceCall call) {
        if (!wirelessReady()) {
            return wirelessUnavailable();
        }
        final NetworkAddress destination;
        try {
            destination = NetworkAddress.parse(stringArgument(call, 0));
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_NETWORK_TARGET", "Invalid network destination");
        }
        if (destination.transport() != Transport.WIRELESS) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE,
                    "DEVICE_NETWORK_DISCONNECTED", "Robots communicate over the wireless transport only", false);
        }
        return WirelessNetworkDeviceSupport.send(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkReceive(DeviceCall call) {
        if (!wirelessReady()) {
            return wirelessUnavailable();
        }
        return WirelessNetworkDeviceSupport.receive(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkAddress(DeviceCall call) {
        return DeviceOperationResult.success(call.values().string(""));
    }

    @Override
    public DeviceOperationResult networkScan(DeviceCall call) {
        return DeviceOperationResult.success(call.values().list());
    }

    @Override
    public DeviceOperationResult networkPending(DeviceCall call) {
        if (!wirelessReady()) {
            return wirelessUnavailable();
        }
        return WirelessNetworkDeviceSupport.pending(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkConnected(DeviceCall call) {
        return DeviceOperationResult.success(call.values().bool(false));
    }

    @Override
    public DeviceOperationResult networkWirelessAvailable(DeviceCall call) {
        if (!wirelessReady()) {
            return DeviceOperationResult.success(call.values().bool(false));
        }
        return WirelessNetworkDeviceSupport.wirelessAvailable(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkWirelessAddress(DeviceCall call) {
        if (!wirelessReady()) {
            return DeviceOperationResult.success(call.values().string(""));
        }
        return WirelessNetworkDeviceSupport.wirelessAddress(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkWirelessScan(DeviceCall call) {
        if (!wirelessReady()) {
            return DeviceOperationResult.success(call.values().list());
        }
        return WirelessNetworkDeviceSupport.wirelessScan(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkSignal(DeviceCall call) {
        if (!wirelessReady()) {
            return DeviceOperationResult.success(call.values().integer(0));
        }
        return WirelessNetworkDeviceSupport.signal(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkChannel(DeviceCall call) {
        if (!wirelessReady()) {
            return DeviceOperationResult.success(call.values().string(""));
        }
        return WirelessNetworkDeviceSupport.channel(call, wirelessService);
    }

    @Override
    public DeviceOperationResult networkSetChannel(DeviceCall call) {
        if (!wirelessReady()) {
            return wirelessUnavailable();
        }
        DeviceOperationResult result = WirelessNetworkDeviceSupport.setChannel(call, wirelessService);
        if (result.isSuccess()) {
            changeListener.run();
        }
        return result;
    }

    private boolean wirelessReady() {
        return wirelessService != null && wirelessTier() > 0;
    }

    private static DeviceOperationResult wirelessUnavailable() {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_NETWORK_ENDPOINT",
                "No wireless hardware is installed on this robot", false);
    }

    @Override
    public DeviceMetadata metadata() {
        return metadata.withState(hardware.isOperational() ? DeviceState.AVAILABLE : DeviceState.UNAVAILABLE);
    }

    @Override
    public DeviceOperationResult robotStatus(DeviceCall call) {
        DictValue result = hardwareDictionary(call);
        put(call, result, "executionState", call.values().string(programController == null
                ? RobotExecutionState.UNASSIGNED.name() : programController.state().name()));
        put(call, result, "program", call.values().string(programController == null
                || programController.assignment().isEmpty() ? "" : programController.assignment().orElseThrow().programId().value()));
        put(call, result, "programFingerprint", call.values().integer(programController == null
                || programController.assignment().isEmpty() ? 0 : programController.assignment().orElseThrow().fingerprint()));
        if (movementController != null) {
            put(call, result, "direction", call.values().string(movementController.pose().direction().name()));
            put(call, result, "x", call.values().integer(movementController.pose().x()));
            put(call, result, "y", call.values().integer(movementController.pose().y()));
            put(call, result, "z", call.values().integer(movementController.pose().z()));
            put(call, result, "movementStopped", call.values().bool(movementController.isStopped()));
            put(call, result, "movementCooldown", call.values().integer(movementController.cooldownTicks()));
        }
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotHardware(DeviceCall call) {
        return DeviceOperationResult.success(hardwareDictionary(call));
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
        return DeviceOperationResult.success(call.values().string(movementController == null ? "NONE"
                : movementController.pose().direction().name()));
    }

    @Override
    public DeviceOperationResult robotSetOrientation(DeviceCall call) {
        if (movementController == null) {
            return DeviceOperationResult.unsupported();
        }
        if (behaviorController != null && behaviorController.isRunning()) {
            return invalid("DEVICE_BEHAVIOR_ACTIVE", "Stop the active behavior before manual movement");
        }
        return movementResult(call, movementController.setOrientation(stringArgument(call, 0)), false);
    }

    @Override
    public DeviceOperationResult robotTurnLeft(DeviceCall call) {
        if (movementController == null) {
            return DeviceOperationResult.unsupported();
        }
        if (behaviorController != null && behaviorController.isRunning()) {
            return invalid("DEVICE_BEHAVIOR_ACTIVE", "Stop the active behavior before manual movement");
        }
        return movementResult(call, movementController.request(RobotMovementAction.TURN_LEFT), false);
    }

    @Override
    public DeviceOperationResult robotTurnRight(DeviceCall call) {
        if (movementController == null) {
            return DeviceOperationResult.unsupported();
        }
        if (behaviorController != null && behaviorController.isRunning()) {
            return invalid("DEVICE_BEHAVIOR_ACTIVE", "Stop the active behavior before manual movement");
        }
        return movementResult(call, movementController.request(RobotMovementAction.TURN_RIGHT), false);
    }

    @Override
    public DeviceOperationResult robotMove(DeviceCall call) {
        if (movementController == null) {
            return DeviceOperationResult.unsupported();
        }
        if (behaviorController != null && behaviorController.isRunning()) {
            return invalid("DEVICE_BEHAVIOR_ACTIVE", "Stop the active behavior before manual movement");
        }
        long dx = intArgument(call, 0);
        long dy = intArgument(call, 1);
        long dz = intArgument(call, 2);
        if (dy != 0 || dx < -1 || dx > 1 || dz < -1 || dz > 1 || dx == 0 && dz == 0 || dx != 0 && dz != 0) {
            return invalid("DEVICE_ROBOT_STEP_LIMIT", "Robot movement must be one horizontal block");
        }
        RobotMovementDirection requested = dx == 1 ? RobotMovementDirection.EAST
                : dx == -1 ? RobotMovementDirection.WEST : dz == 1 ? RobotMovementDirection.SOUTH
                : RobotMovementDirection.NORTH;
        RobotMovementAction action;
        if (requested == movementController.pose().direction()) {
            action = RobotMovementAction.FORWARD;
        } else if (requested == movementController.pose().direction().opposite()) {
            action = RobotMovementAction.BACKWARD;
        } else {
            return invalid("DEVICE_ROBOT_DIRECTION", "Movement must follow or reverse the current orientation");
        }
        return movementResult(call, movementController.request(action), true);
    }

    @Override
    public DeviceOperationResult robotBehaviorStart(DeviceCall call) {
        if (behaviorController == null || movementController == null) {
            return DeviceOperationResult.unsupported();
        }
        if (programController != null && programController.isRunning()) {
            return invalid("DEVICE_EXECUTION_CONFLICT", "Stop the active robot program before starting behavior");
        }
        try {
            ListValue actions = (ListValue) call.arguments().get(0);
            List<RobotMovementAction> parsed = new java.util.ArrayList<>();
            for (Value value : actions.elements()) {
                if (!(value instanceof dev.powerup.runtime.StringValue string)) {
                    return invalid("DEVICE_BEHAVIOR_ACTION", "Behavior actions must be strings");
                }
                parsed.add(RobotMovementAction.fromId(string.value()));
            }
            int repetitions = Math.toIntExact(intArgument(call, 1));
            RobotBehaviorStatus status = behaviorController.start(new RobotBehaviorPlan(parsed, repetitions));
            return DeviceOperationResult.success(call.values().string(status.diagnostic()));
        } catch (RuntimeException error) {
            return invalid("DEVICE_BEHAVIOR_PLAN", "Invalid bounded robot behavior plan");
        }
    }

    @Override
    public DeviceOperationResult robotBehaviorStop(DeviceCall call) {
        if (behaviorController == null) {
            return DeviceOperationResult.unsupported();
        }
        return DeviceOperationResult.success(call.values().string(behaviorController.stop().diagnostic()));
    }

    @Override
    public DeviceOperationResult robotBehaviorStatus(DeviceCall call) {
        if (behaviorController == null) {
            return DeviceOperationResult.unsupported();
        }
        RobotBehaviorStatus status = behaviorController.status();
        DictValue result = call.values().dictionary();
        put(call, result, "running", call.values().bool(status.running()));
        put(call, result, "actionIndex", call.values().integer(status.actionIndex()));
        put(call, result, "completedRepetitions", call.values().integer(status.completedRepetitions()));
        put(call, result, "diagnostic", call.values().string(status.diagnostic()));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotStart(DeviceCall call) {
        if (behaviorController != null && behaviorController.isRunning()) {
            return invalid("DEVICE_BEHAVIOR_ACTIVE", "Stop the active behavior before starting a program");
        }
        if (programController != null && programController.assignment().isPresent()) {
            return programResult(call, programController.start());
        }
        if (movementController != null) {
            return movementResult(call, movementController.start(), false);
        }
        return DeviceOperationResult.unsupported();
    }

    @Override
    public DeviceOperationResult robotStop(DeviceCall call) {
        RobotProgramResult programResult = programController == null ? null : programController.stop();
        if (movementController != null) {
            movementController.stop();
        }
        if (programResult != null) {
            return programResult(call, programResult);
        }
        return movementController == null ? DeviceOperationResult.unsupported()
                : movementResult(call, movementController.stop(), false);
    }

    @Override
    public DeviceOperationResult robotPause(DeviceCall call) {
        return programController == null ? DeviceOperationResult.unsupported() : programResult(call, programController.pause());
    }

    @Override
    public DeviceOperationResult robotResume(DeviceCall call) {
        return programController == null ? DeviceOperationResult.unsupported() : programResult(call, programController.resume());
    }

    @Override
    public DeviceOperationResult robotLastOperation(DeviceCall call) {
        DictValue result = call.values().dictionary();
        RobotMovementResult last = movementController == null ? null : movementController.lastResult().orElse(null);
        put(call, result, "code", call.values().string(last == null ? "NONE" : last.code()));
        put(call, result, "diagnostic", call.values().string(last == null ? "NO_MOVEMENT_OPERATION" : last.diagnostic()));
        put(call, result, "energyUsed", call.values().integer(last == null ? 0 : last.energyUsed()));
        put(call, result, "x", call.values().integer(movementController == null ? 0 : movementController.pose().x()));
        put(call, result, "y", call.values().integer(movementController == null ? 0 : movementController.pose().y()));
        put(call, result, "z", call.values().integer(movementController == null ? 0 : movementController.pose().z()));
        put(call, result, "direction", call.values().string(movementController == null ? "NONE"
                : movementController.pose().direction().name()));
        return DeviceOperationResult.success(result);
    }

    @Override
    public DeviceOperationResult robotEnergy(DeviceCall call) {
        return energyState(call);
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

    @Override
    public DeviceOperationResult logicalTime(DeviceCall call) {
        return DeviceOperationResult.success(call.values().integer(call.logicalTime()));
    }

    @Override
    public DeviceOperationResult ticksToMillis(DeviceCall call) {
        long ticks = intArgument(call, 0);
        if (ticks < 0) {
            return invalid("DEVICE_NEGATIVE_TIME", "Ticks must be non-negative");
        }
        try {
            return DeviceOperationResult.success(call.values().integer(Math.multiplyExact(ticks, 50)));
        } catch (ArithmeticException error) {
            return invalid("DEVICE_TIME_OVERFLOW", "Tick conversion overflow");
        }
    }

    private DictValue hardwareDictionary(DeviceCall call) {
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
        return result;
    }

    private ListValue energyList(DeviceCall call) {
        ListValue result = call.values().list();
        result.add(call.values().integer(hardware.energy().stored()));
        result.add(call.values().integer(hardware.energy().capacity()));
        result.add(call.values().integer(hardware.energy().maxOutput()));
        return result;
    }

    private DeviceOperationResult programResult(DeviceCall call, RobotProgramResult result) {
        if (result.success()) {
            return DeviceOperationResult.success(call.values().string(result.diagnostic()));
        }
        DeviceOperationResult.Status status = switch (result.code()) {
            case "INSUFFICIENT_ENERGY", "DEVICE_QUOTA_EXCEEDED" -> DeviceOperationResult.Status.RESOURCE_EXHAUSTED;
            case "NO_PROGRAM", "NOT_RUNNING", "NOT_PAUSED", "ALREADY_RUNNING", "CAPABILITY_REQUIRED",
                    "ROBOT_NOT_OPERATIONAL" -> DeviceOperationResult.Status.INVALID_ARGUMENT;
            default -> DeviceOperationResult.Status.DEVICE_UNAVAILABLE;
        };
        return DeviceOperationResult.failure(status, result.code(), result.diagnostic(), false);
    }

    private DeviceOperationResult movementResult(DeviceCall call, RobotMovementResult result, boolean position) {
        if (result.success()) {
            if (!position) {
                return DeviceOperationResult.success(call.values().string(result.pose().direction().name()));
            }
            ListValue values = call.values().list();
            values.add(call.values().integer(result.pose().x()));
            values.add(call.values().integer(result.pose().y()));
            values.add(call.values().integer(result.pose().z()));
            return DeviceOperationResult.success(values);
        }
        DeviceOperationResult.Status status = switch (result.code()) {
            case "COLLISION", "INVALID_ORIENTATION", "MOVEMENT_OUT_OF_BOUNDS", "DEVICE_ROBOT_STEP_LIMIT",
                    "DEVICE_ROBOT_DIRECTION" -> DeviceOperationResult.Status.INVALID_ARGUMENT;
            case "INSUFFICIENT_ENERGY", "MOVEMENT_COOLDOWN" -> DeviceOperationResult.Status.RESOURCE_EXHAUSTED;
            default -> DeviceOperationResult.Status.DEVICE_UNAVAILABLE;
        };
        return DeviceOperationResult.failure(status, result.code(), result.diagnostic(), false);
    }

    private static Set<Capability> deviceCapabilities(RobotHardware hardware) {
        Set<Capability> result = new TreeSet<>((left, right) -> left.id().compareTo(right.id()));
        result.addAll(hardware.capabilities());
        result.add(Capability.TIME);
        return Set.copyOf(result);
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static long intArgument(DeviceCall call, int index) {
        return ((IntValue) call.arguments().get(index)).value();
    }

    private static String stringArgument(DeviceCall call, int index) {
        return ((dev.powerup.runtime.StringValue) call.arguments().get(index)).value();
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }
}
