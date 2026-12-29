package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import java.util.List;

public interface VmDeviceBridge {
    boolean isKnownModule(String modulePath);

    boolean isKnownFunction(String module, String function);

    VmDeviceResult invoke(String module, String function, List<Value> arguments);

    default boolean isWaitPending() {
        return false;
    }

    default void clearWaitPending() {
    }

    default boolean isCheckpointAllowed() {
        return true;
    }

    default void close() {
    }
}
