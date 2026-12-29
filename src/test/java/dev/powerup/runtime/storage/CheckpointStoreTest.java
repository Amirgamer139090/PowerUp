package dev.powerup.runtime.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CheckpointStoreTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void checkpointRecordsUseAtomicStorageAndBoundedListing() {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        CheckpointStore store = new CheckpointStore(backend, StorageProfile.defaults());
        StorageIdentifier id = StorageIdentifier.of("checkpoint/task-1");
        store.write(id, new byte[] {1, 2, 3});
        assertArrayEquals(new byte[] {1, 2, 3}, store.read(id));
        store.replace(id, new byte[] {4, 5}, 1);
        assertArrayEquals(new byte[] {4, 5}, store.read(id));
        assertEquals(2, store.metadata(id).generation());
        assertEquals(1, store.list("", null, 1).size());
        assertTrue(store.delete(id));
    }

    @Test
    void checkpointSizeAndNamespaceAreValidated() {
        StorageProfile profile = new StorageProfile(100, 10, 100, 100, 100, 1_000, 10, 10);
        CheckpointStore store = new CheckpointStore(new FileStorageBackend(temporaryDirectory, profile), profile);
        assertThrows(StorageException.class,
                () -> store.write(StorageIdentifier.of("checkpoint/large"), new byte[11]));
        assertThrows(StorageException.class,
                () -> store.write(StorageIdentifier.of("program/not-checkpoint"), new byte[1]));
    }
}
