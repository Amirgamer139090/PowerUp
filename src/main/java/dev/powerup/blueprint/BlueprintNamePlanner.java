package dev.powerup.blueprint;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class BlueprintNamePlanner {
    private final Set<String> usedNames = new HashSet<>();
    private final int maximumLength;
    private int counter;

    BlueprintNamePlanner(BlueprintGraph graph, int maximumLength) {
        this.maximumLength = maximumLength;
        collect(graph.id() == null ? null : graph.id().value());
        collectMetadata(graph.metadata());
        for (BlueprintNode node : graph.nodes()) {
            collect(node.id() == null ? null : node.id().value());
            collect(node.nodeType());
            collectMetadata(node.metadata());
            for (BlueprintPin pin : node.pins()) {
                collect(pin.id() == null ? null : pin.id().value());
                collect(pin.dataType());
            }
        }
        for (BlueprintConnection connection : graph.connections()) {
            collect(connection.id() == null ? null : connection.id().value());
            collect(connection.sourceNodeId() == null ? null : connection.sourceNodeId().value());
            collect(connection.sourcePinId() == null ? null : connection.sourcePinId().value());
            collect(connection.destinationNodeId() == null ? null : connection.destinationNodeId().value());
            collect(connection.destinationPinId() == null ? null : connection.destinationPinId().value());
        }
    }

    String create(BlueprintCompilationContext context, BlueprintCompilationContext.NodeContext node) {
        while (true) {
            context.work();
            String candidate = "__blueprint_tmp_" + counter++;
            if (candidate.length() > maximumLength) {
                return context.fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT,
                        "Generated identifier length limit exceeded", "node=" + context.value(node.node().id()));
            }
            if (usedNames.add(candidate)) {
                return candidate;
            }
        }
    }

    private void collectMetadata(BlueprintMetadata metadata) {
        if (metadata == null) {
            return;
        }
        for (Map.Entry<String, String> entry : metadata.entries().entrySet()) {
            collect(entry.getKey());
            collect(entry.getValue());
        }
    }

    private void collect(String value) {
        if (value != null) {
            usedNames.add(value);
        }
    }
}
