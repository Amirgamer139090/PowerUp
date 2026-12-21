package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.List;
import org.junit.jupiter.api.Test;

class GuestDeviceApiTest {
    private static final DeviceId DEVICE = DeviceId.of("guest-device");
    private static final ProgramId PROGRAM = ProgramId.of("guest-program");

    @Test
    void guestProgramCanCallAuthorizedDeviceApi() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.SYSTEM, Capability.TIME));
        String source = """
                def main():
                    info = powerup.system.info()
                    time = powerup.time.logicalTime()
                    return time
                """;
        TaskSnapshot result = harness.run(source, "main");
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        Value returnValue = result.result().orElseThrow().valueOrThrow();
        assertEquals(0, ((IntValue) returnValue).value());
    }

    @Test
    void guestProgramReceivesStructuredErrorForUnauthorizedAccess() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.SYSTEM));
        String source = """
                def main():
                    return powerup.energy.state()
                """;
        TaskSnapshot result = harness.run(source, "main");
        assertEquals(TaskStatus.FAILED, result.status());
        assertFalse(result.diagnostics().isEmpty());
        String code = result.diagnostics().get(0).code();
        assertTrue(code.contains("DEVICE_PERMISSION_DENIED") || code.contains("PERMISSION"),
                "Expected permission error, got: " + code);
    }

    @Test
    void guestProgramReceivesCatchableErrorForInvalidArguments() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.TIME));
        String source = """
                def main():
                    try:
                        powerup.time.ticksToMillis("not-an-int")
                    except TypeError:
                        return 42
                    return 0
                """;
        TaskSnapshot result = harness.run(source, "main");
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
        Value returnValue = result.result().orElseThrow().valueOrThrow();
        assertEquals(42, ((IntValue) returnValue).value());
    }

    @Test
    void guestProgramCanCallMultipleDeviceApis() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY));
        String source = """
                def main():
                    info = powerup.system.info()
                    t = powerup.time.logicalTime()
                    e = powerup.energy.state()
                    return t
                """;
        TaskSnapshot result = harness.run(source, "main");
        assertEquals(TaskStatus.COMPLETED, result.status(), result.diagnostics().toString());
    }

    @Test
    void guestProgramWithoutDeviceBridgeFailsGracefully() {
        String source = """
                def main():
                    return powerup.system.info()
                """;
        PbcModule module = compile(source);
        Scheduler scheduler = new Scheduler();
        TaskSnapshot task = scheduler.register(module, VmExecutionProfile.defaults(), "main", List.of());
        for (int i = 0; i < 100 && scheduler.task(task.taskId()).status() == TaskStatus.READY; i++) {
            scheduler.advanceCycle();
        }
        TaskSnapshot result = scheduler.task(task.taskId());
        assertEquals(TaskStatus.FAILED, result.status());
        assertFalse(result.diagnostics().isEmpty());
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static final class Harness {
        private final Scheduler scheduler;
        private final DeviceRegistry registry;
        private final TestDeviceAdapter adapter;
        private final DeviceBindingRegistry bindings;
        private final CapabilityProfile capabilities;

        Harness(CapabilityProfile capabilities) {
            this.scheduler = new Scheduler();
            this.registry = new DeviceRegistry();
            this.adapter = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry, null);
            this.registry.register(adapter);
            this.bindings = DeviceBindingRegistry.standard();
            this.capabilities = capabilities;
        }

        TaskSnapshot run(String source, String entrypoint) {
            PbcModule module = compile(source);
            TaskSnapshot task = scheduler.register(module, VmExecutionProfile.defaults(), entrypoint, List.of(),
                    taskId -> {
                        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, taskId, PROGRAM,
                                DEVICE, capabilities, registry, bindings, DeviceQuota.defaults());
                        return new DeviceVmBridge(context);
                    });
            for (int i = 0; i < 100 && scheduler.task(task.taskId()).status() == TaskStatus.READY; i++) {
                scheduler.advanceCycle();
            }
            return scheduler.task(task.taskId());
        }
    }
}
