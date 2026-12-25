package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;

class Stage15RuntimeLifecycleTest {
    @Test
    void closingActiveSessionReleasesItWithSmallInstructionBudget() {
        RuntimeLimits limits = RuntimeLimits.builder().maxInstructions(8).instructionsPerSlice(2).build();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                limits, CapabilityPolicy.defaults(), out, err));
        RuntimeSession session = runtime.createSession(ProgramSource.source("active_loop", "while True:\n    pass\n"));
        session.start();
        session.advanceSlice(2);
        assertDoesNotThrow(session::close);
        assertTrue(session.isClosed());
        assertEquals(0, runtime.sessionCount());
        assertDoesNotThrow(runtime::close);
    }
}
