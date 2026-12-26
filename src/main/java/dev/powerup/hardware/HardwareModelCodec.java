package dev.powerup.hardware;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class HardwareModelCodec {
    private static final int MAGIC = 0x48574D31;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 16_384;
    private static final int MAX_BASE64_CHARS = 22_000;
    private static final int MAX_COLLECTION = 64;

    private HardwareModelCodec() {
    }

    public static byte[] encode(HardwareModel model) {
        if (model == null) {
            throw new IllegalArgumentException("Hardware model is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            HardwareCodecIO.writeString(output, model.modelId(), 128);
            output.writeInt(model.revision());
            HardwareCodecIO.writeEnum(output, model.category());
            HardwareCodecIO.writeEnum(output, model.subtype());
            HardwareCodecIO.writeString(output, model.modelName(), 128);
            HardwareCodecIO.writeString(output, model.manufacturer(), 128);
            writePhysical(output, model.physical());
            writeElectrical(output, model.electrical());
            output.writeByte(model.interfaces().size());
            for (HardwareInterfaceSpec interfaceSpec : model.interfaces()) {
                writeInterface(output, interfaceSpec);
            }
            writePerformance(output, model.performance());
            output.writeByte(model.compatibilityRequirements().size());
            for (HardwareCompatibilityRequirement requirement : model.compatibilityRequirements()) {
                HardwareCodecIO.writeEnum(output, requirement.type());
                HardwareCodecIO.writeString(output, requirement.target(), 128);
                output.writeInt(requirement.minimumVersion());
                output.writeInt(requirement.maximumVersion());
            }
            output.writeByte(model.requiredTechnologies().size());
            for (HardwareTechnology technology : model.requiredTechnologies()) {
                HardwareCodecIO.writeEnum(output, technology);
            }
            HardwareCodecIO.writeString(output, model.provenance().definitionSource(), 256);
            HardwareCodecIO.writeString(output, model.provenance().author(), 128);
            HardwareCodecIO.writeString(output, model.provenance().documentationUri(), 512);
            HardwareCodecIO.writeEnum(output, model.origin());
            output.writeBoolean(model.obsolete());
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Hardware model exceeds its byte limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            HardwareCodecIO.putInt(record, payload.length, (int) HardwareCodecIO.crc(payload, 0, payload.length));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode hardware model", error);
        }
    }

    public static HardwareModel decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid hardware model record length");
        }
        int expected = HardwareCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) HardwareCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Hardware model CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported hardware model version");
            }
            HardwareModelKey key = new HardwareModelKey(HardwareCodecIO.readString(input, 128), input.readInt());
            HardwareCategory category = HardwareCodecIO.readEnum(input, HardwareCategory.class);
            HardwareSubtype subtype = HardwareCodecIO.readEnum(input, HardwareSubtype.class);
            String modelName = HardwareCodecIO.readString(input, 128);
            String manufacturer = HardwareCodecIO.readString(input, 128);
            HardwarePhysicalSpec physical = readPhysical(input);
            HardwareElectricalSpec electrical = readElectrical(input);
            int interfaceCount = input.readUnsignedByte();
            if (interfaceCount > MAX_COLLECTION || interfaceCount > input.available()) {
                throw new IOException("Invalid hardware interface count");
            }
            List<HardwareInterfaceSpec> interfaces = new ArrayList<>(interfaceCount);
            for (int index = 0; index < interfaceCount; index++) {
                interfaces.add(readInterface(input));
            }
            HardwarePerformanceSpec performance = readPerformance(input);
            int compatibilityCount = input.readUnsignedByte();
            if (compatibilityCount > MAX_COLLECTION || compatibilityCount > input.available()) {
                throw new IOException("Invalid hardware compatibility count");
            }
            Set<HardwareCompatibilityRequirement> compatibility = new LinkedHashSet<>();
            for (int index = 0; index < compatibilityCount; index++) {
                HardwareCompatibilityRequirement requirement = new HardwareCompatibilityRequirement(
                        HardwareCodecIO.readEnum(input, HardwareCompatibilityRequirement.Type.class),
                        HardwareCodecIO.readString(input, 128), input.readInt(), input.readInt());
                if (!compatibility.add(requirement)) {
                    throw new IOException("Duplicate hardware compatibility requirement");
                }
            }
            int technologyCount = input.readUnsignedByte();
            if (technologyCount > MAX_COLLECTION || technologyCount > input.available()) {
                throw new IOException("Invalid hardware technology count");
            }
            Set<HardwareTechnology> technologies = new LinkedHashSet<>();
            for (int index = 0; index < technologyCount; index++) {
                if (!technologies.add(HardwareCodecIO.readEnum(input, HardwareTechnology.class))) {
                    throw new IOException("Duplicate hardware technology");
                }
            }
            HardwareModelProvenance provenance = new HardwareModelProvenance(
                    HardwareCodecIO.readString(input, 256), HardwareCodecIO.readString(input, 128),
                    HardwareCodecIO.readString(input, 512));
            HardwareModelOrigin origin = HardwareCodecIO.readEnum(input, HardwareModelOrigin.class);
            boolean obsolete = input.readBoolean();
            if (input.available() != 0) {
                throw new IOException("Trailing hardware model data");
            }
            return new HardwareModel(key, category, subtype, modelName, manufacturer, physical, electrical, interfaces,
                    performance, compatibility, technologies, provenance, origin, obsolete);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode hardware model", error);
        }
    }

    public static String encodeBase64(HardwareModel model) {
        String encoded = Base64.getEncoder().encodeToString(encode(model));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded hardware model is too large");
        }
        return encoded;
    }

    public static HardwareModel decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded hardware model");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded));
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded hardware model", error);
        }
    }

    private static void writePhysical(DataOutputStream output, HardwarePhysicalSpec physical) throws IOException {
        HardwareCodecIO.writeEnum(output, physical.formFactor());
        output.writeDouble(physical.widthMillimeters());
        output.writeDouble(physical.heightMillimeters());
        output.writeDouble(physical.depthMillimeters());
        HardwareCodecIO.writeOptionalDouble(output, physical.weightGrams());
        output.writeInt(physical.conditionLimit());
        writeEnumSet(output, physical.mountingRequirements());
        writeEnumSet(output, physical.socketRequirements());
    }

    private static HardwarePhysicalSpec readPhysical(DataInputStream input) throws IOException {
        HardwarePhysicalSpec.FormFactor formFactor = HardwareCodecIO.readEnum(input,
                HardwarePhysicalSpec.FormFactor.class);
        double width = input.readDouble();
        double height = input.readDouble();
        double depth = input.readDouble();
        var weight = HardwareCodecIO.readOptionalDouble(input);
        int conditionLimit = input.readInt();
        Set<HardwarePhysicalSpec.MountType> mounts = readEnumSet(input, HardwarePhysicalSpec.MountType.class);
        Set<HardwarePhysicalSpec.SocketType> sockets = readEnumSet(input, HardwarePhysicalSpec.SocketType.class);
        return new HardwarePhysicalSpec(formFactor, width, height, depth, weight, conditionLimit, mounts, sockets);
    }

    private static void writeElectrical(DataOutputStream output, HardwareElectricalSpec electrical) throws IOException {
        HardwareCodecIO.writeOptionalDouble(output, electrical.voltageVolts());
        output.writeDouble(electrical.powerConsumptionWatts());
        HardwareCodecIO.writeOptionalDouble(output, electrical.currentAmps());
        writeEnumSet(output, electrical.powerConnectors());
        HardwareCodecIO.writeOptionalDouble(output, electrical.maximumVoltageVolts());
        HardwareCodecIO.writeOptionalDouble(output, electrical.maximumCurrentAmps());
        HardwareCodecIO.writeOptionalDouble(output, electrical.maximumPowerWatts());
    }

    private static HardwareElectricalSpec readElectrical(DataInputStream input) throws IOException {
        var voltage = HardwareCodecIO.readOptionalDouble(input);
        double power = input.readDouble();
        var current = HardwareCodecIO.readOptionalDouble(input);
        Set<HardwareElectricalSpec.PowerConnectorType> connectors = readEnumSet(input,
                HardwareElectricalSpec.PowerConnectorType.class);
        var maximumVoltage = HardwareCodecIO.readOptionalDouble(input);
        var maximumCurrent = HardwareCodecIO.readOptionalDouble(input);
        var maximumPower = HardwareCodecIO.readOptionalDouble(input);
        return new HardwareElectricalSpec(voltage, power, current, connectors, maximumVoltage, maximumCurrent,
                maximumPower);
    }

    private static void writeInterface(DataOutputStream output, HardwareInterfaceSpec value) throws IOException {
        HardwareCodecIO.writeEnum(output, value.type());
        HardwareCodecIO.writeEnum(output, value.connectorType());
        HardwareCodecIO.writeEnum(output, value.protocol());
        output.writeInt(value.version());
        HardwareCodecIO.writeOptionalDouble(output, value.bandwidthMegabitsPerSecond());
        HardwareCodecIO.writeEnum(output, value.direction());
        writeEnumSet(output, value.capabilities());
    }

    private static HardwareInterfaceSpec readInterface(DataInputStream input) throws IOException {
        HardwareInterfaceSpec.Type type = HardwareCodecIO.readEnum(input, HardwareInterfaceSpec.Type.class);
        HardwareInterfaceSpec.ConnectorType connector = HardwareCodecIO.readEnum(input,
                HardwareInterfaceSpec.ConnectorType.class);
        HardwareInterfaceSpec.Protocol protocol = HardwareCodecIO.readEnum(input, HardwareInterfaceSpec.Protocol.class);
        int version = input.readInt();
        var bandwidth = HardwareCodecIO.readOptionalDouble(input);
        HardwareInterfaceSpec.Direction direction = HardwareCodecIO.readEnum(input,
                HardwareInterfaceSpec.Direction.class);
        Set<HardwareInterfaceSpec.Capability> capabilities = readEnumSet(input, HardwareInterfaceSpec.Capability.class);
        return new HardwareInterfaceSpec(type, connector, protocol, version, bandwidth, direction, capabilities);
    }

    private static void writePerformance(DataOutputStream output, HardwarePerformanceSpec performance) throws IOException {
        HardwareCodecIO.writeEnum(output, performance.kind());
        switch (performance.kind()) {
            case PROCESSING -> {
                HardwareProcessingPerformance value = (HardwareProcessingPerformance) performance;
                output.writeInt(value.cores());
                output.writeInt(value.threads());
                output.writeDouble(value.baseClockMegahertz());
                HardwareCodecIO.writeOptionalDouble(output, value.boostClockMegahertz());
                output.writeLong(value.cacheBytes());
                HardwareCodecIO.writeOptionalDouble(output, value.latencyNanoseconds());
                HardwareCodecIO.writeOptionalDouble(output, value.throughputMegainstructionsPerSecond());
            }
            case MEMORY -> {
                HardwareMemoryPerformance value = (HardwareMemoryPerformance) performance;
                output.writeLong(value.capacityBytes());
                output.writeDouble(value.frequencyMegaTransfersPerSecond());
                HardwareCodecIO.writeOptionalDouble(output, value.latencyNanoseconds());
                HardwareCodecIO.writeEnum(output, value.memoryTechnology());
            }
            case STORAGE -> {
                HardwareStoragePerformance value = (HardwareStoragePerformance) performance;
                output.writeLong(value.capacityBytes());
                output.writeDouble(value.sequentialReadMegabytesPerSecond());
                output.writeDouble(value.sequentialWriteMegabytesPerSecond());
                HardwareCodecIO.writeOptionalDouble(output, value.latencyNanoseconds());
                output.writeInt(value.interfaceGeneration());
            }
            case POWER -> {
                HardwarePowerPerformance value = (HardwarePowerPerformance) performance;
                HardwareCodecIO.writeOptionalDouble(output, value.capacityWattHours());
                output.writeDouble(value.maximumOutputWatts());
                HardwareCodecIO.writeEnum(output, value.chemistry());
            }
            case COOLING -> {
                HardwareCoolingPerformance value = (HardwareCoolingPerformance) performance;
                HardwareCodecIO.writeOptionalDouble(output, value.airflowCubicFeetPerMinute());
                HardwareCodecIO.writeOptionalDouble(output, value.noiseDecibels());
                HardwareCodecIO.writeOptionalDouble(output, value.pumpFlowLitersPerMinute());
                HardwareCodecIO.writeOptionalDouble(output, value.radiatorLengthMillimeters());
            }
            case CONNECTIVITY -> {
                HardwareConnectivityPerformance value = (HardwareConnectivityPerformance) performance;
                HardwareCodecIO.writeOptionalDouble(output, value.networkMegabitsPerSecond());
                output.writeInt(value.audioChannels());
                HardwareCodecIO.writeOptionalDouble(output, value.wirelessRangeMeters());
                output.writeInt(value.maxConcurrentConnections());
            }
            case PERIPHERAL -> {
                HardwarePeripheralPerformance value = (HardwarePeripheralPerformance) performance;
                output.writeInt(value.horizontalPixels());
                output.writeInt(value.verticalPixels());
                HardwareCodecIO.writeOptionalDouble(output, value.refreshRateHertz());
                HardwareCodecIO.writeOptionalDouble(output, value.responseTimeMilliseconds());
                HardwareCodecIO.writeOptionalDouble(output, value.sensorMegapixels());
                HardwareCodecIO.writeOptionalDouble(output, value.pagesPerMinute());
                output.writeInt(value.channels());
            }
            case PERIPHERAL_TYPED -> PeripheralPerformanceCodec.write(output,
                    (dev.powerup.hardware.peripheral.PeripheralPerformance) performance);
            case PLATFORM -> {
                HardwarePlatformPerformance value = (HardwarePlatformPerformance) performance;
                output.writeInt(value.expansionSlots());
                output.writeInt(value.driveBays());
                output.writeInt(value.memorySlots());
                output.writeLong(value.maximumMemoryBytes());
                output.writeDouble(value.maximumPowerWatts());
            }
        }
    }

    private static HardwarePerformanceSpec readPerformance(DataInputStream input) throws IOException {
        HardwarePerformanceKind kind = HardwareCodecIO.readEnum(input, HardwarePerformanceKind.class);
        return switch (kind) {
            case PROCESSING -> new HardwareProcessingPerformance(input.readInt(), input.readInt(), input.readDouble(),
                    HardwareCodecIO.readOptionalDouble(input), input.readLong(), HardwareCodecIO.readOptionalDouble(input),
                    HardwareCodecIO.readOptionalDouble(input));
            case MEMORY -> new HardwareMemoryPerformance(input.readLong(), input.readDouble(),
                    HardwareCodecIO.readOptionalDouble(input), HardwareCodecIO.readEnum(input,
                            HardwareMemoryTechnology.class));
            case STORAGE -> new HardwareStoragePerformance(input.readLong(), input.readDouble(), input.readDouble(),
                    HardwareCodecIO.readOptionalDouble(input), input.readInt());
            case POWER -> new HardwarePowerPerformance(HardwareCodecIO.readOptionalDouble(input), input.readDouble(),
                    HardwareCodecIO.readEnum(input, HardwarePowerChemistry.class));
            case COOLING -> new HardwareCoolingPerformance(HardwareCodecIO.readOptionalDouble(input),
                    HardwareCodecIO.readOptionalDouble(input), HardwareCodecIO.readOptionalDouble(input),
                    HardwareCodecIO.readOptionalDouble(input));
            case CONNECTIVITY -> new HardwareConnectivityPerformance(HardwareCodecIO.readOptionalDouble(input),
                    input.readInt(), HardwareCodecIO.readOptionalDouble(input), input.readInt());
            case PERIPHERAL -> new HardwarePeripheralPerformance(input.readInt(), input.readInt(),
                    HardwareCodecIO.readOptionalDouble(input), HardwareCodecIO.readOptionalDouble(input),
                    HardwareCodecIO.readOptionalDouble(input), HardwareCodecIO.readOptionalDouble(input), input.readInt());
            case PERIPHERAL_TYPED -> PeripheralPerformanceCodec.read(input);
            case PLATFORM -> new HardwarePlatformPerformance(input.readInt(), input.readInt(), input.readInt(),
                    input.readLong(), input.readDouble());
        };
    }

    private static <E extends Enum<E>> void writeEnumSet(DataOutputStream output, Set<E> values) throws IOException {
        output.writeByte(values.size());
        List<E> sorted = new ArrayList<>(values);
        sorted.sort((left, right) -> left.name().compareTo(right.name()));
        for (E value : sorted) {
            HardwareCodecIO.writeEnum(output, value);
        }
    }

    private static <E extends Enum<E>> Set<E> readEnumSet(DataInputStream input, Class<E> type) throws IOException {
        int count = input.readUnsignedByte();
        if (count > MAX_COLLECTION || count > input.available()) {
            throw new IOException("Invalid hardware enum set count");
        }
        Set<E> result = new LinkedHashSet<>();
        for (int index = 0; index < count; index++) {
            if (!result.add(HardwareCodecIO.readEnum(input, type))) {
                throw new IOException("Duplicate hardware enum value");
            }
        }
        return result;
    }

}
