package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RobotCompatibilityValidatorTest {
    private final RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();

    @Test
    void basicAndAdvancedConfigurationsAreValid() {
        assertTrue(RobotCompatibilityValidator.validate("basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), registry).valid());
        assertTrue(RobotCompatibilityValidator.validate("advanced_chassis",
                List.of("advanced_processor", "advanced_battery", "advanced_motor", "generic_tool_module",
                        "advanced_tool_module"), registry).valid());
    }

    @Test
    void missingAndUnknownComponentsAreRejected() {
        RobotValidationResult missing = RobotCompatibilityValidator.validate("basic_chassis",
                List.of("basic_processor"), registry);
        assertFalse(missing.valid());
        assertTrue(missing.errors().contains("ENERGY_MODULE_MISSING"));
        assertTrue(missing.errors().contains("MOTOR_MISSING"));
        assertTrue(RobotCompatibilityValidator.validate("basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor", "unknown"), registry).errors()
                .contains("UNKNOWN_MODULE"));
        assertTrue(RobotCompatibilityValidator.validate("unknown_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), registry).errors()
                .contains("UNKNOWN_CHASSIS"));
    }

    @Test
    void duplicateCategoriesAndModulesAreRejected() {
        RobotValidationResult duplicate = RobotCompatibilityValidator.validate("basic_chassis",
                List.of("basic_processor", "advanced_processor", "basic_battery", "basic_motor"), registry);
        assertTrue(duplicate.errors().contains("DUPLICATE_PROCESSOR"));
        RobotValidationResult duplicateId = RobotCompatibilityValidator.validate("basic_chassis",
                List.of("basic_processor", "basic_processor", "basic_battery", "basic_motor"), registry);
        assertTrue(duplicateId.errors().contains("DUPLICATE_MODULE"));
    }

    @Test
    void chassisTierSlotWeightAndEnergyLimitsAreCentralized() {
        RobotValidationResult incompatible = RobotCompatibilityValidator.validate("basic_chassis",
                List.of("advanced_processor", "advanced_battery", "advanced_motor"), registry);
        assertTrue(incompatible.errors().contains("INCOMPATIBLE_PROCESSOR"));
        assertTrue(incompatible.errors().contains("INCOMPATIBLE_ENERGY"));
        assertTrue(incompatible.errors().contains("INCOMPATIBLE_MOTOR"));
        RobotValidationResult tool = RobotCompatibilityValidator.validate("basic_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor", "generic_tool_module"), registry);
        assertTrue(tool.errors().contains("TOO_MANY_TOOL_MODULES"));
        assertTrue(tool.errors().contains("TOO_MANY_MODULES"));

        RobotModuleRegistry limited = RobotModuleRegistry.withDefaults();
        limited.registerChassis(new RobotChassisDefinition("small_chassis", "powerup:small_chassis", 1, 1, 4, 0,
                5, 100, 1, 1, 1, 100));
        RobotValidationResult capacity = RobotCompatibilityValidator.validate("small_chassis",
                List.of("basic_processor", "basic_battery", "basic_motor"), limited);
        assertTrue(capacity.errors().contains("WEIGHT_EXCEEDED"));
        assertTrue(capacity.errors().contains("ENERGY_CAPACITY_EXCEEDED"));
    }

    @Test
    void registryRejectsDuplicateDefinitionsWithoutCorruptingOwners() {
        RobotModuleRegistry registry = RobotModuleRegistry.withDefaults();
        assertThrows(IllegalArgumentException.class, () -> registry.registerModule(
                new RobotModuleDefinition("basic_processor", "powerup:other_processor", RobotModuleCategory.PROCESSOR,
                        1, 1, 0, 0, 0, 10, java.util.Set.of())));
        assertTrue(registry.findModule("basic_processor").isPresent());
        assertTrue(registry.findModuleByItem("powerup:basic_processor").isPresent());
        assertTrue(registry.findModuleByItem("powerup:other_processor").isEmpty());
    }
}
