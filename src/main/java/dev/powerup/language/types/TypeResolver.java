package dev.powerup.language.types;

import dev.powerup.language.SourceLocation;
import dev.powerup.language.ast.Ast.TypeExpr;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Resolves type expression AST nodes into immutable type descriptors.
 * Provides deterministic, bounded resolution with clear error reporting.
 */
public final class TypeResolver {
    private final List<TypeResolutionDiagnostic> diagnostics = new ArrayList<>();

    public static TypeResolutionResult resolve(TypeExpr expr) {
        TypeResolver resolver = new TypeResolver();
        TypeDescriptor descriptor = resolver.resolveExpr(expr);
        return new TypeResolutionResult(descriptor, List.copyOf(resolver.diagnostics));
    }

    public static TypeResolutionResult resolve(Optional<TypeExpr> expr) {
        if (expr.isEmpty()) {
            return new TypeResolutionResult(TypeDescriptor.unknown(), List.of());
        }
        return resolve(expr.orElseThrow());
    }

    private TypeDescriptor resolveExpr(TypeExpr expr) {
        return switch (expr.kind()) {
            case NAMED -> resolveNamed(expr);
            case LIST -> resolveList(expr);
            case DICT -> resolveDict(expr);
            case UNION -> resolveUnion(expr);
        };
    }

    private TypeDescriptor resolveNamed(TypeExpr expr) {
        String name = expr.name();
        Optional<TypeDescriptor.PrimitiveKind> primitive =
                TypeDescriptor.PrimitiveKind.fromName(name);
        if (primitive.isPresent()) {
            return TypeDescriptor.primitive(primitive.orElseThrow());
        }
        if (name.equals("None")) {
            return TypeDescriptor.noneType();
        }
        if (name.equals("bool") || name.equals("boolean")) {
            return TypeDescriptor.boolType();
        }
        if (name.equals("str") || name.equals("string")) {
            return TypeDescriptor.strType();
        }
        if (name.equals("int") || name.equals("integer")) {
            return TypeDescriptor.intType();
        }
        if (name.equals("float")) {
            return TypeDescriptor.floatType();
        }
        int lastDot = name.lastIndexOf('.');
        if (lastDot > 0 && lastDot < name.length() - 1) {
            String moduleName = name.substring(0, lastDot);
            String className = name.substring(lastDot + 1);
            return new TypeDescriptor.ClassRef(className, Optional.of(moduleName));
        }
        return new TypeDescriptor.ClassRef(name, Optional.empty());
    }

    private TypeDescriptor resolveList(TypeExpr expr) {
        if (expr.arguments().size() != 1) {
            report(expr.location(), "INVALID_TYPE_ARITY", "list type requires exactly one element type");
            return TypeDescriptor.unknown();
        }
        TypeDescriptor element = resolveExpr(expr.arguments().get(0));
        return TypeDescriptor.listOf(element);
    }

    private TypeDescriptor resolveDict(TypeExpr expr) {
        if (expr.arguments().size() != 2) {
            report(expr.location(), "INVALID_TYPE_ARITY", "dict type requires exactly two type arguments");
            return TypeDescriptor.unknown();
        }
        TypeDescriptor key = resolveExpr(expr.arguments().get(0));
        TypeDescriptor value = resolveExpr(expr.arguments().get(1));
        return TypeDescriptor.dictOf(key, value);
    }

    private TypeDescriptor resolveUnion(TypeExpr expr) {
        List<TypeDescriptor> members = new ArrayList<>();
        collectUnionMembers(expr, members, 0);
        if (members.isEmpty()) {
            report(expr.location(), "EMPTY_UNION", "Union type must have at least one member");
            return TypeDescriptor.unknown();
        }
        if (members.size() > TypeDescriptor.MAX_UNION_MEMBERS) {
            report(expr.location(), "UNION_TOO_LARGE",
                    "Union exceeds maximum of " + TypeDescriptor.MAX_UNION_MEMBERS + " members");
            return TypeDescriptor.unknown();
        }
        return new TypeDescriptor.Union(members);
    }

    private void collectUnionMembers(TypeExpr expr, List<TypeDescriptor> members, int depth) {
        if (depth > TypeDescriptor.MAX_NESTING_DEPTH) {
            report(expr.location(), "TYPE_NESTING_TOO_DEEP", "Type nesting exceeds maximum depth");
            return;
        }
        if (expr.kind() == TypeExpr.TypeExprKind.UNION) {
            for (TypeExpr arg : expr.arguments()) {
                collectUnionMembers(arg, members, depth + 1);
            }
        } else {
            members.add(resolveExpr(expr));
        }
    }

    private void report(SourceLocation location, String code, String message) {
        diagnostics.add(new TypeResolutionDiagnostic(location, code, message));
    }

    public record TypeResolutionDiagnostic(SourceLocation location, String code, String message) {
    }

    public record TypeResolutionResult(TypeDescriptor descriptor, List<TypeResolutionDiagnostic> diagnostics) {
        public boolean hasErrors() {
            return !diagnostics.isEmpty();
        }
    }
}
