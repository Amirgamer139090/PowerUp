package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RobotProgramStateCodecTest {
    @Test
    void executionStateRoundTripsAndRejectsCorruption() {
        RobotProgramExecutionState state = new RobotProgramExecutionState(RobotExecutionState.PAUSED, "PAUSED");
        byte[] encoded = RobotProgramStateCodec.encode(state);
        assertEquals(state, RobotProgramStateCodec.decode(encoded));
        assertEquals(state, RobotProgramStateCodec.decodeBase64(RobotProgramStateCodec.encodeBase64(state)));
        byte[] corrupted = encoded.clone();
        corrupted[6] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> RobotProgramStateCodec.decode(corrupted));
    }
}
