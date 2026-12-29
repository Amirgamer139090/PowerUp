package dev.powerup.runtime.computer.release;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceCompiler;
import dev.powerup.runtime.computer.boot.BootHardwareView;
import dev.powerup.runtime.computer.kernel.KernelAbi;
import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageDependency;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** OS-5 release package tests: format, manifest validation, codec, and host validation. */
class OsReleasePackageTest {
    private static final BootHardwareView HARDWARE = new BootHardwareView("DESKTOP", "X86_64",
            16L << 30, 1L << 40, Set.of("system", "time"), 1, "hw-fp-1");

    private static byte[] compilePbc(String programId, String source) {
        SourceCompilationResult result = SourceCompiler.compile(source, programId,
                VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        return result.pbc();
    }

    private static byte[] loaderPbc() {
        return compilePbc("os5-loader", "def loader_main():\n    return 0\n");
    }

    private static byte[] kernelPbc() {
        return compilePbc("os5-kernel", "def kernel_main(startup_json):\n    return 0\n");
    }

    private static OsReleaseMetadata metadata() {
        return metadataBuilder().build();
    }

    private static MetadataBuilder metadataBuilder() {
        return new MetadataBuilder();
    }

    /** Fluent fixture builder for release metadata. */
    private static final class MetadataBuilder {
        private String osId = "test-os";
        private Set<String> families = Set.of("DESKTOP");
        private Set<String> architectures = Set.of("X86_64");
        private int abi = KernelAbi.ABI_VERSION;
        private Set<String> capabilities = Set.of("system");
        private long minRam = 0;
        private long minStorage = 0;
        private List<PackageDependency> dependencies = List.of();

        MetadataBuilder osId(String value) {
            osId = value;
            return this;
        }

        MetadataBuilder families(Set<String> value) {
            families = value;
            return this;
        }

        MetadataBuilder architectures(Set<String> value) {
            architectures = value;
            return this;
        }

        MetadataBuilder abi(int value) {
            abi = value;
            return this;
        }

        MetadataBuilder capabilities(Set<String> value) {
            capabilities = value;
            return this;
        }

        MetadataBuilder minRam(long value) {
            minRam = value;
            return this;
        }

        MetadataBuilder minStorage(long value) {
            minStorage = value;
            return this;
        }

        MetadataBuilder dependencies(List<PackageDependency> value) {
            dependencies = value;
            return this;
        }

        OsReleaseMetadata build() {
            return new OsReleaseMetadata(OsReleaseMetadata.FORMAT_VERSION, OsReleaseMetadata.KIND_OS,
                    osId, families, architectures, abi, capabilities, "loader_main", "kernel_main",
                    minRam, minStorage, dependencies);
        }
    }

    private static OsReleasePackage pkg(OsReleaseMetadata metadata, List<PackageArchive.Entry> files) {
        return OsReleasePackage.of(PackageId.of("test.os"), "Test OS", SemanticVersion.of(1, 0, 0),
                metadata, files);
    }

    private static OsReleasePackage validPackage() {
        return pkg(metadata(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
    }

    // ========== Package format ==========

    @Test
    void validPackageValidation() {
        OsReleasePackage pkg = validPackage();
        assertTrue(pkg.totalBytes() > 0);
        assertEquals(64, pkg.contentHash().length());
        OsReleaseValidator.ValidationResult result = OsReleaseValidator.validate(pkg, HARDWARE);
        assertTrue(result.valid(), result.diagnostics().toString());
        OsReleaseValidator.requireValid(pkg, HARDWARE);
    }

    @Test
    void duplicateAndInvalidPathRejection() {
        List<PackageArchive.Entry> duplicate = List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc()));
        assertThrows(IllegalArgumentException.class, () -> pkg(metadata(), duplicate));
        for (String evil : List.of("../escape", "/absolute", "a/../../b", "a\\b")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new PackageArchive.Entry(evil, new byte[]{1}), "path: " + evil);
        }
    }

