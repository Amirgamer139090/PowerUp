package dev.powerup.runtime.vm;

import dev.powerup.runtime.HeapReferenceValue;
import dev.powerup.runtime.ManagedHeap;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class VmClassValue implements HeapReferenceValue {
    static final long BYTES = 64;

    public enum State {
        BUILDING,
        READY,
        FAILED
    }

    public static final class Field {
        private final VmClassValue owner;
        private final String name;
        private final int visibility;
        private final int slot;

        Field(VmClassValue owner, String name, int visibility, int slot) {
            this.owner = Objects.requireNonNull(owner, "owner");
            this.name = Objects.requireNonNull(name, "name");
            this.visibility = visibility;
            this.slot = slot;
        }

        public VmClassValue owner() {
            return owner;
        }

        public String name() {
            return name;
        }

        public int visibility() {
            return visibility;
        }

        public int slot() {
            return slot;
        }
    }

    private final ObjectIdentity identity;
    private final VmModuleView moduleView;
    private final int classId;
    private final PbcModule.ClassRecord record;
    private final VmClassValue base;
    private final List<VmClassValue> mro;
    private final List<Field> fields = new ArrayList<>();
    private final Map<String, Value> classAttributes = new LinkedHashMap<>();
    private final Map<String, VmClosure> instanceMethods = new LinkedHashMap<>();
    private final Map<String, VmClosure> staticMethods = new LinkedHashMap<>();
    private final Map<String, VmClosure> propertyGetters = new LinkedHashMap<>();
    private final Map<String, VmClosure> propertySetters = new LinkedHashMap<>();
    private final long resourceBytes;
    private State state = State.BUILDING;

    VmClassValue(ObjectIdentity identity, VmModuleView moduleView, int classId, PbcModule.ClassRecord record,
                 VmClassValue base) {
        this.identity = Objects.requireNonNull(identity, "identity");
        this.moduleView = Objects.requireNonNull(moduleView, "moduleView");
        this.classId = classId;
        this.record = Objects.requireNonNull(record, "record");
        this.base = base;
        List<VmClassValue> linearization = new ArrayList<>();
        linearization.add(this);
        if (base != null) {
            linearization.addAll(base.mro);
            this.fields.addAll(base.fields);
        }
        this.mro = List.copyOf(linearization);
        long references = (long) this.mro.size() + this.fields.size() + record.fieldCount() + record.memberCount();
        this.resourceBytes = BYTES + references * ResourceAccounting.REFERENCE_BYTES;
    }

    @Override
    public ValueKind kind() {
        return ValueKind.CLASS;
    }

    @Override
    public ObjectIdentity identity() {
        return identity;
    }

    @Override
    public long resourceBytes() {
        return resourceBytes;
    }

    public int classId() {
        return classId;
    }

    public State state() {
        return state;
    }

    public VmClassValue base() {
        return base;
    }

    public List<VmClassValue> mro() {
        return mro;
    }

    public List<Field> fields() {
        return Collections.unmodifiableList(fields);
    }

    Field addField(String name, int visibility, int slot) {
        Field field = new Field(this, name, visibility, slot);
        fields.add(field);
        return field;
    }

    VmModuleView moduleView() {
        return moduleView;
    }

    PbcModule.ClassRecord record() {
        return record;
    }

    Map<String, Value> classAttributes() {
        return classAttributes;
    }

    Map<String, VmClosure> instanceMethods() {
        return instanceMethods;
    }

    Map<String, VmClosure> staticMethods() {
        return staticMethods;
    }

    Map<String, VmClosure> propertyGetters() {
        return propertyGetters;
    }

    Map<String, VmClosure> propertySetters() {
        return propertySetters;
    }

    void markReady() {
        if (state == State.BUILDING) {
            state = State.READY;
        }
    }

    void fail() {
        if (state == State.BUILDING) {
            state = State.FAILED;
        }
    }

    boolean isSubclassOf(VmClassValue ancestor) {
        for (VmClassValue candidate : mro) {
            if (candidate == ancestor) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void collectReferences(ManagedHeap.ReferenceSink sink) {
        sink.accept(base);
        for (VmClassValue candidate : mro) {
            sink.accept(candidate);
        }
        for (Field field : fields) {
            sink.accept(field.owner());
        }
        for (Value value : classAttributes.values()) {
            sink.accept(value);
        }
        for (VmClosure closure : instanceMethods.values()) {
            sink.accept(closure);
        }
        for (VmClosure closure : staticMethods.values()) {
            sink.accept(closure);
        }
        for (VmClosure closure : propertyGetters.values()) {
            sink.accept(closure);
        }
        for (VmClosure closure : propertySetters.values()) {
            sink.accept(closure);
        }
    }
}
