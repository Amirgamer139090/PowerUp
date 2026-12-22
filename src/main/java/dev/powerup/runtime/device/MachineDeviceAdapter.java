package dev.powerup.runtime.device;

public interface MachineDeviceAdapter extends DeviceAdapter {
    default boolean supportsTargetedMachineOperations() {
        return true;
    }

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

    default DeviceOperationResult machineIdentity(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineInputs(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineOutputs(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult machineEnergy(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
