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
        definitions.add(deviceOperation("powerup:device/machine/identity", "Machine identity",
                "Read a programmable machine identity and status.", "machine", "identity",
                List.of(dataInput("machineId", "str", true)), "dict"));
        definitions.add(deviceOperation("powerup:device/machine/inputs", "Machine inputs",
                "Read a programmable machine input inventory.", "machine", "inputs",
                List.of(dataInput("machineId", "str", true)), "dict"));
        definitions.add(deviceOperation("powerup:device/machine/outputs", "Machine outputs",
                "Read a programmable machine output inventory.", "machine", "outputs",
                List.of(dataInput("machineId", "str", true)), "dict"));
        definitions.add(deviceOperation("powerup:device/machine/energy", "Machine energy",
                "Read a programmable machine energy state.", "machine", "energy",
                List.of(dataInput("machineId", "str", true)), "list"));
        definitions.add(deviceOperation("powerup:device/machine/state", "Machine state",
                "Read a programmable machine lifecycle state.", "machine", "stateFor",
                List.of(dataInput("machineId", "str", true)), "str"));
        definitions.add(deviceOperation("powerup:device/machine/progress", "Machine progress",
                "Read a programmable machine processing progress.", "machine", "progressFor",
                List.of(dataInput("machineId", "str", true)), "int"));
        definitions.add(deviceFlowOperation("powerup:device/machine/start", "Start machine",
                "Start or resume a programmable machine.", "startFor",
                List.of(dataInput("machineId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/machine/stop", "Stop machine",
                "Stop a programmable machine and refund reserved inputs.", "stopFor",
                List.of(dataInput("machineId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/machine/configure", "Configure machine",
                "Configure a programmable machine recipe, speed, or route.", "configureFor",
                List.of(dataInput("machineId", "str", true), dataInput("key", "str", true),
                        dataInput("value", "str", true))));
        definitions.add(deviceOperation("powerup:device/robot/status", "Robot status",
                "Read a robot identity, hardware, and execution state.", "robot", "statusFor",
                List.of(dataInput("robotId", "str", true)), "dict"));
        definitions.add(deviceOperation("powerup:device/robot/hardware", "Robot hardware",
                "Read installed robot modules and durability.", "robot", "hardwareFor",
                List.of(dataInput("robotId", "str", true)), "dict"));
        definitions.add(deviceOperation("powerup:device/robot/energy", "Robot energy",
                "Read robot battery energy and capacity.", "robot", "energyFor",
                List.of(dataInput("robotId", "str", true)), "list"));
        definitions.add(deviceOperation("powerup:device/robot/lastOperation", "Robot last operation",
                "Read the last bounded robot movement result.", "robot", "lastOperationFor",
                List.of(dataInput("robotId", "str", true)), "dict"));
        definitions.add(deviceFlowOperation("powerup:device/robot/start", "Start robot program",
                "Start or resume an assigned robot program.", "robot", "startFor",
                List.of(dataInput("robotId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/robot/stop", "Stop robot program",
                "Stop robot program execution.", "robot", "stopFor",
                List.of(dataInput("robotId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/robot/pause", "Pause robot program",
                "Pause robot execution without cancelling its task.", "robot", "pauseFor",
                List.of(dataInput("robotId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/robot/resume", "Resume robot program",
                "Resume a paused robot task.", "robot", "resumeFor",
                List.of(dataInput("robotId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/robot/move", "Move robot",
                "Request one bounded robot movement step.", "robot", "moveFor",
                List.of(dataInput("robotId", "str", true), dataInput("dx", "int", true),
                        dataInput("dy", "int", true), dataInput("dz", "int", true))));
        definitions.add(deviceFlowOperation("powerup:device/robot/turnLeft", "Turn robot left",
                "Turn a robot left within its movement cooldown.", "robot", "turnLeftFor",
                List.of(dataInput("robotId", "str", true))));
        definitions.add(deviceFlowOperation("powerup:device/robot/turnRight", "Turn robot right",
                "Turn a robot right within its movement cooldown.", "robot", "turnRightFor",
                List.of(dataInput("robotId", "str", true))));
        definitions.add(deviceOperation("powerup:device/sensor/read", "Sensor read",
                "Read a combined sensor snapshot.", "sensor", "read", List.of(), "dict"));
        definitions.add(deviceOperation("powerup:device/sensor/available", "Sensor available",
                "Check whether a sensor reading is available.", "sensor", "available", List.of(), "bool"));
        definitions.add(deviceOperation("powerup:device/sensor/block", "Block detection",
                "Read the block at a relative offset.", "sensor", "block", List.of(dataInput("dx", "int", true),
                        dataInput("dy", "int", true), dataInput("dz", "int", true)), "dict"));
        definitions.add(deviceOperation("powerup:device/sensor/scan", "Block scanner",
                "Scan blocks within a bounded radius.", "sensor", "scan",
                List.of(dataInput("radius", "int", true)), "list"));
        definitions.add(deviceOperation("powerup:device/sensor/entities", "Entity detection",
                "Detect nearby entities, robots, and machines.", "sensor", "entities",
                List.of(dataInput("radius", "int", true)), "list"));
        definitions.add(deviceOperation("powerup:device/sensor/distance", "Distance",
                "Measure distance to a relative offset.", "sensor", "distance", List.of(dataInput("dx", "int", true),
                        dataInput("dy", "int", true), dataInput("dz", "int", true)), "int"));
        definitions.add(deviceOperation("powerup:device/sensor/energy", "Energy reading",
                "Read device energy storage.", "sensor", "energy", List.of(), "dict"));
        definitions.add(deviceOperation("powerup:device/sensor/environment", "Environment reading",
                "Read biome, time, and weather.", "sensor", "environment", List.of(), "dict"));
        definitions.add(deviceOperation("powerup:device/sensor/robotState", "Robot state",
                "Read robot operational state.", "sensor", "robotState", List.of(), "dict"));
        definitions.add(deviceOperation("powerup:device/sensor/blockId", "Block id",
                "Read the block identifier at a relative offset.", "sensor", "blockId",
                List.of(dataInput("dx", "int", true), dataInput("dy", "int", true), dataInput("dz", "int", true)),
                "str"));
        definitions.add(deviceOperation("powerup:device/sensor/blockSolid", "Block solid check",
                "Check whether a relative position is occupied by a solid block.", "sensor", "blockSolid",
                List.of(dataInput("dx", "int", true), dataInput("dy", "int", true), dataInput("dz", "int", true)),
                "bool"));
        definitions.add(deviceOperation("powerup:device/sensor/entityCount", "Entity count",
                "Count nearby entities, robots, and machines.", "sensor", "entityCount",
                List.of(dataInput("radius", "int", true)), "int"));
        definitions.add(deviceOperation("powerup:device/sensor/energyPercent", "Energy percent",
                "Read device energy as a percentage.", "sensor", "energyPercent", List.of(), "int"));
        definitions.add(deviceOperation("powerup:device/sensor/energyLow", "Energy low check",
                "Check whether device energy is low.", "sensor", "energyLow", List.of(), "bool"));
        definitions.add(deviceOperation("powerup:device/sensor/isDay", "Day check",
                "Check whether it is day time.", "sensor", "isDay", List.of(), "bool"));
        definitions.add(deviceOperation("powerup:device/sensor/isRaining", "Raining check",
                "Check whether it is raining.", "sensor", "isRaining", List.of(), "bool"));
        definitions.add(deviceOperation("powerup:device/network/wirelessAvailable", "Wireless availability",
                "Check whether a wireless link is available.", "network", "wirelessAvailable", List.of(), "bool"));
        definitions.add(deviceOperation("powerup:device/network/wirelessAddress", "Wireless address",
                "Read the device wireless address.", "network", "wirelessAddress", List.of(), "str"));
        definitions.add(deviceOperation("powerup:device/network/wirelessScan", "Wireless discovery",
                "Discover nearby wireless devices.", "network", "wirelessScan", List.of(), "list"));
        definitions.add(deviceOperation("powerup:device/network/signal", "Signal strength",
                "Read signal quality to a wireless address.", "network", "signal",
                List.of(dataInput("address", "str", true)), "int"));
        definitions.add(deviceOperation("powerup:device/network/send", "Network send",
                "Send a text message to a network address.", "network", "send",
                List.of(dataInput("address", "str", true), dataInput("message", "str", true)), "int"));
        definitions.add(deviceOperation("powerup:device/network/receive", "Network receive",
                "Receive a pending network message.", "network", "receive", List.of(), "dict"));
        definitions.add(deviceOperation("powerup:device/network/pending", "Pending message count",
                "Read the pending network message count.", "network", "pending", List.of(), "int"));
        definitions.add(deviceOperation("powerup:device/network/connected", "Transport status",
                "Check whether a wired network connection exists.", "network", "connected", List.of(), "bool"));
        definitions.add(deviceOperation("powerup:device/network/channel", "Channel configuration",
                "Read the wireless channel.", "network", "channel", List.of(), "str"));
        definitions.add(deviceOperation("powerup:device/network/setChannel", "Set channel",
                "Set the wireless channel.", "network", "setChannel",
                List.of(dataInput("channel", "str", true)), "bool"));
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
        return deviceDefinition(typeId, displayName, description, BlueprintNodeCategory.DEVICE, BlueprintNodeBehavior.PURE,
                allInputs, List.of(dataOutput("result", outputType)), "powerup." + module, function);
    }

    private static BlueprintNodeTypeDefinition deviceFlowOperation(String typeId, String displayName, String description,
                                                                    String function, List<BlueprintPinDefinition> inputs) {
        return deviceFlowOperation(typeId, displayName, description, "powerup.machine", function, inputs);
    }

    private static BlueprintNodeTypeDefinition deviceFlowOperation(String typeId, String displayName, String description,
                                                                    String module, String function,
                                                                    List<BlueprintPinDefinition> inputs) {
        List<BlueprintPinDefinition> allInputs = new ArrayList<>();
        allInputs.add(flowInput("exec-in", BlueprintPinDefinitionCardinality.SINGLE));
        allInputs.addAll(inputs);
        return deviceDefinition(typeId, displayName, description, BlueprintNodeCategory.DEVICE,
                BlueprintNodeBehavior.CONTROL_FLOW, allInputs, List.of(flowOutput("exec-out")),
                module.startsWith("powerup.") ? module : "powerup." + module, function);
    }

    private static BlueprintNodeTypeDefinition deviceDefinition(String typeId, String displayName, String description,
                                                                 BlueprintNodeCategory category, BlueprintNodeBehavior behavior,
                                                                 List<BlueprintPinDefinition> inputs,
                                                                 List<BlueprintPinDefinition> outputs, String module, String function) {
        return new BlueprintNodeTypeDefinition(BlueprintTypeIdentifier.of(typeId), BlueprintVersion.V1_0, displayName,
                description, category, behavior, inputs, outputs, BlueprintMetadata.empty(),
                new BlueprintMetadata(Map.of("module", module, "function", function)));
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
