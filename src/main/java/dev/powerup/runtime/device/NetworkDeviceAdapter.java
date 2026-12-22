package dev.powerup.runtime.device;

public interface NetworkDeviceAdapter extends DeviceAdapter {
    default boolean networkAddressBased() {
        return false;
    }

    default DeviceOperationResult networkSend(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult networkReceive(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult networkAddress(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult networkScan(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult networkPending(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult networkConnected(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
