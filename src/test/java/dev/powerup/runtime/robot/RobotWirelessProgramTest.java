package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.network.Transport;
import dev.powerup.runtime.network.WirelessEndpoint;
import dev.powerup.runtime.network.WirelessLimits;
import dev.powerup.runtime.network.WirelessNetworkManager;
import dev.powerup.runtime.network.WirelessNetworkService;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RobotWirelessProgramTest {
    @Test
    void guestProgramSendsWirelessMessageThroughDeviceBridge() {
        RobotHardware hardware = hardware("robot-wireless-program",
                List.of("basic_wireless_module"));
        RobotHardwareDeviceAdapter adapter = new RobotHardwareDeviceAdapter(hardware);
        WirelessNetworkManager manager = new WirelessNetworkManager();
        DeviceId robotId = DeviceId.of("robot-wireless-program");
        DeviceId peerId = DeviceId.of("peer-program");
        manager.registerEndpoint(new WirelessEndpoint(robotId, 1, 0, 64, 0, 1, WirelessLimits.DEFAULT_CHANNEL, true));
        manager.registerEndpoint(new WirelessEndpoint(peerId, 1, 4, 64, 0, 1, WirelessLimits.DEFAULT_CHANNEL, true));
        adapter.setWirelessService(new WirelessNetworkService(manager, robotId,
                amount -> hardware.energy().stored() >= amount && hardware.energy().extract(amount) == amount));

        dev.powerup.runtime.computer.ComputerRuntime runtime = new dev.powerup.runtime.computer.ComputerRuntime(
                robotId, RobotHardwareProfile.from(hardware, adapter.metadata().supportedCapabilities()), adapter,
                null);
        assertTrue(runtime.activate());
        PbcModule module = module("def main():\n    powerup.network.send(\"wireless:peer-program\", \"hi\")\n    return 0\n");
        runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("robot-wireless-send"), module),
                module);
        assertTrue(runtime.start(true).isSuccess(), runtime.diagnostic());
        for (int index = 0; index < 100
                && runtime.state() == dev.powerup.runtime.computer.ComputerRuntimeState.RUNNING; index++) {
            dev.powerup.runtime.computer.ComputerRuntimeResult result = runtime.tick(true);
            assertTrue(result.isSuccess(), result.code() + ": " + result.message());
        }
        assertTrue(manager.pending(peerId) == 1, "guest program message was delivered");
    }

    private static RobotHardware hardware(String id, List<String> extraModules) {
        List<String> modules = new ArrayList<>(List.of("advanced_processor", "advanced_battery", "advanced_motor"));
        modules.addAll(extraModules);
        return RobotHardware.create(id, "advanced_chassis", modules, RobotModuleRegistry.withDefaults(), 1_000);
    }

    private static PbcModule module(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid());
        return module;
    }
}
