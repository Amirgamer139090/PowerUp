package dev.powerup.runtime.device;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.vm.VmDeviceBridge;
import dev.powerup.runtime.vm.VmDeviceResult;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class DeviceVmBridge implements VmDeviceBridge {
    private static final Set<String> ROOT_MODULES = Set.of(
            "powerup.system", "powerup.time", "powerup.energy", "powerup.machine",
            "powerup.sensor", "powerup.robot", "powerup.network", "powerup.storage", "powerup.file", "powerup.package");

    private final DeviceExecutionContext context;

    public DeviceVmBridge(DeviceExecutionContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    @Override
    public boolean isKnownModule(String modulePath) {
        return modulePath != null && (modulePath.equals("powerup") || ROOT_MODULES.contains(modulePath));
    }

    @Override
    public boolean isKnownFunction(String module, String function) {
        if (module == null || function == null || !ROOT_MODULES.contains(module)) {
            return false;
        }
        for (DeviceOperationDefinition definition : DeviceApis.operations()) {
            if (definition.module().equals(module) && definition.function().equals(function)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isWaitPending() {
        return context.isWaitPending();
    }

    @Override
    public void clearWaitPending() {
        context.clearWaitPending();
    }

    @Override
    public boolean isCheckpointAllowed() {
        return context.isCheckpointAllowed();
    }

    @Override
    public void close() {
        context.close();
    }

    @Override
    public VmDeviceResult invoke(String module, String function, List<Value> arguments) {
        DeviceOperationResult result = context.invoke(module, function, arguments);
        if (result.isSuccess()) {
            return VmDeviceResult.success(result.valueOrThrow());
        }
        DeviceError error = result.error().orElseThrow();
        return VmDeviceResult.failure(error.code(), error.message(), error.catchable());
    }
}
