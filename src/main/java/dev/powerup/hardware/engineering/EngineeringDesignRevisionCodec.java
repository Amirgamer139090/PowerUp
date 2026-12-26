package dev.powerup.hardware.engineering;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;

public final class EngineeringDesignRevisionCodec {
    private static final int MAGIC = 0x45475231;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;

    private EngineeringDesignRevisionCodec() {
    }

    public static byte[] encode(EngineeringDesignRevision revision) {
        if (revision == null) {
            throw new IllegalArgumentException("Engineering design revision is missing");
        }
        try {
            byte[] design = EngineeringDesignCodec.encode(revision.design());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(design.length + 160);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeInt(design.length);
            output.write(design);
            EngineeringCodecIO.writeString(output, revision.profileId(), 128);
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > EngineeringLimits.MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Engineering design revision exceeds its byte limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            EngineeringCodecIO.putInt(record, payload.length, (int) EngineeringCodecIO.crc(payload, 0, payload.length));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode engineering design revision", error);
        }
    }

    public static EngineeringDesignRevision decode(byte[] record) {
        if (record == null || record.length < FOOTER_BYTES + 8 || record.length > EngineeringLimits.MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid engineering design revision record length");
        }
        int expected = EngineeringCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) EngineeringCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Engineering design revision CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0,
                    record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IOException("Unsupported engineering design revision version");
            }
            int designLength = input.readInt();
            if (designLength < 1 || designLength > EngineeringLimits.MAX_RECORD_BYTES || designLength > input.available()) {
                throw new IOException("Invalid embedded design revision length");
            }
            EngineeringDesign design = EngineeringDesignCodec.decode(input.readNBytes(designLength));
            String profileId = EngineeringCodecIO.readString(input, 128);
            if (input.available() != 0) {
                throw new IOException("Trailing engineering design revision data");
            }
            return new EngineeringDesignRevision(design, profileId);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode engineering design revision", error);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid engineering design revision record", error);
        }
    }

    public static String encodeBase64(EngineeringDesignRevision revision) {
        String encoded = Base64.getEncoder().encodeToString(encode(revision));
        if (encoded.length() > EngineeringLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded engineering design revision is too large");
        }
        return encoded;
    }

    public static EngineeringDesignRevision decodeBase64(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > EngineeringLimits.MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded engineering design revision");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded);
            if (!Base64.getEncoder().encodeToString(decoded).equals(encoded)) {
                throw new IllegalArgumentException("Non-canonical engineering design revision encoding");
            }
            return decode(decoded);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded engineering design revision", error);
        }
    }
}
