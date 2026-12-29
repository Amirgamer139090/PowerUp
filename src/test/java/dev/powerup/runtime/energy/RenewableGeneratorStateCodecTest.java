package dev.powerup.runtime.energy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RenewableGeneratorStateCodecTest {
    @Test
    void stateRoundTripsAndRejectsCorruption() {
        RenewableGeneratorState state = new RenewableGeneratorState(123, 456, 7);
        byte[] encoded = RenewableGeneratorStateCodec.encode(state);
        assertEquals(state, RenewableGeneratorStateCodec.decode(encoded));
        encoded[10] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> RenewableGeneratorStateCodec.decode(encoded));
        assertThrows(IllegalArgumentException.class, () -> RenewableGeneratorStateCodec.decode(new byte[3]));
    }

    @Test
    void stateRejectsNegativeValues() {
        assertThrows(IllegalArgumentException.class, () -> new RenewableGeneratorState(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new RenewableGeneratorState(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new RenewableGeneratorState(0, 0, -1));
    }
}
