package dev.powerup.blueprint;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class BlueprintNetworkTest {
    @Test
    void wirelessAvailabilityNodeDrivesBranchCondition() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(availabilityGraph(),
                BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        assertTrue(result.programOrThrow().toString().contains("wirelessAvailable"));
        PbcModule module = compile(result.programOrThrow());
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    @Test
    void wirelessSendNodeLowersToDeviceCall() {
        BlueprintCompilationResult result = BlueprintCompiler.compile(sendGraph(),
                BlueprintCompilerFixtures.registry());
        assertTrue(result.isSuccess(), () -> result.diagnostics().toString());
        String program = result.programOrThrow().toString();
        assertTrue(program.contains("send"), program);
        PbcModule module = compile(result.programOrThrow());
        assertTrue(PbcVerifier.verify(module).isValid());
    }

    private static BlueprintGraph availabilityGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.instance("available", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/network/wirelessAvailable")),
                BlueprintCompilerFixtures.instance("branch", BlueprintCompilerFixtures.definition(registry,
                        "powerup:control/branch")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "branch", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "branch", "exec-true", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-3", "branch", "exec-false", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "available", "result", "branch", "condition")));
    }

    private static BlueprintGraph sendGraph() {
        BlueprintNodeRegistry registry = BlueprintCompilerFixtures.registry();
        return BlueprintCompilerFixtures.graph(List.of(
                BlueprintCompilerFixtures.instance("entry", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.ENTRY)),
                BlueprintCompilerFixtures.constant("robot", BlueprintCompilerFixtures.STRING, "robot-1"),
                BlueprintCompilerFixtures.constant("address", BlueprintCompilerFixtures.STRING,
                        "wireless:peer-1"),
                BlueprintCompilerFixtures.constant("message", BlueprintCompilerFixtures.STRING, "PING"),
                BlueprintCompilerFixtures.constant("zero", BlueprintCompilerFixtures.INTEGER, "0"),
                BlueprintCompilerFixtures.instance("send", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/network/send")),
                BlueprintCompilerFixtures.instance("move", BlueprintCompilerFixtures.definition(registry,
                        "powerup:device/robot/move")),
                BlueprintCompilerFixtures.instance("end", BlueprintCompilerFixtures.definition(registry,
                        BlueprintCompilerFixtures.END))), List.of(
                BlueprintCompilerFixtures.connection("flow-1", "entry", "exec-out", "move", "exec-in"),
                BlueprintCompilerFixtures.connection("flow-2", "move", "exec-out", "end", "exec-in"),
                BlueprintCompilerFixtures.connection("data-1", "robot", "value", "move", "robotId"),
                BlueprintCompilerFixtures.connection("data-2", "address", "value", "send", "address"),
                BlueprintCompilerFixtures.connection("data-3", "message", "value", "send", "message"),
                BlueprintCompilerFixtures.connection("data-4", "send", "result", "move", "dx"),
                BlueprintCompilerFixtures.connection("data-5", "zero", "value", "move", "dy"),
                BlueprintCompilerFixtures.connection("data-6", "zero", "value", "move", "dz")));
    }

    private static PbcModule compile(dev.powerup.language.ast.Ast.Program program) {
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }
}
