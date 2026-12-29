package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationDiagnosticCodes;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.ast.Ast.*;
import dev.powerup.runtime.pbc.PbcLimits;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GeneratorFrontendTest {
    @Test
    void yieldStatementsRetainValuesAndSourceLocations() {
        FunctionDefinition function = function("def numbers():\n    yield\n    yield 40 + 2\n");

        assertTrue(function.generator());
        YieldStatement bare = assertInstanceOf(YieldStatement.class, function.body().get(0));
        YieldStatement valued = assertInstanceOf(YieldStatement.class, function.body().get(1));
        assertTrue(bare.value().isEmpty());
        assertInstanceOf(BinaryExpression.class, valued.value().orElseThrow());
        assertLocation(bare, 2, 5);
        assertLocation(valued, 3, 5);
    }

    @Test
    void ordinaryFunctionsAreNotGenerators() {
        FunctionDefinition function = function("def ordinary():\n    return 1\n");

        assertFalse(function.generator());
        assertFalse(function.isGenerator());
    }

    @Test
    void nestedGeneratorDoesNotClassifyEnclosingFunction() {
        FunctionDefinition outer = function("def outer():\n"
                + "    if True:\n"
                + "        def inner():\n"
                + "            while True:\n"
                + "                yield 1\n"
                + "        return inner\n"
                + "    return 1\n");
        FunctionDefinition inner = (FunctionDefinition) ((IfStatement) outer.body().get(0)).thenBody().get(0);

        assertFalse(outer.generator());
        assertTrue(inner.generator());
        assertValid(outer);
    }

    @Test
    void nestedOrdinaryFunctionDoesNotInheritGeneratorStatus() {
        FunctionDefinition outer = function("def outer():\n"
                + "    yield 1\n"
                + "    def inner():\n"
                + "        return 1\n"
                + "    return\n");
        FunctionDefinition inner = (FunctionDefinition) outer.body().get(1);

        assertTrue(outer.generator());
        assertFalse(inner.generator());
        assertValid(outer);
    }

    @Test
    void generatorClosureRetainsLexicalCapture() {
        Program program = program("def outer():\n"
                + "    value = 7\n"
                + "    def inner():\n"
                + "        yield value\n"
                + "    return inner\n");
        ResolutionResult resolution = NameResolver.resolve(program);

        assertTrue(resolution.isValid(), resolution.diagnostics().toString());
        Scope outer = resolution.scopes().stream().filter(scope -> scope.function().isPresent()
                && scope.function().orElseThrow().name().name().equals("outer")).findFirst().orElseThrow();
        Scope inner = resolution.scopes().stream().filter(scope -> scope.function().isPresent()
                && scope.function().orElseThrow().name().name().equals("inner")).findFirst().orElseThrow();
        assertEquals(1, inner.freeVariables().size());
        assertEquals("value", inner.freeVariables().get(0).name());
        assertTrue(outer.capturedSymbols().stream().anyMatch(symbol -> symbol.name().equals("value")));
    }

    @Test
    void yieldAtModuleScopeIsRejectedByValidationAndResolution() {
        Program program = program("yield 1\n");
        ValidationResult validation = Validator.validate(program);
        ResolutionResult resolution = NameResolver.resolve(program);

        assertTrue(codes(validation).contains(Validator.YIELD_OUTSIDE_GENERATOR));
        assertTrue(resolution.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals(NameResolver.YIELD_OUTSIDE_GENERATOR)));
    }

    @Test
    void generatorReturnValuesAreRestrictedToNone() {
        Program valued = program("def f():\n    yield 1\n    return 2\n");
        ValidationResult validation = Validator.validate(valued);
        assertTrue(codes(validation).contains(Validator.GENERATOR_RETURN_VALUE_UNSUPPORTED));

        Program bare = program("def f():\n    yield 1\n    return\n");
        assertTrue(Validator.validate(bare).isValid(), Validator.validate(bare).diagnostics().toString());
    }

    @Test
    void constructedLambdaCannotInheritGeneratorYield() {
        SourceLocation location = new SourceLocation(0, 1, 1);
        FunctionDefinition lambdaDefinition = new FunctionDefinition(new Name("<lambda>", location), List.of(),
                List.of(new YieldStatement(Optional.empty(), location)), location);
        Program program = new Program(List.of(new ExpressionStatement(
                new LambdaExpression(lambdaDefinition, location), location)), location);

        ValidationResult validation = Validator.validate(program);
        ResolutionResult resolution = NameResolver.resolve(program);
        assertTrue(codes(validation).contains(Validator.YIELD_OUTSIDE_GENERATOR));
        assertTrue(resolution.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals(NameResolver.YIELD_OUTSIDE_GENERATOR)));
    }

    @Test
    void unsupportedYieldFormsAreRejected() {
        assertParseError("yield from items\n");
        assertParseError("def f():\n    yield send(1)\n");
        assertParseError("def f():\n    value = yield 1\n");
        assertParseError("def f():\n    yield (value for value in items)\n");
    }

    @Test
    void generatorCompilationUsesVersionedV2Bytecode() {
        CompilationResult result = Compiler.compile(program("def f():\n    yield 1\n"));

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertEquals(PbcModule.FORMAT_V2, module.header().formatVersion());
        assertEquals(PbcModule.FORMAT_V2, module.header().languageVersion());
        assertTrue(PbcVerifier.verify(module).isGeneratorFunction(1),
                PbcVerifier.verify(module).diagnostics().toString());
    }

    @Test
    void generatorCompilationHonorsSectionLimit() {
        PbcVerificationProfile profile = PbcVerificationProfile.defaults().withLimits(
                PbcLimits.builder().maxSections(6).build());

        CompilationResult result = Compiler.compile(program("def f():\n    yield 1\n"),
                new CompilerOptions(BuiltinRegistry.defaults(), profile, 64));

        assertFalse(result.isSuccess());
        assertTrue(result.module().isEmpty());
        assertEquals(CompilationDiagnosticCodes.COMPILATION_LIMIT, result.diagnostics().get(0).code());
    }

    @Test
    void ordinaryCompilationRemainsV1AndDoesNotEmitGeneratorOpcode() {
        CompilationResult result = Compiler.compile(program("def f():\n    return 1\n"));

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(0x0100, result.moduleOrThrow().header().formatVersion());
        assertTrue(result.moduleOrThrow().instructionStream().length > 0);
        for (byte instruction : result.moduleOrThrow().instructionStream()) {
            assertTrue((instruction & 0xFF) != 0x92);
        }
    }

    private static FunctionDefinition function(String source) {
        return (FunctionDefinition) program(source).statements().get(0);
    }

    private static Program program(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        return parsed.program();
    }

    private static void assertParseError(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        assertTrue(Parser.parse(lexed.tokens()).hasErrors(), source);
    }

    private static void assertValid(FunctionDefinition function) {
        Program program = new Program(List.of(function), function.location());
        ValidationResult validation = Validator.validate(program);
        assertTrue(validation.isValid(), validation.diagnostics().toString());
        ResolutionResult resolution = NameResolver.resolve(program);
        assertTrue(resolution.isValid(), resolution.diagnostics().toString());
    }

    private static List<String> codes(ValidationResult result) {
        return result.diagnostics().stream().map(ValidationDiagnostic::code).toList();
    }

    private static void assertLocation(Node node, int line, int column) {
        assertEquals(line, node.location().line());
        assertEquals(column, node.location().column());
    }
}
