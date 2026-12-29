package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintDiagnosticCodes;
import dev.powerup.blueprint.BlueprintGraph;
import dev.powerup.blueprint.BlueprintGraphValidator;
import dev.powerup.blueprint.BlueprintIdentifier;
import dev.powerup.blueprint.BlueprintMetadata;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintPin;
import dev.powerup.blueprint.BlueprintPinCardinality;
import dev.powerup.blueprint.BlueprintPinDirection;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.BlueprintRegistryGraphValidator;
import dev.powerup.blueprint.BlueprintValidationLimits;
import dev.powerup.blueprint.BlueprintValidationResult;
import dev.powerup.blueprint.BlueprintVersion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;

public final class BlueprintGraphCodec {
    private static final int MAGIC = 0x42504731;
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 24;
    private static final int FOOTER_SIZE = 4;
    private static final int OVERHEAD = HEADER_SIZE + FOOTER_SIZE;
    private static final int MAX_DIRECTION = 1;
    private static final int MAX_CARDINALITY = 3;

    private BlueprintGraphCodec() {
    }

    public static byte[] encode(BlueprintGraph graph) {
        return encode(graph, BlueprintGraphCodecLimits.defaults());
    }

    public static byte[] encode(BlueprintGraph graph, BlueprintGraphCodecLimits limits) {
        Objects.requireNonNull(limits, "limits");
        if (graph == null) {
            throw new BlueprintGraphCodecException("GRAPH_CODEC_INVALID", "Blueprint graph is missing");
        }
        if (graph.nodes().size() > limits.maxNodes() || graph.connections().size() > limits.maxConnections()) {
            throw new BlueprintGraphCodecException("GRAPH_CODEC_LIMIT", "Blueprint graph exceeds codec collection limits");
        }
        try {
            ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
            DataOutputStream payload = new DataOutputStream(payloadBytes);
            writeString(payload, graph.id() == null ? null : graph.id().value(), limits.maxStringBytes());
            writeVersion(payload, graph.version());
            writeMetadata(payload, graph.metadata(), limits);
            payload.writeInt(graph.nodes().size());
            List<BlueprintNode> nodes = new ArrayList<>(graph.nodes());
            nodes.sort(Comparator.comparing(node -> node.id() == null ? "" : node.id().value()));
            for (BlueprintNode node : nodes) {
                writeNode(payload, node, limits);
                checkSize(payloadBytes.size(), limits.maxRecordBytes());
            }
            payload.writeInt(graph.connections().size());
            List<BlueprintConnection> connections = new ArrayList<>(graph.connections());
            connections.sort(Comparator.comparing(connection -> connection.id() == null ? "" : connection.id().value()));
            for (BlueprintConnection connection : connections) {
                writeString(payload, connection.id() == null ? null : connection.id().value(), limits.maxStringBytes());
                writeString(payload, connection.sourceNodeId() == null ? null : connection.sourceNodeId().value(),
                        limits.maxStringBytes());
                writeString(payload, connection.sourcePinId() == null ? null : connection.sourcePinId().value(),
                        limits.maxStringBytes());
                writeString(payload, connection.destinationNodeId() == null ? null : connection.destinationNodeId().value(),
                        limits.maxStringBytes());
                writeString(payload, connection.destinationPinId() == null ? null : connection.destinationPinId().value(),
                        limits.maxStringBytes());
                checkSize(payloadBytes.size(), limits.maxRecordBytes());
            }
            payload.flush();
            byte[] payloadData = payloadBytes.toByteArray();
            checkSize(payloadData.length, limits.maxRecordBytes() - OVERHEAD);
            byte[] header = new byte[HEADER_SIZE];
            putInt(header, 0, MAGIC);
            putShort(header, 4, VERSION);
            putShort(header, 6, HEADER_SIZE);
            putInt(header, 8, payloadData.length);
            putInt(header, 12, 0);
            putInt(header, 16, (int) crc(payloadData));
            putInt(header, 20, 0);
            byte[] record = new byte[HEADER_SIZE + payloadData.length + FOOTER_SIZE];
            System.arraycopy(header, 0, record, 0, HEADER_SIZE);
            System.arraycopy(payloadData, 0, record, HEADER_SIZE, payloadData.length);
            putInt(record, record.length - FOOTER_SIZE, (int) crc(record, 0, record.length - FOOTER_SIZE));
            if (record.length > limits.maxRecordBytes()) {
                throw new BlueprintGraphCodecException("GRAPH_CODEC_LIMIT", "Blueprint graph record exceeds its byte limit");
            }
            return record;
        } catch (IOException error) {
            throw new BlueprintGraphCodecException("GRAPH_CODEC_INVALID", "Cannot encode Blueprint graph", List.of(
                    new BlueprintDiagnostic("GRAPH_CODEC_INVALID", "Cannot encode Blueprint graph", "graph")));
        }
    }

