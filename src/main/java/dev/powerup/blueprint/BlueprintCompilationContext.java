package dev.powerup.blueprint;

import dev.powerup.language.SourceLocation;
import dev.powerup.language.ast.Ast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class BlueprintCompilationContext {
    final BlueprintGraph graph;
    final BlueprintNodeRegistry registry;
    final BlueprintCompilerLimits limits;
    final Map<String, NodeContext> nodesById = new HashMap<>();
    final Map<PinKey, List<BlueprintConnection>> dataIncoming = new HashMap<>();
    final Map<String, List<FlowEdge>> flowSuccessors = new HashMap<>();
    final Map<String, List<String>> flowPredecessors = new HashMap<>();
    final Map<String, Ast.Expression> constantExpressions = new HashMap<>();
    final Map<String, Ast.ComparisonOperator> comparisonOperators = new HashMap<>();
    final List<BlueprintDiagnostic> diagnostics;
    final List<BlueprintSourceMapping> sourceMappings;
    final BlueprintNamePlanner names;
    private long work;
    private int statementCount;

    BlueprintCompilationContext(BlueprintGraph graph, BlueprintNodeRegistry registry, BlueprintCompilerLimits limits,
                                List<BlueprintDiagnostic> diagnostics, List<BlueprintSourceMapping> sourceMappings) {
        this.graph = graph;
        this.registry = registry;
        this.limits = limits;
        this.diagnostics = diagnostics;
        this.sourceMappings = sourceMappings;
        this.names = new BlueprintNamePlanner(graph, limits.maxGeneratedIdentifierLength());
        int index = 0;
        for (BlueprintNode node : graph.nodes()) {
            work();
            var definition = registry.lookup(node.nodeType());
            if (definition.isEmpty()) {
                fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_NODE_TYPE, "Node type is not registered",
                        "node=" + value(node.id()));
            }
            if (!definition.orElseThrow().version().matches(node.nodeTypeVersion())) {
                fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_NODE_TYPE, "Node definition version is unsupported",
                        "node=" + value(node.id()));
            }
            Map<String, BlueprintPinDefinition> definitionPins = new HashMap<>();
            for (BlueprintPinDefinition pin : definition.orElseThrow().pins()) {
                definitionPins.put(pin.id().value(), pin);
            }
            Map<String, BlueprintPin> instancePins = new HashMap<>();
            for (BlueprintPin pin : node.pins()) {
                instancePins.put(pin.id().value(), pin);
            }
            NodeContext context = new NodeContext(node, definition.orElseThrow(), index, Map.copyOf(definitionPins),
                    Map.copyOf(instancePins), this);
            nodesById.put(node.id().value(), context);
            sourceMappings.add(new BlueprintSourceMapping(index, node.id().value(), node.nodeType()));
            index++;
        }
        buildConnections();
    }

    private void buildConnections() {
        for (BlueprintConnection connection : graph.connections()) {
            work();
            NodeContext source = nodesById.get(value(connection.sourceNodeId()));
            NodeContext destination = nodesById.get(value(connection.destinationNodeId()));
            if (source == null || destination == null) {
                fail(BlueprintDiagnosticCodes.INVALID_GRAPH, "Connection node reference is invalid",
                        "connection=" + value(connection.id()));
            }
            BlueprintPinDefinition sourcePin = source.definitionPins().get(value(connection.sourcePinId()));
            BlueprintPinDefinition destinationPin = destination.definitionPins().get(value(connection.destinationPinId()));
            if (sourcePin == null || destinationPin == null) {
                fail(BlueprintDiagnosticCodes.INVALID_GRAPH, "Connection pin reference is invalid",
                        "connection=" + value(connection.id()));
            }
            if (sourcePin.kind() == BlueprintPinKind.EXECUTION_FLOW
                    || destinationPin.kind() == BlueprintPinKind.EXECUTION_FLOW) {
                if (sourcePin.kind() != BlueprintPinKind.EXECUTION_FLOW
                        || destinationPin.kind() != BlueprintPinKind.EXECUTION_FLOW) {
                    fail(BlueprintDiagnosticCodes.INCOMPATIBLE_PIN_KINDS,
                            "Data and execution-flow pins cannot be connected", "connection=" + value(connection.id()));
                }
                flowSuccessors.computeIfAbsent(source.node().id().value(), ignored -> new ArrayList<>())
                        .add(new FlowEdge(sourcePin.id().value(), destination.node().id().value()));
                flowPredecessors.computeIfAbsent(destination.node().id().value(), ignored -> new ArrayList<>())
                        .add(source.node().id().value());
            } else {
                dataIncoming.computeIfAbsent(new PinKey(destination.node().id().value(), destinationPin.id().value()),
                        ignored -> new ArrayList<>()).add(connection);
            }
        }
    }

    void work() {
        work++;
        if (work > limits.maxWork()) {
            fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Blueprint compilation work limit exceeded",
                    "work=" + work + ";limit=" + limits.maxWork());
        }
    }

    Ast.Statement track(Ast.Statement statement) {
        statementCount++;
        if (statementCount > limits.maxStatements()) {
            fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Generated AST statement limit exceeded",
                    "statements=" + statementCount + ";limit=" + limits.maxStatements());
        }
        return statement;
    }

    <T> T fail(String code, String message, String context) {
        BlueprintDiagnostic diagnostic = new BlueprintDiagnostic(code, message, context);
        if (diagnostics.size() >= limits.maxDiagnostics()) {
            if (diagnostics.isEmpty()) {
                diagnostics.add(diagnostic);
            } else {
                diagnostics.set(diagnostics.size() - 1,
                        new BlueprintDiagnostic(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT,
                                "Blueprint diagnostic limit exceeded", context));
            }
        } else {
            diagnostics.add(diagnostic);
        }
        throw new Abort();
    }

    BlueprintNamePlanner names() {
        return names;
    }

    List<BlueprintDiagnostic> diagnostics() {
        return diagnostics;
    }

    List<BlueprintSourceMapping> sourceMappings() {
        return sourceMappings;
    }

    static String value(BlueprintIdentifier identifier) {
        return identifier == null ? "null" : String.valueOf(identifier.value());
    }

    record NodeContext(BlueprintNode node, BlueprintNodeTypeDefinition definition, int index,
                       Map<String, BlueprintPinDefinition> definitionPins,
                       Map<String, BlueprintPin> instancePins, BlueprintCompilationContext owner) {
        SourceLocation location() {
            return location(1);
        }

        SourceLocation location(int column) {
            return new SourceLocation(index, index + 1, column);
        }
    }

    record PinKey(String nodeId, String pinId) {
    }

    record FlowEdge(String sourcePin, String targetNode) {
    }

    static final class Abort extends RuntimeException {
        private Abort() {
            super(null, null, false, false);
        }
    }
}
