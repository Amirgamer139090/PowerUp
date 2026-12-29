package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import org.junit.jupiter.api.Test;

class Stage15DebuggerSecurityTest {
    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps("main"));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionSession session(String source) {
        VmSessionCreationResult created = VirtualMachine.createSession(compile(source),
                VmExecutionProfile.defaults(), "t", List.of());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    @Test
    void globalsSnapshotDoesNotExposeMutableGuestCollections() {
        VmExecutionSession session = session("values = [1, [2]]\ndef t():\n    return 1\n");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("main", 3);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, debugger.continueExecution().reason());
            ListValue original = (ListValue) session.globalsSnapshot().get("values");
            ListValue snapshot = (ListValue) debugger.globals().get("values");
            snapshot.clear();
            assertEquals(2, original.size());
            assertEquals(1, ((ListValue) original.get(1)).size());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void localSnapshotMutationDoesNotChangeTheReturnedGuestValue() {
        VmExecutionSession session = session("def t():\n    local = [1]\n    return local\n");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint breakpoint = debugger.addBreakpoint("main", 3);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, debugger.continueExecution().reason());
            ListValue snapshot = (ListValue) debugger.locals(0).get("local");
            snapshot.clear();
            debugger.removeBreakpoint(breakpoint.id());
            VmDebugStop stopped = debugger.continueExecution();
            assertTrue(stopped.isTerminal(), stopped.reason().name());
            ListValue result = (ListValue) stopped.result().orElseThrow().valueOrThrow();
            assertEquals(1, result.size());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void operandStackSnapshotDoesNotExposeMutableGuestCollections() {
        VmExecutionSession session = session("def t():\n    local = [1]\n    return local\n");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint breakpoint = debugger.addBreakpoint("main", 3);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, debugger.continueExecution().reason());
            VmDebugStop stepped = debugger.stepInto();
            assertTrue(!stepped.isTerminal(), stepped.reason().name());
            ListValue snapshot = null;
            for (Value value : debugger.operandStack(0, 8)) {
                if (value instanceof ListValue list) {
                    snapshot = list;
                }
            }
            assertNotNull(snapshot, "expected the local list on the operand stack");
            snapshot.clear();
            debugger.removeBreakpoint(breakpoint.id());
            VmDebugStop stopped = debugger.continueExecution();
            assertTrue(stopped.isTerminal(), stopped.reason().name());
            ListValue result = (ListValue) stopped.result().orElseThrow().valueOrThrow();
            assertEquals(1, result.size());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void cyclicCollectionSnapshotIsDetachedAndTerminates() {
        VmExecutionSession session = session("values = [None]\nvalues[0] = values\ndef t():\n    return 1\n");
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            debugger.addBreakpoint("main", 4);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, debugger.continueExecution().reason());
            ListValue original = (ListValue) session.globalsSnapshot().get("values");
            ListValue snapshot = (ListValue) debugger.globals().get("values");
            assertSame(snapshot, snapshot.get(0));
            snapshot.clear();
            assertEquals(1, original.size());
            assertSame(original, original.get(0));
        } finally {
            debugger.detach();
        }
    }
}
