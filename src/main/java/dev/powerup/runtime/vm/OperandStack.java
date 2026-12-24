package dev.powerup.runtime.vm;

import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import java.util.ArrayList;
import java.util.List;

final class OperandStack {
    private static final long SLOT_BYTES = ResourceAccounting.REFERENCE_BYTES;

    private final VmExecutionContext context;
    private final int maximumSize;
    private final ArrayList<Value> values;

    OperandStack(VmExecutionContext context, int maximumSize) {
        this.context = context;
        this.maximumSize = maximumSize;
        this.values = new ArrayList<>(Math.min(maximumSize, 16));
    }

    void push(Value value) {
        checkPushCapacity();
        context.accounting().objectAllocated(SLOT_BYTES);
        values.add(value);
    }

    void checkPushCapacity() {
        checkPushCapacity(1);
    }

    void checkPushCapacity(int additional) {
        if (additional < 0 || additional > maximumSize - values.size()) {
            throw context.failure(VmExecutionStatus.OPERAND_STACK_LIMIT_EXCEEDED,
                    "OPERAND_STACK_LIMIT_EXCEEDED", "Operand stack exceeds the execution limit");
        }
    }

    Value pop() {
        if (values.isEmpty()) {
            throw context.failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW",
                    "Operand stack underflow");
        }
        Value value = values.remove(values.size() - 1);
        context.accounting().objectReleased(SLOT_BYTES);
        return value;
    }

    Value peek() {
        if (values.isEmpty()) {
            throw context.failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW",
                    "Operand stack underflow");
        }
        return values.get(values.size() - 1);
    }

    int size() {
        return values.size();
    }

    List<Value> values() {
        return List.copyOf(values);
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        for (Value value : values) {
            sink.accept(value);
        }
    }

    void normalize(int targetSize) {
        if (targetSize < 0 || targetSize > values.size()) {
            throw context.failure(VmExecutionStatus.INTERNAL_ERROR, "INTERNAL_ERROR",
                    "Exception handler stack normalization is invalid");
        }
        while (values.size() > targetSize) {
            pop();
        }
    }

    void rotate(int depth) {
        if (depth < 2 || depth > values.size()) {
            throw context.failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW",
                    "Invalid operand rotation depth");
        }
        Value top = values.get(values.size() - 1);
        for (int index = values.size() - 1; index >= values.size() - depth + 1; index--) {
            values.set(index, values.get(index - 1));
        }
        values.set(values.size() - depth, top);
    }

    void replaceDefaultsWithValue(int count, Value value) {
        if (count == 0) {
            push(value);
            return;
        }
        if (count < 0 || count > values.size()) {
            throw context.failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW",
                    "Operand stack underflow");
        }
        values.set(values.size() - 1, value);
        removeBelowTop(count - 1);
    }

    void removeBelowTop(int count) {
        if (count < 0 || count >= values.size()) {
            throw context.failure(VmExecutionStatus.FAILED, "STACK_UNDERFLOW",
                    "Operand stack underflow");
        }
        int first = values.size() - 1 - count;
        for (int index = first; index < values.size() - 1; index++) {
            context.accounting().objectReleased(SLOT_BYTES);
        }
        values.subList(first, values.size() - 1).clear();
    }

    void clear() {
        while (!values.isEmpty()) {
            values.remove(values.size() - 1);
            context.accounting().objectReleased(SLOT_BYTES);
        }
    }
}
