package dev.powerup.runtime.robot;

import dev.powerup.runtime.device.Capability;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class RobotModuleRegistry {
    private final TreeMap<String, RobotChassisDefinition> chassis = new TreeMap<>();
    private final TreeMap<String, RobotChassisDefinition> chassisByItem = new TreeMap<>();
    private final TreeMap<String, RobotModuleDefinition> modules = new TreeMap<>();
    private final TreeMap<String, RobotModuleDefinition> modulesByItem = new TreeMap<>();
    private final TreeMap<String, String> itemOwners = new TreeMap<>();

    public static RobotModuleRegistry withDefaults() {
        RobotModuleRegistry registry = new RobotModuleRegistry();
        registry.registerChassis(new RobotChassisDefinition("basic_chassis", "powerup:basic_chassis", 1, 4, 4, 0,
                20, 100, 1, 1, 1, 5_000));
        registry.registerChassis(new RobotChassisDefinition("advanced_chassis", "powerup:advanced_chassis", 2, 8, 6, 2,
                40, 250, 2, 2, 2, 20_000));
        registry.registerModule(new RobotModuleDefinition("basic_processor", "powerup:basic_processor",
                RobotModuleCategory.PROCESSOR, 1, 2, 0, 0, 0, 1_000, java.util.Set.of(Capability.ROBOT)));
        registry.registerModule(new RobotModuleDefinition("advanced_processor", "powerup:advanced_processor",
                RobotModuleCategory.PROCESSOR, 2, 4, 0, 0, 0, 4_000, java.util.Set.of(Capability.ROBOT)));
        registry.registerModule(new RobotModuleDefinition("basic_battery", "powerup:basic_battery",
                RobotModuleCategory.ENERGY, 1, 3, 2_000, 500, 500, 0, java.util.Set.of(Capability.ENERGY)));
        registry.registerModule(new RobotModuleDefinition("advanced_battery", "powerup:advanced_battery",
                RobotModuleCategory.ENERGY, 2, 6, 10_000, 2_000, 2_000, 0, java.util.Set.of(Capability.ENERGY)));
        registry.registerModule(new RobotModuleDefinition("basic_motor", "powerup:basic_motor",
                RobotModuleCategory.MOVEMENT, 1, 2, 0, 0, 0, 0, java.util.Set.of()));
        registry.registerModule(new RobotModuleDefinition("advanced_motor", "powerup:advanced_motor",
                RobotModuleCategory.MOVEMENT, 2, 4, 0, 0, 0, 0, java.util.Set.of()));
        registry.registerModule(new RobotModuleDefinition("generic_tool_module", "powerup:generic_tool_module",
                RobotModuleCategory.TOOL, 1, 1, 0, 0, 0, 0, java.util.Set.of()));
        registry.registerModule(new RobotModuleDefinition("advanced_tool_module", "powerup:advanced_tool_module",
                RobotModuleCategory.TOOL, 2, 2, 0, 0, 0, 0, java.util.Set.of()));
        registry.registerModule(new RobotModuleDefinition("basic_sensor_module", "powerup:basic_sensor_module",
                RobotModuleCategory.TOOL, 1, 1, 0, 0, 0, 0, java.util.Set.of(Capability.SENSOR)));
        registry.registerModule(new RobotModuleDefinition("advanced_sensor_module", "powerup:advanced_sensor_module",
                RobotModuleCategory.TOOL, 2, 2, 0, 0, 0, 0, java.util.Set.of(Capability.SENSOR)));
        registry.registerModule(new RobotModuleDefinition("basic_wireless_module", "powerup:basic_wireless_module",
                RobotModuleCategory.TOOL, 1, 1, 0, 0, 0, 0, java.util.Set.of(Capability.NETWORK)));
        registry.registerModule(new RobotModuleDefinition("advanced_wireless_module",
                "powerup:advanced_wireless_module", RobotModuleCategory.TOOL, 2, 2, 0, 0, 0, 0,
                java.util.Set.of(Capability.NETWORK)));
        return registry;
    }

    public void registerChassis(RobotChassisDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (chassis.size() + modules.size() >= 64 || chassis.containsKey(definition.id())
                || chassisByItem.containsKey(definition.itemId()) || modules.containsKey(definition.id())
                || modulesByItem.containsKey(definition.itemId()) || itemOwners.containsKey(definition.id())
                || itemOwners.containsKey(definition.itemId())) {
            throw new IllegalArgumentException("Duplicate or excessive robot chassis definition");
        }
        chassis.put(definition.id(), definition);
        chassisByItem.put(definition.itemId(), definition);
        itemOwners.put(definition.id(), definition.itemId());
        itemOwners.put(definition.itemId(), definition.id());
    }

    public void registerModule(RobotModuleDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (chassis.size() + modules.size() >= 64 || modules.containsKey(definition.id())
                || modulesByItem.containsKey(definition.itemId()) || chassis.containsKey(definition.id())
                || chassisByItem.containsKey(definition.itemId()) || itemOwners.containsKey(definition.id())
                || itemOwners.containsKey(definition.itemId())) {
            throw new IllegalArgumentException("Duplicate or excessive robot module definition");
        }
        modules.put(definition.id(), definition);
        modulesByItem.put(definition.itemId(), definition);
        itemOwners.put(definition.id(), definition.itemId());
        itemOwners.put(definition.itemId(), definition.id());
    }

    public Optional<RobotChassisDefinition> findChassis(String id) {
        return Optional.ofNullable(chassis.get(id));
    }

    public Optional<RobotChassisDefinition> findChassisByItem(String itemId) {
        return Optional.ofNullable(chassisByItem.get(itemId));
    }

    public Optional<RobotModuleDefinition> findModule(String id) {
        return Optional.ofNullable(modules.get(id));
    }

    public Optional<RobotModuleDefinition> findModuleByItem(String itemId) {
        return Optional.ofNullable(modulesByItem.get(itemId));
    }

    public List<RobotChassisDefinition> chassis() {
        return List.copyOf(chassis.values());
    }

    public List<RobotModuleDefinition> modules() {
        return List.copyOf(modules.values());
    }

}
