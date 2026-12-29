package dev.powerup.language.ast;

import dev.powerup.language.SourceLocation;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;

public final class Ast {
    private Ast() {
    }

    public sealed interface Node permits Program, Statement, Expression, ClassItem, ElifBranch, ExceptClause,
            KeywordArgument, ComprehensionClause {
        SourceLocation location();
    }

    public sealed interface Statement extends Node permits Assignment, SubscriptAssignment, AttributeAssignment,
            UnpackAssignment, ListAppendStatement,
            ExpressionStatement, FunctionDefinition, ClassDefinition, IfStatement, WhileStatement, ForStatement,
            ReturnStatement, YieldStatement, BreakStatement, ContinueStatement, PassStatement, TryStatement,
            RaiseStatement, ImportStatement, FromImportStatement, ExportStatement {
    }

    public sealed interface Expression extends Node permits Literal, Name, UnaryExpression, BinaryExpression,
            ComparisonExpression, ConditionalExpression, FunctionCall, AttributeAccess, ListLiteral, DictLiteral, Subscript,
            Slice, LambdaExpression, SuperExpression, TypeExpr, ListComprehension, DictComprehension, AwaitExpression {
    }

    public sealed interface ClassItem extends Node permits FieldDeclaration, ClassAttribute, MethodDefinition,
            ClassPass {
    }

    public enum Visibility {
        PUBLIC,
        PROTECTED,
        PRIVATE
    }

    public enum MethodKind {
        INSTANCE,
        STATIC,
        PROPERTY_GETTER,
        PROPERTY_SETTER
    }

    public enum ParameterKind {
        POSITIONAL_OR_KEYWORD,
        POSITIONAL_ONLY,
        KEYWORD_ONLY,
        VARIADIC_POSITIONAL,
        VARIADIC_KEYWORD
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

    public record Program(List<Statement> statements, SourceLocation location,
                          Set<Node> syntheticNodes) implements Node {
        public Program {
            statements = immutableList(statements);
            location = required(location);
            syntheticNodes = immutableIdentitySet(syntheticNodes);
        }

        public Program(List<Statement> statements, SourceLocation location) {
            this(statements, location, Set.of());
        }

        /** Whether this exact AST node was created by parser lowering rather than source syntax. */
        public boolean isSynthetic(Node node) {
            return syntheticNodes.contains(node);
        }
    }

