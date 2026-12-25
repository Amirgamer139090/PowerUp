package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.SourceMap;
import dev.powerup.runtime.pbc.SourceMapEntry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Host-authorized debugger for existing VM execution sessions.
 *
 * <p>The debugger drives the existing cooperative session slices ({@link VmExecutionSession#runSlice(int)});
 * it never creates a second interpreter, never starts Java threads, and never executes guest
 * expressions during inspection. Execution only advances inside the drive methods
 * ({@link #continueExecution()}, {@link #stepInto()}, {@link #stepOver()}, {@link #stepOut()}), so
 * pausing is deterministic and happens at VM instruction boundaries.</p>
 *
 * <p>Security model: this is a host-only API. Guest programs cannot obtain a debugger, alter
 * breakpoints, inspect other sessions, or reach host objects; all inspection returns read-only
 * snapshots bounded by {@link VmDebugLimits}. Breakpoints resolve against the requested root or
 * imported module source map and are reported as unsupported rather than silently ignored when
 * the requested module is ambiguous or has no usable source map. Imported modules are resolved
 * lazily as they are loaded, with module-view identity preventing collisions between identical
 * function ids, offsets, source ids, or line numbers. Stepping and breakpoint
 * control apply to the session's currently running task only; suspended tasks support read-only
 * frame inspection, and any operation that cannot be served safely is reported as an explicit
 * limitation.</p>
 */
public final class VmDebugger {
    private enum StepMode {
        NONE, INTO, OVER, OUT
    }

    private static final Set<VmExecutionSession> ATTACHED =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private final VmExecutionSession session;
    private final VmExecutionContext context;
    private final VmDebugLimits limits;
    private final Map<Long, VmBreakpoint> breakpoints = new LinkedHashMap<>();
    private boolean attached = true;
    private boolean pauseRequested;
    private StepMode stepMode = StepMode.NONE;
    private int stepDepth;
    private long nextBreakpointId = 1;
    private StopKey ignoredStopKey;
    private VmDebugLocation lastLocation;

    private record StopKey(VmModuleView module, int functionId, long offset) {
    }

    private VmDebugger(VmExecutionSession session, VmDebugLimits limits) {
        this.session = Objects.requireNonNull(session, "session");
        this.context = session.context();
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    public static VmDebugger attach(VmExecutionSession session) {
        return attach(session, VmDebugLimits.defaults());
    }

    public static synchronized VmDebugger attach(VmExecutionSession session, VmDebugLimits limits) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(limits, "limits");
        if (ATTACHED.size() >= limits.maxDebuggerSessions()) {
            throw new IllegalStateException("Debugger session limit reached");
        }
        if (!ATTACHED.add(session)) {
            throw new IllegalStateException("Session already has an attached debugger");
        }
        VmDebugger debugger = new VmDebugger(session, limits);
        session.debugger(debugger);
        return debugger;
    }

    /** Detaches this debugger. The session itself is unaffected and keeps running. */
    public synchronized void detach() {
        if (!attached) {
            return;
        }
        attached = false;
        breakpoints.clear();
        ignoredStopKey = null;
        synchronized (VmDebugger.class) {
            ATTACHED.remove(session);
        }
    }

    public boolean isAttached() {
        return attached;
    }

    /** Requests a cooperative pause at the next VM instruction boundary. */
    public void pause() {
        ensureAttached();
        pauseRequested = true;
    }

    /** Continues execution until a breakpoint, a requested pause, a yield, or termination. */
    public VmDebugStop continueExecution() {
        return drive(StepMode.NONE);
    }

    /** Alias for {@link #continueExecution()}. */
    public VmDebugStop resume() {
        return continueExecution();
    }

    /** Executes one instruction and stops at the next instruction boundary. */
    public VmDebugStop stepInto() {
        return drive(StepMode.INTO);
    }

    /** Executes until the current frame depth is reached again (calls run without stopping). */
    public VmDebugStop stepOver() {
        return drive(StepMode.OVER);
    }

    /** Executes until the current function returns. */
    public VmDebugStop stepOut() {
        return drive(StepMode.OUT);
    }

    /**
     * Adds a breakpoint resolved by module and line. The returned breakpoint may be unresolved;
     * inspect {@link VmBreakpoint#resolutionSupported()} and
     * {@link VmBreakpoint#resolvedInstructionCount()} for the exact outcome.
     */
    public VmBreakpoint addBreakpoint(String moduleName, int line) {
        ensureAttached();
        Objects.requireNonNull(moduleName, "moduleName");
        if (line < 1) {
            throw new IllegalArgumentException("line must be positive");
        }
        if (breakpoints.size() >= limits.maxBreakpoints()) {
            throw new IllegalStateException("Breakpoint limit reached");
        }
        VmBreakpoint breakpoint = new VmBreakpoint(nextBreakpointId++, moduleName, line);
        breakpoints.put(breakpoint.id(), breakpoint);
        refreshBreakpoints();
        return breakpoint;
    }

    public boolean removeBreakpoint(long id) {
        ensureAttached();
        return breakpoints.remove(id) != null;
    }

    public List<VmBreakpoint> breakpoints() {
        ensureAttached();
        refreshBreakpoints();
        return List.copyOf(breakpoints.values());
    }

    /** Location of the next instruction to execute, or the last known location when idle. */
    public VmDebugLocation currentLocation() {
        ensureAttached();
        VmFrame frame = context.debugNextFrame();
        if (frame != null) {
            VmInstruction instruction = nextInstruction(frame);
            if (instruction != null) {
                return location(frame, instruction.offset());
            }
            if (frame.ip() > 0) {
                return location(frame, context.sourceOffset(frame));
            }
        }
        return lastLocation;
    }

    /** Read-only call-stack snapshot, innermost frame first, bounded by the frame limit. */
    public List<VmFrameInfo> callStack() {
        ensureAttached();
        List<VmFrame> frames = context.debugCallStack();
        List<VmFrameInfo> result = new ArrayList<>();
        for (int depth = 0; depth < frames.size() && depth < limits.maxInspectedFrames(); depth++) {
            result.add(frameInfo(frames.get(depth), depth));
        }
        return List.copyOf(result);
    }

    /** Read-only local variable snapshot for a frame depth (0 = innermost), bounded by the limit. */
    public Map<String, Value> locals(int frameDepth) {
        ensureAttached();
        List<VmFrame> frames = context.debugCallStack();
        if (frameDepth < 0 || frameDepth >= frames.size()) {
            throw new IndexOutOfBoundsException("frame depth out of range: " + frameDepth);
        }
        VmFrame frame = frames.get(frameDepth);
        int count = Math.min(frame.localCount(), limits.maxInspectedVariables());
        List<dev.powerup.runtime.pbc.PbcModule.LocalSlot> slots =
                frame.function().metadata().localSlots();
        Map<String, Value> result = new LinkedHashMap<>();
        for (int slot = 0; slot < count; slot++) {
            if (!frame.localInitialized(slot)) {
                continue;
            }
            String name = slot < slots.size() ? frame.moduleView().name(slots.get(slot).nameIndex())
                    : "slot" + slot;
            result.put(name, frame.local(slot));
        }
        return VmDebugSnapshot.snapshotMap(result, limits.maxInspectedVariables());
    }

    /** Read-only global snapshot, bounded by the variable limit. */
    public Map<String, Value> globals() {
        ensureAttached();
        Map<String, Value> snapshot = session.globalsSnapshot();
        Map<String, Value> result = new LinkedHashMap<>();
        for (Map.Entry<String, Value> entry : snapshot.entrySet()) {
            if (result.size() >= limits.maxInspectedVariables()) {
                break;
            }
            result.put(entry.getKey(), entry.getValue());
        }
        return VmDebugSnapshot.snapshotMap(result, limits.maxInspectedVariables());
    }

    /** Bounded read-only operand-stack snapshot (bottom to top) for a frame depth. */
    public List<Value> operandStack(int frameDepth, int maxSlots) {
        ensureAttached();
        if (maxSlots < 1) {
            throw new IllegalArgumentException("maxSlots must be positive");
        }
        List<VmFrame> frames = context.debugCallStack();
        if (frameDepth < 0 || frameDepth >= frames.size()) {
            throw new IndexOutOfBoundsException("frame depth out of range: " + frameDepth);
        }
        List<Value> values = frames.get(frameDepth).stack().values();
        int count = Math.min(Math.min(maxSlots, values.size()), limits.maxOperandStackSlots());
        return VmDebugSnapshot.snapshotList(values.subList(values.size() - count, values.size()));
    }

    /**
     * Read-only task snapshot for scheduler-aware debugging. Suspended tasks expose their retained
     * frame stacks; tasks without retained frames report {@code framesAvailable == false}.
     */
    public List<VmTaskInfo> tasks() {
        ensureAttached();
        List<VmTask> tasks = context.debugTasks();
        List<VmTaskInfo> result = new ArrayList<>();
        for (VmTask task : tasks) {
            if (result.size() >= limits.maxInspectedTasks()) {
                break;
            }
            List<VmFrame> frames = new ArrayList<>(task.frames());
            boolean framesAvailable = !frames.isEmpty();
            List<VmFrameInfo> frameInfos = new ArrayList<>();
            for (int depth = 0; depth < frames.size() && depth < limits.maxInspectedFrames(); depth++) {
                frameInfos.add(frameInfo(frames.get(depth), depth));
            }
            result.add(new VmTaskInfo(System.identityHashCode(task), task.state().name(), task.root(),
                    framesAvailable, List.copyOf(frameInfos)));
        }
        return List.copyOf(result);
    }

    private VmDebugStop drive(StepMode mode) {
        ensureAttached();
        if (mode != StepMode.NONE) {
            stepMode = mode;
            stepDepth = context.debugCallStack().size();
        } else {
            stepMode = StepMode.NONE;
        }
        while (true) {
            refreshBreakpoints();
            if (session.isTerminated()) {
                return terminalStop(null);
            }
            VmFrame nextFrame = context.debugNextFrame();
            if (nextFrame != null && stepMode == StepMode.NONE) {
                VmInstruction nextInstruction = nextInstruction(nextFrame);
                if (nextInstruction != null) {
                    if (pauseRequested) {
                        pauseRequested = false;
                        VmDebugLocation location = location(nextFrame, nextInstruction.offset());
                        lastLocation = location;
                        return new VmDebugStop(VmDebugStop.Reason.PAUSED, location, Optional.empty());
                    }
                    int functionId = nextFrame.function().id();
                    long offset = nextInstruction.offset();
                    if (isBreakpoint(nextFrame.moduleView(), functionId, offset)) {
                        StopKey key = new StopKey(nextFrame.moduleView(), functionId, offset);
                        if (key.equals(ignoredStopKey)) {
                            ignoredStopKey = null;
                        } else {
                            ignoredStopKey = key;
                            VmDebugLocation location = location(nextFrame, offset);
                            lastLocation = location;
                            return new VmDebugStop(VmDebugStop.Reason.BREAKPOINT, location,
                                    Optional.empty());
                        }
                    }
                }
            }
            VmExecutionSlice slice = session.runSlice(1);
            if (slice.isTerminal()) {
                return terminalStop(slice);
            }
            if (slice.status() == VmSliceStatus.YIELDED) {
                lastLocation = currentLocation();
                return new VmDebugStop(VmDebugStop.Reason.YIELDED, lastLocation, Optional.empty());
            }
            lastLocation = currentLocation();
            if (stepMode != StepMode.NONE) {
                int depth = context.debugCallStack().size();
                boolean stop = switch (stepMode) {
                    case INTO -> true;
                    case OVER -> depth <= stepDepth;
                    case OUT -> depth < stepDepth;
                    case NONE -> false;
                };
                if (stop) {
                    VmDebugStop.Reason reason = switch (stepMode) {
                        case INTO -> VmDebugStop.Reason.STEP_INTO;
                        case OVER -> VmDebugStop.Reason.STEP_OVER;
                        case OUT -> VmDebugStop.Reason.STEP_OUT;
                        case NONE -> throw new AssertionError();
                    };
                    stepMode = StepMode.NONE;
                    return new VmDebugStop(reason, lastLocation, Optional.empty());
                }
            }
        }
    }

    private VmDebugStop terminalStop(VmExecutionSlice slice) {
        VmDebugStop.Reason reason;
        if (slice == null || slice.status() == VmSliceStatus.COMPLETED) {
            reason = VmDebugStop.Reason.COMPLETED;
        } else {
            reason = switch (slice.status()) {
                case FAILED -> VmDebugStop.Reason.FAILED;
                case CANCELLED -> VmDebugStop.Reason.CANCELLED;
                case YIELDED -> VmDebugStop.Reason.YIELDED;
                default -> VmDebugStop.Reason.COMPLETED;
            };
        }
        Optional<VmExecutionResult> result = slice != null ? slice.result() : session.result();
        return new VmDebugStop(reason, lastLocation, result);
    }

    private boolean isBreakpoint(VmModuleView view, int functionId, long offset) {
        for (VmBreakpoint breakpoint : breakpoints.values()) {
            if (breakpoint.matches(view, functionId, offset)) {
                return true;
            }
        }
        return false;
    }

    private void refreshBreakpoints() {
        if (breakpoints.isEmpty()) {
            return;
        }
        List<VmModuleView> modules = context.debugModules();
        for (VmBreakpoint breakpoint : breakpoints.values()) {
            resolveBreakpoint(breakpoint, modules);
        }
    }

    private void resolveBreakpoint(VmBreakpoint breakpoint, List<VmModuleView> modules) {
        String requested = breakpoint.moduleName();
        VmModuleView root = modules.get(0);
        String rootSourceId = context.sourceMap().map(SourceMap::sourceId).orElse(null);
        boolean rootMatch = requested.equals(root.moduleName())
                || rootSourceId != null && requested.equals(rootSourceId);
        List<VmModuleView> importedMatches = new ArrayList<>();
        for (int index = 1; index < modules.size(); index++) {
            VmModuleView view = modules.get(index);
            if (matchesImportedModule(view, requested)) {
                importedMatches.add(view);
            }
        }
        if ((rootMatch && !importedMatches.isEmpty()) || importedMatches.size() > 1) {
            breakpoint.resolve(false, Map.of(), Map.of());
            return;
        }
        if (!importedMatches.isEmpty()) {
            resolveBreakpointModule(breakpoint, importedMatches.get(0));
            return;
        }
        if (rootMatch) {
            resolveBreakpointModule(breakpoint, root);
            return;
        }
        // A configured loader may provide the requested module during a later import. Keep the
        // breakpoint pending instead of rejecting it or guessing from a source id.
        breakpoint.resolve(context.debugHasModuleLoader(), Map.of(), Map.of());
    }

    private boolean matchesImportedModule(VmModuleView view, String requested) {
        if (requested.equals(view.moduleName())) {
            return true;
        }
        return context.sourceMapFor(view).map(SourceMap::sourceId)
                .filter(requested::equals).isPresent();
    }

    private void resolveBreakpointModule(VmBreakpoint breakpoint, VmModuleView view) {
        Optional<SourceMap> map = context.sourceMapFor(view);
        if (map.isEmpty()) {
            breakpoint.resolve(false, Map.of(), Map.of());
            return;
        }
        SourceMap sourceMap = map.get();
        Map<Integer, List<Long>> resolved = new LinkedHashMap<>();
        for (int functionId : sourceMap.functionIds()) {
            List<Long> offsets = sourceMap.offsetsForLine(functionId, breakpoint.line());
            if (!offsets.isEmpty()) {
                resolved.put(functionId, offsets);
            }
        }
        breakpoint.resolve(true, Map.of(view, resolved), resolved);
    }

    private static VmInstruction nextInstruction(VmFrame frame) {
        if (frame.ip() >= frame.function().instructionCount()) {
            return null;
        }
        return frame.function().instruction(frame.ip());
    }

    private VmDebugLocation location(VmFrame frame, long offset) {
        int line = -1;
        int column = -1;
        Optional<SourceMapEntry> entry = context.sourceMapFor(frame.moduleView())
                .flatMap(map -> map.lookup(frame.function().id(), offset));
        if (entry.isPresent()) {
            line = entry.get().span().startLine();
            column = entry.get().span().startColumn();
        }
        VmDebugLocation location = new VmDebugLocation(frame.moduleView().moduleName(),
                frame.function().name(), frame.function().id(), offset, line, column);
        lastLocation = location;
        return location;
    }

    private VmFrameInfo frameInfo(VmFrame frame, int depth) {
        long offset = context.sourceOffset(frame);
        int line = -1;
        int column = -1;
        Optional<SourceMapEntry> entry = context.sourceMapFor(frame.moduleView())
                .flatMap(map -> map.lookup(frame.function().id(), offset));
        if (entry.isPresent()) {
            line = entry.get().span().startLine();
            column = entry.get().span().startColumn();
        }
        return new VmFrameInfo(depth, frame.moduleView().moduleName(), frame.function().name(),
                frame.function().id(), offset, line, column);
    }

    private void ensureAttached() {
        if (!attached) {
            throw new IllegalStateException("Debugger is detached");
        }
    }
}
