package dev.powerup.blueprint;

public record BlueprintPosition(double x, double y) {
    public static BlueprintPosition of(double x, double y) {
        return new BlueprintPosition(x, y);
    }

    public boolean isFinite() {
        return Double.isFinite(x) && Double.isFinite(y);
    }
}
