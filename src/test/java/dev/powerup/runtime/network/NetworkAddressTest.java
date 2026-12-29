package dev.powerup.runtime.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.powerup.runtime.device.DeviceId;
import org.junit.jupiter.api.Test;

class NetworkAddressTest {
    @Test
    void wiredAddressSemanticsArePreserved() {
        NetworkAddress address = NetworkAddress.of(DeviceId.of("node-1"));
        assertEquals(Transport.WIRED, address.transport());
        assertEquals("wired:node-1", address.value());
        assertEquals(address, NetworkAddress.parse("wired:node-1"));
        assertEquals(address, new NetworkAddress("wired:node-1"));
    }

    @Test
    void wirelessAddressRoundTrips() {
        NetworkAddress address = NetworkAddress.of(Transport.WIRELESS, DeviceId.of("robot-7"));
        assertEquals(Transport.WIRELESS, address.transport());
        assertEquals("wireless:robot-7", address.value());
        assertEquals(address, NetworkAddress.parse("wireless:robot-7"));
        assertEquals(DeviceId.of("robot-7"), address.nodeId());
    }

    @Test
    void invalidAddressesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> NetworkAddress.parse("unknown:node"));
        assertThrows(IllegalArgumentException.class, () -> NetworkAddress.parse("wired:"));
        assertThrows(IllegalArgumentException.class, () -> NetworkAddress.parse("wireless:"));
        assertThrows(IllegalArgumentException.class, () -> NetworkAddress.parse(""));
    }
}
