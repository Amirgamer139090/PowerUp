package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareDeviceAdapter;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RobotDeviceApiTest {
    private static final DeviceId COMPUTER = DeviceId.of("robot-api-computer");
    private static final DeviceId ROBOT = DeviceId.of("robot-api-target");
    private static final DeviceId OTHER = DeviceId.of("robot-api-other");

    @Test
    void robotCallsEnforceTargetAssignmentAndCapabilities() {
        Fixture fixture = new Fixture(true);
        ValueRuntime values = new ValueRuntime();
        assertTrue(fixture.context.invoke("powerup.robot", "statusFor",
                List.of(values.string(ROBOT.value()))).isSuccess());
        assertEquals(DeviceOperationResult.Status.PERMISSION_DENIED,
                fixture.denied.invoke("powerup.robot", "statusFor", List.of(values.string(ROBOT.value()))).status());
        assertEquals(DeviceOperationResult.Status.PERMISSION_DENIED,
                fixture.context.invoke("powerup.robot", "statusFor", List.of(values.string(OTHER.value()))).status());
        assertEquals(DeviceOperationResult.Status.INVALID_ARGUMENT,
                fixture.context.invoke("powerup.robot", "statusFor", List.of(values.integer(1))).status());

        Fixture self = new Fixture(false);
        assertTrue(self.context.invoke("powerup.robot", "status", List.of()).isSuccess());
        assertTrue(self.context.invoke("powerup.robot", "hardware", List.of()).isSuccess());
    }

    private static PbcModule module() {
        LexerResult lexed = Lexer.lex("def f():\n    return 1\n");
        assertTrue(lexed.diagnostics().isEmpty(), () -> lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), () -> parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), () -> compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(dev.powerup.runtime.pbc.PbcVerifier.verify(module).isValid());
        return module;
    }

    private static final class Fixture {
        private final DeviceExecutionContext context;
        private final DeviceExecutionContext denied;

        private Fixture(boolean attachComputer) {
            DeviceRegistry registry = new DeviceRegistry();
            DeviceMetadata computerMetadata = new DeviceMetadata(COMPUTER, "test.computer", "Computer",
                    Set.of(Capability.ROBOT), DeviceState.AVAILABLE, DeviceResourceProfile.defaults(), ApiVersion.V1_0);
            registry.register(new TestDeviceAdapter(computerMetadata));
            RobotHardware robotHardware = hardware(ROBOT);
            RobotHardwareDeviceAdapter robotAdapter = new RobotHardwareDeviceAdapter(robotHardware);
            registry.register(robotAdapter);
            if (attachComputer) {
                registry.assign(COMPUTER, ROBOT);
                RobotHardware otherHardware = hardware(OTHER);
                registry.register(new RobotHardwareDeviceAdapter(otherHardware));
            }
            Scheduler scheduler = new Scheduler();
            long task = scheduler.register(module(), VmExecutionProfile.defaults(), "f", List.of()).taskId();
            context = new DeviceExecutionContext(scheduler, task, ProgramId.of("robot-api"), attachComputer ? COMPUTER : ROBOT,
                    CapabilityProfile.of(Capability.ROBOT), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
            denied = new DeviceExecutionContext(scheduler, task, ProgramId.of("robot-api"), attachComputer ? COMPUTER : ROBOT,
                    CapabilityProfile.empty(), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
        }

        private static RobotHardware hardware(DeviceId id) {
            return RobotHardware.create(id.value(), "basic_chassis",
                    List.of("basic_processor", "basic_battery", "basic_motor"), RobotModuleRegistry.withDefaults(), 100);
        }
    }
}
