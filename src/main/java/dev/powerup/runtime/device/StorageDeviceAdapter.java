package dev.powerup.runtime.device;

public interface StorageDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult storageRead(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult storageWrite(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult storageDelete(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult storageList(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
