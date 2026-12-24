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

    default DeviceOperationResult fileRead(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileWrite(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileWriteRevised(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileExists(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileList(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileMkdir(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileRemove(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileRemoveDirectory(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileRename(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult fileStat(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
