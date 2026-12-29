package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

public final class OsPackageCodec {
    public static final int MAX_CONTENT_BYTES = 140_000;
    private static final int MAGIC = 0x504f5031;
    private static final int MAX_TEXT_BYTES = 256;
    private static final int MAX_CAPABILITY_BYTES = 32;

    private OsPackageCodec() {
    }

    public static byte[] encode(OsPackage pkg) {
        Objects.requireNonNull(pkg, "pkg");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeInt(OsManifest.FORMAT_VERSION);
            writeString(output, pkg.manifest().osId(), MAX_TEXT_BYTES);
            writeString(output, pkg.manifest().displayName(), MAX_TEXT_BYTES);
            output.writeInt(pkg.manifest().version().major());
            output.writeInt(pkg.manifest().version().minor());
            output.writeInt(pkg.manifest().version().patch());
            output.writeInt(pkg.manifest().minimumPowerUpVersion().major());
            output.writeInt(pkg.manifest().minimumPowerUpVersion().minor());
            writeString(output, pkg.manifest().entryPoint(), MAX_TEXT_BYTES);
            List<Capability> capabilities = new ArrayList<>(pkg.manifest().requiredCapabilities());
            capabilities.sort(Comparator.comparing(Capability::id));
            output.writeByte(capabilities.size());
            for (Capability capability : capabilities) {
                writeString(output, capability.id(), MAX_CAPABILITY_BYTES);
            }
            byte[] entrypoint = pkg.entrypointPbc();
            output.writeInt(entrypoint.length);
            output.write(entrypoint);
            output.flush();
            if (bytes.size() > MAX_CONTENT_BYTES) {
                throw new IllegalArgumentException("OS package exceeds its content limit");
            }
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode OS package", error);
        }
    }

    public static OsPackage decode(byte[] content) {
        Objects.requireNonNull(content, "content");
        if (content.length == 0 || content.length > MAX_CONTENT_BYTES) {
            throw new IllegalArgumentException("Invalid OS package size");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(content));
            if (input.readInt() != MAGIC || input.readInt() != OsManifest.FORMAT_VERSION) {
                throw new IllegalArgumentException("Unsupported OS package format");
            }
            String osId = readString(input, MAX_TEXT_BYTES);
            String displayName = readString(input, MAX_TEXT_BYTES);
            OsVersion version = new OsVersion(input.readInt(), input.readInt(), input.readInt());
            ApiVersion minimum = new ApiVersion(input.readInt(), input.readInt());
            String entryPoint = readString(input, MAX_TEXT_BYTES);
            int capabilityCount = input.readUnsignedByte();
            if (capabilityCount > Capability.values().length) {
                throw new IllegalArgumentException("Invalid OS capability count");
            }
            EnumSet<Capability> capabilities = EnumSet.noneOf(Capability.class);
            for (int index = 0; index < capabilityCount; index++) {
                Capability capability = Capability.fromId(readString(input, MAX_CAPABILITY_BYTES));
                if (capability == null || !capabilities.add(capability)) {
                    throw new IllegalArgumentException("Invalid OS capability");
                }
            }
            int payloadLength = input.readInt();
            if (payloadLength <= 0 || payloadLength > OsPackage.MAX_ENTRYPOINT_BYTES) {
                throw new IllegalArgumentException("Invalid OS entry point size");
            }
            byte[] entrypoint = input.readNBytes(payloadLength);
            if (entrypoint.length != payloadLength || input.available() != 0) {
                throw new IllegalArgumentException("Truncated or trailing OS package data");
            }
            return new OsPackage(new OsManifest(osId, displayName, version, minimum, entryPoint, capabilities,
                    OsManifest.FORMAT_VERSION), entrypoint);
        } catch (IOException | RuntimeException error) {
            throw new IllegalArgumentException("Invalid OS package", error);
        }
    }

    public static String hash(byte[] content) {
        Objects.requireNonNull(content, "content");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    private static void writeString(DataOutputStream output, String value, int maximumBytes) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > maximumBytes) {
            throw new IllegalArgumentException("OS manifest text is too long");
        }
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input, int maximumBytes) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > maximumBytes || length > input.available()) {
            throw new IOException("Invalid OS manifest text length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid OS manifest UTF-8", error);
        }
    }
}
