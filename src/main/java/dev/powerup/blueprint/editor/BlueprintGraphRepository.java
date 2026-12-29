package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintDiagnosticCodes;
import dev.powerup.blueprint.BlueprintGraph;
import dev.powerup.blueprint.BlueprintIdentifier;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class BlueprintGraphRepository {
    public static final String PREFIX = "blueprint";
    private final StorageBackend storage;
    private final BlueprintNodeRegistry registry;
    private final BlueprintGraphCodecLimits limits;

    public BlueprintGraphRepository(StorageBackend storage, BlueprintNodeRegistry registry) {
        this(storage, registry, BlueprintGraphCodecLimits.defaults());
    }

    public BlueprintGraphRepository(StorageBackend storage, BlueprintNodeRegistry registry,
                                    BlueprintGraphCodecLimits limits) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    public BlueprintGraphSnapshot load(String graphId) {
        StorageIdentifier id = identifier(graphId);
        byte[] encoded = storage.read(id);
        BlueprintGraph graph = BlueprintGraphCodec.decodeForEditing(encoded, limits, registry);
        var validation = dev.powerup.blueprint.BlueprintRegistryGraphValidator.validate(graph, registry);
        return new BlueprintGraphSnapshot(graph, storage.metadata(id).generation(), programName(graph),
                validation.diagnostics());
    }

    public BlueprintGraphSnapshot loadOrCreate(String graphId) {
        StorageIdentifier id = identifier(graphId);
        if (storage.exists(id)) {
            return load(graphId);
        }
        BlueprintGraph graph = BlueprintEditor.createDefault(graphId, registry).graph();
        return new BlueprintGraphSnapshot(graph, 0, programName(graph), List.of());
    }

    public BlueprintGraphSnapshot save(BlueprintGraph graph, long expectedRevision) {
        return save(graph, expectedRevision, false);
    }

    public BlueprintGraphSnapshot save(BlueprintGraph graph, long expectedRevision, boolean allowIncompleteDraft) {
        Objects.requireNonNull(graph, "graph");
        StorageIdentifier id = identifier(graph.id().value());
        long current = storage.exists(id) ? storage.metadata(id).generation() : 0;
        if (expectedRevision != current) {
            throw new StorageException("CONFLICT", "Blueprint graph revision is stale", id);
        }
        BlueprintValidationResultHolder validation = validate(graph);
        List<BlueprintDiagnostic> blocking = validation.diagnostics == null ? List.of()
                : validation.diagnostics.stream()
                        .filter(diagnostic -> !allowIncompleteDraft
                                || !diagnostic.code().equals(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING))
                        .toList();
        if (!blocking.isEmpty()) {
            throw new BlueprintGraphCodecException("GRAPH_VALIDATION_FAILED", "Blueprint graph is invalid", blocking);
        }
        byte[] encoded = BlueprintGraphCodec.encode(graph, limits);
        if (storage.exists(id)) {
            storage.atomicReplace(id, encoded, expectedRevision);
        } else {
            if (expectedRevision != 0) {
                throw new StorageException("CONFLICT", "Blueprint graph does not exist", id);
            }
            storage.write(id, encoded);
        }
        return load(graph.id().value());
    }

    public long revision(String graphId) {
        StorageIdentifier id = identifier(graphId);
        return storage.exists(id) ? storage.metadata(id).generation() : 0;
    }

    public List<BlueprintGraphSnapshot> list(int limit) {
        if (limit <= 0 || limit > 256) {
            throw new IllegalArgumentException("Invalid graph listing limit");
        }
        List<BlueprintGraphSnapshot> result = new ArrayList<>();
        for (var metadata : storage.list("data", PREFIX, null, limit)) {
            result.add(load(metadata.id().path().substring(PREFIX.length() + 1)));
        }
        return List.copyOf(result);
    }

    public boolean delete(String graphId) {
        return storage.delete(identifier(graphId));
    }

    public StorageIdentifier identifier(String graphId) {
        if (graphId == null || !BlueprintIdentifier.isValid(graphId, 64)) {
            throw new IllegalArgumentException("Invalid Blueprint graph identifier");
        }
        return StorageIdentifier.of("data", PREFIX + "/" + graphId);
    }

    private BlueprintValidationResultHolder validate(BlueprintGraph graph) {
        var result = dev.powerup.blueprint.BlueprintRegistryGraphValidator.validate(graph, registry);
        return new BlueprintValidationResultHolder(result.diagnostics());
    }

    private static String programName(BlueprintGraph graph) {
        return graph.metadata().entries().getOrDefault(BlueprintEditor.PROGRAM_NAME_KEY, graph.id().value());
    }

    private record BlueprintValidationResultHolder(List<BlueprintDiagnostic> diagnostics) {
    }
}
