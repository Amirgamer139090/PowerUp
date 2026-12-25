package dev.powerup.hardware;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

public final class HardwareComponentInstanceCodec {
    private static final int MAGIC = 0x48434931;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 4_096;
    private static final int MAX_BASE64_CHARS = 5_500;

    private HardwareComponentInstanceCodec() {
    }

    public static byte[] encode(HardwareComponentInstance instance) {
        if (instance == null) {
            throw new IllegalArgumentException("Hardware component instance is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            HardwareCodecIO.writeUuid(output, instance.id());
            HardwareCodecIO.writeString(output, instance.modelId(), 128);
            output.writeInt(instance.revision());
            writeOptionalString(output, instance.customName());
            writeOptionalUuid(output, instance.owner());
            HardwareCodecIO.writeString(output, instance.manufacturing().manufacturer(), 128);
            HardwareCodecIO.writeString(output, instance.manufacturing().batchId(), 128);
            writeOptionalUuid(output, instance.manufacturing().manufacturedBy());
            output.writeInt(instance.condition());
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Hardware component instance exceeds its byte limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            HardwareCodecIO.putInt(record, payload.length, (int) HardwareCodecIO.crc(payload, 0, payload.length));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode hardware component instance", error);
        }
    }

    public static HardwareComponentInstance decode(byte[] record, HardwareModelRegistry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Hardware model registry is required");
        }
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid hardware component instance record length");
        }
        int expected = HardwareCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) HardwareCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Hardware component instance CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported hardware component instance version");
            }
            UUID id = HardwareCodecIO.readUuid(input);
            HardwareModelKey modelKey = new HardwareModelKey(HardwareCodecIO.readString(input, 128), input.readInt());
            Optional<String> customName = readOptionalString(input);
            Optional<UUID> owner = readOptionalUuid(input);
            String manufacturer = HardwareCodecIO.readString(input, 128);
            String batchId = HardwareCodecIO.readString(input, 128);
            Optional<UUID> manufacturedBy = readOptionalUuid(input);
            HardwareComponentInstanceState state = new HardwareComponentInstanceState(input.readInt());
            if (input.available() != 0) {
                throw new IOException("Trailing hardware component instance data");
            }
            HardwareModelResolution resolution = registry.resolve(modelKey);
            return new HardwareComponentInstance(id, modelKey, resolution.model(), resolution.status(), customName, owner,
                    new HardwareManufacturingMetadata(manufacturer, batchId, manufacturedBy), state);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode hardware component instance", error);
        }
    }

    public static String encodeBase64(HardwareComponentInstance instance) {
        String encoded = Base64.getEncoder().encodeToString(encode(instance));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded hardware component instance is too large");
        }
        return encoded;
    }

    public static HardwareComponentInstance decodeBase64(String encoded, HardwareModelRegistry registry) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded hardware component instance");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded), registry);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded hardware component instance", error);
        }
    }

    private static void writeOptionalString(DataOutputStream output, Optional<String> value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            HardwareCodecIO.writeString(output, value.get(), 256);
        }
    }

    private static Optional<String> readOptionalString(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(HardwareCodecIO.readString(input, 256)) : Optional.empty();
    }

    private static void writeOptionalUuid(DataOutputStream output, Optional<UUID> value) throws IOException {
        output.writeBoolean(value.isPresent());
        if (value.isPresent()) {
            HardwareCodecIO.writeUuid(output, value.get());
        }
    }

    private static Optional<UUID> readOptionalUuid(DataInputStream input) throws IOException {
        return input.readBoolean() ? Optional.of(HardwareCodecIO.readUuid(input)) : Optional.empty();
    }
}
