package dev.powerup.runtime.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmCheckpointResult;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import java.util.List;
import org.junit.jupiter.api.Test;

class SchedulerCheckpointTest {
    @Test
    void readyTaskResumesFromSuspendedInstruction() {
        PbcModule module = compile("def f():\n    x = 0\n    while x < 20:\n        x = x + 1\n    return x\n");
        VmExecutionProfile vmProfile = VmExecutionProfile.defaults();
        SchedulerProfile schedulerProfile = schedulerProfile();
        Scheduler original = new Scheduler(schedulerProfile);
        long taskId = original.register(module, vmProfile, "f", List.of()).taskId();
        original.advanceCycle();
        TaskSnapshot suspended = original.task(taskId);
        assertEquals(TaskStatus.READY, suspended.status());
        VmCheckpointResult checkpoint = original.checkpoint(taskId, VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.diagnostics().toString());

        Scheduler restored = new Scheduler(schedulerProfile);
        SchedulerRestoreResult restore = restored.restoreCheckpoint(checkpoint.bytesOrThrow(), module, vmProfile,
                VmCheckpointProfile.defaults());
        assertTrue(restore.isSuccess(), restore.diagnostics().toString());
        assertEquals(taskId, restore.taskOrThrow().taskId());
        assertEquals(suspended.instructionsExecuted(), restore.taskOrThrow().instructionsExecuted());
        assertEquals(original.statistics().logicalTime(), restored.statistics().logicalTime());
        assertFalse(restored.restoreCheckpoint(checkpoint.bytesOrThrow(), module, vmProfile,
                VmCheckpointProfile.defaults()).isSuccess());

        for (int index = 0; index < 2000 && !isTerminal(restored.task(taskId).status()); index++) {
            restored.advanceCycle();
        }
        VmExecutionResult result = restored.task(taskId).result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(20, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
    }

    @Test
    void waitingTaskKeepsDeadlineAndDoesNotWakeEarly() {
        PbcModule module = compile("def f():\n    x = 0\n    while x < 20:\n        x = x + 1\n    return x\n");
        VmExecutionProfile vmProfile = VmExecutionProfile.defaults();
        SchedulerProfile schedulerProfile = schedulerProfile();
        Scheduler original = new Scheduler(schedulerProfile);
        long taskId = original.register(module, vmProfile, "f", List.of()).taskId();
        original.advanceCycle();
        original.waitFor(taskId, 5);
        VmCheckpointResult checkpoint = original.checkpoint(taskId, VmCheckpointProfile.defaults());
        assertTrue(checkpoint.isSuccess(), checkpoint.diagnostics().toString());
        SchedulerCheckpoint decoded = SchedulerCheckpoint.fromBytes(checkpoint.bytesOrThrow(), 1_048_576);
        assertEquals(TaskStatus.WAITING, decoded.status());

        Scheduler restored = new Scheduler(schedulerProfile);
        SchedulerRestoreResult restore = restored.restoreCheckpoint(checkpoint.bytesOrThrow(), module, vmProfile,
                VmCheckpointProfile.defaults());
        assertTrue(restore.isSuccess(), restore.diagnostics().toString());
        assertEquals(decoded.deadline(), restore.taskOrThrow().deadline().orElseThrow());
        long instructions = restore.taskOrThrow().instructionsExecuted();
        for (int index = 0; index < 4; index++) {
            restored.advanceCycle();
            assertEquals(TaskStatus.WAITING, restored.task(taskId).status());
            assertEquals(instructions, restored.task(taskId).instructionsExecuted());
        }
        restored.advanceCycle();
        restored.advanceCycle();
        assertTrue(restored.task(taskId).instructionsExecuted() > instructions);
    }

    @Test
    void corruptedSchedulerCheckpointIsRejected() {
        PbcModule module = compile("def f():\n    return 1\n");
        Scheduler scheduler = new Scheduler(schedulerProfile());
        long taskId = scheduler.register(module, VmExecutionProfile.defaults(), "f", List.of()).taskId();
        scheduler.advanceCycle();
        byte[] bytes = scheduler.checkpoint(taskId, VmCheckpointProfile.defaults()).bytesOrThrow();
        bytes[10] ^= 1;
        assertFalse(new Scheduler().restoreCheckpoint(bytes, module, VmExecutionProfile.defaults(),
                VmCheckpointProfile.defaults()).isSuccess());
    }

    private static SchedulerProfile schedulerProfile() {
        return new SchedulerProfile(64, 64, 64, 1024, 1, 2, 1000, 1_048_576, Long.MAX_VALUE - 1);
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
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
