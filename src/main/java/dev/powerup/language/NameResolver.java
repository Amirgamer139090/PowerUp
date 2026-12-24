package dev.powerup.language;

import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public final class NameResolver {
    public static final String INVALID_BINDING_STRUCTURE = "INVALID_BINDING_STRUCTURE";
    public static final String UNSUPPORTED_BINDING_FORM = "UNSUPPORTED_BINDING_FORM";
    public static final String INVALID_SCOPE_RELATIONSHIP = "INVALID_SCOPE_RELATIONSHIP";
    public static final String RESOLUTION_CONSISTENCY_ERROR = "RESOLUTION_CONSISTENCY_ERROR";
    public static final String UNKNOWN_EXCEPTION_TYPE = "UNKNOWN_EXCEPTION_TYPE";
    public static final String YIELD_OUTSIDE_GENERATOR = "YIELD_OUTSIDE_GENERATOR";

    private NameResolver() {
    }

    public static ResolutionResult resolve(Program program) {
        return resolve(program, BuiltinRegistry.defaults());
    }

    public static ResolutionResult resolve(Program program, BuiltinRegistry registry) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(registry, "registry");
        return new Resolver(registry).run(program);
    }

    private static final class Resolver {
        private final BuiltinRegistry registry;
        private final List<ResolutionDiagnostic> diagnostics = new ArrayList<>();
        private final List<ScopeBuilder> scopes = new ArrayList<>();
        private final List<SymbolBuilder> symbols = new ArrayList<>();
        private final List<ResolvedReference> resolvedReferences = new ArrayList<>();
        private final Map<FunctionDefinition, ScopeBuilder> functionScopes = new IdentityHashMap<>();
        private final Map<ScopeBuilder, FunctionDefinition> functionDefinitions = new IdentityHashMap<>();
        private final Map<ClassDefinition, ScopeBuilder> classScopes = new IdentityHashMap<>();
        private final Map<MethodDefinition, ScopeBuilder> methodScopes = new IdentityHashMap<>();
        private final Set<ScopeBuilder> lambdaScopes = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<String, SymbolBuilder> syntheticGlobals = new LinkedHashMap<>();
        private ScopeBuilder builtinScope;
        private ScopeBuilder moduleScope;
        private int nextScopeId;
        private int nextSymbolId;

        private Resolver(BuiltinRegistry registry) {
            this.registry = registry;
        }

        private ResolutionResult run(Program program) {
            builtinScope = newScope(ScopeKind.BUILTIN, null, new SourceLocation(0, 1, 1));
            for (String name : registry.names()) {
                SymbolBuilder symbol = newSymbol(builtinScope, name, SymbolKind.BUILTIN, true);
                builtinScope.declarations.put(name, symbol);
            }
            moduleScope = newScope(ScopeKind.MODULE, builtinScope, program.location());
            builtinScope.children.add(moduleScope);
            collectDeclarations(program.statements(), moduleScope);
            buildChildScopes(program.statements(), moduleScope);
            resolveStatements(program.statements(), moduleScope);
            checkConsistency();
            return finish();
        }

        private ScopeBuilder newScope(ScopeKind kind, ScopeBuilder parent, SourceLocation location) {
            ScopeBuilder scope = new ScopeBuilder(nextScopeId++, kind, parent, location);
            scopes.add(scope);
            return scope;
        }

        private SymbolBuilder newSymbol(ScopeBuilder scope, String name, SymbolKind kind, boolean declared) {
            SymbolBuilder symbol = new SymbolBuilder(nextSymbolId++, name, scope, kind, declared);
            symbols.add(symbol);
            return symbol;
        }

        private SymbolBuilder declare(ScopeBuilder scope, Name name, SymbolKind kind) {
            SymbolBuilder existing = scope.declarations.get(name.name());
            if (existing != null) {
                existing.declarationLocations.add(name.location());
                return existing;
            }
            SymbolBuilder symbol = newSymbol(scope, name.name(), kind, true);
            symbol.declarationLocations.add(name.location());
            scope.declarations.put(name.name(), symbol);
            return symbol;
        }

        private void collectDeclarations(List<Statement> statements, ScopeBuilder scope) {
            for (Statement statement : statements) {
                switch (statement) {
                    case Assignment assignment -> declare(scope, assignment.target(), SymbolKind.VARIABLE);
                    case UnpackAssignment unpack -> declareUnpackTargets(unpack.targets(), scope);
                    case ListAppendStatement ignored -> {
                    }
                    case FunctionDefinition function -> declare(scope, function.name(), SymbolKind.FUNCTION);
                    case ClassDefinition classDefinition -> declare(scope, classDefinition.name(), SymbolKind.CLASS);
                    case ImportStatement importStatement -> {
                        for (ImportStatement.ModuleAlias module : importStatement.modules()) {
                            declare(scope, new Name(module.bindingName(), module.location()), SymbolKind.VARIABLE);
                        }
                    }
                    case FromImportStatement fromImportStatement -> {
                        for (FromImportStatement.ImportName imported : fromImportStatement.names()) {
                            declare(scope, new Name(imported.bindingName(), imported.location()), SymbolKind.VARIABLE);
                        }
                    }
                    case ExportStatement exportStatement -> {
                    }
                    case AttributeAssignment assignment -> {
                    }
                    case IfStatement ifStatement -> {
                        collectDeclarations(ifStatement.thenBody(), scope);
                        for (ElifBranch branch : ifStatement.elifBranches()) {
                            collectDeclarations(branch.body(), scope);
                        }
                        collectDeclarations(ifStatement.elseBody(), scope);
                    }
                    case WhileStatement whileStatement -> collectDeclarations(whileStatement.body(), scope);
                    case ForStatement forStatement -> {
                        declare(scope, forStatement.target(), SymbolKind.FOR_TARGET);
                        collectDeclarations(forStatement.body(), scope);
                    }
                    case TryStatement tryStatement -> {
                        collectDeclarations(tryStatement.body(), scope);
                        for (ExceptClause handler : tryStatement.handlers()) {
                            handler.binding().ifPresent(name -> declare(scope, name, SymbolKind.VARIABLE));
                            collectDeclarations(handler.body(), scope);
                        }
                        collectDeclarations(tryStatement.elseBody(), scope);
                        collectDeclarations(tryStatement.finallyBody(), scope);
                    }
                    case RaiseStatement ignored -> {
                    }
                    case ExpressionStatement ignored -> {
                    }
                    case ReturnStatement ignored -> {
                    }
                    case YieldStatement ignored -> {
                    }
                    case BreakStatement ignored -> {
                    }
                    case ContinueStatement ignored -> {
                    }
                    case PassStatement ignored -> {
                    }
                    default -> {
                    }
                }
            }
        }

        private void buildChildScopes(List<Statement> statements, ScopeBuilder scope) {
            for (Statement statement : statements) {
                switch (statement) {
                    case FunctionDefinition function -> {
                        ScopeBuilder child = newScope(ScopeKind.FUNCTION, scope, function.location());
                        scope.children.add(child);
                        functionScopes.put(function, child);
                        functionDefinitions.put(child, function);
                        for (Name parameter : function.parameters()) {
                            if (child.declarations.containsKey(parameter.name())) {
                                report(parameter.location(), INVALID_BINDING_STRUCTURE,
                                        "Duplicate function parameter '" + parameter.name() + "'.");
                            }
                            declare(child, parameter, SymbolKind.PARAMETER);
                        }
                        collectDeclarations(function.body(), child);
                        buildChildScopes(function.body(), child);
                    }
                    case ClassDefinition classDefinition -> {
                        ScopeBuilder classScope = newScope(ScopeKind.CLASS, scope, classDefinition.location());
                        scope.children.add(classScope);
                        classScopes.put(classDefinition, classScope);
                        functionScopes.put(classDefinition.classBody(), classScope);
                        functionDefinitions.put(classScope, classDefinition.classBody());
                        for (ClassItem item : classDefinition.items()) {
                            switch (item) {
                                case FieldDeclaration field -> declare(classScope, field.name(), SymbolKind.FIELD);
                                case ClassAttribute attribute ->
                                        declare(classScope, attribute.name(), SymbolKind.CLASS_ATTRIBUTE);
                                case MethodDefinition method -> {
                                    declare(classScope, method.function().name(), SymbolKind.METHOD);
                                    ScopeBuilder methodScope = newScope(ScopeKind.FUNCTION, classScope,
                                            method.function().location());
                                    classScope.children.add(methodScope);
                                    methodScopes.put(method, methodScope);
                                    functionScopes.put(method.function(), methodScope);
                                    functionDefinitions.put(methodScope, method.function());
                                    for (Name parameter : method.function().parameters()) {
                                        if (methodScope.declarations.containsKey(parameter.name())) {
                                            report(parameter.location(), INVALID_BINDING_STRUCTURE,
                                                    "Duplicate method parameter '" + parameter.name() + "'.");
                                        }
                                        declare(methodScope, parameter, SymbolKind.PARAMETER);
                                    }
                                    collectDeclarations(method.function().body(), methodScope);
                                    buildChildScopes(method.function().body(), methodScope);
                                }
                                case ClassPass ignored -> {
                                }
                            }
                        }
                    }
                    case IfStatement ifStatement -> {
                        buildChildScopes(ifStatement.thenBody(), scope);
                        for (ElifBranch branch : ifStatement.elifBranches()) {
                            buildChildScopes(branch.body(), scope);
                        }
                        buildChildScopes(ifStatement.elseBody(), scope);
                    }
                    case WhileStatement whileStatement -> buildChildScopes(whileStatement.body(), scope);
                    case ForStatement forStatement -> buildChildScopes(forStatement.body(), scope);
                    case TryStatement tryStatement -> {
                        buildChildScopes(tryStatement.body(), scope);
                        for (ExceptClause handler : tryStatement.handlers()) {
                            buildChildScopes(handler.body(), scope);
                        }
                        buildChildScopes(tryStatement.elseBody(), scope);
                        buildChildScopes(tryStatement.finallyBody(), scope);
                    }
                    default -> {
                    }
                }
            }
        }

        private void declareUnpackTargets(List<UnpackTarget> targets, ScopeBuilder scope) {
            for (UnpackTarget target : targets) {
                if (target.nested()) {
                    declareUnpackTargets(target.children(), scope);
                } else {
                    declare(scope, target.name(), SymbolKind.VARIABLE);
                }
            }
        }

        private void resolveUnpackTargets(List<UnpackTarget> targets, ScopeBuilder scope) {
            for (UnpackTarget target : targets) {
                if (target.nested()) {
                    resolveUnpackTargets(target.children(), scope);
                } else {
                    resolveName(target.name(), scope, BindingRole.WRITE);
                }
            }
        }

        private void resolveStatements(List<Statement> statements, ScopeBuilder scope) {
            for (Statement statement : statements) {
                resolveStatement(statement, scope);
            }
        }

        private void resolveStatement(Statement statement, ScopeBuilder scope) {
            switch (statement) {
                case Assignment assignment -> {
                    resolveName(assignment.target(), scope, BindingRole.WRITE);
                    resolveExpression(assignment.value(), scope);
                }
                case UnpackAssignment unpack -> {
                    resolveUnpackTargets(unpack.targets(), scope);
                    resolveExpression(unpack.value(), scope);
                }
                case SubscriptAssignment subscriptAssignment -> {
                    resolveExpression(subscriptAssignment.target(), scope);
                    resolveExpression(subscriptAssignment.value(), scope);
                }
                case ListAppendStatement append -> {
                    resolveName(append.target(), scope, BindingRole.READ);
                    resolveExpression(append.value(), scope);
                }
                case ExpressionStatement expressionStatement -> resolveExpression(expressionStatement.expression(), scope);
                case FunctionDefinition function -> {
                    ScopeBuilder functionScope = functionScopes.get(function);
                    if (functionScope == null) {
                        report(function.location(), RESOLUTION_CONSISTENCY_ERROR,
                                "Function definition has no constructed scope.");
                        return;
                    }
                    resolveName(function.name(), scope, BindingRole.DECLARATION);
                    for (Optional<Expression> defaultValue : function.defaults()) {
                        defaultValue.ifPresent(value -> resolveExpression(value, scope));
                    }
                    for (Name parameter : function.parameters()) {
                        resolveName(parameter, functionScope, BindingRole.DECLARATION);
                    }
                    resolveStatements(function.body(), functionScope);
                }
                case ClassDefinition classDefinition -> {
                    ScopeBuilder classScope = classScopes.get(classDefinition);
                    if (classScope == null) {
                        report(classDefinition.location(), RESOLUTION_CONSISTENCY_ERROR,
                                "Class definition has no constructed scope.");
                        return;
                    }
                    resolveName(classDefinition.name(), scope, BindingRole.DECLARATION);
                    classDefinition.base().ifPresent(base -> resolveExpression(base, scope));
                    for (ClassItem item : classDefinition.items()) {
                        switch (item) {
                            case FieldDeclaration field -> resolveName(field.name(), classScope,
                                    BindingRole.DECLARATION);
                            case ClassAttribute attribute -> {
                                resolveName(attribute.name(), classScope, BindingRole.WRITE);
                                resolveExpression(attribute.value(), classScope);
                            }
                            case MethodDefinition method -> {
                                ScopeBuilder methodScope = methodScopes.get(method);
                                if (methodScope == null) {
                                    report(method.location(), RESOLUTION_CONSISTENCY_ERROR,
                                            "Method definition has no constructed scope.");
                                    continue;
                                }
                                resolveName(method.function().name(), classScope, BindingRole.DECLARATION);
                                for (Optional<Expression> defaultValue : method.function().defaults()) {
                                    defaultValue.ifPresent(value -> resolveExpression(value, classScope));
                                }
                                for (Name parameter : method.function().parameters()) {
                                    resolveName(parameter, methodScope, BindingRole.DECLARATION);
                                }
                                resolveStatements(method.function().body(), methodScope);
                            }
                            case ClassPass ignored -> {
                            }
                        }
                    }
                }
                case AttributeAssignment assignment -> {
                    resolveExpression(assignment.target().object(), scope);
                    resolveExpression(assignment.value(), scope);
                }
                case IfStatement ifStatement -> {
                    resolveExpression(ifStatement.condition(), scope);
                    resolveStatements(ifStatement.thenBody(), scope);
                    for (ElifBranch branch : ifStatement.elifBranches()) {
                        resolveExpression(branch.condition(), scope);
                        resolveStatements(branch.body(), scope);
                    }
                    resolveStatements(ifStatement.elseBody(), scope);
                }
                case WhileStatement whileStatement -> {
                    resolveExpression(whileStatement.condition(), scope);
                    resolveStatements(whileStatement.body(), scope);
                }
                case ForStatement forStatement -> {
                    resolveName(forStatement.target(), scope, BindingRole.DECLARATION);
                    resolveExpression(forStatement.iterable(), scope);
                    resolveStatements(forStatement.body(), scope);
                }
                case TryStatement tryStatement -> {
                    resolveStatements(tryStatement.body(), scope);
                    for (ExceptClause handler : tryStatement.handlers()) {
                        if (handler.exceptionType().isEmpty() && handler.binding().isPresent()) {
                            report(handler.binding().orElseThrow().location(), INVALID_BINDING_STRUCTURE,
                                    "A named exception binding requires an exception type.");
                        }
                        if (handler.exceptionType().isPresent()) {
                            Name type = handler.exceptionType().orElseThrow();
                            if (!registry.contains(type.name())) {
                                report(type.location(), UNKNOWN_EXCEPTION_TYPE,
                                        "Unknown language exception type '" + type.name() + "'.");
                            }
                        }
                        handler.binding().ifPresent(name -> resolveName(name, scope, BindingRole.DECLARATION));
                        resolveStatements(handler.body(), scope);
                    }
                    resolveStatements(tryStatement.elseBody(), scope);
                    resolveStatements(tryStatement.finallyBody(), scope);
                }
                case RaiseStatement raiseStatement -> resolveExpression(raiseStatement.value(), scope);
                case ReturnStatement returnStatement -> returnStatement.value()
                        .ifPresent(value -> resolveExpression(value, scope));
                case YieldStatement yieldStatement -> {
                    FunctionDefinition function = functionDefinitions.get(scope);
                    if (scope.kind != ScopeKind.FUNCTION || lambdaScopes.contains(scope)
                            || function == null || !function.generator()) {
                        report(yieldStatement.location(), YIELD_OUTSIDE_GENERATOR,
                                "Yield statement is only valid inside a generator function.");
                    }
                    yieldStatement.value().ifPresent(value -> resolveExpression(value, scope));
                }
                case BreakStatement ignored -> {
                }
                case ContinueStatement ignored -> {
                }
                case PassStatement ignored -> {
                }
                case ImportStatement importStatement -> {
                    if (scope.kind != ScopeKind.MODULE) {
                        report(importStatement.location(), UNSUPPORTED_BINDING_FORM,
                                "Import statements are only allowed at module level.");
                    }
                }
                case FromImportStatement fromImportStatement -> {
                    if (scope.kind != ScopeKind.MODULE) {
                        report(fromImportStatement.location(), UNSUPPORTED_BINDING_FORM,
                                "Import statements are only allowed at module level.");
                    }
                }
                case ExportStatement exportStatement -> {
                    if (scope.kind != ScopeKind.MODULE) {
                        report(exportStatement.location(), UNSUPPORTED_BINDING_FORM,
                                "Export statements are only allowed at module level.");
                    }
                    for (Name name : exportStatement.names()) {
                        resolveName(name, scope, BindingRole.READ);
                    }
                }
                default -> reportUnsupported(statement);
            }
        }

        private void resolveExpression(Expression expression, ScopeBuilder scope) {
            switch (expression) {
                case Literal ignored -> {
                }
                case Name name -> resolveName(name, scope, BindingRole.READ);
                case UnaryExpression unary -> resolveExpression(unary.operand(), scope);
                case AwaitExpression await -> resolveExpression(await.operand(), scope);
                case BinaryExpression binary -> {
                    resolveExpression(binary.left(), scope);
                    resolveExpression(binary.right(), scope);
                }
                case ComparisonExpression comparison -> {
                    resolveExpression(comparison.left(), scope);
                    resolveExpression(comparison.right(), scope);
                }
                case ConditionalExpression conditional -> {
                    resolveExpression(conditional.condition(), scope);
                    resolveExpression(conditional.ifTrue(), scope);
                    resolveExpression(conditional.ifFalse(), scope);
                }
                case FunctionCall call -> {
                    resolveExpression(call.callee(), scope);
                    for (Expression argument : call.arguments()) {
                        resolveExpression(argument, scope);
                    }
                    for (KeywordArgument keyword : call.keywords()) {
                        resolveExpression(keyword.value(), scope);
                    }
                    call.positionalExpansion().ifPresent(value -> resolveExpression(value, scope));
                    call.keywordExpansion().ifPresent(value -> resolveExpression(value, scope));
                }
                case AttributeAccess access -> resolveExpression(access.object(), scope);
                case ListLiteral list -> {
                    for (Expression element : list.elements()) {
                        resolveExpression(element, scope);
                    }
                }
                case DictLiteral dict -> {
                    for (DictEntry entry : dict.entries()) {
                        resolveExpression(entry.key(), scope);
                        resolveExpression(entry.value(), scope);
                    }
                }
                case ListComprehension comprehension -> resolveExpression(comprehension.loweredCall(), scope);
                case DictComprehension comprehension -> resolveExpression(comprehension.loweredCall(), scope);
                case Subscript subscript -> {
                    resolveExpression(subscript.object(), scope);
                    resolveExpression(subscript.index(), scope);
                }
                case Slice slice -> {
                    resolveExpression(slice.object(), scope);
                    slice.start().ifPresent(e -> resolveExpression(e, scope));
                    slice.stop().ifPresent(e -> resolveExpression(e, scope));
                    slice.step().ifPresent(e -> resolveExpression(e, scope));
                }
                case SuperExpression ignored -> {
                }
                case LambdaExpression lambda -> {
                    FunctionDefinition definition = lambda.definition();
                    ScopeBuilder lambdaScope = newScope(ScopeKind.FUNCTION, scope, definition.location());
                    scope.children.add(lambdaScope);
                    lambdaScopes.add(lambdaScope);
                    functionDefinitions.put(lambdaScope, definition);
                    for (Name parameter : definition.parameters()) {
                        if (lambdaScope.declarations.containsKey(parameter.name())) {
                            report(parameter.location(), INVALID_BINDING_STRUCTURE,
                                    "Duplicate lambda parameter '" + parameter.name() + "'.");
                        }
                        declare(lambdaScope, parameter, SymbolKind.PARAMETER);
                    }
                    collectDeclarations(definition.body(), lambdaScope);
                    resolveStatements(definition.body(), lambdaScope);
                }
                default -> reportUnsupported(expression);
            }
        }

        private void resolveName(Name name, ScopeBuilder scope, BindingRole role) {
            SymbolBuilder symbol = lookup(scope, name.name());
            if (symbol == null) {
                report(name.location(), RESOLUTION_CONSISTENCY_ERROR,
                        "Unable to construct a binding for '" + name.name() + "'.");
                return;
            }
            resolvedReferences.add(new ResolvedReference(name, scope, symbol, role));
            if (symbol.scope.kind == ScopeKind.FUNCTION && symbol.scope != scope) {
                registerCapture(scope, symbol, name.location());
            } else if (symbol.scope.kind == ScopeKind.CLASS && symbol.scope != scope) {
                report(name.location(), UNSUPPORTED_BINDING_FORM,
                        "Class member '" + name.name() + "' is only accessible in its class body.");
            }
        }

        private SymbolBuilder lookup(ScopeBuilder scope, String name) {
            ScopeBuilder current = scope;
            boolean skipClassScope = scope.kind == ScopeKind.FUNCTION;
            while (current != null) {
                if (!(skipClassScope && current.kind == ScopeKind.CLASS)) {
                    SymbolBuilder declared = current.declarations.get(name);
                    if (declared != null) {
                        return declared;
                    }
                }
                if (current == builtinScope) {
                    return null;
                }
                if (current == moduleScope) {
                    SymbolBuilder builtin = builtinScope.declarations.get(name);
                    if (builtin != null) {
                        return builtin;
                    }
                    return syntheticGlobal(name);
                }
                current = current.parent;
            }
            return null;
        }

        private SymbolBuilder syntheticGlobal(String name) {
            return syntheticGlobals.computeIfAbsent(name,
                    key -> newSymbol(moduleScope, key, SymbolKind.MODULE_GLOBAL, false));
        }

        private void registerCapture(ScopeBuilder referenceScope, SymbolBuilder symbol, SourceLocation location) {
            if (referenceScope.kind != ScopeKind.FUNCTION && referenceScope.kind != ScopeKind.CLASS) {
                return;
            }
            ScopeBuilder declaringScope = symbol.scope;
            ScopeBuilder current = referenceScope;
            boolean skipClassScope = referenceScope.kind == ScopeKind.FUNCTION;
            while (current != null && current != declaringScope) {
                if ((current.kind == ScopeKind.FUNCTION || current.kind == ScopeKind.CLASS)
                        && !(skipClassScope && current.kind == ScopeKind.CLASS)) {
                    current.freeVariables.add(symbol);
                }
                current = current.parent;
            }
            if (current != declaringScope) {
                report(location, INVALID_SCOPE_RELATIONSHIP,
                        "Captured symbol '" + symbol.name + "' is not in an enclosing function scope.");
                return;
            }
            declaringScope.capturedSymbols.add(symbol);
            symbol.captured = true;
        }

        private void checkConsistency() {
            for (ScopeBuilder scope : scopes) {
                if (scope.parent != null && !scopes.contains(scope.parent)) {
                    report(scope.location, INVALID_SCOPE_RELATIONSHIP, "Scope parent is missing.");
                }
                for (ScopeBuilder child : scope.children) {
                    if (child.parent != scope) {
                        report(child.location, INVALID_SCOPE_RELATIONSHIP, "Scope child has an inconsistent parent.");
                    }
                }
                for (SymbolBuilder symbol : scope.declarations.values()) {
                    if (symbol.scope != scope) {
                        report(scope.location, RESOLUTION_CONSISTENCY_ERROR, "Symbol has an inconsistent scope.");
                    }
                }
            }
            for (ResolvedReference reference : resolvedReferences) {
                if (!scopes.contains(reference.scope) || !symbols.contains(reference.symbol)) {
                    report(reference.node.location(), RESOLUTION_CONSISTENCY_ERROR,
                            "Reference has an inconsistent scope or symbol.");
                    continue;
                }
                if (reference.symbol.scope.kind == ScopeKind.FUNCTION
                        && reference.symbol.scope != reference.scope
                        && !isAncestor(reference.symbol.scope, reference.scope)
                        || reference.symbol.scope.kind == ScopeKind.CLASS
                        && reference.symbol.scope != reference.scope) {
                    report(reference.node.location(), INVALID_SCOPE_RELATIONSHIP,
                            "Reference does not resolve to an enclosing function scope.");
                }
            }
        }

        private boolean isAncestor(ScopeBuilder ancestor, ScopeBuilder scope) {
            ScopeBuilder current = scope.parent;
            while (current != null) {
                if (current == ancestor) {
                    return true;
                }
                current = current.parent;
            }
            return false;
        }

        private ResolutionResult finish() {
            Map<SymbolBuilder, Symbol> symbolMap = new IdentityHashMap<>();
            for (SymbolBuilder builder : symbols) {
                symbolMap.put(builder, new Symbol(builder.id, builder.name, builder.scope.id, builder.kind,
                        List.copyOf(builder.declarationLocations), builder.declared, builder.captured));
            }

            Map<ScopeBuilder, Scope> scopeMap = new IdentityHashMap<>();
            List<Scope> scopeResults = new ArrayList<>();
            for (ScopeBuilder builder : scopes) {
                Scope scope = new Scope(builder.id, builder.kind,
                        builder.parent == null ? OptionalInt.empty() : OptionalInt.of(builder.parent.id),
                        builder.location, Optional.ofNullable(functionDefinitions.get(builder)),
                        symbolList(builder.declarations.values(), symbolMap, false),
                        symbolList(builder.freeVariables, symbolMap, true),
                        symbolList(builder.capturedSymbols, symbolMap, true),
                        builder.children.stream().map(child -> child.id).toList());
                scopeMap.put(builder, scope);
                scopeResults.add(scope);
            }

            List<BindingReference> references = new ArrayList<>();
            for (ResolvedReference reference : resolvedReferences) {
                references.add(new BindingReference(reference.node, reference.symbol.id, reference.scope.id,
                        category(reference.scope, reference.symbol), reference.role));
            }
            return new ResolutionResult(scopeMap.get(moduleScope), scopeResults,
                    symbolList(symbols, symbolMap, false), references, diagnostics);
        }

        private List<Symbol> symbolList(Iterable<SymbolBuilder> builders, Map<SymbolBuilder, Symbol> symbolMap,
                                        boolean sorted) {
            List<SymbolBuilder> ordered = new ArrayList<>();
            for (SymbolBuilder builder : builders) {
                ordered.add(builder);
            }
            if (sorted) {
                ordered.sort(Comparator.comparingInt(builder -> builder.id));
            }
            List<Symbol> result = new ArrayList<>();
            for (SymbolBuilder builder : ordered) {
                result.add(symbolMap.get(builder));
            }
            return List.copyOf(result);
        }

        private AccessCategory category(ScopeBuilder referenceScope, SymbolBuilder symbol) {
            if (symbol.scope == builtinScope) {
                return AccessCategory.BUILTIN;
            }
            if (symbol.scope.kind == ScopeKind.CLASS) {
                return AccessCategory.CLASS_MEMBER;
            }
            if (symbol.scope.kind == ScopeKind.MODULE) {
                return AccessCategory.GLOBAL;
            }
            if (symbol.scope == referenceScope) {
                return symbol.captured ? AccessCategory.CELL : AccessCategory.LOCAL;
            }
            return AccessCategory.FREE;
        }

        private void reportUnsupported(Node node) {
            report(node.location(), UNSUPPORTED_BINDING_FORM,
                    "Unsupported AST construct for name resolution: " + node.getClass().getSimpleName() + ".");
        }

        private void report(SourceLocation location, String code, String message) {
            diagnostics.add(new ResolutionDiagnostic(location, code, message));
        }
    }

    private record ResolvedReference(Name node, ScopeBuilder scope, SymbolBuilder symbol, BindingRole role) {
    }

    private static final class ScopeBuilder {
        private final int id;
        private final ScopeKind kind;
        private final ScopeBuilder parent;
        private final SourceLocation location;
        private final Map<String, SymbolBuilder> declarations = new LinkedHashMap<>();
        private final List<ScopeBuilder> children = new ArrayList<>();
        private final LinkedHashSet<SymbolBuilder> freeVariables = new LinkedHashSet<>();
        private final LinkedHashSet<SymbolBuilder> capturedSymbols = new LinkedHashSet<>();

        private ScopeBuilder(int id, ScopeKind kind, ScopeBuilder parent, SourceLocation location) {
            this.id = id;
            this.kind = kind;
            this.parent = parent;
            this.location = location;
        }
    }

    private static final class SymbolBuilder {
        private final int id;
        private final String name;
        private final ScopeBuilder scope;
        private final SymbolKind kind;
        private final boolean declared;
        private final List<SourceLocation> declarationLocations = new ArrayList<>();
        private boolean captured;

        private SymbolBuilder(int id, String name, ScopeBuilder scope, SymbolKind kind, boolean declared) {
            this.id = id;
            this.name = name;
            this.scope = scope;
            this.kind = kind;
            this.declared = declared;
        }
    }
}
