package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintGraph;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public record BlueprintEditorState(BlueprintGraph graph, Set<String> selectedNodeIds, Set<String> selectedConnectionIds,
                                   BlueprintViewport viewport, BlueprintPinRef pendingConnection, boolean dirty,
                                   List<BlueprintDiagnostic> diagnostics, long revision, boolean canUndo, boolean canRedo) {
    public BlueprintEditorState {
        Objects.requireNonNull(graph, "graph");
        selectedNodeIds = immutableStrings(selectedNodeIds, "selectedNodeIds");
        selectedConnectionIds = immutableStrings(selectedConnectionIds, "selectedConnectionIds");
        Objects.requireNonNull(viewport, "viewport");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        if (revision < 0) {
            throw new IllegalArgumentException("Editor revision must be non-negative");
        }
    }

    private static Set<String> immutableStrings(Set<String> values, String name) {
        Objects.requireNonNull(values, name);
        return Collections.unmodifiableSet(new TreeSet<>(values));
    }
}
