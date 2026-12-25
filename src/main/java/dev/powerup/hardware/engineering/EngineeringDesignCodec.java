package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelCodec;
import dev.powerup.hardware.HardwareModelOrigin;
import dev.powerup.hardware.manufacturing.ManufacturingCapability;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public final class EngineeringDesignCodec {
    private static final int MAGIC = 0x45474431;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_MODEL_BYTES = 16_384;
    private static final int MAX_DESCRIPTION_BYTES = 4_096;

    private EngineeringDesignCodec() {
    }

    public static byte[] encode(EngineeringDesign design) {
        if (design == null) {
            throw new IllegalArgumentException("Engineering design is missing");
        }
        try {
            byte[] model = HardwareModelCodec.encode(EngineeringModelConverter.toModel(design));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeInt(model.length);
            output.write(model);
            output.writeBoolean(design.ownerId().isPresent());
            if (design.ownerId().isPresent()) {
                EngineeringCodecIO.writeUuid(output, design.ownerId().orElseThrow());
            }
            EngineeringCodecIO.writeString(output, design.description(), MAX_DESCRIPTION_BYTES);
            EngineeringCodecIO.writeEnum(output, design.state());
            output.writeInt(design.technologyTier());
            output.writeByte(design.requiredCapabilities().size());
            for (ManufacturingCapability capability : design.requiredCapabilities()) {
                EngineeringCodecIO.writeString(output, capability.id(), 128);
            }
            output.flush();
            return footer(bytes.toByteArray());
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode engineering design", error);
        }
    }

    public static EngineeringDesign decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES + 8 || record.length > EngineeringLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid engineering design record length");
        }
        int expected = EngineeringCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) EngineeringCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Engineering design CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IOException("Unsupported engineering design version");
            }
            int modelLength = input.readInt();
            if (modelLength < 1 || modelLength > MAX_MODEL_BYTES || modelLength > input.available()) {
                throw new IOException("Invalid embedded hardware model length");
            }
            HardwareModel model = HardwareModelCodec.decode(input.readNBytes(modelLength));
            if (model.origin() != HardwareModelOrigin.CUSTOM || !model.modelId().startsWith(EngineeringModelConverter.MODEL_PREFIX)) {
                throw new IOException("Engineering design contains a non-custom model");
            }
            boolean hasOwner = input.readBoolean();
            UUID owner = hasOwner ? EngineeringCodecIO.readUuid(input) : null;
            String description = EngineeringCodecIO.readString(input, MAX_DESCRIPTION_BYTES);
            var state = EngineeringCodecIO.readEnum(input, EngineeringDesignState.class);
            int technologyTier = input.readInt();
            int capabilityCount = input.readUnsignedByte();
            if (capabilityCount > EngineeringLimits.MAX_CAPABILITIES || capabilityCount > input.available()) {
                throw new IOException("Invalid engineering capability count");
            }
            Set<ManufacturingCapability> capabilities = new HashSet<>();
            for (int index = 0; index < capabilityCount; index++) {
                if (!capabilities.add(ManufacturingCapability.of(EngineeringCodecIO.readString(input, 128)))) {
                    throw new IOException("Duplicate engineering capability");
                }
            }
            if (input.available() != 0) {
                throw new IOException("Trailing engineering design data");
            }
            String designId = model.modelId().substring(EngineeringModelConverter.MODEL_PREFIX.length());
            EngineeringDesign design = EngineeringDesign.builder()
                    .key(new EngineeringDesignKey(designId, model.revision()))
                    .ownerId(owner)
                    .displayName(model.modelName())
                    .description(description)
                    .manufacturer(model.manufacturer())
                    .category(model.category())
                    .subtype(model.subtype())
                    .technologyTier(technologyTier)
                    .requiredCapabilities(capabilities)
                    .physical(model.physical())
                    .electrical(model.electrical())
                    .interfaces(model.interfaces())
                    .performance(model.performance())
                    .compatibilityRequirements(model.compatibilityRequirements())
                    .requiredTechnologies(model.requiredTechnologies())
                    .state(state)
                    .build();
            if (!EngineeringModelConverter.toModel(design).equals(model)) {
                throw new IOException("Engineering design metadata does not match its canonical model");
            }
            return design;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode engineering design", error);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid engineering design record", error);
        }
    }

    public static String encodeBase64(EngineeringDesign design) {
        String encoded = Base64.getEncoder().encodeToString(encode(design));
        if (encoded.length() > EngineeringLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded engineering design is too large");
        }
        return encoded;
    }

    public static EngineeringDesign decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > EngineeringLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded engineering design");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded);
            if (!Base64.getEncoder().encodeToString(decoded).equals(encoded)) {
                throw new IllegalArgumentException("Non-canonical engineering design encoding");
            }
            return decode(decoded);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded engineering design", error);
        }
    }

    static byte[] footer(byte[] payload) {
        if (payload.length + FOOTER_BYTES > EngineeringLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Engineering design exceeds its byte limit");
        }
        byte[] record = new byte[payload.length + FOOTER_BYTES];
        System.arraycopy(payload, 0, record, 0, payload.length);
        EngineeringCodecIO.putInt(record, payload.length, (int) EngineeringCodecIO.crc(payload, 0, payload.length));
        return record;
    }
}
