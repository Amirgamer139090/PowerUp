package dev.powerup.language.types;

import dev.powerup.language.SourceLocation;
import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Conservative static type checker for the Power Up! language.
 *
 * The checker distinguishes definite type errors from unknown/dynamic
 * information. When it cannot prove a type mismatch, it preserves dynamic
 * behavior rather than rejecting valid programs.
 */
public final class TypeChecker {
    private final List<TypeCheckDiagnostic> diagnostics = new ArrayList<>();
    private final Map<String, FuncSig> functionSignatures = new HashMap<>();
    private final Map<String, ClassInfo> classInfos = new HashMap<>();
    private TypeDescriptor currentReturnType = TypeDescriptor.unknown();

    private record FuncSig(List<String> paramNames, List<ParameterKind> paramKinds,
                           List<TypeDescriptor> paramTypes, List<Boolean> hasDefaults,
                           TypeDescriptor returnType) {
    }

    private record ClassInfo(String name, Optional<String> baseName,
                             Map<String, FuncSig> methods) {
    }

    public static TypeCheckResult check(Program program) {
        TypeChecker checker = new TypeChecker();
        checker.checkProgram(program);
        return new TypeCheckResult(List.copyOf(checker.diagnostics));
    }

    private void checkProgram(Program program) {
        collectFunctionSignatures(program.statements());
        collectClassInfos(program.statements());
        checkStatements(program.statements(), new HashMap<>());
        checkMethodOverrides();
    }

    private void collectFunctionSignatures(List<Statement> statements) {
        for (Statement statement : statements) {
            if (statement instanceof FunctionDefinition func) {
                functionSignatures.put(func.name().name(), buildFuncSig(func));
            }
        }
    }

    private void collectClassInfos(List<Statement> statements) {
        for (Statement statement : statements) {
            if (statement instanceof ClassDefinition classDef) {
                Map<String, FuncSig> methods = new HashMap<>();
                for (ClassItem item : classDef.items()) {
                    if (item instanceof MethodDefinition method) {
                        methods.put(method.function().name().name(),
                                buildFuncSig(method.function()));
                    }
                }
                String baseName = classDef.base().isPresent()
                        && classDef.base().orElseThrow() instanceof Name baseNameExpr
                        ? baseNameExpr.name() : null;
                classInfos.put(classDef.name().name(),
                        new ClassInfo(classDef.name().name(), Optional.ofNullable(baseName), methods));
            }
        }
    }

    private FuncSig buildFuncSig(FunctionDefinition func) {
        List<String> paramNames = new ArrayList<>();
        List<ParameterKind> paramKinds = new ArrayList<>();
        List<TypeDescriptor> paramTypes = new ArrayList<>();
        List<Boolean> hasDefaults = new ArrayList<>();
        for (int i = 0; i < func.parameters().size(); i++) {
            paramNames.add(func.parameters().get(i).name());
            paramKinds.add(i < func.parameterKinds().size()
                    ? func.parameterKinds().get(i) : ParameterKind.POSITIONAL_OR_KEYWORD);
            paramTypes.add(func.parameterAnnotations().get(i)
                    .map(TypeResolver::resolve)
                    .map(TypeResolver.TypeResolutionResult::descriptor)
                    .orElse(TypeDescriptor.unknown()));
            hasDefaults.add(i < func.defaults().size() && func.defaults().get(i).isPresent());
        }
        TypeDescriptor returnType = func.returnAnnotation()
                .map(TypeResolver::resolve)
                .map(TypeResolver.TypeResolutionResult::descriptor)
                .orElse(TypeDescriptor.unknown());
        return new FuncSig(paramNames, paramKinds, paramTypes, hasDefaults, returnType);
    }

    private void checkMethodOverrides() {
        for (ClassInfo classInfo : classInfos.values()) {
            if (classInfo.baseName().isEmpty()) {
                continue;
            }
            String baseName = classInfo.baseName().orElseThrow();
            ClassInfo baseInfo = classInfos.get(baseName);
            if (baseInfo == null) {
                continue; // Base class not in same module — cannot check
            }
            for (Map.Entry<String, FuncSig> entry : classInfo.methods().entrySet()) {
                String methodName = entry.getKey();
                // Constructors can have different signatures in subclasses
                if (methodName.equals("__init__")) {
                    continue;
                }
                FuncSig childSig = entry.getValue();
                FuncSig baseSig = findMethodInHierarchy(baseInfo, methodName);
                if (baseSig == null) {
                    continue;
                }
                checkOverrideCompatibility(classInfo.name(), baseName, methodName, baseSig, childSig);
            }
        }
    }

    private FuncSig findMethodInHierarchy(ClassInfo classInfo, String methodName) {
        FuncSig sig = classInfo.methods().get(methodName);
        if (sig != null) {
            return sig;
        }
        if (classInfo.baseName().isPresent()) {
            ClassInfo baseInfo = classInfos.get(classInfo.baseName().orElseThrow());
            if (baseInfo != null) {
                return findMethodInHierarchy(baseInfo, methodName);
            }
        }
        return null;
    }

