package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import java.util.List;
import org.junit.jupiter.api.Test;

class AsyncRuntimeTest {
    private static SourceCompilationResult compile(String source) {
        return SourceCompiler.compile(source, "async-test", VmExecutionProfile.defaults());
    }

    private static VmExecutionResult execute(String source) {
        SourceCompilationResult compiled = compile(source);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        return VirtualMachine.execute(compiled.module());
    }

    private static long intGlobal(VmExecutionResult result, String name) {
        return ((IntValue) result.globals().get(name)).value();
    }

    @Test
    void spawnAndAwaitReturnTaskResult() {
        VmExecutionResult result = execute("async def worker():\n"
                + "    return 42\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void nestedTasksAwaitMultipleResults() {
        VmExecutionResult result = execute("async def worker(value):\n"
                + "    return value\n"
                + "async def main():\n"
                + "    first = spawn(worker(20))\n"
                + "    second = spawn(worker(22))\n"
                + "    a = await first\n"
                + "    b = await second\n"
                + "    return a + b\n"
                + "task = spawn(main())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void awaitRejectsNonTask() {
        VmExecutionResult result = execute("async def main():\n"
                + "    return await 1\n"
                + "task = spawn(main())\n"
                + "result = await task\n");
        assertFalse(result.isSuccess());
    }

    @Test
    void awaitingLazyTaskSchedulesIt() {
        VmExecutionResult result = execute("async def worker():\n"
                + "    return 9\n"
                + "result = await worker()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(9, intGlobal(result, "result"));
    }

    @Test
    void failedTaskPropagatesToAwaitingGuestHandler() {
        VmExecutionResult result = execute("async def fail():\n"
                + "    raise ValueError(\"bad\")\n"
                + "async def main():\n"
                + "    try:\n"
                + "        task = spawn(fail())\n"
                + "        await task\n"
                + "    except ValueError:\n"
                + "        return 7\n"
                + "    return 0\n"
                + "task = spawn(main())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, intGlobal(result, "result"));
    }

    @Test
    void finallyRunsAfterAwaitSuspension() {
        VmExecutionResult result = execute("events = [0]\n"
                + "async def inner():\n"
                + "    return 3\n"
                + "async def worker():\n"
                + "    try:\n"
                + "        value = await spawn(inner())\n"
                + "        return value\n"
                + "    finally:\n"
                + "        events[0] = 1\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(3, intGlobal(result, "result"));
        assertEquals(1, ((IntValue) ((ListValue) result.globals().get("events")).get(0)).value());
    }

    @Test
    void dependencyCycleFailsInsteadOfHanging() {
        VmExecutionResult result = execute("async def a():\n"
                + "    return await b()\n"
                + "async def b():\n"
                + "    return await a()\n"
                + "task = spawn(a())\n"
                + "result = await task\n");
        assertFalse(result.isSuccess());
    }

    @Test
    void awaitInsideSynchronousFunctionIsRejected() {
        SourceCompilationResult compiled = compile("def f():\n"
                + "    return await foo()\n");
        assertFalse(compiled.success());
        assertTrue(compiled.diagnostics().stream().anyMatch(d -> d.code().equals("AWAIT_OUTSIDE_ASYNC")));
    }

    @Test
    void asyncGeneratorCombinationIsRejected() {
        SourceCompilationResult compiled = compile("async def f():\n"
                + "    yield 1\n");
        assertFalse(compiled.success());
        assertTrue(compiled.diagnostics().stream().anyMatch(d -> d.code().equals("ASYNC_YIELD_UNSUPPORTED")));
    }

    @Test
    void multipleTasksCanAwaitSameResult() {
        VmExecutionResult result = execute("async def worker():\n"
                + "    return 11\n"
                + "async def reader():\n"
                + "    return await shared\n"
                + "shared = spawn(worker())\n"
                + "first = spawn(reader())\n"
                + "second = spawn(reader())\n"
                + "a = await first\n"
                + "b = await second\n"
                + "result = a + b\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(22, intGlobal(result, "result"));
    }

    @Test
    void asyncClosureRetainsCapturedValue() {
        VmExecutionResult result = execute("def outer():\n"
                + "    value = 8\n"
                + "    async def inner():\n"
                + "        return value\n"
                + "    return inner\n"
                + "task = spawn(outer()())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(8, intGlobal(result, "result"));
    }

    @Test
    void asyncFunctionCanCallSynchronousFunctions() {
        VmExecutionResult result = execute("def double(value):\n"
                + "    return value * 2\n"
                + "async def worker():\n"
                + "    return double(21)\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void cancellationOfCreatedTaskIsObservableAtAwait() {
        VmExecutionResult result = execute("async def worker():\n"
                + "    return 1\n"
                + "task = worker()\n"
                + "cancel(task)\n"
                + "result = await task\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("CANCELLED_ERROR")),
                result.diagnostics().toString());
    }

    @Test
    void cancellationRunsFinallyForSuspendedTask() {
        SourceCompilationResult compiled = compile("events = [0]\n"
                + "async def inner():\n"
                + "    i = 0\n"
                + "    while i < 1000:\n"
                + "        i = i + 1\n"
                + "    return 1\n"
                + "async def worker():\n"
                + "    try:\n"
                + "        await spawn(inner())\n"
                + "    finally:\n"
                + "        events[0] = 1\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(compiled.module(), VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmTask task = null;
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(1);
            if (session.globalsSnapshot().get("task") instanceof VmTask candidate
                    && candidate.state() == VmTask.State.SUSPENDED) {
                task = candidate;
                break;
            }
        }
        assertNotNull(task, "worker did not reach a suspended state");
        session.context().cancelTask(task);
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertFalse(result.isSuccess());
        assertEquals(1, ((IntValue) ((ListValue) result.globals().get("events")).get(0)).value());
        session.release();
    }

    @Test
    void cancellationDuringFinallyCanSuspendAndResume() {
        SourceCompilationResult compiled = compile("events = [0]\n"
                + "async def inner():\n"
                + "    i = 0\n"
                + "    while i < 1000:\n"
                + "        i = i + 1\n"
                + "    return 1\n"
                + "async def worker():\n"
                + "    try:\n"
                + "        await spawn(inner())\n"
                + "    finally:\n"
                + "        events[0] = 1\n"
                + "        await spawn(inner())\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(compiled.module(), VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmTask task = null;
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(1);
            if (session.globalsSnapshot().get("task") instanceof VmTask candidate
                    && candidate.state() == VmTask.State.SUSPENDED) {
                task = candidate;
                break;
            }
        }
        assertNotNull(task);
        session.cancelTask(task);
        for (int index = 0; index < 20_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertFalse(result.isSuccess());
        assertEquals(1, ((IntValue) ((ListValue) result.globals().get("events")).get(0)).value());
        session.release();
    }

    @Test
    void hostRequestedAsyncFunctionReturnsGuestResult() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    return 42\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionResult result = VirtualMachine.executeFunction(compiled.module(), "worker", List.of());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, result.valueOrThrow() instanceof IntValue value ? value.value() : -1);
    }

    @Test
    void cooperativeQuantumAllowsOtherTasksToFinish() {
        SourceCompilationResult compiled = compile("events = [0]\n"
                + "async def spin():\n"
                + "    while True:\n"
                + "        events[0] = events[0] + 1\n"
                + "async def finish():\n"
                + "    return 7\n"
                + "spinTask = spawn(spin())\n"
                + "finishTask = spawn(finish())\n"
                + "result = await finishTask\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(compiled.module(), VmExecutionProfile.defaults())
                .sessionOrThrow();
        boolean finished = false;
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(1);
            if (session.globalsSnapshot().get("result") instanceof IntValue value && value.value() == 7) {
                finished = true;
                break;
            }
        }
        assertTrue(finished, "finite task did not make progress");
        VmTask spin = (VmTask) session.globalsSnapshot().get("spinTask");
        session.context().cancelTask(spin);
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        assertTrue(session.isTerminated());
        session.release();
    }

    @Test
    void taskLimitRejectsSpawnExplosion() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    return 1\n"
                + "first = spawn(worker())\n"
                + "second = spawn(worker())\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionProfile profile = new VmExecutionProfile(dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(),
                100_000, 64, 256, 4_194_304, 1_000_000, 64, 1, 64, 65, 64, 100_000, 32);
        VmExecutionResult result = VirtualMachine.execute(compiled.module(), profile);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TASK_LIMIT_EXCEEDED")),
                result.diagnostics().toString());
    }

    @Test
    void suspendedStateSurvivesExplicitGarbageCollection() {
        SourceCompilationResult compiled = compile("async def inner():\n"
                + "    return 5\n"
                + "async def worker():\n"
                + "    value = await spawn(inner())\n"
                + "    return value + 1\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(compiled.module(), VmExecutionProfile.defaults())
                .sessionOrThrow();
        boolean suspended = false;
        for (int index = 0; index < 1_000 && !session.isTerminated(); index++) {
            session.runSlice(1);
            if (session.globalsSnapshot().get("task") instanceof VmTask task
                    && task.state() == VmTask.State.SUSPENDED) {
                suspended = true;
                session.collectGarbage();
                break;
            }
        }
        assertTrue(suspended);
        for (int index = 0; index < 1_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(6, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void completedTaskCanBeGarbageCollected() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    return 1\n"
                + "async def blocker():\n"
                + "    while True:\n"
                + "        pass\n"
                + "task = spawn(worker())\n"
                + "result = await task\n"
                + "task = None\n"
                + "block = spawn(blocker())\n"
                + "await block\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(compiled.module(), VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmTask completed = null;
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(1);
            if (session.globalsSnapshot().get("task") instanceof VmTask candidate && completed == null) {
                completed = candidate;
            }
            if (completed != null && !(session.globalsSnapshot().get("task") instanceof VmTask)
                    && session.globalsSnapshot().get("result") instanceof IntValue) {
                break;
            }
        }
        assertNotNull(completed);
        session.collectGarbage();
        assertFalse(session.context().heap().isManaged(completed), "completed task remained strongly rooted");
        session.cancelGuestTasks();
        for (int index = 0; index < 10_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        assertTrue(session.isTerminated());
        session.release();
    }

    @Test
    void perTaskInstructionBudgetFailsTaskCleanly() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    i = 0\n"
                + "    while i < 100:\n"
                + "        i = i + 1\n"
                + "    return i\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionProfile profile = new VmExecutionProfile(dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(),
                100_000, 64, 256, 4_194_304, 1_000_000, 64, 64, 64, 65, 64, 5, 32);
        VmExecutionResult result = VirtualMachine.execute(compiled.module(), profile);
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("RUNTIME_ERROR")),
                result.diagnostics().toString());
    }

    @Test
    void hostCancellationStopsGuestTasks() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    while True:\n"
                + "        pass\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(compiled.module(), VmExecutionProfile.defaults())
                .sessionOrThrow();
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            session.runSlice(10);
        }
        session.requestCancellation();
        for (int index = 0; index < 1_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        assertTrue(session.isTerminated());
        VmExecutionResult result = session.result().orElseThrow();
        assertEquals(VmExecutionStatus.CANCELLED, result.status());
        session.release();
    }

    @Test
    void repeatedAwaitsPreserveLoopFrames() {
        VmExecutionResult result = execute("async def inner(value):\n"
                + "    return value * 2\n"
                + "async def worker():\n"
                + "    total = 0\n"
                + "    for value in range(4):\n"
                + "        task = spawn(inner(value))\n"
                + "        total = total + await task\n"
                + "    return total\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(12, intGlobal(result, "result"));
    }

    @Test
    void hostSchedulerDrivesGuestAsyncTasks() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    return 42\n"
                + "task = spawn(worker())\n"
                + "result = await task\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        Scheduler scheduler = new Scheduler();
        TaskSnapshot host = scheduler.register(compiled.module(), VmExecutionProfile.defaults());
        for (int index = 0; index < 1_000
                && host.status() != TaskStatus.COMPLETED && host.status() != TaskStatus.FAILED
                && host.status() != TaskStatus.CANCELLED; index++) {
            scheduler.advanceCycle();
            host = scheduler.task(host.taskId());
        }
        assertEquals(TaskStatus.COMPLETED, host.status(), host.diagnostics().toString());
        assertEquals(42, intGlobal(host.result().orElseThrow(), "result"));
    }

    @Test
    void asyncPbcRoundTripPreservesMetadata() {
        SourceCompilationResult compiled = compile("async def worker():\n"
                + "    return 1\n"
                + "result = await worker()\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        PbcModule module = compiled.module();
        assertEquals(PbcModule.FORMAT_V2, module.header().formatVersion());
        assertTrue((module.functions().get(1).flags() & 2) != 0);
        var decoded = dev.powerup.runtime.pbc.PbcCodec.decode(compiled.pbc(),
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertEquals(module.functions().get(1).flags(), decoded.moduleOrThrow().functions().get(1).flags());
        assertTrue(PbcOpcode.byId(PbcOpcode.AWAIT.id(), PbcModule.FORMAT_V1) == null);
    }

    @Test
    void malformedAsyncYieldBytecodeIsRejected() {
        SourceCompilationResult compiled = compile("async def other():\n"
                + "    return 1\n"
                + "async def worker():\n"
                + "    return await other()\n");
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        PbcModule module = compiled.module();
        byte[] stream = module.instructionStream();
        int awaitOffset = -1;
        for (int index = 0; index < stream.length; index++) {
            if ((stream[index] & 0xFF) == PbcOpcode.AWAIT.id()) {
                awaitOffset = index;
                break;
            }
        }
        assertTrue(awaitOffset >= 0);
        stream[awaitOffset] = (byte) PbcOpcode.YIELD_VALUE.id();
        PbcModule malformed = new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(),
                module.names(), module.functions(), module.moduleRequirements(), module.exceptionRecords(), stream,
                module.instructionCount(), module.optionalSectionPayloads(), module.signatures(), module.callDescriptors(),
                module.classes(), module.members());
        assertFalse(PbcVerifier.verify(malformed).isValid());
    }
}
