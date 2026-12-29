package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModelResolution;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class ManufacturingCatalog {
    private final HardwareModelRegistry modelRegistry;
    private final TreeMap<ManufacturingDefinitionKey, ManufacturingDefinition> definitions = new TreeMap<>(
            java.util.Comparator.comparing(ManufacturingDefinitionKey::definitionId)
                    .thenComparingInt(ManufacturingDefinitionKey::revision));

    public ManufacturingCatalog(HardwareModelRegistry modelRegistry) {
        this.modelRegistry = Objects.requireNonNull(modelRegistry, "modelRegistry");
    }

    public static ManufacturingCatalog withBuiltins() {
        return withBuiltins(HardwareModelRegistry.withBuiltins());
    }

    public static ManufacturingCatalog withBuiltins(HardwareModelRegistry modelRegistry) {
        ManufacturingCatalog catalog = new ManufacturingCatalog(modelRegistry);
        for (ManufacturingDefinition definition : ManufacturingModels.builtins()) {
            catalog.registerBuiltIn(definition);
        }
        return catalog;
    }

    public void register(ManufacturingDefinition definition) {
        registerExternal(definition);
    }

    public void registerBuiltIn(ManufacturingDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (definition.origin() != ManufacturingDefinitionOrigin.BUILT_IN) {
            throw new ManufacturingCatalogException("ORIGIN_MISMATCH", "Built-in definitions require BUILT_IN origin");
        }
        registerInternal(definition);
    }

    public void registerExternal(ManufacturingDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (definition.origin() == ManufacturingDefinitionOrigin.BUILT_IN) {
            throw new ManufacturingCatalogException("ORIGIN_MISMATCH", "Built-in definitions require registerBuiltIn");
        }
        registerInternal(definition);
    }

    private void registerInternal(ManufacturingDefinition definition) {
        if (definition.validationState() != ManufacturingDefinitionValidationState.VALID) {
            throw new ManufacturingCatalogException("INVALID_DEFINITION", "Manufacturing definition is not valid");
        }
        HardwareModelResolution resolution = modelRegistry.resolve(definition.targetModel());
        if (resolution.status() != dev.powerup.hardware.HardwareModelReferenceStatus.RESOLVED
                || resolution.model().isEmpty()) {
            String code = switch (resolution.status()) {
                case OBSOLETE_REVISION -> "OBSOLETE_MODEL";
                case UNSUPPORTED_REVISION -> "UNSUPPORTED_MODEL_REVISION";
                default -> "UNKNOWN_MODEL";
            };
            throw new ManufacturingCatalogException(code, resolution.diagnostic());
        }
        if (definitions.containsKey(definition.key())) {
            throw new ManufacturingCatalogException("DUPLICATE_DEFINITION",
                    "Duplicate manufacturing definition: " + definition.key());
        }
        if (definitions.size() >= ManufacturingLimits.MAX_DEFINITIONS
                || definitions.keySet().stream().filter(key -> key.definitionId().equals(definition.definitionId()))
                .count() >= ManufacturingLimits.MAX_REVISIONS_PER_DEFINITION) {
            throw new ManufacturingCatalogException("CATALOG_FULL", "Manufacturing catalog capacity exceeded");
        }
        definitions.put(definition.key(), definition);
    }

    public Optional<ManufacturingDefinition> find(ManufacturingDefinitionKey key) {
        return Optional.ofNullable(definitions.get(Objects.requireNonNull(key, "key")));
    }

    public Optional<ManufacturingDefinition> find(String definitionId, int revision) {
        return find(new ManufacturingDefinitionKey(definitionId, revision));
    }

    public Optional<ManufacturingDefinition> findLatest(String definitionId) {
        return definitions.keySet().stream().filter(key -> key.definitionId().equals(definitionId))
                .max(java.util.Comparator.comparingInt(ManufacturingDefinitionKey::revision))
                .map(definitions::get);
    }

    public List<ManufacturingDefinition> definitions() {
        return List.copyOf(new ArrayList<>(definitions.values()));
    }

    public List<ManufacturingDefinition> definitions(String definitionId) {
        return definitions.keySet().stream().filter(key -> key.definitionId().equals(definitionId))
                .map(definitions::get).toList();
    }

    public int size() {
        return definitions.size();
    }

    public HardwareModelRegistry modelRegistry() {
        return modelRegistry;
    }
}
