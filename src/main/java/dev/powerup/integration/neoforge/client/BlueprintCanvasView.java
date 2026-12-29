package dev.powerup.integration.neoforge.client;

import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.editor.BlueprintCanvasTransform;
import dev.powerup.blueprint.editor.BlueprintEditor;
import dev.powerup.blueprint.editor.BlueprintEditorLayout;
import java.util.Map;
import java.util.Objects;

public record BlueprintCanvasView(BlueprintEditor editor, BlueprintEditorLayout layout,
                                  BlueprintCanvasTransform transform, Map<String, BlueprintPosition> dragPositions,
                                  boolean gridVisible) {
    public BlueprintCanvasView {
        Objects.requireNonNull(editor, "editor");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(transform, "transform");
        dragPositions = dragPositions == null ? Map.of() : dragPositions;
    }

    public BlueprintPosition position(BlueprintNode node) {
        return dragPositions.getOrDefault(node.id().value(), node.position());
    }
}
