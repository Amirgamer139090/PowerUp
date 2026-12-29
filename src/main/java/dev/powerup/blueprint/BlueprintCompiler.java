package dev.powerup.blueprint;

import dev.powerup.language.NameResolver;
import dev.powerup.language.ResolutionDiagnostic;
import dev.powerup.language.ResolutionResult;
import dev.powerup.language.ValidationDiagnostic;
import dev.powerup.language.ValidationResult;
import dev.powerup.language.Validator;
import dev.powerup.language.ast.Ast;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class BlueprintCompiler {
    private BlueprintCompiler() {
    }

    public static BlueprintCompilationResult compile(BlueprintGraph graph, BlueprintNodeRegistry registry) {
        return compile(graph, registry, BlueprintCompilerLimits.defaults());
    }

    public static BlueprintCompilationResult compile(BlueprintGraph graph, BlueprintNodeRegistry registry,
                                                      BlueprintCompilerLimits limits) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(limits, "limits");
        if (graph == null) {
            return BlueprintCompilationResult.failure(List.of(new BlueprintDiagnostic(
                    BlueprintDiagnosticCodes.INVALID_GRAPH, "Blueprint graph must not be null", "graph")), List.of());
        }
        if (graph.nodes().size() > limits.maxNodes() || graph.connections().size() > limits.maxConnections()) {
            return BlueprintCompilationResult.failure(List.of(new BlueprintDiagnostic(
                    BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT, "Blueprint graph size limit exceeded",
                    "nodes=" + graph.nodes().size() + ";connections=" + graph.connections().size())), List.of());
        }
        List<BlueprintSourceMapping> mappings = mappings(graph);
        final BlueprintValidationResult validation;
        try {
            validation = BlueprintRegistryGraphValidator.validate(graph, registry);
        } catch (RuntimeException error) {
            return BlueprintCompilationResult.failure(bounded(List.of(new BlueprintDiagnostic(
                    BlueprintCompilerDiagnosticCodes.INTERNAL_COMPILATION_ERROR,
                    "Blueprint validation internal failure: " + error.getClass().getSimpleName(), "graph")),
                    limits.maxDiagnostics()), mappings);
        }
        if (validation.hasErrors()) {
            return BlueprintCompilationResult.failure(bounded(validation.diagnostics(), limits.maxDiagnostics()), mappings);
        }
        List<BlueprintDiagnostic> diagnostics = new ArrayList<>();
        try {
            List<BlueprintSourceMapping> contextMappings = new ArrayList<>();
            BlueprintCompilationContext context = new BlueprintCompilationContext(graph, registry, limits, diagnostics,
                    contextMappings);
            new BlueprintSemanticAnalyzer(context).analyze();
            new BlueprintExecutionFlowAnalyzer(context).analyze();
            Ast.Program program = new BlueprintAstGenerator(context).generate();
            ValidationResult astValidation = Validator.validate(program);
            if (astValidation.hasErrors()) {
                ValidationDiagnostic diagnostic = astValidation.diagnostics().get(0);
                context.fail(BlueprintCompilerDiagnosticCodes.GENERATED_AST_INVALID,
                        diagnostic.code() + ": " + diagnostic.message(), "program");
            }
            ResolutionResult resolution = NameResolver.resolve(program);
            if (resolution.hasErrors()) {
                ResolutionDiagnostic diagnostic = resolution.diagnostics().get(0);
                context.fail(BlueprintCompilerDiagnosticCodes.GENERATED_AST_INVALID,
                        diagnostic.code() + ": " + diagnostic.message(), "program");
            }
            return BlueprintCompilationResult.success(program, contextMappings);
        } catch (BlueprintCompilationContext.Abort abort) {
            return BlueprintCompilationResult.failure(bounded(diagnostics, limits.maxDiagnostics()), mappings);
        } catch (RuntimeException error) {
            List<BlueprintDiagnostic> internal = new ArrayList<>(diagnostics);
            internal.add(new BlueprintDiagnostic(BlueprintCompilerDiagnosticCodes.INTERNAL_COMPILATION_ERROR,
                    "Blueprint compiler internal failure: " + error.getClass().getSimpleName(), "graph"));
            return BlueprintCompilationResult.failure(bounded(internal, limits.maxDiagnostics()), mappings);
        }
    }

    private static List<BlueprintDiagnostic> bounded(List<BlueprintDiagnostic> diagnostics, int maximum) {
        if (diagnostics.size() <= maximum) {
            return List.copyOf(diagnostics);
        }
        List<BlueprintDiagnostic> result = new ArrayList<>(diagnostics.subList(0, maximum));
        result.set(result.size() - 1, new BlueprintDiagnostic(BlueprintCompilerDiagnosticCodes.COMPILATION_LIMIT,
                "Blueprint diagnostic limit exceeded", "diagnostics=" + diagnostics.size()));
        return List.copyOf(result);
    }

    private static List<BlueprintSourceMapping> mappings(BlueprintGraph graph) {
        List<BlueprintNode> nodes = new ArrayList<>(graph.nodes());
        nodes.sort(Comparator.comparing(node -> node.id() == null ? "" : node.id().value()));
        List<BlueprintSourceMapping> mappings = new ArrayList<>(nodes.size());
        int index = 0;
        for (BlueprintNode node : nodes) {
            mappings.add(new BlueprintSourceMapping(index++, node.id() == null ? "null" : String.valueOf(node.id().value()),
                    String.valueOf(node.nodeType())));
        }
        return mappings;
    }
}
