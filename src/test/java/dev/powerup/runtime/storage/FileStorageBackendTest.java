package dev.powerup.runtime.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileStorageBackendTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void readWriteReplaceListAndDelete() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        StorageIdentifier first = StorageIdentifier.of("program/a");
        StorageIdentifier second = StorageIdentifier.of("program/b");
        backend.write(first, new byte[] {1, 2, 3});
        backend.write(second, new byte[] {4});
        assertArrayEquals(new byte[] {1, 2, 3}, backend.read(first));
        assertEquals(1, backend.metadata(first).generation());
        backend.atomicReplace(first, new byte[] {9, 8}, 1);
        assertArrayEquals(new byte[] {9, 8}, backend.read(first));
        assertEquals(2, backend.metadata(first).generation());
        assertThrows(StorageException.class, () -> backend.atomicReplace(first, new byte[] {1}, 1));

        List<StorageMetadata> page = backend.list("program", "", null, 1);
        assertEquals(1, page.size());
        assertEquals(first, page.get(0).id());
        List<StorageMetadata> next = backend.list("program", "", first, 1);
        assertEquals(second, next.get(0).id());
        assertTrue(backend.delete(first));
        assertFalse(backend.exists(first));
        assertFalse(backend.delete(first));
    }

    @Test
    void quotaAndIdentifierValidationAreEnforced() {
        StorageProfile profile = new StorageProfile(1_000, 1_000, 100, 1_000, 1_000, 100, 10, 10);
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory, profile);
        StorageIdentifier id = StorageIdentifier.of("program/a");
        backend.write(id, new byte[50]);
        assertThrows(StorageException.class, () -> backend.write(StorageIdentifier.of("program/b"), new byte[50]));
        backend.atomicReplace(id, new byte[10], 1);
        assertEquals(42, backend.quota().usedBytes());
        assertThrows(IllegalArgumentException.class, () -> StorageIdentifier.of("program/../escape"));
        assertThrows(IllegalArgumentException.class, () -> StorageIdentifier.of("internal/secret"));
        assertThrows(StorageException.class, () -> backend.list("program", "../", null, 1));
    }

    @Test
    void interruptedReplacementIsRecoveredWithoutLosingValidData() {
        StorageIdentifier id = StorageIdentifier.of("program/a");
        FileStorageBackend initial = new FileStorageBackend(temporaryDirectory);
        initial.write(id, new byte[] {1});
        StorageFaultInjector interrupted = identifier -> {
            throw new StorageException("INTERRUPTED_WRITE", "simulated interruption", identifier);
        };
        FileStorageBackend failing = new FileStorageBackend(temporaryDirectory, StorageProfile.defaults(), interrupted);
        assertThrows(StorageException.class, () -> failing.atomicReplace(id, new byte[] {2}, 1));
        assertTrue(Files.exists(temporaryDirectory.resolve("backup")));

        FileStorageBackend recovery = new FileStorageBackend(temporaryDirectory);
        recovery.recover();
        assertArrayEquals(new byte[] {2}, recovery.read(id));
        assertEquals(2, recovery.metadata(id).generation());
    }

    @Test
    void abandonedTemporaryRecordIsRecoveredOrDiscardedDeterministically() {
        StorageIdentifier id = StorageIdentifier.of("program/a");
        StorageFaultInjector interrupted = identifier -> {
            throw new StorageException("INTERRUPTED_WRITE", "simulated interruption", identifier);
        };
        FileStorageBackend failing = new FileStorageBackend(temporaryDirectory, StorageProfile.defaults(), interrupted);
        assertThrows(StorageException.class, () -> failing.write(id, new byte[] {7}));
        FileStorageBackend recovery = new FileStorageBackend(temporaryDirectory);
        recovery.recover();
        assertArrayEquals(new byte[] {7}, recovery.read(id));
    }

    @Test
    void symbolicLinksCannotEscapeTheStorageRoot() throws IOException {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        Path outside = temporaryDirectory.resolve("outside.txt");
        Files.write(outside, new byte[] {1, 2, 3});
        Path record = temporaryDirectory.resolve("records/program/a");
        Files.createDirectories(record.getParent());
        Files.createSymbolicLink(record, outside);
        StorageException error = assertThrows(StorageException.class,
                () -> backend.read(StorageIdentifier.of("program/a")));
        assertEquals("INVALID_ID", error.code());
    }

    @Test
    void corruptedRecordIsNotReturnedAsValidData() throws IOException {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        StorageIdentifier id = StorageIdentifier.of("program/a");
        backend.write(id, new byte[] {1, 2, 3});
        Path record;
        try (var paths = Files.walk(temporaryDirectory.resolve("records"))) {
            record = paths.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        byte[] bytes = Files.readAllBytes(record);
        bytes[bytes.length - 1] ^= 1;
        Files.write(record, bytes);
        StorageException error = assertThrows(StorageException.class, () -> backend.read(id));
        assertEquals("CORRUPT_RECORD", error.code());
    }
}
