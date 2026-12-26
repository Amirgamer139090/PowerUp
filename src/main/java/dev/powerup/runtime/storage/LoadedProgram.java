package dev.powerup.runtime.storage;

import dev.powerup.runtime.pbc.PbcModule;
import java.util.Objects;

public record LoadedProgram(StorageIdentifier id, PbcModule module, ProgramMetadata metadata) {
    public LoadedProgram {
        id = Objects.requireNonNull(id, "id");
        module = Objects.requireNonNull(module, "module");
        metadata = Objects.requireNonNull(metadata, "metadata");
    }
}
