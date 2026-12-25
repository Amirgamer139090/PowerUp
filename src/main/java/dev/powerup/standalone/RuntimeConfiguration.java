package dev.powerup.standalone;

import java.util.Objects;

public final class RuntimeConfiguration {
    private final RuntimeLimits limits;
    private final CapabilityPolicy capabilities;
    private final HostServices hostServices;
    private final boolean sourceMaps;
    private final boolean closeHostServices;

    public RuntimeConfiguration(RuntimeLimits limits, CapabilityPolicy capabilities, HostServices hostServices,
                                boolean sourceMaps, boolean closeHostServices) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities");
        this.hostServices = Objects.requireNonNull(hostServices, "hostServices");
        this.sourceMaps = sourceMaps;
        this.closeHostServices = closeHostServices;
        validate();
    }

    public static RuntimeConfiguration defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public RuntimeLimits limits() {
        return limits;
    }

    public CapabilityPolicy capabilities() {
        return capabilities;
    }

    public HostServices hostServices() {
        return hostServices;
    }

    public boolean sourceMaps() {
        return sourceMaps;
    }

    public boolean closeHostServices() {
        return closeHostServices;
    }

    public RuntimeConfiguration withLimits(RuntimeLimits newLimits) {
        return new RuntimeConfiguration(newLimits, capabilities, hostServices, sourceMaps, closeHostServices);
    }

    public RuntimeConfiguration withCapabilities(CapabilityPolicy newCapabilities) {
        return new RuntimeConfiguration(limits, newCapabilities, hostServices, sourceMaps, closeHostServices);
    }

    public RuntimeConfiguration withHostServices(HostServices newServices) {
        return new RuntimeConfiguration(limits, capabilities, newServices, sourceMaps, closeHostServices);
    }

    public RuntimeConfiguration withSourceMaps(boolean enabled) {
        return new RuntimeConfiguration(limits, capabilities, hostServices, enabled, closeHostServices);
    }

    private void validate() {
        if (!limits.equals(hostServices.limits())) {
            throw new IllegalArgumentException("Host services limits must match runtime limits");
        }
        if (capabilities.allows(CapabilityPolicy.Capability.NETWORK)
                || capabilities.allows(CapabilityPolicy.Capability.PROCESS)) {
            throw new IllegalArgumentException("Network and process capabilities are not available in Stage 14");
        }
        if (hostServices.usesHostFilesystem()
                && (!capabilities.allows(CapabilityPolicy.Capability.HOST_FILESYSTEM)
                || !capabilities.allows(CapabilityPolicy.Capability.VIRTUAL_STORAGE))) {
            throw new IllegalArgumentException("Host filesystem storage requires explicit filesystem and storage grants");
        }
        if (!hostServices.usesHostFilesystem() && capabilities.allows(CapabilityPolicy.Capability.HOST_FILESYSTEM)) {
            throw new IllegalArgumentException("HOST_FILESYSTEM requires file-backed host services");
        }
    }

    public static final class Builder {
        private RuntimeLimits limits = RuntimeLimits.defaults();
        private CapabilityPolicy capabilities = CapabilityPolicy.defaults();
        private HostServices hostServices;
        private boolean sourceMaps = true;
        private boolean closeHostServices = true;

        public Builder limits(RuntimeLimits value) {
            limits = Objects.requireNonNull(value, "value");
            return this;
        }

        public Builder capabilities(CapabilityPolicy value) {
            capabilities = Objects.requireNonNull(value, "value");
            return this;
        }

        public Builder hostServices(HostServices value) {
            hostServices = Objects.requireNonNull(value, "value");
            closeHostServices = false;
            return this;
        }

        public Builder closeHostServices(boolean value) {
            closeHostServices = value;
            return this;
        }

        public Builder sourceMaps(boolean value) {
            sourceMaps = value;
            return this;
        }

        public RuntimeConfiguration build() {
            HostServices services = hostServices == null ? HostServices.inMemory(limits) : hostServices;
            return new RuntimeConfiguration(limits, capabilities, services, sourceMaps, closeHostServices);
        }
    }
}
