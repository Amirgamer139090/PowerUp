package dev.powerup.language;

import dev.powerup.language.ast.Ast;
import java.util.Objects;

public record BindingReference(Ast.Name node, int symbolId, int scopeId,
                               AccessCategory category, BindingRole role) {
    public BindingReference {
        node = Objects.requireNonNull(node, "node");
        if (symbolId < 0) {
            throw new IllegalArgumentException("symbolId must be non-negative");
        }
        if (scopeId < 0) {
            throw new IllegalArgumentException("scopeId must be non-negative");
        }
        category = Objects.requireNonNull(category, "category");
        role = Objects.requireNonNull(role, "role");
    }

    public String name() {
        return node.name();
    }

    public SourceLocation location() {
        return node.location();
    }
}
