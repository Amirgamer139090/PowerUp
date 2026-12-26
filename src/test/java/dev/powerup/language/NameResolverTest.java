package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.ast.Ast.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NameResolverTest {
    @Test
    void moduleAssignmentsAndReadsUseGlobalBindings() {
        ResolutionResult result = resolve("x = 1\ny = x\n");
        Scope module = result.moduleScope();
        Symbol x = symbol(result, module.id(), "x");

        assertEquals(ScopeKind.MODULE, module.kind());
        assertEquals(AccessCategory.GLOBAL, reference(result, module, "x", BindingRole.READ).category());
        assertEquals(x.id(), reference(result, module, "x", BindingRole.READ).symbolId());
        assertEquals(BindingRole.WRITE, reference(result, module, "x", BindingRole.WRITE).role());
        assertValid(result);
    }

    @Test
    void functionParametersAreLocal() {
        ResolutionResult result = resolve("def f(a):\n    return a\n");
        Scope function = functionScope(result, "f");
        Symbol parameter = symbol(result, function.id(), "a");

        assertEquals(SymbolKind.PARAMETER, parameter.kind());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "a", BindingRole.READ).category());
        assertEquals(result.moduleScope().id(), function.parentId().orElseThrow());
    }

    @Test
    void functionAssignmentsAreLocal() {
        ResolutionResult result = resolve("def f():\n    x = 1\n    return x\n");
        Scope function = functionScope(result, "f");

        assertEquals(AccessCategory.LOCAL, reference(result, function, "x", BindingRole.READ).category());
        assertEquals(SymbolKind.VARIABLE, symbol(result, function.id(), "x").kind());
    }

    @Test
    void assignmentsInsideConditionalBlocksAreLocal() {
        ResolutionResult result = resolve("def f():\n"
                + "    if True:\n"
                + "        x = 1\n"
                + "    elif False:\n"
                + "        y = 2\n"
                + "    else:\n"
                + "        z = 3\n"
                + "    return x + y + z\n");
        Scope function = functionScope(result, "f");

        assertEquals(Set.of("x", "y", "z"), function.localSymbols().stream().map(Symbol::name).collect(java.util.stream.Collectors.toSet()));
        assertEquals(AccessCategory.LOCAL, reference(result, function, "x", BindingRole.READ).category());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "y", BindingRole.READ).category());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "z", BindingRole.READ).category());
        assertEquals(1, result.scopes().stream().filter(Scope::isFunction).count());
    }

    @Test
    void assignmentsInsideLoopsAreLocal() {
        ResolutionResult result = resolve("def f():\n"
                + "    while True:\n"
                + "        x = 1\n"
                + "    for item in items:\n"
                + "        y = item\n"
                + "    return x + y + item\n");
        Scope function = functionScope(result, "f");

        assertEquals(AccessCategory.LOCAL, reference(result, function, "x", BindingRole.READ).category());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "y", BindingRole.READ).category());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "item", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, function, "items", BindingRole.READ).category());
        assertEquals(1, result.scopes().stream().filter(Scope::isFunction).count());
    }

    @Test
    void readBeforeAssignmentRemainsLocal() {
        ResolutionResult result = resolve("x = 10\ndef f():\n    return x\n    x = 1\n");
        Scope function = functionScope(result, "f");
        Symbol local = symbol(result, function.id(), "x");
        Symbol global = symbol(result, result.moduleScope().id(), "x");

        assertNotEquals(global.id(), local.id());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "x", BindingRole.READ).category());
        assertEquals(local.id(), reference(result, function, "x", BindingRole.READ).symbolId());
        assertValid(result);
    }

    @Test
    void nestedFunctionCapturesEnclosingVariable() {
        ResolutionResult result = resolve("def outer():\n"
                + "    x = 1\n"
                + "    def inner():\n"
                + "        return x\n"
                + "    return inner\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "inner");
        Symbol captured = symbol(result, outer.id(), "x");

        assertTrue(captured.captured());
        assertEquals(captured.id(), captured.cellId().orElseThrow());
        assertEquals(List.of(captured.id()), ids(inner.freeVariables()));
        assertEquals(List.of(captured.id()), ids(outer.capturedSymbols()));
        assertEquals(AccessCategory.FREE, reference(result, inner, "x", BindingRole.READ).category());
        assertEquals(captured.id(), reference(result, inner, "x", BindingRole.READ).symbolId());
        assertEquals(AccessCategory.CELL, reference(result, outer, "x", BindingRole.WRITE).category());
        assertEquals(outer.id(), inner.parentId().orElseThrow());
    }

    @Test
    void multipleLevelsCaptureThroughIntermediateScopes() {
        ResolutionResult result = resolve("def a():\n"
                + "    x = 1\n"
                + "    def b():\n"
                + "        def c():\n"
                + "            return x\n"
                + "        return c\n"
                + "    return b\n");
        Scope a = functionScope(result, "a");
        Scope b = functionScope(result, "b");
        Scope c = functionScope(result, "c");
        Symbol captured = symbol(result, a.id(), "x");

        assertTrue(captured.captured());
        assertEquals(List.of(captured.id()), ids(b.freeVariables()));
        assertEquals(List.of(captured.id()), ids(c.freeVariables()));
        assertEquals(AccessCategory.FREE, reference(result, c, "x", BindingRole.READ).category());
        assertEquals(captured.id(), reference(result, c, "x", BindingRole.READ).symbolId());
    }

    @Test
    void onlyReferencedVariablesAreCaptured() {
        ResolutionResult result = resolve("def outer():\n"
                + "    x = 1\n"
                + "    y = 2\n"
                + "    def inner():\n"
                + "        return x\n"
                + "    return inner\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "inner");
        Symbol x = symbol(result, outer.id(), "x");
        Symbol y = symbol(result, outer.id(), "y");

        assertTrue(x.captured());
        assertFalse(y.captured());
        assertEquals(List.of(x.id()), ids(outer.capturedSymbols()));
        assertEquals(List.of(x.id()), ids(inner.freeVariables()));
    }

    @Test
    void shadowingDoesNotCaptureOuterVariable() {
        ResolutionResult result = resolve("def outer():\n"
                + "    x = 1\n"
                + "    def inner():\n"
                + "        x = 2\n"
                + "        return x\n"
                + "    return inner\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "inner");
        Symbol outerX = symbol(result, outer.id(), "x");
        Symbol innerX = symbol(result, inner.id(), "x");

        assertNotEquals(outerX.id(), innerX.id());
        assertFalse(outerX.captured());
        assertEquals(AccessCategory.LOCAL, reference(result, inner, "x", BindingRole.READ).category());
        assertTrue(inner.freeVariables().isEmpty());
    }

    @Test
    void siblingFunctionsHaveIndependentScopes() {
        ResolutionResult result = resolve("x = 10\n"
                + "def a():\n"
                + "    x = 1\n"
                + "    return x\n"
                + "def b():\n"
                + "    return x\n");
        Scope a = functionScope(result, "a");
        Scope b = functionScope(result, "b");
        Symbol global = symbol(result, result.moduleScope().id(), "x");

        assertNotEquals(a.id(), b.id());
        assertFalse(symbol(result, a.id(), "x").captured());
        assertEquals(AccessCategory.GLOBAL, reference(result, b, "x", BindingRole.READ).category());
        assertEquals(global.id(), reference(result, b, "x", BindingRole.READ).symbolId());
        assertTrue(b.freeVariables().isEmpty());
    }

    @Test
    void unknownModuleGlobalsRemainRuntimeResolvable() {
        ResolutionResult result = resolve("x = 1\ny = x + missing + missing\n");
        Scope module = result.moduleScope();
        Symbol missing = symbol(result, module.id(), "missing");

        assertFalse(missing.declared());
        assertEquals(2, references(result, module, "missing").size());
        assertEquals(missing.id(), references(result, module, "missing").get(0).symbolId());
        assertEquals(missing.id(), references(result, module, "missing").get(1).symbolId());
        assertEquals(AccessCategory.GLOBAL, references(result, module, "missing").get(0).category());
        assertValid(result);
    }

    @Test
    void builtInReferencesUseCentralRegistry() {
        ResolutionResult result = resolve("result = len(items) + range(3)\n");
        Scope module = result.moduleScope();

        assertEquals(AccessCategory.BUILTIN, reference(result, module, "len", BindingRole.READ).category());
        assertEquals(AccessCategory.BUILTIN, reference(result, module, "range", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, module, "items", BindingRole.READ).category());
        Symbol len = result.symbol(reference(result, module, "len", BindingRole.READ).symbolId());
        assertEquals(ScopeKind.BUILTIN, result.scope(len.scopeId()).kind());
        assertValid(result);
    }

    @Test
    void unknownNamesAreNotTreatedAsBuiltins() {
        ResolutionResult result = resolve("missing(value)\n");
        Scope module = result.moduleScope();

        assertEquals(AccessCategory.GLOBAL, reference(result, module, "missing", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, module, "value", BindingRole.READ).category());
        assertFalse(symbol(result, module.id(), "missing").declared());
        assertFalse(BuiltinRegistry.defaults().contains("missing"));
        assertValid(result);
    }

    @Test
    void printReferencesUseTheBuiltinScope() {
        ResolutionResult result = resolve("print(value)\n");
        Scope module = result.moduleScope();

        assertEquals(AccessCategory.BUILTIN, reference(result, module, "print", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, module, "value", BindingRole.READ).category());
        assertTrue(BuiltinRegistry.defaults().contains("print"));
        assertValid(result);
    }

    @Test
    void functionDefinitionsIntroduceBindingsInEnclosingScope() {
        ResolutionResult result = resolve("def f():\n    pass\nx = f\n");
        Scope module = result.moduleScope();
        Symbol function = symbol(result, module.id(), "f");

        assertEquals(SymbolKind.FUNCTION, function.kind());
        assertEquals(AccessCategory.GLOBAL, reference(result, module, "f", BindingRole.READ).category());
        assertEquals(function.id(), reference(result, module, "f", BindingRole.READ).symbolId());
        assertEquals(module.id(), functionScope(result, "f").parentId().orElseThrow());
    }

    @Test
    void nestedFunctionDefinitionBindsInEnclosingFunction() {
        ResolutionResult result = resolve("def outer():\n"
                + "    def inner():\n"
                + "        pass\n"
                + "    return inner\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "inner");

        assertEquals(SymbolKind.FUNCTION, symbol(result, outer.id(), "inner").kind());
        assertEquals(AccessCategory.LOCAL, reference(result, outer, "inner", BindingRole.READ).category());
        assertEquals(outer.id(), inner.parentId().orElseThrow());
    }

    @Test
    void deterministicSymbolIdsAndResolutionResults() {
        String source = "def outer():\n    x = 1\n    def inner():\n        return x\n    return inner\n";
        ResolutionResult first = resolve(source);
        ResolutionResult second = resolve(source);

        assertEquals(first.scopes().stream().map(Scope::id).toList(), second.scopes().stream().map(Scope::id).toList());
        assertEquals(first.symbols().stream().map(Symbol::id).toList(), second.symbols().stream().map(Symbol::id).toList());
        assertEquals(signatures(first), signatures(second));
        assertEquals(first.symbols().size(), first.symbols().stream().map(Symbol::id).distinct().count());
        assertEquals(first.scopes().size(), first.scopes().stream().map(Scope::id).distinct().count());
    }

    @Test
    void diagnosticsUseExactSourceLocations() {
        SourceLocation definition = new SourceLocation(0, 1, 1);
        SourceLocation firstParameter = new SourceLocation(4, 1, 7);
        SourceLocation duplicateParameter = new SourceLocation(9, 1, 9);
        SourceLocation body = new SourceLocation(12, 2, 5);
        FunctionDefinition function = new FunctionDefinition(new Name("f", definition),
                List.of(new Name("a", firstParameter), new Name("a", duplicateParameter)),
                List.of(new PassStatement(body)), definition);
        Program program = new Program(List.of(function), definition);

        ResolutionResult result = NameResolver.resolve(program);

        assertEquals(1, result.diagnostics().size());
        ResolutionDiagnostic diagnostic = result.diagnostics().get(0);
        assertEquals(NameResolver.INVALID_BINDING_STRUCTURE, diagnostic.code());
        assertEquals(1, diagnostic.location().line());
        assertEquals(9, diagnostic.location().column());
        assertEquals(9, diagnostic.location().offset());
    }

    @Test
    void nestedControlFlowDoesNotCreateLexicalScopes() {
        ResolutionResult result = resolve("def f():\n"
                + "    if True:\n"
                + "        x = 1\n"
                + "    elif False:\n"
                + "        y = 2\n"
                + "    else:\n"
                + "        while True:\n"
                + "            z = 3\n"
                + "    for item in items:\n"
                + "        if item:\n"
                + "            q = item\n"
                + "    return x\n");
        Scope function = functionScope(result, "f");

        assertEquals(1, result.scopes().stream().filter(Scope::isFunction).count());
        assertEquals(Set.of("x", "y", "z", "item", "q"),
                function.localSymbols().stream().map(Symbol::name).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void resolutionResultsAreImmutable() {
        ResolutionResult result = resolve("x = 1\n");
        Scope module = result.moduleScope();
        Symbol x = symbol(result, module.id(), "x");

        assertThrows(UnsupportedOperationException.class, () -> result.scopes().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.symbols().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.references().clear());
        assertThrows(UnsupportedOperationException.class, () -> module.localSymbols().clear());
        assertThrows(UnsupportedOperationException.class, () -> x.declarationLocations().clear());
    }

    @Test
    void attributeNamesAreNotVariableReferences() {
        ResolutionResult result = resolve("mymodule.robot.move()\n");

        assertEquals(List.of("mymodule"), result.references().stream().map(BindingReference::name).toList());
        assertEquals(AccessCategory.GLOBAL, result.references().get(0).category());
        assertFalse(result.symbols().stream()
                .filter(symbol -> symbol.name().equals("mymodule"))
                .findFirst().orElseThrow().declared());
    }

    @Test
    void forTargetIsLocalAndIterableIsGlobal() {
        ResolutionResult result = resolve("def f():\n    for item in items:\n        process(item)\n");
        Scope function = functionScope(result, "f");

        assertEquals(SymbolKind.FOR_TARGET, symbol(result, function.id(), "item").kind());
        assertEquals(AccessCategory.LOCAL, reference(result, function, "item", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, function, "items", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, function, "process", BindingRole.READ).category());
    }

    @Test
    void moduleFunctionRecursionUsesGlobalBinding() {
        ResolutionResult result = resolve("def f():\n    return f\n");
        Scope function = functionScope(result, "f");
        Symbol functionSymbol = symbol(result, result.moduleScope().id(), "f");

        assertFalse(functionSymbol.captured());
        assertEquals(AccessCategory.GLOBAL, reference(result, function, "f", BindingRole.READ).category());
        assertTrue(function.freeVariables().isEmpty());
    }

    @Test
    void nestedFunctionRecursionCapturesFunctionBinding() {
        ResolutionResult result = resolve("def outer():\n"
                + "    def f():\n"
                + "        return f\n"
                + "    return f\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "f");
        Symbol functionSymbol = symbol(result, outer.id(), "f");

        assertTrue(functionSymbol.captured());
        assertEquals(AccessCategory.FREE, reference(result, inner, "f", BindingRole.READ).category());
        assertEquals(AccessCategory.CELL, reference(result, outer, "f", BindingRole.READ).category());
        assertEquals(List.of(functionSymbol.id()), ids(inner.freeVariables()));
    }

    @Test
    void localBindingShadowsBuiltinEvenBeforeAssignment() {
        ResolutionResult result = resolve("def f():\n    return len\n    len = 1\n");
        Scope function = functionScope(result, "f");
        Symbol local = symbol(result, function.id(), "len");

        assertEquals(AccessCategory.LOCAL, reference(result, function, "len", BindingRole.READ).category());
        assertEquals(local.id(), reference(result, function, "len", BindingRole.READ).symbolId());
        assertNotEquals(0, local.scopeId());
    }

    @Test
    void nestedUnknownGlobalDoesNotCreateCapture() {
        ResolutionResult result = resolve("def outer():\n"
                + "    def inner():\n"
                + "        return missing\n"
                + "    return inner\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "inner");
        Symbol missing = symbol(result, result.moduleScope().id(), "missing");

        assertFalse(missing.declared());
        assertEquals(AccessCategory.GLOBAL, reference(result, inner, "missing", BindingRole.READ).category());
        assertTrue(inner.freeVariables().isEmpty());
        assertTrue(outer.capturedSymbols().isEmpty());
        assertValid(result);
    }

    @Test
    void scopeTreeLinksParentsAndChildren() {
        ResolutionResult result = resolve("def outer():\n    def inner():\n        pass\n    return inner\n");
        Scope outer = functionScope(result, "outer");
        Scope inner = functionScope(result, "inner");

        assertEquals(List.of(inner.id()), outer.childIds());
        assertEquals(outer.id(), inner.parentId().orElseThrow());
        assertEquals(List.of(outer.id()), result.moduleScope().childIds());
        assertEquals(List.of(result.moduleScope().id()), result.scope(0).childIds());
    }

    @Test
    void customBuiltinRegistryIsCentralizedAndImmutable() {
        Program program = program("custom + len\n");
        ResolutionResult result = NameResolver.resolve(program, new BuiltinRegistry(Set.of("custom")));
        Scope module = result.moduleScope();

        assertEquals(AccessCategory.BUILTIN, reference(result, module, "custom", BindingRole.READ).category());
        assertEquals(AccessCategory.GLOBAL, reference(result, module, "len", BindingRole.READ).category());
        BuiltinRegistry registry = new BuiltinRegistry(Set.of("custom"));
        assertThrows(UnsupportedOperationException.class, () -> registry.names().add("other"));
    }

    @Test
    void emptyProgramHasBuiltinAndModuleScopes() {
        ResolutionResult result = resolve("");

        assertEquals(List.of(ScopeKind.BUILTIN, ScopeKind.MODULE),
                result.scopes().stream().map(Scope::kind).toList());
        assertTrue(result.moduleScope().localSymbols().isEmpty());
        assertTrue(result.references().isEmpty());
        assertEquals(0, result.moduleScope().parentId().orElseThrow());
        assertValid(result);
    }

    private static Program program(String source) {
        LexerResult lexerResult = Lexer.lex(source);
        assertFalse(lexerResult.hasErrors(), lexerResult.diagnostics().toString());
        ParseResult parseResult = Parser.parse(lexerResult.tokens());
        assertFalse(parseResult.hasErrors(), parseResult.diagnostics().toString());
        return parseResult.program();
    }

    private static ResolutionResult resolve(String source) {
        return NameResolver.resolve(program(source));
    }

    private static Scope functionScope(ResolutionResult result, String name) {
        return result.scopes().stream()
                .filter(scope -> scope.function().isPresent())
                .filter(scope -> scope.function().orElseThrow().name().name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static Symbol symbol(ResolutionResult result, int scopeId, String name) {
        return result.symbols().stream()
                .filter(symbol -> symbol.scopeId() == scopeId && symbol.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static BindingReference reference(ResolutionResult result, Scope scope, String name, BindingRole role) {
        return references(result, scope, name).stream()
                .filter(reference -> reference.role() == role)
                .findFirst()
                .orElseThrow();
    }

    private static List<BindingReference> references(ResolutionResult result, Scope scope, String name) {
        return result.referencesInScope(scope.id()).stream()
                .filter(reference -> reference.name().equals(name))
                .toList();
    }

    private static List<Integer> ids(List<Symbol> symbols) {
        return symbols.stream().map(Symbol::id).toList();
    }

    private static List<String> signatures(ResolutionResult result) {
        return result.references().stream()
                .map(reference -> reference.name() + ":" + reference.symbolId() + ":" + reference.scopeId()
                        + ":" + reference.category() + ":" + reference.role() + ":"
                        + reference.location().line() + ":" + reference.location().column())
                .toList();
    }

    private static void assertValid(ResolutionResult result) {
        assertTrue(result.isValid(), result.diagnostics().toString());
        assertFalse(result.hasErrors());
    }
}