    public static BlueprintGraph decode(byte[] record) {
        return decode(record, BlueprintGraphCodecLimits.defaults(), null);
    }

    public static BlueprintGraph decode(byte[] record, BlueprintGraphCodecLimits limits) {
        return decode(record, limits, null);
    }

    public static BlueprintGraph decode(byte[] record, BlueprintNodeRegistry registry) {
        return decode(record, BlueprintGraphCodecLimits.defaults(), registry);
    }

    public static BlueprintGraph decodeForEditing(byte[] record, BlueprintNodeRegistry registry) {
        return decodeForEditing(record, BlueprintGraphCodecLimits.defaults(), registry);
    }

    public static BlueprintGraph decodeForEditing(byte[] record, BlueprintGraphCodecLimits limits,
                                                  BlueprintNodeRegistry registry) {
        BlueprintGraphDecodeResult result = tryDecodeForEditing(record, limits, registry);
        if (!result.isSuccess()) {
            throw new BlueprintGraphCodecException("GRAPH_CODEC_INVALID", "Blueprint graph decoding failed",
                    result.diagnostics());
        }
        return result.graphOrThrow();
    }

    public static BlueprintGraph decode(byte[] record, BlueprintGraphCodecLimits limits, BlueprintNodeRegistry registry) {
        BlueprintGraphDecodeResult result = tryDecode(record, limits, registry);
        if (!result.isSuccess()) {
            throw new BlueprintGraphCodecException("GRAPH_CODEC_INVALID", "Blueprint graph decoding failed",
                    result.diagnostics());
        }
        return result.graphOrThrow();
    }

    public static BlueprintGraphDecodeResult tryDecode(byte[] record) {
        return tryDecode(record, BlueprintGraphCodecLimits.defaults(), null);
    }

    public static BlueprintGraphDecodeResult tryDecode(byte[] record, BlueprintNodeRegistry registry) {
        return tryDecode(record, BlueprintGraphCodecLimits.defaults(), registry);
    }

    public static BlueprintGraphDecodeResult tryDecode(byte[] record, BlueprintGraphCodecLimits limits,
                                                        BlueprintNodeRegistry registry) {
        return tryDecode(record, limits, registry, false);
    }

    public static BlueprintGraphDecodeResult tryDecodeForEditing(byte[] record, BlueprintGraphCodecLimits limits,
                                                                  BlueprintNodeRegistry registry) {
        return tryDecode(record, limits, registry, true);
    }

