package dev.powerup.blueprint.editor;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record BlueprintEditorServiceResult(boolean success, String code, BlueprintGraphSnapshot snapshot,
                                           Optional<PbcModule> module, List<BlueprintDiagnostic> diagnostics) {
    public BlueprintEditorServiceResult {
        code = Objects.requireNonNull(code, "code");
        snapshot = Objects.requireNonNull(snapshot, "snapshot");
        module = Objects.requireNonNull(module, "module");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public static BlueprintEditorServiceResult success(BlueprintGraphSnapshot snapshot, Optional<PbcModule> module) {
        return new BlueprintEditorServiceResult(true, "OK", snapshot, module, List.of());
    }

    public static BlueprintEditorServiceResult failure(String code, BlueprintGraphSnapshot snapshot,
                                                        List<BlueprintDiagnostic> diagnostics) {
        return new BlueprintEditorServiceResult(false, code, snapshot, Optional.empty(), diagnostics);
    }

    public boolean isSuccess() {
        return success;
    }

    public Optional<PbcModule> moduleOrEmpty() {
        return module;
    }
}
