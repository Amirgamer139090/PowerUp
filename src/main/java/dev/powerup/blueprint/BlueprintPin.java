package dev.powerup.blueprint;

public record BlueprintPin(BlueprintIdentifier id, BlueprintPinDirection direction, String dataType,
                           BlueprintPinCardinality cardinality) {
}
