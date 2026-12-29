package dev.powerup.blueprint.editor;

import java.util.Objects;

public record BlueprintCanvasTransform(double originX, double originY, BlueprintViewport viewport) {
    public BlueprintCanvasTransform {
        if (!Double.isFinite(originX) || !Double.isFinite(originY)) {
            throw new IllegalArgumentException("Canvas origin must be finite");
        }
        Objects.requireNonNull(viewport, "viewport");
    }

    public double screenX(double worldX) {
        return originX + (worldX - viewport.x()) * viewport.zoom();
    }

    public double screenY(double worldY) {
        return originY + (worldY - viewport.y()) * viewport.zoom();
    }

    public double worldX(double screenX) {
        return viewport.x() + (screenX - originX) / viewport.zoom();
    }

    public double worldY(double screenY) {
        return viewport.y() + (screenY - originY) / viewport.zoom();
    }

    public BlueprintViewport panByScreen(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) {
            throw new IllegalArgumentException("Pan delta must be finite");
        }
        return viewport.pan(-dx / viewport.zoom(), -dy / viewport.zoom());
    }

    public BlueprintViewport zoomAt(double factor, double screenX, double screenY,
                                    double minimumZoom, double maximumZoom) {
        if (!Double.isFinite(factor) || factor <= 0 || !Double.isFinite(screenX) || !Double.isFinite(screenY)
                || !Double.isFinite(minimumZoom) || !Double.isFinite(maximumZoom)
                || minimumZoom <= 0 || maximumZoom < minimumZoom) {
            throw new IllegalArgumentException("Invalid zoom transformation");
        }
        double worldX = worldX(screenX);
        double worldY = worldY(screenY);
        double zoom = Math.max(minimumZoom, Math.min(maximumZoom, viewport.zoom() * factor));
        if (!Double.isFinite(zoom) || zoom <= 0) {
            throw new IllegalArgumentException("Invalid zoom transformation");
        }
        return new BlueprintViewport(worldX - (screenX - originX) / zoom,
                worldY - (screenY - originY) / zoom, zoom);
    }

    public BlueprintViewport fit(double minimumX, double minimumY, double maximumX, double maximumY,
                                 double width, double height, double padding,
                                 double minimumZoom, double maximumZoom) {
        if (!Double.isFinite(minimumX) || !Double.isFinite(minimumY) || !Double.isFinite(maximumX)
                || !Double.isFinite(maximumY) || minimumX > maximumX || minimumY > maximumY
                || !Double.isFinite(width) || !Double.isFinite(height) || width <= 0 || height <= 0
                || !Double.isFinite(padding) || padding < 0 || padding * 2 >= width || padding * 2 >= height
                || !Double.isFinite(minimumZoom) || !Double.isFinite(maximumZoom)
                || minimumZoom <= 0 || maximumZoom < minimumZoom) {
            throw new IllegalArgumentException("Invalid fit transformation");
        }
        double availableWidth = width - padding * 2;
        double availableHeight = height - padding * 2;
        double worldWidth = Math.max(1, maximumX - minimumX);
        double worldHeight = Math.max(1, maximumY - minimumY);
        double zoom = Math.max(minimumZoom, Math.min(maximumZoom,
                Math.min(availableWidth / worldWidth, availableHeight / worldHeight)));
        double centerX = (minimumX + maximumX) / 2;
        double centerY = (minimumY + maximumY) / 2;
        return new BlueprintViewport(centerX - width / (2 * zoom), centerY - height / (2 * zoom), zoom);
    }
}
