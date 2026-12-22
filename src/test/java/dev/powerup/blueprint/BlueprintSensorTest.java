package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintSensorTest {
    @Test
    void sensorNodesLowerThroughExistingBlueprintPipeline() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(sensorGraph(), BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        String program = result.programOrThrow().toString();
        assertTrue(program.contains("distance"), program);
        assertTrue(program.contains("moveFor"), program);
        PbcModule module = compile(result.programOrThrow());
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void sensorAvailabilityNodeDrivesBranchCondition() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(availableGraph(), BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        String program = result.programOrThrow().toString();
        assertTrue(program.contains("available"), program);
        PbcModule module = compile(result.programOrThrow());
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    private static BlueprintGraph sensorGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("robot", BlueprintCompilerFixtures.STRING, "robot-1"),
                BlueprintCompilerFixtures.constant("one", BlueprintCompilerFixtures.INTEGER, "1"),
                BlueprintCompilerFixtures.constant("zero", BlueprintCompilerFixtures.INTEGER, "0"),
                BlueprintCompilerFixtures.instance("distance", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/sensor/distance")),
                BlueprintCompilerFixtures.instance("move", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/robot/move")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "move", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "move", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "robot", "value", "move", "robotId"),
                BlueprintCompilerFixtures.connection("data-2", "one", "value", "distance", "dx"),
                BlueprintCompilerFixtures.connection("data-3", "zero", "value", "distance", "dy"),
                BlueprintCompilerFixtures.connection("data-4", "zero", "value", "distance", "dz"),
                BlueprintCompilerFixtures.connection("data-5", "distance", "result", "move", "dx"),
                BlueprintCompilerFixtures.connection("data-6", "zero", "value", "move", "dy"),
                BlueprintCompilerFixtures.connection("data-7", "zero", "value", "move", "dz")));
    }

    private static BlueprintGraph availableGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.instance("available", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/sensor/available")),
                BlueprintCompilerFixtures.instance("branch", BlueprintCompilerFixtures.definition(registry,
                        "powerup:control/branch")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "branch", "exec-false", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "available", "result", "branch", "condition")));
    }

    private static PbcModule compile(dev.powerup.language.ast.Ast.Program program) {
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }
}
