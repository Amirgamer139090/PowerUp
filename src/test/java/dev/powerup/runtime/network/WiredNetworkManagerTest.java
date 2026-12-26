package dev.powerup.runtime.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceResourceProfile;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WiredNetworkManagerTest {
    private static final NetworkScope SCOPE = NetworkScope.of("world", "minecraft:overworld");
    private static final DeviceId A = DeviceId.of("computer-a");
    private static final DeviceId B = DeviceId.of("computer-b");
    private static final DeviceId C = DeviceId.of("computer-c");

    private WiredNetworkManager manager;

    @BeforeEach
    void setUp() {
        manager = new WiredNetworkManager();
    }

    @Test
    void cableTopologyProvidesStableAddressesAndDiscovery() {
        connectAB();
        assertTrue(manager.connected(SCOPE, A));
        assertTrue(manager.connected(SCOPE, B));
        assertEquals(NetworkAddress.of(A), manager.address(SCOPE, A).orElseThrow());
        assertEquals(List.of(B), manager.scan(SCOPE, A).stream().map(NetworkNodeInfo::nodeId).toList());
        assertEquals(List.of(A), manager.scan(SCOPE, B).stream().map(NetworkNodeInfo::nodeId).toList());
        assertFalse(manager.connected(SCOPE, C));
    }

    @Test
    void cableRemovalPartitionsAndReconnectRestoresIdentityWithoutQueues() {
        connectAB();
        NetworkPos middle = NetworkPos.of(2, 0, 0);
        manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("before"));
        assertEquals(1, manager.pending(SCOPE, B));
        manager.removeCable(SCOPE, middle);
        assertFalse(manager.connected(SCOPE, A));
        assertFalse(manager.connected(SCOPE, B));
        assertEquals(0, manager.pending(SCOPE, B));
        assertEquals(NetworkSendResult.Status.NOT_CONNECTED,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("lost")).status());
        manager.registerCable(SCOPE, middle);
        assertTrue(manager.connected(SCOPE, A));
        assertEquals(NetworkAddress.of(A), manager.address(SCOPE, A).orElseThrow());
        assertNull(manager.receive(SCOPE, B));
    }

    @Test
    void messagesRetainOrderCorrelationAndExplicitPayloadTypes() {
        connectAB();
        assertEquals(NetworkSendResult.Status.SENT,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("hello")).status());
        assertEquals(NetworkSendResult.Status.SENT,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.integer(42)).status());
        assertEquals(NetworkSendResult.Status.SENT,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.bool(true)).status());
        assertEquals(3, manager.pending(SCOPE, B));
        NetworkPacket first = manager.receive(SCOPE, B);
        NetworkPacket second = manager.receive(SCOPE, B);
        NetworkPacket third = manager.receive(SCOPE, B);
        assertEquals(1, first.sequence());
        assertEquals(first.sequence(), first.correlationId());
        assertEquals(NetworkPayload.Type.TEXT, first.payload().type());
        assertEquals("hello", first.payload().text());
        assertEquals(NetworkPayload.Type.INT, second.payload().type());
        assertEquals(42, second.payload().integer());
        assertEquals(NetworkPayload.Type.BOOL, third.payload().type());
        assertTrue(third.payload().booleanValue());
        assertNull(manager.receive(SCOPE, B));
    }

    @Test
    void fullInboxesApplyBoundedBackpressure() {
        DeviceResourceProfile limits = new DeviceResourceProfile(1_024, 1, 1_024);
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0), limits, true);
        manager.registerNode(SCOPE, B, NetworkPos.of(3, 0, 0), limits, true);
        manager.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
        assertEquals(NetworkSendResult.Status.SENT,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("one")).status());
        assertEquals(NetworkSendResult.Status.QUEUED,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("two")).status());
        assertEquals(NetworkSendResult.Status.QUEUE_FULL,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("three")).status());
        assertEquals("one", manager.receive(SCOPE, B).payload().text());
        assertEquals(1, manager.pending(SCOPE, B));
        assertEquals("two", manager.receive(SCOPE, B).payload().text());
        assertEquals(0, manager.pending(SCOPE, B));
    }

    @Test
    void deliveryUsesScopeSequenceOrderAcrossSenders() {
        DeviceResourceProfile oneMessage = new DeviceResourceProfile(1_024, 1, 1_024);
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0));
        manager.registerNode(SCOPE, B, NetworkPos.of(3, 0, 0));
        manager.registerNode(SCOPE, C, NetworkPos.of(6, 0, 0), oneMessage, true);
        manager.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(4, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(5, 0, 0));
        assertEquals(1, manager.send(SCOPE, B, NetworkAddress.of(C), NetworkPayload.text("b1")).sequence());
        assertEquals(2, manager.send(SCOPE, A, NetworkAddress.of(C), NetworkPayload.text("a2")).sequence());
        assertEquals(3, manager.send(SCOPE, B, NetworkAddress.of(C), NetworkPayload.text("b3")).sequence());
        assertEquals(1, manager.receive(SCOPE, C).sequence());
        assertEquals(2, manager.receive(SCOPE, C).sequence());
        assertEquals(3, manager.receive(SCOPE, C).sequence());
    }

    @Test
    void packetsExpireAtTheirDeterministicDeadline() {
        connectAB();
        manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("short"), 2);
        manager.tick(1);
        assertEquals(1, manager.pending(SCOPE, B));
        manager.tick(2);
        assertEquals(0, manager.pending(SCOPE, B));
        assertNull(manager.receive(SCOPE, B));
        assertThrows(IllegalArgumentException.class, () -> manager.tick(1));
    }

    @Test
    void payloadAndDestinationValidationAreBounded() {
        DeviceResourceProfile small = new DeviceResourceProfile(4, 4, 100);
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0), small, true);
        manager.registerNode(SCOPE, B, NetworkPos.of(3, 0, 0), small, true);
        manager.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
        assertEquals(NetworkSendResult.Status.PAYLOAD_TOO_LARGE,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("12345")).status());
        assertEquals(NetworkSendResult.Status.PAYLOAD_TOO_LARGE,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.integer(1)).status());
        assertEquals(NetworkSendResult.Status.INVALID_DESTINATION,
                manager.send(SCOPE, A, NetworkAddress.of(C), NetworkPayload.bool(true)).status());
        assertEquals(NetworkSendResult.Status.INVALID_DESTINATION,
                manager.send(SCOPE, A, NetworkAddress.of(A), NetworkPayload.bool(true)).status());
        assertThrows(IllegalArgumentException.class, () -> NetworkPayload.text("x".repeat(1_025)));
        assertThrows(IllegalArgumentException.class, () -> NetworkPayload.text("bad\ud800"));
    }

    @Test
    void worldsAndDimensionsAreIsolated() {
        NetworkScope otherWorld = NetworkScope.of("other", "minecraft:overworld");
        NetworkScope otherDimension = NetworkScope.of("world", "minecraft:the_nether");
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0));
        manager.registerNode(otherWorld, B, NetworkPos.of(3, 0, 0));
        manager.registerNode(otherDimension, C, NetworkPos.of(3, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        manager.registerCable(otherWorld, NetworkPos.of(1, 0, 0));
        manager.registerCable(otherDimension, NetworkPos.of(1, 0, 0));
        assertEquals(NetworkSendResult.Status.INVALID_DESTINATION,
                manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("no")).status());
        assertEquals(0, manager.nodeCount(otherWorld) - 1);
        assertEquals(1, manager.scopeCount() - 2);
    }

    @Test
    void duplicateIdentityPositionAndCapabilityAreRejected() {
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> manager.registerNode(SCOPE, A, NetworkPos.of(1, 0, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> manager.registerNode(SCOPE, B, NetworkPos.of(0, 0, 0)));
        assertThrows(SecurityException.class,
                () -> manager.registerNode(SCOPE, C, NetworkPos.of(4, 0, 0),
                        DeviceResourceProfile.defaults(), false));
    }

    @Test
    void unloadedNodesAreNotReachableAndQueuesAreNotPersisted() {
        connectAB();
        manager.send(SCOPE, A, NetworkAddress.of(B), NetworkPayload.text("queued"));
        manager.setNodeAvailable(SCOPE, B, false);
        assertFalse(manager.connected(SCOPE, A));
        assertFalse(manager.connected(SCOPE, B));
        assertEquals(0, manager.pending(SCOPE, B));
        manager.setNodeAvailable(SCOPE, B, true);
        assertTrue(manager.connected(SCOPE, A));
        assertNull(manager.receive(SCOPE, B));
        WiredNetworkManager restarted = new WiredNetworkManager();
        restarted.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0));
        restarted.registerNode(SCOPE, B, NetworkPos.of(3, 0, 0));
        restarted.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        restarted.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
        assertEquals(manager.address(SCOPE, A), restarted.address(SCOPE, A));
        assertEquals(0, restarted.pending(SCOPE, B));
    }

    @Test
    void discoveryIsBoundedForLargeConnectedNetworks() {
        for (int index = 0; index < 34; index++) {
            manager.registerNode(SCOPE, DeviceId.of(String.format("node-%02d", index)),
                    NetworkPos.of(index * 2L, 0, 0));
        }
        for (int index = 0; index < 33; index++) {
            manager.registerCable(SCOPE, NetworkPos.of(index * 2L + 1, 0, 0));
        }
        assertEquals(32, manager.scan(SCOPE, DeviceId.of("node-00")).size());
    }

    @Test
    void separateComponentsDoNotDiscoverOrRouteToEachOther() {
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0));
        manager.registerNode(SCOPE, B, NetworkPos.of(3, 0, 0));
        manager.registerNode(SCOPE, C, NetworkPos.of(10, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(11, 0, 0));
        assertEquals(List.of(B), manager.scan(SCOPE, A).stream().map(NetworkNodeInfo::nodeId).toList());
        assertEquals(List.of(), manager.scan(SCOPE, C));
        assertEquals(NetworkSendResult.Status.NOT_CONNECTED,
                manager.send(SCOPE, A, NetworkAddress.of(C), NetworkPayload.text("no")).status());
    }

    private void connectAB() {
        manager.registerNode(SCOPE, A, NetworkPos.of(0, 0, 0));
        manager.registerNode(SCOPE, B, NetworkPos.of(3, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(1, 0, 0));
        manager.registerCable(SCOPE, NetworkPos.of(2, 0, 0));
    }
}
