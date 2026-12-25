package dev.powerup.runtime.device;

import dev.powerup.runtime.MemoryError;
import dev.powerup.runtime.RuntimeError;
import dev.powerup.runtime.TypeError;
import dev.powerup.runtime.ValueError;
import dev.powerup.runtime.IndexError;
import dev.powerup.runtime.KeyError;
import dev.powerup.runtime.OverflowError;

final class DeviceOperationDispatcher {
    private DeviceOperationDispatcher() {
    }

    static DeviceOperationResult dispatch(DeviceCall call, DeviceAdapter adapter) {
        return dispatch(call, adapter, null);
    }

    static DeviceOperationResult dispatch(DeviceCall call, DeviceAdapter adapter, DeviceFileSession files) {
        try {
            return switch (call.module()) {
                case "powerup.system" -> dispatchSystem(call, adapter);
                case "powerup.time" -> dispatchTime(call, adapter);
                case "powerup.energy" -> dispatchEnergy(call, adapter);
                case "powerup.machine" -> dispatchMachine(call, adapter);
                case "powerup.sensor" -> dispatchSensor(call, adapter);
                case "powerup.robot" -> dispatchRobot(call, adapter);
                case "powerup.network" -> dispatchNetwork(call, adapter);
                case "powerup.storage" -> dispatchStorage(call, adapter);
                case "powerup.file" -> dispatchFile(call, adapter, files);
                case "powerup.package" -> dispatchPackage(call, adapter);
                default -> DeviceOperationResult.unsupported();
            };
        } catch (MemoryError error) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED,
                    "DEVICE_MEMORY_LIMIT", "Device operation exceeded its memory budget", false);
        } catch (RuntimeError error) {
            if (error instanceof TypeError || error instanceof ValueError || error instanceof IndexError
                    || error instanceof KeyError || error instanceof OverflowError) {
                return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                        error.getClass().getSimpleName().replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase(),
                        error.getMessage(), true);
            }
            return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "DEVICE_ADAPTER_FAILURE", "Device adapter failed", false);
        } catch (ArithmeticException error) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "DEVICE_ARITHMETIC_ERROR", "Device numeric operation failed", true);
        } catch (RuntimeException error) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "DEVICE_ADAPTER_FAILURE", "Device adapter failed", false);
        }
    }

    private static DeviceOperationResult dispatchSystem(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof SystemDeviceAdapter system)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "info" -> system.systemInfo(call);
            case "capabilities" -> system.systemCapabilities(call);
            case "program" -> system.systemProgram(call);
            case "diagnostics" -> system.systemDiagnostics(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchTime(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof TimeDeviceAdapter time)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "logicalTime" -> time.logicalTime(call);
            case "ticksToMillis" -> time.ticksToMillis(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchEnergy(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof EnergyDeviceAdapter energy)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "state" -> energy.energyState(call);
            case "extract" -> energy.energyExtract(call);
            case "insert" -> energy.energyInsert(call);
            case "transfer" -> energy.energyTransfer(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchMachine(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof MachineDeviceAdapter machine)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "state" -> machine.machineState(call);
            case "start" -> machine.machineStart(call);
            case "stop" -> machine.machineStop(call);
            case "progress" -> machine.machineProgress(call);
            case "configure" -> machine.machineConfigure(call);
            case "identity" -> machine.machineIdentity(call);
            case "inputs" -> machine.machineInputs(call);
            case "outputs" -> machine.machineOutputs(call);
            case "energy" -> machine.machineEnergy(call);
            case "stateFor" -> machine.machineState(call);
            case "startFor" -> machine.machineStart(call);
            case "stopFor" -> machine.machineStop(call);
            case "progressFor" -> machine.machineProgress(call);
            case "configureFor" -> machine.machineConfigure(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchSensor(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof SensorDeviceAdapter sensor)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "read" -> sensor.sensorRead(call);
            case "available" -> sensor.sensorAvailable(call);
            case "block" -> sensor.sensorBlock(call);
            case "scan" -> sensor.sensorScan(call);
            case "entities" -> sensor.sensorEntities(call);
            case "distance" -> sensor.sensorDistance(call);
            case "energy" -> sensor.sensorEnergy(call);
            case "environment" -> sensor.sensorEnvironment(call);
            case "robotState" -> sensor.sensorRobotState(call);
            case "blockId" -> sensor.sensorBlockId(call);
            case "blockSolid" -> sensor.sensorBlockSolid(call);
            case "entityCount" -> sensor.sensorEntityCount(call);
            case "energyPercent" -> sensor.sensorEnergyPercent(call);
            case "energyLow" -> sensor.sensorEnergyLow(call);
            case "isDay" -> sensor.sensorIsDay(call);
            case "isRaining" -> sensor.sensorIsRaining(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchRobot(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof RobotDeviceAdapter robot)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "move" -> robot.robotMove(call);
            case "orientation" -> robot.robotOrientation(call);
            case "setOrientation" -> robot.robotSetOrientation(call);
            case "turnLeft" -> robot.robotTurnLeft(call);
            case "turnRight" -> robot.robotTurnRight(call);
            case "inventory" -> robot.robotInventory(call);
            case "addItem" -> robot.robotAddItem(call);
            case "status" -> robot.robotStatus(call);
            case "start" -> robot.robotStart(call);
            case "stop" -> robot.robotStop(call);
            case "pause" -> robot.robotPause(call);
            case "resume" -> robot.robotResume(call);
            case "lastOperation" -> robot.robotLastOperation(call);
            case "hardware" -> robot.robotHardware(call);
            case "behaviorStart" -> robot.robotBehaviorStart(call);
            case "behaviorStop" -> robot.robotBehaviorStop(call);
            case "behaviorStatus" -> robot.robotBehaviorStatus(call);
            case "statusFor" -> robot.robotStatus(call);
            case "hardwareFor" -> robot.robotHardware(call);
            case "energyFor" -> robot.robotEnergy(call);
            case "orientationFor" -> robot.robotOrientation(call);
            case "setOrientationFor" -> robot.robotSetOrientation(call);
            case "turnLeftFor" -> robot.robotTurnLeft(call);
            case "turnRightFor" -> robot.robotTurnRight(call);
            case "moveFor" -> robot.robotMove(call);
            case "startFor" -> robot.robotStart(call);
            case "stopFor" -> robot.robotStop(call);
            case "pauseFor" -> robot.robotPause(call);
            case "resumeFor" -> robot.robotResume(call);
            case "lastOperationFor" -> robot.robotLastOperation(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchNetwork(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof NetworkDeviceAdapter network)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "send" -> network.networkSend(call);
            case "receive" -> network.networkReceive(call);
            case "address" -> network.networkAddress(call);
            case "scan" -> network.networkScan(call);
            case "pending" -> network.networkPending(call);
            case "connected" -> network.networkConnected(call);
            case "wirelessAvailable" -> network.networkWirelessAvailable(call);
            case "wirelessAddress" -> network.networkWirelessAddress(call);
            case "wirelessScan" -> network.networkWirelessScan(call);
            case "signal" -> network.networkSignal(call);
            case "channel" -> network.networkChannel(call);
            case "setChannel" -> network.networkSetChannel(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchFile(DeviceCall call, DeviceAdapter adapter, DeviceFileSession files) {
        if (!(adapter instanceof StorageDeviceAdapter storage)) {
            return DeviceOperationResult.unsupported();
        }
        if (switch (call.function()) {
            case "open", "read", "write", "close", "flush", "seek", "tell" -> true;
            default -> false;
        }) {
            return files == null ? DeviceOperationResult.unsupported() : files.invoke(call, storage);
        }
        return switch (call.function()) {
            case "exists" -> storage.fileExists(call);
            case "list" -> storage.fileList(call);
            case "mkdir" -> storage.fileMkdir(call);
            case "remove" -> storage.fileRemove(call);
            case "removeDirectory" -> storage.fileRemoveDirectory(call);
            case "rename" -> storage.fileRename(call);
            case "stat" -> storage.fileStat(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchPackage(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof PackageDeviceAdapter packages)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "list" -> packages.packageList(call);
            case "inspect" -> packages.packageInspect(call);
            case "verify" -> packages.packageVerify(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private static DeviceOperationResult dispatchStorage(DeviceCall call, DeviceAdapter adapter) {
        if (!(adapter instanceof StorageDeviceAdapter storage)) {
            return DeviceOperationResult.unsupported();
        }
        return switch (call.function()) {
            case "read" -> storage.storageRead(call);
            case "write" -> storage.storageWrite(call);
            case "delete" -> storage.storageDelete(call);
            case "list" -> storage.storageList(call);
            default -> DeviceOperationResult.unsupported();
        };
    }
}
