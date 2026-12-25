package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.vm.VmDebugStop;
import dev.powerup.runtime.vm.VmDebugger;
import dev.powerup.runtime.vm.VmExecutionStatus;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

class StandaloneRuntimeTest {
    @Test
    void sourceAndVerifiedPbcExecuteWithoutMinecraft() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(
                StandaloneTestSupport.configuration(limits, CapabilityPolicy.defaults(), out, err))) {
            RuntimeResult source = runtime.executeSource("main", "print(\"hello\")\nx = 1 + 2\n");
            assertTrue(source.isSuccess(), source.diagnostics().toString());
            assertEquals("hello\n", out.toString());
            assertEquals(3, ((IntValue) source.globals().get("x")).value());

            SourceCompilationResult compiled = ProgramCompiler.compile(
                    ProgramSource.source("pbc", "print(\"pbc\")\n"), limits, true);
            assertTrue(compiled.success(), compiled.diagnostics().toString());
            RuntimeResult pbc = runtime.executePbc("pbc", compiled.pbc());
            assertTrue(pbc.isSuccess(), pbc.diagnostics().toString());
            assertTrue(out.toString().contains("pbc\n"));
        }
    }

    @Test
    void invalidSourceAndPbcBecomeDeterministicResults() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            RuntimeResult invalid = runtime.executeSource("bad", "x = $\n");
            assertEquals(VmExecutionStatus.FAILED, invalid.status());
            assertEquals(1, invalid.exitCode());
            assertFalse(invalid.diagnostics().isEmpty());

            RuntimeResult pbc = runtime.executePbc("bad_pbc", new byte[] {1, 2, 3});
            assertEquals(VmExecutionStatus.VERIFICATION_FAILED, pbc.status());
            assertEquals(1, pbc.exitCode());
        }
    }

    @Test
    void sessionsHaveExplicitLifecycleAndIndependentOwnership() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err));
        RuntimeSession first = runtime.createSession(ProgramSource.source("first", "x = 1\n"));
        RuntimeSession second = runtime.createSession(ProgramSource.source("second", "x = 2\n"));
        assertEquals(2, runtime.sessionCount());
        first.start();
        assertThrows(IllegalStateException.class, first::start);
        first.close();
        first.close();
        assertEquals(1, runtime.sessionCount());
        assertThrows(IllegalStateException.class, first::run);
        assertTrue(second.run().isSuccess());
        second.close();
        assertEquals(0, runtime.sessionCount());
        runtime.close();
        runtime.close();
        assertThrows(IllegalStateException.class,
                () -> runtime.createSession(ProgramSource.source("late", "pass\n")));
    }

    @Test
    void asyncTasksAndGuestTracebacksUseCanonicalVm() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            RuntimeResult async = runtime.executeSource("async", "async def inner():\n    return 5\n"
                    + "async def worker():\n    a = await inner()\n    return a + 2\n"
                    + "task = spawn(worker())\nresult = await task\n");
            assertTrue(async.isSuccess(), async.diagnostics().toString());
            assertEquals(7, ((IntValue) async.globals().get("result")).value());

            RuntimeResult failure = runtime.executeSource("failure", "raise ValueError(\"bad\")\n");
            assertEquals(VmExecutionStatus.FAILED, failure.status());
            assertTrue(failure.formattedTraceback().contains("ValueError"));
            assertTrue(failure.formattedTraceback().contains("line 1"));
        }
    }

    @Test
    void cancellationAndInstructionLimitsAreCooperative() {
        RuntimeLimits loopLimits = RuntimeLimits.builder().maxInstructions(1_000).instructionsPerSlice(10).build();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                loopLimits, CapabilityPolicy.defaults(), out, err))) {
            RuntimeSession session = runtime.createSession(ProgramSource.source("loop", "while True:\n    pass\n"));
            session.start();
            for (int index = 0; index < 5 && !session.isTerminated(); index++) {
                session.advanceCycle();
            }
            session.requestCancellation();
            RuntimeResult result = session.run();
            assertEquals(VmExecutionStatus.CANCELLED, result.status());
            assertEquals(3, result.exitCode());
            session.close();
        }

        RuntimeLimits small = RuntimeLimits.builder().maxInstructions(40).instructionsPerSlice(5).build();
        ByteArrayOutputStream limitedOut = new ByteArrayOutputStream();
        ByteArrayOutputStream limitedErr = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                small, CapabilityPolicy.defaults(), limitedOut, limitedErr))) {
            RuntimeResult result = runtime.executeSource("loop", "while True:\n    pass\n");
            assertEquals(4, result.exitCode(), result.diagnostics().toString());
            assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("INSTRUCTION")));
        }
    }

    @Test
    void memoryLimitIsReportedAsAResourceFailure() {
        RuntimeLimits limits = RuntimeLimits.builder().maxMemoryBytes(64).maxCollectionElements(16).build();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                limits, CapabilityPolicy.defaults(), out, err))) {
            RuntimeResult result = runtime.executeSource("memory", "values = [1, 2, 3, 4, 5, 6, 7, 8]\n");
            assertEquals(4, result.exitCode(), result.diagnostics().toString());
            assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("MEMORY")));
        }
    }

    @Test
    void importsAndDebuggerAttachToStandaloneSessions() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            ProgramSource entry = ProgramSource.source("main", "import helper\nprint(helper.answer())\n");
            ProgramSource helper = ProgramSource.source("helper", "def answer():\n    return 42\nexport answer\n");
            RuntimeSession session = runtime.createSession(entry, List.of(helper));
            VmDebugger debugger = session.attachDebugger();
            assertTrue(debugger.addBreakpoint("main", 2).resolvedInstructionCount() > 0);
            VmDebugStop stop = debugger.continueExecution();
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            while (!stop.isTerminal()) {
                stop = debugger.continueExecution();
            }
            assertEquals(VmDebugStop.Reason.COMPLETED, stop.reason());
            assertTrue(session.result().isPresent());
            assertTrue(out.toString().contains("42"));
            session.close();
        }
    }
}
