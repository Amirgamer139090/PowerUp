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

    default DeviceOperationResult robotInventory(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotAddItem(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult robotStatus(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
