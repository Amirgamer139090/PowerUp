package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class BlueprintBuiltinNodes {
    private BlueprintBuiltinNodes() {
    }

    public static List<BlueprintNodeTypeDefinition> definitions() {
        List<BlueprintNodeTypeDefinition> definitions = new ArrayList<>();
        definitions.add(definition("powerup:control/entry", "Entry", "Start execution flow.",
                BlueprintNodeCategory.CONTROL_FLOW, BlueprintNodeBehavior.CONTROL_FLOW, List.of(),
                List.of(flowOutput("exec-out"))));
        definitions.add(definition("powerup:control/end", "End", "End execution flow.",
                BlueprintNodeCategory.CONTROL_FLOW, BlueprintNodeBehavior.CONTROL_FLOW,
                List.of(flowInput("exec-in", BlueprintPinDefinitionCardinality.MULTIPLE)), List.of()));
        definitions.add(definition("powerup:constant/integer", "Integer constant", "Define an integer value.",
                BlueprintNodeCategory.CONSTANT, BlueprintNodeBehavior.CONSTANT, List.of(),
                List.of(dataOutput("value", "int")), schema("int")));
        definitions.add(definition("powerup:constant/boolean", "Boolean constant", "Define a boolean value.",
                BlueprintNodeCategory.CONSTANT, BlueprintNodeBehavior.CONSTANT, List.of(),
                List.of(dataOutput("value", "bool")), schema("bool")));
        definitions.add(definition("powerup:constant/string", "String constant", "Define a string value.",
                BlueprintNodeCategory.CONSTANT, BlueprintNodeBehavior.CONSTANT, List.of(),
                List.of(dataOutput("value", "str")), schema("str")));
        definitions.add(arithmetic("powerup:math/add", "Addition", "Add two integers."));
        definitions.add(arithmetic("powerup:math/subtract", "Subtraction", "Subtract two integers."));
        definitions.add(arithmetic("powerup:math/multiply", "Multiplication", "Multiply two integers."));
        definitions.add(arithmetic("powerup:math/divide", "Division", "Divide two integers."));
        definitions.add(definition("powerup:logic/compare", "Comparison", "Compare two integers.",
                BlueprintNodeCategory.LOGIC, BlueprintNodeBehavior.PURE,
                List.of(dataInput("a", "int", true), dataInput("b", "int", true)),
                List.of(dataOutput("result", "bool")), new BlueprintMetadata(Map.of("operator", "str"))));
        definitions.add(deviceOperation("powerup:device/system/info", "System info",
                "Get computer system information.", "system", "info", List.of(), "dict"));
        definitions.add(deviceOperation("powerup:device/time/logicalTime", "Logical time",
                "Get the scheduler logical time.", "time", "logicalTime", List.of(), "int"));
        definitions.add(deviceOperation("powerup:device/energy/state", "Energy state",
                "Get the energy state.", "energy", "state", List.of(), "list"));
        definitions.add(deviceOperation("powerup:device/energy/extract", "Extract energy",
                "Extract energy from the computer.", "energy", "extract",
                List.of(dataInput("amount", "int", true)), "int"));
        definitions.add(deviceOperation("powerup:device/energy/insert", "Insert energy",
                "Insert energy into the computer.", "energy", "insert",
                List.of(dataInput("amount", "int", true)), "int"));
        definitions.add(definition("powerup:control/branch", "Branch", "Branch execution flow on a boolean.",
                BlueprintNodeCategory.CONTROL_FLOW, BlueprintNodeBehavior.CONTROL_FLOW,
                List.of(flowInput("exec-in"), dataInput("condition", "bool", true),
                        optionalDataInput("if-true", "int", "0"), optionalDataInput("if-false", "int", "0")),
                List.of(flowOutput("exec-true"), flowOutput("exec-false"))));
        definitions.add(definition("powerup:control/sequence", "Sequence", "Sequence execution flow.",
                BlueprintNodeCategory.SEQUENCE, BlueprintNodeBehavior.SEQUENCE,
                List.of(flowInput("exec-in")), List.of(flowOutput("exec-out"))));
        definitions.sort(Comparator.comparing(definition -> definition.typeId().value()));
        return List.copyOf(definitions);
    }

    private static BlueprintNodeTypeDefinition arithmetic(String typeId, String displayName, String description) {
        return definition(typeId, displayName, description, BlueprintNodeCategory.MATH, BlueprintNodeBehavior.PURE,
                List.of(dataInput("a", "int", true), dataInput("b", "int", true)),
                List.of(dataOutput("result", "int")));
    }

    private static BlueprintNodeTypeDefinition deviceOperation(String typeId, String displayName, String description,
                                                                String module, String function,
                                                                List<BlueprintPinDefinition> inputs, String outputType) {
        List<BlueprintPinDefinition> allInputs = new ArrayList<>(inputs);
        return definition(typeId, displayName, description, BlueprintNodeCategory.DEVICE, BlueprintNodeBehavior.PURE,
                allInputs, List.of(dataOutput("result", outputType)),
                new BlueprintMetadata(Map.of("module", "powerup." + module, "function", function)));
    }

    private static BlueprintNodeTypeDefinition definition(String typeId, String displayName, String description,
                                                           BlueprintNodeCategory category,
                                                           BlueprintNodeBehavior behavior,
                                                           List<BlueprintPinDefinition> inputs,
                                                           List<BlueprintPinDefinition> outputs) {
        return definition(typeId, displayName, description, category, behavior, inputs, outputs,
                BlueprintMetadata.empty());
    }

    private static BlueprintNodeTypeDefinition definition(String typeId, String displayName, String description,
                                                           BlueprintNodeCategory category,
                                                           BlueprintNodeBehavior behavior,
                                                           List<BlueprintPinDefinition> inputs,
                                                           List<BlueprintPinDefinition> outputs,
                                                           BlueprintMetadata configurationSchema) {
        return new BlueprintNodeTypeDefinition(BlueprintTypeIdentifier.of(typeId), BlueprintVersion.V1_0, displayName,
                description, category, behavior, inputs, outputs, configurationSchema, BlueprintMetadata.empty());
    }

    private static BlueprintMetadata schema(String dataType) {
        return new BlueprintMetadata(Map.of("value", dataType));
    }

    private static BlueprintPinDefinition dataInput(String id, String dataType, boolean required) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), id, BlueprintPinDirection.INPUT, dataType,
                BlueprintPinDefinitionCardinality.SINGLE, required, null, BlueprintPinKind.DATA);
    }

    private static BlueprintPinDefinition optionalDataInput(String id, String dataType, String defaultValue) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), id, BlueprintPinDirection.INPUT, dataType,
                BlueprintPinDefinitionCardinality.SINGLE, false, defaultValue, BlueprintPinKind.DATA);
    }

    private static BlueprintPinDefinition dataOutput(String id, String dataType) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), id, BlueprintPinDirection.OUTPUT, dataType,
                BlueprintPinDefinitionCardinality.MULTIPLE, false, null, BlueprintPinKind.DATA);
    }

    private static BlueprintPinDefinition flowInput(String id) {
        return flowInput(id, BlueprintPinDefinitionCardinality.MULTIPLE);
    }

    private static BlueprintPinDefinition flowInput(String id, BlueprintPinDefinitionCardinality cardinality) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), "Execution input", BlueprintPinDirection.INPUT,
                BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE, cardinality, true, null, BlueprintPinKind.EXECUTION_FLOW);
    }

    private static BlueprintPinDefinition flowOutput(String id) {
        return new BlueprintPinDefinition(BlueprintIdentifier.of(id), "Execution output", BlueprintPinDirection.OUTPUT,
                BlueprintPinTypeSystem.EXECUTION_FLOW_TYPE, BlueprintPinDefinitionCardinality.MULTIPLE, false, null,
                BlueprintPinKind.EXECUTION_FLOW);
    }
}
