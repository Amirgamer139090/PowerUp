package dev.powerup.runtime.device;

public interface NetworkDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult networkSend(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult networkReceive(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