    private static BlueprintGraphDecodeResult tryDecode(byte[] record, BlueprintGraphCodecLimits limits,
                                                         BlueprintNodeRegistry registry, boolean editing) {
        Objects.requireNonNull(limits, "limits");
        if (record == null || record.length < OVERHEAD || record.length > limits.maxRecordBytes()) {
            return failure("GRAPH_CODEC_LIMIT", "Invalid Blueprint graph record size");
        }
        int expectedFooter = readInt(record, record.length - FOOTER_SIZE);
        if (expectedFooter != (int) crc(record, 0, record.length - FOOTER_SIZE)) {
            return failure("GRAPH_CODEC_CRC", "Blueprint graph footer CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, HEADER_SIZE));
            if (input.readInt() != MAGIC) {
                return failure("GRAPH_CODEC_MAGIC", "Invalid Blueprint graph magic");
            }
            int version = input.readUnsignedShort();
            int headerSize = input.readUnsignedShort();
            long payloadLength = Integer.toUnsignedLong(input.readInt());
            long flags = Integer.toUnsignedLong(input.readInt());
            long payloadCrc = Integer.toUnsignedLong(input.readInt());
            long reserved = Integer.toUnsignedLong(input.readInt());
            if (version != VERSION || headerSize != HEADER_SIZE) {
                return failure("GRAPH_CODEC_VERSION", "Unsupported Blueprint graph format version");
            }
            if (flags != 0 || reserved != 0 || payloadLength != record.length - OVERHEAD) {
                return failure("GRAPH_CODEC_HEADER", "Invalid Blueprint graph header");
            }
            byte[] payloadData = new byte[(int) payloadLength];
            System.arraycopy(record, HEADER_SIZE, payloadData, 0, payloadData.length);
            if (payloadCrc != crc(payloadData)) {
                return failure("GRAPH_CODEC_CRC", "Blueprint graph payload CRC mismatch");
            }
            DataInputStream inputPayload = new DataInputStream(new ByteArrayInputStream(payloadData));
            BlueprintIdentifier graphId = identifier(readString(inputPayload, limits.maxStringBytes()));
            BlueprintVersion graphVersion = readVersion(inputPayload);
            BlueprintMetadata metadata = readMetadata(inputPayload, limits);
            long nodeCount = Integer.toUnsignedLong(inputPayload.readInt());
            if (nodeCount > limits.maxNodes() || nodeCount > inputPayload.available()) {
                return failure("GRAPH_CODEC_LIMIT", "Blueprint graph node count exceeds its limit or payload");
            }
            List<BlueprintNode> nodes = new ArrayList<>();
            for (long index = 0; index < nodeCount; index++) {
                nodes.add(readNode(inputPayload, limits));
            }
            long connectionCount = Integer.toUnsignedLong(inputPayload.readInt());
            if (connectionCount > limits.maxConnections() || connectionCount > inputPayload.available()) {
                return failure("GRAPH_CODEC_LIMIT", "Blueprint graph connection count exceeds its limit or payload");
            }
            List<BlueprintConnection> connections = new ArrayList<>();
            for (long index = 0; index < connectionCount; index++) {
                BlueprintIdentifier connectionId = identifier(readString(inputPayload, limits.maxStringBytes()));
                BlueprintIdentifier sourceNode = identifier(readString(inputPayload, limits.maxStringBytes()));
                BlueprintIdentifier sourcePin = identifier(readString(inputPayload, limits.maxStringBytes()));
                BlueprintIdentifier destinationNode = identifier(readString(inputPayload, limits.maxStringBytes()));
                BlueprintIdentifier destinationPin = identifier(readString(inputPayload, limits.maxStringBytes()));
                connections.add(new BlueprintConnection(connectionId, sourceNode, sourcePin, destinationNode, destinationPin));
            }
            if (inputPayload.available() != 0) {
                return failure("GRAPH_CODEC_TRAILING", "Trailing Blueprint graph payload data");
            }
            BlueprintGraph graph = new BlueprintGraph(graphId, graphVersion, metadata, nodes, connections);
            if (editing && registry != null) {
                BlueprintValidationResult validation = BlueprintRegistryGraphValidator.validate(graph, registry);
                List<BlueprintDiagnostic> blocking = validation.diagnostics().stream()
                        .filter(diagnostic -> !diagnostic.code().equals(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING))
                        .toList();
                if (!blocking.isEmpty()) {
                    return BlueprintGraphDecodeResult.failure(blocking);
                }
            } else {
                BlueprintValidationResult structural = BlueprintGraphValidator.validate(graph, validationLimits(limits));
                if (structural.hasErrors()) {
                    return BlueprintGraphDecodeResult.failure(structural.diagnostics());
                }
                if (registry != null) {
                    BlueprintValidationResult semantic = BlueprintRegistryGraphValidator.validate(graph, registry);
                    if (semantic.hasErrors()) {
                        return BlueprintGraphDecodeResult.failure(semantic.diagnostics());
                    }
                }
            }
            return BlueprintGraphDecodeResult.success(graph);
        } catch (IOException | RuntimeException error) {
            return failure("GRAPH_CODEC_INVALID", "Malformed Blueprint graph record: "
                    + error.getClass().getSimpleName());
        }
    }

    private static void writeNode(DataOutputStream output, BlueprintNode node, BlueprintGraphCodecLimits limits)
            throws IOException {
        writeString(output, node.id() == null ? null : node.id().value(), limits.maxStringBytes());
        writeString(output, node.nodeType(), limits.maxStringBytes());
        writeVersion(output, node.nodeTypeVersion());
        if (node.position() == null) {
            throw new IOException("Node position is missing");
        }
        output.writeDouble(node.position().x());
        output.writeDouble(node.position().y());
        writeMetadata(output, node.metadata(), limits);
        if (node.pins().size() > limits.maxPins()) {
            throw new IOException("Too many node pins");
        }
        output.writeShort(node.pins().size());
        List<BlueprintPin> pins = new ArrayList<>(node.pins());
        pins.sort(Comparator.comparing(pin -> pin.id() == null ? "" : pin.id().value()));
        for (BlueprintPin pin : pins) {
            writeString(output, pin.id() == null ? null : pin.id().value(), limits.maxStringBytes());
            if (pin.direction() == null || pin.direction().ordinal() > MAX_DIRECTION || pin.cardinality() == null
                    || pin.cardinality().ordinal() > MAX_CARDINALITY) {
                throw new IOException("Invalid pin metadata");
            }
            output.writeByte(pin.direction().ordinal());
            writeString(output, pin.dataType(), limits.maxStringBytes());
            output.writeByte(pin.cardinality().ordinal());
        }
    }

    private static BlueprintNode readNode(DataInputStream input, BlueprintGraphCodecLimits limits) throws IOException {
        BlueprintIdentifier id = identifier(readString(input, limits.maxStringBytes()));
        String type = readString(input, limits.maxStringBytes());
        BlueprintVersion version = readVersion(input);
        double x = input.readDouble();
        double y = input.readDouble();
        BlueprintMetadata metadata = readMetadata(input, limits);
        int pinCount = input.readUnsignedShort();
        if (pinCount > limits.maxPins()) {
            throw new IOException("Too many node pins");
        }
        List<BlueprintPin> pins = new ArrayList<>(pinCount);
        for (int index = 0; index < pinCount; index++) {
            BlueprintIdentifier pinId = identifier(readString(input, limits.maxStringBytes()));
            int direction = input.readUnsignedByte();
            String dataType = readString(input, limits.maxStringBytes());
            int cardinality = input.readUnsignedByte();
            if (direction > MAX_DIRECTION || cardinality > MAX_CARDINALITY) {
                throw new IOException("Invalid pin metadata");
            }
            pins.add(new BlueprintPin(pinId, BlueprintPinDirection.values()[direction], dataType,
                    BlueprintPinCardinality.values()[cardinality]));
        }
        return new BlueprintNode(id, type, version, BlueprintPosition.of(x, y), metadata, pins);
    }

    private static void writeMetadata(DataOutputStream output, BlueprintMetadata metadata, BlueprintGraphCodecLimits limits)
            throws IOException {
        if (metadata == null || metadata.entries().size() > limits.maxMetadataEntries()) {
            throw new IOException("Invalid or excessive graph metadata");
        }
        output.writeShort(metadata.entries().size());
        List<Map.Entry<String, String>> entries = new ArrayList<>(metadata.entries().entrySet());
        entries.sort(Map.Entry.comparingByKey());
        for (Map.Entry<String, String> entry : entries) {
            writeString(output, entry.getKey(), 256);
            writeString(output, entry.getValue(), limits.maxStringBytes());
        }
    }

    private static BlueprintMetadata readMetadata(DataInputStream input, BlueprintGraphCodecLimits limits)
            throws IOException {
        int count = input.readUnsignedShort();
        if (count > limits.maxMetadataEntries()) {
            throw new IOException("Too many graph metadata entries");
        }
        Map<String, String> values = new java.util.TreeMap<>();
        for (int index = 0; index < count; index++) {
            String key = readString(input, 256);
            String value = readString(input, limits.maxStringBytes());
            if (values.putIfAbsent(key, value) != null) {
                throw new IOException("Duplicate graph metadata key");
            }
        }
        return new BlueprintMetadata(values);
    }

    private static void writeVersion(DataOutputStream output, BlueprintVersion version) throws IOException {
        if (version == null || version.major() < 0 || version.major() > 65_535 || version.minor() < 0
                || version.minor() > 65_535) {
            throw new IOException("Invalid graph version");
        }
        output.writeShort(version.major());
        output.writeShort(version.minor());
    }

    private static BlueprintVersion readVersion(DataInputStream input) throws IOException {
        return new BlueprintVersion(input.readUnsignedShort(), input.readUnsignedShort());
    }

    private static void writeString(DataOutputStream output, String value, int maximum) throws IOException {
        if (value == null) {
            throw new IOException("Required graph string is missing");
        }
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > maximum || encoded.length > 65_535) {
            throw new IOException("Graph string exceeds its byte limit");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input, int maximum) throws IOException {
        int length = input.readUnsignedShort();
        if (length > maximum || length > input.available()) {
            throw new IOException("Invalid graph string length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical graph string");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid graph string encoding", error);
        }
    }

    private static BlueprintIdentifier identifier(String value) {
        return new BlueprintIdentifier(value);
    }

    private static BlueprintValidationLimits validationLimits(BlueprintGraphCodecLimits limits) {
        return new BlueprintValidationLimits(1, limits.maxNodes(), limits.maxPins(), 256, limits.maxConnections(),
                limits.maxMetadataEntries(), 256, limits.maxStringBytes(), 64, 256, limits.maxPositionCoordinate());
    }

    private static BlueprintGraphDecodeResult failure(String code, String message) {
        return BlueprintGraphDecodeResult.failure(List.of(new BlueprintDiagnostic(code, message, "graph")));
    }

    private static void checkSize(int size, int maximum) throws IOException {
        if (size > maximum) {
            throw new IOException("Blueprint graph record exceeds its byte limit");
        }
    }

    private static long crc(byte[] bytes) {
        return crc(bytes, 0, bytes.length);
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static void putShort(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 8);
        target[offset + 1] = (byte) value;
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    private static int readInt(byte[] source, int offset) {
        return (source[offset] & 0xFF) << 24 | (source[offset + 1] & 0xFF) << 16
                | (source[offset + 2] & 0xFF) << 8 | source[offset + 3] & 0xFF;
    }
}
