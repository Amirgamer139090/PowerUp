package dev.powerup.language.ast;

import dev.powerup.language.SourceLocation;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class Ast {
    private Ast() {
    }

    public sealed interface Node permits Program, Statement, Expression, ElifBranch, ExceptClause {
        SourceLocation location();
    }

    public sealed interface Statement extends Node permits Assignment, SubscriptAssignment, ExpressionStatement,
            FunctionDefinition, IfStatement, WhileStatement, ForStatement, ReturnStatement, YieldStatement,
            BreakStatement, ContinueStatement, PassStatement, TryStatement, RaiseStatement {
    }

    public sealed interface Expression extends Node permits Literal, Name, UnaryExpression, BinaryExpression,
            ComparisonExpression, FunctionCall, AttributeAccess, ListLiteral, DictLiteral, Subscript,
            LambdaExpression {
    }

    public enum LiteralKind {
        INTEGER,
        FLOAT,
        STRING,
        TRUE,
        FALSE,
        NONE
    }

    public enum UnaryOperator {
        PLUS,
        MINUS,
        NOT
    }

    public enum BinaryOperator {
        OR,
        AND,
        PLUS,
        MINUS,
        STAR,
        SLASH,
        SLASH_SLASH,
        PERCENT,
        STAR_STAR
    }

    public enum ComparisonOperator {
        EQUAL_EQUAL,
        NOT_EQUAL,
        LESS,
        LESS_EQUAL,
        GREATER,
        GREATER_EQUAL
    }

    public record Program(List<Statement> statements, SourceLocation location) implements Node {
        public Program {
            statements = immutableList(statements);
            location = required(location);
        }
    }

    public record Assignment(Name target, Expression value, SourceLocation location) implements Statement {
        public Assignment {
            target = required(target);
            value = required(value);
            location = required(location);
        }
    }

    public record SubscriptAssignment(Subscript target, Expression value, SourceLocation location)
            implements Statement {
        public SubscriptAssignment {
            target = required(target);
            value = required(value);
            location = required(location);
        }
    }

    public record ExpressionStatement(Expression expression, SourceLocation location) implements Statement {
        public ExpressionStatement {
            expression = required(expression);
            location = required(location);
        }
    }

    public record FunctionDefinition(Name name, List<Name> parameters, List<Statement> body,
            SourceLocation location) implements Statement {
        public FunctionDefinition {
            name = required(name);
            parameters = immutableList(parameters);
            body = immutableList(body);
            location = required(location);
        }

        public boolean generator() {
            return GeneratorAnalysis.isGenerator(this);
        }

        public boolean isGenerator() {
            return generator();
        }
    }

    public record IfStatement(Expression condition, List<Statement> thenBody, List<ElifBranch> elifBranches,
            List<Statement> elseBody, SourceLocation location) implements Statement {
        public IfStatement {
            condition = required(condition);
            thenBody = immutableList(thenBody);
            elifBranches = immutableList(elifBranches);
            elseBody = immutableList(elseBody);
            location = required(location);
        }
    }

    public record ElifBranch(Expression condition, List<Statement> body, SourceLocation location) implements Node {
        public ElifBranch {
            condition = required(condition);
            body = immutableList(body);
            location = required(location);
        }
    }

    public record WhileStatement(Expression condition, List<Statement> body, SourceLocation location)
            implements Statement {
        public WhileStatement {
            condition = required(condition);
            body = immutableList(body);
            location = required(location);
        }
    }

    public record ForStatement(Name target, Expression iterable, List<Statement> body, SourceLocation location)
            implements Statement {
        public ForStatement {
            target = required(target);
            iterable = required(iterable);
            body = immutableList(body);
            location = required(location);
        }
    }

    public record ReturnStatement(Optional<Expression> value, SourceLocation location) implements Statement {
        public ReturnStatement {
            value = Objects.requireNonNull(value, "value");
            location = required(location);
        }
    }

    public record YieldStatement(Optional<Expression> value, SourceLocation location) implements Statement {
        public YieldStatement {
            value = Objects.requireNonNull(value, "value");
            location = required(location);
        }
    }

    public record BreakStatement(SourceLocation location) implements Statement {
        public BreakStatement {
            location = required(location);
        }
    }

    public record ContinueStatement(SourceLocation location) implements Statement {
        public ContinueStatement {
            location = required(location);
        }
    }

    public record PassStatement(SourceLocation location) implements Statement {
        public PassStatement {
            location = required(location);
        }
    }

    public record TryStatement(List<Statement> body, List<ExceptClause> handlers, List<Statement> elseBody,
            List<Statement> finallyBody, SourceLocation location) implements Statement {
        public TryStatement {
            body = immutableList(body);
            handlers = immutableList(handlers);
            elseBody = immutableList(elseBody);
            finallyBody = immutableList(finallyBody);
            location = required(location);
        }
    }

    public record ExceptClause(Optional<Name> exceptionType, Optional<Name> binding, List<Statement> body,
            SourceLocation location) implements Node {
        public ExceptClause {
            exceptionType = Objects.requireNonNull(exceptionType, "exceptionType");
            binding = Objects.requireNonNull(binding, "binding");
            body = immutableList(body);
            location = required(location);
        }
    }

    public record RaiseStatement(Expression value, SourceLocation location) implements Statement {
        public RaiseStatement {
            value = required(value);
            location = required(location);
        }
    }

    public record Literal(LiteralKind kind, String value, SourceLocation location) implements Expression {
        public Literal {
            kind = required(kind);
            value = required(value);
            location = required(location);
        }
    }

    public record Name(String name, SourceLocation location) implements Expression {
        public Name {
            name = required(name);
            location = required(location);
        }
    }

    public record UnaryExpression(UnaryOperator operator, Expression operand, SourceLocation location)
            implements Expression {
        public UnaryExpression {
            operator = required(operator);
            operand = required(operand);
            location = required(location);
        }
    }

    public record BinaryExpression(Expression left, BinaryOperator operator, Expression right,
            SourceLocation location) implements Expression {
        public BinaryExpression {
            left = required(left);
            operator = required(operator);
            right = required(right);
            location = required(location);
        }
    }

    public record ComparisonExpression(Expression left, ComparisonOperator operator, Expression right,
            SourceLocation location) implements Expression {
        public ComparisonExpression {
            left = required(left);
            operator = required(operator);
            right = required(right);
            location = required(location);
        }
    }

    public record FunctionCall(Expression callee, List<Expression> arguments, SourceLocation location)
            implements Expression {
        public FunctionCall {
            callee = required(callee);
            arguments = immutableList(arguments);
            location = required(location);
        }
    }

    public record AttributeAccess(Expression object, Name attribute, SourceLocation location) implements Expression {
        public AttributeAccess {
            object = required(object);
            attribute = required(attribute);
            location = required(location);
        }
    }

    public record ListLiteral(List<Expression> elements, SourceLocation location) implements Expression {
        public ListLiteral {
            elements = immutableList(elements);
            location = required(location);
        }
    }

    public record DictEntry(Expression key, Expression value) {
        public DictEntry {
            key = required(key);
            value = required(value);
        }
    }

    public record DictLiteral(List<DictEntry> entries, SourceLocation location) implements Expression {
        public DictLiteral {
            entries = immutableList(entries);
            location = required(location);
        }
    }

    public record Subscript(Expression object, Expression index, SourceLocation location) implements Expression {
        public Subscript {
            object = required(object);
            index = required(index);
            location = required(location);
        }
    }

    /**
     * An anonymous function expression. {@code definition} is a synthetic
     * {@link FunctionDefinition} (generated name, the lambda's parameters, and a
     * single {@code return} statement wrapping the lambda body expression) so the
     * existing function scoping and compilation pipeline applies unchanged.
     */
    public record LambdaExpression(FunctionDefinition definition, SourceLocation location) implements Expression {
        public LambdaExpression {
            definition = required(definition);
            location = required(location);
        }
    }

    private static <T> List<T> immutableList(List<T> values) {
        return List.copyOf(Objects.requireNonNull(values, "values"));
    }

    private static <T> T required(T value) {
        return Objects.requireNonNull(value);
    }
}
