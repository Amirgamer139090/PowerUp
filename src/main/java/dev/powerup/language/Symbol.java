package dev.powerup.language;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

public record Symbol(int id, String name, int scopeId, SymbolKind kind,
                     List<SourceLocation> declarationLocations, boolean declared, boolean captured) {
    public Symbol {
        if (id < 0) {
            throw new IllegalArgumentException("id must be non-negative");
        }
        if (scopeId < 0) {
            throw new IllegalArgumentException("scopeId must be non-negative");
        }
        name = Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        kind = Objects.requireNonNull(kind, "kind");
        declarationLocations = List.copyOf(Objects.requireNonNull(declarationLocations, "declarationLocations"));
    }

    public OptionalInt cellId() {
        return captured ? OptionalInt.of(id) : OptionalInt.empty();
    }
}
