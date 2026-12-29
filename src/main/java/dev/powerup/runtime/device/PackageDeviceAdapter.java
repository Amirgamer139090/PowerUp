package dev.powerup.runtime.device;

public interface PackageDeviceAdapter extends DeviceAdapter {
    DeviceOperationResult packageList(DeviceCall call);

    DeviceOperationResult packageInspect(DeviceCall call);

    DeviceOperationResult packageVerify(DeviceCall call);
}
