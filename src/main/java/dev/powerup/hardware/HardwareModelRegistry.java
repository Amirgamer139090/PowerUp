package dev.powerup.hardware;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

public final class HardwareModelRegistry {
    private static final int MAX_MODELS = 256;
    private static final int MAX_REVISIONS_PER_MODEL = 32;
    private static final Comparator<HardwareModelKey> KEY_ORDER = Comparator
            .comparing(HardwareModelKey::modelId).thenComparingInt(HardwareModelKey::revision);

    private final TreeMap<HardwareModelKey, HardwareModel> models = new TreeMap<>(KEY_ORDER);

    public static HardwareModelRegistry withBuiltins() {
        HardwareModelRegistry registry = new HardwareModelRegistry();
        for (HardwareModel model : HardwareModels.builtins()) {
            registry.registerBuiltIn(model);
        }
        return registry;
    }

    public void register(HardwareModel model) {
        registerExternal(model);
    }

    private void registerInternal(HardwareModel model) {
        Objects.requireNonNull(model, "model");
        HardwareValidationResult validation = HardwareModelValidator.validate(model);
        if (!validation.valid()) {
            throw new HardwareModelDefinitionException(validation.diagnostics());
        }
        if (models.size() >= MAX_MODELS || models.containsKey(model.key())
                || models.keySet().stream().filter(key -> key.modelId().equals(model.modelId())).count()
                >= MAX_REVISIONS_PER_MODEL) {
            throw new HardwareModelDefinitionException("DUPLICATE_OR_EXCESSIVE_MODEL",
                    "Duplicate model key or registry capacity exceeded");
        }
        models.put(model.key(), model);
    }

    public void registerBuiltIn(HardwareModel model) {
        requireOrigin(model, HardwareModelOrigin.BUILT_IN);
        registerInternal(model);
    }

    public void registerExternal(HardwareModel model) {
        Objects.requireNonNull(model, "model");
        if (model.origin() == HardwareModelOrigin.BUILT_IN) {
            throw new HardwareModelDefinitionException("ORIGIN_MISMATCH",
                    "Built-in models must use registerBuiltIn");
        }
        registerInternal(model);
    }

    public Optional<HardwareModel> find(HardwareModelKey key) {
        return Optional.ofNullable(models.get(Objects.requireNonNull(key, "key")));
    }

    public Optional<HardwareModel> find(String modelId, int revision) {
        return find(new HardwareModelKey(modelId, revision));
    }

    public Optional<HardwareModel> findLatest(String modelId) {
        return models.keySet().stream().filter(key -> key.modelId().equals(modelId))
                .max(Comparator.comparingInt(HardwareModelKey::revision)).map(models::get);
    }

    public Optional<HardwareModel> findLatestActive(String modelId) {
        return models.keySet().stream().filter(key -> key.modelId().equals(modelId))
                .filter(key -> !models.get(key).obsolete()).max(Comparator.comparingInt(HardwareModelKey::revision))
                .map(models::get);
    }

    public List<HardwareModel> models() {
        return List.copyOf(models.values());
    }

    public List<HardwareModel> models(String modelId) {
        return models.keySet().stream().filter(key -> key.modelId().equals(modelId)).map(models::get).toList();
    }

    public HardwareModelResolution resolve(HardwareModelKey key) {
        Objects.requireNonNull(key, "key");
        List<HardwareModel> revisions = models(key.modelId());
        if (revisions.isEmpty()) {
            return HardwareModelResolution.unresolved(HardwareModelReferenceStatus.UNKNOWN_MODEL,
                    "Unknown hardware model: " + key.modelId());
        }
        HardwareModel model = models.get(key);
        if (model == null) {
            String available = revisions.stream().map(HardwareModel::revision).map(String::valueOf)
                    .collect(Collectors.joining(","));
            return HardwareModelResolution.unresolved(HardwareModelReferenceStatus.UNSUPPORTED_REVISION,
                    "Unsupported revision " + key.revision() + " for " + key.modelId() + "; available: " + available);
        }
        return model.obsolete() ? HardwareModelResolution.obsolete(model) : HardwareModelResolution.resolved(model);
    }

    public HardwareModelResolution resolve(String modelId, int revision) {
        return resolve(new HardwareModelKey(modelId, revision));
    }

    private static void requireOrigin(HardwareModel model, HardwareModelOrigin expected) {
        Objects.requireNonNull(model, "model");
        if (model.origin() != expected) {
            throw new HardwareModelDefinitionException("ORIGIN_MISMATCH",
                    "Model origin does not match the registration channel");
        }
    }
}
