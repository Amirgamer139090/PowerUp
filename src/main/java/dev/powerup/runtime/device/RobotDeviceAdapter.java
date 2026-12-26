package dev.powerup.runtime.device;

public interface RobotDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult robotMove(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotOrientation(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotSetOrientation(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotTurnLeft(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotTurnRight(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotInventory(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotAddItem(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotStatus(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotStart(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotStop(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotPause(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotResume(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotLastOperation(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotHardware(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotEnergy(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotBehaviorStart(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotBehaviorStop(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotBehaviorStatus(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
