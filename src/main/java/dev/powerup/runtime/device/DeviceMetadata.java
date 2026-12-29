package dev.powerup.runtime.device;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

public record DeviceMetadata(DeviceId id, String type, String displayName, Set<Capability> supportedCapabilities,
                             DeviceState state, DeviceResourceProfile resourceProfile, ApiVersion apiVersion) {
    public DeviceMetadata {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(supportedCapabilities, "supportedCapabilities");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(resourceProfile, "resourceProfile");
        Objects.requireNonNull(apiVersion, "apiVersion");
        if (!type.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") || displayName.isBlank() || displayName.length() > 256) {
            throw new IllegalArgumentException("Invalid device metadata");
        }
        for (int index = 0; index < displayName.length(); index++) {
            char character = displayName.charAt(index);
            if (Character.isISOControl(character) || character == '/' || character == '\\') {
                throw new IllegalArgumentException("Device display name contains forbidden characters");
            }
        }
        EnumSet<Capability> capabilities = supportedCapabilities.isEmpty() ? EnumSet.noneOf(Capability.class)
                : EnumSet.copyOf(supportedCapabilities);
        supportedCapabilities = Collections.unmodifiableSet(capabilities);
    }

    public DeviceMetadata withState(DeviceState newState) {
        return new DeviceMetadata(id, type, displayName, supportedCapabilities, newState, resourceProfile, apiVersion);
    }

    public DeviceMetadata withCapabilities(Set<Capability> capabilities) {
        return new DeviceMetadata(id, type, displayName, capabilities, state, resourceProfile, apiVersion);
    }

    public DeviceMetadata withApiVersion(ApiVersion version) {
        return new DeviceMetadata(id, type, displayName, supportedCapabilities, state, resourceProfile, version);
    }

    public DeviceMetadata withResourceProfile(DeviceResourceProfile profile) {
        return new DeviceMetadata(id, type, displayName, supportedCapabilities, state, profile, apiVersion);
    }
}