    private void checkOverrideCompatibility(String className, String baseName, String methodName,
            FuncSig baseSig, FuncSig childSig) {
        // Check return type compatibility (covariant: child return must be assignable to base return)
        if (!baseSig.returnType().isUnknown() && !childSig.returnType().isUnknown()
                && !baseSig.returnType().isAssignableFrom(childSig.returnType())) {
            report(new SourceLocation(0, 1, 1), "OVERRIDE_RETURN_TYPE_MISMATCH",
                    "Method '" + methodName + "' in class '" + className + "' overrides '" + baseName
                            + "' but return type " + childSig.returnType().displayName()
                            + " is not assignable to base return type "
                            + baseSig.returnType().displayName());
        }
        // Check parameter count compatibility
        int baseCount = (int) baseSig.paramKinds().stream()
                .filter(k -> k != ParameterKind.VARIADIC_POSITIONAL
                        && k != ParameterKind.VARIADIC_KEYWORD).count();
        int childCount = (int) childSig.paramKinds().stream()
                .filter(k -> k != ParameterKind.VARIADIC_POSITIONAL
                        && k != ParameterKind.VARIADIC_KEYWORD).count();
        if (baseCount != childCount) {
            report(new SourceLocation(0, 1, 1), "OVERRIDE_PARAMETER_COUNT_MISMATCH",
                    "Method '" + methodName + "' in class '" + className + "' overrides '" + baseName
                            + "' but has " + childCount + " parameters instead of " + baseCount);
            return;
        }
        // Check parameter type compatibility (contravariant: child param must accept base param type)
        for (int i = 0; i < baseCount; i++) {
            TypeDescriptor baseParam = baseSig.paramTypes().get(i);
            TypeDescriptor childParam = childSig.paramTypes().get(i);
            if (!baseParam.isUnknown() && !childParam.isUnknown()
                    && !childParam.isAssignableFrom(baseParam)) {
                report(new SourceLocation(0, 1, 1), "OVERRIDE_PARAMETER_TYPE_MISMATCH",
                        "Method '" + methodName + "' in class '" + className + "' overrides '" + baseName
                                + "' but parameter " + i + " type " + childParam.displayName()
                                + " does not accept base parameter type " + baseParam.displayName());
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
            FuncSig sig = functionSignatures.get(name.name());
            if (sig != null) {
                checkCallArguments(call, sig, scope);
                return sig.returnType();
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

    private void checkCallArguments(FunctionCall call, FuncSig sig,
            Map<String, TypeDescriptor> scope) {
        List<TypeDescriptor> paramTypes = sig.paramTypes();
        List<String> paramNames = sig.paramNames();
        List<ParameterKind> paramKinds = sig.paramKinds();
        List<Expression> args = call.arguments();

        // Track which parameters have been filled
        boolean[] filled = new boolean[paramTypes.size()];

        // Check positional arguments
        int count = Math.min(paramTypes.size(), args.size());
        for (int i = 0; i < count; i++) {
            // Skip variadic positional
            if (i < paramKinds.size() && paramKinds.get(i) == ParameterKind.VARIADIC_POSITIONAL) {
                for (int j = i; j < args.size(); j++) {
                    inferExpression(args.get(j), scope);
                }
                break;
            }
            filled[i] = true;
            TypeDescriptor expected = paramTypes.get(i);
            if (expected.isUnknown()) {
                inferExpression(args.get(i), scope);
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
        Set<String> seenKeywords = new HashSet<>();
        for (KeywordArgument kw : call.keywords()) {
            String kwName = kw.name().name();
            if (!seenKeywords.add(kwName)) {
                report(kw.location(), "DUPLICATE_KEYWORD_ARGUMENT",
                        "Duplicate keyword argument: " + kwName);
                continue;
            }
            int paramIndex = paramNames.indexOf(kwName);
            if (paramIndex < 0) {
                // Check for variadic keyword
                boolean hasVariadicKw = paramKinds.stream()
                        .anyMatch(k -> k == ParameterKind.VARIADIC_KEYWORD);
                if (!hasVariadicKw) {
                    report(kw.location(), "UNEXPECTED_KEYWORD_ARGUMENT",
                            "Unexpected keyword argument: " + kwName);
                }
                inferExpression(kw.value(), scope);
                continue;
            }
            if (filled[paramIndex]) {
                report(kw.location(), "DUPLICATE_ARGUMENT",
                        "Parameter '" + kwName + "' already filled by positional argument");
                continue;
            }
            if (paramIndex < paramKinds.size()
                    && paramKinds.get(paramIndex) == ParameterKind.POSITIONAL_ONLY) {
                report(kw.location(), "KEYWORD_NOT_ALLOWED",
                        "Parameter '" + kwName + "' is positional-only");
                continue;
            }
            filled[paramIndex] = true;
            TypeDescriptor expected = paramTypes.get(paramIndex);
            TypeDescriptor actual = inferExpression(kw.value(), scope);
            if (!expected.isUnknown() && !actual.isUnknown()
                    && !expected.isAssignableFrom(actual)) {
                report(kw.location(), "ARGUMENT_TYPE_MISMATCH",
                        "Keyword argument '" + kwName + "' expects " + expected.displayName()
                                + " but got " + actual.displayName());
            }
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
