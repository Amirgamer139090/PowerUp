package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintGraph;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record BlueprintEditorOperationResult(boolean success, Optional<BlueprintGraph> graph,
                                            List<BlueprintDiagnostic> diagnostics) {
    public BlueprintEditorOperationResult {
        graph = Objects.requireNonNull(graph, "graph");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        if (!success && graph.isPresent()) {
            throw new IllegalArgumentException("A failed editor operation cannot publish a graph");
        }
    }

    public static BlueprintEditorOperationResult success(BlueprintGraph graph) {
        return new BlueprintEditorOperationResult(true, Optional.of(Objects.requireNonNull(graph, "graph")), List.of());
    }

    public static BlueprintEditorOperationResult success(BlueprintGraph graph, List<BlueprintDiagnostic> diagnostics) {
        return new BlueprintEditorOperationResult(true, Optional.of(Objects.requireNonNull(graph, "graph")), diagnostics);
    }

    public static BlueprintEditorOperationResult failure(List<BlueprintDiagnostic> diagnostics) {
        return new BlueprintEditorOperationResult(false, Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return success;
    }

    public BlueprintGraph graphOrThrow() {
        return graph.orElseThrow(() -> new IllegalStateException("Editor operation did not produce a graph"));
    }
}
