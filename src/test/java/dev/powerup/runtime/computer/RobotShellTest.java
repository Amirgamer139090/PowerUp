package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.robot.RobotComputerService;
import dev.powerup.runtime.robot.RobotProgramResult;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageProfile;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RobotShellTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void robotCommandsUseAuthenticatedOwnerAndBoundedServiceCalls() {
        RecordingService service = new RecordingService();
        ComputerShell shell = shell(service);
        UUID owner = UUID.randomUUID();
        assertTrue(shell.execute("robot assign robot-1 program-1", "/", owner).success());
        assertTrue(shell.execute("robot start robot-1", "/", owner).success());
        assertTrue(shell.execute("robot pause robot-1", "/", owner).success());
        assertTrue(shell.execute("robot resume robot-1", "/", owner).success());
        assertTrue(shell.execute("robot stop robot-1", "/", owner).success());
        assertTrue(shell.execute("robot status robot-1", "/", owner).success());
        assertTrue(shell.execute("robot list", "/", owner).success());
        assertEquals(owner, service.owner);
        assertEquals(List.of("assign", "start", "pause", "resume", "stop", "status", "list"), service.calls);
        assertFalse(shell.execute("robot start robot-1", "/").success());
        assertFalse(shell.execute("robot unknown robot-1", "/", owner).success());
    }

    private ComputerShell shell(RobotComputerService service) {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        return new ComputerShell(new ComputerFileSystem(backend, StorageProfile.defaults(),
                new ProgramRepository(backend, PbcVerificationProfile.defaults())), null, null, () -> service);
    }

    private static final class RecordingService implements RobotComputerService {
        private final List<String> calls = new ArrayList<>();
        private UUID owner;

        @Override
        public List<String> list(UUID owner) {
            record(owner, "list");
            return List.of("robot-1");
        }

        @Override
        public RobotProgramResult assign(UUID owner, String robotId, String programId) {
            record(owner, "assign");
            return RobotProgramResult.ok("assigned");
        }

        @Override
        public RobotProgramResult start(UUID owner, String robotId) {
            return record(owner, "start");
        }

        @Override
        public RobotProgramResult stop(UUID owner, String robotId) {
            return record(owner, "stop");
        }

        @Override
        public RobotProgramResult pause(UUID owner, String robotId) {
            return record(owner, "pause");
        }

        @Override
        public RobotProgramResult resume(UUID owner, String robotId) {
            return record(owner, "resume");
        }

        @Override
        public RobotProgramResult status(UUID owner, String robotId) {
            return record(owner, "status");
        }

        private RobotProgramResult record(UUID owner, String call) {
            this.owner = owner;
            calls.add(call);
            return RobotProgramResult.ok(call);
        }
    }
}
