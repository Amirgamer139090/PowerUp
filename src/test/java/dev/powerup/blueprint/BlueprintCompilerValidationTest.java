package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintCompilerValidationTest {
    @Test
    void unknownTypesVersionsAndInstancePinMismatchesAreDiagnostics() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintNode unknown = new BlueprintNode(BlueprintIdentifier.of("unknown"), "powerup:unknown/node",
                BlueprintVersion.V1_0, BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of());
        assertFailure(withEntryEndAndData(List.of(unknown), List.of()), registry,
                BlueprintDiagnosticCodes.UNKNOWN_NODE_TYPE);

        BlueprintNode constant = BlueprintCompilerFixtures.constant("constant", BlueprintCompilerFixtures.INTEGER, "1");
        assertFailure(withEntryEndAndData(List.of(BlueprintCompilerFixtures.withTypeVersion(constant,
                new BlueprintVersion(2, 0))), List.of()), registry,
                BlueprintDiagnosticCodes.UNSUPPORTED_NODE_TYPE_VERSION);

        List<BlueprintPin> pins = constant.pins().stream().map(pin -> new BlueprintPin(pin.id(),
                BlueprintPinDirection.INPUT, pin.dataType(), pin.cardinality())).toList();
        BlueprintNode wrongDirection = new BlueprintNode(constant.id(), constant.nodeType(), constant.nodeTypeVersion(),
                constant.position(), constant.metadata(), pins);
        assertFailure(withEntryEndAndData(List.of(wrongDirection), List.of()), registry,
                BlueprintDiagnosticCodes.INSTANCE_PIN_DIRECTION_MISMATCH);
    }

    @Test
    void registeredButUnsupportedTypesAreRejectedByTheCompiler() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        registry.register(new BlueprintNodeTypeDefinition(BlueprintTypeIdentifier.of("powerup:test/custom"),
                BlueprintVersion.V1_0, "Custom", "Registered but not compiler-supported", BlueprintNodeCategory.MATH,
                BlueprintNodeBehavior.PURE, List.of(), List.of(), BlueprintMetadata.empty(), BlueprintMetadata.empty()));
        BlueprintNode custom = BlueprintCompilerFixtures.instance("custom",
                BlueprintCompilerFixtures.definition(registry, "powerup:test/custom"));
        assertFailure(withEntryEndAndData(List.of(custom), List.of()), registry,
                BlueprintCompilerDiagnosticCodes.UNSUPPORTED_NODE_TYPE);
    }

    @Test
    void invalidConstantsAndComparisonConfigurationAreDiagnosed() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        assertFailure(withEntryEndAndData(List.of(BlueprintCompilerFixtures.constant("constant",
                BlueprintCompilerFixtures.INTEGER, "not-an-integer")), List.of()), registry,
                BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE);
        assertFailure(withEntryEndAndData(List.of(BlueprintCompilerFixtures.constant("constant",
                BlueprintCompilerFixtures.BOOLEAN, "yes")), List.of()), registry,
                BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE);
        assertFailure(withEntryEndAndData(List.of(BlueprintCompilerFixtures.instance("constant",
                BlueprintCompilerFixtures.definition(registry, BlueprintCompilerFixtures.INTEGER))), List.of()), registry,
                BlueprintCompilerDiagnosticCodes.INVALID_CONFIGURATION);
        assertFailure(BlueprintCompilerFixtures.comparison("approximately"),
                BlueprintCompilerFixtures.registry(), BlueprintCompilerDiagnosticCodes.INVALID_COMPARISON_OPERATOR);
    }

    @Test
    void missingAndAmbiguousInputsAreRejectedByValidationLayers() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintNode addition = BlueprintCompilerFixtures.instance("addition",
                BlueprintCompilerFixtures.definition(registry, "powerup:math/add"));
        assertFailure(withEntryEndAndData(List.of(addition), List.of()), registry,
                BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING);

        BlueprintNode first = BlueprintCompilerFixtures.constant("first", BlueprintCompilerFixtures.INTEGER, "1");
        BlueprintNode second = BlueprintCompilerFixtures.constant("second", BlueprintCompilerFixtures.INTEGER, "2");
        BlueprintGraph ambiguous = withEntryEndAndData(List.of(first, second, addition), List.of(
                BlueprintCompilerFixtures.connection("data-1", "first", "value", "addition", "a"),
                BlueprintCompilerFixtures.connection("data-2", "second", "value", "addition", "a")));
        assertFailure(ambiguous, registry, BlueprintDiagnosticCodes.CARDINALITY_VIOLATION);
    }

    @Test
    void unsupportedDataCyclesAreDiagnosedDeterministically() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintNode first = BlueprintCompilerFixtures.constant("first", BlueprintCompilerFixtures.INTEGER, "1");
        BlueprintNode second = BlueprintCompilerFixtures.constant("second", BlueprintCompilerFixtures.INTEGER, "2");
        BlueprintNode addOne = BlueprintCompilerFixtures.instance("add-one",
                BlueprintCompilerFixtures.definition(registry, "powerup:math/add"));
        BlueprintNode addTwo = BlueprintCompilerFixtures.instance("add-two",
                BlueprintCompilerFixtures.definition(registry, "powerup:math/add"));
        BlueprintGraph cycle = withEntryEndAndData(List.of(first, second, addOne, addTwo), List.of(
                BlueprintCompilerFixtures.connection("data-1", "first", "value", "add-one", "b"),
                BlueprintCompilerFixtures.connection("data-2", "add-two", "result", "add-one", "a"),
                BlueprintCompilerFixtures.connection("data-3", "second", "value", "add-two", "b"),
                BlueprintCompilerFixtures.connection("data-4", "add-one", "result", "add-two", "a")));
        BlueprintCompilationResult firstResult = BlueprintCompiler.compile(cycle, registry);
        BlueprintCompilationResult secondResult = BlueprintCompiler.compile(cycle, registry);
        assertFailure(firstResult, registry, BlueprintCompilerDiagnosticCodes.DATA_CYCLE);
        assertEquals(firstResult.diagnostics(), secondResult.diagnostics());
        assertEquals(firstResult.sourceMappings(), secondResult.sourceMappings());
    }

    @Test
    void reachableExecutionCyclesAreDiagnosedBeforeJoinValidation() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintGraph cycle = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("condition", BlueprintCompilerFixtures.BOOLEAN, "true"),
                BlueprintCompilerFixtures.instance("branch", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.BRANCH)),
                BlueprintCompilerFixtures.instance("sequence", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.SEQUENCE)),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "branch", "exec-true", "sequence", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "sequence", "exec-out", "branch", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-4", "branch", "exec-false", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "condition", "value", "branch", "condition")));
        assertFailure(cycle, registry, BlueprintCompilerDiagnosticCodes.EXECUTION_CYCLE);
    }

    @Test
    void disconnectedExecutionCyclesAndAmbiguousFlowAreDiagnosed() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintGraph disconnected = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END)),
                BlueprintCompilerFixtures.instance("sequence-a", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.SEQUENCE)),
                BlueprintCompilerFixtures.instance("sequence-b", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.SEQUENCE))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "sequence-a", "exec-out", "sequence-b", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "sequence-b", "exec-out", "sequence-a", "exec-in")));
        assertFailure(disconnected, registry, BlueprintCompilerDiagnosticCodes.DISCONNECTED_EXECUTABLE_NODE);

        BlueprintGraph ambiguousEntry = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry-a", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.instance("entry-b", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry-a", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "entry-b", "exec-out", "end", "exec-in")));
        assertFailure(ambiguousEntry, registry, BlueprintCompilerDiagnosticCodes.AMBIGUOUS_ENTRY);

        BlueprintGraph ambiguousSuccessor = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.instance("sequence", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.SEQUENCE)),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "entry", "exec-out", "sequence", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "sequence", "exec-out", "end", "exec-in")));
        assertFailure(ambiguousSuccessor, registry, BlueprintCompilerDiagnosticCodes.AMBIGUOUS_SUCCESSOR);
    }

    @Test
    void deadEndExecutionPathsAreDiagnosed() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintGraph deadEnd = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("condition", BlueprintCompilerFixtures.BOOLEAN, "true"),
                BlueprintCompilerFixtures.instance("branch", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.BRANCH)),
                BlueprintCompilerFixtures.instance("sequence", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.SEQUENCE)),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "branch", "exec-true", "sequence", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "branch", "exec-false", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "condition", "value", "branch", "condition")));
        assertFailure(deadEnd, registry, BlueprintCompilerDiagnosticCodes.INVALID_EXECUTION_PATH);
    }

    @Test
    void compilerResourceLimitsFailSafely() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        assertFailure(BlueprintCompiler.compile(BlueprintCompilerFixtures.entryEnd(), registry,
                limits(1, 8192, 64, 64, 2048, 64, 256, 1_000_000)), registry,
                BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT);
        assertFailure(BlueprintCompiler.compile(BlueprintCompilerFixtures.nestedArithmetic(), registry,
                limits(1024, 8192, 1, 64, 2048, 64, 256, 1_000_000)), registry,
                BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT);
        assertFailure(BlueprintCompiler.compile(BlueprintCompilerFixtures.sequenceBranch(), registry,
                limits(1024, 8192, 64, 1, 2048, 64, 256, 1_000_000)), registry,
                BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT);
        assertFailure(BlueprintCompiler.compile(BlueprintCompilerFixtures.entryEnd(), registry,
                limits(1024, 8192, 64, 64, 1, 64, 256, 1_000_000)), registry,
                BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT);
        assertFailure(BlueprintCompiler.compile(withEntryEndAndData(List.of(BlueprintCompilerFixtures.constant(
                "constant", BlueprintCompilerFixtures.INTEGER, "1")), List.of()), registry,
                limits(1024, 8192, 64, 64, 2048, 10, 256, 1_000_000)), registry,
                BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT);
        assertFailure(BlueprintCompiler.compile(BlueprintCompilerFixtures.entryEnd(), registry,
                limits(1024, 8192, 64, 64, 2048, 64, 256, 1)), registry,
                BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT);
    }

    @Test
    void invalidPinDefaultsAreDiagnosed() {
        BlueprintNodeRegistry registry = new BlueprintNodeRegistry();
        for (BlueprintNodeTypeDefinition definition : BlueprintBuiltinNodes.definitions()) {
            if (!definition.typeId().value().equals("powerup:math/add")) {
                registry.register(definition);
            }
        }
        registry.register(new BlueprintNodeTypeDefinition(BlueprintTypeIdentifier.of("powerup:math/add"),
                BlueprintVersion.V1_0, "Addition", "Invalid default fixture", BlueprintNodeCategory.MATH,
                BlueprintNodeBehavior.PURE, List.of(
                new BlueprintPinDefinition(BlueprintIdentifier.of("a"), "a", BlueprintPinDirection.INPUT, "int",
                        BlueprintPinDefinitionCardinality.SINGLE, false, "not-an-integer", BlueprintPinKind.DATA),
                new BlueprintPinDefinition(BlueprintIdentifier.of("b"), "b", BlueprintPinDirection.INPUT, "int",
                        BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA)), List.of(
                new BlueprintPinDefinition(BlueprintIdentifier.of("result"), "result", BlueprintPinDirection.OUTPUT,
                        "int", BlueprintPinDefinitionCardinality.MULTIPLE, false, null, BlueprintPinKind.DATA)),
                BlueprintMetadata.empty(), BlueprintMetadata.empty()));
        BlueprintNode constant = BlueprintCompilerFixtures.constant("constant", BlueprintCompilerFixtures.INTEGER, "1");
        BlueprintNode addition = BlueprintCompilerFixtures.instance("addition",
                BlueprintCompilerFixtures.definition(registry, "powerup:math/add"));
        BlueprintGraph graph = withEntryEndAndData(List.of(constant, addition), List.of(
                BlueprintCompilerFixtures.connection("data", "constant", "value", "addition", "b")));
        assertFailure(graph, registry, BlueprintCompilerDiagnosticCodes.INVALID_CONSTANT_VALUE);
    }

    @Test
    void diagnosticLimitAlsoBoundsRegistryValidation() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintNode first = new BlueprintNode(BlueprintIdentifier.of("unknown-a"), "powerup:unknown/a",
                BlueprintVersion.V1_0, BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of());
        BlueprintNode second = new BlueprintNode(BlueprintIdentifier.of("unknown-b"), "powerup:unknown/b",
                BlueprintVersion.V1_0, BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), List.of());
        BlueprintCompilationResult result = BlueprintCompiler.compile(withEntryEndAndData(List.of(first, second),
                List.of()), registry, limits(1024, 8192, 64, 64, 2048, 64, 1, 1_000_000));
        assertFalse(result.isSuccess());
        assertEquals(1, result.diagnostics().size());
        assertEquals(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, result.diagnostics().get(0).code());
    }

    private static BlueprintCompilerLimits limits(int nodes, int connections, int expressionDepth, int flowDepth,
                                                   int statements, int identifierLength, int diagnostics, long work) {
        return new BlueprintCompilerLimits(nodes, connections, expressionDepth, flowDepth, statements, identifierLength,
                diagnostics, work);
    }

    private static BlueprintGraph withEntryEndAndData(List<BlueprintNode> dataNodes,
                                                       List<BlueprintConnection> dataConnections) {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        List<BlueprintNode> nodes = new ArrayList<>();
        nodes.add(BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                BlueprintCompilerFixtures.ENTRY)));
        nodes.add(BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                BlueprintCompilerFixtures.END)));
        nodes.addAll(dataNodes);
        List<BlueprintConnection> connections = new ArrayList<>();
        connections.add(BlueprintCompilerFixtures.connection("flow", "entry", "exec-out", "end", "exec-in"));
        connections.addAll(dataConnections);
        return BlueprintCompilerFixtures.graph(nodes, connections);
    }

    private static void assertFailure(BlueprintGraph graph, BlueprintNodeRegistry registry, String code) {
        assertFailure(BlueprintCompiler.compile(graph, registry), registry, code);
    }

    private static void assertFailure(BlueprintCompilationResult result, BlueprintNodeRegistry registry, String code) {
        assertFalse(result.isSuccess());
        assertTrue(result.program().isEmpty());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals(code)),
                () -> "Expected " + code + " but got " + result.diagnostics());
    }
}
