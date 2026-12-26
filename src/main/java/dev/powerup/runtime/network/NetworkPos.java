package dev.powerup.runtime.network;

import java.util.ArrayList;
import java.util.List;

public record NetworkPos(long x, long y, long z) {
    private static final long MIN_COORDINATE = -30_000_000L;
    private static final long MAX_COORDINATE = 30_000_000L;
    private static final long[][] OFFSETS = {
            {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    public NetworkPos {
        if (x < MIN_COORDINATE || x > MAX_COORDINATE || y < MIN_COORDINATE || y > MAX_COORDINATE
                || z < MIN_COORDINATE || z > MAX_COORDINATE) {
            throw new IllegalArgumentException("Network position is outside the supported bounds");
        }
    }

    public static NetworkPos of(long x, long y, long z) {
        return new NetworkPos(x, y, z);
    }

    public List<NetworkPos> neighbours() {
        List<NetworkPos> result = new ArrayList<>(6);
        for (long[] offset : OFFSETS) {
            long nextX = Math.addExact(x, offset[0]);
            long nextY = Math.addExact(y, offset[1]);
            long nextZ = Math.addExact(z, offset[2]);
            if (nextX >= MIN_COORDINATE && nextX <= MAX_COORDINATE && nextY >= MIN_COORDINATE
                    && nextY <= MAX_COORDINATE && nextZ >= MIN_COORDINATE && nextZ <= MAX_COORDINATE) {
                result.add(new NetworkPos(nextX, nextY, nextZ));
            }
        }
        return List.copyOf(result);
    }

    public boolean isAdjacentTo(NetworkPos other) {
        if (other == null) {
            return false;
        }
        long distance = Math.abs(x - other.x) + Math.abs(y - other.y) + Math.abs(z - other.z);
        return distance == 1;
    }
}
