package dev.powerup.runtime.vm;

import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.ArrayDeque;
import java.util.Objects;

final class VmFrame {
    static final long BYTES = 128;

    private final VmExecutionContext context;
    private final VmFunction function;
    private final VmModuleView moduleView;
    private final OperandStack stack;
    private final Value[] locals;
    private final boolean[] localInitialized;
    private final VmCell[] cells;
    private final VmCaptureEnvironment parentEnvironment;
    private final VmCaptureEnvironment ownEnvironment;
    private final long resourceBytes;
    private final ArrayDeque<VmExceptionRegion> exceptionRegions = new ArrayDeque<>();
    private int ip;
    private boolean closed;
    private boolean callCounted;
    private VmClassValue classObject;
    private VmClassValue classContext;
    private boolean directMethod;
    private VmObjectValue constructingObject;
    private VmObjectValue constructionContext;
    private boolean discardResult;
    private boolean equalityCheck;
    private boolean equalityNegate;

    VmFrame(VmExecutionContext context, VmFunction function, VmModuleView moduleView, OperandStack stack,
            Value[] locals, boolean[] localInitialized, VmCell[] cells, VmCaptureEnvironment parentEnvironment,
            VmCaptureEnvironment ownEnvironment, long resourceBytes) {
        this.context = context;
        this.function = function;
        this.moduleView = Objects.requireNonNull(moduleView, "moduleView");
        this.stack = stack;
        this.locals = locals;
        this.localInitialized = localInitialized;
        this.cells = cells;
        this.parentEnvironment = parentEnvironment;
        this.ownEnvironment = ownEnvironment;
        this.resourceBytes = resourceBytes;
    }

    VmFunction function() {
        return function;
    }

    VmModuleView moduleView() {
        return moduleView;
    }

    VmClassValue classObject() {
        return classObject;
    }

    void classObject(VmClassValue classObject) {
        this.classObject = classObject;
        if (classObject != null) {
            this.classContext = classObject;
        }
    }

    VmClassValue classContext() {
        return classContext;
    }

    void classContext(VmClassValue classContext, boolean directMethod) {
        this.classContext = classContext;
        this.directMethod = directMethod;
    }

    boolean directMethod() {
        return directMethod;
    }

    VmObjectValue constructingObject() {
        return constructingObject;
    }

    void constructingObject(VmObjectValue constructingObject) {
        this.constructingObject = constructingObject;
        if (constructingObject != null) {
            this.constructionContext = constructingObject;
        }
    }

    VmObjectValue constructionContext() {
        return constructionContext;
    }

    void constructionContext(VmObjectValue constructionContext) {
        this.constructionContext = constructionContext;
    }

    boolean discardResult() {
        return discardResult;
    }

    void discardResult(boolean discardResult) {
        this.discardResult = discardResult;
    }

    boolean equalityCheck() {
        return equalityCheck;
    }

    void equalityCheck(boolean equalityCheck, boolean negate) {
        this.equalityCheck = equalityCheck;
        this.equalityNegate = negate;
    }

    boolean equalityNegate() {
        return equalityNegate;
    }

    OperandStack stack() {
        return stack;
    }

    VmCaptureEnvironment parentEnvironment() {
        return parentEnvironment;
    }

    VmCaptureEnvironment ownEnvironment() {
        return ownEnvironment;
    }

    int ip() {
        return ip;
    }

    int localCount() {
        return locals.length;
    }

    Value local(int slot) {
        return locals[slot];
    }

    boolean localInitialized(int slot) {
        return localInitialized[slot];
    }

    int cellCount() {
        return cells.length;
    }

    VmCell cellAt(int slot) {
        return cells[slot];
    }

    void ip(int ip) {
        this.ip = ip;
    }

    void markCallCounted() {
        callCounted = true;
    }

    boolean callCounted() {
        return callCounted;
    }

    void clearCallCounted() {
        callCounted = false;
    }

    Value loadLocal(int slot) {
        checkLocal(slot);
        if ((function.metadata().localSlots().get(slot).flags() & 2) != 0) {
            throw context.failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Cell-backed local used with LOAD_LOCAL");
        }
        if (!localInitialized[slot]) {
            throw context.failure(VmExecutionStatus.FAILED, "UNBOUND_LOCAL_ERROR",
                    "Local is read before initialization");
        }
        return locals[slot];
    }

