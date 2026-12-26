package dev.powerup.blueprint.editor;

public record BlueprintGraphCodecLimits(int maxRecordBytes, int maxNodes, int maxConnections, int maxPins,
                                        int maxMetadataEntries, int maxStringBytes, double maxPositionCoordinate) {
    public BlueprintGraphCodecLimits {
        if (maxRecordBytes <= 0 || maxNodes <= 0 || maxConnections <= 0 || maxPins <= 0 || maxMetadataEntries <= 0
                || maxStringBytes <= 0 || !Double.isFinite(maxPositionCoordinate) || maxPositionCoordinate <= 0) {
            throw new IllegalArgumentException("Invalid Blueprint graph codec limits");
        }
    }

    public static BlueprintGraphCodecLimits defaults() {
        return new BlueprintGraphCodecLimits(16_000, 256, 512, 2_048, 64, 4_096, 1_000_000);
    }
}
