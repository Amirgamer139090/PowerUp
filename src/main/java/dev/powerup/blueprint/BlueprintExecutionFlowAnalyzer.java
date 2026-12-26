package dev.powerup.blueprint;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BlueprintExecutionFlowAnalyzer {
    private static final String ENTRY = "powerup:control/entry";
    private static final String END = "powerup:control/end";
    private static final String BRANCH = "powerup:control/branch";
    private static final String SEQUENCE = "powerup:control/sequence";
    private final BlueprintCompilationContext context;

    BlueprintExecutionFlowAnalyzer(BlueprintCompilationContext context) {
        this.context = context;
    }

    void analyze() {
        List<BlueprintCompilationContext.NodeContext> controls = context.graph.nodes().stream()
                .map(node -> context.nodesById.get(node.id().value())).filter(this::isControl).toList();
        List<BlueprintCompilationContext.NodeContext> entries = controls.stream()
                .filter(node -> node.node().nodeType().equals(ENTRY)).toList();
        List<BlueprintCompilationContext.NodeContext> ends = controls.stream()
                .filter(node -> node.node().nodeType().equals(END)).toList();
        if (entries.isEmpty()) {
            context.fail(BlueprintCompilerDiagnosticCodes.MISSING_ENTRY, "Blueprint graph has no Entry node", "graph");
        }
        if (entries.size() > 1) {
            context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_ENTRY, "Blueprint graph has multiple Entry nodes",
                    "graph");
        }
        if (ends.isEmpty()) {
            context.fail(BlueprintCompilerDiagnosticCodes.MISSING_END, "Blueprint graph has no End node", "graph");
        }
        if (ends.size() > 1) {
            context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_END, "Blueprint graph has multiple End nodes",
                    "graph");
        }
        Set<String> reachable = reachable(entries.get(0).node().id().value());
        Map<String, Integer> colors = new HashMap<>();
        for (BlueprintCompilationContext.NodeContext node : controls) {
            if (reachable.contains(node.node().id().value())) {
                visit(node.node().id().value(), colors, 0);
            }
        }
        for (BlueprintCompilationContext.NodeContext node : controls) {
            validateNode(node);
        }
        for (BlueprintCompilationContext.NodeContext node : controls) {
            if (!reachable.contains(node.node().id().value())) {
                context.fail(BlueprintCompilerDiagnosticCodes.DISCONNECTED_EXECUTABLE_NODE,
                        "Executable node is disconnected from Entry", "node=" + context.value(node.node().id()));
            }
        }
        Set<String> canReachEnd = canReachEnd(ends.get(0).node().id().value());
        for (BlueprintCompilationContext.NodeContext node : controls) {
            if (!canReachEnd.contains(node.node().id().value())) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                        "Executable node has no path to End", "node=" + context.value(node.node().id()));
            }
        }
    }

    private void validateNode(BlueprintCompilationContext.NodeContext node) {
        String nodeId = node.node().id().value();
        List<BlueprintCompilationContext.FlowEdge> outgoing = context.flowSuccessors.getOrDefault(nodeId, List.of());
        int incoming = context.flowPredecessors.getOrDefault(nodeId, List.of()).size();
        if (node.node().nodeType().equals(ENTRY)) {
            if (incoming != 0) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                        "Entry node must not have an incoming flow connection", "node=" + nodeId);
            }
            if (outgoing.isEmpty()) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                        "Entry node has no execution successor", "node=" + nodeId);
            }
            requireSingleOutput(node, outgoing);
            return;
        }
        if (node.node().nodeType().equals(END)) {
            if (!outgoing.isEmpty()) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                        "End node must not have an outgoing flow connection", "node=" + nodeId);
            }
            if (incoming == 0) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                        "End node has no incoming flow connection", "node=" + nodeId);
            }
            return;
        }
        if (incoming == 0) {
            context.fail(BlueprintCompilerDiagnosticCodes.DISCONNECTED_EXECUTABLE_NODE,
                    "Executable node has no incoming flow connection", "node=" + nodeId);
        }
        if (incoming > 1) {
            context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR,
                    "Non-End executable node has multiple flow predecessors", "node=" + nodeId);
        }
        if (node.node().nodeType().equals(BRANCH)) {
            requireBranchOutputs(node, outgoing);
        } else if (node.node().nodeType().equals(SEQUENCE)) {
            if (outgoing.isEmpty()) {
                context.fail(BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH,
                        "Sequence node has no execution successor", "node=" + nodeId);
            }
            requireSingleOutput(node, outgoing);
        } else if (isDeviceFlow(node)) {
            requireSingleOutput(node, outgoing);
        } else {
            context.fail(BlueprintCompilerDiagnosticCodes.UNSUPPORTED_CONTROL_FLOW,
                    "Unsupported execution-flow node", "node=" + nodeId);
        }
    }

    private void requireSingleOutput(BlueprintCompilationContext.NodeContext node,
                                     List<BlueprintCompilationContext.FlowEdge> outgoing) {
        List<String> outputs = flowOutputIds(node);
        if (outputs.size() != 1 || outgoing.size() != 1
                || !outgoing.get(0).sourcePin().equals(outputs.get(0))) {
            context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR,
                    "Node must have exactly one flow successor", "node=" + context.value(node.node().id()));
        }
    }

    private void requireBranchOutputs(BlueprintCompilationContext.NodeContext node,
                                      List<BlueprintCompilationContext.FlowEdge> outgoing) {
        Set<String> expected = new HashSet<>(flowOutputIds(node));
        Set<String> actual = new HashSet<>();
        for (BlueprintCompilationContext.FlowEdge edge : outgoing) {
            actual.add(edge.sourcePin());
        }
        if (expected.size() != 2 || outgoing.size() != 2 || !expected.equals(actual)) {
            context.fail(BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR,
                    "Branch must have exactly one true and one false flow successor",
                    "node=" + context.value(node.node().id()));
        }
    }

    private List<String> flowOutputIds(BlueprintCompilationContext.NodeContext node) {
        return node.definition().pins().stream()
                .filter(pin -> pin.kind() == BlueprintPinKind.EXECUTION_FLOW
                        && pin.direction() == BlueprintPinDirection.OUTPUT)
                .map(pin -> pin.id().value()).toList();
    }

    private boolean isDeviceFlow(BlueprintCompilationContext.NodeContext node) {
        return node.definition().metadata().entries().get("module") != null
                && node.definition().pins().stream().anyMatch(pin -> pin.kind() == BlueprintPinKind.EXECUTION_FLOW);
    }

    private boolean isControl(BlueprintCompilationContext.NodeContext node) {
        return node.definition().pins().stream().anyMatch(pin -> pin.kind() == BlueprintPinKind.EXECUTION_FLOW);
    }

    private Set<String> reachable(String entry) {
        Set<String> visited = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.push(entry);
        while (!pending.isEmpty()) {
            String node = pending.pop();
            context.work();
            if (!visited.add(node)) {
                continue;
            }
            for (BlueprintCompilationContext.FlowEdge edge : context.flowSuccessors.getOrDefault(node, List.of())) {
                pending.push(edge.targetNode());
            }
        }
        return visited;
    }

    private Set<String> canReachEnd(String end) {
        Set<String> visited = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.push(end);
        while (!pending.isEmpty()) {
            String node = pending.pop();
            context.work();
            if (!visited.add(node)) {
                continue;
            }
            for (String predecessor : context.flowPredecessors.getOrDefault(node, List.of())) {
                pending.push(predecessor);
            }
        }
        return visited;
    }

    private void visit(String node, Map<String, Integer> colors, int depth) {
        if (depth > context.limits.maxFlowDepth()) {
            context.fail(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Execution-flow depth limit exceeded",
                    "node=" + node + ";limit=" + context.limits.maxFlowDepth());
        }
        int color = colors.getOrDefault(node, 0);
        if (color == 1) {
            context.fail(BlueprintCompilerDiagnosticCodes.EXECUTION_CYCLE, "Unsupported execution-flow cycle",
                    "node=" + node);
        }
        if (color == 2) {
            return;
        }
        context.work();
        colors.put(node, 1);
        for (BlueprintCompilationContext.FlowEdge edge : context.flowSuccessors.getOrDefault(node, List.of())) {
            visit(edge.targetNode(), colors, depth + 1);
        }
        colors.put(node, 2);
    }
}
