package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceExecutionContext;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.network.NetworkPos;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.WiredNetworkManager;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WiredNetworkRuntimeIntegrationTest {
    private static final NetworkScope SCOPE = NetworkScope.of("world", "minecraft:overworld");
    private static final DeviceId A = DeviceId.of("computer-a");
    private static final DeviceId B = DeviceId.of("computer-b");

    @Test
    void realVmComputersExchangeMessagesInBothDirections() {
        WiredNetworkManager networks = new WiredNetworkManager();
        ComputerHardwareProfile hardware = ComputerHardwareProfile.defaults();
        TestDeviceAdapter firstAdapter = adapter(A, hardware, networks, NetworkPos.of(0, 0, 0));
        TestDeviceAdapter secondAdapter = adapter(B, hardware, networks, NetworkPos.of(3, 0, 0));
        networks.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        networks.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
        ComputerRuntime first = runtime(A, hardware, firstAdapter);
        ComputerRuntime second = runtime(B, hardware, secondAdapter);

        Value sent = run(first, "send", "def main():\n    return powerup.network.send(\"wired:computer-b\", \"hello\")\n");
        assertEquals(1, ((IntValue) sent).value());
        Value received = run(second, "receive", "def main():\n    return powerup.network.receive()\n");
        DictValue message = assertInstanceOf(DictValue.class, received);
        assertEquals("wired:computer-a", string(message, "source"));
        assertEquals("hello", string(message, "payload"));
        assertEquals("text", string(message, "type"));
        assertEquals("message", string(message, "messageType"));
        assertEquals(1, ((IntValue) message.get(new dev.powerup.runtime.ValueRuntime().string("sequence"))).value());

        Value returned = run(second, "send-back", "def main():\n    return powerup.network.send(\"wired:computer-a\", 42)\n");
        assertEquals(2, ((IntValue) returned).value());
        Value reply = run(first, "receive-back", "def main():\n    return powerup.network.receive()\n");
        DictValue replyMessage = assertInstanceOf(DictValue.class, reply);
        assertEquals(42, ((IntValue) replyMessage.get(new dev.powerup.runtime.ValueRuntime().string("payload"))).value());
        assertEquals("int", string(replyMessage, "type"));
        first.remove();
        second.remove();
    }

    @Test
    void realVmExposesConnectionAddressScanAndPending() {
        WiredNetworkManager networks = new WiredNetworkManager();
        ComputerHardwareProfile hardware = ComputerHardwareProfile.defaults();
        ComputerRuntime first = runtime(A, hardware, adapter(A, hardware, networks, NetworkPos.of(0, 0, 0)));
        ComputerRuntime second = runtime(B, hardware, adapter(B, hardware, networks, NetworkPos.of(3, 0, 0)));
        networks.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        networks.registerCable(SCOPE, NetworkPos.of(2, 0, 0));

        assertEquals("wired:computer-a", ((StringValue) run(first, "address",
                "def main():\n    return powerup.network.address()\n")).value());
        assertTrue(((BooleanValue) run(first, "connected",
                "def main():\n    return powerup.network.connected()\n")).value());
        Value scan = run(first, "scan", "def main():\n    return powerup.network.scan()\n");
        assertEquals(1, assertInstanceOf(dev.powerup.runtime.ListValue.class, scan).size());
        run(first, "send", "def main():\n    return powerup.network.send(\"wired:computer-b\", True)\n");
        assertEquals(0, ((IntValue) run(first, "pending", "def main():\n    return powerup.network.pending()\n")).value());
        assertEquals(1, ((IntValue) run(second, "pending", "def main():\n    return powerup.network.pending()\n")).value());
        first.remove();
        second.remove();
    }

    @Test
    void nonNetworkHardwareRemainsDefaultDeny() {
        ComputerHardwareProfile hardware = new ComputerHardwareProfile(100_000, 4_194_304, 1_048_576, 4, 100,
                10_000, 10_000, 1_000, Set.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY, Capability.STORAGE));
        DeviceMetadata metadata = new DeviceMetadata(A, "test.device", "Test computer", hardware.supportedCapabilities(),
                DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(), ApiVersion.V1_0);
        ComputerRuntime runtime = runtime(A, hardware,
                new TestDeviceAdapter(metadata, new WiredNetworkManager(), SCOPE, NetworkPos.of(0, 0, 0)));
        assertTrue(runtime.activate());
        runtime.installProgram(ComputerProgramReference.main(ProgramId.of("denied")), compile("def main():\n    return 1\n"));
        assertTrue(runtime.start(true).isSuccess());
        DeviceExecutionContext context = runtime.deviceContext(runtime.taskId());
        DeviceOperationResult result = context.invoke("powerup.network", "connected", List.of());
        assertEquals(DeviceOperationResult.Status.PERMISSION_DENIED, result.status());
        assertEquals("DEVICE_PERMISSION_DENIED", result.error().orElseThrow().code());
        assertFalse(result.error().orElseThrow().catchable());
        runtime.remove();
    }

    private static TestDeviceAdapter adapter(DeviceId id, ComputerHardwareProfile hardware,
                                              WiredNetworkManager networks, NetworkPos position) {
        DeviceMetadata metadata = new DeviceMetadata(id, "test.device", "Test computer", hardware.supportedCapabilities(),
                DeviceState.AVAILABLE, hardware.toDeviceResourceProfile(), ApiVersion.V1_0);
        return new TestDeviceAdapter(metadata, networks, SCOPE, position);
    }

    private static ComputerRuntime runtime(DeviceId id, ComputerHardwareProfile hardware, TestDeviceAdapter adapter) {
        ComputerRuntime runtime = new ComputerRuntime(id, hardware, adapter);
        assertTrue(runtime.activate());
        return runtime;
    }

    private static Value run(ComputerRuntime runtime, String id, String source) {
        PbcModule module = compile(source);
        runtime.installProgram(ComputerProgramReference.main(ProgramId.of(id)), module);
        assertTrue(runtime.start(true).isSuccess(), runtime.diagnostic());
        for (int index = 0; index < 1_000 && runtime.state() == ComputerRuntimeState.RUNNING; index++) {
            assertTrue(runtime.tick(true).isSuccess(), runtime.diagnostic());
        }
        assertEquals(ComputerRuntimeState.STOPPED, runtime.state(), runtime.diagnostic());
        return runtime.lastTask().orElseThrow().result().orElseThrow().valueOrThrow();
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

    private static String string(DictValue dictionary, String key) {
        return ((StringValue) dictionary.get(new dev.powerup.runtime.ValueRuntime().string(key))).value();
    }
}
