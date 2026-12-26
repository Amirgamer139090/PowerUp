package dev.powerup.language;

import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class Validator {
    private static final String RETURN_OUTSIDE_FUNCTION = "RETURN_OUTSIDE_FUNCTION";
    public static final String YIELD_OUTSIDE_GENERATOR = "YIELD_OUTSIDE_GENERATOR";
    public static final String GENERATOR_RETURN_VALUE_UNSUPPORTED = "GENERATOR_RETURN_VALUE_UNSUPPORTED";
    private static final String BREAK_OUTSIDE_LOOP = "BREAK_OUTSIDE_LOOP";
    private static final String CONTINUE_OUTSIDE_LOOP = "CONTINUE_OUTSIDE_LOOP";

    private Validator() {
    }

    public static ValidationResult validate(Program program) {
        Objects.requireNonNull(program, "program");
        ValidationResult result = new Scan().run(program);
        List<ValidationDiagnostic> diagnostics = new ArrayList<>(result.diagnostics());
        diagnostics.addAll(new OopScan().run(program));
        return new ValidationResult(diagnostics);
    }

    private record Context(boolean inFunction, int loopDepth, boolean generator, boolean lambda, boolean async) {
        private boolean moduleLevel() {
            return !inFunction;
        }

        private Context functionContext(FunctionDefinition function) {
            return new Context(true, 0, function.generator() && !function.async(), false, function.async());
        }

        private Context lambdaContext() {
            return new Context(true, 0, false, true, false);
        }

        private Context loopContext() {
            return new Context(inFunction, loopDepth + 1, generator, lambda, async);
        }
    }

    private static final class Scan {
        private final List<ValidationDiagnostic> diagnostics = new ArrayList<>();

        private ValidationResult run(Program program) {
            validateStatements(program.statements(), new Context(false, 0, false, false, true));
            return new ValidationResult(diagnostics);
        }

        private void validateStatements(List<Statement> statements, Context context) {
            for (Statement statement : statements) {
                validateStatement(statement, context);
            }
        }

        private void validateStatement(Statement statement, Context context) {
            switch (statement) {
                case ImportStatement importStatement -> {
                    if (!context.moduleLevel()) {
                        report(importStatement.location(), "IMPORT_OUTSIDE_MODULE",
                                "Import statements are only allowed at module level.");
                    }
                }
                case FromImportStatement fromImportStatement -> {
                    if (!context.moduleLevel()) {
                        report(fromImportStatement.location(), "IMPORT_OUTSIDE_MODULE",
                                "Import statements are only allowed at module level.");
                    }
                }
                case ExportStatement exportStatement -> {
                    if (!context.moduleLevel()) {
                        report(exportStatement.location(), "EXPORT_OUTSIDE_MODULE",
                                "Export statements are only allowed at module level.");
                    }
                }
                case ReturnStatement returnStatement -> {
                    if (!context.inFunction()) {
                        report(returnStatement.location(), RETURN_OUTSIDE_FUNCTION,
                                "Return statement is only valid inside a function definition.");
                    }
                    if (context.generator() && !context.lambda() && returnStatement.value().isPresent()) {
                        report(returnStatement.location(), GENERATOR_RETURN_VALUE_UNSUPPORTED,
                                "Generator return values are restricted to None.");
                    }
                    returnStatement.value().ifPresent(value -> validateExpression(value, context));
                }
                case YieldStatement yieldStatement -> {
                    if (!context.inFunction() || context.lambda() || !context.generator()) {
                        report(yieldStatement.location(), YIELD_OUTSIDE_GENERATOR,
                                "Yield statement is only valid inside a generator function.");
                    }
                    yieldStatement.value().ifPresent(value -> validateExpression(value, context));
                }
                case BreakStatement breakStatement -> {
                    if (context.loopDepth() == 0) {
                        report(breakStatement.location(), BREAK_OUTSIDE_LOOP,
                                "Break statement is only valid inside a while or for loop.");
                    }
                }
                case ContinueStatement continueStatement -> {
                    if (context.loopDepth() == 0) {
                        report(continueStatement.location(), CONTINUE_OUTSIDE_LOOP,
                                "Continue statement is only valid inside a while or for loop.");
                    }
                }
                case FunctionDefinition function -> {
                    if (function.async() && function.generator()) {
                        report(function.location(), "ASYNC_YIELD_UNSUPPORTED",
                                "Async functions cannot also be generator functions.");
                    }
                    for (Optional<Expression> defaultValue : function.defaults()) {
                        defaultValue.ifPresent(value -> validateExpression(value, context));
                    }
                    validateStatements(function.body(), context.functionContext(function));
                }
                case ClassDefinition classDefinition -> {
                    classDefinition.base().ifPresent(base -> validateExpression(base, context));
                    for (ClassItem item : classDefinition.items()) {
                        if (item instanceof ClassAttribute attribute) {
                            validateExpression(attribute.value(), context);
                        } else if (item instanceof MethodDefinition method) {
                            validateStatements(method.function().body(), context.functionContext(method.function()));
                        }
                    }
                }
                case AttributeAssignment assignment -> {
                    validateExpression(assignment.target(), context);
                    validateExpression(assignment.value(), context);
                }
                case IfStatement ifStatement -> {
                    validateExpression(ifStatement.condition(), context);
                    validateStatements(ifStatement.thenBody(), context);
                    for (ElifBranch branch : ifStatement.elifBranches()) {
                        validateExpression(branch.condition(), context);
                        validateStatements(branch.body(), context);
                    }
                    validateStatements(ifStatement.elseBody(), context);
                }
                case WhileStatement whileStatement -> {
                    validateExpression(whileStatement.condition(), context);
                    validateStatements(whileStatement.body(), context.loopContext());
                }
                case ForStatement forStatement -> {
                    validateExpression(forStatement.iterable(), context);
                    validateStatements(forStatement.body(), context.loopContext());
                }
                case TryStatement tryStatement -> {
                    validateStatements(tryStatement.body(), context);
                    for (ExceptClause handler : tryStatement.handlers()) {
                        handler.exceptionType().ifPresent(type -> validateExpression(type, context));
                        handler.binding().ifPresent(binding -> validateExpression(binding, context));
                        validateStatements(handler.body(), context);
                    }
                    validateStatements(tryStatement.elseBody(), context);
                    validateStatements(tryStatement.finallyBody(), context);
                }
                case RaiseStatement raiseStatement -> validateExpression(raiseStatement.value(), context);
                case Assignment assignment -> validateExpression(assignment.value(), context);
                case UnpackAssignment unpack -> validateExpression(unpack.value(), context);
                case ListAppendStatement append -> validateExpression(append.value(), context);
                case SubscriptAssignment assignment -> {
                    validateExpression(assignment.target(), context);
                    validateExpression(assignment.value(), context);
                }
                case ExpressionStatement expressionStatement -> validateExpression(expressionStatement.expression(), context);
                case PassStatement ignored -> {
                }
            }
        }

        private void validateExpression(Expression expression, Context context) {
            switch (expression) {
                case Literal ignored -> {
                }
                case Name ignored -> {
                }
                case UnaryExpression unary -> validateExpression(unary.operand(), context);
                case AwaitExpression await -> {
                    if (!context.async()) {
                        report(await.location(), "AWAIT_OUTSIDE_ASYNC",
                                "Await is only valid inside an async function or at module level.");
                    }
                    validateExpression(await.operand(), context);
                }
                case BinaryExpression binary -> {
                    validateExpression(binary.left(), context);
                    validateExpression(binary.right(), context);
                }
                case ComparisonExpression comparison -> {
                    validateExpression(comparison.left(), context);
                    validateExpression(comparison.right(), context);
                }
                case ConditionalExpression conditional -> {
                    validateExpression(conditional.condition(), context);
                    validateExpression(conditional.ifTrue(), context);
                    validateExpression(conditional.ifFalse(), context);
                }
                case FunctionCall call -> {
                    validateExpression(call.callee(), context);
                    for (Expression argument : call.arguments()) {
                        validateExpression(argument, context);
                    }
                    for (KeywordArgument keyword : call.keywords()) {
                        validateExpression(keyword.value(), context);
                    }
                    call.positionalExpansion().ifPresent(value -> validateExpression(value, context));
                    call.keywordExpansion().ifPresent(value -> validateExpression(value, context));
                }
                case AttributeAccess access -> validateExpression(access.object(), context);
                case ListLiteral list -> {
                    for (Expression element : list.elements()) {
                        validateExpression(element, context);
                    }
                }
                case DictLiteral dict -> {
                    for (DictEntry entry : dict.entries()) {
                        validateExpression(entry.key(), context);
                        validateExpression(entry.value(), context);
                    }
                }
                case ListComprehension comprehension -> validateExpression(comprehension.loweredCall(), context);
                case DictComprehension comprehension -> validateExpression(comprehension.loweredCall(), context);
                case Subscript subscript -> {
                    validateExpression(subscript.object(), context);
                    validateExpression(subscript.index(), context);
                }
                case Slice slice -> {
                    validateExpression(slice.object(), context);
                    slice.start().ifPresent(e -> validateExpression(e, context));
                    slice.stop().ifPresent(e -> validateExpression(e, context));
                    slice.step().ifPresent(e -> validateExpression(e, context));
                }
                case LambdaExpression lambda -> validateStatements(lambda.definition().body(), context.lambdaContext());
                case SuperExpression ignored -> {
                }
                case TypeExpr ignored -> {
                }
            }
        }

        private void report(SourceLocation location, String code, String message) {
            diagnostics.add(new ValidationDiagnostic(location, code, message));
        }
    }

    private static final class OopScan {
        private final List<ValidationDiagnostic> diagnostics = new ArrayList<>();

        private record MemberUse(int kind, Visibility visibility, boolean propertyComplete) {
        }

        private record Context(ClassDefinition owner, MethodDefinition method, boolean directMethod, String self) {
            private Context nested() {
                return new Context(owner, null, false, self);
            }

            private Context classBody(ClassDefinition classDefinition) {
                return new Context(classDefinition, null, false, null);
            }

            private Context method(ClassDefinition classDefinition, MethodDefinition method) {
                return new Context(classDefinition, method, method.kind() != MethodKind.STATIC,
                        method.kind() == MethodKind.STATIC ? null : "self");
            }
        }

        private List<ValidationDiagnostic> run(Program program) {
            scanStatements(program.statements(), new Context(null, null, false, null));
            return diagnostics;
        }

        private void checkUnpackTargets(List<UnpackTarget> targets, String self) {
            for (UnpackTarget target : targets) {
                if (target.nested()) {
                    checkUnpackTargets(target.children(), self);
                } else if (target.name().name().equals(self)) {
                    report(target.location(), "READ_ONLY_SELF", "The explicit self parameter is read-only.");
                }
            }
        }

        private void scanStatements(List<Statement> statements, Context context) {
            for (Statement statement : statements) {
                switch (statement) {
                    case ImportStatement importStatement -> {
                    }
                    case FromImportStatement fromImportStatement -> {
                    }
                    case ExportStatement exportStatement -> {
                    }
                    case ClassDefinition classDefinition -> scanClass(classDefinition, context);
                    case FunctionDefinition function -> {
                        for (Optional<Expression> defaultValue : function.defaults()) {
                            defaultValue.ifPresent(value -> scanExpression(value, context));
                        }
                        scanStatements(function.body(), context.nested());
                    }
                    case Assignment assignment -> {
                        if (context.self != null && assignment.target().name().equals(context.self)) {
                            report(assignment.target().location(), "READ_ONLY_SELF",
                                    "The explicit self parameter is read-only.");
                        }
                        scanExpression(assignment.value(), context);
                    }
                    case UnpackAssignment unpack -> {
                        if (context.self != null) {
                            checkUnpackTargets(unpack.targets(), context.self);
                        }
                        scanExpression(unpack.value(), context);
                    }
                    case ListAppendStatement append -> {
                        if (context.self != null && append.target().name().equals(context.self)) {
                            report(append.target().location(), "READ_ONLY_SELF",
                                    "The explicit self parameter is read-only.");
                        }
                        scanExpression(append.value(), context);
                    }
                    case AttributeAssignment assignment -> {
                        if (assignment.target().object() instanceof SuperExpression) {
                            report(assignment.location(), "SUPER_ATTRIBUTE_WRITE",
                                    "super() proxies do not support attribute writes.");
                        }
                        scanExpression(assignment.target().object(), context);
                        scanExpression(assignment.value(), context);
                    }
                    case SubscriptAssignment assignment -> {
                        scanExpression(assignment.target(), context);
                        scanExpression(assignment.value(), context);
                    }
                    case ExpressionStatement expression -> scanExpression(expression.expression(), context);
                    case IfStatement ifStatement -> {
                        scanExpression(ifStatement.condition(), context);
                        scanStatements(ifStatement.thenBody(), context);
                        for (ElifBranch branch : ifStatement.elifBranches()) {
                            scanExpression(branch.condition(), context);
                            scanStatements(branch.body(), context);
                        }
                        scanStatements(ifStatement.elseBody(), context);
                    }
                    case WhileStatement whileStatement -> {
                        scanExpression(whileStatement.condition(), context);
                        scanStatements(whileStatement.body(), context);
                    }
                    case ForStatement forStatement -> {
                        scanExpression(forStatement.iterable(), context);
                        scanStatements(forStatement.body(), context);
                    }
                    case TryStatement tryStatement -> {
                        scanStatements(tryStatement.body(), context);
                        for (ExceptClause handler : tryStatement.handlers()) {
                            scanStatements(handler.body(), context);
                        }
                        scanStatements(tryStatement.elseBody(), context);
                        scanStatements(tryStatement.finallyBody(), context);
                    }
                    case ReturnStatement returnStatement -> {
                        if (context.directMethod && context.method != null
                                && context.method.function().name().name().equals("__init__")
                                && returnStatement.value().isPresent() && !isNone(returnStatement.value().orElseThrow())) {
                            report(returnStatement.location(), "INVALID_CONSTRUCTOR_RETURN",
                                    "__init__ may return only None.");
                        }
                        returnStatement.value().ifPresent(value -> scanExpression(value, context));
                    }
                    case YieldStatement yieldStatement -> yieldStatement.value()
                            .ifPresent(value -> scanExpression(value, context));
                    case RaiseStatement raiseStatement -> scanExpression(raiseStatement.value(), context);
                    case BreakStatement breakStatement -> {
                    }
                    case ContinueStatement continueStatement -> {
                    }
                    case PassStatement passStatement -> {
                    }
                }
            }
        }

        private void scanClass(ClassDefinition classDefinition, Context outer) {
            classDefinition.base().ifPresent(base -> scanExpression(base, outer));
            Context classContext = outer.classBody(classDefinition);
            java.util.Map<String, MemberUse> seen = new java.util.HashMap<>();
            int fields = 0;
            boolean hasInitializer = false;
            for (ClassItem item : classDefinition.items()) {
                switch (item) {
                    case FieldDeclaration field -> {
                        fields++;
                        checkDuplicate(seen, field.name(), -1, field.visibility(), field.location());
                    }
                    case ClassAttribute attribute -> {
                        checkDuplicate(seen, attribute.name(), -2, attribute.visibility(), attribute.location());
                        scanExpression(attribute.value(), classContext);
                    }
                    case MethodDefinition method -> {
                        FunctionDefinition function = method.function();
                        checkDuplicate(seen, function.name(), method.kind().ordinal() + 10, method.visibility(), method.location());
                        validateMethod(classDefinition, method);
                        for (Optional<Expression> defaultValue : function.defaults()) {
                            defaultValue.ifPresent(value -> scanExpression(value, classContext));
                        }
                        if (function.name().name().equals("__init__")) {
                            hasInitializer = true;
                        }
                        scanStatements(function.body(), classContext.method(classDefinition, method));
                    }
                    case ClassPass ignored -> {
                    }
                }
            }
            if (classDefinition.base().isEmpty() && fields > 0 && !hasInitializer) {
                report(classDefinition.location(), "MISSING_CONSTRUCTOR",
                        "A class with fields requires an __init__ method.");
            }
        }

        private void checkDuplicate(java.util.Map<String, MemberUse> seen, Name name, int kind,
                                    Visibility visibility, SourceLocation location) {
            MemberUse previous = seen.get(name.name());
            if (previous != null) {
                boolean propertyPair = !previous.propertyComplete()
                        && previous.visibility() == visibility
                        && (previous.kind() == MethodKind.PROPERTY_GETTER.ordinal() + 10
                        && kind == MethodKind.PROPERTY_SETTER.ordinal() + 10
                        || previous.kind() == MethodKind.PROPERTY_SETTER.ordinal() + 10
                        && kind == MethodKind.PROPERTY_GETTER.ordinal() + 10);
                if (!propertyPair) {
                    report(location, "DUPLICATE_CLASS_MEMBER", "Duplicate class member '" + name.name() + "'.");
                    return;
                }
                seen.put(name.name(), new MemberUse(kind, visibility, true));
                return;
            }
            seen.put(name.name(), new MemberUse(kind, visibility, false));
        }

        private void validateMethod(ClassDefinition classDefinition, MethodDefinition method) {
            FunctionDefinition function = method.function();
            List<Name> parameters = function.parameters();
            boolean instance = method.kind() != MethodKind.STATIC;
            if (instance && (parameters.isEmpty() || !parameters.get(0).name().equals("self"))) {
                report(method.location(), "MISSING_SELF", "Instance methods require an explicit self parameter.");
            }
            if (!instance) {
                for (Name parameter : parameters) {
                    if (parameter.name().equals("self")) {
                        report(parameter.location(), "STATIC_SELF", "Static methods cannot declare self.");
                    }
                }
            }
            boolean unsupportedSpecialParameter = function.parameterKinds().stream().anyMatch(kind ->
                    kind == ParameterKind.KEYWORD_ONLY || kind == ParameterKind.VARIADIC_POSITIONAL
                            || kind == ParameterKind.VARIADIC_KEYWORD);
            boolean hasDefault = function.defaults().stream().anyMatch(Optional::isPresent);
            if (method.kind() == MethodKind.PROPERTY_GETTER && (parameters.size() != 1 || unsupportedSpecialParameter
                    || hasDefault)
                    || method.kind() == MethodKind.PROPERTY_SETTER && (parameters.size() != 2
                    || unsupportedSpecialParameter || hasDefault)) {
                report(method.location(), "INVALID_PROPERTY_SIGNATURE", "Invalid property accessor signature.");
            }
            if (method.kind() == MethodKind.PROPERTY_SETTER && parameters.size() == 2
                    && !parameters.get(1).name().equals("value")) {
                report(parameters.get(1).location(), "INVALID_PROPERTY_SIGNATURE",
                        "The property setter value parameter must be named value.");
            }
            if (function.name().name().equals("__init__")
                    && (method.kind() != MethodKind.INSTANCE || method.visibility() != Visibility.PUBLIC
                    || function.generator() || function.async())) {
                report(method.location(), "INVALID_CONSTRUCTOR", "__init__ must be a public non-generator, non-async instance method.");
            }
            if ((method.kind() == MethodKind.PROPERTY_GETTER || method.kind() == MethodKind.PROPERTY_SETTER)
                    && (function.generator() || function.async())) {
                report(method.location(), "GENERATOR_PROPERTY", "Property accessors cannot be generators or async functions.");
            }
            if (function.name().name().equals("__eq__")
                    && (method.kind() != MethodKind.INSTANCE || method.visibility() != Visibility.PUBLIC
                    || parameters.size() != 2 || unsupportedSpecialParameter || hasDefault)) {
                report(method.location(), "INVALID_EQUALITY_SIGNATURE", "__eq__ must be public (self, other).");
            }
        }

        private void scanExpression(Expression expression, Context context) {
            switch (expression) {
                case Literal literal -> {
                }
                case Name name -> {
                }
                case UnaryExpression unary -> scanExpression(unary.operand(), context);
                case AwaitExpression await -> scanExpression(await.operand(), context);
                case BinaryExpression binary -> {
                    scanExpression(binary.left(), context);
                    scanExpression(binary.right(), context);
                }
                case ComparisonExpression comparison -> {
                    scanExpression(comparison.left(), context);
                    scanExpression(comparison.right(), context);
                }
                case ConditionalExpression conditional -> {
                    scanExpression(conditional.condition(), context);
                    scanExpression(conditional.ifTrue(), context);
                    scanExpression(conditional.ifFalse(), context);
                }
                case FunctionCall call -> {
                    scanExpression(call.callee(), context);
                    for (Expression argument : call.arguments()) {
                        scanExpression(argument, context);
                    }
                    for (KeywordArgument keyword : call.keywords()) {
                        scanExpression(keyword.value(), context);
                    }
                    call.positionalExpansion().ifPresent(value -> scanExpression(value, context));
                    call.keywordExpansion().ifPresent(value -> scanExpression(value, context));
                }
                case AttributeAccess access -> scanExpression(access.object(), context);
                case ListLiteral list -> {
                    for (Expression element : list.elements()) {
                        scanExpression(element, context);
                    }
                }
                case DictLiteral dict -> {
                    for (DictEntry entry : dict.entries()) {
                        scanExpression(entry.key(), context);
                        scanExpression(entry.value(), context);
                    }
                }
                case ListComprehension comprehension -> scanExpression(comprehension.loweredCall(), context);
                case DictComprehension comprehension -> scanExpression(comprehension.loweredCall(), context);
                case Subscript subscript -> {
                    scanExpression(subscript.object(), context);
                    scanExpression(subscript.index(), context);
                }
                case Slice slice -> {
                    scanExpression(slice.object(), context);
                    slice.start().ifPresent(e -> scanExpression(e, context));
                    slice.stop().ifPresent(e -> scanExpression(e, context));
                    slice.step().ifPresent(e -> scanExpression(e, context));
                }
                case LambdaExpression lambda -> scanStatements(lambda.definition().body(), context.nested());
                case SuperExpression superExpression -> {
                    if (!context.directMethod || context.method == null || context.method.kind() == MethodKind.STATIC) {
                        report(superExpression.location(), "SUPER_OUTSIDE_METHOD",
                                "super() is only valid directly inside an instance method.");
                    }
                }
                case TypeExpr ignored -> {
                }
            }
        }

        private boolean isNone(Expression expression) {
            return expression instanceof Literal literal && literal.kind() == LiteralKind.NONE;
        }

        private void report(SourceLocation location, String code, String message) {
            diagnostics.add(new ValidationDiagnostic(location, code, message));
        }
    }

}
