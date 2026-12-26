package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.storage.PersistentDataCodec;
import dev.powerup.runtime.storage.PersistentDataProfile;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageProfile;
import org.junit.jupiter.api.Test;

class ComputerStorageBackendTest {
    @Test
    void serializationPreservesValuesGenerationsAndAtomicReplacement() {
        ComputerStorageBackend backend = new ComputerStorageBackend(StorageProfile.defaults());
        StorageIdentifier id = StorageIdentifier.of("data", "program-a/state");
        byte[] encoded = PersistentDataCodec.encode(new ValueRuntime().integer(42), PersistentDataProfile.defaults())
                .valueOrThrow();
        backend.write(id, encoded);
        long generation = backend.metadata(id).generation();
        ComputerStorageBackend restored = ComputerStorageBackend.deserialize(backend.serialize(),
                StorageProfile.defaults());
        var decoded = PersistentDataCodec.decode(restored.read(id),
                new ValueRuntime(new ResourceAccounting(PersistentDataProfile.defaults().maxMemoryBytes(),
                        PersistentDataProfile.defaults().maxCollectionElements())), PersistentDataProfile.defaults());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertEquals(42, ((dev.powerup.runtime.IntValue) decoded.valueOrThrow()).value());
        assertEquals(generation, restored.metadata(id).generation());
        restored.atomicReplace(id, PersistentDataCodec.encode(new ValueRuntime().integer(7),
                PersistentDataProfile.defaults()).valueOrThrow(), generation);
        assertEquals(generation + 1, restored.metadata(id).generation());
        assertThrows(StorageException.class, () -> restored.atomicReplace(id, encoded, generation));
    }

    @Test
    void quotasAndCorruptionAreRejected() {
        StorageProfile profile = new StorageProfile(128, 128, 128, 128, 128, 100, 10, 10);
        ComputerStorageBackend backend = new ComputerStorageBackend(profile);
        backend.write(StorageIdentifier.of("data", "a"), new byte[50]);
        assertThrows(StorageException.class, () -> backend.write(StorageIdentifier.of("data", "b"), new byte[50]));
        byte[] serialized = backend.serialize();
        serialized[serialized.length - 1] ^= 1;
        assertThrows(StorageException.class, () -> ComputerStorageBackend.deserialize(serialized, profile));
    }

    @Test
    void listingIsBoundedAndSorted() {
        ComputerStorageBackend backend = new ComputerStorageBackend(StorageProfile.defaults());
        backend.write(StorageIdentifier.of("data", "program-a/b"), new byte[]{1});
        backend.write(StorageIdentifier.of("data", "program-a/a"), new byte[]{2});
        assertEquals(2, backend.list("data", "program-a", null, 2).size());
        assertEquals("program-a/a", backend.list("data", "program-a", null, 2).get(0).id().path());
        assertThrows(StorageException.class, () -> backend.list("data", "../escape", null, 2));
        assertThrows(StorageException.class, () -> backend.list("data", "program-a", null, 0));
        assertTrue(backend.exists(StorageIdentifier.of("data", "program-a/a")));
    }
}
