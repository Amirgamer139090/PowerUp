package dev.powerup.runtime.robot;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.energy.EnergyStore;
import dev.powerup.runtime.machine.EnergyStoreMachineEnergy;
import dev.powerup.runtime.machine.MachineEnergy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class RobotAssembly {
    public static final int DEFAULT_DURATION_TICKS = 20;
    public static final long DEFAULT_ENERGY_PER_TICK = 10;

    private final RobotModuleRegistry registry;
    private final MachineEnergy energy;
    private final int durationTicks;
    private final long energyPerTick;
    private final TreeMap<RobotModuleCategory, String> modules = new TreeMap<>();
    private final List<String> tools = new ArrayList<>();
    private String chassisId = "";
    private RobotAssemblyState state = RobotAssemblyState.EMPTY;
    private int progress;
    private String robotId = "";
    private RobotHardwareSnapshot completedRobot;
    private String diagnostic = "EMPTY";

    public RobotAssembly(MachineEnergy energy, RobotModuleRegistry registry) {
        this(energy, registry, DEFAULT_DURATION_TICKS, DEFAULT_ENERGY_PER_TICK);
    }

    public RobotAssembly(MachineEnergy energy, RobotModuleRegistry registry, int durationTicks, long energyPerTick) {
        this.energy = Objects.requireNonNull(energy, "energy");
        this.registry = Objects.requireNonNull(registry, "registry");
        if (durationTicks < 1 || durationTicks > 100_000 || energyPerTick < 0 || energyPerTick > 10_000) {
            throw new IllegalArgumentException("Invalid robot assembly limits");
        }
        this.durationTicks = durationTicks;
        this.energyPerTick = energyPerTick;
    }

    public static RobotAssembly create() {
        return new RobotAssembly(new EnergyStoreMachineEnergy(new EnergyStore(10_000, 1_000, 1_000, 0)),
                RobotModuleRegistry.withDefaults());
    }

    public RobotAssemblyResult insert(String componentId) {
        if (componentId == null || componentId.isBlank()) {
            return RobotAssemblyResult.fail("COMPONENT_MISSING");
        }
        if (state == RobotAssemblyState.ASSEMBLING || state == RobotAssemblyState.PAUSED
                || state == RobotAssemblyState.COMPLETE) {
            return RobotAssemblyResult.fail("ASSEMBLY_BUSY");
        }
        Optional<RobotChassisDefinition> chassis = chassis(componentId);
        Optional<RobotModuleDefinition> module = module(componentId);
        if (chassis.isEmpty() && module.isEmpty()) {
            return RobotAssemblyResult.fail("UNKNOWN_COMPONENT");
        }
        String candidateChassis = chassisId;
        TreeMap<RobotModuleCategory, String> candidateModules = new TreeMap<>(modules);
        List<String> candidateTools = new ArrayList<>(tools);
        if (chassis.isPresent()) {
            if (!candidateChassis.isEmpty()) {
                return RobotAssemblyResult.fail("DUPLICATE_CHASSIS");
            }
            candidateChassis = chassis.orElseThrow().id();
        } else {
            RobotModuleDefinition definition = module.orElseThrow();
            if (definition.category() == RobotModuleCategory.TOOL) {
                if (candidateTools.size() >= 2) {
                    return RobotAssemblyResult.fail("TOO_MANY_TOOL_MODULES");
                }
                candidateTools.add(definition.id());
            } else {
                if (candidateModules.containsKey(definition.category())) {
                    return RobotAssemblyResult.fail("DUPLICATE_" + definition.category().id().toUpperCase());
                }
                candidateModules.put(definition.category(), definition.id());
            }
        }
        List<String> candidateIds = new ArrayList<>(candidateModules.values());
        candidateIds.addAll(candidateTools);
        RobotValidationResult validation = RobotCompatibilityValidator.validatePartial(candidateChassis, candidateIds,
                registry);
        if (!validation.valid()) {
            return RobotAssemblyResult.fail(validation.errors());
        }
        this.chassisId = candidateChassis;
        modules.clear();
        modules.putAll(candidateModules);
        tools.clear();
        tools.addAll(candidateTools);
        state = components().isEmpty() ? RobotAssemblyState.EMPTY : RobotAssemblyState.CONFIGURING;
        diagnostic = "CONFIGURED";
        return RobotAssemblyResult.ok(componentId);
    }

    public RobotAssemblyResult remove(String componentId) {
        if (state == RobotAssemblyState.ASSEMBLING || state == RobotAssemblyState.PAUSED
                || state == RobotAssemblyState.COMPLETE) {
            return RobotAssemblyResult.fail("ASSEMBLY_BUSY");
        }
        Optional<RobotChassisDefinition> chassis = chassis(componentId);
        if (chassis.isPresent() && chassis.orElseThrow().id().equals(chassisId)) {
            chassisId = "";
            state = RobotAssemblyState.CONFIGURING;
            diagnostic = "CONFIGURED";
            return RobotAssemblyResult.ok(componentId);
        }
        Optional<RobotModuleDefinition> module = module(componentId);
        if (module.isPresent()) {
            RobotModuleDefinition definition = module.orElseThrow();
            if (definition.category() == RobotModuleCategory.TOOL && tools.remove(definition.id())) {
                state = components().isEmpty() ? RobotAssemblyState.EMPTY : RobotAssemblyState.CONFIGURING;
                diagnostic = "CONFIGURED";
                return RobotAssemblyResult.ok(componentId);
            }
            if (definition.category() != RobotModuleCategory.TOOL
                    && definition.id().equals(modules.get(definition.category()))) {
                modules.remove(definition.category());
                state = components().isEmpty() ? RobotAssemblyState.EMPTY : RobotAssemblyState.CONFIGURING;
                diagnostic = "CONFIGURED";
                return RobotAssemblyResult.ok(componentId);
            }
        }
        return RobotAssemblyResult.fail("COMPONENT_NOT_INSTALLED");
    }

    public RobotAssemblyResult start(String requestedRobotId) {
        if (state == RobotAssemblyState.ASSEMBLING) {
            return RobotAssemblyResult.ok();
        }
        if (state == RobotAssemblyState.COMPLETE) {
            return RobotAssemblyResult.fail("ASSEMBLY_COMPLETE");
        }
        try {
            DeviceId.of(requestedRobotId);
        } catch (RuntimeException error) {
            return RobotAssemblyResult.fail("INVALID_ROBOT_ID");
        }
        if (state == RobotAssemblyState.PAUSED && !robotId.isEmpty() && !robotId.equals(requestedRobotId)) {
            return RobotAssemblyResult.fail("ROBOT_ID_MISMATCH");
        }
        RobotValidationResult validation = RobotCompatibilityValidator.validate(chassisId, moduleIds(), registry);
        if (!validation.valid()) {
            return RobotAssemblyResult.fail(validation.errors());
        }
        if (state != RobotAssemblyState.PAUSED) {
            progress = 0;
        }
        if (energy.stored() < energyPerTick || energy.maxOutput() < energyPerTick) {
            state = progress > 0 ? RobotAssemblyState.PAUSED : RobotAssemblyState.CONFIGURING;
            diagnostic = "INSUFFICIENT_ENERGY";
            return RobotAssemblyResult.fail("INSUFFICIENT_ENERGY");
        }
        robotId = requestedRobotId;
        completedRobot = null;
        state = RobotAssemblyState.ASSEMBLING;
        diagnostic = "ASSEMBLING";
        return RobotAssemblyResult.ok();
    }

    public RobotAssemblyTickResult tick() {
        if (state != RobotAssemblyState.ASSEMBLING) {
            return RobotAssemblyTickResult.noOp(state, diagnostic);
        }
        if (energy.stored() < energyPerTick || energy.maxOutput() < energyPerTick) {
            state = RobotAssemblyState.PAUSED;
            diagnostic = "INSUFFICIENT_ENERGY";
            return new RobotAssemblyTickResult(state, progress, 0, false, diagnostic, null);
        }
        long extracted = energy.extract(energyPerTick);
        if (extracted != energyPerTick) {
            refundEnergy(extracted);
            state = RobotAssemblyState.PAUSED;
            diagnostic = "INSUFFICIENT_ENERGY";
            return new RobotAssemblyTickResult(state, progress, 0, false, diagnostic, null);
        }
        progress++;
        if (progress < durationTicks) {
            diagnostic = "ASSEMBLING";
            return new RobotAssemblyTickResult(state, progress, extracted, false, diagnostic, null);
        }
        try {
            completedRobot = RobotHardware.create(robotId, chassisId, moduleIds(), registry).snapshot();
            state = RobotAssemblyState.COMPLETE;
            diagnostic = "COMPLETE";
            return new RobotAssemblyTickResult(state, progress, extracted, true, diagnostic, completedRobot);
        } catch (RuntimeException error) {
            state = RobotAssemblyState.FAILED;
            diagnostic = "ASSEMBLY_FAILED";
            return new RobotAssemblyTickResult(state, progress, extracted, false, diagnostic, null);
        }
    }

    public RobotAssemblyResult cancel() {
        if (state == RobotAssemblyState.COMPLETE) {
            return RobotAssemblyResult.fail("ASSEMBLY_COMPLETE");
        }
        List<String> returned = components();
        boolean hadComponents = !returned.isEmpty();
        chassisId = "";
        modules.clear();
        tools.clear();
        progress = 0;
        robotId = "";
        completedRobot = null;
        state = hadComponents ? RobotAssemblyState.CANCELLED : RobotAssemblyState.EMPTY;
        diagnostic = "CANCELLED";
        return RobotAssemblyResult.okComponents(returned);
    }

    public Optional<RobotHardwareSnapshot> completedRobot() {
        return Optional.ofNullable(completedRobot);
    }

    public Optional<RobotHardwareSnapshot> claimCompletedRobot() {
        if (state != RobotAssemblyState.COMPLETE || completedRobot == null) {
            return Optional.empty();
        }
        RobotHardwareSnapshot result = completedRobot;
        chassisId = "";
        modules.clear();
        tools.clear();
        progress = 0;
        robotId = "";
        completedRobot = null;
        state = RobotAssemblyState.EMPTY;
        diagnostic = "EMPTY";
        return Optional.of(result);
    }

    public List<String> components() {
        List<String> result = new ArrayList<>();
        if (!chassisId.isEmpty()) {
            result.add(chassisId);
        }
        result.addAll(modules.values());
        result.addAll(tools);
        return List.copyOf(result);
    }

    public List<String> moduleIds() {
        List<String> result = new ArrayList<>(modules.values());
        result.addAll(tools);
        return List.copyOf(result);
    }

    public List<String> toolIds() {
        return List.copyOf(tools);
    }

    public String chassisId() {
        return chassisId;
    }

    public RobotAssemblyState state() {
        return state;
    }

    public int progress() {
        return progress;
    }

    public int durationTicks() {
        return durationTicks;
    }

    public long energyPerTick() {
        return energyPerTick;
    }

    public MachineEnergy energy() {
        return energy;
    }

    public String robotId() {
        return robotId;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public RobotModuleRegistry registry() {
        return registry;
    }

    public RobotAssemblySnapshot snapshot() {
        return new RobotAssemblySnapshot(chassisId, installedModuleIds(), toolIds(), energy.stored(), state, progress,
                robotId, durationTicks, energyPerTick, diagnostic);
    }

    private List<String> installedModuleIds() {
        return List.copyOf(modules.values());
    }

    public static RobotAssembly restore(RobotAssemblySnapshot snapshot, RobotModuleRegistry registry,
                                        MachineEnergy energy) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(energy, "energy");
        if (energy.stored() != snapshot.energyStored()) {
            throw new IllegalArgumentException("Robot assembly energy does not match its snapshot");
        }
        RobotAssembly assembly = new RobotAssembly(energy, registry, snapshot.durationTicks(), snapshot.energyPerTick());
        assembly.chassisId = snapshot.chassisId();
        for (String moduleId : snapshot.moduleIds()) {
            RobotModuleDefinition module = registry.findModule(moduleId).orElseThrow();
            if (assembly.modules.putIfAbsent(module.category(), module.id()) != null) {
                throw new IllegalArgumentException("Duplicate robot assembly category");
            }
        }
        assembly.tools.addAll(snapshot.toolIds());
        RobotAssemblyState restoredState = snapshot.state() == RobotAssemblyState.ASSEMBLING
                ? RobotAssemblyState.PAUSED : snapshot.state();
        RobotValidationResult validation = restoredState == RobotAssemblyState.COMPLETE
                || restoredState == RobotAssemblyState.PAUSED
                ? RobotCompatibilityValidator.validate(assembly.chassisId, assembly.moduleIds(), registry)
                : RobotCompatibilityValidator.validatePartial(assembly.chassisId, assembly.moduleIds(), registry);
        if (!validation.valid()) {
            throw new IllegalArgumentException("Invalid robot assembly snapshot configuration");
        }
        assembly.state = restoredState;
        assembly.progress = snapshot.progress();
        assembly.robotId = snapshot.robotId();
        assembly.diagnostic = snapshot.diagnostic();
        if (restoredState == RobotAssemblyState.COMPLETE) {
            if (assembly.robotId.isEmpty()) {
                throw new IllegalArgumentException("Completed robot assembly has no identity");
            }
            assembly.completedRobot = RobotHardware.create(assembly.robotId, assembly.chassisId,
                    assembly.moduleIds(), registry).snapshot();
            assembly.progress = assembly.durationTicks;
        }
        return assembly;
    }

    private Optional<RobotChassisDefinition> chassis(String componentId) {
        return registry.findChassisByItem(componentId).or(() -> registry.findChassis(componentId));
    }

    private Optional<RobotModuleDefinition> module(String componentId) {
        return registry.findModuleByItem(componentId).or(() -> registry.findModule(componentId));
    }

    private void refundEnergy(long amount) {
        if (amount > 0) {
            energy.setStored(energy.stored() + amount);
        }
    }
}
