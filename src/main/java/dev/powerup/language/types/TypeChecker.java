package dev.powerup.language.types;

import dev.powerup.language.SourceLocation;
import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Conservative static type checker for the Power Up! language.
 *
 * The checker distinguishes definite type errors from unknown/dynamic
 * information. When it cannot prove a type mismatch, it preserves dynamic
 * behavior rather than rejecting valid programs.
 */
public final class TypeChecker {
    private final List<TypeCheckDiagnostic> diagnostics = new ArrayList<>();
    private final Map<String, TypeDescriptor> functionSignatures = new HashMap<>();
    private TypeDescriptor currentReturnType = TypeDescriptor.unknown();

    public static TypeCheckResult check(Program program) {
        TypeChecker checker = new TypeChecker();
        checker.checkProgram(program);
        return new TypeCheckResult(List.copyOf(checker.diagnostics));
    }

    private void checkProgram(Program program) {
        collectFunctionSignatures(program.statements());
        checkStatements(program.statements(), new HashMap<>());
    }

    private void collectFunctionSignatures(List<Statement> statements) {
        for (Statement statement : statements) {
            if (statement instanceof FunctionDefinition func) {
                List<TypeDescriptor> paramTypes = new ArrayList<>();
                for (Optional<TypeExpr> ann : func.parameterAnnotations()) {
                    paramTypes.add(ann.map(TypeResolver::resolve)
                            .map(TypeResolver.TypeResolutionResult::descriptor)
                            .orElse(TypeDescriptor.unknown()));
                }
                TypeDescriptor returnType = func.returnAnnotation()
                        .map(TypeResolver::resolve)
                        .map(TypeResolver.TypeResolutionResult::descriptor)
                        .orElse(TypeDescriptor.unknown());
                functionSignatures.put(func.name().name(),
                        new TypeDescriptor.Function(paramTypes, returnType));
            }
        }
    }

    private void checkStatements(List<Statement> statements, Map<String, TypeDescriptor> scope) {
        for (Statement statement : statements) {
            checkStatement(statement, scope);
        }
    }

    private void checkStatement(Statement statement, Map<String, TypeDescriptor> scope) {
        switch (statement) {
            case Assignment assignment -> checkAssignment(assignment, scope);
            case FunctionDefinition func -> checkFunction(func, scope);
            case ExpressionStatement exprStmt -> checkExpression(exprStmt.expression(), scope);
            case IfStatement ifStmt -> {
                checkExpression(ifStmt.condition(), scope);
                checkStatements(ifStmt.thenBody(), new HashMap<>(scope));
                for (ElifBranch branch : ifStmt.elifBranches()) {
                    checkExpression(branch.condition(), scope);
                    checkStatements(branch.body(), new HashMap<>(scope));
                }
                checkStatements(ifStmt.elseBody(), new HashMap<>(scope));
            }
            case WhileStatement whileStmt -> {
                checkExpression(whileStmt.condition(), scope);
                checkStatements(whileStmt.body(), new HashMap<>(scope));
            }
            case ForStatement forStmt -> {
                checkExpression(forStmt.iterable(), scope);
                Map<String, TypeDescriptor> bodyScope = new HashMap<>(scope);
                bodyScope.put(forStmt.target().name(), TypeDescriptor.unknown());
                checkStatements(forStmt.body(), bodyScope);
            }
            case ReturnStatement returnStmt -> checkReturn(returnStmt, scope);
            case TryStatement tryStmt -> {
                checkStatements(tryStmt.body(), new HashMap<>(scope));
                for (ExceptClause handler : tryStmt.handlers()) {
                    checkStatements(handler.body(), new HashMap<>(scope));
                }
                checkStatements(tryStmt.elseBody(), new HashMap<>(scope));
                checkStatements(tryStmt.finallyBody(), new HashMap<>(scope));
            }
            case RaiseStatement raiseStmt -> checkExpression(raiseStmt.value(), scope);
            default -> {
            }
        }
    }

    private void checkAssignment(Assignment assignment, Map<String, TypeDescriptor> scope) {
        TypeDescriptor valueType = inferExpression(assignment.value(), scope);
        if (assignment.annotation().isPresent()) {
            TypeResolver.TypeResolutionResult resolved =
                    TypeResolver.resolve(assignment.annotation().orElseThrow());
            for (TypeResolver.TypeResolutionDiagnostic diag : resolved.diagnostics()) {
                report(diag.location(), diag.code(), diag.message());
            }
            TypeDescriptor declaredType = resolved.descriptor();
            if (!declaredType.isUnknown() && !valueType.isUnknown()
                    && !declaredType.isAssignableFrom(valueType)) {
                report(assignment.target().location(), "TYPE_MISMATCH",
                        "Cannot assign " + valueType.displayName() + " to variable of type "
                                + declaredType.displayName());
            }
            scope.put(assignment.target().name(), declaredType);
        } else {
            scope.put(assignment.target().name(), valueType);
        }
    }

