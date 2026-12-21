package dev.powerup.runtime.device;

public interface EnergyDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult energyState(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult energyExtract(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult energyInsert(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult energyTransfer(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
