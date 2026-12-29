package dev.powerup.runtime.device;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class DeviceBindingRegistry {
    private final Map<String, DeviceOperationDefinition> operations = new LinkedHashMap<>();
    private final Map<String, ApiVersion> modules = new LinkedHashMap<>();

    public synchronized void register(DeviceOperationDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        registerAll(List.of(definition));
    }

    public synchronized void registerAll(Collection<DeviceOperationDefinition> definitions) {
        Objects.requireNonNull(definitions, "definitions");
        Map<String, DeviceOperationDefinition> updatedOperations = new LinkedHashMap<>(operations);
        Map<String, ApiVersion> updatedModules = new LinkedHashMap<>(modules);
        for (DeviceOperationDefinition definition : definitions) {
            Objects.requireNonNull(definition, "definition");
            validateCanonical(definition);
            if (updatedOperations.containsKey(definition.key())) {
                throw new IllegalArgumentException("Duplicate device operation: " + definition.key());
            }
            ApiVersion existing = updatedModules.get(definition.module());
            if (existing != null && !existing.matches(definition.apiVersion())) {
                throw new IllegalArgumentException("Conflicting API versions for module: " + definition.module());
            }
            updatedModules.put(definition.module(), definition.apiVersion());
            updatedOperations.put(definition.key(), definition);
        }
        operations.clear();
        operations.putAll(updatedOperations);
        modules.clear();
        modules.putAll(updatedModules);
    }

    public synchronized Optional<DeviceOperationDefinition> definition(String module, String function) {
        return Optional.ofNullable(operations.get(module + "." + function));
    }

    public synchronized Optional<ApiVersion> moduleVersion(String module) {
        return Optional.ofNullable(modules.get(module));
    }

    public synchronized Set<String> modules() {
        return Set.copyOf(modules.keySet());
    }

    public synchronized List<DeviceOperationDefinition> operations() {
        List<DeviceOperationDefinition> result = new ArrayList<>(operations.values());
        result.sort(Comparator.comparing(DeviceOperationDefinition::key));
        return List.copyOf(result);
    }

    public static DeviceBindingRegistry standard() {
        DeviceBindingRegistry registry = new DeviceBindingRegistry();
        registry.registerAll(DeviceApis.operations());
        return registry;
    }

    private static void validateCanonical(DeviceOperationDefinition definition) {
        for (DeviceOperationDefinition canonical : DeviceApis.operations()) {
            if (!canonical.key().equals(definition.key())) {
                continue;
            }
            if (!canonical.capability().equals(definition.capability())
                    || !canonical.apiVersion().equals(definition.apiVersion())
                    || !canonical.parameters().equals(definition.parameters())
                    || canonical.returnType() != definition.returnType()
                    || canonical.cost() != definition.cost()
                    || canonical.blocking() != definition.blocking()
                    || canonical.checkpointable() != definition.checkpointable()) {
                throw new IllegalArgumentException("Device operation does not match the canonical contract: "
                        + definition.key());
            }
            return;
        }
        throw new IllegalArgumentException("Unknown device operation: " + definition.key());
    }
}
