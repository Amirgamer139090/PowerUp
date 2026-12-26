package dev.powerup.runtime.vm;

import dev.powerup.runtime.ManagedHeap;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

final class VmCaptureEnvironment {
    static final long BYTES = 32;

    private final int functionId;
    private final Map<Integer, VmCell> cells;
    private final VmCaptureEnvironment parent;

    VmCaptureEnvironment(int functionId, Map<Integer, VmCell> cells, VmCaptureEnvironment parent) {
        this.functionId = functionId;
        this.cells = Collections.unmodifiableMap(new TreeMap<>(cells));
        this.parent = parent;
    }

    static VmCaptureEnvironment module() {
        return new VmCaptureEnvironment(0, Map.of(), null);
    }

    static VmCaptureEnvironment empty() {
        return new VmCaptureEnvironment(-1, Map.of(), null);
    }

    Map<Integer, VmCell> cells() {
        return cells;
    }

    VmCell cell(int slot, int referencingFunction, long offset) {
        VmCell cell = cells.get(slot);
        if (cell == null) {
            throw new VmFailure(VmExecutionStatus.FAILED, new VmDiagnostic("RUNTIME_ERROR",
                    "Capture chain does not contain the required cell", referencingFunction, offset));
        }
        return cell;
    }

    VmCaptureEnvironment parent() {
        return parent;
    }

    int functionId() {
        return functionId;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        for (VmCell cell : cells.values()) {
            sink.accept(cell);
        }
        sink.accept(parent);
    }
}
