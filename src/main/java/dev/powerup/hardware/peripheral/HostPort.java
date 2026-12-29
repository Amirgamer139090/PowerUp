package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwarePortProfile;
import java.util.Objects;

public record HostPort(HostEndpoint endpoint, HardwarePortProfile profile, HostCapabilities capabilities,
                       int capacity, boolean exclusive) {
    public HostPort {
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(profile, "profile");
        Objects.requireNonNull(capabilities, "capabilities");
        if (capacity < 1 || capacity > 256) {
            throw new IllegalArgumentException("Host port capacity is outside its bounds");
        }
    }

    public static HostPort of(HostEndpoint endpoint, HardwarePortProfile profile) {
        return new HostPort(endpoint, profile, HostCapabilities.unknown(), 1, true);
    }

    public HostPort(HostEndpoint endpoint, HardwarePortProfile profile, HostCapabilities capabilities) {
        this(endpoint, profile, capabilities, 1, true);
    }

    public static HostPort of(HostEndpoint endpoint, HardwarePortProfile profile, HostCapabilities capabilities) {
        return new HostPort(endpoint, profile, capabilities);
    }

    public String portId() {
        return endpoint.portId();
    }
}
