package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareClearance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareFirmwareCapability;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwarePlatformContext;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.HardwareSlotAssignment;
import dev.powerup.hardware.HardwareSlotKind;
import dev.powerup.hardware.engineering.EngineeringQuantity;
import dev.powerup.hardware.engineering.EngineeringUnit;
import dev.powerup.hardware.platform.DevicePinDefinition;
import dev.powerup.hardware.platform.DevicePinKey;
import dev.powerup.hardware.platform.DevicePlatformMetadata;
import dev.powerup.hardware.platform.IntegratedComponentDefinition;
import dev.powerup.hardware.platform.PinCapability;
import dev.powerup.hardware.platform.PinType;
import dev.powerup.hardware.platform.PlatformCapability;
import dev.powerup.hardware.platform.PlatformFamily;
import dev.powerup.hardware.platform.PlatformPortDefinition;
import dev.powerup.hardware.platform.PlatformPowerSpec;
import dev.powerup.hardware.platform.PlatformThermalSpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;

public final class DevicePlatformDefinitionCodec {
    private static final int MAGIC = 0x50544631;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_QUANTITY_CHARS = 128;

    private DevicePlatformDefinitionCodec() {
    }

    public static byte[] encode(DesktopPlatformDefinition definition) {
        if (definition == null) {
            throw new IllegalArgumentException("Platform definition is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(1_024);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            writeDefinition(output, definition);
            output.flush();
            return footer(bytes.toByteArray());
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode platform definition", error);
        }
    }

    public static DesktopPlatformDefinition decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > DesktopLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid platform definition record length");
        }
        int expected = DesktopCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) DesktopCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Platform definition CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IOException("Unsupported platform definition version");
            }
            DesktopPlatformDefinition definition = readDefinition(input);
            if (input.available() != 0) {
                throw new IOException("Trailing platform definition data");
            }
            return definition;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode platform definition", error);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid platform definition record", error);
        }
    }

    public static String encodeBase64(DesktopPlatformDefinition definition) {
        String encoded = Base64.getEncoder().encodeToString(encode(definition));
        if (encoded.length() > DesktopLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded platform definition is too large");
        }
        return encoded;
    }

    public static DesktopPlatformDefinition decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > DesktopLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded platform definition");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded);
            if (!Base64.getEncoder().encodeToString(decoded).equals(encoded)) {
                throw new IllegalArgumentException("Non-canonical platform definition encoding");
            }
            return decode(decoded);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded platform definition", error);
        }
    }

    private static byte[] footer(byte[] payload) {
        if (payload.length + FOOTER_BYTES > DesktopLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Platform definition exceeds its byte limit");
        }
        byte[] record = new byte[payload.length + FOOTER_BYTES];
        System.arraycopy(payload, 0, record, 0, payload.length);
        DesktopCodecIO.putInt(record, payload.length, (int) DesktopCodecIO.crc(payload, 0, payload.length));
        return record;
    }

    private static void writeDefinition(DataOutputStream output, DesktopPlatformDefinition definition) throws IOException {
        DesktopCodecIO.writeString(output, definition.key().platformId(), DesktopLimits.MAX_ID_LENGTH);
        output.writeInt(definition.key().revision());
        DesktopCodecIO.writeString(output, definition.name(), 128);
        DesktopCodecIO.writeString(output, definition.manufacturer(), 128);
        output.writeShort(definition.slots().size());
        for (DesktopSlotDefinition slot : definition.slots()) {
            writeSlot(output, slot);
        }
        writeContext(output, definition.context());
        DesktopCodecIO.writeEnum(output, definition.origin());
        output.writeBoolean(definition.obsolete());
        writeOptionalModelKey(output, definition.motherboardModel());
        writeOptionalModelKey(output, definition.caseModel());
        output.writeBoolean(definition.devicePlatform().isPresent());
        if (definition.devicePlatform().isPresent()) {
            writeMetadata(output, definition.devicePlatform().orElseThrow());
        }
    }

    private static DesktopPlatformDefinition readDefinition(DataInputStream input) throws IOException {
        DesktopPlatformKey key = new DesktopPlatformKey(DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH), input.readInt());
        String name = DesktopCodecIO.readString(input, 128);
        String manufacturer = DesktopCodecIO.readString(input, 128);
        int slotCount = input.readUnsignedShort();
        if (slotCount == 0 || slotCount > DesktopLimits.MAX_SLOTS) {
            throw new IOException("Invalid platform slot count");
        }
        List<DesktopSlotDefinition> slots = new ArrayList<>(slotCount);
        for (int index = 0; index < slotCount; index++) {
            slots.add(readSlot(input));
        }
        HardwarePlatformContext context = readContext(input);
        DesktopPlatformOrigin origin = DesktopCodecIO.readEnum(input, DesktopPlatformOrigin.class);
        boolean obsolete = input.readBoolean();
        Optional<HardwareModelKey> motherboard = readOptionalModelKey(input);
        Optional<HardwareModelKey> caseModel = readOptionalModelKey(input);
        Optional<DevicePlatformMetadata> metadata = input.readBoolean() ? Optional.of(readMetadata(input)) : Optional.empty();
        return new DesktopPlatformDefinition(key, name, manufacturer, slots, context, origin, obsolete, motherboard, caseModel, metadata);
    }

    private static void writeSlot(DataOutputStream output, DesktopSlotDefinition slot) throws IOException {
        DesktopCodecIO.writeEnum(output, slot.key().type());
        output.writeInt(slot.key().index());
        DesktopCodecIO.writeEnum(output, slot.role());
        output.writeBoolean(slot.required());
        output.writeBoolean(slot.bootDevice());
        HardwareSlotAssignment assignment = slot.assignment();
        DesktopCodecIO.writeString(output, assignment.id(), DesktopLimits.MAX_ID_LENGTH);
        DesktopCodecIO.writeEnum(output, assignment.kind());
        output.writeInt(assignment.capacity());
        output.writeBoolean(assignment.exclusive());
        output.writeBoolean(assignment.socket().isPresent());
        if (assignment.socket().isPresent()) {
            DesktopCodecIO.writeEnum(output, assignment.socket().orElseThrow());
        }
        output.writeBoolean(assignment.clearance().isPresent());
        if (assignment.clearance().isPresent()) {
            HardwareClearance clearance = assignment.clearance().orElseThrow();
            output.writeDouble(clearance.widthMillimeters());
            output.writeDouble(clearance.heightMillimeters());
            output.writeDouble(clearance.depthMillimeters());
        }
        DesktopCodecIO.writeEnumSet(output, assignment.mounts());
        writeOptionalEnumSet(output, slot.memoryTechnologies());
        writeOptionalEnumSet(output, slot.protocols());
        DesktopCodecIO.writeOptionalInt(output, slot.requiredLanes());
        DesktopCodecIO.writeEnumSet(output, slot.requiredCapabilities());
        DesktopCodecIO.writeEnumSet(output, slot.supportedFormFactors());
        output.writeBoolean(slot.electrical().isPresent());
        if (slot.electrical().isPresent()) {
            writeElectrical(output, slot.electrical().orElseThrow());
        }
    }

    private static DesktopSlotDefinition readSlot(DataInputStream input) throws IOException {
        DesktopSlotKey key = new DesktopSlotKey(DesktopCodecIO.readEnum(input, DesktopSlotType.class), input.readInt());
        HardwareComponentRole role = DesktopCodecIO.readEnum(input, HardwareComponentRole.class);
        boolean required = input.readBoolean();
        boolean boot = input.readBoolean();
        String assignmentId = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
        HardwareSlotKind kind = DesktopCodecIO.readEnum(input, HardwareSlotKind.class);
        int capacity = input.readInt();
        boolean exclusive = input.readBoolean();
        Optional<HardwarePhysicalSpec.SocketType> socket = input.readBoolean()
                ? Optional.of(DesktopCodecIO.readEnum(input, HardwarePhysicalSpec.SocketType.class)) : Optional.empty();
        Optional<HardwareClearance> clearance = input.readBoolean() ? Optional.of(new HardwareClearance(
                input.readDouble(), input.readDouble(), input.readDouble())) : Optional.empty();
        Set<HardwarePhysicalSpec.MountType> mounts = DesktopCodecIO.readEnumSet(input, HardwarePhysicalSpec.MountType.class);
        Optional<Set<HardwareMemoryTechnology>> memory = readOptionalEnumSet(input, HardwareMemoryTechnology.class);
        Optional<Set<HardwareInterfaceSpec.Protocol>> protocols = readOptionalEnumSet(input, HardwareInterfaceSpec.Protocol.class);
        OptionalInt lanes = DesktopCodecIO.readOptionalInt(input);
        Set<HardwareInterfaceSpec.Capability> capabilities = DesktopCodecIO.readEnumSet(input,
                HardwareInterfaceSpec.Capability.class);
        Set<HardwarePhysicalSpec.FormFactor> formFactors = DesktopCodecIO.readEnumSet(input,
                HardwarePhysicalSpec.FormFactor.class);
        Optional<DesktopElectricalRequirements> electrical = input.readBoolean()
                ? Optional.of(readElectrical(input)) : Optional.empty();
        return new DesktopSlotDefinition(key, role, required, boot,
                new HardwareSlotAssignment(assignmentId, kind, capacity, exclusive, socket, clearance, mounts), memory, protocols,
                lanes, capabilities, formFactors, electrical);
    }

    private static void writeContext(DataOutputStream output, HardwarePlatformContext context) throws IOException {
        DesktopCodecIO.writeString(output, context.platformId(), DesktopLimits.MAX_ID_LENGTH);
        DesktopCodecIO.writeOptionalString(output, context.architecture(), 128);
        DesktopCodecIO.writeOptionalInt(output, context.firmwareVersion());
        output.writeBoolean(context.capabilities().isPresent());
        if (context.capabilities().isPresent()) {
            List<HardwareFirmwareCapability> capabilities = new ArrayList<>(context.capabilities().orElseThrow());
            if (capabilities.size() > 64) {
                throw new IOException("Platform firmware capability count exceeds its bound");
            }
            capabilities.sort(Comparator.comparing(HardwareFirmwareCapability::identifier)
                    .thenComparingInt(HardwareFirmwareCapability::version));
            output.writeShort(capabilities.size());
            for (HardwareFirmwareCapability capability : capabilities) {
                DesktopCodecIO.writeString(output, capability.identifier(), DesktopLimits.MAX_ID_LENGTH);
                output.writeInt(capability.version());
            }
        }
        writeOptionalEnumSet(output, context.memoryTechnologies());
        writeOptionalEnumSet(output, context.bootProtocols());
        writeOptionalBoolean(output, context.secureBootRequired());
        writeOptionalBoolean(output, context.secureBootSupported());
    }

    private static HardwarePlatformContext readContext(DataInputStream input) throws IOException {
        String platformId = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
        Optional<String> architecture = DesktopCodecIO.readOptionalString(input, 128);
        OptionalInt firmware = DesktopCodecIO.readOptionalInt(input);
        Optional<Set<HardwareFirmwareCapability>> capabilities;
        if (input.readBoolean()) {
            int count = input.readUnsignedShort();
            if (count > 64) {
                throw new IOException("Invalid platform firmware capability count");
            }
            Set<HardwareFirmwareCapability> values = new java.util.HashSet<>();
            for (int index = 0; index < count; index++) {
                if (!values.add(new HardwareFirmwareCapability(DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH),
                        input.readInt()))) {
                    throw new IOException("Duplicate platform firmware capability");
                }
            }
            capabilities = Optional.of(values);
        } else {
            capabilities = Optional.empty();
        }
        Optional<Set<HardwareMemoryTechnology>> memory = readOptionalEnumSet(input, HardwareMemoryTechnology.class);
        Optional<Set<HardwareInterfaceSpec.Protocol>> protocols = readOptionalEnumSet(input, HardwareInterfaceSpec.Protocol.class);
        Optional<Boolean> secureRequired = readOptionalBoolean(input);
        Optional<Boolean> secureSupported = readOptionalBoolean(input);
        return new HardwarePlatformContext(platformId, architecture, firmware, capabilities, memory, protocols, secureRequired,
                secureSupported);
    }

    private static void writeElectrical(DataOutputStream output, DesktopElectricalRequirements electrical) throws IOException {
        writeQuantity(output, electrical.voltage());
        DesktopCodecIO.writeEnumSet(output, electrical.connectors());
        writeQuantity(output, electrical.minimumCapacity());
        writeQuantity(output, electrical.maximumCapacity());
    }

    private static DesktopElectricalRequirements readElectrical(DataInputStream input) throws IOException {
        Optional<EngineeringQuantity> voltage = readQuantity(input);
        Set<HardwareElectricalSpec.PowerConnectorType> connectors = DesktopCodecIO.readEnumSet(input,
                HardwareElectricalSpec.PowerConnectorType.class);
        Optional<EngineeringQuantity> minimum = readQuantity(input);
        Optional<EngineeringQuantity> maximum = readQuantity(input);
        return new DesktopElectricalRequirements(voltage, connectors, minimum, maximum);
    }

    private static void writeQuantity(DataOutputStream output, Optional<EngineeringQuantity> quantity) throws IOException {
        output.writeBoolean(quantity.isPresent());
        if (quantity.isPresent()) {
            EngineeringQuantity value = quantity.orElseThrow();
            DesktopCodecIO.writeString(output, value.value().toPlainString(), MAX_QUANTITY_CHARS);
            DesktopCodecIO.writeEnum(output, value.unit());
        }
    }

    private static Optional<EngineeringQuantity> readQuantity(DataInputStream input) throws IOException {
        if (!input.readBoolean()) {
            return Optional.empty();
        }
        String value = DesktopCodecIO.readString(input, MAX_QUANTITY_CHARS);
        EngineeringUnit unit = DesktopCodecIO.readEnum(input, EngineeringUnit.class);
        return Optional.of(EngineeringQuantity.of(value, unit));
    }

    private static void writeMetadata(DataOutputStream output, DevicePlatformMetadata metadata) throws IOException {
        DesktopCodecIO.writeEnum(output, metadata.family());
        output.writeShort(metadata.integratedComponents().size());
        for (IntegratedComponentDefinition component : metadata.integratedComponents()) {
            DesktopCodecIO.writeEnum(output, component.slot().type());
            output.writeInt(component.slot().index());
            output.writeInt(component.position());
            writeModelKey(output, component.modelKey());
            DesktopCodecIO.writeEnum(output, component.role());
            output.writeBoolean(component.required());
        }
        output.writeShort(metadata.ports().size());
        for (PlatformPortDefinition port : metadata.ports()) {
            DesktopCodecIO.writeEnum(output, port.slot().type());
            output.writeInt(port.slot().index());
            output.writeInt(port.position());
            writePort(output, port.profile());
            DesktopCodecIO.writeEnum(output, port.scope());
            output.writeInt(port.capacity());
            output.writeBoolean(port.exclusive());
            DesktopCodecIO.writeOptionalString(output, port.pin().map(DevicePinKey::id), DesktopLimits.MAX_ID_LENGTH);
        }
        output.writeShort(metadata.pins().size());
        for (DevicePinDefinition pin : metadata.pins()) {
            DesktopCodecIO.writeString(output, pin.key().id(), DesktopLimits.MAX_ID_LENGTH);
            DesktopCodecIO.writeEnum(output, pin.type());
            DesktopCodecIO.writeEnum(output, pin.direction());
            DesktopCodecIO.writeOptionalDouble(output, pin.voltageVolts());
            DesktopCodecIO.writeEnumSet(output, pin.protocols());
            DesktopCodecIO.writeEnumSet(output, pin.capabilities());
            output.writeBoolean(pin.exclusive());
        }
        PlatformPowerSpec power = metadata.power();
        DesktopCodecIO.writeOptionalDouble(output, power.inputVoltageVolts());
        DesktopCodecIO.writeOptionalDouble(output, power.maximumInputWatts());
        DesktopCodecIO.writeOptionalDouble(output, power.batteryCapacityWattHours());
        DesktopCodecIO.writeOptionalDouble(output, power.maximumChargeWatts());
        output.writeInt(power.minimumPsuCount());
        output.writeInt(power.maximumPsuCount());
        PlatformThermalSpec thermal = metadata.thermal();
        DesktopCodecIO.writeOptionalDouble(output, thermal.baseHeatWatts());
        DesktopCodecIO.writeOptionalDouble(output, thermal.maximumHeatWatts());
        DesktopCodecIO.writeOptionalDouble(output, thermal.coolingCapacityWatts());
        DesktopCodecIO.writeOptionalDouble(output, thermal.maximumComponentTemperatureCelsius());
        DesktopCodecIO.writeEnumSet(output, metadata.capabilities());
    }

    private static DevicePlatformMetadata readMetadata(DataInputStream input) throws IOException {
        PlatformFamily family = DesktopCodecIO.readEnum(input, PlatformFamily.class);
        int integratedCount = input.readUnsignedShort();
        if (integratedCount > DevicePlatformMetadata.MAX_INTEGRATED_COMPONENTS) {
            throw new IOException("Invalid integrated component count");
        }
        List<IntegratedComponentDefinition> integrated = new ArrayList<>(integratedCount);
        for (int index = 0; index < integratedCount; index++) {
            DesktopSlotKey slot = new DesktopSlotKey(DesktopCodecIO.readEnum(input, DesktopSlotType.class), input.readInt());
            int position = input.readInt();
            HardwareModelKey model = readModelKey(input);
            HardwareComponentRole role = DesktopCodecIO.readEnum(input, HardwareComponentRole.class);
            integrated.add(new IntegratedComponentDefinition(slot, position, model, role, input.readBoolean()));
        }
        int portCount = input.readUnsignedShort();
        if (portCount > DevicePlatformMetadata.MAX_PORTS) {
            throw new IOException("Invalid platform port count");
        }
        List<PlatformPortDefinition> ports = new ArrayList<>(portCount);
        for (int index = 0; index < portCount; index++) {
            DesktopSlotKey slot = new DesktopSlotKey(DesktopCodecIO.readEnum(input, DesktopSlotType.class), input.readInt());
            int position = input.readInt();
            HardwarePortProfile profile = readPort(input);
            PlatformPortDefinition.PortScope scope = DesktopCodecIO.readEnum(input, PlatformPortDefinition.PortScope.class);
            int capacity = input.readInt();
            boolean exclusive = input.readBoolean();
            Optional<DevicePinKey> pin = DesktopCodecIO.readOptionalString(input, DesktopLimits.MAX_ID_LENGTH)
                    .map(DevicePinKey::new);
            ports.add(new PlatformPortDefinition(slot, position, profile, scope, capacity, exclusive, pin));
        }
        int pinCount = input.readUnsignedShort();
        if (pinCount > DevicePlatformMetadata.MAX_PINS) {
            throw new IOException("Invalid platform pin count");
        }
        List<DevicePinDefinition> pins = new ArrayList<>(pinCount);
        for (int index = 0; index < pinCount; index++) {
            DevicePinKey key = new DevicePinKey(DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH));
            PinType type = DesktopCodecIO.readEnum(input, PinType.class);
            HardwareInterfaceSpec.Direction direction = DesktopCodecIO.readEnum(input, HardwareInterfaceSpec.Direction.class);
            OptionalDouble voltage = DesktopCodecIO.readOptionalDouble(input);
            Set<HardwareInterfaceSpec.Protocol> protocols = DesktopCodecIO.readEnumSet(input, HardwareInterfaceSpec.Protocol.class);
            Set<PinCapability> capabilities = DesktopCodecIO.readEnumSet(input, PinCapability.class);
            pins.add(new DevicePinDefinition(key, type, direction, voltage, protocols, capabilities, input.readBoolean()));
        }
        PlatformPowerSpec power = new PlatformPowerSpec(DesktopCodecIO.readOptionalDouble(input),
                DesktopCodecIO.readOptionalDouble(input), DesktopCodecIO.readOptionalDouble(input),
                DesktopCodecIO.readOptionalDouble(input), input.readInt(), input.readInt());
        PlatformThermalSpec thermal = new PlatformThermalSpec(DesktopCodecIO.readOptionalDouble(input),
                DesktopCodecIO.readOptionalDouble(input), DesktopCodecIO.readOptionalDouble(input),
                DesktopCodecIO.readOptionalDouble(input));
        Set<PlatformCapability> capabilities = DesktopCodecIO.readEnumSet(input, PlatformCapability.class);
        return new DevicePlatformMetadata(family, integrated, ports, pins, power, thermal, capabilities);
    }

    private static void writePort(DataOutputStream output, HardwarePortProfile port) throws IOException {
        DesktopCodecIO.writeString(output, port.id(), DesktopLimits.MAX_ID_LENGTH);
        writeInterface(output, port.specification());
        DesktopCodecIO.writeOptionalInt(output, port.lanes());
        DesktopCodecIO.writeOptionalInt(output, port.requiredLanes());
        DesktopCodecIO.writeEnumSet(output, port.requiredCapabilities());
    }

    private static HardwarePortProfile readPort(DataInputStream input) throws IOException {
        String id = DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH);
        HardwareInterfaceSpec specification = readInterface(input);
        OptionalInt lanes = DesktopCodecIO.readOptionalInt(input);
        OptionalInt requiredLanes = DesktopCodecIO.readOptionalInt(input);
        Set<HardwareInterfaceSpec.Capability> capabilities = DesktopCodecIO.readEnumSet(input,
                HardwareInterfaceSpec.Capability.class);
        return new HardwarePortProfile(id, specification, lanes, requiredLanes, capabilities);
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

    private static void writeModelKey(DataOutputStream output, HardwareModelKey key) throws IOException {
        DesktopCodecIO.writeString(output, key.modelId(), DesktopLimits.MAX_ID_LENGTH);
        output.writeInt(key.revision());
    }

    private static HardwareModelKey readModelKey(DataInputStream input) throws IOException {
        return new HardwareModelKey(DesktopCodecIO.readString(input, DesktopLimits.MAX_ID_LENGTH), input.readInt());
    }

    private static void writeOptionalModelKey(DataOutputStream output, Optional<HardwareModelKey> key) throws IOException {
        output.writeBoolean(key.isPresent());
        if (key.isPresent()) {
            writeModelKey(output, key.orElseThrow());
        }
    }

    private static Optional<HardwareModelKey> readOptionalModelKey(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(readModelKey(input)) : Optional.empty();
    }

    private static <E extends Enum<E>> void writeOptionalEnumSet(DataOutputStream output, Optional<Set<E>> values)
            throws IOException {
        output.writeBoolean(values.isPresent());
        if (values.isPresent()) {
            DesktopCodecIO.writeEnumSet(output, values.orElseThrow());
        }
    }

    private static <E extends Enum<E>> Optional<Set<E>> readOptionalEnumSet(DataInputStream input, Class<E> type)
            throws IOException {
        return input.readBoolean() ? Optional.of(DesktopCodecIO.readEnumSet(input, type)) : Optional.empty();
    }

    private static void writeOptionalBoolean(DataOutputStream output, Optional<Boolean> value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            output.writeBoolean(value.orElseThrow());
        }
    }

    private static Optional<Boolean> readOptionalBoolean(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(input.readBoolean()) : Optional.empty();
    }
}
