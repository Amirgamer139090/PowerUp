package dev.powerup.blueprint;

import java.util.Objects;

public record BlueprintSourceMapping(int nodeIndex, String nodeId, String nodeType) {
    public BlueprintSourceMapping {
        if (nodeIndex < 0) {
            throw new IllegalArgumentException("nodeIndex must be non-negative");
        }
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(nodeType, "nodeType");
    }
}
