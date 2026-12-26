package dev.powerup.runtime.scheduler;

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
import dev.powerup.runtime.IteratorValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmExecutionSlice;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VmSliceStatus;
import dev.powerup.runtime.vm.VirtualMachine;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SchedulerTest {
    @Test
    void roundRobinDispatchesOneInstructionPerQuantum() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot first = scheduler.register(assignmentModule(1), vmProfile());
        TaskSnapshot second = scheduler.register(assignmentModule(2), vmProfile());

        SchedulerCycleResult firstCycle = scheduler.advanceCycle();
        assertTrue(firstCycle.instructionBudgetExhausted());
        assertEquals(1, scheduler.task(first.taskId()).instructionsExecuted());
        assertEquals(0, scheduler.task(second.taskId()).instructionsExecuted());
        scheduler.advanceCycle();
        assertEquals(1, scheduler.task(first.taskId()).instructionsExecuted());
        assertEquals(1, scheduler.task(second.taskId()).instructionsExecuted());
        scheduler.advanceCycle();
        assertEquals(2, scheduler.task(first.taskId()).instructionsExecuted());
        assertEquals(1, scheduler.task(second.taskId()).instructionsExecuted());

        while (!isTerminal(scheduler.task(first.taskId()).status())
                || !isTerminal(scheduler.task(second.taskId()).status())) {
            scheduler.advanceCycle();
        }
        assertEquals(1, intGlobal(scheduler.task(first.taskId()), "x"));
        assertEquals(2, intGlobal(scheduler.task(second.taskId()), "x"));
    }

    @Test
    void voluntaryYieldResumesAtTheNextInstruction() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot task = scheduler.register(yieldModule(), vmProfile());

        scheduler.advanceCycle();
        assertEquals(TaskStatus.READY, scheduler.task(task.taskId()).status());
        assertEquals(1, scheduler.task(task.taskId()).instructionsExecuted());
        assertTrue(scheduler.task(task.taskId()).result().isEmpty());
        scheduler.advanceCycle();
        assertEquals(2, scheduler.task(task.taskId()).instructionsExecuted());
        while (!isTerminal(scheduler.task(task.taskId()).status())) {
            scheduler.advanceCycle();
        }
        assertEquals(TaskStatus.COMPLETED, scheduler.task(task.taskId()).status());
        assertEquals(42, intGlobal(scheduler.task(task.taskId()), "x"));
    }

    @Test
    void waitingTasksDoNotRunBeforeTheirDeadline() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot waiting = scheduler.register(assignmentModule(1), vmProfile());
        TaskSnapshot ready = scheduler.register(assignmentModule(2), vmProfile());
        scheduler.waitFor(waiting.taskId(), 2);

        scheduler.advanceCycle();
        assertEquals(TaskStatus.WAITING, scheduler.task(waiting.taskId()).status());
        assertEquals(0, scheduler.task(waiting.taskId()).instructionsExecuted());
        assertEquals(1, scheduler.task(ready.taskId()).instructionsExecuted());
        scheduler.advanceCycle();
        assertEquals(TaskStatus.WAITING, scheduler.task(waiting.taskId()).status());
        assertEquals(0, scheduler.task(waiting.taskId()).instructionsExecuted());
        for (int index = 0; index < 4 && scheduler.task(waiting.taskId()).instructionsExecuted() == 0; index++) {
            scheduler.advanceCycle();
        }
        assertTrue(scheduler.task(waiting.taskId()).instructionsExecuted() > 0);
    }

    @Test
    void cancellationRunsFinallyAndSkipsOrdinaryContinuation() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot task = scheduler.register(compile("try:\n    x = 1\nfinally:\n    y = 2\nz = 3\n"), vmProfile());
        for (int index = 0; index < 30 && !scheduler.globalsSnapshot(task.taskId()).containsKey("x")
                && !isTerminal(scheduler.task(task.taskId()).status()); index++) {
            scheduler.advanceCycle();
        }
        assertTrue(scheduler.globalsSnapshot(task.taskId()).containsKey("x"));

        scheduler.cancel(task.taskId());
        for (int index = 0; index < 30 && !isTerminal(scheduler.task(task.taskId()).status()); index++) {
            scheduler.advanceCycle();
        }

        TaskSnapshot cancelled = scheduler.task(task.taskId());
        assertEquals(TaskStatus.CANCELLED, cancelled.status());
        assertEquals(2, intGlobal(cancelled, "y"));
        assertFalse(cancelled.result().orElseThrow().globals().containsKey("z"));
        assertTrue(cancelled.result().orElseThrow().diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("CANCELLED_ERROR")));
        assertEquals(cancelled, scheduler.cancel(task.taskId()));
    }

    @Test
    void nestedCancellationRunsBothFinallySuitesWithoutSuppressingCancellation() {
        PbcModule module = compile("def inner(it):\n    try:\n        next(it)\n    finally:\n        next(it)\n        raise ValueError(\"cleanup\")\n    next(it)\ndef run(it):\n    try:\n        inner(it)\n    finally:\n        next(it)\n");
        TrackingIterator iterator = new TrackingIterator();
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "run", List.of(iterator))
                .sessionOrThrow();
        boolean requested = false;
        for (int index = 0; index < 200 && !session.isTerminated(); index++) {
            if (!requested && iterator.count == 1) {
                session.requestCancellation();
                requested = true;
            }
            session.runSlice(1);
        }

        assertTrue(requested);
        assertTrue(session.isTerminated());
        assertEquals(dev.powerup.runtime.vm.VmExecutionStatus.CANCELLED,
                session.result().orElseThrow().status());
        assertEquals(3, iterator.count);
    }

    @Test
    void cancellationCannotBeSuppressedByReturnInFinally() {
        PbcModule module = compile("def inner(it):\n    try:\n        next(it)\n    finally:\n        next(it)\n        return 99\n    next(it)\ndef run(it):\n    try:\n        inner(it)\n    finally:\n        next(it)\n");
        TrackingIterator iterator = new TrackingIterator();
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "run", List.of(iterator))
                .sessionOrThrow();
        boolean requested = false;
        for (int index = 0; index < 200 && !session.isTerminated(); index++) {
            if (!requested && iterator.count == 1) {
                session.requestCancellation();
                requested = true;
            }
            session.runSlice(1);
        }

        assertTrue(requested);
        assertEquals(dev.powerup.runtime.vm.VmExecutionStatus.CANCELLED,
                session.result().orElseThrow().status());
        assertEquals(3, iterator.count);
    }

    @Test
    void slicesPreserveNestedCallsClosuresAndActiveIterators() {
        PbcModule module = compile("def outer():\n    x = 2\n    def inner():\n        return x\n    total = 0\n    for i in range(4):\n        total = total + i\n    return inner() + total\n");
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "outer", List.of())
                .sessionOrThrow();
        int slices = 0;
        while (!session.isTerminated() && slices++ < 1_000) {
            session.runSlice(1);
        }

        assertTrue(session.isTerminated());
        VmExecutionResult result = lastResult(session);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(8, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(slices > 1);
    }

    @Test
    void slicesPreservePendingReturnThroughFinally() {
        PbcModule module = compile("def f(it):\n    try:\n        return 5\n    finally:\n        next(it)\n");
        TrackingIterator iterator = new TrackingIterator();
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "f", List.of(iterator))
                .sessionOrThrow();
        int slices = 0;
        while (!session.isTerminated() && slices++ < 1_000) {
            session.runSlice(1);
        }

        assertTrue(session.isTerminated());
        VmExecutionResult result = lastResult(session);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(5, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertEquals(1, iterator.count);
    }

    @Test
    void slicesPreservePendingExceptionThroughFinallyAndCallerHandler() {
        PbcModule module = compile("def f(it):\n    try:\n        raise ValueError(\"pending\")\n    finally:\n        next(it)\ndef run(it):\n    try:\n        f(it)\n    except ValueError:\n        return 7\n");
        TrackingIterator iterator = new TrackingIterator();
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "run", List.of(iterator))
                .sessionOrThrow();
        int slices = 0;
        while (!session.isTerminated() && slices++ < 1_000) {
            session.runSlice(1);
        }

        assertTrue(session.isTerminated());
        VmExecutionResult result = lastResult(session);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertEquals(1, iterator.count);
        assertTrue(slices > 1);
    }

    @Test
    void voluntaryYieldInsideFinallyPreservesPendingException() {
        PbcModule module = yieldInsideFinally(compile("def f():\n    try:\n        raise ValueError(\"pending\")\n    finally:\n        pass\ndef run():\n    try:\n        f()\n    except ValueError:\n        return 7\n"));
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "run", List.of())
                .sessionOrThrow();
        int slices = 0;
        while (!session.isTerminated() && slices++ < 1_000) {
            session.runSlice(1);
        }

        assertTrue(session.isTerminated());
        VmExecutionResult result = lastResult(session);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(slices > 1);
    }

    @Test
    void voluntaryYieldInsideFinallyPreservesPendingReturn() {
        PbcModule module = yieldInsideFinally(compile("def f():\n    try:\n        return 5\n    finally:\n        pass\n"));
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        VmExecutionSession session = VirtualMachine.createSession(module, vmProfile(), "f", List.of())
                .sessionOrThrow();
        int slices = 0;
        while (!session.isTerminated() && slices++ < 1_000) {
            session.runSlice(1);
        }

        assertTrue(session.isTerminated());
        VmExecutionResult result = lastResult(session);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(5, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(slices > 1);
    }

    @Test
    void runtimeFailureAndInvalidModuleProduceFailedTasks() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot failure = scheduler.register(compile("x = 1 / 0\n"), vmProfile());
        for (int index = 0; index < 100 && !isTerminal(scheduler.task(failure.taskId()).status()); index++) {
            scheduler.advanceCycle();
        }
        assertEquals(TaskStatus.FAILED, scheduler.task(failure.taskId()).status());
        assertTrue(scheduler.task(failure.taskId()).diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("ZERO_DIVISION_ERROR")));

        PbcModule invalid = module(new byte[] {0, (byte) 0x91}, 0, 0, List.of(), List.of(), List.of(), List.of(),
                List.of(globalFunction(2)));
        TaskSnapshot invalidTask = scheduler.register(invalid, vmProfile());
        assertEquals(TaskStatus.FAILED, invalidTask.status());
        assertEquals(0, invalidTask.instructionsExecuted());
        assertFalse(invalidTask.diagnostics().isEmpty());
    }

    @Test
    void schedulerInstructionAndWorkBudgetsAreBounded() {
        SchedulerProfile limited = new SchedulerProfile(4, 4, 4, 16, 10, 2, 3, 1_000, 100);
        Scheduler scheduler = new Scheduler(limited);
        TaskSnapshot first = scheduler.register(assignmentModule(1), vmProfile());
        TaskSnapshot second = scheduler.register(assignmentModule(2), vmProfile());

        SchedulerCycleResult cycle = scheduler.advanceCycle();
        assertEquals(1, cycle.instructionsExecuted());
        assertEquals(3, cycle.schedulerWork());
        assertTrue(cycle.workBudgetExhausted());
        assertEquals(1, scheduler.task(first.taskId()).instructionsExecuted());
        assertEquals(0, scheduler.task(second.taskId()).instructionsExecuted());
        scheduler.advanceCycle();
        assertEquals(1, scheduler.task(second.taskId()).instructionsExecuted());
    }

    @Test
    void waitingWakeupOrderIsDeterministic() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot first = scheduler.register(assignmentModule(1), vmProfile());
        TaskSnapshot second = scheduler.register(assignmentModule(2), vmProfile());
        TaskSnapshot third = scheduler.register(assignmentModule(3), vmProfile());
        scheduler.waitFor(first.taskId(), 2);
        scheduler.waitFor(second.taskId(), 1);
        scheduler.waitFor(third.taskId(), 2);
        List<Long> startOrder = new ArrayList<>();
        long[] previous = new long[3];
        for (int cycle = 0; cycle < 12 && startOrder.size() < 3; cycle++) {
            scheduler.advanceCycle();
            TaskSnapshot[] snapshots = {scheduler.task(first.taskId()), scheduler.task(second.taskId()),
                    scheduler.task(third.taskId())};
            for (int index = 0; index < snapshots.length; index++) {
                if (previous[index] == 0 && snapshots[index].instructionsExecuted() > 0) {
                    startOrder.add(snapshots[index].taskId());
                }
                previous[index] = snapshots[index].instructionsExecuted();
            }
        }
        assertEquals(List.of(second.taskId(), first.taskId(), third.taskId()), startOrder);
    }

    @Test
    void admissionLimitsAndTerminalRecordRemovalAreEnforced() {
        SchedulerProfile limited = new SchedulerProfile(1, 1, 1, 1, 1, 100, 1_000, 128, 100);
        Scheduler scheduler = new Scheduler(limited);
        TaskSnapshot first = scheduler.register(assignmentModule(1), vmProfile());
        assertThrows(IllegalStateException.class, () -> scheduler.register(assignmentModule(2), vmProfile()));
        for (int index = 0; index < 3; index++) {
            scheduler.advanceCycle();
        }
        assertEquals(TaskStatus.COMPLETED, scheduler.task(first.taskId()).status());
        assertThrows(IllegalStateException.class, () -> scheduler.register(assignmentModule(2), vmProfile()));
        scheduler.removeTask(first.taskId());
        TaskSnapshot second = scheduler.register(assignmentModule(2), vmProfile());
        assertTrue(second.taskId() > first.taskId());
        assertEquals(128, scheduler.statistics().schedulerUsedBytes());
    }

    @Test
    void waitingCancellationIsIdempotentAndSkipsOrdinaryInstructions() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot task = scheduler.register(assignmentModule(1), vmProfile());
        scheduler.waitFor(task.taskId(), 5);
        TaskSnapshot requested = scheduler.cancel(task.taskId());
        assertTrue(requested.cancellationRequested());
        for (int index = 0; index < 10 && !isTerminal(scheduler.task(task.taskId()).status()); index++) {
            scheduler.advanceCycle();
        }
        TaskSnapshot cancelled = scheduler.task(task.taskId());
        assertEquals(TaskStatus.CANCELLED, cancelled.status());
        assertEquals(0, cancelled.instructionsExecuted());
        assertEquals(cancelled, scheduler.cancel(task.taskId()));
    }

    @Test
    void sessionRejectsInvalidSlicesAndTerminatedReuse() {
        VmExecutionSession active = session(assignmentModule(1));
        assertThrows(IllegalArgumentException.class, () -> active.runSlice(-1));
        assertThrows(IllegalStateException.class, active::release);
        while (!active.isTerminated()) {
            active.runSlice(1);
        }
        assertThrows(IllegalStateException.class, () -> active.runSlice(1));
        active.release();
        active.release();
    }

    @Test
    void garbageCollectionPreservesIsolatedReadyAndWaitingTasks() {
        Scheduler scheduler = new Scheduler(new SchedulerProfile(4, 4, 4, 16, 1, 1, 100_000,
                1_000_000, 10_000));
        TaskSnapshot first = scheduler.register(gcModule(1), gcVmProfile(), "f", List.of());
        TaskSnapshot second = scheduler.register(gcModule(2), gcVmProfile(), "f", List.of());
        for (int index = 0; index < 5; index++) {
            scheduler.advanceCycle();
        }
        scheduler.waitFor(second.taskId(), 2);
        scheduler.collectGarbage();
        for (int index = 0; index < 5_000
                && (!isTerminal(scheduler.task(first.taskId()).status())
                || !isTerminal(scheduler.task(second.taskId()).status())); index++) {
            scheduler.advanceCycle();
            if (index % 17 == 0) {
                scheduler.collectGarbage();
            }
        }
        assertEquals(TaskStatus.COMPLETED, scheduler.task(first.taskId()).status());
        assertEquals(TaskStatus.COMPLETED, scheduler.task(second.taskId()).status());
        assertEquals(241, intValue(scheduler.task(first.taskId())));
        assertEquals(242, intValue(scheduler.task(second.taskId())));
        assertEquals(0, scheduler.statistics().activeTasks());
        scheduler.removeTask(first.taskId());
        scheduler.removeTask(second.taskId());
        assertEquals(0, scheduler.statistics().schedulerUsedBytes());
    }

    @Test
    void schedulerRejectsInvalidProfilesAndOverflowingDeadlines() {
        assertThrows(IllegalArgumentException.class, () -> new SchedulerProfile(0, 1, 1, 1, 1,
                1, 1, 1, 1));
        SchedulerProfile limited = new SchedulerProfile(2, 2, 2, 4, 1, 1, 100, 1_000, 10);
        Scheduler scheduler = new Scheduler(limited);
        TaskSnapshot task = scheduler.register(assignmentModule(1), vmProfile());
        assertThrows(IllegalArgumentException.class, () -> scheduler.waitFor(task.taskId(), Long.MAX_VALUE));
        scheduler.advanceCycle();
        assertThrows(IllegalArgumentException.class, () -> scheduler.waitFor(task.taskId(), Long.MAX_VALUE));
        scheduler.waitUntil(task.taskId(), 10);
        for (int index = 0; index < 9; index++) {
            scheduler.advanceCycle();
        }
        assertThrows(IllegalStateException.class, scheduler::advanceCycle);
    }

    @Test
    void waitingLimitReleasesCapacityAfterCancellation() {
        Scheduler scheduler = new Scheduler(new SchedulerProfile(4, 4, 1, 4, 1, 100, 100, 1_000, 1_000));
        TaskSnapshot first = scheduler.register(assignmentModule(1), vmProfile());
        TaskSnapshot second = scheduler.register(compile("while True:\n    pass\n"), vmProfile());
        scheduler.waitFor(first.taskId(), 2);
        assertThrows(IllegalStateException.class, () -> scheduler.waitFor(second.taskId(), 2));

        scheduler.cancel(first.taskId());
        for (int index = 0; index < 10 && !isTerminal(scheduler.task(first.taskId()).status()); index++) {
            scheduler.advanceCycle();
        }
        assertEquals(TaskStatus.CANCELLED, scheduler.task(first.taskId()).status());
        scheduler.waitFor(second.taskId(), 2);
        assertEquals(TaskStatus.WAITING, scheduler.task(second.taskId()).status());
    }

    @Test
    void invalidWaitAndTerminalRemovalAreRejected() {
        Scheduler scheduler = new Scheduler(profile(1));
        TaskSnapshot task = scheduler.register(assignmentModule(1), vmProfile());
        assertThrows(IllegalArgumentException.class, () -> scheduler.waitFor(task.taskId(), -1));
        assertThrows(IllegalArgumentException.class, () -> scheduler.waitUntil(task.taskId(), -1));
        scheduler.advanceCycle();
        scheduler.advanceCycle();
        scheduler.advanceCycle();
        assertEquals(TaskStatus.COMPLETED, scheduler.task(task.taskId()).status());
        assertThrows(IllegalStateException.class, () -> scheduler.waitUntil(task.taskId(), 10));
        scheduler.removeTask(task.taskId());
        assertThrows(IllegalArgumentException.class, () -> scheduler.task(task.taskId()));
    }

    private static SchedulerProfile profile(int quantum) {
        return new SchedulerProfile(8, 8, 8, 32, quantum, 1, 10_000, 1_000_000, 1_000);
    }

    private static VmExecutionProfile vmProfile() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                1_000_000, 10_000, 64);
    }

    private static VmExecutionSession session(PbcModule module) {
        VmSessionCreationResult created = VirtualMachine.createSession(module, vmProfile());
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    private static VmExecutionResult lastResult(VmExecutionSession session) {
        return session.result().orElseThrow();
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }

    private static long intGlobal(TaskSnapshot task, String name) {
        return intGlobal(task.result().orElseThrow(), name);
    }

    private static long intGlobal(VmExecutionResult result, String name) {
        return assertInstanceOf(IntValue.class, result.globals().get(name)).value();
    }

    private static long intGlobal(java.util.Map<String, dev.powerup.runtime.Value> globals, String name) {
        dev.powerup.runtime.Value value = globals.get(name);
        if (value == null) {
            return -1;
        }
        return assertInstanceOf(IntValue.class, value).value();
    }

    private static long intValue(TaskSnapshot task) {
        return assertInstanceOf(IntValue.class, task.result().orElseThrow().valueOrThrow()).value();
    }

    private static VmExecutionProfile gcVmProfile() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                4_096, 1_000, 64);
    }

    private static PbcModule gcModule(int offset) {
        return compile("offset = " + offset + "\ndef f():\n    total = 0\n    i = 0\n    while i < 40:\n        total = total + len(\"abcdef\")\n        i = i + 1\n    return offset + total\n");
    }

    private static PbcModule assignmentModule(long value) {
        byte[] code = instructions(instruction(0x01, 0), instruction(0x16, 0), instruction(0x91));
        return module(code, 1, 0, List.of(PbcModule.Constant.integer(value)), List.of(PbcModule.Text.of("x")),
                List.of(), List.of(), List.of(globalFunction(code.length)));
    }

    private static PbcModule yieldModule() {
        byte[] code = instructions(instruction(0x90), instruction(0x01, 0), instruction(0x16, 0), instruction(0x91));
        return module(code, 1, 8, List.of(PbcModule.Constant.integer(42)), List.of(PbcModule.Text.of("x")),
                List.of(), List.of(), List.of(globalFunction(code.length, 8)));
    }

    private static PbcModule.Function globalFunction(int codeLength) {
        return globalFunction(codeLength, 0);
    }

    private static PbcModule.Function globalFunction(int codeLength, long resourceFlags) {
        return new PbcModule.Function(1, 0xFFFF, 0, 0, 0xFFFFFFFFL, 0, codeLength, 0, 0, 0, 1, 0, 1, 0,
                resourceFlags, 0xFFFFFFFFL, 0, 0, List.of(), List.of(), List.of(),
                List.of(new PbcModule.GlobalSlot(0, 1)), List.of());
    }

    private static PbcModule module(byte[] code, long maxStack, long featureFlags,
                                    List<PbcModule.Constant> constants, List<PbcModule.Text> names,
                                    List<PbcModule.ModuleRequirement> requirements,
                                    List<PbcModule.ExceptionRecord> exceptions, List<PbcModule.Function> functions) {
        int sectionCount = 6;
        long headerSize = 32L + 20L * sectionCount;
        long[] lengths = {constantPayloadSize(constants), namePayloadSize(names), functionPayloadSize(functions),
                requirementPayloadSize(requirements), exceptions.size() * 28L, code.length};
        long fileSize = headerSize + 8;
        for (long length : lengths) {
            fileSize += length;
        }
        List<PbcModule.Section> sections = new ArrayList<>();
        long[] counts = {constants.size(), names.size(), functions.size(), requirements.size(), exceptions.size(), 0};
        long payloadOffset = headerSize;
        for (int index = 0; index < sectionCount; index++) {
            long count = index == 5 ? instructionCount(code) : counts[index];
            sections.add(new PbcModule.Section(index + 1, 1, payloadOffset, lengths[index], count, 0));
            payloadOffset += lengths[index];
        }
        PbcModule.Header header = new PbcModule.Header(0x0100, 0x0100, 0x0100, 0, featureFlags,
                headerSize, sectionCount, 20, 0, 0);
        return new PbcModule(header, fileSize, sections, constants, names, functions, requirements, exceptions, code,
                instructionCount(code));
    }

    private static long constantPayloadSize(List<PbcModule.Constant> constants) {
        long size = 0;
        for (PbcModule.Constant constant : constants) {
            size += switch (constant.kind()) {
                case 0 -> 1;
                case 1 -> 2;
                case 2, 3 -> 9;
                case 4 -> 5 + constant.stringValue().utf8().length;
                default -> 1;
            };
        }
        return size;
    }

    private static long namePayloadSize(List<PbcModule.Text> names) {
        long size = 0;
        for (PbcModule.Text name : names) {
            size += 4 + name.utf8().length;
        }
        return size;
    }

    private static long functionPayloadSize(List<PbcModule.Function> functions) {
        long size = 0;
        for (PbcModule.Function function : functions) {
            size += 60 + function.localCount() * 6 + function.cellCount() * 4 + function.freeCount() * 8;
            if (function.flags() == 1) {
                size += function.globalCount() * 6 + function.builtinCount() * 6;
            }
        }
        return size;
    }

    private static long requirementPayloadSize(List<PbcModule.ModuleRequirement> requirements) {
        long size = 0;
        for (PbcModule.ModuleRequirement requirement : requirements) {
            size += 16 + requirement.capabilityCount() * 4L;
        }
        return size;
    }

    private static int instructionCount(byte[] code) {
        int count = 0;
        int offset = 0;
        while (offset < code.length) {
            int opcode = code[offset] & 0xFF;
            offset += 1 + (opcode == 0x01 ? 4 : opcode == 0x16 ? 2 : 0);
            count++;
        }
        return offset == code.length ? count : -1;
    }

    private static byte[] instructions(byte[]... instructions) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] instruction : instructions) {
            output.writeBytes(instruction);
        }
        return output.toByteArray();
    }

    private static byte[] instruction(int opcode) {
        return instruction(opcode, 0);
    }

    private static byte[] instruction(int opcode, long operand) {
        int bytes = opcode == 0x01 ? 4 : opcode == 0x16 ? 2 : 0;
        byte[] result = new byte[1 + bytes];
        result[0] = (byte) opcode;
        for (int index = bytes - 1; index >= 0; index--) {
            result[index + 1] = (byte) (operand >>> (index * 8));
        }
        return result;
    }

    private static PbcModule yieldInsideFinally(PbcModule module) {
        PbcModule.ExceptionRecord record = module.exceptionRecords().stream()
                .filter(candidate -> candidate.kind() == 1)
                .findFirst()
                .orElseThrow();
        byte[] code = module.instructionStream();
        int handler = Math.toIntExact(record.handlerOffset());
        assertEquals(PbcOpcode.LOAD_NONE.id(), code[handler] & 0xFF);
        assertEquals(PbcOpcode.NOT.id(), code[handler + 1] & 0xFF);
        assertEquals(PbcOpcode.JUMP_IF_FALSE.id(), code[handler + 2] & 0xFF);
        byte[] replacement = {(byte) PbcOpcode.YIELD.id(), (byte) PbcOpcode.LOAD_NONE.id(),
                (byte) PbcOpcode.POP.id(), (byte) PbcOpcode.LOAD_NONE.id(), (byte) PbcOpcode.POP.id(),
                (byte) PbcOpcode.LOAD_NONE.id(), (byte) PbcOpcode.POP.id()};
        System.arraycopy(replacement, 0, code, handler, replacement.length);
        long instructionCount = module.instructionCount() + replacement.length - 3;
        PbcModule.Header header = module.header();
        PbcModule.Header updatedHeader = new PbcModule.Header(header.formatVersion(), header.languageVersion(),
                header.compilerVersion(), header.reserved16(), header.featureFlags() | 8, header.headerSize(),
                header.sectionCount(), header.directoryEntrySize(), header.reserved32a(), header.reserved32b());
        List<PbcModule.Section> sections = new ArrayList<>();
        for (PbcModule.Section section : module.sections()) {
            sections.add(section.id() == 6
                    ? new PbcModule.Section(section.id(), section.flags(), section.offset(), section.length(),
                            instructionCount, section.crc32())
                    : section);
        }
        List<PbcModule.Function> functions = new ArrayList<>();
        for (int index = 0; index < module.functions().size(); index++) {
            PbcModule.Function function = module.functions().get(index);
            if (index != record.functionId()) {
                functions.add(function);
                continue;
            }
            functions.add(new PbcModule.Function(function.flags(), function.parentFunctionId(),
                    function.parameterCount(), function.reserved(), function.nameIndex(), function.codeOffset(),
                    function.codeLength(), function.localCount(), function.cellCount(), function.freeCount(),
                    function.globalCount(), function.builtinCount(), function.maxStack(), function.recursionLimit(),
                    function.resourceFlags() | 8, function.exceptionStart(), function.exceptionCount(),
                    function.reserved2(), function.localSlots(), function.cellSlots(), function.freeVariables(),
                    function.globalSlots(), function.builtinSlots()));
        }
        return new PbcModule(updatedHeader, module.fileSize(), sections, module.constants(), module.names(), functions,
                module.moduleRequirements(), module.exceptionRecords(), code, instructionCount);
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

    private static final class TrackingIterator implements IteratorValue {
        private static final ObjectIdentity IDENTITY = new ObjectIdentity(ValueKind.ITERATOR, 999_999, null);
        private int count;

        @Override
        public Value next() {
            count++;
            return NoneValue.INSTANCE;
        }

        @Override
        public boolean hasNext() {
            return true;
        }

        @Override
        public ObjectIdentity identity() {
            return IDENTITY;
        }
    }
}
