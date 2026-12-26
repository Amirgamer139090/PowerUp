package dev.powerup.language;

import java.util.List;
import java.util.Objects;

public record ResolutionResult(Scope moduleScope, List<Scope> scopes, List<Symbol> symbols,
                               List<BindingReference> references, List<ResolutionDiagnostic> diagnostics) {
    public ResolutionResult {
        moduleScope = Objects.requireNonNull(moduleScope, "moduleScope");
        scopes = List.copyOf(Objects.requireNonNull(scopes, "scopes"));
        symbols = List.copyOf(Objects.requireNonNull(symbols, "symbols"));
        references = List.copyOf(Objects.requireNonNull(references, "references"));
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }

    public Scope scope(int id) {
        return scopes.stream()
                .filter(scope -> scope.id() == id)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown scope ID: " + id));
    }

    public Symbol symbol(int id) {
        return symbols.stream()
                .filter(symbol -> symbol.id() == id)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown symbol ID: " + id));
    }

    public List<BindingReference> referencesInScope(int scopeId) {
        return references.stream()
                .filter(reference -> reference.scopeId() == scopeId)
                .toList();
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }

    public boolean isValid() {
        return diagnostics.isEmpty();
    }
}
