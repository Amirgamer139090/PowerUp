package dev.powerup.runtime.robot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class RobotCompatibilityValidator {
    private RobotCompatibilityValidator() {
    }

    public static RobotValidationResult validate(String chassisId, List<String> moduleIds,
                                                  RobotModuleRegistry registry) {
        return validate(chassisId, moduleIds, registry, true);
    }

    public static RobotValidationResult validatePartial(String chassisId, List<String> moduleIds,
                                                         RobotModuleRegistry registry) {
        return validate(chassisId, moduleIds, registry, false);
    }

    private static RobotValidationResult validate(String chassisId, List<String> moduleIds,
                                                   RobotModuleRegistry registry, boolean requireComplete) {
        Objects.requireNonNull(registry, "registry");
        List<String> errors = new ArrayList<>();
        if (moduleIds == null) {
            return RobotValidationResult.invalid(List.of("MODULES_MISSING"));
        }
        RobotChassisDefinition chassis = null;
        if (chassisId == null || chassisId.isEmpty()) {
            if (requireComplete) {
                errors.add("CHASSIS_MISSING");
            }
        } else {
            chassis = registry.findChassis(chassisId).orElse(null);
            if (chassis == null) {
                errors.add("UNKNOWN_CHASSIS");
            }
        }
        Set<String> unique = new HashSet<>();
        int processors = 0;
        int energyModules = 0;
        int movements = 0;
        int tools = 0;
        int weight = chassis == null ? 0 : chassis.weight();
        long energyCapacity = 0;
        for (String moduleId : moduleIds) {
            if (moduleId == null || !unique.add(moduleId)) {
                errors.add("DUPLICATE_MODULE");
                continue;
            }
            RobotModuleDefinition module = registry.findModule(moduleId).orElse(null);
            if (module == null) {
                errors.add("UNKNOWN_MODULE");
                continue;
            }
            weight += module.weight();
            energyCapacity += module.energyCapacity();
            switch (module.category()) {
                case PROCESSOR -> processors++;
                case ENERGY -> energyModules++;
                case MOVEMENT -> movements++;
                case TOOL -> tools++;
                case CHASSIS -> errors.add("INVALID_CHASSIS_MODULE");
                default -> throw new IllegalStateException("Unexpected robot module category");
            }
            if (chassis != null) {
                int maximumTier = switch (module.category()) {
                    case PROCESSOR -> chassis.maxProcessorTier();
                    case ENERGY -> chassis.maxEnergyTier();
                    case MOVEMENT -> chassis.maxMotorTier();
                    case TOOL -> chassis.tier();
                    case CHASSIS -> 0;
                };
                if (module.tier() > maximumTier) {
                    errors.add(switch (module.category()) {
                        case PROCESSOR -> "INCOMPATIBLE_PROCESSOR";
                        case ENERGY -> "INCOMPATIBLE_ENERGY";
                        case MOVEMENT -> "INCOMPATIBLE_MOTOR";
                        case TOOL -> "INCOMPATIBLE_TOOL";
                        case CHASSIS -> "INVALID_CHASSIS_MODULE";
                    });
                }
            }
        }
        if (processors > 1) {
            errors.add("DUPLICATE_PROCESSOR");
        }
        if (energyModules > 1) {
            errors.add("DUPLICATE_ENERGY");
        }
        if (movements > 1) {
            errors.add("DUPLICATE_MOTOR");
        }
        if (requireComplete) {
            if (processors == 0) {
                errors.add("PROCESSOR_MISSING");
            }
            if (energyModules == 0) {
                errors.add("ENERGY_MODULE_MISSING");
            }
            if (movements == 0) {
                errors.add("MOTOR_MISSING");
            }
        }
        if (chassis != null) {
            if (moduleIds.size() + 1 > chassis.moduleSlots()) {
                errors.add("TOO_MANY_MODULES");
            }
            if (tools > chassis.toolSlots()) {
                errors.add("TOO_MANY_TOOL_MODULES");
            }
            if (weight > chassis.maxWeight()) {
                errors.add("WEIGHT_EXCEEDED");
            }
            if (energyCapacity > chassis.maxEnergyCapacity()) {
                errors.add("ENERGY_CAPACITY_EXCEEDED");
            }
        }
        return errors.isEmpty() ? RobotValidationResult.success() : RobotValidationResult.invalid(errors);
    }
}
