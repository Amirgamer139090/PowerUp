package dev.powerup.hardware.desktop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

public final class DesktopPlatformCatalog {
    private static final Comparator<DesktopPlatformKey> KEY_ORDER = Comparator
            .comparing(DesktopPlatformKey::platformId).thenComparingInt(DesktopPlatformKey::revision);
    private final TreeMap<DesktopPlatformKey, DesktopPlatformDefinition> definitions = new TreeMap<>(KEY_ORDER);

    public static DesktopPlatformCatalog withBuiltins() {
        DesktopPlatformCatalog catalog = new DesktopPlatformCatalog();
        for (DesktopPlatformDefinition definition : DesktopPlatforms.builtins()) {
            catalog.registerBuiltIn(definition);
        }
        return catalog;
    }

    public void register(DesktopPlatformDefinition definition) {
        registerExternal(definition);
    }

    public void registerBuiltIn(DesktopPlatformDefinition definition) {
        requireOrigin(definition, DesktopPlatformOrigin.BUILT_IN);
        registerInternal(definition);
    }

    public void registerExternal(DesktopPlatformDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        if (definition.origin() == DesktopPlatformOrigin.BUILT_IN) {
            throw new DesktopException("ORIGIN_MISMATCH", "Built-in platforms require the built-in registration channel");
        }
        registerInternal(definition);
    }

    private void registerInternal(DesktopPlatformDefinition definition) {
        if (definitions.containsKey(definition.key())
                || definitions.size() >= DesktopLimits.MAX_PLATFORMS
                || definitions.keySet().stream().filter(key -> key.platformId().equals(definition.key().platformId())).count()
                >= DesktopLimits.MAX_PLATFORM_REVISIONS) {
            throw new DesktopException("DUPLICATE_OR_EXCESSIVE_PLATFORM", "Duplicate platform or catalog capacity exceeded");
        }
        definitions.put(definition.key(), definition);
    }

    public Optional<DesktopPlatformDefinition> find(DesktopPlatformKey key) {
        return Optional.ofNullable(definitions.get(Objects.requireNonNull(key, "key")));
    }

    public DesktopPlatformResolution resolve(DesktopPlatformKey key) {
        Objects.requireNonNull(key, "key");
        List<DesktopPlatformDefinition> revisions = definitions(key.platformId());
        if (revisions.isEmpty()) {
            return DesktopPlatformResolution.unresolved(DesktopPlatformReferenceStatus.UNKNOWN_PLATFORM,
                    "Unknown desktop platform: " + key.platformId());
        }
        DesktopPlatformDefinition definition = definitions.get(key);
        if (definition == null) {
            String available = revisions.stream().map(value -> Integer.toString(value.key().revision()))
                    .collect(Collectors.joining(","));
            return DesktopPlatformResolution.unresolved(DesktopPlatformReferenceStatus.UNSUPPORTED_REVISION,
                    "Unsupported desktop platform revision " + key.revision() + "; available: " + available);
        }
        if (definition.obsolete()) {
            return new DesktopPlatformResolution(DesktopPlatformReferenceStatus.OBSOLETE_PLATFORM,
                    Optional.of(definition), "Desktop platform revision is obsolete");
        }
        return DesktopPlatformResolution.resolved(definition);
    }

    public List<DesktopPlatformDefinition> definitions() {
        return List.copyOf(new ArrayList<>(definitions.values()));
    }

    public List<DesktopPlatformDefinition> definitions(String platformId) {
        return definitions.keySet().stream().filter(key -> key.platformId().equals(platformId))
                .map(definitions::get).toList();
    }

    public int size() {
        return definitions.size();
    }

    private static void requireOrigin(DesktopPlatformDefinition definition, DesktopPlatformOrigin expected) {
        Objects.requireNonNull(definition, "definition");
        if (definition.origin() != expected) {
            throw new DesktopException("ORIGIN_MISMATCH", "Desktop platform origin does not match the registration channel");
        }
    }
}
