package dev.powerup.hardware.manufacturing;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public final class ManufacturingResourceLedgerCodec {
    private static final int MAGIC = 0x484D4C31;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;

    private ManufacturingResourceLedgerCodec() {
    }

    public static byte[] encode(ManufacturingResourceLedgerSnapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("Manufacturing resource snapshot is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeByte(snapshot.materials().size());
            for (ManufacturingMaterial material : snapshot.materials()) {
                ManufacturingCodecIO.writeString(output, material.resourceId(), ManufacturingLimits.MAX_ID_LENGTH);
                output.writeLong(material.quantity());
            }
            output.writeByte(snapshot.energy().size());
            for (ManufacturingEnergy amount : snapshot.energy()) {
                ManufacturingCodecIO.writeEnum(output, amount.unit());
                output.writeLong(amount.amount());
            }
            output.flush();
            return finish(bytes.toByteArray());
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode manufacturing resources", error);
        }
    }

    public static ManufacturingResourceLedgerSnapshot decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES || record.length > ManufacturingLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid manufacturing resource record length");
        }
        int expected = ManufacturingCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) ManufacturingCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Manufacturing resource CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported manufacturing resource version");
            }
            int materialCount = input.readUnsignedByte();
            if (materialCount > ManufacturingLimits.MAX_RESOURCE_ENTRIES || materialCount > input.available()) {
                throw new IOException("Invalid manufacturing material count");
            }
            List<ManufacturingMaterial> materials = new ArrayList<>(materialCount);
            for (int index = 0; index < materialCount; index++) {
                materials.add(ManufacturingMaterial.of(
                        ManufacturingCodecIO.readString(input, ManufacturingLimits.MAX_ID_LENGTH), input.readLong()));
            }
            int energyCount = input.readUnsignedByte();
            if (energyCount > ManufacturingEnergyUnit.values().length || energyCount > input.available()) {
                throw new IOException("Invalid manufacturing energy count");
            }
            List<ManufacturingEnergy> energy = new ArrayList<>(energyCount);
            for (int index = 0; index < energyCount; index++) {
                ManufacturingEnergyUnit unit = ManufacturingCodecIO.readEnum(input, ManufacturingEnergyUnit.class);
                energy.add(ManufacturingEnergy.of(input.readLong(), unit));
            }
            if (input.available() != 0) {
                throw new IOException("Trailing manufacturing resource data");
            }
            return new ManufacturingResourceLedgerSnapshot(materials, energy);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode manufacturing resources", error);
        }
    }

    public static String encodeBase64(ManufacturingResourceLedgerSnapshot snapshot) {
        String encoded = Base64.getEncoder().encodeToString(encode(snapshot));
        if (encoded.length() > ManufacturingLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded manufacturing resources are too large");
        }
        return encoded;
    }

    public static ManufacturingResourceLedgerSnapshot decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > ManufacturingLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded manufacturing resources");
        }
        try {
            return decode(Base64.getDecoder().decode(encoded));
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded manufacturing resources", error);
        }
    }

    private static byte[] finish(byte[] payload) {
        if (payload.length + FOOTER_BYTES > ManufacturingLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Manufacturing resource record exceeds its byte limit");
        }
        byte[] record = new byte[payload.length + FOOTER_BYTES];
        System.arraycopy(payload, 0, record, 0, payload.length);
        ManufacturingCodecIO.putInt(record, payload.length,
                (int) ManufacturingCodecIO.crc(payload, 0, payload.length));
        return record;
    }
}
