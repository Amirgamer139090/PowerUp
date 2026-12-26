package dev.powerup.runtime.pkg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Stage15PackageStressTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/stage15-package-stress.txt");

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }

    @Test
    void largeDependencyGraphResolvesWithinConfiguredBounds() {
        List<PackageArchive> archives = chain(32);
        PackageLimits limits = new PackageLimits(1_048_576, 262_144, 65_536, 128, 32, 32, 10_000, 256,
                262_144, 2_097_152, 1_048_576, 128, 64, 1_024);
        long start = System.nanoTime();
        List<PackageCandidate> resolved = new PackageResolver(limits).resolve(PackageId.of("pkg_31"),
                VersionConstraint.any(), candidates(archives));
        long duration = System.nanoTime() - start;
        assertEquals(32, resolved.size());
        record("dependency_graph_32", "COMPLETED", resolved.size(), duration, "maxDependencyDepth=32");
    }

    @Test
    void dependencyDepthLimitRejectsExcessGraphWithoutUnboundedWork() {
        List<PackageArchive> archives = chain(17);
        assertThrows(PackageException.class, () -> new PackageResolver(PackageLimits.defaults()).resolve(
                PackageId.of("pkg_16"), VersionConstraint.any(), candidates(archives)));
        record("dependency_graph_depth_limit", "LIMIT_EXCEEDED", 17, 0, "maxDependencyDepth=16");
    }

    private static List<PackageArchive> chain(int count) {
        List<PackageArchive> result = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            List<PackageDependency> dependencies = index == 0 ? List.of()
                    : List.of(PackageDependency.of("pkg_" + (index - 1), "*"));
            String id = "pkg_" + index;
            PackageManifest manifest = new PackageManifest(PackageId.of(id), id, SemanticVersion.parse("1.0.0"),
                    "description", "maintainer", id, PackageManifest.FORMAT_VERSION, runtime(), dependencies,
                    List.of(id), Map.of());
            byte[] source = "def answer():\n    return 42\nexport answer\n".getBytes(StandardCharsets.UTF_8);
            result.add(new PackageArchive(manifest, List.of(new PackageArchive.Entry(id + ".pu", source))));
        }
        return result;
    }

    private static RuntimeCompatibility runtime() {
        return new RuntimeCompatibility(1, 0, SemanticVersion.parse("0.1.0"), SemanticVersion.parse("1.0.0"));
    }

    private static List<PackageCandidate> candidates(List<PackageArchive> archives) {
        List<PackageCandidate> result = new ArrayList<>();
        for (PackageArchive archive : archives) {
            result.add(new PackageCandidate(archive, "stress"));
        }
        return result;
    }

    private static void record(String workload, String status, int packages, long durationNanos, String parameters) {
        String line = workload + "|status=" + status + "|packages=" + packages + "|durationNanos=" + durationNanos
                + "|" + parameters;
        try {
            Files.createDirectories(REPORT.getParent());
            Files.writeString(REPORT, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write package stress report", error);
        }
    }
}
