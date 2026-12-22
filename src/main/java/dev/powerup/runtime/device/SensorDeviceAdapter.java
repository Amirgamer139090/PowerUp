package dev.powerup.runtime.device;

public interface SensorDeviceAdapter extends DeviceAdapter {
    default DeviceOperationResult sensorRead(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorAvailable(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorBlock(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorScan(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorEntities(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorDistance(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorEnergy(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorEnvironment(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorRobotState(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorBlockId(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorBlockSolid(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorEntityCount(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorEnergyPercent(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorEnergyLow(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorIsDay(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }

    default DeviceOperationResult sensorIsRaining(DeviceCall call) {
        return DeviceOperationResult.unsupported();
    }
}