    @Test
    void missingRequiredEntriesRejection() {
        assertThrows(IllegalArgumentException.class, () -> pkg(metadata(), List.of(
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc()))));
        assertThrows(IllegalArgumentException.class, () -> pkg(metadata(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()))));
    }

    @Test
    void sizeLimitAndOverflowRejection() {
        assertThrows(IllegalArgumentException.class, () -> pkg(metadata(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc()),
                new PackageArchive.Entry("big.bin", new byte[OsReleasePackage.MAX_FILE_BYTES + 1]))));
        List<PackageArchive.Entry> tooLarge = new ArrayList<>();
        tooLarge.add(new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()));
        tooLarge.add(new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc()));
        for (int i = 0; i < 17; i++) {
            tooLarge.add(new PackageArchive.Entry("data/f" + i + ".bin",
                    new byte[OsReleasePackage.MAX_FILE_BYTES]));
        }
        assertThrows(IllegalArgumentException.class, () -> pkg(metadata(), tooLarge));
    }

    // ========== Codec ==========

    @Test
    void codecRoundTripIsDeterministic() {
        OsReleasePackage pkg = pkg(metadataBuilder()
                .dependencies(List.of(PackageDependency.of("dep.lib", ">=1.0.0")))
                .build(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc()),
                new PackageArchive.Entry("data/config.txt", "config".getBytes(StandardCharsets.UTF_8))));
        byte[] encoded = OsReleaseCodec.encode(pkg);
        assertArrayEquals(encoded, OsReleaseCodec.encode(pkg));
        OsReleasePackage decoded = OsReleaseCodec.decode(encoded);
        assertEquals(pkg.id(), decoded.id());
        assertEquals(pkg.version(), decoded.version());
        assertEquals(pkg.contentHash(), decoded.contentHash());
        assertEquals(pkg.files().size(), decoded.files().size());
        assertEquals(pkg.metadata().dependencies().stream().map(Object::toString).toList(),
                decoded.metadata().dependencies().stream().map(Object::toString).toList());
        for (int i = 0; i < pkg.files().size(); i++) {
            assertEquals(pkg.files().get(i).path(), decoded.files().get(i).path());
            assertArrayEquals(pkg.files().get(i).content(), decoded.files().get(i).content());
        }
    }

    @Test
    void codecRejectsCorruptionTruncationAndTrailingData() {
        byte[] encoded = OsReleaseCodec.encode(validPackage());
        assertThrows(IllegalArgumentException.class,
                () -> OsReleaseCodec.decode(Arrays.copyOf(encoded, encoded.length - 10)));
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(IllegalArgumentException.class, () -> OsReleaseCodec.decode(trailing));
        byte[] corrupt = encoded.clone();
        corrupt[encoded.length / 2] ^= 0x5A;
        assertThrows(IllegalArgumentException.class, () -> OsReleaseCodec.decode(corrupt));
        assertThrows(IllegalArgumentException.class, () -> OsReleaseCodec.decode(new byte[10]));
        assertThrows(IllegalArgumentException.class, () -> OsReleaseCodec.decode(null));
    }

    // ========== Host validation ==========

    @Test
    void invalidPbcPayloadIsRejected() {
        OsReleasePackage pkg = pkg(metadata(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE,
                        "not-a-pbc".getBytes(StandardCharsets.UTF_8))));
        OsReleaseValidator.ValidationResult result = OsReleaseValidator.validate(pkg, HARDWARE);
        assertFalse(result.valid());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.startsWith("INVALID_PBC")));
    }

    @Test
    void missingKernelEntryPointIsRejected() {
        byte[] noEntry = compilePbc("os5-no-entry", "def other_main():\n    return 0\n");
        OsReleasePackage pkg = pkg(metadata(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, noEntry)));
        OsReleaseValidator.ValidationResult result = OsReleaseValidator.validate(pkg, HARDWARE);
        assertFalse(result.valid());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.startsWith("MISSING_ENTRYPOINT")));
    }

    @Test
    void abiPlatformAndCapabilityCompatibility() {
        OsReleasePackage wrongAbi = pkg(metadataBuilder().abi(99).build(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
        assertTrue(OsReleaseValidator.validate(wrongAbi, HARDWARE).diagnostics().stream()
                .anyMatch(d -> d.startsWith("ABI_INCOMPATIBLE")));
        OsReleasePackage wrongFamily = pkg(metadataBuilder().families(Set.of("OTHER")).build(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
        assertTrue(OsReleaseValidator.validate(wrongFamily, HARDWARE).diagnostics().stream()
                .anyMatch(d -> d.startsWith("PLATFORM_INCOMPATIBLE")));
        OsReleasePackage wrongArch = pkg(metadataBuilder().architectures(Set.of("ARM64")).build(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
        assertTrue(OsReleaseValidator.validate(wrongArch, HARDWARE).diagnostics().stream()
                .anyMatch(d -> d.startsWith("ARCHITECTURE_INCOMPATIBLE")));
        OsReleasePackage extraCapability = pkg(metadataBuilder().capabilities(Set.of("network")).build(),
                List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
        assertTrue(OsReleaseValidator.validate(extraCapability, HARDWARE).diagnostics().stream()
                .anyMatch(d -> d.startsWith("CAPABILITY_DENIED")));
        OsReleasePackage tooMuchRam = pkg(metadataBuilder().minRam(HARDWARE.ramBytes() + 1).build(), List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
        assertTrue(OsReleaseValidator.validate(tooMuchRam, HARDWARE).diagnostics().stream()
                .anyMatch(d -> d.startsWith("RAM_REQUIREMENT_UNMET")));
        OsReleasePackage tooMuchStorage = pkg(metadataBuilder().minStorage(HARDWARE.storageBytes() + 1).build(),
                List.of(
                new PackageArchive.Entry(OsReleasePackage.LOADER_ENTRY_FILE, loaderPbc()),
                new PackageArchive.Entry(OsReleasePackage.KERNEL_ENTRY_FILE, kernelPbc())));
        assertTrue(OsReleaseValidator.validate(tooMuchStorage, HARDWARE).diagnostics().stream()
                .anyMatch(d -> d.startsWith("STORAGE_REQUIREMENT_UNMET")));
    }
}
