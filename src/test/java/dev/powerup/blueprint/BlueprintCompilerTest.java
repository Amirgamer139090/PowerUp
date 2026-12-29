package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.NameResolver;
import dev.powerup.language.SourceLocation;
import dev.powerup.language.Validator;
import dev.powerup.language.ast.Ast;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintCompilerTest {
    @Test
    void entryEndProducesExistingAstAndImmutableResult() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(BlueprintCompilerFixtures.entryEnd(),
                BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        Ast.Program program = result.programOrThrow();
        assertEquals(2, program.statements().size(), program.toString());
        assertTrue(program.statements().stream().allMatch(Ast.PassStatement.class::isInstance));
        assertFalse(Validator.validate(program).hasErrors());
        assertFalse(NameResolver.resolve(program).hasErrors());
        assertEquals(2, result.sourceMappings().size());
        assertThrows(UnsupportedOperationException.class, () -> result.diagnostics().add(
                new BlueprintDiagnostic("x", "x", "x")));
        assertThrows(UnsupportedOperationException.class,
                () -> result.sourceMappings().add(result.sourceMappings().get(0)));
        assertThrows(UnsupportedOperationException.class, () -> program.statements().add(new Ast.PassStatement(
                new SourceLocation(0, 1, 1))));
    }

    @Test
    void booleanBranchAndSequenceLoweringPreserveFlowOrder() {
        BlueprintCompilationResult branch = BlueprintCompiler.compile(BlueprintCompilerFixtures.booleanBranch(),
                BlueprintCompilerFixtures.registry());
        assertTrue(branch.isSuccess(), () -> branch.diagnostics().toString());
        List<Ast.IfStatement> branches = statements(branch.programOrThrow(), Ast.IfStatement.class);
        assertEquals(1, branches.size());
        assertEquals(1, branches.get(0).thenBody().size());
        assertEquals(1, branches.get(0).elseBody().size());
        assertTrue(branches.get(0).thenBody().get(0) instanceof Ast.PassStatement);
        assertTrue(branches.get(0).elseBody().get(0) instanceof Ast.PassStatement);

        BlueprintCompilationResult sequence = BlueprintCompiler.compile(BlueprintCompilerFixtures.sequenceBranch(),
                BlueprintCompilerFixtures.registry());
        assertTrue(sequence.isSuccess(), () -> sequence.diagnostics().toString());
        List<Ast.Statement> topLevel = sequence.programOrThrow().statements();
        int entry = indexOfPass(topLevel, 1);
        int sequencePass = indexOfPass(topLevel, 2);
        int ifIndex = -1;
        for (int index = 0; index < topLevel.size(); index++) {
            if (topLevel.get(index) instanceof Ast.IfStatement) {
                ifIndex = index;
                break;
            }
        }
        assertTrue(entry < sequencePass);
        assertTrue(ifIndex > sequencePass);
    }

    @Test
    void constantsIncludeStringsBooleansAndSignedIntegerBoundaries() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintGraph graph = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("integer", BlueprintCompilerFixtures.INTEGER,
                        "-9223372036854775808"),
                BlueprintCompilerFixtures.constant("boolean", BlueprintCompilerFixtures.BOOLEAN, "true"),
                BlueprintCompilerFixtures.constant("string", BlueprintCompilerFixtures.STRING, "line\"\\slash"),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow", "entry", "exec-out", "end", "exec-in")));
        BlueprintCompilationResult result = BlueprintCompiler.compile(graph, registry);
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        List<Ast.Assignment> assignments = statements(result.programOrThrow(), Ast.Assignment.class);
        assertEquals(3, assignments.size());
        assertTrue(assignments.stream().anyMatch(assignment -> assignment.value() instanceof Ast.BinaryExpression binary
                && binary.left() instanceof Ast.UnaryExpression));
        assertTrue(assignments.stream().anyMatch(assignment -> assignment.value() instanceof Ast.Literal literal
                && literal.kind() == Ast.LiteralKind.TRUE));
        assertTrue(assignments.stream().anyMatch(assignment -> assignment.value() instanceof Ast.Literal literal
                && literal.kind() == Ast.LiteralKind.STRING && literal.value().contains("\\\"")
                && literal.value().contains("\\\\")));
        CompilationResult compilation = Compiler.compile(result.programOrThrow());
        assertTrue(compilation.isSuccess(), () -> compilation.diagnostics().toString());
    }

    @Test
    void arithmeticOperatorsUseExistingBinaryExpressionsAndFloorDivision() {
        List<String> types = List.of("powerup:math/add", "powerup:math/subtract", "powerup:math/multiply",
                "powerup:math/divide");
        List<Ast.BinaryOperator> operators = List.of(Ast.BinaryOperator.PLUS, Ast.BinaryOperator.MINUS,
                Ast.BinaryOperator.STAR, Ast.BinaryOperator.SLASH_SLASH);
        for (int index = 0; index < types.size(); index++) {
            String type = types.get(index);
            Ast.BinaryOperator expected = operators.get(index);
            BlueprintCompilationResult result = BlueprintCompiler.compile(
                    BlueprintCompilerFixtures.arithmetic(type), BlueprintCompilerFixtures.registry());
            assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
            List<Ast.BinaryExpression> binaries = statements(result.programOrThrow(), Ast.BinaryExpression.class);
            assertTrue(binaries.stream().anyMatch(binary -> binary.operator() == expected),
                    () -> "Missing operator for " + type);
        }
    }

    @Test
    void everySupportedComparisonOperatorIsLoweredExplicitly() {
        List<String> values = List.of("==", "!=", "<", "<=", ">", ">=");
        List<Ast.ComparisonOperator> operators = List.of(Ast.ComparisonOperator.EQUAL_EQUAL,
                Ast.ComparisonOperator.NOT_EQUAL, Ast.ComparisonOperator.LESS, Ast.ComparisonOperator.LESS_EQUAL,
                Ast.ComparisonOperator.GREATER, Ast.ComparisonOperator.GREATER_EQUAL);
        for (int index = 0; index < values.size(); index++) {
            Ast.ComparisonOperator expected = operators.get(index);
            BlueprintCompilationResult result = BlueprintCompiler.compile(
                    BlueprintCompilerFixtures.comparison(values.get(index)), BlueprintCompilerFixtures.registry());
            assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
            assertTrue(statements(result.programOrThrow(), Ast.ComparisonExpression.class).stream()
                    .anyMatch(comparison -> comparison.operator() == expected));
        }
    }

    @Test
    void nestedAndSharedDataDependenciesAreBoundedAndMemoized() {
        BlueprintCompilationResult nested = BlueprintCompiler.compile(BlueprintCompilerFixtures.nestedArithmetic(),
                BlueprintCompilerFixtures.registry());
        assertTrue(nested.isSuccess(), () -> nested.diagnostics().toString());
        List<Ast.BinaryExpression> nestedBinaries = statements(nested.programOrThrow(), Ast.BinaryExpression.class);
        assertEquals(2, nestedBinaries.size());
        assertTrue(nestedBinaries.stream().anyMatch(binary -> binary.operator() == Ast.BinaryOperator.STAR));
        assertTrue(nestedBinaries.stream().anyMatch(binary -> binary.operator() == Ast.BinaryOperator.PLUS
                && binary.left() instanceof Ast.Name));

        BlueprintCompilationResult shared = BlueprintCompiler.compile(BlueprintCompilerFixtures.sharedDependency(),
                BlueprintCompilerFixtures.registry());
        assertTrue(shared.isSuccess(), () -> shared.diagnostics().toString());
        List<Ast.Assignment> assignments = statements(shared.programOrThrow(), Ast.Assignment.class);
        long additionAssignments = assignments.stream().filter(assignment -> assignment.value()
                instanceof Ast.BinaryExpression binary && binary.operator() == Ast.BinaryOperator.PLUS).count();
        assertEquals(1, additionAssignments);
        Ast.ComparisonExpression comparison = statements(shared.programOrThrow(), Ast.ComparisonExpression.class)
                .get(0);
        assertEquals(((Ast.Name) comparison.left()).name(), ((Ast.Name) comparison.right()).name());
    }

    @Test
    void generatedNamesAvoidEveryGraphVisibleString() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        BlueprintNode collision = BlueprintCompilerFixtures.instance("constant",
                BlueprintCompilerFixtures.definition(registry, BlueprintCompilerFixtures.STRING),
                BlueprintCompilerFixtures.metadata("value", "__blueprint_tmp_0", "other", "__blueprint_tmp_1"));
        BlueprintGraph graph = BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)), collision,
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow", "entry", "exec-out", "end", "exec-in")));
        BlueprintCompilationResult result = BlueprintCompiler.compile(graph, registry);
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        List<Ast.Assignment> assignments = statements(result.programOrThrow(), Ast.Assignment.class);
        assertEquals(1, assignments.size());
        String generated = assignments.get(0).target().name();
        assertNotEquals("__blueprint_tmp_0", generated);
        assertNotEquals("__blueprint_tmp_1", generated);
        assertTrue(generated.startsWith("__blueprint_tmp_"));
    }

    @Test
    void sourceMappingsAndGeneratedAstAreDeterministic() {
        BlueprintGraph graph = BlueprintCompilerFixtures.arithmetic("powerup:math/add");
        BlueprintCompilationResult first = BlueprintCompiler.compile(graph, BlueprintCompilerFixtures.registry());
        BlueprintCompilationResult second = BlueprintCompiler.compile(graph, BlueprintCompilerFixtures.registry());
        assertTrue(first.isSuccess(), () -> first.diagnostics().toString());
        assertEquals(first.programOrThrow(), second.programOrThrow());
        assertEquals(first.sourceMappings(), second.sourceMappings());
        for (BlueprintSourceMapping mapping : first.sourceMappings()) {
            BlueprintNode node = graph.nodes().get(mapping.nodeIndex());
            assertEquals(node.id().value(), mapping.nodeId());
            assertEquals(node.nodeType(), mapping.nodeType());
        }
        for (Ast.Statement statement : first.programOrThrow().statements()) {
            assertEquals(statement.location().offset() + 1, statement.location().line());
        }
    }

    @Test
    void generatedAstRunsThroughExistingCompilerAndPbcVerifier() {
        BlueprintCompilationResult blueprint = BlueprintCompiler.compile(
                BlueprintCompilerFixtures.arithmetic("powerup:math/add"), BlueprintCompilerFixtures.registry());
        assertTrue(blueprint.isSuccess(), () -> blueprint.diagnostics().toString());
        Ast.Program program = blueprint.programOrThrow();
        assertFalse(Validator.validate(program).hasErrors());
        assertFalse(NameResolver.resolve(program).hasErrors());
        CompilationResult compilation = Compiler.compile(program);
        assertTrue(compilation.isSuccess(), () -> compilation.diagnostics().toString());
        PbcVerificationResult verification = PbcVerifier.verify(compilation.moduleOrThrow());
        assertTrue(verification.isValid(), () -> verification.diagnostics().toString());
    }

    private static int indexOfPass(List<Ast.Statement> statements, int occurrence) {
        int current = 0;
        for (int index = 0; index < statements.size(); index++) {
            if (statements.get(index) instanceof Ast.PassStatement && ++current == occurrence) {
                return index;
            }
        }
        throw new AssertionError("Missing pass occurrence " + occurrence);
    }

    private static <T> List<T> statements(Ast.Program program, Class<T> type) {
        List<T> result = new ArrayList<>();
        collect(program.statements(), type, result);
        return result;
    }

    private static <T> void collect(List<? extends Ast.Node> nodes, Class<T> type, List<T> result) {
        for (Ast.Node node : nodes) {
            if (type.isInstance(node)) {
                result.add(type.cast(node));
            }
            if (node instanceof Ast.Program program) {
                collect(program.statements(), type, result);
            } else if (node instanceof Ast.Statement statement) {
                switch (statement) {
                    case Ast.Assignment assignment -> collectExpression(assignment.value(), type, result);
                    case Ast.ExpressionStatement expressionStatement ->
                            collectExpression(expressionStatement.expression(), type, result);
                    case Ast.ReturnStatement returnStatement -> returnStatement.value()
                            .ifPresent(value -> collectExpression(value, type, result));
                    case Ast.RaiseStatement raiseStatement -> collectExpression(raiseStatement.value(), type, result);
                    case Ast.IfStatement ifStatement -> {
                        collect(ifStatement.thenBody(), type, result);
                        collect(ifStatement.elseBody(), type, result);
                        for (Ast.ElifBranch branch : ifStatement.elifBranches()) {
                            collect(branch.body(), type, result);
                        }
                    }
                    case Ast.WhileStatement whileStatement -> collect(whileStatement.body(), type, result);
                    case Ast.ForStatement forStatement -> collect(forStatement.body(), type, result);
                    case Ast.FunctionDefinition function -> collect(function.body(), type, result);
                    case Ast.TryStatement tryStatement -> {
                        collect(tryStatement.body(), type, result);
                        collect(tryStatement.elseBody(), type, result);
                        collect(tryStatement.finallyBody(), type, result);
                        for (Ast.ExceptClause clause : tryStatement.handlers()) {
                            collect(clause.body(), type, result);
                        }
                    }
                    default -> {
                    }
                }
            } else if (node instanceof Ast.Expression expression) {
                collectExpression(expression, type, result);
            }
        }
    }

    private static <T> void collectExpression(Ast.Expression expression, Class<T> type, List<T> result) {
        if (type.isInstance(expression)) {
            result.add(type.cast(expression));
        }
        switch (expression) {
            case Ast.UnaryExpression unary -> collectExpression(unary.operand(), type, result);
            case Ast.BinaryExpression binary -> {
                collectExpression(binary.left(), type, result);
                collectExpression(binary.right(), type, result);
            }
            case Ast.ComparisonExpression comparison -> {
                collectExpression(comparison.left(), type, result);
                collectExpression(comparison.right(), type, result);
            }
            case Ast.FunctionCall call -> {
                collectExpression(call.callee(), type, result);
                for (Ast.Expression argument : call.arguments()) {
                    collectExpression(argument, type, result);
                }
            }
            case Ast.AttributeAccess access -> collectExpression(access.object(), type, result);
            default -> {
            }
        }
    }
}
