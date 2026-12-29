package dev.powerup.runtime.vm;

import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.Value;

final class VmCell {
    static final long BYTES = 32;

    private Value value;
    private boolean initialized;

    VmCell() {
    }

    Value get() {
        if (!initialized) {
            throw new VmFailure(VmExecutionStatus.FAILED, new VmDiagnostic("UNBOUND_LOCAL_ERROR",
                    "Captured local is read before initialization", -1, -1));
        }
        return value;
    }

    Value get(int functionId, long offset) {
        if (!initialized) {
            throw new VmFailure(VmExecutionStatus.FAILED, new VmDiagnostic("UNBOUND_LOCAL_ERROR",
                    "Captured local is read before initialization", functionId, offset));
        }
        return value;
    }

    void set(Value value) {
        this.value = value;
        this.initialized = true;
    }

    boolean isInitialized() {
        return initialized;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        if (initialized) {
            sink.accept(value);
        }
    }
}
