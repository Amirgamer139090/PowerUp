package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class DiagnosticCollector {
    private static final Comparator<PbcDiagnostic> ORDER = Comparator
            .comparingInt(PbcDiagnostic::functionId)
            .thenComparingLong(PbcDiagnostic::offset)
            .thenComparing(PbcDiagnostic::code)
            .thenComparing(PbcDiagnostic::message);

    private final Set<PbcDiagnostic> diagnostics = new HashSet<>();

    void report(String code, String message, int functionId, long offset) {
        diagnostics.add(new PbcDiagnostic(code, message, functionId, offset));
    }

    int size() {
        return diagnostics.size();
    }

    PbcVerificationResult result() {
        return result(Set.of());
    }

    PbcVerificationResult result(Set<Integer> generatorFunctions) {
        List<PbcDiagnostic> ordered = new ArrayList<>(diagnostics);
        ordered.sort(ORDER);
        return new PbcVerificationResult(ordered, generatorFunctions);
    }
}
