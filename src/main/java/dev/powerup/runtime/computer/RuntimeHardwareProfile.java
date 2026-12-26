package dev.powerup.runtime.computer;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.Set;

public interface RuntimeHardwareProfile {
    Set<Capability> supportedCapabilities();

    VmExecutionProfile toVmExecutionProfile();

    SchedulerProfile toSchedulerProfile();

    DeviceQuota toDeviceQuota();
}
