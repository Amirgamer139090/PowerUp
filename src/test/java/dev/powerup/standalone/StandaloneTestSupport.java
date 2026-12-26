package dev.powerup.standalone;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Map;

final class StandaloneTestSupport {
    private StandaloneTestSupport() {
    }

    static RuntimeConfiguration configuration(RuntimeLimits limits, CapabilityPolicy capabilities,
                                               ByteArrayOutputStream out, ByteArrayOutputStream err) {
        return configuration(limits, capabilities, new ByteArrayInputStream(new byte[0]), out, err, Map.of(), null);
    }

    static RuntimeConfiguration configuration(RuntimeLimits limits, CapabilityPolicy capabilities, InputStream input,
                                               ByteArrayOutputStream out, ByteArrayOutputStream err,
                                               Map<String, String> environment, Path moduleRoot) {
        HostServices services = new HostServices(input, new PrintStream(out), new PrintStream(err),
                new InMemoryStorageBackend(limits.toStorageProfile()), limits, environment, moduleRoot, false, true);
        return RuntimeConfiguration.builder().limits(limits).capabilities(capabilities).hostServices(services)
                .closeHostServices(true).build();
    }
}
