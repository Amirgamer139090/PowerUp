package dev.powerup.blueprint.editor;

public record BlueprintViewport(double x, double y, double zoom) {
    public BlueprintViewport {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(zoom) || zoom <= 0) {
            throw new IllegalArgumentException("Invalid editor viewport");
        }
    }

    public static BlueprintViewport defaults() {
        return new BlueprintViewport(0, 0, 1);
    }

    public BlueprintViewport pan(double dx, double dy) {
        return new BlueprintViewport(x + dx, y + dy, zoom);
    }

    public BlueprintViewport zoomBy(double factor) {
        return new BlueprintViewport(x, y, zoom * factor);
    }
}
