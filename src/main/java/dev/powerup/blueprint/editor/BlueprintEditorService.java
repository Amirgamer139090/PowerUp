package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintCompilationResult;
import dev.powerup.blueprint.BlueprintCompiler;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintGraph;
import dev.powerup.blueprint.BlueprintIdentifier;
import dev.powerup.blueprint.BlueprintMetadata;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintVersion;
import dev.powerup.compiler.CompilationDiagnostic;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.storage.StorageException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class BlueprintEditorService {
    public static final String STALE_REVISION = "BLUEPRINT_EDITOR_STALE_REVISION";
    public static final String INVALID_GRAPH = "BLUEPRINT_EDITOR_INVALID_GRAPH";
    public static final String COMPILATION_FAILED = "BLUEPRINT_EDITOR_COMPILATION_FAILED";
    public static final String STORAGE_FAILED = "BLUEPRINT_EDITOR_STORAGE_FAILED";
    public static final String INVALID_PROGRAM_NAME = "BLUEPRINT_EDITOR_INVALID_PROGRAM_NAME";
    private final BlueprintGraphRepository repository;
    private final BlueprintNodeRegistry registry;
    private final BlueprintEditorLimits limits;

    public BlueprintEditorService(BlueprintGraphRepository repository, BlueprintNodeRegistry registry) {
        this(repository, registry, BlueprintEditorLimits.defaults());
    }

    public BlueprintEditorService(BlueprintGraphRepository repository, BlueprintNodeRegistry registry,
                                  BlueprintEditorLimits limits) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    public BlueprintEditorServiceResult open(String graphId) {
        try {
            return BlueprintEditorServiceResult.success(repository.loadOrCreate(graphId), Optional.empty());
        } catch (RuntimeException error) {
            return failure("OPEN_FAILED", graphId, List.of(diagnostic("OPEN_FAILED", error)));
        }
    }

    public BlueprintEditorServiceResult update(String graphId, long expectedRevision, byte[] graphBytes,
                                                String programName, boolean compile) {
        BlueprintGraphSnapshot current;
        try {
            current = repository.loadOrCreate(graphId);
        } catch (RuntimeException error) {
            return failure("OPEN_FAILED", graphId, List.of(diagnostic("OPEN_FAILED", error)));
        }
        if (expectedRevision != current.revision()) {
            return BlueprintEditorServiceResult.failure(STALE_REVISION, current,
                    List.of(new BlueprintDiagnostic(STALE_REVISION, "Blueprint graph revision is stale",
                            "expected=" + expectedRevision + ";actual=" + current.revision())));
        }
        if (graphBytes == null || graphBytes.length == 0 || graphBytes.length > limits.maxGraphBytes()) {
            return BlueprintEditorServiceResult.failure(INVALID_GRAPH, current, List.of(new BlueprintDiagnostic(
                    INVALID_GRAPH, "Blueprint graph payload is empty or exceeds its byte limit", "graph")));
        }
        final BlueprintGraph decoded;
        try {
            decoded = compile ? BlueprintGraphCodec.decode(graphBytes, registry)
                    : BlueprintGraphCodec.decodeForEditing(graphBytes, registry);
        } catch (BlueprintGraphCodecException error) {
            return BlueprintEditorServiceResult.failure(INVALID_GRAPH, current, error.diagnostics());
        } catch (RuntimeException error) {
            return BlueprintEditorServiceResult.failure(INVALID_GRAPH, current,
                    List.of(diagnostic(INVALID_GRAPH, error)));
        }
        if (!decoded.id().value().equals(graphId)) {
            return BlueprintEditorServiceResult.failure(INVALID_GRAPH, current, List.of(new BlueprintDiagnostic(
                    INVALID_GRAPH, "Graph identity does not match the computer-owned graph", "graph")));
        }
        final BlueprintGraph named;
        try {
            named = withProgramName(decoded, programName);
        } catch (RuntimeException error) {
            return BlueprintEditorServiceResult.failure(INVALID_PROGRAM_NAME, current,
                    List.of(diagnostic(INVALID_PROGRAM_NAME, error)));
        }
        var validation = dev.powerup.blueprint.BlueprintRegistryGraphValidator.validate(named, registry);
        List<BlueprintDiagnostic> blocking = validation.diagnostics().stream()
                .filter(diagnostic -> compile
                        || !diagnostic.code().equals(dev.powerup.blueprint.BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING))
                .toList();
        if (!blocking.isEmpty()) {
            return BlueprintEditorServiceResult.failure(INVALID_GRAPH, current, blocking);
        }
        Optional<PbcModule> module = Optional.empty();
        if (compile) {
            BlueprintCompilationResult blueprint = BlueprintCompiler.compile(named, registry);
            if (!blueprint.isSuccess()) {
                return BlueprintEditorServiceResult.failure(COMPILATION_FAILED, current, blueprint.diagnostics());
            }
            CompilationResult compiled = Compiler.compile(blueprint.programOrThrow());
            if (!compiled.isSuccess()) {
                return BlueprintEditorServiceResult.failure(COMPILATION_FAILED, current, convert(compiled.diagnostics()));
            }
            PbcModule candidate = compiled.moduleOrThrow();
            PbcVerificationResult verification = PbcVerifier.verify(candidate);
            if (!verification.isValid()) {
                return BlueprintEditorServiceResult.failure(COMPILATION_FAILED, current,
                        convertPbc(verification.diagnostics()));
            }
            module = Optional.of(candidate);
        }
        try {
            BlueprintGraphSnapshot saved = repository.save(named, expectedRevision, !compile);
            return BlueprintEditorServiceResult.success(saved, module);
        } catch (StorageException error) {
            if ("CONFLICT".equals(error.code())) {
                return BlueprintEditorServiceResult.failure(STALE_REVISION, current, List.of(diagnostic(STALE_REVISION, error)));
            }
            return BlueprintEditorServiceResult.failure(STORAGE_FAILED, current, List.of(diagnostic(STORAGE_FAILED, error)));
        } catch (RuntimeException error) {
            return BlueprintEditorServiceResult.failure(STORAGE_FAILED, current, List.of(diagnostic(STORAGE_FAILED, error)));
        }
    }

    public BlueprintEditorServiceResult reset(String graphId, long expectedRevision) {
        BlueprintGraphSnapshot current;
        try {
            current = repository.loadOrCreate(graphId);
        } catch (RuntimeException error) {
            return failure("OPEN_FAILED", graphId, List.of(diagnostic("OPEN_FAILED", error)));
        }
        if (current.revision() != expectedRevision) {
            return BlueprintEditorServiceResult.failure(STALE_REVISION, current, List.of(new BlueprintDiagnostic(
                    STALE_REVISION, "Blueprint graph revision is stale", "graph")));
        }
        try {
            BlueprintGraph graph = BlueprintEditor.createDefault(graphId, registry).graph();
            return BlueprintEditorServiceResult.success(repository.save(graph, expectedRevision), Optional.empty());
        } catch (RuntimeException error) {
            return failure(STORAGE_FAILED, graphId, List.of(diagnostic(STORAGE_FAILED, error)));
        }
    }

    public BlueprintGraphSnapshot snapshot(String graphId) {
        return repository.loadOrCreate(graphId);
    }

    private BlueprintEditorServiceResult failure(String code, String graphId, List<BlueprintDiagnostic> diagnostics) {
        BlueprintGraphSnapshot snapshot;
        try {
            snapshot = repository.loadOrCreate(graphId);
        } catch (RuntimeException error) {
            snapshot = fallbackSnapshot(graphId, diagnostics);
        }
        return BlueprintEditorServiceResult.failure(code, snapshot, diagnostics);
    }

    private static BlueprintGraphSnapshot fallbackSnapshot(String graphId, List<BlueprintDiagnostic> diagnostics) {
        String safeId = BlueprintIdentifier.isValid(graphId, 64) ? graphId : "invalid-graph";
        BlueprintGraph graph = new BlueprintGraph(BlueprintIdentifier.of(safeId), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), List.of(), List.of());
        return new BlueprintGraphSnapshot(graph, 0, safeId, diagnostics);
    }

    private BlueprintGraph withProgramName(BlueprintGraph graph, String programName) {
        if (programName == null || programName.isBlank()
                || programName.length() > limits.maxProgramNameLength() || containsControl(programName)) {
            throw new IllegalArgumentException("Invalid Blueprint program name");
        }
        Map<String, String> entries = new LinkedHashMap<>(graph.metadata().entries());
        entries.put(BlueprintEditor.PROGRAM_NAME_KEY, programName);
        return new BlueprintGraph(graph.id(), graph.version(), new BlueprintMetadata(entries), graph.nodes(),
                graph.connections());
    }

    private static List<BlueprintDiagnostic> convert(List<CompilationDiagnostic> diagnostics) {
        List<BlueprintDiagnostic> result = new ArrayList<>();
        for (CompilationDiagnostic diagnostic : diagnostics) {
            result.add(new BlueprintDiagnostic(diagnostic.code(), diagnostic.message(),
                    "location=" + diagnostic.location().offset() + ":" + diagnostic.location().line() + ":"
                            + diagnostic.location().column()));
        }
        return List.copyOf(result);
    }

    private static List<BlueprintDiagnostic> convertPbc(dev.powerup.runtime.pbc.PbcDiagnostic[] diagnostics) {
        return convertPbc(java.util.Arrays.asList(diagnostics));
    }

    private static List<BlueprintDiagnostic> convertPbc(List<dev.powerup.runtime.pbc.PbcDiagnostic> diagnostics) {
        List<BlueprintDiagnostic> result = new ArrayList<>();
        for (dev.powerup.runtime.pbc.PbcDiagnostic diagnostic : diagnostics) {
            result.add(new BlueprintDiagnostic(diagnostic.code(), diagnostic.message(),
                    "function=" + diagnostic.functionId() + ";offset=" + diagnostic.offset()));
        }
        return List.copyOf(result);
    }

    private static BlueprintDiagnostic diagnostic(String code, RuntimeException error) {
        String detail = error instanceof StorageException storage ? storage.code() : error.getClass().getSimpleName();
        return new BlueprintDiagnostic(code, error.getMessage() == null ? detail : error.getMessage(), detail);
    }

    private static boolean containsControl(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }
}
