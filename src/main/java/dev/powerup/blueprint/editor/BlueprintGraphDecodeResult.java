package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintGraph;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record BlueprintGraphDecodeResult(Optional<BlueprintGraph> graph, List<BlueprintDiagnostic> diagnostics) {
    public BlueprintGraphDecodeResult {
        graph = Objects.requireNonNull(graph, "graph");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static BlueprintGraphDecodeResult success(BlueprintGraph graph) {
        return new BlueprintGraphDecodeResult(Optional.of(Objects.requireNonNull(graph, "graph")), List.of());
    }

    public static BlueprintGraphDecodeResult failure(List<BlueprintDiagnostic> diagnostics) {
        return new BlueprintGraphDecodeResult(Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return graph.isPresent() && diagnostics.isEmpty();
    }

    public BlueprintGraph graphOrThrow() {
        return graph.orElseThrow(() -> new IllegalStateException("Blueprint graph decoding failed"));
    }
}
