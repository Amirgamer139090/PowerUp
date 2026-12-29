package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.PackageManifest;
import dev.powerup.runtime.pkg.RuntimeCompatibility;
import dev.powerup.runtime.pkg.SemanticVersion;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StandalonePackageTest {
    @Test
    void installedPackagesUseCanonicalIntegrityChecksAndModuleLoader() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        HostServices services = new HostServices(new ByteArrayInputStream(new byte[0]), new PrintStream(out),
                new PrintStream(err), new InMemoryStorageBackend(limits.toStorageProfile()), limits, Map.of(), null,
                false, true);
        PackageArchive archive = archive();
        services.packages().install(archive);
        assertEquals("", out.toString());
        assertTrue(services.packages().verify("demo"));

        RuntimeConfiguration configuration = RuntimeConfiguration.builder().limits(limits)
                .hostServices(services).closeHostServices(true).build();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
            RuntimeResult result = runtime.executeSource("main", "import demo\nprint(demo.answer())\n");
            assertTrue(result.isSuccess(), result.diagnostics().toString());
            assertEquals("PACKAGE_CODE_RAN\n42\n", out.toString());
        }
    }

    private static PackageArchive archive() {
        RuntimeCompatibility runtime = new RuntimeCompatibility(1, 0, SemanticVersion.parse("0.1.0"),
                SemanticVersion.parse("1.0.0"));
        PackageManifest manifest = new PackageManifest(PackageId.of("demo"), "demo", SemanticVersion.parse("1.0.0"),
                "description", "maintainer", "demo", PackageManifest.FORMAT_VERSION, runtime, List.of(), List.of("demo"),
                Map.of());
        byte[] source = ("print(\"PACKAGE_CODE_RAN\")\ndef answer():\n    return 42\nexport answer\n")
                .getBytes(StandardCharsets.UTF_8);
        return new PackageArchive(manifest, List.of(new PackageArchive.Entry("demo.pu", source)));
    }
}
