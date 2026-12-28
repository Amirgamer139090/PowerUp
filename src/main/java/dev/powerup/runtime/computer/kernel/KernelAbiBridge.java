package dev.powerup.runtime.computer.kernel;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.vm.VmDeviceBridge;
import dev.powerup.runtime.vm.VmDeviceResult;
import java.util.List;

/**
 * Canonical {@link VmDeviceBridge} exposed to the kernel guest task. Every call is
 * delegated to the host-side {@link KernelCoordinator}, which validates the ABI
 * version, arguments, ownership, and resource limits before acting. Result values
 * are created through a dedicated {@link ValueRuntime}, matching the canonical
 * device-bridge pattern. A scheduler wait requested by {@code next_request} is
 * signalled through the wait-pending flag so the VM yields at the canonical
 * safe point.
 */
public final class KernelAbiBridge implements VmDeviceBridge {
    private final KernelCoordinator coordinator;
    private final long kernelTaskId;
    private final ValueRuntime values = new ValueRuntime();
    private boolean waitPending;

    public KernelAbiBridge(KernelCoordinator coordinator, long kernelTaskId) {
        this.coordinator = coordinator;
        this.kernelTaskId = kernelTaskId;
    }

    @Override
    public boolean isKnownModule(String modulePath) {
        return KernelAbi.ABI_MODULE.equals(modulePath);
    }

    @Override
    public boolean isKnownFunction(String module, String function) {
        return KernelAbi.ABI_MODULE.equals(module) && KernelAbi.isKnownOperation(function);
    }

    @Override
    public VmDeviceResult invoke(String module, String function, List<Value> arguments) {
        if (!isKnownFunction(module, function)) {
            return VmDeviceResult.failure("UNKNOWN_OPERATION", "Unknown kernel ABI function", false);
        }
        return coordinator.invokeAbi(function, arguments, this);
    }

    @Override
    public boolean isWaitPending() {
        return waitPending;
    }

    @Override
    public void clearWaitPending() {
        waitPending = false;
    }

    void markWaitPending() {
        waitPending = true;
    }

    ValueRuntime values() {
        return values;
    }

    public long kernelTaskId() {
        return kernelTaskId;
    }
}
