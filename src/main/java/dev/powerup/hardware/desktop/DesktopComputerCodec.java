package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceCodec;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareConfigurationConnection;
import dev.powerup.hardware.HardwareConnectionKind;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwarePowerConnection;
import dev.powerup.hardware.HardwarePowerPortProfile;
import dev.powerup.hardware.HardwarePortProfile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

public final class DesktopComputerCodec {
    private static final int MAGIC = 0x44534331;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_INSTANCE_BYTES = 4_096;

    private DesktopComputerCodec() {
    }

    public static byte[] encode(DesktopComputer computer) {
        if (computer == null) {
            throw new IllegalArgumentException("Desktop computer is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(1_024);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            DesktopCodecIO.writeUuid(output, computer.id());
            DesktopCodecIO.writeOptionalUuid(output, computer.ownerId());
            DesktopCodecIO.writeString(output, computer.platformKey().platformId(), DesktopLimits.MAX_ID_LENGTH);
            output.writeInt(computer.platformKey().revision());
            DesktopCodecIO.writeEnum(output, computer.platformStatus());
            DesktopCodecIO.writeEnum(output, computer.assemblyState());
            DesktopCodecIO.writeEnum(output, computer.readinessState());
            output.writeShort(computer.components().size());
            for (DesktopComponentAssignment assignment : computer.components()) {
                DesktopCodecIO.writeEnum(output, assignment.slot().type());
                output.writeInt(assignment.slot().index());
                output.writeInt(assignment.position());
                DesktopCodecIO.writeEnum(output, assignment.component().role());
                writeInstance(output, assignment.instance());
                writePorts(output, assignment.component().ports());
                writePowerPorts(output, assignment.component().powerPorts());
                DesktopCodecIO.writeOptionalDouble(output, assignment.component().powerDemandWatts());
                DesktopCodecIO.writeOptionalDouble(output, assignment.component().peakPowerDemandWatts());
            }
            output.writeShort(computer.connections().size());
            for (HardwareConfigurationConnection connection : computer.connections()) {
                DesktopCodecIO.writeString(output, connection.id(), DesktopLimits.MAX_ID_LENGTH);
                DesktopCodecIO.writeEnum(output, connection.kind());
                writeRef(output, connection.from());
                writeRef(output, connection.to());
            }
            output.writeShort(computer.powerConnections().size());
            for (HardwarePowerConnection connection : computer.powerConnections()) {
                DesktopCodecIO.writeString(output, connection.id(), DesktopLimits.MAX_ID_LENGTH);
                writeRef(output, connection.from());
                writeRef(output, connection.to());
                DesktopCodecIO.writeOptionalString(output, connection.railId(), DesktopLimits.MAX_ID_LENGTH);
            }
            output.flush();
            return footer(bytes.toByteArray());
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode desktop computer", error);
        }
    }

    public static DesktopComputer decode(byte[] record, HardwareModelRegistry registry, DesktopPlatformCatalog platforms) {
        if (registry == null || platforms == null) {
            throw new IllegalArgumentException("Desktop decode registries are required");
        }
        if (record == null || record.length < FOOTER_BYTES || record.length > DesktopLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid desktop computer record length");
        }
        int expected = DesktopCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) DesktopCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Desktop computer CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IOException("Unsupported desktop computer version");
            }
            UUID id = DesktopCodecIO.readUuid(input);
            Optional<UUID> owner = DesktopCodecIO.readOptionalUuid(input);
            DesktopPlatformKey platformKey = new DesktopPlatformKey(
                    DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH), input.readInt());
            DesktopCodecIO.readEnum(input, DesktopPlatformReferenceStatus.class);
            DesktopAssemblyState assemblyState = DesktopCodecIO.readEnum(input, DesktopAssemblyState.class);
            DesktopReadinessState readinessState = DesktopCodecIO.readEnum(input, DesktopReadinessState.class);
            int componentCount = input.readUnsignedShort();
            if (componentCount > DesktopLimits.MAX_COMPONENTS) {
                throw new IOException("Invalid desktop component count");
            }
            List<DesktopComponentAssignment> components = new ArrayList<>(componentCount);
            for (int index = 0; index < componentCount; index++) {
                DesktopSlotKey slot = new DesktopSlotKey(DesktopCodecIO.readEnum(input, DesktopSlotType.class), input.readInt());
                int position = input.readInt();
                HardwareComponentRole role = DesktopCodecIO.readEnum(input, HardwareComponentRole.class);
                HardwareComponentInstance instance = readInstance(input, registry);
                List<HardwarePortProfile> ports = readPorts(input);
                List<HardwarePowerPortProfile> powerPorts = readPowerPorts(input);
                OptionalDouble normal = DesktopCodecIO.readOptionalDouble(input);
                OptionalDouble peak = DesktopCodecIO.readOptionalDouble(input);
                components.add(new DesktopComponentAssignment(slot, position,
                        new DesktopInstalledComponent(instance, role, ports, powerPorts, normal, peak)));
            }
            int connectionCount = input.readUnsignedShort();
            if (connectionCount > DesktopLimits.MAX_DATA_CONNECTIONS) {
                throw new IOException("Invalid desktop data connection count");
            }
            List<HardwareConfigurationConnection> connections = new ArrayList<>(connectionCount);
            for (int index = 0; index < connectionCount; index++) {
                String connectionId = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
                HardwareConnectionKind kind = DesktopCodecIO.readEnum(input, HardwareConnectionKind.class);
                connections.add(new HardwareConfigurationConnection(connectionId, readRef(input), readRef(input), kind));
            }
            int powerCount = input.readUnsignedShort();
            if (powerCount > DesktopLimits.MAX_POWER_CONNECTIONS) {
                throw new IOException("Invalid desktop power connection count");
            }
            List<HardwarePowerConnection> powerConnections = new ArrayList<>(powerCount);
            for (int index = 0; index < powerCount; index++) {
                String connectionId = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
                HardwareComponentPortRef from = readRef(input);
                HardwareComponentPortRef to = readRef(input);
                Optional<String> rail = DesktopCodecIO.readOptionalString(input, DesktopLimits.MAX_ID_LENGTH);
                powerConnections.add(new HardwarePowerConnection(connectionId, from, to, rail));
            }
            if (input.available() != 0) {
                throw new IOException("Trailing desktop computer data");
            }
            DesktopPlatformResolution resolution = platforms.resolve(platformKey);
            return new DesktopComputer(id, owner, platformKey, resolution.definition(), resolution.status(), components,
                    connections, powerConnections, assemblyState, readinessState);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode desktop computer", error);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid desktop computer record", error);
        }
    }

    public static String encodeBase64(DesktopComputer computer) {
        String encoded = Base64.getEncoder().encodeToString(encode(computer));
        if (encoded.length() > DesktopLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded desktop computer is too large");
        }
        return encoded;
    }

    public static DesktopComputer decodeBase64(String encoded, HardwareModelRegistry registry, DesktopPlatformCatalog platforms) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > DesktopLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded desktop computer");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded);
            if (!Base64.getEncoder().encodeToString(decoded).equals(encoded)) {
                throw new IllegalArgumentException("Non-canonical desktop computer encoding");
            }
            return decode(decoded, registry, platforms);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded desktop computer", error);
        }
    }

    private static byte[] footer(byte[] payload) {
        if (payload.length + FOOTER_BYTES > DesktopLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Desktop computer exceeds its byte limit");
        }
        byte[] record = new byte[payload.length + FOOTER_BYTES];
        System.arraycopy(payload, 0, record, 0, payload.length);
        DesktopCodecIO.putInt(record, payload.length, (int) DesktopCodecIO.crc(payload, 0, payload.length));
        return record;
    }

    private static void writeInstance(DataOutputStream output, HardwareComponentInstance instance) throws IOException {
        byte[] encoded = HardwareComponentInstanceCodec.encode(instance);
        if (encoded.length > MAX_INSTANCE_BYTES) {
            throw new IOException("Nested hardware instance exceeds its byte limit");
        }
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private static HardwareComponentInstance readInstance(DataInputStream input, HardwareModelRegistry registry)
            throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > MAX_INSTANCE_BYTES || length > input.available()) {
            throw new IOException("Invalid nested hardware instance length");
        }
        return HardwareComponentInstanceCodec.decode(input.readNBytes(length), registry);
    }

    private static void writePorts(DataOutputStream output, List<HardwarePortProfile> ports) throws IOException {
        output.writeShort(ports.size());
        for (HardwarePortProfile port : ports) {
            DesktopCodecIO.writeString(output, port.id(), DesktopLimits.MAX_ID_LENGTH);
            writeInterface(output, port.specification());
            DesktopCodecIO.writeOptionalInt(output, port.lanes());
            DesktopCodecIO.writeOptionalInt(output, port.requiredLanes());
            DesktopCodecIO.writeEnumSet(output, port.requiredCapabilities());
        }
    }

    private static List<HardwarePortProfile> readPorts(DataInputStream input) throws IOException {
        int count = input.readUnsignedShort();
        if (count > DesktopLimits.MAX_PORTS) {
            throw new IOException("Invalid desktop data port count");
        }
        List<HardwarePortProfile> ports = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            String id = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
            HardwareInterfaceSpec specification = readInterface(input);
            OptionalInt lanes = DesktopCodecIO.readOptionalInt(input);
            OptionalInt requiredLanes = DesktopCodecIO.readOptionalInt(input);
            Set<HardwareInterfaceSpec.Capability> capabilities = DesktopCodecIO.readEnumSet(input,
                    HardwareInterfaceSpec.Capability.class);
            ports.add(new HardwarePortProfile(id, specification, lanes, requiredLanes, capabilities));
        }
        return ports;
    }

    private static void writeInterface(DataOutputStream output, HardwareInterfaceSpec specification) throws IOException {
        DesktopCodecIO.writeEnum(output, specification.type());
        DesktopCodecIO.writeEnum(output, specification.connectorType());
        DesktopCodecIO.writeEnum(output, specification.protocol());
        output.writeInt(specification.version());
        DesktopCodecIO.writeOptionalDouble(output, specification.bandwidthMegabitsPerSecond());
        DesktopCodecIO.writeEnum(output, specification.direction());
        DesktopCodecIO.writeEnumSet(output, specification.capabilities());
    }

    private static HardwareInterfaceSpec readInterface(DataInputStream input) throws IOException {
        HardwareInterfaceSpec.Type type = DesktopCodecIO.readEnum(input, HardwareInterfaceSpec.Type.class);
        HardwareInterfaceSpec.ConnectorType connector = DesktopCodecIO.readEnum(input, HardwareInterfaceSpec.ConnectorType.class);
        HardwareInterfaceSpec.Protocol protocol = DesktopCodecIO.readEnum(input, HardwareInterfaceSpec.Protocol.class);
        int version = input.readInt();
        OptionalDouble bandwidth = DesktopCodecIO.readOptionalDouble(input);
        HardwareInterfaceSpec.Direction direction = DesktopCodecIO.readEnum(input, HardwareInterfaceSpec.Direction.class);
        Set<HardwareInterfaceSpec.Capability> capabilities = DesktopCodecIO.readEnumSet(input,
                HardwareInterfaceSpec.Capability.class);
        return new HardwareInterfaceSpec(type, connector, protocol, version, bandwidth, direction, capabilities);
    }

    private static void writePowerPorts(DataOutputStream output, List<HardwarePowerPortProfile> ports) throws IOException {
        output.writeShort(ports.size());
        for (HardwarePowerPortProfile port : ports) {
            DesktopCodecIO.writeString(output, port.id(), DesktopLimits.MAX_ID_LENGTH);
            DesktopCodecIO.writeOptionalDouble(output, port.voltageVolts());
            DesktopCodecIO.writeOptionalDouble(output, port.currentAmps());
            DesktopCodecIO.writeOptionalDouble(output, port.powerWatts());
            DesktopCodecIO.writeOptionalDouble(output, port.voltageTolerancePercent());
            DesktopCodecIO.writeEnumSet(output, port.connectors());
            DesktopCodecIO.writeEnumSet(output, port.capabilities());
            DesktopCodecIO.writeOptionalString(output, port.railId(), DesktopLimits.MAX_ID_LENGTH);
        }
    }

    private static List<HardwarePowerPortProfile> readPowerPorts(DataInputStream input) throws IOException {
        int count = input.readUnsignedShort();
        if (count > DesktopLimits.MAX_PORTS) {
            throw new IOException("Invalid desktop power port count");
        }
        List<HardwarePowerPortProfile> ports = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            String id = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
            OptionalDouble voltage = DesktopCodecIO.readOptionalDouble(input);
            OptionalDouble current = DesktopCodecIO.readOptionalDouble(input);
            OptionalDouble power = DesktopCodecIO.readOptionalDouble(input);
            OptionalDouble tolerance = DesktopCodecIO.readOptionalDouble(input);
            Set<HardwareElectricalSpec.PowerConnectorType> connectors = DesktopCodecIO.readEnumSet(input,
                    HardwareElectricalSpec.PowerConnectorType.class);
            Set<HardwareInterfaceSpec.Capability> capabilities = DesktopCodecIO.readEnumSet(input,
                    HardwareInterfaceSpec.Capability.class);
            Optional<String> rail = DesktopCodecIO.readOptionalString(input, DesktopLimits.MAX_ID_LENGTH);
            ports.add(new HardwarePowerPortProfile(id, voltage, current, power, tolerance, connectors, capabilities, rail));
        }
        return ports;
    }

    private static void writeRef(DataOutputStream output, HardwareComponentPortRef ref) throws IOException {
        DesktopCodecIO.writeUuid(output, ref.componentId());
        DesktopCodecIO.writeString(output, ref.portId(), DesktopLimits.MAX_ID_LENGTH);
    }

    private static HardwareComponentPortRef readRef(DataInputStream input) throws IOException {
        return new HardwareComponentPortRef(DesktopCodecIO.readUuid(input),
                DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH));
    }
}
