package dev.powerup.language;

import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class Validator {
    private static final String RETURN_OUTSIDE_FUNCTION = "RETURN_OUTSIDE_FUNCTION";
    private static final String BREAK_OUTSIDE_LOOP = "BREAK_OUTSIDE_LOOP";
    private static final String CONTINUE_OUTSIDE_LOOP = "CONTINUE_OUTSIDE_LOOP";

    private Validator() {
    }

    public static ValidationResult validate(Program program) {
        Objects.requireNonNull(program, "program");
        return new Scan().run(program);
    }

    private record Context(boolean inFunction, int loopDepth) {
        private Context functionContext() {
            return new Context(true, 0);
        }

        private Context loopContext() {
            return new Context(inFunction, loopDepth + 1);
        }
    }

    private static final class Scan {
        private final List<ValidationDiagnostic> diagnostics = new ArrayList<>();

        private ValidationResult run(Program program) {
            validateStatements(program.statements(), new Context(false, 0));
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
                case FunctionDefinition function -> validateStatements(function.body(), context.functionContext());
                case IfStatement ifStatement -> {
                    validateStatements(ifStatement.thenBody(), context);
                    for (ElifBranch branch : ifStatement.elifBranches()) {
                        validateStatements(branch.body(), context);
                    }
                    validateStatements(ifStatement.elseBody(), context);
                }
                case WhileStatement whileStatement -> validateStatements(whileStatement.body(), context.loopContext());
                case ForStatement forStatement -> validateStatements(forStatement.body(), context.loopContext());
                case TryStatement tryStatement -> {
                    validateStatements(tryStatement.body(), context);
                    for (ExceptClause handler : tryStatement.handlers()) {
                        validateStatements(handler.body(), context);
                    }
                    validateStatements(tryStatement.elseBody(), context);
                    validateStatements(tryStatement.finallyBody(), context);
                }
                case RaiseStatement ignored -> {
                }
                case Assignment ignored -> {
                }
                case SubscriptAssignment ignored -> {
                }
                case ExpressionStatement ignored -> {
                }
                case PassStatement ignored -> {
                }
            }
        }

        private void report(SourceLocation location, String code, String message) {
            diagnostics.add(new ValidationDiagnostic(location, code, message));
        }
    }
}
