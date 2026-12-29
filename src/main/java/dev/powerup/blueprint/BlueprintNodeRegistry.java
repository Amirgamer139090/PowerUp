package dev.powerup.blueprint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public final class BlueprintNodeRegistry {
    private final ConcurrentMap<String, BlueprintNodeTypeDefinition> definitions = new ConcurrentHashMap<>();

    public static BlueprintNodeRegistry withBuiltins() {
        BlueprintNodeRegistry registry = new BlueprintNodeRegistry();
        for (BlueprintNodeTypeDefinition definition : BlueprintBuiltinNodes.definitions()) {
            registry.register(definition);
        }
        return registry;
    }

    public void register(BlueprintNodeTypeDefinition definition) {
        Objects.requireNonNull(definition, "definition");
        String typeId = definition.typeId().value();
        if (definitions.putIfAbsent(typeId, definition) != null) {
            throw new IllegalArgumentException("Duplicate node type identifier: " + typeId);
        }
    }

    public Optional<BlueprintNodeTypeDefinition> lookup(String typeId) {
        if (!BlueprintTypeIdentifier.isValid(typeId, 256)) {
            return Optional.empty();
        }
        return Optional.ofNullable(definitions.get(typeId));
    }

    public Optional<BlueprintNodeTypeDefinition> lookup(String typeId, BlueprintVersion version) {
        if (version == null) {
            return Optional.empty();
        }
        return lookup(typeId).filter(definition -> definition.version().matches(version));
    }

    public boolean isVersionSupported(String typeId, BlueprintVersion version) {
        return lookup(typeId, version).isPresent();
    }

    public List<BlueprintNodeTypeDefinition> snapshot() {
        List<BlueprintNodeTypeDefinition> snapshot = new ArrayList<>(definitions.values());
        snapshot.sort(Comparator.comparing(definition -> definition.typeId().value()));
        return List.copyOf(snapshot);
    }

    public Map<String, BlueprintNodeTypeDefinition> snapshotMap() {
        return Collections.unmodifiableMap(new TreeMap<>(definitions));
    }

    public int size() {
        return definitions.size();
    }
}
