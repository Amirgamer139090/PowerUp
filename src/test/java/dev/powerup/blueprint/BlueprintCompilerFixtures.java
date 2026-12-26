package dev.powerup.blueprint;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BlueprintCompilerFixtures {
    static final String ENTRY = "powerup:control/entry";
    static final String END = "powerup:control/end";
    static final String BRANCH = "powerup:control/branch";
    static final String SEQUENCE = "powerup:control/sequence";
    static final String INTEGER = "powerup:constant/integer";
    static final String BOOLEAN = "powerup:constant/boolean";
    static final String STRING = "powerup:constant/string";
    static final String COMPARE = "powerup:logic/compare";

    private BlueprintCompilerFixtures() {
    }

    static BlueprintNodeRegistry registry() {
        return BlueprintNodeRegistry.withBuiltins();
    }

    static BlueprintNodeTypeDefinition definition(BlueprintNodeRegistry registry, String typeId) {
        return registry.lookup(typeId).orElseThrow();
    }

    static BlueprintNode instance(String id, BlueprintNodeTypeDefinition definition) {
        return instance(id, definition, BlueprintMetadata.empty());
    }

    static BlueprintNode instance(String id, BlueprintNodeTypeDefinition definition, BlueprintMetadata metadata) {
        List<BlueprintPin> pins = definition.pins().stream()
                .map(pin -> new BlueprintPin(pin.id(), pin.direction(), pin.dataType(), pin.graphCardinality()))
                .toList();
        return new BlueprintNode(BlueprintIdentifier.of(id), definition.typeId().value(), definition.version(),
                BlueprintPosition.of(0, 0), metadata, pins);
    }

    static BlueprintNode constant(String id, String typeId, String value) {
        return instance(id, definition(registry(), typeId), metadata("value", value));
    }

    static BlueprintNode withMetadata(BlueprintNode node, BlueprintMetadata metadata) {
        return new BlueprintNode(node.id(), node.nodeType(), node.nodeTypeVersion(), node.position(), metadata,
                node.pins());
    }

    static BlueprintNode withTypeVersion(BlueprintNode node, BlueprintVersion version) {
        return new BlueprintNode(node.id(), node.nodeType(), version, node.position(), node.metadata(), node.pins());
    }

    static BlueprintMetadata metadata(String... entries) {
        if (entries.length % 2 != 0) {
            throw new IllegalArgumentException("Metadata entries must be key/value pairs");
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            values.put(entries[index], entries[index + 1]);
        }
        return new BlueprintMetadata(values);
    }

    static BlueprintGraph graph(List<BlueprintNode> nodes, List<BlueprintConnection> connections) {
        return new BlueprintGraph(BlueprintIdentifier.of("graph"), BlueprintVersion.V1_0, BlueprintMetadata.empty(),
                nodes, connections);
    }

    static BlueprintConnection connection(String id, String sourceNode, String sourcePin,
                                          String destinationNode, String destinationPin) {
        return new BlueprintConnection(BlueprintIdentifier.of(id), BlueprintIdentifier.of(sourceNode),
                BlueprintIdentifier.of(sourcePin), BlueprintIdentifier.of(destinationNode),
                BlueprintIdentifier.of(destinationPin));
    }

    static BlueprintGraph entryEnd() {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                instance("end", definition(registry, END))), List.of(
                connection("flow-1", "entry", "exec-out", "end", "exec-in")));
    }

    static BlueprintGraph booleanBranch() {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                constant("condition", BOOLEAN, "true"), instance("branch", definition(registry, BRANCH)),
                instance("end", definition(registry, END))), List.of(
                connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                connection("data-1", "condition", "value", "branch", "condition"),
                connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                connection("flow-3", "branch", "exec-false", "end", "exec-in")));
    }

    static BlueprintGraph arithmetic(String arithmeticType) {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                constant("a", INTEGER, "8"), constant("b", INTEGER, "2"), constant("c", INTEGER, "2"),
                instance("arithmetic", definition(registry, arithmeticType)),
                instance("compare", definition(registry, COMPARE), metadata("operator", ">")),
                instance("branch", definition(registry, BRANCH)), instance("end", definition(registry, END))),
                List.of(connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                        connection("data-1", "a", "value", "arithmetic", "a"),
                        connection("data-2", "b", "value", "arithmetic", "b"),
                        connection("data-3", "arithmetic", "result", "compare", "a"),
                        connection("data-4", "c", "value", "compare", "b"),
                        connection("data-5", "compare", "result", "branch", "condition"),
                        connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                        connection("flow-3", "branch", "exec-false", "end", "exec-in")));
    }

    static BlueprintGraph comparison(String operator) {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                constant("a", INTEGER, "8"), constant("b", INTEGER, "2"),
                instance("compare", definition(registry, COMPARE), metadata("operator", operator)),
                instance("branch", definition(registry, BRANCH)), instance("end", definition(registry, END))),
                List.of(connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                        connection("data-1", "a", "value", "compare", "a"),
                        connection("data-2", "b", "value", "compare", "b"),
                        connection("data-3", "compare", "result", "branch", "condition"),
                        connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                        connection("flow-3", "branch", "exec-false", "end", "exec-in")));
    }

    static BlueprintGraph nestedArithmetic() {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                constant("a", INTEGER, "2"), constant("b", INTEGER, "3"), constant("c", INTEGER, "4"),
                constant("d", INTEGER, "1"), instance("multiply", definition(registry, "powerup:math/multiply")),
                instance("add", definition(registry, "powerup:math/add")),
                instance("compare", definition(registry, COMPARE), metadata("operator", ">")),
                instance("branch", definition(registry, BRANCH)), instance("end", definition(registry, END))),
                List.of(connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                        connection("data-1", "a", "value", "multiply", "a"),
                        connection("data-2", "b", "value", "multiply", "b"),
                        connection("data-3", "multiply", "result", "add", "a"),
                        connection("data-4", "c", "value", "add", "b"),
                        connection("data-5", "add", "result", "compare", "a"),
                        connection("data-6", "d", "value", "compare", "b"),
                        connection("data-7", "compare", "result", "branch", "condition"),
                        connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                        connection("flow-3", "branch", "exec-false", "end", "exec-in")));
    }

    static BlueprintGraph sharedDependency() {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                constant("a", INTEGER, "2"), constant("b", INTEGER, "3"),
                instance("add", definition(registry, "powerup:math/add")),
                instance("compare", definition(registry, COMPARE), metadata("operator", "==")),
                instance("branch", definition(registry, BRANCH)), instance("end", definition(registry, END))),
                List.of(connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                        connection("data-1", "a", "value", "add", "a"),
                        connection("data-2", "b", "value", "add", "b"),
                        connection("data-3", "add", "result", "compare", "a"),
                        connection("data-4", "add", "result", "compare", "b"),
                        connection("data-5", "compare", "result", "branch", "condition"),
                        connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                        connection("flow-3", "branch", "exec-false", "end", "exec-in")));
    }

    static BlueprintGraph sequenceBranch() {
        BlueprintNodeRegistry registry = registry();
        return graph(List.of(instance("entry", definition(registry, ENTRY)),
                instance("sequence", definition(registry, SEQUENCE)), constant("condition", BOOLEAN, "false"),
                instance("branch", definition(registry, BRANCH)), instance("end", definition(registry, END))),
                List.of(connection("flow-1", "entry", "exec-out", "sequence", "exec-in"),
                        connection("flow-2", "sequence", "exec-out", "branch", "exec-in"),
                        connection("data-1", "condition", "value", "branch", "condition"),
                        connection("flow-3", "branch", "exec-true", "end", "exec-in"),
                        connection("flow-4", "branch", "exec-false", "end", "exec-in")));
    }
}
