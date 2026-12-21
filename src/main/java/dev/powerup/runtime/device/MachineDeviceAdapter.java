package dev.powerup.runtime.device;

public interface MachineDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult machineState(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineStart(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineStop(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineProgress(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineConfigure(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
