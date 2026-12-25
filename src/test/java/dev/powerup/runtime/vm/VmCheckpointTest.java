package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmCheckpointTest {
    @Test
    void suspendedSessionRestoresAndResumesWithoutRestart() {
        PbcModule module = compile("def f():\n    x = 0\n    while x < 3:\n        x = x + 1\n    return x\n");
        VmExecutionProfile profile = VmExecutionProfile.defaults();
        VmExecutionSession original = VirtualMachine.createSession(module, profile, "f", List.of()).sessionOrThrow();
        VmExecutionSlice slice = original.runSlice(5);
        assertFalse(slice.isTerminal());
        VmCheckpointResult checkpoint = original.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.diagnostics().toString());

        VmExecutionSession restored = VirtualMachine.restoreSession(module, profile, checkpoint.bytesOrThrow(),
                VmCheckpointProfile.defaults()).sessionOrThrow();
        VmExecutionResult result = finish(restored);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(3, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertEquals(3, assertInstanceOf(IntValue.class, finish(original).valueOrThrow()).value());
    }

    @Test
    void corruptedCheckpointIsRejectedBeforeSessionCreation() {
        PbcModule module = compile("def f():\n    return 42\n");
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                .sessionOrThrow();
        session.runSlice(2);
        VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.diagnostics().toString());
        byte[] bytes = checkpoint.bytesOrThrow();
        bytes[bytes.length - 5] ^= 1;
        VmSessionCreationResult restored = VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(), bytes,
                VmCheckpointProfile.defaults());
        assertFalse(restored.isSuccess());
        assertTrue(restored.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("CRC")
                || diagnostic.code().contains("CHECKPOINT")));
    }

    @Test
    void incompatibleModuleAndTerminalStateAreRejected() {
        PbcModule module = compile("def f():\n    return 42\n");
        PbcModule other = compile("def f():\n    return 43\n");
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                .sessionOrThrow();
        session.runSlice(2);
        byte[] checkpoint = session.checkpoint(VmCheckpointProfile.defaults()).bytesOrThrow();
        assertFalse(VirtualMachine.restoreSession(other, VmExecutionProfile.defaults(), checkpoint,
                VmCheckpointProfile.defaults()).isSuccess());
        finish(session);
        assertFalse(session.checkpoint(VmCheckpointProfile.defaults()).isSuccess());
    }

    @Test
    void closuresAndSharedCellsSurviveMultipleSuspensionPoints() {
        PbcModule module = compile("def outer():\n    x = 1\n    def inner():\n        return x\n    x = 2\n    return inner\nf = outer()\ndef run():\n    return f()\n");
        for (int step = 0; step < 14; step++) {
            VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "run", List.of())
                    .sessionOrThrow();
            for (int index = 0; index < step && !session.isTerminated(); index++) {
                session.runSlice(1);
            }
            if (session.isTerminated()) {
                continue;
            }
            VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
            assertTrue(checkpoint.isSuccess(), "step " + step + ": " + checkpoint.diagnostics());
            VmExecutionSession restored = VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(),
                    checkpoint.bytesOrThrow(), VmCheckpointProfile.defaults()).sessionOrThrow();
            VmExecutionResult result = finish(restored);
            assertTrue(result.isSuccess(), "step " + step + ": " + result.diagnostics());
            assertEquals(2, assertInstanceOf(IntValue.class, result.valueOrThrow()).value(), "step " + step);
        }
    }

    @Test
    void cyclicCollectionsAndIteratorStateSurviveRestore() {
        PbcModule module = compile("def length(x):\n    return len(x)\ndef sumTwo(it):\n    a = next(it)\n    b = next(it)\n    return a + b\n");
        dev.powerup.runtime.ValueRuntime values = new dev.powerup.runtime.ValueRuntime();
        dev.powerup.runtime.ListValue cyclic = values.list();
        cyclic.add(cyclic);
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "length",
                List.of(cyclic)).sessionOrThrow();
        session.runSlice(3);
        VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.diagnostics().toString());
        VmExecutionResult length = finish(VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(),
                checkpoint.bytesOrThrow(), VmCheckpointProfile.defaults()).sessionOrThrow());
        assertEquals(1, assertInstanceOf(IntValue.class, length.valueOrThrow()).value());

        dev.powerup.runtime.ListValue list = values.list(values.integer(2), values.integer(3));
        dev.powerup.runtime.IteratorValue iterator = values.iterator(list);
        VmExecutionSession iteratorSession = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "sumTwo",
                List.of(iterator)).sessionOrThrow();
        iteratorSession.runSlice(8);
        VmCheckpointResult iteratorCheckpoint = iteratorSession.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(iteratorCheckpoint.isSuccess(), iteratorCheckpoint.diagnostics().toString());
        VmExecutionResult sum = finish(VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(),
                iteratorCheckpoint.bytesOrThrow(), VmCheckpointProfile.defaults()).sessionOrThrow());
        assertTrue(sum.isSuccess(), sum.diagnostics().toString());
        assertEquals(5, assertInstanceOf(IntValue.class, sum.valueOrThrow()).value());
    }

    @Test
    void exceptionAndFinallyStateSurviveRestore() {
        PbcModule module = compile("def f():\n    try:\n        raise ValueError(\"bad\")\n    except ValueError as error:\n        return 7\n    finally:\n        x = 1\n");
        for (int step = 0; step < 18; step++) {
            VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                    .sessionOrThrow();
            for (int index = 0; index < step && !session.isTerminated(); index++) {
                session.runSlice(1);
            }
            if (session.isTerminated()) {
                continue;
            }
            VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
            assertTrue(checkpoint.isSuccess(), "step " + step + ": " + checkpoint.diagnostics());
            VmExecutionSession restored = VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(),
                    checkpoint.bytesOrThrow(), VmCheckpointProfile.defaults()).sessionOrThrow();
            VmExecutionResult result = finish(restored);
            assertTrue(result.isSuccess(), "step " + step + ": " + result.diagnostics());
            assertEquals(7, assertInstanceOf(IntValue.class, result.valueOrThrow()).value(), "step " + step);
        }
    }

    @Test
    void checkpointGraphWorkLimitIsEnforcedDuringEncodingAndRestore() {
        PbcModule module = compile("def f():\n    return 42\n");
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                .sessionOrThrow();
        session.runSlice(2);
        VmCheckpointProfile tinyWork = new VmCheckpointProfile(1_048_576, 1_000_000, 1);
        assertFalse(session.checkpoint(tinyWork).isSuccess());
        byte[] checkpoint = session.checkpoint(VmCheckpointProfile.defaults()).bytesOrThrow();
        assertFalse(VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(), checkpoint, tinyWork).isSuccess());
    }

    @Test
    void maliciousNodeCountIsRejectedBeforeAllocation() {
        byte[] malformed = new byte[8];
        java.nio.ByteBuffer.wrap(malformed).putInt(0, Integer.MAX_VALUE).putInt(4, 1);
        VmCheckpointBinary.CheckpointException error = assertThrows(VmCheckpointBinary.CheckpointException.class,
                () -> VmCheckpointBinary.decode(malformed, 8, Integer.MAX_VALUE));
        assertEquals("CHECKPOINT_INVALID", error.code());
    }

    private static VmExecutionResult finish(VmExecutionSession session) {
        for (int index = 0; index < 1000 && !session.isTerminated(); index++) {
            session.runSlice(20);
        }
        return session.result().orElseThrow();
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }
}
