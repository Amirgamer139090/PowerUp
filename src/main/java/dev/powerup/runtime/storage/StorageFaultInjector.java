package dev.powerup.runtime.storage;

@FunctionalInterface
public interface StorageFaultInjector {
    void beforePublish(StorageIdentifier id);

    default void beforeBackup(StorageIdentifier id) {
    }
}
