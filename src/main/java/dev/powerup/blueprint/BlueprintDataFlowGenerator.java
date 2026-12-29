package dev.powerup.blueprint;

import dev.powerup.language.ast.Ast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BlueprintDataFlowGenerator {
    private final BlueprintCompilationContext context;
    private final Map<BlueprintCompilationContext.PinKey, Ast.Name> available = new HashMap<>();
    private final List<Ast.Statement> assignments = new ArrayList<>();
    private final Set<BlueprintCompilationContext.PinKey> resolving = new HashSet<>();

    BlueprintDataFlowGenerator(BlueprintCompilationContext context, Map<BlueprintCompilationContext.PinKey, Ast.Name> available) {
        this.context = context;
        this.available.putAll(available);
    }

    Ast.Expression resolveInput(BlueprintCompilationContext.NodeContext node, BlueprintPinDefinition input, int depth) {
        if (depth > context.limits.maxExpressionDepth()) {
            context.fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Expression depth limit exceeded",
                    "node=" + context.value(node.node().id()) + ";limit=" + context.limits.maxExpressionDepth());
        }
        BlueprintCompilationContext.PinKey destination = new BlueprintCompilationContext.PinKey(
                node.node().id().value(), input.id().value());
        List<BlueprintConnection> connections = context.dataIncoming.get(destination);
        if (connections == null || connections.isEmpty()) {
            if (input.defaultValue() != null) {
                return BlueprintAstSupport.literal(input.defaultValue(), input.dataType(), node);
            }
            return context.fail(BlueprintCompilerDiagnosticCodes.MISSING_DATA_DEPENDENCY,
                    "Required data input is not connected", "node=" + context.value(node.node().id()) + ";pin="
                            + input.id().value());
        }
        if (connections.size() != 1) {
            return context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_DATA_DEPENDENCY,
                    "Data input has multiple source connections", "node=" + context.value(node.node().id()) + ";pin="
                            + input.id().value());
        }
        BlueprintConnection connection = connections.get(0);
        BlueprintCompilationContext.NodeContext source = context.nodesById.get(
                BlueprintCompilationContext.value(connection.sourceNodeId()));
        BlueprintPinDefinition sourcePin = source == null ? null
                : source.definitionPins().get(BlueprintCompilationContext.value(connection.sourcePinId()));
        if (source == null || sourcePin == null || sourcePin.kind() != BlueprintPinKind.DATA
                || sourcePin.direction() != BlueprintPinDirection.OUTPUT) {
            return context.fail(BlueprintCompilerDiagnosticCodes.MISSING_DATA_DEPENDENCY,
                    "Data connection has no supported source output", "node=" + context.value(node.node().id()));
        }
        return resolveOutput(source, sourcePin, depth + 1);
    }

    Ast.Expression resolveOutput(BlueprintCompilationContext.NodeContext node, BlueprintPinDefinition output, int depth) {
        BlueprintCompilationContext.PinKey key = new BlueprintCompilationContext.PinKey(node.node().id().value(),
                output.id().value());
        Ast.Name existing = available.get(key);
        if (existing != null) {
            return existing;
        }
        if (!resolving.add(key)) {
            return context.fail(BlueprintCompilerDiagnosticCodes.DATA_CYCLE, "Unsupported data dependency cycle",
                    "node=" + key.nodeId() + ";pin=" + key.pinId());
        }
        if (depth > context.limits.maxExpressionDepth()) {
            return context.fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Expression depth limit exceeded",
                    "node=" + key.nodeId() + ";limit=" + context.limits.maxExpressionDepth());
        }
        context.work();
        Ast.Expression value;
        switch (node.node().nodeType()) {
            case "powerup:constant/integer", "powerup:constant/boolean", "powerup:constant/string" -> {
                value = context.constantExpressions.get(node.node().id().value());
                if (value == null) {
                    value = context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                            "Constant expression is unavailable", "node=" + key.nodeId());
                }
            }
            case "powerup:math/add", "powerup:math/subtract", "powerup:math/multiply", "powerup:math/divide" -> {
                Ast.Expression left = resolveInput(node, requiredPin(node, "a"), depth + 1);
                Ast.Expression right = resolveInput(node, requiredPin(node, "b"), depth + 1);
                Ast.BinaryOperator operator = BlueprintAstSupport.arithmeticOperator(node.node().nodeType());
                if (operator == null) {
                    value = context.fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_NODE_TYPE,
                            "Unsupported arithmetic node", "node=" + key.nodeId());
                } else {
                    value = new Ast.BinaryExpression(left, operator, right, node.location());
                }
            }
            case "powerup:logic/compare" -> {
                Ast.Expression left = resolveInput(node, requiredPin(node, "a"), depth + 1);
                Ast.Expression right = resolveInput(node, requiredPin(node, "b"), depth + 1);
                Ast.ComparisonOperator operator = context.comparisonOperators.get(node.node().id().value());
                if (operator == null) {
                    value = context.fail(BlueprintCompilerDiagnosticCodes.INVALID_COMPARISON_OPERATOR,
                            "Comparison operator is unavailable", "node=" + key.nodeId());
                } else {
                    value = new Ast.ComparisonExpression(left, operator, right, node.location());
                }
            }
            default -> {
                if (node.node().nodeType().startsWith("powerup:device/")) {
                    String metadataModule = node.definition().metadata().entries().get("module");
                    String metadataFunction = node.definition().metadata().entries().get("function");
                    if (metadataModule == null || metadataFunction == null) {
                        value = context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                                "Device node is missing module or function metadata", "node=" + key.nodeId());
                    } else {
                        List<Ast.Expression> args = new ArrayList<>();
                        for (BlueprintPinDefinition input : node.definition().inputPins()) {
                            if (input.kind() == BlueprintPinKind.DATA
                                    && input.direction() == BlueprintPinDirection.INPUT) {
                                args.add(resolveInput(node, input, depth + 1));
                            }
                        }
                        value = BlueprintAstSupport.deviceCall(metadataModule, metadataFunction, args,
                                node.location());
                    }
                } else {
                    value = context.fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_NODE_TYPE,
                            "Unsupported data node", "node=" + key.nodeId());
                }
            }
        }
        String temporary = context.names().create(context, node);
        Ast.Name target = new Ast.Name(temporary, node.location());
        Ast.Assignment assignment = new Ast.Assignment(target, value, node.location());
        context.track(assignment);
        assignments.add(assignment);
        Ast.Name reference = new Ast.Name(temporary, node.location());
        available.put(key, reference);
        resolving.remove(key);
        return reference;
    }

    Map<BlueprintCompilationContext.PinKey, Ast.Name> available() {
        return new HashMap<>(available);
    }

    List<Ast.Statement> assignments() {
        return List.copyOf(assignments);
    }

    private BlueprintPinDefinition requiredPin(BlueprintCompilationContext.NodeContext node, String id) {
        BlueprintPinDefinition pin = node.definition().pin(id).orElse(null);
        if (pin == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.MISSING_DATA_DEPENDENCY,
                    "Required pin definition is missing: " + id, "node=" + context.value(node.node().id()));
        }
        return pin;
    }
}
