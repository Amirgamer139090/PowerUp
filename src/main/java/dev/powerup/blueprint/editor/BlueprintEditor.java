package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintCompilationResult;
import dev.powerup.blueprint.BlueprintCompiler;
import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintDiagnosticCodes;
import dev.powerup.blueprint.BlueprintGraph;
import dev.powerup.blueprint.BlueprintIdentifier;
import dev.powerup.blueprint.BlueprintMetadata;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintNodeTypeDefinition;
import dev.powerup.blueprint.BlueprintPin;
import dev.powerup.blueprint.BlueprintPinDefinition;
import dev.powerup.blueprint.BlueprintPinDirection;
import dev.powerup.blueprint.BlueprintPinKind;
import dev.powerup.blueprint.BlueprintPinTypeSystem;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.BlueprintRegistryGraphValidator;
import dev.powerup.blueprint.BlueprintValidationResult;
import dev.powerup.blueprint.BlueprintVersion;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BlueprintEditor {
    public static final String PROGRAM_NAME_KEY = "name";
    private static final Set<String> COMPARISON_OPERATORS = Set.of("==", "!=", "<", "<=", ">", ">=");
    private final BlueprintNodeRegistry registry;
    private final BlueprintPinTypeSystem typeSystem;
    private final BlueprintEditorLimits limits;
    private final Deque<BlueprintGraph> undo = new ArrayDeque<>();
    private final Deque<BlueprintGraph> redo = new ArrayDeque<>();
    private BlueprintGraph savedGraph;
    private BlueprintEditorState state;

    public BlueprintEditor(BlueprintGraph initialGraph, BlueprintNodeRegistry registry) {
        this(initialGraph, registry, BlueprintEditorLimits.defaults(), BlueprintPinTypeSystem.exact());
    }

    public BlueprintEditor(BlueprintGraph initialGraph, BlueprintNodeRegistry registry, BlueprintEditorLimits limits,
                           BlueprintPinTypeSystem typeSystem) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.typeSystem = Objects.requireNonNull(typeSystem, "typeSystem");
        this.savedGraph = Objects.requireNonNull(initialGraph, "initialGraph");
        this.state = new BlueprintEditorState(initialGraph, Set.of(), Set.of(), BlueprintViewport.defaults(), null,
                false, validate(initialGraph).diagnostics(), 0, false, false);
    }

    public static BlueprintEditor empty(String graphId, BlueprintNodeRegistry registry) {
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of(graphId), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), List.of(), List.of());
        return new BlueprintEditor(graph, registry);
    }

    public static BlueprintEditor createDefault(String graphId, BlueprintNodeRegistry registry) {
        BlueprintNodeRegistry definitions = Objects.requireNonNull(registry, "registry");
        BlueprintNodeTypeDefinition entry = definition(definitions, "powerup:control/entry");
        BlueprintNodeTypeDefinition end = definition(definitions, "powerup:control/end");
        BlueprintNode entryNode = node("entry", entry, BlueprintPosition.of(0, 0), BlueprintMetadata.empty());
        BlueprintNode endNode = node("end", end, BlueprintPosition.of(260, 0), BlueprintMetadata.empty());
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of(graphId), BlueprintVersion.V1_0,
                new BlueprintMetadata(Map.of(PROGRAM_NAME_KEY, "Blueprint Program")), List.of(entryNode, endNode),
                List.of(new BlueprintConnection(BlueprintIdentifier.of("flow-1"), BlueprintIdentifier.of("entry"),
                        BlueprintIdentifier.of("exec-out"), BlueprintIdentifier.of("end"), BlueprintIdentifier.of("exec-in"))));
        return new BlueprintEditor(graph, definitions);
    }

    public BlueprintEditorState state() {
        return state;
    }

    public BlueprintGraph graph() {
        return state.graph();
    }

    public BlueprintNodeRegistry registry() {
        return registry;
    }

    public BlueprintEditorLimits limits() {
        return limits;
    }

    public BlueprintEditorOperationResult addNode(String nodeTypeId, BlueprintPosition position,
                                                   BlueprintMetadata configuration) {
        return addNode(nextId("node", nodeIds()), nodeTypeId, position, configuration);
    }

    public BlueprintEditorOperationResult addNode(String nodeId, String nodeTypeId, BlueprintPosition position,
                                                   BlueprintMetadata configuration) {
        if (nodeId == null || !BlueprintIdentifier.isValid(nodeId, 64)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_NODE, "Invalid node identifier", String.valueOf(nodeId));
        }
        if (nodeIds().contains(nodeId)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_NODE, "Duplicate node identifier", nodeId);
        }
        final BlueprintNodeTypeDefinition definition;
        try {
            definition = definition(registry, nodeTypeId);
        } catch (RuntimeException error) {
            return failure(BlueprintEditorDiagnosticCodes.UNKNOWN_NODE_TYPE, "Unknown node type", String.valueOf(nodeTypeId));
        }
        if (!validPosition(position)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_POSITION, "Invalid node position", String.valueOf(nodeId));
        }
        BlueprintMetadata actualConfiguration = configuration == null ? defaultConfiguration(definition) : configuration;
        String configurationError = configurationError(definition, actualConfiguration);
        if (configurationError != null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONFIGURATION, configurationError, String.valueOf(nodeId));
        }
        BlueprintNode node = node(nodeId, definition, position, actualConfiguration);
        List<BlueprintNode> nodes = new ArrayList<>(graph().nodes());
        nodes.add(node);
        return edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), nodes, graph().connections()));
    }

    public BlueprintEditorOperationResult removeNode(String nodeId) {
        BlueprintNode node = node(nodeId);
        if (node == null) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
        }
        List<BlueprintNode> nodes = graph().nodes().stream().filter(candidate -> !candidate.id().value().equals(nodeId))
                .toList();
        List<BlueprintConnection> connections = graph().connections().stream()
                .filter(connection -> !connection.sourceNodeId().value().equals(nodeId)
                        && !connection.destinationNodeId().value().equals(nodeId)).toList();
        BlueprintEditorOperationResult result = edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(),
                nodes, connections));
        if (result.isSuccess()) {
            selectNothingForMissingNodes();
            if (state.pendingConnection() != null && state.pendingConnection().nodeId().equals(nodeId)) {
                state = stateWithPending(null);
            }
        }
        return result;
    }

    public BlueprintEditorOperationResult moveNode(String nodeId, double x, double y) {
        BlueprintNode node = node(nodeId);
        if (node == null) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
        }
        BlueprintPosition position = BlueprintPosition.of(x, y);
        if (!validPosition(position)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_POSITION, "Invalid node position", String.valueOf(nodeId));
        }
        List<BlueprintNode> nodes = graph().nodes().stream().map(candidate -> candidate.id().value().equals(nodeId)
                ? new BlueprintNode(candidate.id(), candidate.nodeType(), candidate.nodeTypeVersion(), position,
                        candidate.metadata(), candidate.pins()) : candidate).toList();
        return edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), nodes, graph().connections()));
    }

    public BlueprintEditorOperationResult removeNodes(Set<String> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_NODE, "No nodes selected", "selection");
        }
        for (String nodeId : nodeIds) {
            if (node(nodeId) == null) {
                return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
            }
        }
        List<BlueprintNode> nodes = graph().nodes().stream().filter(candidate -> !nodeIds.contains(candidate.id().value()))
                .toList();
        List<BlueprintConnection> connections = graph().connections().stream()
                .filter(connection -> !nodeIds.contains(connection.sourceNodeId().value())
                        && !nodeIds.contains(connection.destinationNodeId().value())).toList();
        BlueprintEditorOperationResult result = edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(),
                nodes, connections));
        if (result.isSuccess()) {
            selectNothingForMissingNodes();
            if (state.pendingConnection() != null && nodeIds.contains(state.pendingConnection().nodeId())) {
                state = stateWithPending(null);
            }
        }
        return result;
    }

    public BlueprintEditorOperationResult moveNodes(Map<String, BlueprintPosition> positions) {
        if (positions == null || positions.isEmpty()) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_POSITION, "No node positions supplied", "selection");
        }
        for (var entry : positions.entrySet()) {
            if (node(entry.getKey()) == null || !validPosition(entry.getValue())) {
                return failure(BlueprintEditorDiagnosticCodes.INVALID_POSITION, "Invalid node position",
                        String.valueOf(entry.getKey()));
            }
        }
        List<BlueprintNode> nodes = graph().nodes().stream().map(candidate -> {
            BlueprintPosition position = positions.get(candidate.id().value());
            return position == null || candidate.position().equals(position) ? candidate
                    : new BlueprintNode(candidate.id(), candidate.nodeType(), candidate.nodeTypeVersion(), position,
                            candidate.metadata(), candidate.pins());
        }).toList();
        return edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), nodes, graph().connections()));
    }

    public BlueprintEditorOperationResult connect(String sourceNodeId, String sourcePinId, String destinationNodeId,
                                                   String destinationPinId) {
        return connect(nextId("connection", connectionIds()), sourceNodeId, sourcePinId, destinationNodeId,
                destinationPinId);
    }

    public BlueprintEditorOperationResult connect(String connectionId, String sourceNodeId, String sourcePinId,
                                                   String destinationNodeId, String destinationPinId) {
        if (connectionId == null || !BlueprintIdentifier.isValid(connectionId, 64)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONNECTION, "Invalid connection identifier",
                    String.valueOf(connectionId));
        }
        if (connectionIds().contains(connectionId)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONNECTION, "Duplicate connection identifier",
                    String.valueOf(connectionId));
        }
        BlueprintNode source = node(sourceNodeId);
        BlueprintNode destination = node(destinationNodeId);
        if (source == null || destination == null) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Connection node does not exist",
                    String.valueOf(sourceNodeId) + "->" + String.valueOf(destinationNodeId));
        }
        BlueprintPinDefinition sourceDefinition = definitionPin(source, sourcePinId);
        BlueprintPinDefinition destinationDefinition = definitionPin(destination, destinationPinId);
        if (sourceDefinition == null || destinationDefinition == null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_PIN, "Connection pin does not exist",
                    String.valueOf(sourcePinId) + "->" + String.valueOf(destinationPinId));
        }
        if (sourceDefinition.direction() != BlueprintPinDirection.OUTPUT
                || destinationDefinition.direction() != BlueprintPinDirection.INPUT) {
            return failure(BlueprintEditorDiagnosticCodes.INCOMPATIBLE_CONNECTION,
                    "Connections must use an output source and input destination", String.valueOf(connectionId));
        }
        if (sourceDefinition.kind() != destinationDefinition.kind()) {
            return failure(BlueprintEditorDiagnosticCodes.INCOMPATIBLE_CONNECTION,
                    "Data and execution-flow pins cannot be connected", String.valueOf(connectionId));
        }
        if (!typeSystem.areCompatible(sourceDefinition, destinationDefinition)) {
            return failure(BlueprintEditorDiagnosticCodes.INCOMPATIBLE_CONNECTION, "Pin data types are incompatible",
                    sourceDefinition.dataType() + "->" + destinationDefinition.dataType());
        }
        if (wouldDuplicateEdge(sourceNodeId, sourcePinId, destinationNodeId, destinationPinId)) {
            return failure(BlueprintEditorDiagnosticCodes.DUPLICATE_CONNECTION, "Duplicate connection edge",
                    String.valueOf(connectionId));
        }
        if (!hasCardinality(source, sourceDefinition, destination, destinationDefinition)) {
            return failure(BlueprintEditorDiagnosticCodes.CARDINALITY_VIOLATION, "Pin connection limit exceeded",
                    String.valueOf(connectionId));
        }
        BlueprintConnection connection = new BlueprintConnection(BlueprintIdentifier.of(connectionId),
                BlueprintIdentifier.of(sourceNodeId), BlueprintIdentifier.of(sourcePinId),
                BlueprintIdentifier.of(destinationNodeId), BlueprintIdentifier.of(destinationPinId));
        List<BlueprintConnection> connections = new ArrayList<>(graph().connections());
        connections.add(connection);
        BlueprintGraph candidate = new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), graph().nodes(),
                connections);
        return edit(candidate);
    }

    public BlueprintEditorOperationResult disconnect(String connectionId) {
        if (!connectionIds().contains(connectionId)) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Connection does not exist", String.valueOf(connectionId));
        }
        return edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), graph().nodes(),
                graph().connections().stream().filter(connection -> !connection.id().value().equals(connectionId)).toList()));
    }

    public BlueprintEditorOperationResult disconnectPins(String sourceNodeId, String sourcePinId, String destinationNodeId,
                                                          String destinationPinId) {
        List<BlueprintConnection> remaining = graph().connections().stream()
                .filter(connection -> !matches(connection, sourceNodeId, sourcePinId, destinationNodeId, destinationPinId))
                .toList();
        if (remaining.size() == graph().connections().size()) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Connection does not exist",
                    String.valueOf(sourceNodeId) + ":" + String.valueOf(sourcePinId));
        }
        return edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), graph().nodes(), remaining));
    }

    public BlueprintEditorOperationResult updateConfiguration(String nodeId, BlueprintMetadata configuration) {
        BlueprintNode node = node(nodeId);
        if (node == null) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
        }
        BlueprintNodeTypeDefinition definition;
        try {
            definition = definition(registry, node.nodeType());
        } catch (RuntimeException error) {
            return failure(BlueprintEditorDiagnosticCodes.UNKNOWN_NODE_TYPE, "Unknown node type", node.nodeType());
        }
        String error = configurationError(definition, configuration);
        if (error != null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONFIGURATION, error, String.valueOf(nodeId));
        }
        List<BlueprintNode> nodes = graph().nodes().stream().map(candidate -> candidate.id().value().equals(nodeId)
                ? new BlueprintNode(candidate.id(), candidate.nodeType(), candidate.nodeTypeVersion(), candidate.position(),
                        configuration, candidate.pins()) : candidate).toList();
        return edit(new BlueprintGraph(graph().id(), graph().version(), graph().metadata(), nodes, graph().connections()));
    }

    public BlueprintEditorOperationResult updateConstantValue(String nodeId, String value) {
        BlueprintNode node = node(nodeId);
        if (node == null) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
        }
        if (!node.nodeType().startsWith("powerup:constant/")) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONFIGURATION, "Node is not a constant", String.valueOf(nodeId));
        }
        Map<String, String> entries = new LinkedHashMap<>(node.metadata().entries());
        entries.put("value", value);
        return updateConfiguration(nodeId, new BlueprintMetadata(entries));
    }

    public BlueprintEditorOperationResult setProgramName(String programName) {
        if (programName == null || programName.isBlank() || programName.length() > limits.maxProgramNameLength()
                || containsControl(programName)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONFIGURATION, "Invalid program name", "graph");
        }
        Map<String, String> entries = new LinkedHashMap<>(graph().metadata().entries());
        entries.put(PROGRAM_NAME_KEY, programName);
        return edit(new BlueprintGraph(graph().id(), graph().version(), new BlueprintMetadata(entries), graph().nodes(),
                graph().connections()));
    }

    public String programName() {
        return graph().metadata().entries().getOrDefault(PROGRAM_NAME_KEY, graph().id().value());
    }

    public BlueprintEditorOperationResult selectNode(String nodeId) {
        if (nodeId == null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_NODE, "Node identifier is missing", "selection");
        }
        return selectNodes(Set.of(nodeId));
    }

    public BlueprintEditorOperationResult selectNodes(Set<String> nodeIds) {
        if (nodeIds == null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_NODE, "Node selection is missing", "selection");
        }
        Set<String> selected = new java.util.TreeSet<>();
        for (String nodeId : nodeIds) {
            if (node(nodeId) == null) {
                return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
            }
            selected.add(nodeId);
        }
        state = new BlueprintEditorState(graph(), selected, Set.of(), state.viewport(), state.pendingConnection(),
                state.dirty(), state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult toggleNodeSelection(String nodeId) {
        if (node(nodeId) == null) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Node does not exist", String.valueOf(nodeId));
        }
        Set<String> selected = new java.util.TreeSet<>(state.selectedNodeIds());
        if (!selected.add(nodeId)) {
            selected.remove(nodeId);
        }
        return selectNodes(selected);
    }

    public BlueprintEditorOperationResult selectConnection(String connectionId) {
        if (!connectionIds().contains(connectionId)) {
            return failure(BlueprintEditorDiagnosticCodes.NOT_FOUND, "Connection does not exist", String.valueOf(connectionId));
        }
        state = new BlueprintEditorState(graph(), Set.of(), Set.of(connectionId), state.viewport(), state.pendingConnection(),
                state.dirty(), state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult clearSelection() {
        state = new BlueprintEditorState(graph(), Set.of(), Set.of(), state.viewport(), state.pendingConnection(),
                state.dirty(), state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult setViewport(BlueprintViewport viewport) {
        if (viewport == null || !Double.isFinite(viewport.x()) || !Double.isFinite(viewport.y())
                || Math.abs(viewport.x()) > limits.maxPositionCoordinate()
                || Math.abs(viewport.y()) > limits.maxPositionCoordinate() || viewport.zoom() < limits.minZoom()
                || viewport.zoom() > limits.maxZoom()) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_VIEWPORT, "Invalid editor viewport", "viewport");
        }
        state = new BlueprintEditorState(graph(), state.selectedNodeIds(), state.selectedConnectionIds(), viewport,
                state.pendingConnection(), state.dirty(), state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult pan(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_VIEWPORT, "Invalid editor pan", "viewport");
        }
        double x = state.viewport().x() + dx;
        double y = state.viewport().y() + dy;
        if (!Double.isFinite(x) || !Double.isFinite(y) || Math.abs(x) > limits.maxPositionCoordinate()
                || Math.abs(y) > limits.maxPositionCoordinate()) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_VIEWPORT, "Invalid editor pan", "viewport");
        }
        return setViewport(new BlueprintViewport(x, y, state.viewport().zoom()));
    }

    public BlueprintEditorOperationResult zoom(double factor) {
        if (!Double.isFinite(factor) || factor <= 0) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_VIEWPORT, "Invalid editor zoom", "viewport");
        }
        double zoom = state.viewport().zoom() * factor;
        if (!Double.isFinite(zoom) || zoom < limits.minZoom() || zoom > limits.maxZoom()) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_VIEWPORT, "Invalid editor zoom", "viewport");
        }
        return setViewport(new BlueprintViewport(state.viewport().x(), state.viewport().y(), zoom));
    }

    public BlueprintEditorOperationResult zoomAt(double factor, double screenX, double screenY,
                                                  double originX, double originY) {
        try {
            BlueprintViewport updated = new BlueprintCanvasTransform(originX, originY, state.viewport())
                    .zoomAt(factor, screenX, screenY, limits.minZoom(), limits.maxZoom());
            return setViewport(updated);
        } catch (RuntimeException error) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_VIEWPORT, "Invalid cursor zoom", "viewport");
        }
    }

    public BlueprintEditorOperationResult beginConnection(String nodeId, String pinId) {
        BlueprintNode node = node(nodeId);
        if (node == null || definitionPin(node, pinId) == null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_PIN, "Pin does not exist", String.valueOf(nodeId) + ":"
                    + String.valueOf(pinId));
        }
        if (definitionPin(node, pinId).direction() != BlueprintPinDirection.OUTPUT) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_DIRECTION, "Connections must start at an output pin",
                    String.valueOf(nodeId) + ":" + String.valueOf(pinId));
        }
        state = stateWithPending(new BlueprintPinRef(nodeId, pinId));
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult cancelPendingConnection() {
        state = stateWithPending(null);
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult completeConnection(String destinationNodeId, String destinationPinId) {
        BlueprintPinRef pending = state.pendingConnection();
        if (pending == null) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONNECTION, "No pending connection", "canvas");
        }
        BlueprintEditorOperationResult result = connect(pending.nodeId(), pending.pinId(), destinationNodeId,
                destinationPinId);
        if (result.isSuccess()) {
            state = stateWithPending(null);
        }
        return result;
    }

    public BlueprintEditorOperationResult undo() {
        if (undo.isEmpty()) {
            return failure(BlueprintEditorDiagnosticCodes.UNDO_EMPTY, "Nothing to undo", "history");
        }
        redo.push(graph());
        trim(redo);
        BlueprintGraph restored = undo.pop();
        return restore(restored);
    }

    public BlueprintEditorOperationResult redo() {
        if (redo.isEmpty()) {
            return failure(BlueprintEditorDiagnosticCodes.REDO_EMPTY, "Nothing to redo", "history");
        }
        undo.push(graph());
        trim(undo);
        BlueprintGraph restored = redo.pop();
        return restore(restored);
    }

    public BlueprintEditorOperationResult markSaved() {
        savedGraph = graph();
        state = new BlueprintEditorState(graph(), state.selectedNodeIds(), state.selectedConnectionIds(), state.viewport(),
                state.pendingConnection(), false, state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
        return BlueprintEditorOperationResult.success(graph());
    }

    public BlueprintEditorOperationResult replaceFromServer(BlueprintGraph graph) {
        Objects.requireNonNull(graph, "graph");
        BlueprintValidationResult validation = validate(graph);
        List<BlueprintDiagnostic> blocking = validation.diagnostics().stream()
                .filter(diagnostic -> !diagnostic.code().equals(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING))
                .toList();
        if (!blocking.isEmpty()) {
            return failure(BlueprintEditorDiagnosticCodes.VALIDATION_FAILED, "Server graph is invalid",
                    blocking.toString());
        }
        savedGraph = graph;
        undo.clear();
        redo.clear();
        state = new BlueprintEditorState(graph, Set.of(), Set.of(), state.viewport(), null, false,
                validation.diagnostics(), state.revision() + 1, false, false);
        return BlueprintEditorOperationResult.success(graph, validation.diagnostics());
    }

    public BlueprintValidationResult validate() {
        BlueprintValidationResult result = validate(graph());
        state = new BlueprintEditorState(graph(), state.selectedNodeIds(), state.selectedConnectionIds(), state.viewport(),
                state.pendingConnection(), state.dirty(), result.diagnostics(), state.revision(), state.canUndo(),
                state.canRedo());
        return result;
    }

    public BlueprintCompilationResult compile() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(graph(), registry);
        state = new BlueprintEditorState(graph(), state.selectedNodeIds(), state.selectedConnectionIds(), state.viewport(),
                state.pendingConnection(), state.dirty(), result.diagnostics(), state.revision(), state.canUndo(),
                state.canRedo());
        return result;
    }

    private BlueprintEditorOperationResult edit(BlueprintGraph candidate) {
        if (graph().equals(candidate)) {
            return failure(BlueprintEditorDiagnosticCodes.INVALID_CONFIGURATION, "Edit does not change the graph", "graph");
        }
        BlueprintValidationResult validation = validate(candidate);
        List<BlueprintDiagnostic> blocking = validation.diagnostics().stream()
                .filter(diagnostic -> !diagnostic.code().equals(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING)).toList();
        if (!blocking.isEmpty()) {
            return failure(BlueprintEditorDiagnosticCodes.VALIDATION_FAILED, "Graph edit violates graph invariants",
                    blocking.toString());
        }
        undo.push(graph());
        trim(undo);
        redo.clear();
        long revision = state.revision() + 1;
        state = new BlueprintEditorState(candidate, retainedNodes(candidate, state.selectedNodeIds()),
                retainedConnections(candidate, state.selectedConnectionIds()), state.viewport(), state.pendingConnection(),
                !candidate.equals(savedGraph), validation.diagnostics(), revision, !undo.isEmpty(), !redo.isEmpty());
        return BlueprintEditorOperationResult.success(candidate, validation.diagnostics());
    }

    private BlueprintEditorOperationResult restore(BlueprintGraph restored) {
        long revision = state.revision() + 1;
        state = new BlueprintEditorState(restored, retainedNodes(restored, state.selectedNodeIds()),
                retainedConnections(restored, state.selectedConnectionIds()), state.viewport(), null,
                !restored.equals(savedGraph), validate(restored).diagnostics(), revision, !undo.isEmpty(), !redo.isEmpty());
        return BlueprintEditorOperationResult.success(restored, state.diagnostics());
    }

    private BlueprintValidationResult validate(BlueprintGraph graph) {
        try {
            return BlueprintRegistryGraphValidator.validate(graph, registry, typeSystem);
        } catch (RuntimeException error) {
            return new BlueprintValidationResult(List.of(new BlueprintDiagnostic(
                    BlueprintEditorDiagnosticCodes.INTERNAL_ERROR, "Editor validation failed", error.getClass().getSimpleName())));
        }
    }

    private BlueprintEditorOperationResult failure(String code, String message, String context) {
        BlueprintDiagnostic diagnostic = new BlueprintDiagnostic(code, message, context);
        state = new BlueprintEditorState(graph(), state.selectedNodeIds(), state.selectedConnectionIds(), state.viewport(),
                state.pendingConnection(), state.dirty(), List.of(diagnostic), state.revision(), state.canUndo(),
                state.canRedo());
        return BlueprintEditorOperationResult.failure(List.of(diagnostic));
    }

    private BlueprintEditorState stateWithPending(BlueprintPinRef pending) {
        return new BlueprintEditorState(graph(), state.selectedNodeIds(), state.selectedConnectionIds(), state.viewport(),
                pending, state.dirty(), state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
    }

    private void selectNothingForMissingNodes() {
        state = new BlueprintEditorState(graph(), retainedNodes(graph(), state.selectedNodeIds()),
                retainedConnections(graph(), state.selectedConnectionIds()), state.viewport(), state.pendingConnection(),
                state.dirty(), state.diagnostics(), state.revision(), state.canUndo(), state.canRedo());
    }

    private static Set<String> retainedNodes(BlueprintGraph graph, Set<String> ids) {
        Set<String> result = new HashSet<>();
        for (String id : ids) {
            if (graph.nodes().stream().anyMatch(node -> node.id().value().equals(id))) {
                result.add(id);
            }
        }
        return result;
    }

    private static Set<String> retainedConnections(BlueprintGraph graph, Set<String> ids) {
        Set<String> result = new HashSet<>();
        for (String id : ids) {
            if (graph.connections().stream().anyMatch(connection -> connection.id().value().equals(id))) {
                result.add(id);
            }
        }
        return result;
    }

    private void trim(Deque<BlueprintGraph> history) {
        while (history.size() > limits.maxHistory()) {
            history.removeLast();
        }
    }

    private boolean validPosition(BlueprintPosition position) {
        return position != null && position.isFinite() && Math.abs(position.x()) <= limits.maxPositionCoordinate()
                && Math.abs(position.y()) <= limits.maxPositionCoordinate();
    }

    private BlueprintNode node(String id) {
        for (BlueprintNode node : graph().nodes()) {
            if (node.id().value().equals(id)) {
                return node;
            }
        }
        return null;
    }

    private Set<String> nodeIds() {
        Set<String> result = new HashSet<>();
        for (BlueprintNode node : graph().nodes()) {
            result.add(node.id().value());
        }
        return result;
    }

    private Set<String> connectionIds() {
        Set<String> result = new HashSet<>();
        for (BlueprintConnection connection : graph().connections()) {
            result.add(connection.id().value());
        }
        return result;
    }

    private static String nextId(String prefix, Set<String> existing) {
        int index = 1;
        while (existing.contains(prefix + "-" + index)) {
            index++;
        }
        return prefix + "-" + index;
    }

    public boolean canConnect(String sourceNodeId, String sourcePinId, String destinationNodeId, String destinationPinId) {
        BlueprintNode source = node(sourceNodeId);
        BlueprintNode destination = node(destinationNodeId);
        if (source == null || destination == null) {
            return false;
        }
        BlueprintPinDefinition sourceDefinition = definitionPin(source, sourcePinId);
        BlueprintPinDefinition destinationDefinition = definitionPin(destination, destinationPinId);
        return sourceDefinition != null && destinationDefinition != null
                && sourceDefinition.direction() == BlueprintPinDirection.OUTPUT
                && destinationDefinition.direction() == BlueprintPinDirection.INPUT
                && sourceDefinition.kind() == destinationDefinition.kind()
                && typeSystem.areCompatible(sourceDefinition, destinationDefinition)
                && !wouldDuplicateEdge(sourceNodeId, sourcePinId, destinationNodeId, destinationPinId)
                && hasCardinality(source, sourceDefinition, destination, destinationDefinition);
    }

    private boolean wouldDuplicateEdge(String sourceNode, String sourcePin, String destinationNode, String destinationPin) {
        return graph().connections().stream().anyMatch(connection -> matches(connection, sourceNode, sourcePin,
                destinationNode, destinationPin));
    }

    private static boolean matches(BlueprintConnection connection, String sourceNode, String sourcePin,
                                   String destinationNode, String destinationPin) {
        return connection.sourceNodeId().value().equals(sourceNode) && connection.sourcePinId().value().equals(sourcePin)
                && connection.destinationNodeId().value().equals(destinationNode)
                && connection.destinationPinId().value().equals(destinationPin);
    }

    private boolean hasCardinality(BlueprintNode source, BlueprintPinDefinition sourceDefinition, BlueprintNode destination,
                                   BlueprintPinDefinition destinationDefinition) {
        if (sourceDefinition.cardinality() == dev.powerup.blueprint.BlueprintPinDefinitionCardinality.SINGLE) {
            long outgoing = graph().connections().stream().filter(connection -> connection.sourceNodeId().value()
                    .equals(source.id().value()) && connection.sourcePinId().value().equals(sourceDefinition.id().value())).count();
            if (outgoing > 0) {
                return false;
            }
        }
        if (destinationDefinition.cardinality() == dev.powerup.blueprint.BlueprintPinDefinitionCardinality.SINGLE) {
            long incoming = graph().connections().stream().filter(connection -> connection.destinationNodeId().value()
                    .equals(destination.id().value()) && connection.destinationPinId().value().equals(
                            destinationDefinition.id().value())).count();
            if (incoming > 0) {
                return false;
            }
        }
        return true;
    }

    private BlueprintPinDefinition definitionPin(BlueprintNode node, String pinId) {
        try {
            return definition(registry, node.nodeType()).pin(pinId).orElse(null);
        } catch (RuntimeException error) {
            return null;
        }
    }

    private static BlueprintNodeTypeDefinition definition(BlueprintNodeRegistry registry, String typeId) {
        return registry.lookup(typeId).orElseThrow(() -> new IllegalArgumentException("Unknown node type"));
    }

    private static BlueprintNode node(String id, BlueprintNodeTypeDefinition definition, BlueprintPosition position,
                                      BlueprintMetadata metadata) {
        List<BlueprintPin> pins = definition.pins().stream().map(pin -> new BlueprintPin(pin.id(), pin.direction(),
                pin.dataType(), pin.graphCardinality())).toList();
        return new BlueprintNode(BlueprintIdentifier.of(id), definition.typeId().value(), definition.version(), position,
                metadata, pins);
    }

    private static BlueprintMetadata defaultConfiguration(BlueprintNodeTypeDefinition definition) {
        Map<String, String> values = new LinkedHashMap<>();
        for (var entry : definition.configurationSchema().entries().entrySet()) {
            String key = entry.getKey();
            if (key.equals("operator")) {
                values.put(key, "==");
            } else if (key.equals("value")) {
                values.put(key, switch (entry.getValue()) {
                    case "int" -> "0";
                    case "bool" -> "false";
                    case "str" -> "";
                    default -> "";
                });
            }
        }
        return new BlueprintMetadata(values);
    }

    private static String configurationError(BlueprintNodeTypeDefinition definition, BlueprintMetadata configuration) {
        if (configuration == null) {
            return "Configuration is missing";
        }
        for (var entry : definition.configurationSchema().entries().entrySet()) {
            String value = configuration.entries().get(entry.getKey());
            if (value == null) {
                return "Missing configuration value: " + entry.getKey();
            }
            String error = literalError(value, entry.getValue());
            if (error != null) {
                return error;
            }
        }
        if (definition.typeId().value().equals("powerup:logic/compare")) {
            String operator = configuration.entries().get("operator");
            if (operator == null || !COMPARISON_OPERATORS.contains(operator)) {
                return "Unsupported comparison operator";
            }
        }
        if (definition.typeId().value().startsWith("powerup:constant/")) {
            String value = configuration.entries().get("value");
            String dataType = definition.pins().stream().filter(pin -> pin.direction() == BlueprintPinDirection.OUTPUT)
                    .findFirst().map(BlueprintPinDefinition::dataType).orElse("str");
            String error = literalError(value, dataType);
            if (error != null) {
                return error;
            }
        }
        return null;
    }

    private static String literalError(String value, String dataType) {
        if (value == null || containsControl(value)) {
            return "Invalid literal value";
        }
        return switch (dataType) {
            case "int" -> validInteger(value) ? null : "Integer value must be a signed 64-bit decimal";
            case "bool" -> value.equals("true") || value.equals("false") ? null : "Boolean value must be true or false";
            case "str" -> null;
            default -> "Unsupported configuration data type";
        };
    }

    private static boolean validInteger(String value) {
        if (!value.matches("-?[0-9]+")) {
            return false;
        }
        try {
            BigInteger integer = new BigInteger(value);
            return integer.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) >= 0
                    && integer.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) <= 0;
        } catch (NumberFormatException error) {
            return false;
        }
    }

    private static boolean containsControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}
