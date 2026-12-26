package dev.powerup.language;

import dev.powerup.language.ast.Ast;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public record Scope(int id, ScopeKind kind, OptionalInt parentId, SourceLocation location,
                    Optional<Ast.FunctionDefinition> function, List<Symbol> localSymbols,
                    List<Symbol> freeVariables, List<Symbol> capturedSymbols, List<Integer> childIds) {
    public Scope {
        if (id < 0) {
            throw new IllegalArgumentException("id must be non-negative");
        }
        kind = Objects.requireNonNull(kind, "kind");
        parentId = Objects.requireNonNull(parentId, "parentId");
        location = Objects.requireNonNull(location, "location");
        function = Objects.requireNonNull(function, "function");
        localSymbols = List.copyOf(Objects.requireNonNull(localSymbols, "localSymbols"));
        freeVariables = List.copyOf(Objects.requireNonNull(freeVariables, "freeVariables"));
        capturedSymbols = List.copyOf(Objects.requireNonNull(capturedSymbols, "capturedSymbols"));
        childIds = List.copyOf(Objects.requireNonNull(childIds, "childIds"));
    }

    public boolean isBuiltin() {
        return kind == ScopeKind.BUILTIN;
    }

    public boolean isModule() {
        return kind == ScopeKind.MODULE;
    }

    public boolean isFunction() {
        return kind == ScopeKind.FUNCTION;
    }

    public boolean isClass() {
        return kind == ScopeKind.CLASS;
    }

    public boolean isExecutable() {
        return isFunction() || isClass();
    }
}
