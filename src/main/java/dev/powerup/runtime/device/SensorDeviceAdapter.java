package dev.powerup.runtime.device;

public interface SensorDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult sensorRead(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
