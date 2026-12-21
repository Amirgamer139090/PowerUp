package dev.powerup.runtime.device;

public interface TimeDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult logicalTime(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult ticksToMillis(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
