package dev.powerup.blueprint.editor;

public record BlueprintEditorLayout(int width, int height, int toolbarHeight, int diagnosticsHeight,
                                    int libraryWidth, int inspectorWidth) {
    public BlueprintEditorLayout {
        if (width <= 0 || height <= 0 || toolbarHeight <= 0 || diagnosticsHeight < 0
                || libraryWidth <= 0 || inspectorWidth < 0) {
            throw new IllegalArgumentException("Invalid editor layout");
        }
    }

    public static BlueprintEditorLayout create(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid editor dimensions");
        }
        int toolbarHeight = height < 360 ? 68 : 76;
        int diagnosticsHeight = height < 360 ? 64 : 82;
        int libraryWidth = width < 640 ? 132 : width < 900 ? 176 : 210;
        int inspectorWidth = width < 560 || height < 360 ? 0 : width < 900 ? 190 : 230;
        return new BlueprintEditorLayout(width, height, toolbarHeight, diagnosticsHeight, libraryWidth, inspectorWidth);
    }

    public int canvasLeft() {
        return libraryRight() + 8;
    }

    public int canvasRight() {
        return inspectorVisible() ? inspectorLeft() - 8 : width - 8;
    }

    public int canvasTop() {
        return toolbarHeight + 8;
    }

    public int canvasBottom() {
        return Math.max(canvasTop() + 1, height - diagnosticsHeight - 8);
    }

    public int libraryLeft() {
        return 8;
    }

    public int libraryRight() {
        return libraryLeft() + libraryWidth;
    }

    public int inspectorLeft() {
        return width - 8 - inspectorWidth;
    }

    public int inspectorRight() {
        return width - 8;
    }

    public int diagnosticsTop() {
        return height - diagnosticsHeight;
    }

    public boolean inspectorVisible() {
        return inspectorWidth > 0;
    }

    public boolean inCanvas(double x, double y) {
        return x >= canvasLeft() && x < canvasRight() && y >= canvasTop() && y < canvasBottom();
    }

    public boolean inDiagnostics(double x, double y) {
        return x >= 0 && x < width && y >= diagnosticsTop() && y < height;
    }
}
