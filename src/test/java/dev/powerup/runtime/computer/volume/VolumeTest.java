package dev.powerup.runtime.computer.volume;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.standalone.InMemoryStorageBackend;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** OS-5 logical volume tests: domain, codec, persistence, manager, mount, and access control. */
class VolumeTest {
    private static final UUID COMPUTER = UUID.nameUUIDFromBytes("vol-computer".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_COMPUTER = UUID.nameUUIDFromBytes("vol-other".getBytes(StandardCharsets.UTF_8));
    private static final UUID OWNER = UUID.nameUUIDFromBytes("vol-owner".getBytes(StandardCharsets.UTF_8));
    private static final UUID OTHER_OWNER = UUID.nameUUIDFromBytes("vol-other-owner".getBytes(StandardCharsets.UTF_8));

    private static VolumeManager newManager(StorageBackend backend) {
        return new VolumeManager(backend, COMPUTER);
    }

    private static VolumeRecord createDefault(VolumeManager manager, String id) {
        return manager.createVolume(VolumeId.of(id), VolumeKind.SYSTEM, OWNER, Optional.empty(),
                1_048_576, 0, "/mnt/" + id, false, true, "owner");
    }

    // ========== Domain and codec ==========

    @Test
    void volumeRecordValidationRejectsInvalidMetadata() {
        assertThrows(IllegalArgumentException.class, () -> new VolumeRecord(VolumeId.of("v1"),
                VolumeKind.SYSTEM, COMPUTER, OWNER, Optional.empty(), 99, 1024, 0, "/mnt/v1",
                false, true, "owner", 0, "a".repeat(64), VolumeState.ACTIVE));
        assertThrows(IllegalArgumentException.class, () -> new VolumeRecord(VolumeId.of("v1"),
                VolumeKind.SYSTEM, COMPUTER, OWNER, Optional.empty(), 1, 0, 0, "/mnt/v1",
                false, true, "owner", 0, "a".repeat(64), VolumeState.ACTIVE));
        assertThrows(IllegalArgumentException.class, () -> new VolumeRecord(VolumeId.of("v1"),
                VolumeKind.SYSTEM, COMPUTER, OWNER, Optional.empty(), 1, 1024, 2048, "/mnt/v1",
                false, true, "owner", 0, "a".repeat(64), VolumeState.ACTIVE));
        assertThrows(IllegalArgumentException.class, () -> new VolumeRecord(VolumeId.of("v1"),
                VolumeKind.SYSTEM, COMPUTER, OWNER, Optional.empty(), 1, 1024, 0, "/mnt/../v1",
                false, true, "owner", 0, "a".repeat(64), VolumeState.ACTIVE));
        assertThrows(IllegalArgumentException.class, () -> new VolumeRecord(VolumeId.of("v1"),
                VolumeKind.SYSTEM, COMPUTER, OWNER, Optional.empty(), 1, 1024, 0, "/mnt/v1",
                false, true, "owner", 0, "not-a-hash", VolumeState.ACTIVE));
    }

    @Test
    void catalogSerializationIsDeterministicAndRoundTrips() {
        VolumeCatalog catalog = new VolumeCatalog(7, List.of(
                record("zeta", 2), record("alpha", 1)));
        byte[] encoded = VolumeCatalogCodec.encode(catalog);
        assertArrayEquals(encoded, VolumeCatalogCodec.encode(catalog));
        assertEquals(catalog, VolumeCatalogCodec.decode(encoded));
        assertEquals(List.of("alpha", "zeta"),
                catalog.volumes().stream().map(v -> v.volumeId().value()).toList());
    }

    private static VolumeRecord record(String id, long sequence) {
        return new VolumeRecord(VolumeId.of(id), VolumeKind.SYSTEM, COMPUTER, OWNER, Optional.empty(),
                1, 1_048_576, 0, "/mnt/" + id, false, true, "owner", sequence, "a".repeat(64),
                VolumeState.ACTIVE);
    }

    @Test
    void codecRejectsCorruptionTruncationAndTrailingData() {
        byte[] encoded = VolumeCatalogCodec.encode(new VolumeCatalog(1, List.of(record("alpha", 1))));
        assertThrows(IllegalArgumentException.class,
                () -> VolumeCatalogCodec.decode(Arrays.copyOf(encoded, encoded.length - 10)));
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(IllegalArgumentException.class, () -> VolumeCatalogCodec.decode(trailing));
        byte[] corrupt = encoded.clone();
        corrupt[20] ^= 0x5A;
        assertThrows(IllegalArgumentException.class, () -> VolumeCatalogCodec.decode(corrupt));
        assertThrows(IllegalArgumentException.class, () -> VolumeCatalogCodec.decode(new byte[10]));
        assertThrows(IllegalArgumentException.class, () -> VolumeCatalogCodec.decode(null));
    }

    @Test
    void catalogRejectsDuplicateVolumeIds() {
        assertThrows(IllegalArgumentException.class, () -> new VolumeCatalog(1,
                List.of(record("alpha", 1), record("alpha", 2))));
    }

    // ========== Persistence ==========

    @Test
    void persistenceAndReloadRoundTrip() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        VolumeManager reloaded = newManager(backend);
        assertEquals(1, reloaded.listVolumes().size());
        assertEquals(VolumeId.of("alpha"), reloaded.listVolumes().get(0).volumeId());
        assertEquals(1, reloaded.catalog().generation());
    }