    private void checkFunction(FunctionDefinition func, Map<String, TypeDescriptor> scope) {
        Map<String, TypeDescriptor> funcScope = new HashMap<>(scope);
        for (int i = 0; i < func.parameters().size(); i++) {
            String paramName = func.parameters().get(i).name();
            TypeDescriptor paramType = func.parameterAnnotations().get(i)
                    .map(TypeResolver::resolve)
                    .map(TypeResolver.TypeResolutionResult::descriptor)
                    .orElse(TypeDescriptor.unknown());
            funcScope.put(paramName, paramType);
        }

        TypeDescriptor previousReturnType = currentReturnType;
        if (func.returnAnnotation().isPresent()) {
            TypeResolver.TypeResolutionResult resolved =
                    TypeResolver.resolve(func.returnAnnotation().orElseThrow());
            for (TypeResolver.TypeResolutionDiagnostic diag : resolved.diagnostics()) {
                report(diag.location(), diag.code(), diag.message());
            }
            currentReturnType = resolved.descriptor();
        } else {
            currentReturnType = TypeDescriptor.unknown();
        }

        checkStatements(func.body(), funcScope);

        if (!currentReturnType.isUnknown()
                && !currentReturnType.isAssignableFrom(TypeDescriptor.noneType())
                && !func.body().isEmpty()
                && canCompleteNormally(func.body().getLast())) {
            report(func.body().getLast().location(), "RETURN_TYPE_MISMATCH",
                    "Function may return None implicitly but expected "
                            + currentReturnType.displayName());
        }
        currentReturnType = previousReturnType;
    }

    private boolean canCompleteNormally(Statement stmt) {
        return switch (stmt) {
            case ReturnStatement ignored -> false;
            case RaiseStatement ignored -> false;
            case IfStatement ifStmt -> {
                boolean thenCompletes = ifStmt.thenBody().isEmpty()
                        || canCompleteNormally(ifStmt.thenBody().getLast());
                if (ifStmt.elseBody().isEmpty()) {
                    yield true;
                }
                boolean elseCompletes = canCompleteNormally(ifStmt.elseBody().getLast());
                boolean elifCompletes = ifStmt.elifBranches().stream().anyMatch(b ->
                        b.body().isEmpty() || canCompleteNormally(b.body().getLast()));
                yield thenCompletes || elseCompletes || elifCompletes;
            }
            case WhileStatement whileStmt -> {
                if (whileStmt.condition() instanceof Literal lit
                        && lit.kind() == LiteralKind.TRUE) {
                    yield false;
                }
                yield true;
            }
            default -> true;
        };
    }

    private void checkReturn(ReturnStatement returnStmt, Map<String, TypeDescriptor> scope) {
        if (currentReturnType.isUnknown()) {
            if (returnStmt.value().isPresent()) {
                checkExpression(returnStmt.value().orElseThrow(), scope);
            }
            return;
        }
        if (returnStmt.value().isEmpty()) {
            // Implicit return of None
            if (!currentReturnType.isAssignableFrom(TypeDescriptor.noneType())
                    && !currentReturnType.isUnknown()) {
                report(returnStmt.location(), "RETURN_TYPE_MISMATCH",
                        "Function returns None but expected " + currentReturnType.displayName());
            }
            return;
        }
        TypeDescriptor valueType = inferExpression(returnStmt.value().orElseThrow(), scope);
        if (!valueType.isUnknown() && !currentReturnType.isAssignableFrom(valueType)) {
            report(returnStmt.location(), "RETURN_TYPE_MISMATCH",
                    "Function returns " + valueType.displayName() + " but expected "
                            + currentReturnType.displayName());
        }
    }

    private TypeDescriptor inferExpression(Expression expr, Map<String, TypeDescriptor> scope) {
        return switch (expr) {
            case Literal literal -> switch (literal.kind()) {
                case INTEGER -> TypeDescriptor.intType();
                case FLOAT -> TypeDescriptor.floatType();
                case STRING -> TypeDescriptor.strType();
                case TRUE, FALSE -> TypeDescriptor.boolType();
                case NONE -> TypeDescriptor.noneType();
            };
            case Name name -> scope.getOrDefault(name.name(), TypeDescriptor.unknown());
            case ListLiteral list -> {
                TypeDescriptor elementType = TypeDescriptor.unknown();
                for (Expression element : list.elements()) {
                    TypeDescriptor t = inferExpression(element, scope);
                    if (!t.isUnknown()) {
                        elementType = t;
                        break;
                    }
                }
                yield TypeDescriptor.listOf(elementType);
            }
            case DictLiteral dict -> TypeDescriptor.dictOf(TypeDescriptor.unknown(), TypeDescriptor.unknown());
            case BinaryExpression binary -> inferBinary(binary, scope);
            case UnaryExpression unary -> inferUnary(unary, scope);
            case FunctionCall call -> inferCall(call, scope);
            default -> TypeDescriptor.unknown();
        };
    }

