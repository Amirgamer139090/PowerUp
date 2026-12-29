package dev.powerup.blueprint;

public record BlueprintConnection(BlueprintIdentifier id, BlueprintIdentifier sourceNodeId,
                                  BlueprintIdentifier sourcePinId, BlueprintIdentifier destinationNodeId,
                                  BlueprintIdentifier destinationPinId) {
}
