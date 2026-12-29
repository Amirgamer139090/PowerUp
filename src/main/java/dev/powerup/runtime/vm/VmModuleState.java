package dev.powerup.runtime.vm;

import dev.powerup.runtime.Value;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class VmModuleState {
    enum InitState {
        UNINITIALIZED,
        INITIALIZING,
        INITIALIZED,
        FAILED
    }

    private final VmModuleView view;
    private final VmExecutionContext.VmGlobal[] globals;
    private final Value[] constants;
    private final boolean[] constantLoaded;
    private Map<Integer, Set<VmExecutionContext.CaptureKey>> requiredCaptures = Map.of();
    private VmCaptureEnvironment environment;
    private VmFrame moduleFrame;
    private InitState initState = InitState.UNINITIALIZED;
    private VmModuleValue moduleValue;
    private String failureReason;

    VmModuleState(VmModuleView view, VmExecutionContext.VmGlobal[] globals, Value[] constants) {
        this(view, globals, constants, new boolean[constants.length]);
    }

    VmModuleState(VmModuleView view, VmExecutionContext.VmGlobal[] globals, Value[] constants,
            boolean[] constantLoaded) {
        this.view = Objects.requireNonNull(view, "view");
        this.globals = Objects.requireNonNull(globals, "globals");
        this.constants = Objects.requireNonNull(constants, "constants");
        this.constantLoaded = Objects.requireNonNull(constantLoaded, "constantLoaded");
    }

    VmModuleView view() {
        return view;
    }

    VmExecutionContext.VmGlobal[] globals() {
        return globals;
    }

    Value[] constants() {
        return constants;
    }

    boolean[] constantLoaded() {
        return constantLoaded;
    }

    Map<Integer, Set<VmExecutionContext.CaptureKey>> requiredCaptures() {
        return requiredCaptures;
    }

    void requiredCaptures(Map<Integer, Set<VmExecutionContext.CaptureKey>> requiredCaptures) {
        this.requiredCaptures = Map.copyOf(requiredCaptures);
    }

    VmCaptureEnvironment environment() {
        return environment;
    }

    void environment(VmCaptureEnvironment environment) {
        this.environment = environment;
    }

    VmFrame moduleFrame() {
        return moduleFrame;
    }

    void moduleFrame(VmFrame moduleFrame) {
        this.moduleFrame = moduleFrame;
    }

    InitState initState() {
        return initState;
    }

    void initState(InitState initState) {
        this.initState = initState;
    }

    VmModuleValue moduleValue() {
        return moduleValue;
    }

    void moduleValue(VmModuleValue moduleValue) {
        this.moduleValue = moduleValue;
    }

    String failureReason() {
        return failureReason;
    }

    void failureReason(String failureReason) {
        this.failureReason = failureReason;
    }
}
