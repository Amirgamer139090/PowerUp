package dev.powerup.runtime.network;

import java.util.Objects;

public record NetworkScope(String worldId, String dimensionId) {
    private static final int MAX_ID_CHARS = 256;

    public NetworkScope {
        worldId = validate("world", worldId);
        dimensionId = validate("dimension", dimensionId);
    }

    public static NetworkScope of(String worldId, String dimensionId) {
        return new NetworkScope(worldId, dimensionId);
    }

    public String world() {
        return worldId;
    }

    public String dimension() {
        return dimensionId;
    }

    private static String validate(String label, String value) {
        Objects.requireNonNull(value, label);
        if (value.isBlank() || value.length() > MAX_ID_CHARS) {
            throw new IllegalArgumentException("Invalid network " + label + " identifier");
        }
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException("Invalid network " + label + " identifier");
            }
        }
        return value;
    }
}
