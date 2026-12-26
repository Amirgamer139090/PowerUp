package dev.powerup.blueprint;

public record BlueprintValidationLimits(int maxGraphs, int maxNodes, int maxPins, int maxPinsPerNode,
                                        int maxConnections, int maxMetadataEntries, int maxMetadataKeyBytes,
                                        int maxMetadataValueBytes, int maxIdentifierBytes,
                                        int maxTypeIdentifierBytes, double maxPositionCoordinate) {
    public BlueprintValidationLimits {
        if (maxGraphs < 0 || maxNodes < 0 || maxPins < 0 || maxPinsPerNode < 0 || maxConnections < 0
                || maxMetadataEntries < 0 || maxMetadataKeyBytes < 0 || maxMetadataValueBytes < 0
                || maxIdentifierBytes < 0 || maxTypeIdentifierBytes < 0 || !Double.isFinite(maxPositionCoordinate)
                || maxPositionCoordinate < 0) {
            throw new IllegalArgumentException("Blueprint validation limits must be non-negative and finite");
        }
    }

    public static BlueprintValidationLimits defaults() {
        return new BlueprintValidationLimits(128, 1_024, 8_192, 256, 8_192, 64, 256, 4_096, 64, 256,
                1_000_000);
    }
}
