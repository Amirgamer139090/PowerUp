package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintGraph;
import java.util.List;
import java.util.Objects;

public record BlueprintGraphSnapshot(BlueprintGraph graph, long revision, String programName,
                                     List<BlueprintDiagnostic> diagnostics) {
    public BlueprintGraphSnapshot {
        Objects.requireNonNull(graph, "graph");
        if (revision < 0) {
            throw new IllegalArgumentException("Graph revision must be non-negative");
        }
        programName = Objects.requireNonNull(programName, "programName");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }
}
