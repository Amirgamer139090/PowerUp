package dev.powerup.runtime.robot;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.Objects;
import java.util.Set;

public final class RobotHardwareProfile implements RuntimeHardwareProfile {
    private final ComputerHardwareProfile delegate;
    private final Set<Capability> capabilities;

    private RobotHardwareProfile(ComputerHardwareProfile delegate, Set<Capability> capabilities) {
        this.delegate = delegate;
        this.capabilities = Set.copyOf(capabilities);
    }

    public static RobotHardwareProfile from(RobotHardware hardware, Set<Capability> capabilities) {
        Objects.requireNonNull(hardware, "hardware");
        long executionLimit = 2;
        for (String moduleId : hardware.moduleIds()) {
            RobotModuleDefinition module = hardware.registry().findModule(moduleId).orElseThrow();
            if (module.category() == RobotModuleCategory.PROCESSOR) {
                executionLimit = Math.max(2, module.executionLimit());
            }
        }
        long instructionsPerTick = Math.max(2, Math.min(1_000, executionLimit));
        ComputerHardwareProfile delegate = new ComputerHardwareProfile(executionLimit, 65_536, 1_024, 1,
                (int) Math.min(100, instructionsPerTick), instructionsPerTick,
                hardware.energy().capacity(), Math.max(hardware.energy().maxInput(), hardware.energy().maxOutput()),
                Set.of(Capability.TIME, Capability.ENERGY));
        return new RobotHardwareProfile(delegate, capabilities);
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return capabilities;
    }

    @Override
    public VmExecutionProfile toVmExecutionProfile() {
        return delegate.toVmExecutionProfile();
    }

    @Override
    public SchedulerProfile toSchedulerProfile() {
        return delegate.toSchedulerProfile();
    }

    @Override
    public DeviceQuota toDeviceQuota() {
        return delegate.toDeviceQuota();
    }
}
