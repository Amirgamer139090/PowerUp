package dev.powerup.hardware;

import dev.powerup.hardware.peripheral.HostEndpoint;
import dev.powerup.hardware.peripheral.PeripheralConnection;
import dev.powerup.hardware.peripheral.PeripheralConnectionKind;
import dev.powerup.hardware.peripheral.PeripheralConnectionState;
import dev.powerup.hardware.peripheral.PeripheralEndpoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public final class PeripheralConnectionStateCodec {
    private static final int MAGIC = 0x50435331;
    private static final int VERSION = 1;
    private static final int FOOTER_BYTES = 4;
    private static final int MAX_RECORD_BYTES = 65_536;
    private static final int MAX_BASE64_CHARS = 87_500;
    private static final int MAX_INSTANCES = PeripheralConnectionState.MAX_PERIPHERALS;
    private static final int MAX_CONNECTIONS = PeripheralConnectionState.MAX_CONNECTIONS;

    private PeripheralConnectionStateCodec() {
    }

    public static byte[] encode(PeripheralConnectionState state) {
        if (state == null) {
            throw new IllegalArgumentException("Peripheral connection state is missing");
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(1_024);
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeShort(state.peripherals().size());
            for (HardwareComponentInstance instance : state.peripherals()) {
                HardwareCodecIO.writeString(output, HardwareComponentInstanceCodec.encodeBase64(instance), 5_500);
            }
            output.writeShort(state.connections().size());
            for (PeripheralConnection connection : state.connections()) {
                HardwareCodecIO.writeString(output, connection.id(), 128);
                HardwareCodecIO.writeUuid(output, connection.peripheral().peripheralInstanceId());
                HardwareCodecIO.writeString(output, connection.peripheral().portId(), 128);
                HardwareCodecIO.writeUuid(output, connection.host().desktopId());
                HardwareCodecIO.writeUuid(output, connection.host().componentInstanceId());
                HardwareCodecIO.writeString(output, connection.host().portId(), 128);
                HardwareCodecIO.writeEnum(output, connection.kind());
            }
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length + FOOTER_BYTES > MAX_RECORD_BYTES) {
                throw new IllegalArgumentException("Peripheral connection state exceeds its byte limit");
            }
            byte[] record = new byte[payload.length + FOOTER_BYTES];
            System.arraycopy(payload, 0, record, 0, payload.length);
            HardwareCodecIO.putInt(record, payload.length, (int) HardwareCodecIO.crc(payload, 0, payload.length));
            return record;
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode peripheral connection state", error);
        }
    }

    public static PeripheralConnectionState decode(byte[] record, HardwareModelRegistry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Hardware model registry is required");
        }
        if (record == null || record.length < FOOTER_BYTES || record.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Invalid peripheral connection record length");
        }
        int expected = HardwareCodecIO.readInt(record, record.length - FOOTER_BYTES);
        if (expected != (int) HardwareCodecIO.crc(record, 0, record.length - FOOTER_BYTES)) {
            throw new IllegalArgumentException("Peripheral connection CRC mismatch");
        }
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(record, 0, record.length - FOOTER_BYTES));
            if (input.readInt() != MAGIC || input.readUnsignedShort() != VERSION) {
                throw new IllegalArgumentException("Unsupported peripheral connection version");
            }
            int peripheralCount = input.readUnsignedShort();
            if (peripheralCount > MAX_INSTANCES) {
                throw new IOException("Too many peripheral instances");
            }
            List<HardwareComponentInstance> peripherals = new ArrayList<>();
            for (int index = 0; index < peripheralCount; index++) {
                String encoded = HardwareCodecIO.readString(input, 5_500);
                peripherals.add(HardwareComponentInstanceCodec.decodeBase64(encoded, registry));
            }
            int connectionCount = input.readUnsignedShort();
            if (connectionCount > MAX_CONNECTIONS) {
                throw new IOException("Too many peripheral connections");
            }
            List<PeripheralConnection> connections = new ArrayList<>();
            for (int index = 0; index < connectionCount; index++) {
                String id = HardwareCodecIO.readString(input, 128);
                PeripheralEndpoint peripheral = new PeripheralEndpoint(HardwareCodecIO.readUuid(input),
                        HardwareCodecIO.readString(input, 128));
                HostEndpoint host = new HostEndpoint(HardwareCodecIO.readUuid(input), HardwareCodecIO.readUuid(input),
                        HardwareCodecIO.readString(input, 128));
                PeripheralConnectionKind kind = HardwareCodecIO.readEnum(input, PeripheralConnectionKind.class);
                connections.add(new PeripheralConnection(id, peripheral, host, kind));
            }
            if (input.available() != 0) {
                throw new IOException("Trailing peripheral connection data");
            }
            return new PeripheralConnectionState(peripherals, connections);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot decode peripheral connection state", error);
        }
    }

    public static String encodeBase64(PeripheralConnectionState state) {
        String encoded = Base64.getEncoder().encodeToString(encode(state));
        if (encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Encoded peripheral connection state is too large");
        }
        return encoded;
    }

    public static PeripheralConnectionState decodeBase64(String encoded, HardwareModelRegistry registry) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_BASE64_CHARS) {
            throw new IllegalArgumentException("Invalid encoded peripheral connection state");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded);
            if (!Base64.getEncoder().encodeToString(decoded).equals(encoded)) {
                throw new IllegalArgumentException("Non-canonical peripheral connection encoding");
            }
            return decode(decoded, registry);
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid encoded peripheral connection state", error);
        }
    }
}