    @Test
    void missingCatalogIsExplicitNotEmptyValid() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeCatalogStorage storage = new VolumeCatalogStorage(backend);
        assertEquals(VolumeCatalogStorage.CatalogLoadResult.Status.MISSING, storage.load().status());
        assertEquals(0, storage.currentGeneration());
    }

    @Test
    void corruptAndTruncatedCatalogAreExplicit() {
        StorageBackend garbageBackend = new InMemoryStorageBackend();
        VolumeCatalogStorage garbageStorage = new VolumeCatalogStorage(garbageBackend);
        garbageBackend.write(VolumeCatalogStorage.CATALOG_RECORD, new byte[]{1, 2, 3});
        assertEquals(VolumeCatalogStorage.CatalogLoadResult.Status.CORRUPT, garbageStorage.load().status());
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeCatalogStorage storage = new VolumeCatalogStorage(backend);
        VolumeCatalog valid = new VolumeCatalog(1, List.of(record("alpha", 1)));
        assertTrue(storage.store(valid, 0).stored());
        byte[] encoded = backend.read(VolumeCatalogStorage.CATALOG_RECORD);
        backend.atomicReplace(VolumeCatalogStorage.CATALOG_RECORD,
                Arrays.copyOf(encoded, encoded.length - 8), 1);
        assertEquals(VolumeCatalogStorage.CatalogLoadResult.Status.CORRUPT, storage.load().status());
    }

    @Test
    void generationConflictIsRejectedAndPreviousCatalogPreserved() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeCatalogStorage storage = new VolumeCatalogStorage(backend);
        VolumeCatalog first = new VolumeCatalog(1, List.of(record("alpha", 1)));
        assertTrue(storage.store(first, 0).stored());
        VolumeCatalog second = new VolumeCatalog(2, List.of(record("alpha", 1), record("beta", 2)));
        var conflict = storage.store(second, 0);
        assertFalse(conflict.stored());
        assertEquals(first, storage.load().catalog().orElseThrow());
        assertTrue(storage.store(second, 1).stored());
        assertEquals(second, storage.load().catalog().orElseThrow());
    }

    // ========== Manager ==========

    @Test
    void creationAgainstRealBackingStorage() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        VolumeRecord record = createDefault(manager, "alpha");
        assertEquals(VolumeState.ACTIVE, record.state());
        assertEquals(COMPUTER, record.computerId());
        assertEquals(OWNER, record.ownerId());
        assertTrue(backend.exists(StorageIdentifier.of("data", "volumes/alpha/volume.meta")));
        assertEquals(1, manager.listVolumes().size());
        assertTrue(manager.usedBytes(VolumeId.of("alpha")) > 0); // namespace marker accounted
    }

    @Test
    void capacityAndDuplicateValidation() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        long backendQuota = backend.quota().quotaBytes();
        assertThrows(VolumeException.class, () -> manager.createVolume(VolumeId.of("too-big"),
                VolumeKind.SYSTEM, OWNER, Optional.empty(), backendQuota + 1, 0, "/mnt/x",
                false, true, "owner"));
        createDefault(manager, "alpha");
        VolumeException duplicate = assertThrows(VolumeException.class, () -> createDefault(manager, "alpha"));
        assertEquals("DUPLICATE_VOLUME", duplicate.code());
        assertEquals(1, manager.listVolumes().size());
    }

    @Test
    void namespaceConflictRollsBackWithoutPartialVolume() {
        StorageBackend backend = new InMemoryStorageBackend();
        backend.write(StorageIdentifier.of("data", "volumes/alpha/volume.meta"), new byte[]{1});
        VolumeManager manager = newManager(backend);
        assertThrows(VolumeException.class, () -> createDefault(manager, "alpha"));
        assertTrue(manager.listVolumes().isEmpty());
    }

    @Test
    void removalMarksTombstoneAndFreesNamespace() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        assertTrue(manager.removeVolume(VolumeId.of("alpha")));
        assertTrue(manager.volume(VolumeId.of("alpha")).isEmpty());
        assertFalse(backend.exists(StorageIdentifier.of("data", "volumes/alpha/volume.meta")));
        assertFalse(manager.removeVolume(VolumeId.of("alpha")));
    }

    // ========== Mount and access control ==========

    private static VolumeAccessController newAccess(StorageBackend backend, VolumeManager manager) {
        return new VolumeAccessController(manager, backend);
    }

    @Test
    void mountReadWriteLifecycle() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        VolumeAccessController access = newAccess(backend, manager);
        VolumeMount mount = access.mount(VolumeId.of("alpha"), COMPUTER, OWNER, VolumeAccessMode.READ_WRITE);
        assertTrue(mount.isActive());
        access.write(mount, "data/file.txt", "hello".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), access.read(mount, "data/file.txt"));
        assertTrue(access.exists(mount, "data/file.txt"));
        assertEquals(1, access.list(mount, "data").size());
        VolumeMount unmounted = access.unmount(mount);
        assertEquals(MountState.UNMOUNTED, unmounted.state());
        assertThrows(VolumeException.class, () -> access.read(unmounted, "data/file.txt"));
        assertThrows(VolumeException.class, () -> access.read(mount, "data/file.txt"));
    }

    @Test
    void crossComputerAndOwnershipIsolation() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        VolumeAccessController access = newAccess(backend, manager);
        VolumeException cross = assertThrows(VolumeException.class,
                () -> access.mount(VolumeId.of("alpha"), OTHER_COMPUTER, OWNER, VolumeAccessMode.READ_ONLY));
        assertEquals("CROSS_COMPUTER_DENIED", cross.code());
        VolumeException owner = assertThrows(VolumeException.class,
                () -> access.mount(VolumeId.of("alpha"), COMPUTER, OTHER_OWNER, VolumeAccessMode.READ_ONLY));
        assertEquals("OWNER_DENIED", owner.code());
    }

    @Test
    void pathTraversalIsRejected() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        VolumeAccessController access = newAccess(backend, manager);
        VolumeMount mount = access.mount(VolumeId.of("alpha"), COMPUTER, OWNER, VolumeAccessMode.READ_WRITE);
        for (String evil : List.of("../escape", "/absolute", "a/../../b", "a//b", "a/./b")) {
            assertThrows(VolumeException.class, () -> access.write(mount, evil, new byte[]{1}),
                    "path should be rejected: " + evil);
        }
        assertThrows(VolumeException.class, () -> access.read(mount, "../escape"));
    }

    @Test
    void readOnlyEnforcement() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        manager.createVolume(VolumeId.of("ro"), VolumeKind.DATA, OWNER, Optional.empty(),
                1_048_576, 0, "/mnt/ro", true, false, "owner");
        VolumeAccessController access = newAccess(backend, manager);
        assertThrows(VolumeException.class, () -> access.mount(VolumeId.of("ro"), COMPUTER, OWNER,
                VolumeAccessMode.READ_WRITE));
        VolumeMount mount = access.mount(VolumeId.of("ro"), COMPUTER, OWNER, VolumeAccessMode.READ_ONLY);
        assertEquals(VolumeAccessMode.READ_ONLY, mount.accessMode());
        VolumeException write = assertThrows(VolumeException.class,
                () -> access.write(mount, "file.txt", new byte[]{1}));
        assertEquals("READ_ONLY_MOUNT", write.code());
    }

    @Test
    void staleMountAfterCatalogGenerationChange() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        VolumeAccessController access = newAccess(backend, manager);
        VolumeMount mount = access.mount(VolumeId.of("alpha"), COMPUTER, OWNER, VolumeAccessMode.READ_WRITE);
        access.write(mount, "file.txt", new byte[]{1});
        createDefault(manager, "beta"); // catalog generation change invalidates the mount
        VolumeException stale = assertThrows(VolumeException.class,
                () -> access.read(mount, "file.txt"));
        assertEquals("STALE_MOUNT", stale.code());
    }

    @Test
    void removedVolumeGrantsNoAccess() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        createDefault(manager, "alpha");
        VolumeAccessController access = newAccess(backend, manager);
        VolumeMount mount = access.mount(VolumeId.of("alpha"), COMPUTER, OWNER, VolumeAccessMode.READ_WRITE);
        manager.removeVolume(VolumeId.of("alpha"));
        assertThrows(VolumeException.class, () -> access.read(mount, "file.txt"));
    }

    @Test
    void capacityExhaustionIsEnforcedOnWrites() {
        StorageBackend backend = new InMemoryStorageBackend();
        VolumeManager manager = newManager(backend);
        manager.createVolume(VolumeId.of("small"), VolumeKind.DATA, OWNER, Optional.empty(),
                1_048_576, 1_000, "/mnt/small", false, false, "owner");
        VolumeAccessController access = newAccess(backend, manager);
        VolumeMount mount = access.mount(VolumeId.of("small"), COMPUTER, OWNER, VolumeAccessMode.READ_WRITE);
        access.write(mount, "a.bin", new byte[500]);
        assertThrows(VolumeException.class, () -> access.write(mount, "b.bin", new byte[600]));
    }
}
