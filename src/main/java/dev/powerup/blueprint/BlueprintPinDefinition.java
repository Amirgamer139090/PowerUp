package dev.powerup.blueprint;

import java.util.Objects;

public record BlueprintPinDefinition(BlueprintIdentifier id, String displayName, BlueprintPinDirection direction,
                                     String dataType, BlueprintPinDefinitionCardinality cardinality, boolean required,
                                     String defaultValue, BlueprintPinKind kind) {
    private static final int MAX_DISPLAY_NAME = 128;
    private static final int MAX_DEFAULT_VALUE = 1_024;

    public BlueprintPinDefinition {
        Objects.requireNonNull(id, "id");
        if (!id.isValid()) {
            throw new IllegalArgumentException("Invalid pin definition identifier");
        }
        requireText(displayName, MAX_DISPLAY_NAME, "displayName");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(cardinality, "cardinality");
        Objects.requireNonNull(kind, "kind");
        if (!BlueprintTypeIdentifier.isValid(dataType, 256)) {
            throw new IllegalArgumentException("Invalid pin data type");
        }
        if (kind == BlueprintPinKind.EXECUTION_FLOW
                && !BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE.equals(dataType)) {
            throw new IllegalArgumentException("Execution-flow pins require the execution data type");
        }
        if (kind == BlueprintPinKind.DATA && BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE.equals(dataType)) {
            throw new IllegalArgumentException("The execution data type is reserved for flow pins");
        }
        if (defaultValue != null) {
            if (direction != BlueprintPinDirection.INPUT || cardinality != BlueprintPinDefinitionCardinality.SINGLE
                    || kind != BlueprintPinKind.DATA) {
                throw new IllegalArgumentException("Defaults are only supported for single data inputs");
            }
            if (defaultValue.length() > MAX_DEFAULT_VALUE || containsControl(defaultValue)) {
                throw new IllegalArgumentException("Invalid pin default value");
            }
        }
    }

    public BlueprintPinCardinality graphCardinality() {
        if (direction == BlueprintPinDirection.INPUT && required && defaultValue == null
                && cardinality == BlueprintPinDefinitionCardinality.SINGLE) {
            return BlueprintPinCardinality.ONE;
        }
        if (cardinality == BlueprintPinDefinitionCardinality.MULTIPLE) {
            return BlueprintPinCardinality.MANY;
        }
        return BlueprintPinCardinality.ZERO_OR_ONE;
    }

    private static void requireText(String value, int maximum, String name) {
        if (value == null || value.isBlank() || value.length() > maximum || containsControl(value)) {
            throw new IllegalArgumentException("Invalid " + name);
        }
    }

    private static boolean containsControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}
