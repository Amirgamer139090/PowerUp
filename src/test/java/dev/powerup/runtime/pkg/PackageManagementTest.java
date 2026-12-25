package dev.powerup.runtime.pkg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.PackageModuleLoader;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageManagementTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void semanticVersionsAndConstraintsAreStrictAndDeterministic() {
        SemanticVersion release = SemanticVersion.parse("1.2.3");
        assertTrue(SemanticVersion.parse("1.2.3-alpha.2").compareTo(SemanticVersion.parse("1.2.3-alpha.10")) < 0);
        assertTrue(SemanticVersion.parse("1.2.3-alpha").compareTo(SemanticVersion.parse("1.2.3")) < 0);
        assertEquals(0, SemanticVersion.parse("1.2.3+one").compareTo(SemanticVersion.parse("1.2.3+two")));
        assertTrue(VersionConstraint.parse(">=1.0.0 <2.0.0").matches(release));
        assertFalse(VersionConstraint.parse(">=1.0.0 <2.0.0").matches(SemanticVersion.parse("2.0.0")));
        assertTrue(VersionConstraint.parse("^1.2.3").matches(SemanticVersion.parse("1.9.0")));
        assertFalse(VersionConstraint.parse("^1.2.3").matches(SemanticVersion.parse("2.0.0")));
        assertTrue(VersionConstraint.parse("1.2.x").matches(SemanticVersion.parse("1.2.9")));
        assertThrows(IllegalArgumentException.class, () -> SemanticVersion.parse("01.2.3"));
        assertThrows(IllegalArgumentException.class, () -> SemanticVersion.parse("1.2.3-01"));
        assertThrows(IllegalArgumentException.class, () -> VersionConstraint.parse(">=1.0.0 <<2.0.0"));
    }

    @Test
    void archiveCodecIsDeterministicAndRejectsCorruptionAndTraversal() {
        PackageArchive archive = archive("demo", "1.0.0", List.of());
        byte[] encoded = archive.content();
        assertArrayEquals(encoded, PackageArchiveCodec.decode(encoded).content());
        assertEquals(archive.hash(), PackageArchiveCodec.decode(encoded).hash());
        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 1] ^= 1;
        assertThrows(PackageException.class, () -> PackageArchiveCodec.decode(corrupted));
        assertThrows(IllegalArgumentException.class, () -> new PackageArchive.Entry("../escape.pu", bytes("x")));
        assertThrows(IllegalArgumentException.class, () -> new PackageArchive.Entry("/absolute.pu", bytes("x")));
        assertThrows(IllegalArgumentException.class, () -> new PackageArchive(archive.manifest(),
                List.of(archive.entries().getFirst(), archive.entries().getFirst())));
    }

    @Test
    void manifestCodecRejectsUnknownDuplicateAndProtectedMetadata() {
        PackageArchive archive = archive("demo", "1.0.0", List.of());
        byte[] encoded = PackageManifestCodec.encode(archive.manifest());
        String json = new String(encoded, StandardCharsets.UTF_8);
        assertThrows(PackageException.class,
                () -> PackageManifestCodec.decode((json + "x").getBytes(StandardCharsets.UTF_8)));
        String duplicate = json.replace("\"name\":\"demo\"", "\"name\":\"demo\",\"name\":\"other\"");
        assertThrows(PackageException.class, () -> PackageManifestCodec.decode(duplicate.getBytes(StandardCharsets.UTF_8)));
        String unknown = json.replace("\"format\":1", "\"format\":1,\"unexpected\":true");
        assertThrows(PackageException.class, () -> PackageManifestCodec.decode(unknown.getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> new PackageManifest(PackageId.of("demo"), "demo",
                SemanticVersion.parse("1.0.0"), "d", "m", "demo", 1, runtime(), List.of(), List.of("math"), Map.of()));
    }

    @Test
    void resolverHandlesTransitiveSelectionMissingConflictsAndCycles() {
        PackageArchive base1 = archive("base", "1.0.0", List.of());
        PackageArchive base2 = archive("base", "1.9.0", List.of());
        PackageArchive base3 = archive("base", "2.0.0", List.of());
        PackageArchive lib = archive("lib", "2.5.0", List.of(PackageDependency.of("base", "^1.0.0")));
        PackageArchive app = archive("app", "1.0.0", List.of(PackageDependency.of("lib", ">=2.0.0 <3.0.0")));
        PackageResolver resolver = new PackageResolver(PackageLimits.defaults());
        List<PackageCandidate> candidates = candidates(base1, base2, base3, lib, app);
        List<PackageCandidate> resolved = resolver.resolve(PackageId.of("app"), VersionConstraint.any(), candidates);
        assertEquals("2.5.0", version(resolved, "lib"));
        assertEquals("1.9.0", version(resolved, "base"));
        assertThrows(PackageException.class, () -> resolver.resolve(PackageId.of("missing"), VersionConstraint.any(), candidates));
        PackageArchive conflict = archive("conflict", "1.0.0",
                List.of(PackageDependency.of("base", ">=3.0.0")));
        assertThrows(PackageException.class, () -> resolver.resolve(PackageId.of("conflict"), VersionConstraint.any(),
                candidates(conflict, base1)));
        PackageArchive cycleA = archive("cycleA", "1.0.0", List.of(PackageDependency.of("cycleB", "*")));
        PackageArchive cycleB = archive("cycleB", "1.0.0", List.of(PackageDependency.of("cycleA", "*")));
        PackageException cycle = assertThrows(PackageException.class,
                () -> resolver.resolve(PackageId.of("cycleA"), VersionConstraint.any(), candidates(cycleA, cycleB)));
        assertEquals("PACKAGE_DEPENDENCY_CYCLE", cycle.code());
    }

    @Test
    void resolverAcceptsDiamondDependenciesWithoutFalseCycles() {
        PackageArchive base = archive("base", "1.0.0", List.of());
        PackageArchive left = archive("left", "1.0.0", List.of(PackageDependency.of("base", "*")));
        PackageArchive right = archive("right", "1.0.0", List.of(PackageDependency.of("base", "*")));
        PackageArchive root = archive("root", "1.0.0", List.of(PackageDependency.of("left", "*"),
                PackageDependency.of("right", "*")));
        List<PackageCandidate> resolved = new PackageResolver(PackageLimits.defaults()).resolve(PackageId.of("root"),
                VersionConstraint.any(), candidates(base, left, right, root));
        assertEquals(4, resolved.size());
    }

    @Test
    void resolverEnforcesWorkAndDepthLimits() {
        PackageArchive a = archive("a", "1.0.0", List.of(PackageDependency.of("b", "*")));
        PackageArchive b = archive("b", "1.0.0", List.of(PackageDependency.of("c", "*")));
        PackageArchive c = archive("c", "1.0.0", List.of());
        PackageLimits shallow = new PackageLimits(1_048_576, 262_144, 65_536, 128, 32, 1, 10_000, 256,
                262_144, 2_097_152, 1_048_576, 128, 64, 1_024);
        assertThrows(PackageException.class, () -> new PackageResolver(shallow).resolve(PackageId.of("a"),
                VersionConstraint.any(), candidates(a, b, c)));
        PackageLimits noWork = new PackageLimits(1_048_576, 262_144, 65_536, 128, 32, 16, 1, 256,
                262_144, 2_097_152, 1_048_576, 128, 64, 1_024);
        assertThrows(PackageException.class, () -> new PackageResolver(noWork).resolve(PackageId.of("a"),
                VersionConstraint.any(), candidates(a, b, c)));
    }

    @Test
    void managerInstallsUpgradesRemovesAndReinstallsExactLockfile() {
        PackageArchive one = archive("demo", "1.0.0", List.of());
        PackageArchive two = archive("demo", "2.0.0", List.of());
        PackageManager manager = manager(one, two);
        manager.install("demo", ">=1.0.0 <2.0.0");
        assertEquals("1.0.0", manager.inspect("demo").manifest().version().toString());
        manager.install("demo", ">=2.0.0");
        assertEquals("2.0.0", manager.inspect("demo").manifest().version().toString());
        PackageLockfile lockfile = manager.lockfile();
        byte[] encoded = PackageLockfileCodec.encode(lockfile);
        assertEquals(lockfile.packages().getFirst().archiveHash(),
                PackageLockfileCodec.decode(encoded).packages().getFirst().archiveHash());
        manager.remove("demo");
        assertTrue(manager.list().isEmpty());
        manager.installLocked(PackageLockfileCodec.decode(encoded));
        assertEquals("2.0.0", manager.inspect("demo").manifest().version().toString());
        assertTrue(manager.verify("demo"));
    }

    @Test
    void managerRejectsUnsafeRemovalAndMissingLockedContent() {
        PackageArchive base = archive("base", "1.0.0", List.of());
        PackageArchive app = archive("app", "1.0.0", List.of(PackageDependency.of("base", "*")));
        PackageManager manager = manager(base, app);
        manager.install("app", "*");
        assertThrows(PackageException.class, () -> manager.remove("base"));
        PackageLockfile lockfile = manager.lockfile();
        manager.remove("app");
        manager.remove("base");
        PackageArchive modified = new PackageArchive(base.manifest().withIntegrity(Map.of()),
                List.of(new PackageArchive.Entry("base.pu", bytes("def answer():\n    return 43\nexport answer\n"))));
        PackageManager modifiedManager = manager(app, modified);
        assertThrows(PackageException.class, () -> modifiedManager.installLocked(lockfile));
    }

    @Test
    void vfsSourceLoadsOfflineArchives() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        ComputerFileSystem files = files(backend, StorageProfile.defaults());
        files.createDirectory("/data/source");
        PackageArchive archive = archive("demo", "1.0.0", List.of());
        files.write("/data/source/demo.pkg", archive.content());
        PackageManager manager = new PackageManager(files, PackageLimits.defaults(), RuntimeCompatibility.current(),
                List.of(new VfsPackageSource("vfs", files, "/data/source")));
        manager.install("demo", "*");
        assertEquals("1.0.0", manager.inspect("demo").manifest().version().toString());
    }

    @Test
    void interruptedInstallRecoversPreviousDatabase() {
        PackageArchive one = archive("demo", "1.0.0", List.of());
        PackageArchive two = archive("demo", "2.0.0", List.of());
        boolean[] failWrites = {false};
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, StorageProfile.defaults(), id -> {
            if (failWrites[0]) {
                failWrites[0] = false;
                throw new StorageException("INTERRUPTED_WRITE", "injected interruption");
            }
        });
        ComputerFileSystem files = files(backend, StorageProfile.defaults());
        PackageManager manager = new PackageManager(files, PackageLimits.defaults(), RuntimeCompatibility.current(),
                List.of(new LocalPackageSource("test", List.of(one, two))));
        manager.install(one);
        failWrites[0] = true;
        assertThrows(RuntimeException.class, () -> manager.install(two));
        failWrites[0] = false;
        manager.recover();
        assertEquals("1.0.0", manager.inspect("demo").manifest().version().toString());
    }

    @Test
    void storageQuotaFailureDoesNotPublishPartialPackage() {
        StorageProfile profile = new StorageProfile(4_096, 4_096, 4_096, 4_096, 4_096, 200, 32, 32);
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, profile);
        ComputerFileSystem files = files(backend, profile);
        PackageManager manager = new PackageManager(files);
        assertThrows(RuntimeException.class, () -> manager.install(archive("demo", "1.0.0", List.of())));
        assertFalse(files.exists(PackageManager.DATABASE_PATH));
    }

    @Test
    void actualVmImportsInstalledPackageAndProtectsStandardNames() {
        PackageArchive archive = archive("demo", "1.0.0", List.of());
        PackageManager manager = manager(archive);
        manager.install(archive);
        PbcModule main = compile("import demo\nresult = demo.answer()\n");
        VmSessionCreationResult created = VirtualMachine.createSession(main, VmExecutionProfile.defaults(), null, null,
                null, null, new PackageModuleLoader(manager));
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        VmExecutionSession session = created.sessionOrThrow();
        VmExecutionResult result = session.runSlice(10_000).result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        session.release();
        assertThrows(PackageException.class, () -> manager.module("math"));
    }

    @Test
    void archiveAndResolverLimitsAreEnforced() {
        PackageLimits smallFiles = new PackageLimits(1_048_576, 8, 65_536, 128, 32, 16, 10_000, 256,
                262_144, 2_097_152, 1_048_576, 128, 64, 1_024);
        assertThrows(PackageException.class, () -> PackageArchiveCodec.encode(archive("demo", "1.0.0", List.of()), smallFiles));
        PackageArchive archive = archive("demo", "1.0.0", List.of());
        PackageArchive ambiguous = new PackageArchive(archive.manifest().withIntegrity(Map.of()),
                List.of(new PackageArchive.Entry(archive.entries().getFirst().path(), bytes("different"))));
        assertThrows(PackageException.class, () -> new PackageResolver(PackageLimits.defaults()).resolve(
                PackageId.of("demo"), VersionConstraint.any(), candidates(archive, ambiguous)));
    }

    private PackageManager manager(PackageArchive... archives) {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        ComputerFileSystem files = files(backend, StorageProfile.defaults());
        return new PackageManager(files, PackageLimits.defaults(), RuntimeCompatibility.current(),
                List.of(new LocalPackageSource("test", List.of(archives))));
    }

    private static ComputerFileSystem files(FileStorageBackend backend, StorageProfile profile) {
        return new ComputerFileSystem(backend, profile, new ProgramRepository(backend, PbcVerificationProfile.defaults()));
    }

    private static PackageArchive archive(String id, String version, List<PackageDependency> dependencies) {
        PackageManifest manifest = new PackageManifest(PackageId.of(id), id, SemanticVersion.parse(version), "description",
                "maintainer", id, PackageManifest.FORMAT_VERSION, runtime(), dependencies, List.of(id), Map.of());
        String source = "def answer():\n    return 42\nexport answer\n";
        return new PackageArchive(manifest, List.of(new PackageArchive.Entry(PackageId.module(id).path() + ".pu",
                bytes(source))));
    }

    private static RuntimeCompatibility runtime() {
        return new RuntimeCompatibility(1, 0, SemanticVersion.parse("0.1.0"), SemanticVersion.parse("1.0.0"));
    }

    private static List<PackageCandidate> candidates(PackageArchive... archives) {
        List<PackageCandidate> result = new ArrayList<>();
        for (PackageArchive archive : archives) {
            result.add(new PackageCandidate(archive, "test"));
        }
        return result;
    }

    private static String version(List<PackageCandidate> candidates, String id) {
        for (PackageCandidate candidate : candidates) {
            if (candidate.archive().manifest().id().value().equals(id)) {
                return candidate.archive().manifest().version().toString();
            }
        }
        return null;
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

}