    public record Assignment(Name target, Expression value, Optional<TypeExpr> annotation,
            SourceLocation location) implements Statement {
        public Assignment {
            target = required(target);
            value = required(value);
            annotation = Objects.requireNonNull(annotation, "annotation");
            location = required(location);
        }

        public Assignment(Name target, Expression value, SourceLocation location) {
            this(target, value, Optional.empty(), location);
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

    public record AttributeAssignment(AttributeAccess target, Expression value, SourceLocation location)
            implements Statement {
        public AttributeAssignment {
            target = required(target);
            value = required(value);
            location = required(location);
        }
    }

    public record UnpackTarget(Name name, boolean starred, List<UnpackTarget> children,
                               SourceLocation location) {
        public UnpackTarget {
            children = immutableList(children);
            if (name == null) {
                if (children.isEmpty()) {
                    throw new IllegalArgumentException("Nested unpack target must not be empty");
                }
            } else if (!children.isEmpty()) {
                throw new IllegalArgumentException("Name unpack target cannot have children");
            }
            location = required(location);
        }

        public UnpackTarget(Name name, boolean starred, SourceLocation location) {
            this(name, starred, List.of(), location);
        }

        public UnpackTarget(List<UnpackTarget> children, boolean starred, SourceLocation location) {
            this(null, starred, children, location);
        }

        public boolean nested() {
            return name == null;
        }
    }

    public record UnpackAssignment(List<UnpackTarget> targets, Expression value, SourceLocation location)
            implements Statement {
        public UnpackAssignment {
            targets = immutableList(targets);
            value = required(value);
            location = required(location);
        }
    }

    public record ListAppendStatement(Name target, Expression value, SourceLocation location) implements Statement {
        public ListAppendStatement {
            target = required(target);
            value = required(value);
            location = required(location);
        }
    }

    public record ComprehensionClause(List<UnpackTarget> targets, Expression iterable,
                                      List<Expression> filters, SourceLocation location,
                                      boolean sequenceTarget) implements Node {
        public ComprehensionClause {
            targets = immutableList(targets);
            iterable = required(iterable);
            filters = immutableList(filters);
            location = required(location);
            if (targets.isEmpty()) {
                throw new IllegalArgumentException("Comprehension clause requires a target");
            }
        }
    }

    public record ClassDefinition(Name name, Optional<Expression> base, List<ClassItem> items,
            FunctionDefinition classBody, SourceLocation location) implements Statement {
        public ClassDefinition {
            name = required(name);
            base = Objects.requireNonNull(base, "base");
            items = immutableList(items);
            classBody = required(classBody);
            location = required(location);
            if (items.isEmpty()) {
                throw new IllegalArgumentException("Class body must not be empty");
            }
        }

        public ClassDefinition(Name name, Optional<Expression> base, List<ClassItem> items,
                SourceLocation location) {
            this(name, base, items, new FunctionDefinition(new Name("<class:" + name.name() + ">", name.location()),
                    List.of(), List.of(), location), location);
        }
    }

    public record FieldDeclaration(Name name, Visibility visibility, Optional<TypeExpr> annotation,
            SourceLocation location) implements ClassItem {
        public FieldDeclaration(Name name, Visibility visibility, SourceLocation location) {
            this(name, visibility, Optional.empty(), location);
        }

        public FieldDeclaration {
            name = required(name);
            visibility = required(visibility);
            annotation = required(annotation);
            location = required(location);
        }
    }

    public record ClassAttribute(Name name, Visibility visibility, Expression value,
            Optional<TypeExpr> annotation, SourceLocation location) implements ClassItem {
        public ClassAttribute(Name name, Visibility visibility, Expression value, SourceLocation location) {
            this(name, visibility, value, Optional.empty(), location);
        }

        public ClassAttribute {
            name = required(name);
            visibility = required(visibility);
            value = required(value);
            annotation = required(annotation);
            location = required(location);
        }
    }

    public record MethodDefinition(FunctionDefinition function, Visibility visibility, MethodKind kind,
            SourceLocation location) implements ClassItem {
        public MethodDefinition {
            function = required(function);
            visibility = required(visibility);
            kind = required(kind);
            location = required(location);
        }
    }

    public record ClassPass(SourceLocation location) implements ClassItem {
        public ClassPass {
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
            SourceLocation location, List<Optional<Expression>> defaults,
            List<ParameterKind> parameterKinds, List<Optional<TypeExpr>> parameterAnnotations,
            Optional<TypeExpr> returnAnnotation, boolean async) implements Statement {
        public FunctionDefinition {
            name = required(name);
            parameters = immutableList(parameters);
            body = immutableList(body);
            location = required(location);
            defaults = Objects.requireNonNull(defaults, "defaults");
            if (defaults.isEmpty()) {
                defaults = java.util.Collections.nCopies(parameters.size(), Optional.empty());
            } else if (defaults.size() != parameters.size()) {
                throw new IllegalArgumentException("Default parameter list must match the parameter list");
            }
            defaults = immutableList(defaults);
            parameterKinds = Objects.requireNonNull(parameterKinds, "parameterKinds");
            if (parameterKinds.isEmpty()) {
                parameterKinds = java.util.Collections.nCopies(parameters.size(), ParameterKind.POSITIONAL_OR_KEYWORD);
            } else if (parameterKinds.size() != parameters.size()) {
                throw new IllegalArgumentException("Parameter kind list must match the parameter list");
            }
            parameterKinds = immutableList(parameterKinds);
            parameterAnnotations = Objects.requireNonNull(parameterAnnotations, "parameterAnnotations");
            if (parameterAnnotations.isEmpty()) {
                parameterAnnotations = java.util.Collections.nCopies(parameters.size(), Optional.empty());
            } else if (parameterAnnotations.size() != parameters.size()) {
                throw new IllegalArgumentException("Parameter annotation list must match the parameter list");
            }
            parameterAnnotations = immutableList(parameterAnnotations);
            returnAnnotation = Objects.requireNonNull(returnAnnotation, "returnAnnotation");
        }

        public FunctionDefinition(Name name, List<Name> parameters, List<Statement> body,
                SourceLocation location, List<Optional<Expression>> defaults,
                List<ParameterKind> parameterKinds, List<Optional<TypeExpr>> parameterAnnotations,
                Optional<TypeExpr> returnAnnotation) {
            this(name, parameters, body, location, defaults, parameterKinds, parameterAnnotations, returnAnnotation, false);
        }

        public FunctionDefinition(Name name, List<Name> parameters, List<Statement> body,
                SourceLocation location, List<Optional<Expression>> defaults,
                List<ParameterKind> parameterKinds) {
            this(name, parameters, body, location, defaults, parameterKinds, List.of(), Optional.empty());
        }

        public FunctionDefinition(Name name, List<Name> parameters, List<Statement> body,
                SourceLocation location, List<Optional<Expression>> defaults) {
            this(name, parameters, body, location, defaults, List.of(), List.of(), Optional.empty());
        }

        public FunctionDefinition(Name name, List<Name> parameters, List<Statement> body,
                SourceLocation location) {
            this(name, parameters, body, location, List.of(), List.of(), List.of(), Optional.empty());
        }

        public boolean generator() {
            return GeneratorAnalysis.isGenerator(this);
        }

        public boolean isGenerator() {
            return generator();
        }

        public boolean hasAnnotations() {
            return returnAnnotation.isPresent()
                    || parameterAnnotations.stream().anyMatch(Optional::isPresent);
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

    public record ImportStatement(List<ModuleAlias> modules, SourceLocation location) implements Statement {
        public ImportStatement {
            modules = immutableList(modules);
            if (modules.isEmpty()) {
                throw new IllegalArgumentException("Import statement must import at least one module");
            }
            location = required(location);
        }

        public record ModuleAlias(List<String> path, Optional<String> alias, SourceLocation location) {
            public ModuleAlias {
                path = immutableList(path);
                if (path.isEmpty()) {
                    throw new IllegalArgumentException("Module path must not be empty");
                }
                alias = Objects.requireNonNull(alias, "alias");
                location = required(location);
            }

            public ModuleAlias(String module, Optional<String> alias, SourceLocation location) {
                this(List.of(module.split("\\.")), alias, location);
            }

            public String moduleName() {
                return String.join(".", path);
            }

            public String bindingName() {
                return alias.orElseGet(() -> path.get(0));
            }
        }
    }

    public record FromImportStatement(List<String> modulePath, List<ImportName> names, boolean wildcard,
            SourceLocation location) implements Statement {
        public FromImportStatement {
            modulePath = immutableList(modulePath);
            if (modulePath.isEmpty()) {
                throw new IllegalArgumentException("Module path must not be empty");
            }
            names = immutableList(names);
            if (!wildcard && names.isEmpty()) {
                throw new IllegalArgumentException("From-import must name at least one symbol or use wildcard");
            }
            location = required(location);
        }

        public FromImportStatement(String module, List<ImportName> names, boolean wildcard,
                SourceLocation location) {
            this(List.of(module.split("\\.")), names, wildcard, location);
        }

        public String moduleName() {
            return String.join(".", modulePath);
        }

        public record ImportName(Name name, Optional<Name> alias, SourceLocation location) {
            public ImportName {
                name = required(name);
                alias = Objects.requireNonNull(alias, "alias");
                location = required(location);
            }

            public String bindingName() {
                return alias.map(n -> n.name()).orElse(name.name());
            }
        }
    }

    public record ExportStatement(List<Name> names, SourceLocation location) implements Statement {
        public ExportStatement {
            names = immutableList(names);
            if (names.isEmpty()) {
                throw new IllegalArgumentException("Export statement must export at least one name");
            }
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

    public record AwaitExpression(Expression operand, SourceLocation location) implements Expression {
        public AwaitExpression {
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

    public record ConditionalExpression(Expression condition, Expression ifTrue, Expression ifFalse,
            SourceLocation location) implements Expression {
        public ConditionalExpression {
            condition = required(condition);
            ifTrue = required(ifTrue);
            ifFalse = required(ifFalse);
            location = required(location);
        }
    }

    public record KeywordArgument(Name name, Expression value, SourceLocation location) implements Node {
        public KeywordArgument {
            name = required(name);
            value = required(value);
            location = required(location);
        }
    }

    public record FunctionCall(Expression callee, List<Expression> arguments, List<KeywordArgument> keywords,
            Optional<Expression> positionalExpansion, Optional<Expression> keywordExpansion,
            SourceLocation location) implements Expression {
        public FunctionCall {
            callee = required(callee);
            arguments = immutableList(arguments);
            keywords = immutableList(keywords);
            positionalExpansion = Objects.requireNonNull(positionalExpansion, "positionalExpansion");
            keywordExpansion = Objects.requireNonNull(keywordExpansion, "keywordExpansion");
            location = required(location);
        }

        public FunctionCall(Expression callee, List<Expression> arguments, List<KeywordArgument> keywords,
                SourceLocation location) {
            this(callee, arguments, keywords, Optional.empty(), Optional.empty(), location);
        }

        public FunctionCall(Expression callee, List<Expression> arguments, SourceLocation location) {
            this(callee, arguments, List.of(), Optional.empty(), Optional.empty(), location);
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

    public record ListComprehension(Expression element, List<ComprehensionClause> clauses,
                                    FunctionCall loweredCall, SourceLocation location) implements Expression {
        public ListComprehension {
            element = required(element);
            clauses = immutableList(clauses);
            loweredCall = required(loweredCall);
            location = required(location);
            if (clauses.isEmpty()) {
                throw new IllegalArgumentException("List comprehension requires at least one for clause");
            }
        }
    }

    public record DictComprehension(Expression key, Expression value, List<ComprehensionClause> clauses,
                                    FunctionCall loweredCall, SourceLocation location) implements Expression {
        public DictComprehension {
            key = required(key);
            value = required(value);
            clauses = immutableList(clauses);
            loweredCall = required(loweredCall);
            location = required(location);
            if (clauses.isEmpty()) {
                throw new IllegalArgumentException("Dictionary comprehension requires at least one for clause");
            }
        }
    }

    public record Subscript(Expression object, Expression index, SourceLocation location) implements Expression {
        public Subscript {
            object = required(object);
            index = required(index);
            location = required(location);
        }
    }

    public record Slice(Expression object, Optional<Expression> start, Optional<Expression> stop,
            Optional<Expression> step, SourceLocation location) implements Expression {
        public Slice {
            object = required(object);
            start = Objects.requireNonNull(start, "start");
            stop = Objects.requireNonNull(stop, "stop");
            step = Objects.requireNonNull(step, "step");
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

    public record SuperExpression(SourceLocation location) implements Expression {
        public SuperExpression {
            location = required(location);
        }
    }

    public record TypeExpr(TypeExprKind kind, String name, List<TypeExpr> arguments,
            Optional<TypeExpr> unionRight, SourceLocation location) implements Expression {
        public TypeExpr {
            kind = required(kind);
            name = required(name);
            arguments = immutableList(arguments);
            unionRight = Objects.requireNonNull(unionRight, "unionRight");
            location = required(location);
        }

        public TypeExpr(String name, SourceLocation location) {
            this(TypeExprKind.NAMED, name, List.of(), Optional.empty(), location);
        }

        public TypeExpr(TypeExprKind kind, String name, List<TypeExpr> arguments, SourceLocation location) {
            this(kind, name, arguments, Optional.empty(), location);
        }

        public enum TypeExprKind {
            NAMED,
            LIST,
            DICT,
            UNION
        }
    }

    private static Set<Node> immutableIdentitySet(Set<Node> values) {
        Objects.requireNonNull(values, "values");
        Set<Node> copy = Collections.newSetFromMap(new IdentityHashMap<>());
        copy.addAll(values);
        return Collections.unmodifiableSet(copy);
    }

    private static <T> List<T> immutableList(List<T> values) {
        return List.copyOf(Objects.requireNonNull(values, "values"));
    }

    private static <T> T required(T value) {
        return Objects.requireNonNull(value);
    }
}
