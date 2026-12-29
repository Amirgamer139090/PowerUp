package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RobotMovementPoseCodecTest {
    @Test
    void poseCodecRoundTripsEveryDirectionAndRejectsCorruption() {
        for (RobotMovementDirection direction : RobotMovementDirection.values()) {
            RobotMovementPose pose = new RobotMovementPose(12345, -30000000, 319, 30000000, direction);
            String encoded = RobotMovementPoseCodec.encode(pose);
            assertEquals(pose, RobotMovementPoseCodec.decode(encoded));
        }
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode(null));
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode(""));
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode("v2;1;NORTH;0;64;0"));
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode("v1;1;UP;0;64;0"));
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode("v1;1;NORTH;0;64"));
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode("v1;x;NORTH;0;64;0"));
        assertThrows(IllegalArgumentException.class, () -> RobotMovementPoseCodec.decode("v1;-1;NORTH;0;64;0"));
        assertThrows(IllegalArgumentException.class,
                () -> RobotMovementPoseCodec.decode("v1;1;NORTH;0;64;0;extra"));
        assertThrows(IllegalArgumentException.class,
                () -> RobotMovementPoseCodec.decode("v1;1;NORTH;0;64;" + "9".repeat(200)));
    }
}
