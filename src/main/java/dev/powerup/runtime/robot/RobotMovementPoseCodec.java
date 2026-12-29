package dev.powerup.runtime.robot;

import java.util.Objects;

/**
 * Versioned, bounded text codec for a robot movement pose. The position is
 * self-healing at the platform boundary: block entities validate the decoded
 * coordinates against their own block position and keep the decoded facing.
 */
public final class RobotMovementPoseCodec {
    private static final String PREFIX = "v1";
    private static final int MAX_ENCODED_CHARS = 96;

    private RobotMovementPoseCodec() {
    }

    public static String encode(RobotMovementPose pose) {
        Objects.requireNonNull(pose, "pose");
        String encoded = PREFIX + ";" + pose.dimension() + ";" + pose.direction().name() + ";" + pose.x() + ";"
                + pose.y() + ";" + pose.z();
        if (encoded.length() > MAX_ENCODED_CHARS) {
            throw new IllegalArgumentException("Robot movement pose is too large");
        }
        return encoded;
    }

    public static RobotMovementPose decode(String encoded) {
        if (encoded == null || encoded.isEmpty() || encoded.length() > MAX_ENCODED_CHARS) {
            throw new IllegalArgumentException("Invalid robot movement pose encoding");
        }
        String[] parts = encoded.split(";", -1);
        if (parts.length != 6 || !PREFIX.equals(parts[0])) {
            throw new IllegalArgumentException("Unsupported robot movement pose encoding");
        }
        try {
            long dimension = Long.parseLong(parts[1]);
            RobotMovementDirection direction = RobotMovementDirection.fromId(parts[2]);
            int x = Integer.parseInt(parts[3]);
            int y = Integer.parseInt(parts[4]);
            int z = Integer.parseInt(parts[5]);
            return new RobotMovementPose(dimension, x, y, z, direction);
        } catch (RuntimeException error) {
            throw new IllegalArgumentException("Invalid robot movement pose values", error);
        }
    }
}
