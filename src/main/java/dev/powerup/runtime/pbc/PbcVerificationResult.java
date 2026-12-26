package dev.powerup.runtime.pbc;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public record PbcVerificationResult(List<PbcDiagnostic> diagnostics, Set<Integer> generatorFunctions) {
    public PbcVerificationResult {
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
        generatorFunctions = Collections.unmodifiableSet(new TreeSet<>(
                Objects.requireNonNull(generatorFunctions, "generatorFunctions")));
    }

    public PbcVerificationResult(List<PbcDiagnostic> diagnostics) {
        this(diagnostics, Set.of());
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }

    public boolean isValid() {
        return diagnostics.isEmpty();
    }

    public Set<Integer> generatorFunctionIds() {
        return generatorFunctions;
    }

    public boolean isGeneratorFunction(int functionId) {
        return generatorFunctions.contains(functionId);
    }
}
