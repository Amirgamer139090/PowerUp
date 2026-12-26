package dev.powerup.hardware.firmware;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class FirmwareStorageCodec {
    private static final int MAGIC = 0x46574153;
    private static final int VERSION = 1;
    private static final int MAX_ID_BYTES = 64;
    private static final int MAX_DISPLAY_BYTES = 256;

    private FirmwareStorageCodec() {
    }

    public static byte[] encode(FirmwareStorageState state, FirmwareLimits limits) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(limits, "limits");
        if (state.installations().size() > limits.maxImages()) {
            throw new FirmwareException("TOO_MANY_IMAGES", "Firmware installation count exceeds its bound");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeShort(0);
            FirmwareCodecIO.writeUuid(output, state.binding().computerId());
            FirmwareCodecIO.writeUuid(output, state.binding().motherboardId());
            output.writeShort(state.installations().size());
            for (FirmwareImageInstallation installation : state.installations()) {
                writeInstallation(output, installation);
            }
            writeOptionalId(output, state.activePrimary());
            writeOptionalId(output, state.recovery());
            output.writeBoolean(state.pendingUpdate().isPresent());
            if (state.pendingUpdate().isPresent()) {
                FirmwarePendingUpdate pending = state.pendingUpdate().orElseThrow();
                writeInstallation(output, pending.installation());
                output.writeBoolean(pending.selectPrimary());
            }
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length > limits.metadataBytes()) {
                throw new FirmwareException("METADATA_TOO_LARGE", "Firmware active-state metadata exceeds its bound");
            }
            return FirmwareCodecIO.withFooter(payload);
        } catch (FirmwareException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new FirmwareException("STATE_ENCODE_FAILED", "Cannot encode firmware active state");
        }
    }

    public static String encodeBase64(FirmwareStorageState state, FirmwareLimits limits) {
        return Base64.getEncoder().encodeToString(encode(state, limits));
    }

    public static FirmwareStorageState decode(byte[] record, FirmwareLimits limits) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(limits, "limits");
        if (record.length < 48 || record.length > limits.metadataBytes() + 4) {
            throw new FirmwareException("STATE_LENGTH_INVALID", "Invalid firmware active-state record length");
        }
        try {
            FirmwareCodecIO.verifyFooter(record);
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, record.length - 4));
            if (input.readInt() != MAGIC) {
                throw new FirmwareException("STATE_MAGIC_INVALID", "Invalid firmware active-state magic");
            }
            if (input.readUnsignedShort() != VERSION) {
                throw new FirmwareException("UNSUPPORTED_STATE_VERSION", "Unsupported firmware active-state version");
            }
            if (input.readUnsignedShort() != 0) {
                throw new FirmwareException("STATE_FLAGS_INVALID", "Invalid firmware active-state flags");
            }
            FirmwareStorageBinding binding = new FirmwareStorageBinding(FirmwareCodecIO.readUuid(input),
                    FirmwareCodecIO.readUuid(input));
            int count = input.readUnsignedShort();
            if (count > limits.maxImages() || count > input.available()) {
                throw new FirmwareException("STATE_COUNT_INVALID", "Invalid firmware installation count");
            }
            List<FirmwareImageInstallation> installations = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                installations.add(readInstallation(input));
            }
            Optional<FirmwareImageId> activePrimary = readOptionalId(input);
            Optional<FirmwareImageId> recovery = readOptionalId(input);
            Optional<FirmwarePendingUpdate> pending = Optional.empty();
            if (input.readBoolean()) {
                FirmwareImageInstallation installation = readInstallation(input);
                pending = Optional.of(new FirmwarePendingUpdate(installation, input.readBoolean()));
            }
            if (input.available() != 0) {
                throw new FirmwareException("TRAILING_DATA", "Trailing firmware active-state data");
            }
            return new FirmwareStorageState(binding, installations, activePrimary, recovery, pending);
        } catch (FirmwareException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new FirmwareException("MALFORMED_FIRMWARE_STATE", "Malformed firmware active-state record");
        }
    }

    public static FirmwareStorageState decodeBase64(String encoded, FirmwareLimits limits) {
        Objects.requireNonNull(encoded, "encoded");
        try {
            return decode(Base64.getDecoder().decode(encoded), limits);
        } catch (IllegalArgumentException error) {
            throw new FirmwareException("STATE_BASE64_INVALID", "Invalid firmware active-state Base64");
        }
    }

    private static void writeInstallation(DataOutputStream output, FirmwareImageInstallation installation)
            throws IOException {
        FirmwareCodecIO.writeString(output, installation.imageId().value(), MAX_ID_BYTES);
        output.writeByte(installation.role().ordinal());
        output.writeLong(installation.sequence());
        FirmwareCodecIO.writeUuid(output, installation.installedBy());
        output.writeBoolean(installation.displayName().isPresent());
        if (installation.displayName().isPresent()) {
            FirmwareCodecIO.writeString(output, installation.displayName().orElseThrow(), MAX_DISPLAY_BYTES);
        }
    }

    private static FirmwareImageInstallation readInstallation(DataInputStream input) throws IOException {
        FirmwareImageId id = FirmwareImageId.of(FirmwareCodecIO.readString(input, MAX_ID_BYTES));
        FirmwareImageRole role = enumValue(FirmwareImageRole.class, input.readUnsignedByte());
        long sequence = input.readLong();
        if (sequence <= 0) {
            throw new IOException("Invalid firmware installation sequence");
        }
        var installedBy = FirmwareCodecIO.readUuid(input);
        Optional<String> displayName = Optional.empty();
        if (input.readBoolean()) {
            displayName = Optional.of(FirmwareCodecIO.readString(input, MAX_DISPLAY_BYTES));
        }
        return new FirmwareImageInstallation(id, role, sequence, installedBy, displayName);
    }

    private static void writeOptionalId(DataOutputStream output, Optional<FirmwareImageId> id) throws IOException {
        output.writeBoolean(id.isPresent());
        if (id.isPresent()) {
            FirmwareCodecIO.writeString(output, id.orElseThrow().value(), MAX_ID_BYTES);
        }
    }

    private static Optional<FirmwareImageId> readOptionalId(DataInputStream input) throws IOException {
        if (!input.readBoolean()) {
            return Optional.empty();
        }
        return Optional.of(FirmwareImageId.of(FirmwareCodecIO.readString(input, MAX_ID_BYTES)));
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, int ordinal) throws IOException {
        E[] values = type.getEnumConstants();
        if (ordinal < 0 || ordinal >= values.length) {
            throw new IOException("Unknown firmware enum value");
        }
        return values[ordinal];
    }
}
