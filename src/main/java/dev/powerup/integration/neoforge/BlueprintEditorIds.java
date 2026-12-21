package dev.powerup.integration.neoforge;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.ProgramId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class BlueprintEditorIds {
    private BlueprintEditorIds() {
    }

    public static String graphId(DeviceId deviceId) {
        return "blueprint-" + digest(deviceId.value());
    }

    public static ProgramId programId(DeviceId deviceId, long revision) {
        if (revision < 0) {
            throw new IllegalArgumentException("Blueprint program revision must be non-negative");
        }
        return ProgramId.of("blueprint-" + digest(deviceId.value() + ":" + revision));
    }

    private static String digest(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(32);
            for (int index = 0; index < 16; index++) {
                result.append(String.format("%02x", digest[index]));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }
}
