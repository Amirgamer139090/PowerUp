package dev.powerup.blueprint;

import dev.powerup.language.ast.Ast;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BlueprintSemanticAnalyzer {
    private static final Set<String> SUPPORTED_TYPES = Set.of("powerup:control/entry", "powerup:control/end",
            "powerup:constant/integer", "powerup:constant/boolean", "powerup:constant/string", "powerup:math/add",
            "powerup:math/subtract", "powerup:math/multiply", "powerup:math/divide", "powerup:logic/compare",
            "powerup:control/branch", "powerup:control/sequence");
    private final BlueprintCompilationContext context;

    BlueprintSemanticAnalyzer(BlueprintCompilationContext context) {
        this.context = context;
    }

    void analyze() {
        validateSupportedTypes();
        validateConfigurations();
        analyzeDataDependencies();
    }

    private void validateSupportedTypes() {
        for (BlueprintNode node : context.graph.nodes()) {
            context.work();
            if (!SUPPORTED_TYPES.contains(node.nodeType()) && !node.nodeType().startsWith("powerup:device/")) {
                context.fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_NODE_TYPE,
                        "Node type is not supported by the Blueprint compiler: " + node.nodeType(),
                        "node=" + context.value(node.id()));
            }
        }
    }

    private void validateConfigurations() {
        for (BlueprintNode node : context.graph.nodes()) {
            context.work();
            BlueprintCompilationContext.NodeContext nodeContext = context.nodesById.get(node.id().value());
            switch (node.nodeType()) {
                case "powerup:constant/integer", "powerup:constant/boolean", "powerup:constant/string" -> {
                    String raw = node.metadata().entries().get("value");
                    if (raw == null) {
                        context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                                "Constant node requires metadata value", "node=" + context.value(node.id()));
                    }
                    BlueprintPinDefinition output = dataOutput(nodeContext);
                    context.constantExpressions.put(node.id().value(),
                            BlueprintAstSupport.literal(raw, output.dataType(), nodeContext));
                }
                case "powerup:logic/compare" -> {
                    String operator = node.metadata().entries().get("operator");
                    if (operator == null) {
                        context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                                "Comparison node requires metadata operator", "node=" + context.value(node.id()));
                    }
                    Ast.ComparisonOperator comparisonOperator = BlueprintAstSupport.comparisonOperator(operator);
                    if (comparisonOperator == null) {
                        context.fail(BlueprintCompilerDiagnosticCodes.INVALID_COMPARISON_OPERATOR,
                                "Unsupported comparison operator: " + operator, "node=" + context.value(node.id()));
                    }
                    context.comparisonOperators.put(node.id().value(), comparisonOperator);
                }
                case "powerup:control/branch" -> validateBranchInputs(nodeContext);
                default -> {
                    if (node.nodeType().startsWith("powerup:device/")) {
                        String module = nodeContext.definition().metadata().entries().get("module");
                        String function = nodeContext.definition().metadata().entries().get("function");
                        if (module == null || !module.startsWith("powerup.") || function == null || function.isBlank()) {
                            context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                                    "Device node requires valid module and function metadata",
                                    "node=" + context.value(node.id()));
                        }
                    }
                }
            }
            for (BlueprintPinDefinition pin : nodeContext.definition().pins()) {
                if (pin.direction() == BlueprintPinDirection.INPUT && pin.defaultValue() != null) {
                    BlueprintAstSupport.literal(pin.defaultValue(), pin.dataType(), nodeContext);
                }
            }
        }
    }

    private void validateBranchInputs(BlueprintCompilationContext.NodeContext nodeContext) {
        for (String pinId : List.of("if-true", "if-false")) {
            List<BlueprintConnection> connections = context.dataIncoming.get(
                    new BlueprintCompilationContext.PinKey(nodeContext.node().id().value(), pinId));
            if (connections != null && !connections.isEmpty()) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                        "Branch data inputs are not supported by flow lowering: " + pinId,
                        "node=" + context.value(nodeContext.node().id()));
            }
        }
    }

    private void analyzeDataDependencies() {
        Map<BlueprintCompilationContext.PinKey, Set<BlueprintCompilationContext.PinKey>> dependencies = new HashMap<>();
        for (BlueprintNode node : context.graph.nodes()) {
            BlueprintCompilationContext.NodeContext nodeContext = context.nodesById.get(node.id().value());
            for (BlueprintPinDefinition output : nodeContext.definition().pins()) {
                if (output.kind() == BlueprintPinKind.DATA && output.direction() == BlueprintPinDirection.OUTPUT) {
                    dependencies.computeIfAbsent(key(nodeContext, output), ignored -> new LinkedHashSet<>());
                }
            }
        }
        for (BlueprintNode node : context.graph.nodes()) {
            BlueprintCompilationContext.NodeContext nodeContext = context.nodesById.get(node.id().value());
            for (BlueprintPinDefinition input : nodeContext.definition().pins()) {
                if (input.kind() != BlueprintPinKind.DATA || input.direction() != BlueprintPinDirection.INPUT) {
                    continue;
                }
                List<BlueprintConnection> connections = context.dataIncoming.get(key(nodeContext, input));
                if (connections == null) {
                    continue;
                }
                for (BlueprintConnection connection : connections) {
                    context.work();
                    BlueprintCompilationContext.NodeContext source = context.nodesById.get(
                            BlueprintCompilationContext.value(connection.sourceNodeId()));
                    BlueprintPinDefinition sourcePin = source == null ? null
                            : source.definitionPins().get(BlueprintCompilationContext.value(connection.sourcePinId()));
                    if (sourcePin == null || sourcePin.kind() != BlueprintPinKind.DATA
                            || sourcePin.direction() != BlueprintPinDirection.OUTPUT) {
                        context.fail(BlueprintCompilerDiagnosticCodes.MISSING_DATA_DEPENDENCY,
                                "Data connection has no supported source output",
                                "node=" + context.value(node.id()));
                    }
                    BlueprintCompilationContext.PinKey sourceKey = key(source, sourcePin);
                    if (!dependencies.containsKey(sourceKey)) {
                        context.fail(BlueprintCompilerDiagnosticCodes.MISSING_DATA_DEPENDENCY,
                                "Data source output is not present", "node=" + context.value(node.id()));
                    }
                    for (BlueprintPinDefinition output : nodeContext.definition().pins()) {
                        if (output.kind() == BlueprintPinKind.DATA
                                && output.direction() == BlueprintPinDirection.OUTPUT) {
                            dependencies.get(key(nodeContext, output)).add(sourceKey);
                        }
                    }
                }
            }
        }
        List<BlueprintCompilationContext.PinKey> keys = new ArrayList<>(dependencies.keySet());
        keys.sort(Comparator.comparing(BlueprintCompilationContext.PinKey::nodeId)
                .thenComparing(BlueprintCompilationContext.PinKey::pinId));
        Map<BlueprintCompilationContext.PinKey, Integer> colors = new HashMap<>();
        for (BlueprintCompilationContext.PinKey key : keys) {
            visit(key, dependencies, colors, 0);
        }
    }

    private void visit(BlueprintCompilationContext.PinKey key,
                       Map<BlueprintCompilationContext.PinKey, Set<BlueprintCompilationContext.PinKey>> dependencies,
                       Map<BlueprintCompilationContext.PinKey, Integer> colors, int depth) {
        if (depth > context.limits.maxExpressionDepth()) {
            context.fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Data dependency depth limit exceeded",
                    "pin=" + key.pinId() + ";limit=" + context.limits.maxExpressionDepth());
        }
        int color = colors.getOrDefault(key, 0);
        if (color == 1) {
            context.fail(BlueprintCompilerDiagnosticCodes.DATA_CYCLE, "Unsupported data dependency cycle",
                    "node=" + key.nodeId() + ";pin=" + key.pinId());
        }
        if (color == 2) {
            return;
        }
        context.work();
        colors.put(key, 1);
        for (BlueprintCompilationContext.PinKey dependency : dependencies.getOrDefault(key, Set.of())) {
            if (!dependencies.containsKey(dependency)) {
                context.fail(BlueprintCompilerDiagnosticCodes.MISSING_DATA_DEPENDENCY,
                        "Data dependency is missing", "node=" + key.nodeId());
            }
            visit(dependency, dependencies, colors, depth + 1);
        }
        colors.put(key, 2);
    }

    private BlueprintPinDefinition dataOutput(BlueprintCompilationContext.NodeContext nodeContext) {
        return nodeContext.definition().pins().stream()
                .filter(pin -> pin.kind() == BlueprintPinKind.DATA && pin.direction() == BlueprintPinDirection.OUTPUT)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Constant has no data output"));
    }

    private static BlueprintCompilationContext.PinKey key(BlueprintCompilationContext.NodeContext node,
                                                           BlueprintPinDefinition pin) {
        return new BlueprintCompilationContext.PinKey(node.node().id().value(), pin.id().value());
    }
}
