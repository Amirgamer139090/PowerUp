package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareModelRegistry;

public final class PeripheralConnectionCodec {
    private PeripheralConnectionCodec() {
    }

    public static byte[] encode(PeripheralConnectionState state) {
        return dev.powerup.hardware.PeripheralConnectionStateCodec.encode(state);
    }

    public static PeripheralConnectionState decode(byte[] record, HardwareModelRegistry registry) {
        return dev.powerup.hardware.PeripheralConnectionStateCodec.decode(record, registry);
    }

    public static String encodeBase64(PeripheralConnectionState state) {
        return dev.powerup.hardware.PeripheralConnectionStateCodec.encodeBase64(state);
    }

    public static PeripheralConnectionState decodeBase64(String encoded, HardwareModelRegistry registry) {
        return dev.powerup.hardware.PeripheralConnectionStateCodec.decodeBase64(encoded, registry);
    }
}
