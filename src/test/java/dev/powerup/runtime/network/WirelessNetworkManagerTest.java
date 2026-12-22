package dev.powerup.runtime.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.DeviceId;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WirelessNetworkManagerTest {
    private static final DeviceId A = DeviceId.of("wireless-a");
    private static final DeviceId B = DeviceId.of("wireless-b");
    private static final DeviceId C = DeviceId.of("wireless-c");

    private static WirelessEndpoint endpoint(DeviceId id, long dimension, int x, int y, int z, int tier,
                                             String channel) {
        return new WirelessEndpoint(id, dimension, x, y, z, tier, channel, true);
    }

    private static WirelessNetworkManager managerWithAB() {
        WirelessNetworkManager manager = new WirelessNetworkManager();
        manager.registerEndpoint(endpoint(A, 1, 0, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        manager.registerEndpoint(endpoint(B, 1, 4, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        return manager;
    }

    @Test
    void discoveryRespectsDimensionChannelRangeAndAvailability() {
        WirelessNetworkManager manager = managerWithAB();
        List<WirelessDeviceInfo> found = manager.discover(A);
        assertEquals(1, found.size());
        assertEquals(B, found.get(0).nodeId());
        assertEquals(4, found.get(0).distance());
        assertEquals(Transport.WIRELESS, found.get(0).address().transport());
        assertTrue(found.get(0).signal() > 0);

        manager.registerEndpoint(endpoint(C, 2, 1, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(1, manager.discover(A).size(), "different dimension is not discovered");

        manager.registerEndpoint(endpoint(C, 1, 1, 64, 0, WirelessLimits.BASIC_TIER, "other"));
        assertEquals(1, manager.discover(A).size(), "different channel is not discovered");

        manager.registerEndpoint(endpoint(C, 1, 1, 64, 0, WirelessLimits.BASIC_TIER,
                WirelessLimits.DEFAULT_CHANNEL).withAvailability(false));
        assertEquals(1, manager.discover(A).size(), "unavailable device is not discovered");

        manager.registerEndpoint(endpoint(C, 1, 40, 64, 0, WirelessLimits.BASIC_TIER,
                WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(1, manager.discover(A).size(), "out-of-range device is not discovered");

        WirelessNetworkManager advanced = new WirelessNetworkManager();
        advanced.registerEndpoint(endpoint(A, 1, 0, 64, 0, WirelessLimits.ADVANCED_TIER,
                WirelessLimits.DEFAULT_CHANNEL));
        advanced.registerEndpoint(endpoint(B, 1, 100, 64, 0, WirelessLimits.ADVANCED_TIER,
                WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(1, advanced.discover(A).size(), "advanced tier reaches 128 blocks");

        WirelessNetworkManager mixed = new WirelessNetworkManager();
        mixed.registerEndpoint(endpoint(A, 1, 0, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        mixed.registerEndpoint(endpoint(B, 1, 100, 64, 0, WirelessLimits.ADVANCED_TIER,
                WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(0, mixed.discover(A).size(), "link range is the minimum of both tiers");
    }

    @Test
    void signalIsBoundedAndDeterministic() {
        WirelessNetworkManager manager = managerWithAB();
        int signal = manager.signal(A, B);
        assertTrue(signal >= 1 && signal <= WirelessLimits.MAX_SIGNAL);
        assertEquals(signal, manager.signal(A, B), "signal is deterministic");

        WirelessNetworkManager close = new WirelessNetworkManager();
        close.registerEndpoint(endpoint(A, 1, 0, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        close.registerEndpoint(endpoint(B, 1, 0, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(100, close.signal(A, B), "co-located devices have full signal");

        WirelessNetworkManager edge = new WirelessNetworkManager();
        edge.registerEndpoint(endpoint(A, 1, 0, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        edge.registerEndpoint(endpoint(B, 1, 32, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(1, edge.signal(A, B), "signal at the range edge is minimal but linkable");
        assertEquals(0, edge.signal(A, C), "unknown destination has no signal");
    }

    @Test
    void sendDeliversImmediatelyChargesEnergyAndPreventsDuplicates() {
        WirelessNetworkManager manager = managerWithAB();
        AtomicLong charged = new AtomicLong(-1);
        NetworkSendResult result = manager.send(A, NetworkAddress.of(Transport.WIRELESS, B),
                NetworkPayload.text("hello"), amount -> {
                    charged.set(amount);
                    return true;
                });
        assertEquals(NetworkSendResult.Status.SENT, result.status());
        assertEquals(WirelessLimits.energyCost(WirelessLimits.BASIC_TIER, 5), charged.get(),
                "energy cost is base plus payload units");
        assertEquals(1, manager.pending(B));
        NetworkPacket packet = manager.receive(B);
        assertEquals("hello", packet.payload().text());
        assertEquals(A, packet.source());
        assertEquals(Transport.WIRELESS, packet.sourceAddress().transport());
        assertNull(manager.receive(B), "received message is not delivered twice");
        assertEquals(0, manager.pending(B));
    }

    @Test
    void sendRejectsInvalidDestinationsWithoutCharging() {
        WirelessNetworkManager manager = managerWithAB();
        AtomicLong charges = new AtomicLong(0);
        java.util.function.LongPredicate charge = amount -> {
            charges.incrementAndGet();
            return true;
        };
        assertEquals(NetworkSendResult.Status.INVALID_DESTINATION, manager.send(A,
                NetworkAddress.of(DeviceId.of("missing")), NetworkPayload.bool(true), charge).status());
        assertEquals(NetworkSendResult.Status.INVALID_DESTINATION, manager.send(A,
                NetworkAddress.of(Transport.WIRELESS, A), NetworkPayload.bool(true), charge).status());
        assertEquals(NetworkSendResult.Status.INVALID_DESTINATION, manager.send(A,
                NetworkAddress.of(B), NetworkPayload.bool(true), charge).status(), "wired address is rejected");
        assertEquals(0, charges.get(), "validation failures never charge energy");

        manager.registerEndpoint(endpoint(C, 2, 1, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(NetworkSendResult.Status.DIMENSION_MISMATCH, manager.send(A,
                NetworkAddress.of(Transport.WIRELESS, C), NetworkPayload.bool(true), charge).status());
        manager.registerEndpoint(endpoint(C, 1, 1, 64, 0, WirelessLimits.BASIC_TIER, "other"));
        assertEquals(NetworkSendResult.Status.CHANNEL_MISMATCH, manager.send(A,
                NetworkAddress.of(Transport.WIRELESS, C), NetworkPayload.bool(true), charge).status());
        manager.registerEndpoint(endpoint(C, 1, 40, 64, 0, WirelessLimits.BASIC_TIER,
                WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(NetworkSendResult.Status.OUT_OF_RANGE, manager.send(A,
                NetworkAddress.of(Transport.WIRELESS, C), NetworkPayload.bool(true), charge).status());
        assertEquals(0, charges.get(), "link validation failures never charge energy");

        assertEquals(NetworkSendResult.Status.NODE_UNAVAILABLE, manager.send(DeviceId.of("ghost"),
                NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.bool(true), charge).status());
    }

    @Test
    void insufficientEnergyRejectsWithoutDelivery() {
        WirelessNetworkManager manager = managerWithAB();
        NetworkSendResult result = manager.send(A, NetworkAddress.of(Transport.WIRELESS, B),
                NetworkPayload.text("hello"), amount -> false);
        assertEquals(NetworkSendResult.Status.INSUFFICIENT_ENERGY, result.status());
        assertEquals(0, manager.pending(B));
        assertNull(manager.receive(B));
    }

    @Test
    void queueCapacityIsBoundedPerTier() {
        WirelessNetworkManager manager = managerWithAB();
        for (int index = 0; index < WirelessLimits.BASIC_MAX_QUEUED_MESSAGES; index++) {
            assertEquals(NetworkSendResult.Status.SENT, manager.send(A,
                    NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.integer(index), amount -> true).status());
        }
        assertEquals(NetworkSendResult.Status.QUEUE_FULL, manager.send(A,
                NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.integer(99), amount -> true).status());
        assertEquals(WirelessLimits.BASIC_MAX_QUEUED_MESSAGES, manager.pending(B));
    }

    @Test
    void lifecycleTransitionsClearStaleMessages() {
        WirelessNetworkManager manager = managerWithAB();
        manager.send(A, NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.bool(true), amount -> true);
        assertEquals(1, manager.pending(B));
        manager.removeEndpoint(B);
        assertNull(manager.receive(B));
        manager.registerEndpoint(endpoint(B, 1, 4, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(0, manager.pending(B), "re-registered device starts with an empty inbox");

        manager.send(A, NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.bool(true), amount -> true);
        manager.setEndpointAvailable(B, false);
        assertEquals(0, manager.pending(B), "unavailable device drops its inbox");
        assertEquals(NetworkSendResult.Status.NODE_UNAVAILABLE, manager.send(A,
                NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.bool(true), amount -> true).status());
    }

    @Test
    void channelConfigurationIsValidatedAndPersistedInEndpoints() {
        WirelessNetworkManager manager = managerWithAB();
        assertFalse(manager.updateChannel(A, ""));
        assertFalse(manager.updateChannel(A, "x".repeat(WirelessLimits.MAX_CHANNEL_LENGTH + 1)));
        assertFalse(manager.updateChannel(DeviceId.of("ghost"), "chan"));
        assertTrue(manager.updateChannel(A, "chan-1"));
        assertEquals("chan-1", manager.endpoint(A).orElseThrow().channel());
        assertEquals(0, manager.discover(A).size(), "channel change breaks existing links");
        assertTrue(manager.updateChannel(B, "chan-1"));
        assertEquals(1, manager.discover(A).size(), "matching new channel restores links");
    }

    @Test
    void tickExpiresQueuedMessages() {
        WirelessNetworkManager manager = managerWithAB();
        manager.send(A, NetworkAddress.of(Transport.WIRELESS, B), NetworkPayload.bool(true), amount -> true);
        assertEquals(1, manager.pending(B));
        manager.tick(NetworkPacket.DEFAULT_TTL_TICKS);
        assertEquals(0, manager.pending(B), "messages expire after their TTL");
        assertThrows(IllegalArgumentException.class, () -> manager.tick(1));
    }

    @Test
    void endpointRegistrationIsBoundedAndUpdatable() {
        WirelessNetworkManager manager = new WirelessNetworkManager();
        manager.registerEndpoint(endpoint(A, 1, 0, 64, 0, WirelessLimits.BASIC_TIER, WirelessLimits.DEFAULT_CHANNEL));
        manager.registerEndpoint(endpoint(A, 1, 8, 64, 0, WirelessLimits.ADVANCED_TIER,
                WirelessLimits.DEFAULT_CHANNEL));
        assertEquals(1, manager.deviceCount(), "re-registration updates the endpoint");
        assertEquals(8, manager.endpoint(A).orElseThrow().x());
        assertEquals(WirelessLimits.ADVANCED_TIER, manager.endpoint(A).orElseThrow().tier());
    }
}
