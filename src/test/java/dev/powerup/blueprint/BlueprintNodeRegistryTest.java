package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class BlueprintNodeRegistryTest {
    @Test
    void definitionConstructionIsImmutableAndNamespaced() {
        BlueprintPinDefinition input = pin("in", BlueprintPinDirection.INPUT, "int",
                BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA);
        List<BlueprintPinDefinition> inputs = new ArrayList<>(List.of(input));
        BlueprintNodeTypeDefinition definition = definition("powerup:test/node", BlueprintVersion.V1_0, inputs,
                List.of());

        inputs.clear();
        assertEquals(1, definition.inputPins().size());
        assertEquals("powerup:test/node", definition.typeId().value());
        assertTrue(definition.typeId().isNamespaced());
        assertThrows(UnsupportedOperationException.class, () -> definition.inputPins().clear());
        assertThrows(UnsupportedOperationException.class, () -> definition.pins().clear());
        assertTrue(BlueprintTypeIdentifier.of("powerup:math/add").isValid());
        assertFalse(BlueprintTypeIdentifier.of("math/add").isValid());
        assertFalse(BlueprintTypeIdentifier.of("powerup:math//add").isValid());
    }

    @Test
    void pinDefinitionsDistinguishDataAndExecutionFlow() {
        BlueprintPinDefinition data = pin("value", BlueprintPinDirection.OUTPUT, "int",
                BlueprintPinDefinitionCardinality.SINGLE, false, null, BlueprintPinKind.DATA);
        BlueprintPinDefinition flow = pin("exec-in", BlueprintPinDirection.INPUT,
                BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE, BlueprintPinDefinitionCardinality.SINGLE, true, null,
                BlueprintPinKind.EXECUTION_FLOW);

        assertEquals(BlueprintPinKind.DATA, data.kind());
        assertEquals(BlueprintPinKind.EXECUTION_FLOW, flow.kind());
        assertEquals(BlueprintPinCardinality.ZERO_OR_ONE, data.graphCardinality());
        assertEquals(BlueprintPinCardinality.ONE, flow.graphCardinality());
        assertThrows(IllegalArgumentException.class, () -> pin("bad-flow", BlueprintPinDirection.INPUT, "int",
                BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.EXECUTION_FLOW));
    }

    @Test
    void typeCompatibilityIsExactWithExplicitConversions() {
        BlueprintPinDefinition integerOutput = pin("out", BlueprintPinDirection.OUTPUT, "int",
                BlueprintPinDefinitionCardinality.SINGLE, false, null, BlueprintPinKind.DATA);
        BlueprintPinDefinition integerInput = pin("in", BlueprintPinDirection.INPUT, "int",
                BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA);
        BlueprintPinDefinition longInput = pin("in", BlueprintPinDirection.INPUT, "long",
                BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA);
        BlueprintPinTypeSystem exact = BlueprintPinTypeSystem.exact();

        assertEquals(BlueprintTypeCompatibility.EXACT, exact.compatibility(integerOutput, integerInput));
        assertEquals(BlueprintTypeCompatibility.INCOMPATIBLE, exact.compatibility(integerOutput, longInput));
        BlueprintPinTypeSystem converted = exact.withConversion("int", "long");
        assertEquals(BlueprintTypeCompatibility.CONVERSION, converted.compatibility(integerOutput, longInput));
        assertTrue(converted.areCompatible(integerOutput, longInput));
        assertEquals(Map.of("int", Set.of("long")), converted.conversions());
    }

    @Test
    void lossyUnregisteredAndFlowMismatchesAreRejected() {
        BlueprintPinTypeSystem exact = BlueprintPinTypeSystem.exact();
        assertEquals(BlueprintTypeCompatibility.INCOMPATIBLE, exact.compatibility("int", "str"));
        assertThrows(IllegalArgumentException.class,
                () -> exact.withConversion(new BlueprintTypeConversion("int", "str", true)));
        assertThrows(IllegalArgumentException.class,
                () -> exact.withConversion(BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE, "int"));

        BlueprintPinDefinition flow = pin("flow-out", BlueprintPinDirection.OUTPUT,
                BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE, BlueprintPinDefinitionCardinality.MULTIPLE, false, null,
                BlueprintPinKind.EXECUTION_FLOW);
        BlueprintPinDefinition data = pin("data-in", BlueprintPinDirection.INPUT, "int",
                BlueprintPinDefinitionCardinality.SINGLE, true, null, BlueprintPinKind.DATA);
        assertEquals(BlueprintTypeCompatibility.EXECUTION_FLOW_MISMATCH, exact.compatibility(flow, data));
    }

    @Test
    void registryRegistrationLookupAndSnapshotsAreDeterministic() {
        BlueprintNodeRegistry registry = new BlueprintNodeRegistry();
        BlueprintNodeTypeDefinition second = definition("powerup:test/z", BlueprintVersion.V1_0, List.of(), List.of());
        BlueprintNodeTypeDefinition first = definition("powerup:test/a", BlueprintVersion.V1_0, List.of(), List.of());
        registry.register(second);
        registry.register(first);

        assertEquals(first, registry.lookup("powerup:test/a").orElseThrow());
        assertTrue(registry.isVersionSupported("powerup:test/a", BlueprintVersion.V1_0));
        assertFalse(registry.isVersionSupported("powerup:test/a", new BlueprintVersion(2, 0)));
        assertEquals(List.of("powerup:test/a", "powerup:test/z"),
                registry.snapshot().stream().map(definition -> definition.typeId().value()).toList());
        assertThrows(UnsupportedOperationException.class, () -> registry.snapshot().clear());
        assertThrows(UnsupportedOperationException.class, () -> registry.snapshotMap().clear());
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(definition("powerup:test/a", new BlueprintVersion(2, 0), List.of(), List.of())));
    }

    @Test
    void registrySupportsConcurrentRegistrationAndLookup() throws Exception {
        BlueprintNodeRegistry registry = new BlueprintNodeRegistry();
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int index = 0; index < 32; index++) {
                String typeId = "powerup:test/node-" + index;
                futures.add(executor.submit(() -> {
                    registry.register(definition(typeId, BlueprintVersion.V1_0, List.of(), List.of()));
                    assertTrue(registry.lookup(typeId).isPresent());
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdown();
        }
        assertEquals(32, registry.size());
        assertEquals(32, registry.snapshot().size());
    }

    @Test
    void builtInCatalogContainsTheRequiredDefinitions() {
        List<BlueprintNodeTypeDefinition> definitions = BlueprintBuiltinNodes.definitions();
        Set<String> expected = Set.of("powerup:control/entry", "powerup:control/end", "powerup:constant/integer",
                "powerup:constant/boolean", "powerup:constant/string", "powerup:math/add", "powerup:math/subtract",
                "powerup:math/multiply", "powerup:math/divide", "powerup:logic/compare", "powerup:control/branch",
                "powerup:control/sequence", "powerup:device/system/info", "powerup:device/time/logicalTime",
                "powerup:device/energy/state", "powerup:device/energy/extract", "powerup:device/energy/insert",
                "powerup:device/machine/identity", "powerup:device/machine/inputs", "powerup:device/machine/outputs",
                "powerup:device/machine/energy", "powerup:device/machine/state", "powerup:device/machine/progress",
                "powerup:device/machine/start", "powerup:device/machine/stop", "powerup:device/machine/configure",
                "powerup:device/robot/status", "powerup:device/robot/hardware", "powerup:device/robot/energy",
                "powerup:device/robot/lastOperation", "powerup:device/robot/start", "powerup:device/robot/stop",
                "powerup:device/robot/pause", "powerup:device/robot/resume", "powerup:device/robot/move",
                "powerup:device/robot/turnLeft", "powerup:device/robot/turnRight",
                "powerup:device/sensor/read", "powerup:device/sensor/available", "powerup:device/sensor/block",
                "powerup:device/sensor/scan", "powerup:device/sensor/entities", "powerup:device/sensor/distance",
                "powerup:device/sensor/energy", "powerup:device/sensor/environment",
                "powerup:device/sensor/robotState", "powerup:device/sensor/blockId",
                "powerup:device/sensor/blockSolid", "powerup:device/sensor/entityCount",
                "powerup:device/sensor/energyPercent", "powerup:device/sensor/energyLow",
                "powerup:device/sensor/isDay", "powerup:device/sensor/isRaining",
                "powerup:device/network/wirelessAvailable", "powerup:device/network/wirelessAddress",
                "powerup:device/network/wirelessScan", "powerup:device/network/signal",
                "powerup:device/network/send", "powerup:device/network/receive",
                "powerup:device/network/pending", "powerup:device/network/connected",
                "powerup:device/network/channel", "powerup:device/network/setChannel");
        assertEquals(63, definitions.size());
        assertEquals(expected, definitions.stream().map(definition -> definition.typeId().value()).collect(
                java.util.stream.Collectors.toSet()));
        assertEquals(63, BlueprintNodeRegistry.withBuiltins().size());
        for (BlueprintNodeTypeDefinition definition : definitions) {
            assertTrue(definition.typeId().isValid());
            assertTrue(definition.typeId().isNamespaced());
        }
    }

    private static BlueprintNodeTypeDefinition definition(String typeId, BlueprintVersion version,
                                                           List<BlueprintPinDefinition> inputs,
                                                           List<BlueprintPinDefinition> outputs) {
        return new BlueprintNodeTypeDefinition(BlueprintTypeIdentifier.of(typeId), version, "Test node", "Test definition",
                BlueprintNodeCategory.MATH, BlueprintNodeBehavior.PURE, inputs, outputs, BlueprintMetadata.empty(),
                BlueprintMetadata.empty());
    }

    private static BlueprintPinDefinition pin(String id, BlueprintPinDirection direction, String dataType,
                                               BlueprintPinDefinitionCardinality cardinality, boolean required,
                                               String defaultValue, BlueprintPinKind kind) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), id, direction, dataType, cardinality, required,
                defaultValue, kind);
    }
}
