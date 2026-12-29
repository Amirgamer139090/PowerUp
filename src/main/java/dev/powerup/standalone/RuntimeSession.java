package dev.powerup.standalone;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.vm.NativeRegistries;
import dev.powerup.runtime.vm.VmDiagnostic;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmExecutionSlice;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VmDebugger;
import dev.powerup.runtime.vm.VirtualMachine;
import dev.powerup.tooling.dap.DapAdapter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class RuntimeSession implements AutoCloseable {
    public enum State {
        CREATED,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED,
        CLOSED
    }

    private final StandaloneRuntime owner;
    private final long id;
    private final ProgramSource program;
    private final RuntimeConfiguration configuration;
    private final StandaloneModuleLoader moduleLoader;
    private final BoundedOutput.Budget outputBudget;
    private final BoundedOutput stdout;
    private final BoundedOutput stderr;
    private StandaloneDeviceBridge deviceBridge;
    private VmExecutionSession vmSession;
    private VmDebugger debugger;
    private RuntimeResult terminalResult;
    private State state = State.CREATED;
    private boolean closed;
    private boolean cancellationRequested;
    private boolean durationExceeded;
    private long startedNanos;
    private long executedInstructions;

    private RuntimeSession(StandaloneRuntime owner, long id, ProgramSource program, RuntimeConfiguration configuration,
                           StandaloneModuleLoader moduleLoader, BoundedOutput.Budget outputBudget,
                           BoundedOutput stdout, BoundedOutput stderr) {
        this.owner = owner;
        this.id = id;
        this.program = program;
        this.configuration = configuration;
        this.moduleLoader = moduleLoader;
        this.outputBudget = outputBudget;
        this.stdout = stdout;
        this.stderr = stderr;
    }

    static RuntimeSession create(StandaloneRuntime owner, long id, ProgramSource program,
                                 List<ProgramSource> additionalModules) {
        RuntimeConfiguration configuration = owner.configuration();
        BoundedOutput.Budget budget = new BoundedOutput.Budget(configuration.limits().maxOutputBytes());
        BoundedOutput stdout = new BoundedOutput(configuration.hostServices(), false, budget);
        BoundedOutput stderr = new BoundedOutput(configuration.hostServices(), true, budget);
        List<ProgramSource> initial = new java.util.ArrayList<>();
        initial.add(program);
        initial.addAll(additionalModules);
        StandaloneModuleLoader loader = new StandaloneModuleLoader(configuration.hostServices(), configuration.limits(),
                configuration.sourceMaps(), initial);
        RuntimeSession session = new RuntimeSession(owner, id, program, configuration, loader, budget, stdout, stderr);
        SourceCompilationResult compiled = ProgramCompiler.compile(program, configuration.limits(), configuration.sourceMaps());
        if (!compiled.success()) {
            session.terminalResult = compilationFailure(compiled);
            session.state = session.terminalResult.status() == VmExecutionStatus.CANCELLED ? State.CANCELLED : State.FAILED;
            return session;
        }
        try {
            session.deviceBridge = new StandaloneDeviceBridge(configuration.hostServices(), configuration.capabilities(),
                    configuration.limits(), program.moduleName(), stdout, stderr);
            VmSessionCreationResult created = VirtualMachine.createSession(compiled.module(), configuration.limits()
                            .toVmExecutionProfile(), null, null, session.deviceBridge, stdout, loader,
                    NativeRegistries.createDefault());
            if (!created.isSuccess()) {
                session.terminalResult = RuntimeResult.failure(statusForDiagnostics(created.diagnostics()), created.diagnostics());
                session.state = State.FAILED;
                session.deviceBridge.close();
                return session;
            }
            session.vmSession = created.sessionOrThrow();
            return session;
        } catch (RuntimeException error) {
            if (session.deviceBridge != null) {
                session.deviceBridge.close();
            }
            session.terminalResult = RuntimeResult.failure(VmExecutionStatus.INTERNAL_ERROR,
                    List.of(new VmDiagnostic("HOST_SESSION_CREATION_FAILED", "Standalone session could not be created", -1, -1)));
            session.state = State.FAILED;
            return session;
        }
    }

    public long id() {
        return id;
    }

    public ProgramSource program() {
        return program;
    }

    public State state() {
        return state;
    }

    public boolean isClosed() {
        return closed;
    }

    public boolean isTerminated() {
        return vmSession != null ? vmSession.isTerminated() : closed || terminalResult != null;
    }

    public RuntimeSession start() {
        ensureOpen();
        if (state != State.CREATED) {
            throw new IllegalStateException("Session has already started");
        }
        if (terminalResult != null) {
            throw new IllegalStateException("Session has no executable program");
        }
        state = State.RUNNING;
        startedNanos = System.nanoTime();
        return this;
    }

    public VmExecutionSlice advanceSlice(int maxInstructions) {
        ensureOpen();
        if (maxInstructions <= 0) {
            throw new IllegalArgumentException("maxInstructions must be positive");
        }
        if (state == State.CREATED) {
            start();
        }
        if (state != State.RUNNING || vmSession == null) {
            throw new IllegalStateException("Session is not running");
        }
        checkDuration();
        VmExecutionSlice slice = vmSession.runSlice(maxInstructions);
        executedInstructions = Math.addExact(executedInstructions, slice.instructionsExecuted());
        if (deviceBridge != null) {
            deviceBridge.advanceLogicalTime();
        }
        if (slice.isTerminal()) {
            VmExecutionResult result = slice.result().orElseGet(() -> vmSession.result().orElseThrow());
            terminalResult = convertResult(result);
            state = stateFor(terminalResult.status());
        } else {
            checkDuration();
        }
        return slice;
    }

    public boolean advanceCycle() {
        if (isTerminated()) {
            return true;
        }
        advanceSlice(configuration.limits().instructionsPerSlice());
        return isTerminated();
    }

    public RuntimeResult run() {
        ensureOpen();
        if (terminalResult != null) {
            return terminalResult;
        }
        if (state == State.CREATED) {
            start();
        }
        if (state != State.RUNNING || vmSession == null) {
            throw new IllegalStateException("Session is not running");
        }
        long cleanupSlices = 0;
        while (!vmSession.isTerminated()) {
            checkDuration();
            if (cancellationRequested || durationExceeded) {
                vmSession.requestCancellation();
            }
            advanceSlice(configuration.limits().instructionsPerSlice());
            if (!vmSession.isTerminated() && ++cleanupSlices > configuration.limits().maxInstructions()
                    / configuration.limits().instructionsPerSlice() + 16) {
                throw new IllegalStateException("Guest execution did not reach a cooperative boundary");
            }
        }
        if (terminalResult == null) {
            terminalResult = convertResult(vmSession.result().orElseThrow());
            state = stateFor(terminalResult.status());
        }
        return terminalResult;
    }

    public RuntimeResult execute() {
        return run();
    }

    public Optional<RuntimeResult> result() {
        synchronizeTerminal();
        return Optional.ofNullable(terminalResult);
    }

    public RuntimeResult resultOrThrow() {
        synchronizeTerminal();
        return Optional.ofNullable(terminalResult)
                .orElseThrow(() -> new IllegalStateException("Session has not terminated"));
    }

    public void requestCancellation() {
        ensureOpen();
        if (terminalResult != null) {
            return;
        }
        cancellationRequested = true;
        if (vmSession != null) {
            vmSession.requestCancellation();
        }
    }

    public void cancel() {
        requestCancellation();
    }

    public boolean cancellationRequested() {
        return cancellationRequested;
    }

    public VmDebugger attachDebugger() {
        ensureOpen();
        if (vmSession == null) {
            throw new IllegalStateException("Session has no VM execution session");
        }
        if (debugger == null || !debugger.isAttached()) {
            debugger = VmDebugger.attach(vmSession);
        }
        return debugger;
    }

    public Optional<VmDebugger> debugger() {
        return Optional.ofNullable(debugger);
    }

    public DapAdapter dapAdapter() {
        ensureOpen();
        return new DapAdapter(vmSession, attachDebugger(), program.moduleName());
    }

    public VmExecutionSession vmSession() {
        ensureOpen();
        return vmSession;
    }

    public Map<String, Value> globalsSnapshot() {
        ensureOpen();
        return vmSession == null ? Map.of() : vmSession.globalsSnapshot();
    }

    public long executedInstructions() {
        return executedInstructions;
    }

    public int openFileHandles() {
        return deviceBridge == null ? 0 : deviceBridge.openHandleCount();
    }

    public long outputBytes() {
        return outputBudget.writtenBytes();
    }

    public boolean outputLimitExceeded() {
        return outputBudget.limitExceeded();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        if (vmSession != null && vmSession.isTerminated()) {
            synchronizeTerminal();
        }
        if (debugger != null) {
            debugger.detach();
            debugger = null;
        }
        if (vmSession != null && !vmSession.isTerminated()) {
            vmSession.requestCancellation();
            long cleanupInstructions = 0;
            long maximum = configuration.limits().maxInstructions();
            while (!vmSession.isTerminated() && cleanupInstructions < maximum) {
                int slice = (int) Math.min(configuration.limits().instructionsPerSlice(), maximum - cleanupInstructions);
                VmExecutionSlice ignored = vmSession.runSlice(slice);
                cleanupInstructions = Math.addExact(cleanupInstructions, ignored.instructionsExecuted());
            }
            if (!vmSession.isTerminated()) {
                closed = true;
                state = State.FAILED;
                if (deviceBridge != null) {
                    deviceBridge.close();
                }
                throw new IllegalStateException("VM session did not terminate during cleanup");
            }
        }
        if (vmSession != null && vmSession.isTerminated()) {
            synchronizeTerminal();
        }
        if (vmSession != null) {
            vmSession.release();
            vmSession = null;
        }
        if (deviceBridge != null) {
            deviceBridge.close();
            deviceBridge = null;
        }
        moduleLoader.clearCache();
        closed = true;
        state = State.CLOSED;
        owner.sessionClosed(this);
    }

    private void checkDuration() {
        if (durationExceeded || startedNanos == 0) {
            return;
        }
        long elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000;
        if (elapsedMillis >= configuration.limits().maxExecutionMillis()) {
            durationExceeded = true;
            cancellationRequested = true;
            if (vmSession != null) {
                vmSession.requestCancellation();
            }
        }
    }

    private RuntimeResult convertResult(VmExecutionResult result) {
        RuntimeResult converted = RuntimeResult.fromVm(result);
        return outputBudget.limitExceeded() ? RuntimeResult.outputLimit(result) : converted;
    }

    private void synchronizeTerminal() {
        if (vmSession != null && vmSession.isTerminated() && terminalResult == null) {
            terminalResult = convertResult(vmSession.result().orElseThrow());
            state = stateFor(terminalResult.status());
        }
    }

    private static State stateFor(VmExecutionStatus status) {
        return switch (status) {
            case COMPLETED -> State.COMPLETED;
            case CANCELLED -> State.CANCELLED;
            default -> State.FAILED;
        };
    }

    private static RuntimeResult compilationFailure(SourceCompilationResult compiled) {
        List<VmDiagnostic> diagnostics = compiled.diagnostics().stream()
                .map(RuntimeSession::diagnostic).toList();
        VmExecutionStatus status = statusForDiagnostics(diagnostics);
        if (status == VmExecutionStatus.FAILED && compiled.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.stage() == SourceDiagnostic.Stage.VERIFIER)) {
            status = VmExecutionStatus.VERIFICATION_FAILED;
        }
        return RuntimeResult.failure(status, diagnostics);
    }

    private static VmExecutionStatus statusForDiagnostics(List<VmDiagnostic> diagnostics) {
        if (diagnostics.stream().anyMatch(diagnostic -> diagnostic.code().contains("MEMORY_LIMIT"))) {
            return VmExecutionStatus.MEMORY_LIMIT_EXCEEDED;
        }
        if (diagnostics.stream().anyMatch(diagnostic -> diagnostic.code().contains("INSTRUCTION_LIMIT"))) {
            return VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED;
        }
        return VmExecutionStatus.FAILED;
    }

    private static VmDiagnostic diagnostic(SourceDiagnostic diagnostic) {
        return new VmDiagnostic(diagnostic.code(), diagnostic.message(), -1, diagnostic.offset());
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Runtime session is closed");
        }
        owner.ensureOpen();
    }
}
