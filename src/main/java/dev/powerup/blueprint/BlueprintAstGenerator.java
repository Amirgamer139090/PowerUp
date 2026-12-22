package dev.powerup.blueprint;

import dev.powerup.language.SourceLocation;
import dev.powerup.language.ast.Ast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class BlueprintAstGenerator {
    private static final String ENTRY = "powerup:control/entry";
    private static final String END = "powerup:control/end";
    private static final String BRANCH = "powerup:control/branch";
    private static final String SEQUENCE = "powerup:control/sequence";
    private final BlueprintCompilationContext context;

    BlueprintAstGenerator(BlueprintCompilationContext context) {
        this.context = context;
    }

    Ast.Program generate() {
        BlueprintCompilationContext.NodeContext entry = null;
        for (BlueprintNode node : context.graph.nodes()) {
            if (ENTRY.equals(node.nodeType())) {
                entry = context.nodesById.get(node.id().value());
                break;
            }
        }
        if (entry == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.MISSING_ENTRY, "Blueprint graph has no Entry node",
                    "graph");
        }
        BlueprintDataFlowGenerator constants = new BlueprintDataFlowGenerator(context, new HashMap<>());
        for (BlueprintNode node : context.graph.nodes()) {
            if (!isConstant(node.nodeType())) {
                continue;
            }
            BlueprintCompilationContext.NodeContext nodeContext = context.nodesById.get(node.id().value());
            BlueprintPinDefinition output = nodeContext.definition().pins().stream()
                    .filter(pin -> pin.kind() == BlueprintPinKind.DATA && pin.direction() == BlueprintPinDirection.OUTPUT)
                    .findFirst().orElse(null);
            if (output == null) {
                return context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                        "Constant node has no data output", "node=" + context.value(node.id()));
            }
            constants.resolveOutput(nodeContext, output, 0);
        }
        List<Ast.Statement> statements = new ArrayList<>(constants.assignments());
        statements.addAll(generatePath(entry, constants.available(), 0));
        return new Ast.Program(statements, new SourceLocation(0, 1, 1));
    }

    private static boolean isConstant(String type) {
        return type.equals("powerup:constant/integer") || type.equals("powerup:constant/boolean")
                || type.equals("powerup:constant/string");
    }

    private List<Ast.Statement> generatePath(BlueprintCompilationContext.NodeContext node,
                                              Map<BlueprintCompilationContext.PinKey, Ast.Name> available, int depth) {
        if (depth > context.limits.maxFlowDepth()) {
            return context.fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Execution-flow depth limit exceeded",
                    "node=" + context.value(node.node().id()) + ";limit=" + context.limits.maxFlowDepth());
        }
        context.work();
        return switch (node.node().nodeType()) {
            case ENTRY, SEQUENCE -> sequence(node, available, depth);
            case END -> path(context.track(new Ast.PassStatement(node.location())));
            case BRANCH -> branch(node, available, depth);
            default -> deviceFlow(node, available, depth);
        };
    }

    private List<Ast.Statement> deviceFlow(BlueprintCompilationContext.NodeContext node,
                                           Map<BlueprintCompilationContext.PinKey, Ast.Name> available, int depth) {
        String module = node.definition().metadata().entries().get("module");
        String function = node.definition().metadata().entries().get("function");
        if (module == null || function == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                    "Device flow node is missing module or function metadata", "node=" + context.value(node.node().id()));
        }
        BlueprintDataFlowGenerator data = new BlueprintDataFlowGenerator(context, available);
        List<Ast.Expression> arguments = new ArrayList<>();
        for (BlueprintPinDefinition input : node.definition().inputPins()) {
            if (input.kind() == BlueprintPinKind.DATA && input.direction() == BlueprintPinDirection.INPUT) {
                arguments.add(data.resolveInput(node, input, 0));
            }
        }
        List<Ast.Statement> result = new ArrayList<>(data.assignments());
        result.add(context.track(new Ast.ExpressionStatement(
                BlueprintAstSupport.deviceCall(module, function, arguments, node.location()), node.location())));
        BlueprintCompilationContext.FlowEdge edge = onlySuccessor(node);
        BlueprintCompilationContext.NodeContext next = context.nodesById.get(edge.targetNode());
        if (next == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                    "Flow successor does not exist", "node=" + context.value(node.node().id()));
        }
        result.addAll(generatePath(next, data.available(), depth + 1));
        return result;
    }

    private List<Ast.Statement> sequence(BlueprintCompilationContext.NodeContext node,
                                         Map<BlueprintCompilationContext.PinKey, Ast.Name> available, int depth) {
        List<Ast.Statement> result = new ArrayList<>();
        result.add(context.track(new Ast.PassStatement(node.location())));
        BlueprintCompilationContext.FlowEdge edge = onlySuccessor(node);
        BlueprintCompilationContext.NodeContext next = context.nodesById.get(edge.targetNode());
        if (next == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                    "Flow successor does not exist", "node=" + context.value(node.node().id()));
        }
        result.addAll(generatePath(next, available, depth + 1));
        return result;
    }

    private List<Ast.Statement> branch(BlueprintCompilationContext.NodeContext node,
                                       Map<BlueprintCompilationContext.PinKey, Ast.Name> available, int depth) {
        BlueprintPinDefinition condition = node.definition().pin("condition").orElse(null);
        if (condition == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION,
                    "Branch condition pin is missing", "node=" + context.value(node.node().id()));
        }
        BlueprintDataFlowGenerator data = new BlueprintDataFlowGenerator(context, available);
        Ast.Expression conditionExpression = data.resolveInput(node, condition, 0);
        List<Ast.Statement> result = new ArrayList<>(data.assignments());
        Map<BlueprintCompilationContext.PinKey, Ast.Name> branchAvailable = data.available();
        BlueprintCompilationContext.NodeContext trueNode = successor(node, "exec-true");
        BlueprintCompilationContext.NodeContext falseNode = successor(node, "exec-false");
        List<Ast.Statement> thenBody = generatePath(trueNode, new HashMap<>(branchAvailable), depth + 1);
        List<Ast.Statement> elseBody = generatePath(falseNode, new HashMap<>(branchAvailable), depth + 1);
        result.add(context.track(new Ast.IfStatement(conditionExpression, thenBody, List.of(), elseBody,
                node.location())));
        return result;
    }

    private BlueprintCompilationContext.FlowEdge onlySuccessor(BlueprintCompilationContext.NodeContext node) {
        List<BlueprintCompilationContext.FlowEdge> edges = context.flowSuccessors.getOrDefault(
                node.node().id().value(), List.of());
        if (edges.size() != 1) {
            return context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR,
                    "Node must have exactly one flow successor", "node=" + context.value(node.node().id()));
        }
        return edges.get(0);
    }

    private BlueprintCompilationContext.NodeContext successor(BlueprintCompilationContext.NodeContext node,
                                                               String sourcePin) {
        BlueprintCompilationContext.FlowEdge selected = null;
        for (BlueprintCompilationContext.FlowEdge edge : context.flowSuccessors.getOrDefault(node.node().id().value(),
                List.of())) {
            if (edge.sourcePin().equals(sourcePin)) {
                if (selected != null) {
                    return context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR,
                            "Flow output has multiple successors", "node=" + context.value(node.node().id()));
                }
                selected = edge;
            }
        }
        if (selected == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR,
                    "Flow output has no successor: " + sourcePin, "node=" + context.value(node.node().id()));
        }
        BlueprintCompilationContext.NodeContext result = context.nodesById.get(selected.targetNode());
        if (result == null) {
            return context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                    "Flow successor does not exist", "node=" + context.value(node.node().id()));
        }
        return result;
    }

    private static List<Ast.Statement> path(Ast.Statement statement) {
        return List.of(statement);
    }
}
