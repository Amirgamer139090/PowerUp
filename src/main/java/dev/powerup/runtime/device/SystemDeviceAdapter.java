package dev.powerup.runtime.device;

public interface SystemDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult systemInfo(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult systemCapabilities(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult systemProgram(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult systemDiagnostics(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
