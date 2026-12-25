package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VmDebuggerTest {
    private static final String SIMPLE = "def t():\n    x = 1\n    y = 2\n    return x + y\n";
    private static final String WITH_CALL = "def add(a, b):\n    return a + b\ndef t():\n    return add(1, 2)\n";

    private static PbcModule compile(String source, boolean sourceMaps) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilerOptions options = sourceMaps
                ? CompilerOptions.defaultsWithSourceMaps("main")
                : new CompilerOptions(BuiltinRegistry.defaults(), PbcVerificationProfile.defaults(), 64);
        CompilationResult result = Compiler.compile(parsed.program(), options);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionSession session(String source, boolean sourceMaps, String function) {
        PbcModule module = compile(source, sourceMaps);
        VmSessionCreationResult created = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults(), function, List.of());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    @Test
    void attachDetachAndGuards() {
        VmExecutionSession session = session(SIMPLE, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        assertTrue(debugger.isAttached());
        debugger.detach();
        assertFalse(debugger.isAttached());
        assertThrows(IllegalStateException.class, debugger::continueExecution);
        assertThrows(IllegalStateException.class, debugger::breakpoints);
        debugger.detach();
    }

    @Test
    void breakpointStopsAtLineAndContinueDoesNotRestop() {
        VmExecutionSession session = session(SIMPLE, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint breakpoint = debugger.addBreakpoint("main", 3);
            assertTrue(breakpoint.resolutionSupported());
            assertTrue(breakpoint.resolvedInstructionCount() >= 1);
            VmDebugStop stop = debugger.continueExecution();
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            assertNotNull(stop.location());
            assertEquals(3, stop.location().line());
            long stoppedOffset = stop.location().instructionOffset();
            VmDebugStop next = debugger.continueExecution();
            // Continuing must not immediately stop at the same instruction again; later
            // instructions on the same source line may stop, which is the documented policy.
            assertTrue(next.isTerminal() || next.reason() != VmDebugStop.Reason.BREAKPOINT
                    || next.location().instructionOffset() != stoppedOffset);
            assertTrue(debugger.removeBreakpoint(breakpoint.id()));
            assertTrue(debugger.breakpoints().isEmpty());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void multipleInstructionsOnOneLineAllResolve() {
        VmExecutionSession session = session(WITH_CALL, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint breakpoint = debugger.addBreakpoint("main", 2);
            assertTrue(breakpoint.resolvedInstructionCount() >= 2);
            VmBreakpoint returnLine = debugger.addBreakpoint("main", 4);
            assertTrue(returnLine.resolvedInstructionCount() >= 2);
        } finally {
            debugger.detach();
        }
    }

    @Test
    void nonExecutableLinesAndMissingMetadataAreExplicit() {
        VmExecutionSession session = session(SIMPLE, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint missing = debugger.addBreakpoint("main", 99);
            assertTrue(missing.resolutionSupported());
            assertEquals(0, missing.resolvedInstructionCount());
            VmBreakpoint wrongModule = debugger.addBreakpoint("other", 1);
            assertFalse(wrongModule.resolutionSupported());
        } finally {
            debugger.detach();
        }
        VmExecutionSession plain = session(SIMPLE, false, "t");
        VmDebugger noMaps = VmDebugger.attach(plain);
        try {
            assertFalse(noMaps.addBreakpoint("main", 2).resolutionSupported());
        } finally {
            noMaps.detach();
        }
    }

    @Test
    void stepIntoExecutesSingleInstructions() {
        VmExecutionSession session = session(SIMPLE, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmDebugStop first = debugger.stepInto();
            assertEquals(VmDebugStop.Reason.STEP_INTO, first.reason());
            VmDebugStop second = debugger.stepInto();
            assertEquals(VmDebugStop.Reason.STEP_INTO, second.reason());
            assertTrue(second.location().instructionOffset() > first.location().instructionOffset());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void stepOutReturnsToCaller() {
        VmExecutionSession session = session(WITH_CALL, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("main", 2);
            VmDebugStop stop = debugger.continueExecution();
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            assertEquals("add", stop.location().functionName());
            VmDebugStop out = debugger.stepOut();
            assertEquals(VmDebugStop.Reason.STEP_OUT, out.reason());
            assertEquals("t", out.location().functionName());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void stepOverRunsCallsWithoutStoppingInsideThem() {
        VmExecutionSession session = session(WITH_CALL, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("main", 4);
            VmDebugStop stop = debugger.continueExecution();
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            long initialOffset = stop.location().instructionOffset();
            int initialDepth = debugger.callStack().size();
            boolean passedCall = false;
            for (int attempt = 0; attempt < 20 && !passedCall; attempt++) {
                VmDebugStop stepped = debugger.stepOver();
                if (stepped.isTerminal()) {
                    break;
                }
                passedCall = stepped.reason() == VmDebugStop.Reason.STEP_OVER
                        && stepped.location().functionName().equals("t")
                        && stepped.location().instructionOffset() > initialOffset
                        && debugger.callStack().size() == initialDepth;
            }
            assertTrue(passedCall, "step over did not return to the caller frame");
        } finally {
            debugger.detach();
        }
    }

    @Test
    void inspectionIsReadOnlyAndBounded() {
        VmExecutionSession session = session(WITH_CALL, true, "t");
        VmDebugLimits limits = new VmDebugLimits(64, 64, 1, 2, 64, 4, 64);
        VmDebugger debugger = VmDebugger.attach(session, limits);
        try {
            debugger.addBreakpoint("main", 2);
            VmDebugStop stop = debugger.continueExecution();
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            assertEquals("add", stop.location().functionName());
            List<VmFrameInfo> stack = debugger.callStack();
            assertFalse(stack.isEmpty());
            assertEquals("add", stack.get(0).functionName());
            Map<String, Value> locals = debugger.locals(0);
            assertEquals(1, locals.size());
            Map<String, Value> globals = debugger.globals();
            assertNotNull(globals);
            assertTrue(globals.size() <= 1);
            assertTrue(debugger.operandStack(0, 8).size() <= 2);
            assertNotNull(debugger.tasks());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void localVariablesAreInspectableByName() {
        VmExecutionSession session = session(WITH_CALL, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("main", 2);
            debugger.continueExecution();
            Map<String, Value> locals = debugger.locals(0);
            assertEquals(1, ((IntValue) locals.get("a")).value());
            assertEquals(2, ((IntValue) locals.get("b")).value());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void sessionAndBreakpointLimitsAreEnforced() {
        VmExecutionSession first = session(SIMPLE, true, "t");
        VmExecutionSession second = session(SIMPLE, true, "t");
        VmDebugLimits oneSession = new VmDebugLimits(64, 64, 256, 64, 1, 1, 64);
        VmDebugger debugger = VmDebugger.attach(first, oneSession);
        try {
            assertThrows(IllegalStateException.class,
                    () -> VmDebugger.attach(second, oneSession));
            assertThrows(IllegalStateException.class,
                    () -> VmDebugger.attach(first, oneSession));
            debugger.addBreakpoint("main", 2);
            assertThrows(IllegalStateException.class, () -> debugger.addBreakpoint("main", 3));
        } finally {
            debugger.detach();
        }
        VmDebugger secondDebugger = VmDebugger.attach(second);
        secondDebugger.detach();
    }

    @Test
    void pauseTakesEffectAtInstructionBoundary() {
        VmExecutionSession session = session(SIMPLE, true, "t");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.pause();
            VmDebugStop stop = debugger.continueExecution();
            assertEquals(VmDebugStop.Reason.PAUSED, stop.reason());
            VmDebugStop resumed = debugger.resume();
            assertTrue(resumed.isTerminal() || resumed.reason() != VmDebugStop.Reason.PAUSED);
        } finally {
            debugger.detach();
        }
    }
}
