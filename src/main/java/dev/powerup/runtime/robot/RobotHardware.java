package dev.powerup.runtime.robot;

import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.energy.EnergyStore;
import dev.powerup.runtime.machine.EnergyStoreMachineEnergy;
import dev.powerup.runtime.machine.MachineEnergy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class RobotHardware {
    public static final int HARDWARE_VERSION = 1;

    private final String id;
    private final String chassisId;
    private final List<String> moduleIds;
    private final RobotModuleRegistry registry;
    private final MachineEnergy energy;
    private int durability;

    private RobotHardware(String id, String chassisId, List<String> moduleIds, RobotModuleRegistry registry,
                          MachineEnergy energy, int durability) {
        this.id = id;
        this.chassisId = chassisId;
        this.moduleIds = List.copyOf(moduleIds);
        this.registry = registry;
        this.energy = energy;
        this.durability = durability;
    }

    public static RobotHardware create(String id, String chassisId, List<String> moduleIds,
                                       RobotModuleRegistry registry) {
        return create(id, chassisId, moduleIds, registry, 0);
    }

    public static RobotHardware create(String id, String chassisId, List<String> moduleIds,
                                       RobotModuleRegistry registry, long initialEnergy) {
        Objects.requireNonNull(registry, "registry");
        RobotValidationResult validation = RobotCompatibilityValidator.validate(chassisId, moduleIds, registry);
        if (!validation.valid()) {
            throw new IllegalArgumentException("Invalid robot configuration: " + validation.errors());
        }
        RobotChassisDefinition chassis = registry.findChassis(chassisId).orElseThrow();
        RobotModuleDefinition energyModule = energyModule(moduleIds, registry);
        long capacity = energyModule.energyCapacity();
        if (initialEnergy < 0 || initialEnergy > capacity) {
            throw new IllegalArgumentException("Invalid initial robot energy");
        }
        MachineEnergy energy = new EnergyStoreMachineEnergy(new EnergyStore(capacity, energyModule.maxEnergyInput(),
                energyModule.maxEnergyOutput(), initialEnergy));
        return new RobotHardware(id, chassisId, sortedModules(moduleIds), registry, energy, chassis.baseDurability());
    }

    public static RobotHardware restore(RobotHardwareSnapshot snapshot, RobotModuleRegistry registry) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(registry, "registry");
        MachineEnergy energy = new EnergyStoreMachineEnergy(new EnergyStore(snapshot.energyCapacity(),
                snapshot.maxEnergyInput(), snapshot.maxEnergyOutput(), snapshot.energyStored()));
        return restore(snapshot, registry, energy);
    }

    public static RobotHardware restore(RobotHardwareSnapshot snapshot, RobotModuleRegistry registry,
                                        MachineEnergy energy) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(energy, "energy");
        RobotValidationResult validation = RobotCompatibilityValidator.validate(snapshot.chassisId(),
                snapshot.moduleIds(), registry);
        if (!validation.valid() || snapshot.hardwareVersion() != HARDWARE_VERSION) {
            throw new IllegalArgumentException("Robot hardware snapshot is incompatible");
        }
        RobotChassisDefinition chassis = registry.findChassis(snapshot.chassisId()).orElseThrow();
        RobotModuleDefinition energyModule = energyModule(snapshot.moduleIds(), registry);
        if (snapshot.energyCapacity() != energyModule.energyCapacity()
                || snapshot.maxEnergyInput() != energyModule.maxEnergyInput()
                || snapshot.maxEnergyOutput() != energyModule.maxEnergyOutput()
                || snapshot.maxDurability() != chassis.baseDurability()
                || energy.stored() != snapshot.energyStored() || energy.capacity() != snapshot.energyCapacity()
                || energy.maxInput() != snapshot.maxEnergyInput() || energy.maxOutput() != snapshot.maxEnergyOutput()) {
            throw new IllegalArgumentException("Robot hardware snapshot does not match its modules");
        }
        return new RobotHardware(snapshot.id(), snapshot.chassisId(), snapshot.moduleIds(), registry, energy,
                snapshot.durability());
    }

    public String id() {
        return id;
    }

    public String chassisId() {
        return chassisId;
    }

    public List<String> moduleIds() {
        return moduleIds;
    }

    public RobotModuleRegistry registry() {
        return registry;
    }

    public MachineEnergy energy() {
        return energy;
    }

    public int durability() {
        return durability;
    }

    public int maxDurability() {
        return registry.findChassis(chassisId).orElseThrow().baseDurability();
    }

    public int hardwareVersion() {
        return HARDWARE_VERSION;
    }

    public Set<Capability> capabilities() {
        Set<Capability> result = new TreeSet<>((left, right) -> left.id().compareTo(right.id()));
        for (String moduleId : moduleIds) {
            result.addAll(registry.findModule(moduleId).orElseThrow().capabilities());
        }
        return Set.copyOf(result);
    }

    public boolean isOperational() {
        return durability > 0 && RobotCompatibilityValidator.validate(chassisId, moduleIds, registry).valid();
    }

    public void damage(int amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Damage must be non-negative");
        }
        durability = (int) Math.max(0, durability - (long) amount);
    }

    public RobotHardwareSnapshot snapshot() {
        return new RobotHardwareSnapshot(id, chassisId, moduleIds, energy.stored(), energy.capacity(), energy.maxInput(),
                energy.maxOutput(), durability, maxDurability(), HARDWARE_VERSION);
    }

    private static RobotModuleDefinition energyModule(List<String> moduleIds, RobotModuleRegistry registry) {
        RobotModuleDefinition result = null;
        for (String moduleId : moduleIds) {
            RobotModuleDefinition module = registry.findModule(moduleId).orElseThrow();
            if (module.category() == RobotModuleCategory.ENERGY) {
                if (result != null) {
                    throw new IllegalArgumentException("Multiple robot energy modules");
                }
                result = module;
            }
        }
        if (result == null) {
            throw new IllegalArgumentException("Robot energy module is missing");
        }
        return result;
    }

    private static List<String> sortedModules(List<String> moduleIds) {
        return List.copyOf(new TreeSet<>(Objects.requireNonNull(moduleIds, "moduleIds")));
    }
}