    private TypeDescriptor inferUnary(UnaryExpression unary, Map<String, TypeDescriptor> scope) {
        TypeDescriptor operand = inferExpression(unary.operand(), scope);
        return switch (unary.operator()) {
            case NOT -> TypeDescriptor.boolType();
            case PLUS, MINUS -> operand.isUnknown() ? TypeDescriptor.unknown() : operand;
        };
    }

    private TypeDescriptor inferBinary(BinaryExpression binary, Map<String, TypeDescriptor> scope) {
        TypeDescriptor left = inferExpression(binary.left(), scope);
        TypeDescriptor right = inferExpression(binary.right(), scope);
        return switch (binary.operator()) {
            case PLUS, MINUS, STAR, SLASH, SLASH_SLASH, PERCENT, STAR_STAR -> {
                if (left.isUnknown() || right.isUnknown()) {
                    yield TypeDescriptor.unknown();
                }
                if (left instanceof TypeDescriptor.Primitive lp && right instanceof TypeDescriptor.Primitive rp) {
                    if (lp.kind() == TypeDescriptor.PrimitiveKind.FLOAT
                            || rp.kind() == TypeDescriptor.PrimitiveKind.FLOAT) {
                        yield TypeDescriptor.floatType();
                    }
                    if (lp.kind() == TypeDescriptor.PrimitiveKind.INT
                            && rp.kind() == TypeDescriptor.PrimitiveKind.INT) {
                        yield TypeDescriptor.intType();
                    }
                    // String concatenation
                    if (lp.kind() == TypeDescriptor.PrimitiveKind.STR
                            && binary.operator() == BinaryOperator.PLUS) {
                        yield TypeDescriptor.strType();
                    }
                }
                yield TypeDescriptor.unknown();
            }
            case OR, AND -> TypeDescriptor.boolType();
        };
    }

    private TypeDescriptor inferCall(FunctionCall call, Map<String, TypeDescriptor> scope) {
        if (call.callee() instanceof Name name) {
            TypeDescriptor sig = functionSignatures.get(name.name());
            if (sig instanceof TypeDescriptor.Function funcSig) {
                checkCallArguments(call, funcSig, scope);
                return funcSig.returnType();
            }
        }
        // Also check arguments even for unknown functions
        for (Expression arg : call.arguments()) {
            inferExpression(arg, scope);
        }
        for (KeywordArgument kw : call.keywords()) {
            inferExpression(kw.value(), scope);
        }
        return TypeDescriptor.unknown();
    }

    private void checkCallArguments(FunctionCall call, TypeDescriptor.Function sig,
            Map<String, TypeDescriptor> scope) {
        List<TypeDescriptor> paramTypes = sig.parameterTypes();
        List<Expression> args = call.arguments();

        // Check positional arguments
        int count = Math.min(paramTypes.size(), args.size());
        for (int i = 0; i < count; i++) {
            TypeDescriptor expected = paramTypes.get(i);
            if (expected.isUnknown()) {
                continue;
            }
            TypeDescriptor actual = inferExpression(args.get(i), scope);
            if (!actual.isUnknown() && !expected.isAssignableFrom(actual)) {
                report(args.get(i).location(), "ARGUMENT_TYPE_MISMATCH",
                        "Argument " + i + " expects " + expected.displayName() + " but got "
                                + actual.displayName());
            }
        }

        // Check keyword arguments
        for (KeywordArgument kw : call.keywords()) {
            inferExpression(kw.value(), scope);
            // TODO: match keyword names to parameter names for precise checking
        }
    }

    private void checkExpression(Expression expr, Map<String, TypeDescriptor> scope) {
        inferExpression(expr, scope);
    }

    private void report(SourceLocation location, String code, String message) {
        diagnostics.add(new TypeCheckDiagnostic(location, code, message));
    }

    public record TypeCheckDiagnostic(SourceLocation location, String code, String message) {
    }

    public record TypeCheckResult(List<TypeCheckDiagnostic> diagnostics) {
        public boolean hasErrors() {
            return !diagnostics.isEmpty();
        }
    }
}
