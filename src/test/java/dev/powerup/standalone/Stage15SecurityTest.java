package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class Stage15SecurityTest {
    @Test
    void configurationRejectsMismatchedHostServiceLimits() {
        RuntimeLimits serviceLimits = RuntimeLimits.builder().maxSourceBytes(1).build();
        HostServices services = HostServices.inMemory(serviceLimits);
        try {
            assertThrows(IllegalArgumentException.class, () -> RuntimeConfiguration.builder()
                    .limits(RuntimeLimits.defaults())
                    .hostServices(services)
                    .build());
        } finally {
            services.close();
        }
    }
}
