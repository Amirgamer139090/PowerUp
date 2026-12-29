package dev.powerup.blueprint.editor;

public record BlueprintEditorLimits(int maxNodes, int maxConnections, int maxPins, int maxHistory,
                                    int maxDiagnostics, int maxGraphBytes, int maxProgramNameLength,
                                    double maxPositionCoordinate, double minZoom, double maxZoom) {
    public BlueprintEditorLimits {
        if (maxNodes <= 0 || maxConnections <= 0 || maxPins <= 0 || maxHistory <= 0 || maxDiagnostics <= 0
                || maxGraphBytes <= 0 || maxProgramNameLength <= 0 || !Double.isFinite(maxPositionCoordinate)
                || maxPositionCoordinate <= 0 || !Double.isFinite(minZoom) || !Double.isFinite(maxZoom)
                || minZoom <= 0 || maxZoom < minZoom) {
            throw new IllegalArgumentException("Invalid Blueprint editor limits");
        }
    }

    public static BlueprintEditorLimits defaults() {
        return new BlueprintEditorLimits(256, 512, 2_048, 64, 128, 16_000, 128, 1_000_000, 0.25, 4.0);
    }
}
