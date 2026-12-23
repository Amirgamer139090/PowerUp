package dev.powerup.language;

import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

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
        return new Scan().run(program);
    }

    private record Context(boolean inFunction, int loopDepth, boolean generator, boolean lambda) {
        private Context functionContext(FunctionDefinition function) {
            return new Context(true, 0, function.generator(), false);
        }

        private Context lambdaContext() {
            return new Context(true, 0, false, true);
        }

        private Context loopContext() {
            return new Context(inFunction, loopDepth + 1, generator, lambda);
        }
    }

    private static final class Scan {
        private final List<ValidationDiagnostic> diagnostics = new ArrayList<>();

        private ValidationResult run(Program program) {
            validateStatements(program.statements(), new Context(false, 0, false, false));
            return new ValidationResult(diagnostics);
        }

        private void validateStatements(List<Statement> statements, Context context) {
            for (Statement statement : statements) {
                validateStatement(statement, context);
            }
        }

        private void validateStatement(Statement statement, Context context) {
            switch (statement) {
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
                case FunctionDefinition function -> validateStatements(function.body(), context.functionContext(function));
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
                case BinaryExpression binary -> {
                    validateExpression(binary.left(), context);
                    validateExpression(binary.right(), context);
                }
                case ComparisonExpression comparison -> {
                    validateExpression(comparison.left(), context);
                    validateExpression(comparison.right(), context);
                }
                case FunctionCall call -> {
                    validateExpression(call.callee(), context);
                    for (Expression argument : call.arguments()) {
                        validateExpression(argument, context);
                    }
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
                case Subscript subscript -> {
                    validateExpression(subscript.object(), context);
                    validateExpression(subscript.index(), context);
                }
                case LambdaExpression lambda -> validateStatements(lambda.definition().body(), context.lambdaContext());
            }
        }

        private void report(SourceLocation location, String code, String message) {
            diagnostics.add(new ValidationDiagnostic(location, code, message));
        }
    }
}
