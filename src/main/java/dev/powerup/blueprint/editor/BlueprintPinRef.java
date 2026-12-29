package dev.powerup.blueprint.editor;

import java.util.Objects;

public record BlueprintPinRef(String nodeId, String pinId) {
    public BlueprintPinRef {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(pinId, "pinId");
        if (nodeId.isEmpty() || pinId.isEmpty()) {
            throw new IllegalArgumentException("Pin reference identifiers must not be empty");
        }
    }
}
