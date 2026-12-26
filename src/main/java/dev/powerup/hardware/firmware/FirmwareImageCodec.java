package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareFirmwareCapability;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.platform.PlatformFamily;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public final class FirmwareImageCodec {
    private static final int MAGIC = 0x46574949;
    private static final int VERSION = 1;
    private static final int MAX_ID_BYTES = 64;
    private static final int MAX_TEXT_BYTES = 256;
    private static final int MAX_MODEL_TEXT_BYTES = 128;
    private static final int MAX_CAPABILITIES = 64;

    private FirmwareImageCodec() {
    }

    public static byte[] encode(FirmwareImage image, FirmwareLimits limits) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(limits, "limits");
        FirmwareImageMetadata metadata = image.metadata();
        if (metadata.formatVersion() != FirmwareLimits.FORMAT_VERSION) {
            throw new FirmwareException("UNSUPPORTED_FORMAT_VERSION", "Unsupported firmware image format version");
        }
        if (image.content().length > limits.maxImageBytes(metadata.role())) {
            throw new FirmwareException("IMAGE_TOO_LARGE", "Firmware image exceeds its role size limit");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeShort(0);
            FirmwareCodecIO.writeString(output, metadata.id().value(), MAX_ID_BYTES);
            output.writeByte(metadata.family().ordinal());
            output.writeByte(metadata.role().ordinal());
            output.writeInt(metadata.formatVersion());
            FirmwareCodecIO.writeString(output, metadata.version().toString(), MAX_TEXT_BYTES);
            writeCompatibility(output, metadata.compatibility());
            output.writeLong(image.content().length);
            output.write(HexFormat.of().parseHex(metadata.contentHash()));
            output.write(image.content());
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length > limits.maxImageRecordBytes(metadata.role())) {
                throw new FirmwareException("IMAGE_METADATA_TOO_LARGE", "Firmware image metadata exceeds its bound");
            }
            return FirmwareCodecIO.withFooter(payload);
        } catch (FirmwareException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new FirmwareException("IMAGE_ENCODE_FAILED", "Cannot encode firmware image");
        }
    }

    public static String encodeBase64(FirmwareImage image, FirmwareLimits limits) {
        return Base64.getEncoder().encodeToString(encode(image, limits));
    }

    public static FirmwareImage decode(byte[] record, FirmwareLimits limits) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(limits, "limits");
        if (record.length < 32 || record.length > limits.maxImageRecordBytes() + 4) {
            throw new FirmwareException("IMAGE_LENGTH_INVALID", "Invalid firmware image record length");
        }
        try {
            FirmwareCodecIO.verifyFooter(record);
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, record.length - 4));
            if (input.readInt() != MAGIC) {
                throw new FirmwareException("IMAGE_MAGIC_INVALID", "Invalid firmware image magic");
            }
            if (input.readUnsignedShort() != VERSION) {
                throw new FirmwareException("UNSUPPORTED_RECORD_VERSION", "Unsupported firmware image record version");
            }
            if (input.readUnsignedShort() != 0) {
                throw new FirmwareException("IMAGE_FLAGS_INVALID", "Invalid firmware image flags");
            }
            FirmwareImageId id = FirmwareImageId.of(FirmwareCodecIO.readString(input, MAX_ID_BYTES));
            FirmwareFamily family = enumValue(FirmwareFamily.class, input.readUnsignedByte());
            FirmwareImageRole role = enumValue(FirmwareImageRole.class, input.readUnsignedByte());
            if (record.length > limits.maxImageRecordBytes(role) + 4) {
                throw new FirmwareException("IMAGE_TOO_LARGE", "Firmware image exceeds its role record limit");
            }
            int formatVersion = input.readInt();
            if (formatVersion != FirmwareLimits.FORMAT_VERSION) {
                throw new FirmwareException("UNSUPPORTED_FORMAT_VERSION", "Unsupported firmware image format version");
            }
            SemanticVersion version = SemanticVersion.parse(FirmwareCodecIO.readString(input, MAX_TEXT_BYTES));
            FirmwareCompatibilityRequirements compatibility = readCompatibility(input);
            long contentSize = input.readLong();
            if (contentSize <= 0 || contentSize > limits.maxImageBytes(role) || contentSize > input.available()
                    || contentSize > Integer.MAX_VALUE) {
                throw new FirmwareException("IMAGE_CONTENT_INVALID", "Invalid firmware image content size");
            }
            byte[] expectedHash = input.readNBytes(32);
            if (expectedHash.length != 32) {
                throw new FirmwareException("IMAGE_CONTENT_INVALID", "Truncated firmware image hash");
            }
            byte[] content = input.readNBytes((int) contentSize);
            if (content.length != contentSize || input.available() != 0) {
                throw new FirmwareException("TRAILING_DATA", "Trailing or truncated firmware image data");
            }
            String expected = HexFormat.of().formatHex(expectedHash);
            if (!expected.equals(FirmwareCodecIO.sha256(content))) {
                throw new FirmwareException("IMAGE_HASH_MISMATCH", "Firmware image SHA-256 mismatch");
            }
            FirmwareImageMetadata metadata = new FirmwareImageMetadata(id, family, version, formatVersion, role,
                    compatibility, expected, contentSize, FirmwareIntegrityStatus.VERIFIED);
            return new FirmwareImage(metadata, content);
        } catch (FirmwareException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new FirmwareException("MALFORMED_FIRMWARE_IMAGE", "Malformed firmware image record");
        }
    }

    public static FirmwareImage decodeBase64(String encoded, FirmwareLimits limits) {
        Objects.requireNonNull(encoded, "encoded");
        try {
            return decode(Base64.getDecoder().decode(encoded), limits);
        } catch (IllegalArgumentException error) {
            throw new FirmwareException("IMAGE_BASE64_INVALID", "Invalid firmware image Base64");
        }
    }

    private static void writeCompatibility(DataOutputStream output,
                                           FirmwareCompatibilityRequirements requirements) throws IOException {
        writeModelKey(output, requirements.motherboardModel());
        writePlatformKey(output, requirements.platform());
        output.writeBoolean(requirements.platformFamily().isPresent());
        if (requirements.platformFamily().isPresent()) {
            output.writeByte(requirements.platformFamily().orElseThrow().ordinal());
        }
        output.writeShort(requirements.requiredCapabilities().size());
        for (HardwareFirmwareCapability capability : requirements.requiredCapabilities()) {
            FirmwareCodecIO.writeString(output, capability.identifier(), MAX_MODEL_TEXT_BYTES);
            output.writeInt(capability.version());
        }
        output.writeBoolean(requirements.minimumFirmwareVersion().isPresent());
        if (requirements.minimumFirmwareVersion().isPresent()) {
            output.writeInt(requirements.minimumFirmwareVersion().getAsInt());
        }
    }

    private static FirmwareCompatibilityRequirements readCompatibility(DataInputStream input) throws IOException {
        Optional<HardwareModelKey> motherboard = readModelKey(input);
        Optional<DesktopPlatformKey> platform = readPlatformKey(input);
        Optional<PlatformFamily> family = Optional.empty();
        if (input.readBoolean()) {
            family = Optional.of(enumValue(PlatformFamily.class, input.readUnsignedByte()));
        }
        int count = input.readUnsignedShort();
        if (count > MAX_CAPABILITIES || count > input.available()) {
            throw new IOException("Invalid firmware capability count");
        }
        Set<HardwareFirmwareCapability> capabilities = new LinkedHashSet<>();
        ArrayList<HardwareFirmwareCapability> sorted = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            HardwareFirmwareCapability capability = new HardwareFirmwareCapability(
                    FirmwareCodecIO.readString(input, MAX_MODEL_TEXT_BYTES), input.readInt());
            if (!capabilities.add(capability)) {
                throw new IOException("Duplicate firmware capability");
            }
            sorted.add(capability);
        }
        sorted.sort(Comparator.comparing(HardwareFirmwareCapability::identifier)
                .thenComparingInt(HardwareFirmwareCapability::version));
        OptionalInt minimum = OptionalInt.empty();
        if (input.readBoolean()) {
            minimum = OptionalInt.of(input.readInt());
        }
        return new FirmwareCompatibilityRequirements(motherboard, platform, family,
                new LinkedHashSet<>(sorted), minimum);
    }

    private static void writeModelKey(DataOutputStream output, Optional<HardwareModelKey> key) throws IOException {
        output.writeBoolean(key.isPresent());
        if (key.isPresent()) {
            FirmwareCodecIO.writeString(output, key.orElseThrow().modelId(), MAX_MODEL_TEXT_BYTES);
            output.writeInt(key.orElseThrow().revision());
        }
    }

    private static Optional<HardwareModelKey> readModelKey(DataInputStream input) throws IOException {
        if (!input.readBoolean()) {
            return Optional.empty();
        }
        return Optional.of(new HardwareModelKey(FirmwareCodecIO.readString(input, MAX_MODEL_TEXT_BYTES), input.readInt()));
    }

    private static void writePlatformKey(DataOutputStream output, Optional<DesktopPlatformKey> key) throws IOException {
        output.writeBoolean(key.isPresent());
        if (key.isPresent()) {
            FirmwareCodecIO.writeString(output, key.orElseThrow().platformId(), MAX_MODEL_TEXT_BYTES);
            output.writeInt(key.orElseThrow().revision());
        }
    }

    private static Optional<DesktopPlatformKey> readPlatformKey(DataInputStream input) throws IOException {
        if (!input.readBoolean()) {
            return Optional.empty();
        }
        return Optional.of(new DesktopPlatformKey(FirmwareCodecIO.readString(input, MAX_MODEL_TEXT_BYTES),
                input.readInt()));
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, int ordinal) throws IOException {
        E[] values = type.getEnumConstants();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IOException("Unknown firmware enum value");
        }
        return values[ordinal];
    }
}
