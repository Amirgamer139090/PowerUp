package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.integration.neoforge.ComputerStorageBackend;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageProfile;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SourceProgramManagerTest {
    @Test
    void sourceCrudStaleRevisionsAndPersistenceWork() {
        ComputerStorageBackend backend = new ComputerStorageBackend(StorageProfile.defaults());
        SourceProgramManager manager = manager(backend);
        long revision = manager.create("/programs/demo.pys", "def main():\n    return 1\n");
        assertEquals("def main():\n    return 1\n", manager.read("/programs/demo.pys"));
        assertEquals(1, manager.list().size());
        assertThrows(StorageException.class, () -> manager.save("/programs/demo.pys", "changed", revision - 1));
        long saved = manager.save("/programs/demo.pys", "def main():\n    return 2\n", revision);
        assertTrue(saved > revision);
        SourceFileInfo renamed = manager.rename("/programs/demo.pys", "/programs/renamed.pys", saved);
        assertEquals("renamed", renamed.programId());
        ComputerStorageBackend restoredBackend = ComputerStorageBackend.deserialize(backend.serialize(),
                StorageProfile.defaults());
        SourceProgramManager restored = manager(restoredBackend);
        assertEquals("def main():\n    return 2\n", restored.read("/programs/renamed.pys"));
        restored.delete("/programs/renamed.pys", renamed.revision());
        assertTrue(restored.list().isEmpty());
    }

    @Test
    void failedCompilationPreservesPreviousVerifiedArtifact() {
        ComputerStorageBackend backend = new ComputerStorageBackend(StorageProfile.defaults());
        SourceProgramManager manager = manager(backend);
        ComputerFileSystem files = new ComputerFileSystem(backend, StorageProfile.defaults(),
                new ProgramRepository(backend, PbcVerificationProfile.defaults()));
        long sourceRevision = manager.create("/programs/demo.pys", "def main():\n    return 42\n");
        SourceCompilationResult compiled = manager.compile("/programs/demo.pys", sourceRevision, -1);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        byte[] previous = files.read("/programs/demo.pbc");
        long invalidSource = manager.save("/programs/demo.pys", "try:\n    pass\nexcept Missing:\n    pass\n",
                compiled.sourceRevision());
        SourceCompilationResult failed = manager.compile("/programs/demo.pys", invalidSource,
                compiled.programRevision());
        assertFalse(failed.success());
        assertEquals(SourceDiagnostic.Stage.RESOLVER, failed.diagnostics().getFirst().stage());
        assertArrayEquals(previous, files.read("/programs/demo.pbc"));
        assertThrows(StorageException.class, () -> manager.compile("/programs/demo.pys", sourceRevision,
                compiled.programRevision()));
    }

    @Test
    void sourceFileCountIsBounded() {
        ComputerStorageBackend backend = new ComputerStorageBackend(StorageProfile.defaults());
        SourceProgramManager manager = manager(backend);
        for (int index = 0; index < SourceEditorLimits.MAX_FILES; index++) {
            manager.create("/programs/p" + index + ".pys", "");
        }
        assertEquals(SourceEditorLimits.MAX_FILES, manager.list().size());
        assertThrows(StorageException.class, () -> manager.create("/programs/overflow.pys", ""));
    }

    @Test
    void hardwareInstructionLimitsAreAppliedDuringCompilation() {
        ComputerStorageBackend backend = new ComputerStorageBackend(StorageProfile.defaults());
        ComputerHardwareProfile hardware = new ComputerHardwareProfile(100, 1_024, 1_024, 1, 10, 100,
                1_000, 1_000, Set.of(Capability.SYSTEM, Capability.TIME, Capability.ENERGY, Capability.STORAGE));
        StorageProfile profile = StorageProfile.defaults();
        SourceProgramManager manager = new SourceProgramManager(new ComputerFileSystem(backend, profile,
                new ProgramRepository(backend, PbcVerificationProfile.defaults())), hardware);
        StringBuilder source = new StringBuilder("def main():\n    x = 0\n");
        for (int index = 0; index < 150; index++) {
            source.append("    x = x + 1\n");
        }
        source.append("    return x\n");
        long revision = manager.create("/programs/large.pys", source.toString());
        SourceCompilationResult result = manager.compile("/programs/large.pys", revision, -1);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.stage() == SourceDiagnostic.Stage.COMPILER
                || diagnostic.stage() == SourceDiagnostic.Stage.VERIFIER));
        assertEquals(-1, manager.compiledRevision("/programs/large.pys"));
    }

    private static SourceProgramManager manager(ComputerStorageBackend backend) {
        StorageProfile profile = StorageProfile.defaults();
        return new SourceProgramManager(new ComputerFileSystem(backend, profile,
                new ProgramRepository(backend, PbcVerificationProfile.defaults())));
    }
}
