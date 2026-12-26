package dev.powerup.runtime.robot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.network.Transport;
import dev.powerup.runtime.network.WirelessEndpoint;
import dev.powerup.runtime.network.WirelessLimits;
import dev.powerup.runtime.network.WirelessNetworkManager;
import dev.powerup.runtime.network.WirelessNetworkService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RobotWirelessDeviceAdapterTest {
    private static final ValueRuntime VALUES = new ValueRuntime();
    private static final DeviceId ROBOT = DeviceId.of("robot-wireless-test");
    private static final DeviceId PEER = DeviceId.of("peer-wireless-test");

    @Test
    void wirelessTierReflectsInstalledWirelessModules() {
        assertEquals(0, adapter(hardware("robot-w-none", List.of())).wirelessTier());
        assertEquals(1, adapter(hardware("robot-w-basic", List.of("basic_wireless_module"))).wirelessTier());
        assertEquals(2, adapter(hardware("robot-w-advanced", List.of("advanced_wireless_module"))).wirelessTier());
        assertEquals(2, adapter(hardware("robot-w-both",
                List.of("basic_wireless_module", "advanced_wireless_module"))).wirelessTier());
    }

    @Test
    void wirelessOperationsRequireHardwareAndService() {
        RobotHardwareDeviceAdapter noModule = adapter(hardware("robot-w-none-ops", List.of()));
        DeviceOperationResult unavailable = noModule.networkWirelessAvailable(call("wirelessAvailable", List.of()));
        assertTrue(unavailable.isSuccess());
        assertFalse(((BooleanValue) unavailable.valueOrThrow()).value());
        assertFalse(noModule.networkSend(call("send", List.of(VALUES.string("wireless:peer"), VALUES.string("hi"))))
                .isSuccess());

        RobotHardwareDeviceAdapter noService = adapter(hardware("robot-w-noservice",
                List.of("basic_wireless_module")));
        DeviceOperationResult noServiceAvailable = noService.networkWirelessAvailable(
                call("wirelessAvailable", List.of()));
        assertTrue(noServiceAvailable.isSuccess());
        assertFalse(((BooleanValue) noServiceAvailable.valueOrThrow()).value());
    }

    @Test
    void wirelessSendReceiveAndSignalWorkThroughTheManager() {
        RobotHardware hardware = hardware("robot-w-ops", List.of("basic_wireless_module"));
        RobotHardwareDeviceAdapter adapter = adapter(hardware);
        WirelessNetworkManager manager = new WirelessNetworkManager();
        manager.registerEndpoint(new WirelessEndpoint(ROBOT, 1, 0, 64, 0, 1, WirelessLimits.DEFAULT_CHANNEL, true));
        manager.registerEndpoint(new WirelessEndpoint(PEER, 1, 4, 64, 0, 1, WirelessLimits.DEFAULT_CHANNEL, true));
        AtomicInteger charged = new AtomicInteger();
        WirelessNetworkService service = new WirelessNetworkService(manager, ROBOT, amount -> {
            charged.incrementAndGet();
            return hardware.energy().stored() >= amount && hardware.energy().extract(amount) == amount;
        });
        adapter.setWirelessService(service);

        DeviceOperationResult available = adapter.networkWirelessAvailable(call("wirelessAvailable", List.of()));
        assertTrue(((BooleanValue) available.valueOrThrow()).value());
        DeviceOperationResult address = adapter.networkWirelessAddress(call("wirelessAddress", List.of()));
        assertEquals("wireless:robot-wireless-test", ((StringValue) address.valueOrThrow()).value());

        DeviceOperationResult scan = adapter.networkWirelessScan(call("wirelessScan", List.of()));
        ListValue entries = (ListValue) scan.valueOrThrow();
        assertEquals(1, entries.size());
        DictValue entry = (DictValue) entries.get(0);
        assertEquals("peer-wireless-test", ((StringValue) entry.get(VALUES.string("nodeId"))).value());
        assertEquals(4, ((IntValue) entry.get(VALUES.string("distance"))).value());

        DeviceOperationResult signal = adapter.networkSignal(call("signal",
                List.of(VALUES.string("wireless:peer-wireless-test"))));
        assertTrue(((IntValue) signal.valueOrThrow()).value() > 0);

        long energyBefore = hardware.energy().stored();
        DeviceOperationResult sent = adapter.networkSend(call("send", List.of(
                VALUES.string("wireless:peer-wireless-test"), VALUES.string("ping"))));
        assertTrue(sent.isSuccess());
        assertEquals(1, manager.pending(PEER));
        assertTrue(hardware.energy().stored() < energyBefore, "transmission charged the robot battery");
        assertEquals(1, charged.get());

        DeviceOperationResult pending = adapter.networkPending(call("pending", List.of()));
        assertEquals(0, ((IntValue) pending.valueOrThrow()).value(), "robot inbox is separate from the peer inbox");

        DeviceOperationResult wiredAddress = adapter.networkSend(call("send", List.of(
                VALUES.string("wired:peer-wireless-test"), VALUES.string("ping"))));
        assertFalse(wiredAddress.isSuccess());
        assertEquals("DEVICE_NETWORK_DISCONNECTED", wiredAddress.error().orElseThrow().code());
    }

    @Test
    void channelConfigurationPersistsThroughTheAdapter() {
        RobotHardware hardware = hardware("robot-w-channel", List.of("basic_wireless_module"));
        RobotHardwareDeviceAdapter adapter = adapter(hardware);
        WirelessNetworkManager manager = new WirelessNetworkManager();
        manager.registerEndpoint(new WirelessEndpoint(ROBOT, 1, 0, 64, 0, 1, WirelessLimits.DEFAULT_CHANNEL, true));
        AtomicInteger changes = new AtomicInteger();
        RobotHardwareDeviceAdapter listening = new RobotHardwareDeviceAdapter(hardware, changes::incrementAndGet);
        listening.setWirelessService(new WirelessNetworkService(manager, ROBOT, amount -> true));

        DeviceOperationResult channel = listening.networkChannel(call("channel", List.of()));
        assertEquals(WirelessLimits.DEFAULT_CHANNEL, ((StringValue) channel.valueOrThrow()).value());

        DeviceOperationResult invalid = listening.networkSetChannel(call("setChannel",
                List.of(VALUES.string(""))));
        assertFalse(invalid.isSuccess());
        assertEquals(0, changes.get());

        DeviceOperationResult set = listening.networkSetChannel(call("setChannel", List.of(VALUES.string("chan-9"))));
        assertTrue(set.isSuccess());
        assertEquals(1, changes.get(), "channel change notifies the persistence listener");
        assertEquals("chan-9", manager.endpoint(ROBOT).orElseThrow().channel());
        assertEquals("chan-9", ((StringValue) listening.networkChannel(call("channel", List.of())).valueOrThrow())
                .value());
    }

    @Test
    void robotNetworkAddressAndConnectedKeepWiredSemantics() {
        RobotHardwareDeviceAdapter adapter = adapter(hardware("robot-w-wired", List.of("basic_wireless_module")));
        DeviceOperationResult address = adapter.networkAddress(call("address", List.of()));
        assertTrue(address.isSuccess());
        assertEquals("", ((StringValue) address.valueOrThrow()).value());
        DeviceOperationResult connected = adapter.networkConnected(call("connected", List.of()));
        assertFalse(((BooleanValue) connected.valueOrThrow()).value());
        DeviceOperationResult scan = adapter.networkScan(call("scan", List.of()));
        assertEquals(0, ((ListValue) scan.valueOrThrow()).size());
    }

    private static RobotHardwareDeviceAdapter adapter(RobotHardware hardware) {
        return new RobotHardwareDeviceAdapter(hardware);
    }

    private static RobotHardware hardware(String id, List<String> extraModules) {
        List<String> modules = new ArrayList<>(List.of("advanced_processor", "advanced_battery", "advanced_motor"));
        modules.addAll(extraModules);
        return RobotHardware.create(id, "advanced_chassis", modules, RobotModuleRegistry.withDefaults(), 1_000);
    }

    private static DeviceCall call(String function, List<Value> arguments) {
        return new DeviceCall(DeviceId.of("robot-wireless-test"), ProgramId.of("robot-wireless-program"),
                "powerup.network", function, arguments, 0, VALUES);
    }
}
