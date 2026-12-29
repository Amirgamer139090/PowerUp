package dev.powerup.hardware;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

public final class HardwareComponentInstance {
    private final UUID id;
    private final HardwareModelKey modelKey;
    private final Optional<HardwareModel> model;
    private final HardwareModelReferenceStatus referenceStatus;
    private final Optional<String> customName;
    private final Optional<UUID> owner;
    private final HardwareManufacturingMetadata manufacturing;
    private final HardwareComponentInstanceState state;

    public HardwareComponentInstance(UUID id, HardwareModelKey modelKey, Optional<HardwareModel> model,
                                     HardwareModelReferenceStatus referenceStatus, Optional<String> customName,
                                     Optional<UUID> owner, HardwareManufacturingMetadata manufacturing,
                                     HardwareComponentInstanceState state) {
        this.id = Objects.requireNonNull(id, "id");
        this.modelKey = Objects.requireNonNull(modelKey, "modelKey");
        this.model = Objects.requireNonNull(model, "model");
        this.referenceStatus = Objects.requireNonNull(referenceStatus, "referenceStatus");
        this.customName = Objects.requireNonNull(customName, "customName").map(HardwareComponentInstance::requireCustomName);
        this.owner = Objects.requireNonNull(owner, "owner");
        this.manufacturing = Objects.requireNonNull(manufacturing, "manufacturing");
        this.state = Objects.requireNonNull(state, "state");
        if (model.isPresent() && !modelKey.equals(model.get().key())) {
            throw new IllegalArgumentException("Instance model reference does not match its model");
        }
        if (referenceStatus == HardwareModelReferenceStatus.RESOLVED
                && (model.isEmpty() || model.get().obsolete())
                || referenceStatus == HardwareModelReferenceStatus.OBSOLETE_REVISION
                && (model.isEmpty() || !model.get().obsolete())
                || (referenceStatus == HardwareModelReferenceStatus.UNKNOWN_MODEL
                || referenceStatus == HardwareModelReferenceStatus.UNSUPPORTED_REVISION) && model.isPresent()) {
            throw new IllegalArgumentException("Instance model resolution state is inconsistent");
        }
        if (model.isPresent() && state.condition() > model.get().physical().conditionLimit()) {
            throw new IllegalArgumentException("Instance condition exceeds the model condition limit");
        }
    }

    public static HardwareComponentInstance create(HardwareModel model) {
        return create(model, Optional.empty(), Optional.empty(),
                new HardwareManufacturingMetadata(model.manufacturer(), "stage1", Optional.empty()));
    }

    public static HardwareComponentInstance create(HardwareModel model, HardwareManufacturingMetadata manufacturing) {
        return create(model, Optional.empty(), Optional.empty(), manufacturing);
    }

    public static HardwareComponentInstance create(HardwareModel model, String customName, UUID owner,
                                                   HardwareManufacturingMetadata manufacturing) {
        return create(model, Optional.ofNullable(customName), Optional.ofNullable(owner), manufacturing);
    }

    public static HardwareComponentInstance create(HardwareModel model, Optional<String> customName,
                                                   Optional<UUID> owner, HardwareManufacturingMetadata manufacturing) {
        Objects.requireNonNull(model, "model");
        if (model.obsolete()) {
            throw new IllegalArgumentException("Cannot manufacture an obsolete hardware model");
        }
        return new HardwareComponentInstance(UUID.randomUUID(), model.key(), Optional.of(model),
                HardwareModelReferenceStatus.RESOLVED, customName, owner, manufacturing,
                new HardwareComponentInstanceState(model.physical().conditionLimit()));
    }

    public UUID id() {
        return id;
    }

    public UUID instanceId() {
        return id;
    }

    public HardwareModelKey modelKey() {
        return modelKey;
    }

    public String modelId() {
        return modelKey.modelId();
    }

    public int revision() {
        return modelKey.revision();
    }

    public Optional<HardwareModel> model() {
        return model;
    }

    public HardwareModelReferenceStatus referenceStatus() {
        return referenceStatus;
    }

    public Optional<String> customName() {
        return customName;
    }

    public Optional<UUID> owner() {
        return owner;
    }

    public HardwareManufacturingMetadata manufacturing() {
        return manufacturing;
    }

    public HardwareComponentInstanceState state() {
        return state;
    }

    public int condition() {
        return state.condition();
    }

    public OptionalInt conditionLimit() {
        return model.isPresent() ? OptionalInt.of(model.get().physical().conditionLimit()) : OptionalInt.empty();
    }

    public HardwareComponentInstance withCustomName(Optional<String> newName) {
        return new HardwareComponentInstance(id, modelKey, model, referenceStatus, newName, owner, manufacturing, state);
    }

    public HardwareComponentInstance withCustomName(String newName) {
        return withCustomName(Optional.ofNullable(newName));
    }

    public HardwareComponentInstance withOwner(Optional<UUID> newOwner) {
        return new HardwareComponentInstance(id, modelKey, model, referenceStatus, customName, newOwner, manufacturing,
                state);
    }

    public HardwareComponentInstance withOwner(UUID newOwner) {
        return withOwner(Optional.ofNullable(newOwner));
    }

    public HardwareComponentInstance withState(HardwareComponentInstanceState newState) {
        return new HardwareComponentInstance(id, modelKey, model, referenceStatus, customName, owner, manufacturing,
                newState);
    }

    public HardwareComponentInstance withCondition(int condition) {
        return withState(new HardwareComponentInstanceState(condition));
    }

    public boolean isOperational() {
        return referenceStatus == HardwareModelReferenceStatus.RESOLVED && condition() > 0;
    }

    public static String requireCustomName(String value) {
        Objects.requireNonNull(value, "customName");
        if (value.isBlank() || value.strip().length() != value.length()
                || value.codePointCount(0, value.length()) > 64
                || value.getBytes(StandardCharsets.UTF_8).length > 256) {
            throw new IllegalArgumentException("Custom name must contain 1 to 64 code points and at most 256 UTF-8 bytes");
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException("Custom name contains a control character");
            }
        }
        return value;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof HardwareComponentInstance that && id.equals(that.id) && modelKey.equals(that.modelKey)
                && model.equals(that.model) && referenceStatus == that.referenceStatus && customName.equals(that.customName)
                && owner.equals(that.owner) && manufacturing.equals(that.manufacturing) && state.equals(that.state);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, modelKey, model, referenceStatus, customName, owner, manufacturing, state);
    }

    @Override
    public String toString() {
        return "HardwareComponentInstance[id=" + id + ", model=" + modelKey + ", customName=" + customName + "]";
    }
}