    void storeLocal(int slot, Value value) {
        checkLocal(slot);
        if ((function.metadata().localSlots().get(slot).flags() & 2) != 0) {
            throw context.failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Cell-backed local used with STORE_LOCAL");
        }
        locals[slot] = value;
        localInitialized[slot] = true;
    }

    Value loadCell(int slot) {
        VmCell cell = cell(slot);
        return cell.get(function.id(), currentOffset());
    }

    void storeCell(int slot, Value value) {
        cell(slot).set(value);
    }

    Value loadFree(int slot) {
        if (slot < 0 || slot >= function.metadata().freeVariables().size()) {
            throw context.failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Free-variable slot is out of bounds");
        }
        PbcModule.FreeVariable free = function.metadata().freeVariables().get(slot);
        VmCaptureEnvironment environment = parentEnvironment;
        for (int step = 1; step < free.depth(); step++) {
            if (environment == null || environment.parent() == null) {
                throw context.failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                        "Capture chain is shorter than the free-variable depth");
            }
            environment = environment.parent();
        }
        if (environment == null) {
            throw context.failure(VmExecutionStatus.FAILED, "RUNTIME_ERROR",
                    "Capture environment is missing");
        }
        return environment.cell((int) free.cellSlot(), function.id(), currentOffset()).get(function.id(),
                currentOffset());
    }

    void bindParameter(int slot, Value value) {
        bindParameter(slot, value, function.metadata().parameterCount());
    }

    void bindParameter(int slot, Value value, int declaredParameterCount) {
        if (slot < 0 || slot >= declaredParameterCount || slot >= locals.length
                || slot >= function.metadata().localSlots().size()) {
            throw context.failure(VmExecutionStatus.FAILED, "TYPE_ERROR",
                    "Parameter slot is out of bounds");
        }
        if ((function.metadata().localSlots().get(slot).flags() & 2) != 0) {
            int cellSlot = cellSlotForLocal(slot);
            cells[cellSlot].set(value);
        } else {
            locals[slot] = value;
            localInitialized[slot] = true;
        }
    }

    void pushExceptionRegion(VmExceptionRegion region) {
        exceptionRegions.addLast(region);
    }

    VmExceptionRegion peekExceptionRegion() {
        return exceptionRegions.peekLast();
    }

    VmExceptionRegion popExceptionRegion() {
        return exceptionRegions.pollLast();
    }

    ArrayDeque<VmExceptionRegion> exceptionRegions() {
        return exceptionRegions;
    }

    void close() {
        if (closed) {
            return;
        }
        context.frameClosed(this);
        closed = true;
        for (VmExceptionRegion region : exceptionRegions) {
            context.releaseExceptionRegion(region);
        }
        exceptionRegions.clear();
        stack.clear();
        context.accounting().objectReleased(resourceBytes);
        context.heap().unregister(this);
    }

    void cleanupForSweep() {
        if (closed) {
            return;
        }
        closed = true;
        for (VmExceptionRegion region : exceptionRegions) {
            region.markReleased();
        }
        exceptionRegions.clear();
        stack.clear();
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        if (closed) {
            return;
        }
        for (int index = 0; index < locals.length; index++) {
            if (localInitialized[index]) {
                sink.accept(locals[index]);
            }
        }
        for (VmCell cell : cells) {
            sink.accept(cell);
        }
        stack.collectReferences(sink);
        sink.accept(parentEnvironment);
        sink.accept(ownEnvironment);
        sink.accept(classObject);
        sink.accept(classContext);
        sink.accept(constructingObject);
        sink.accept(constructionContext);
        for (VmExceptionRegion region : exceptionRegions) {
            sink.accept(region);
        }
    }

    private VmCell cell(int slot) {
        if (slot < 0 || slot >= cells.length) {
            throw context.failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Cell slot is out of bounds");
        }
        return cells[slot];
    }

    private int cellSlotForLocal(int localSlot) {
        for (int index = 0; index < function.metadata().cellSlots().size(); index++) {
            if (function.metadata().cellSlots().get(index).localSlot() == localSlot) {
                return index;
            }
        }
        throw context.failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                "Cell-backed local has no cell descriptor");
    }

    private void checkLocal(int slot) {
        if (slot < 0 || slot >= locals.length) {
            throw context.failure(VmExecutionStatus.FAILED, "REFERENCE_INVALID",
                    "Local slot is out of bounds");
        }
    }

    private long currentOffset() {
        if (ip <= 0 || ip > function.instructionCount()) {
            return -1;
        }
        return function.instruction(ip - 1).offset();
    }
}
