package dev.powerup.runtime.vm;

import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ReferenceValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import java.util.List;
import java.util.Objects;

public final class VmClosure implements ReferenceValue {
    static final long BYTES = 64;

    private final int functionId;
    private final String functionName;
    private final ObjectIdentity identity;
    private final VmCaptureEnvironment environment;
    private final VmModuleView moduleView;
    private final List<Value> defaults;
    private final VmClassValue classContext;
    private final boolean directMethod;

    VmClosure(int functionId, String functionName, ObjectIdentity identity,
              VmCaptureEnvironment environment, VmModuleView moduleView, List<Value> defaults) {
        this(functionId, functionName, identity, environment, moduleView, defaults, null, false);
    }

    VmClosure(int functionId, String functionName, ObjectIdentity identity,
              VmCaptureEnvironment environment, VmModuleView moduleView, List<Value> defaults,
              VmClassValue classContext, boolean directMethod) {
        this.functionId = functionId;
        this.functionName = Objects.requireNonNull(functionName, "functionName");
        this.identity = Objects.requireNonNull(identity, "identity");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.moduleView = Objects.requireNonNull(moduleView, "moduleView");
        this.defaults = List.copyOf(Objects.requireNonNull(defaults, "defaults"));
        this.classContext = classContext;
        this.directMethod = directMethod;
    }

    public int functionId() {
        return functionId;
    }

    public String functionName() {
        return functionName;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.REFERENCE;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return BYTES + (long) (defaults.size() + (classContext == null ? 0 : 1))
                * ResourceAccounting.REFERENCE_BYTES;
    }

    VmCaptureEnvironment environment() {
        return environment;
    }

    VmModuleView moduleView() {
        return moduleView;
    }

    List<Value> defaults() {
        return defaults;
    }

    VmClassValue classContext() {
        return classContext;
    }

    boolean directMethod() {
        return directMethod;
    }

    void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(environment);
        sink.accept(classContext);
        for (Value defaultValue : defaults) {
            sink.accept(defaultValue);
        }
    }
}
