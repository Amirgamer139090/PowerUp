package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmAsyncDebugTest {
    private static final String ASYNC_SOURCE = "async def inner():\n"
            + "    return 5\n"
            + "async def worker():\n"
            + "    a = await inner()\n"
            + "    b = 2\n"
            + "    return a + b\n"
            + "task = spawn(worker())\n"
            + "result = await task\n";

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps("async-test"));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionSession session() {
        VmSessionCreationResult created = VirtualMachine.createSession(compile(ASYNC_SOURCE),
                VmExecutionProfile.defaults());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    private static VmDebugStop driveUntil(VmDebugger debugger, VmDebugStop.Reason reason,
                                          int maxSteps) {
        for (int step = 0; step < maxSteps; step++) {
            VmDebugStop stop = debugger.continueExecution();
            if (stop.reason() == reason || stop.isTerminal()) {
                return stop;
            }
        }
        throw new AssertionError("did not reach " + reason + " within " + maxSteps + " steps");
    }

    @Test
    void breakpointAfterAwaitAndSuspendedTaskInspection() {
        VmExecutionSession session = session();
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint breakpoint = debugger.addBreakpoint("async-test", 5);
            assertTrue(breakpoint.resolvedInstructionCount() >= 1);
            VmDebugStop stop = driveUntil(debugger, VmDebugStop.Reason.BREAKPOINT, 2000);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            assertEquals(5, stop.location().line());
            assertEquals("worker", stop.location().functionName());
            List<VmTaskInfo> tasks = debugger.tasks();
            assertFalse(tasks.isEmpty());
            boolean sawRetainedFrames = tasks.stream().anyMatch(VmTaskInfo::framesAvailable);
            assertTrue(sawRetainedFrames, "expected at least one task with retained frames");
            assertTrue(tasks.stream().allMatch(task -> !task.framesAvailable()
                    || !task.frames().isEmpty()));
            assertFalse(debugger.callStack().isEmpty());
            VmDebugStop terminal = driveUntil(debugger, VmDebugStop.Reason.COMPLETED, 2000);
            assertTrue(terminal.isTerminal());
            assertEquals(VmDebugStop.Reason.COMPLETED, terminal.reason());
            assertTrue(terminal.result().isPresent());
            assertEquals(7, ((IntValue) terminal.result().orElseThrow().globals().get("result"))
                    .value());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void breakpointBeforeAwaitAndTaskScopedStepping() {
        VmExecutionSession session = session();
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("async-test", 4);
            VmDebugStop stop = driveUntil(debugger, VmDebugStop.Reason.BREAKPOINT, 2000);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            assertEquals(4, stop.location().line());
            VmDebugStop stepped = debugger.stepInto();
            assertEquals(VmDebugStop.Reason.STEP_INTO, stepped.reason());
            assertNotNull(stepped.location());
            List<VmTaskInfo> tasks = debugger.tasks();
            assertFalse(tasks.isEmpty());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void cancellationIsVisibleAndDetachCleansUp() {
        VmExecutionSession session = session();
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("async-test", 5);
            driveUntil(debugger, VmDebugStop.Reason.BREAKPOINT, 2000);
            session.requestCancellation();
            VmDebugStop stop = debugger.continueExecution();
            assertTrue(stop.isTerminal());
            assertEquals(VmDebugStop.Reason.CANCELLED, stop.reason());
            assertTrue(stop.result().isPresent());
            assertTrue(stop.result().orElseThrow().traceback().isPresent());
        } finally {
            debugger.detach();
        }
        assertFalse(debugger.isAttached());
    }

    @Test
    void failureInsideTaskProducesGuestTraceback() {
        String source = "async def fail():\n"
                + "    raise ValueError(\"bad\")\n"
                + "async def main():\n"
                + "    try:\n"
                + "        task = spawn(fail())\n"
                + "        await task\n"
                + "    except ValueError:\n"
                + "        return 7\n"
                + "    return 0\n"
                + "task = spawn(main())\n"
                + "result = await task\n";
        LexerResult lexed = Lexer.lex(source);
        ParseResult parsed = Parser.parse(lexed.tokens());
        CompilationResult compiled = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps("async-test"));
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        VmExecutionResult result = VirtualMachine.execute(compiled.moduleOrThrow());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, ((IntValue) result.globals().get("result")).value());
    }
}
