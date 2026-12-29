package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.integration.neoforge.ComputerStorageBackend;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.LoadedProgram;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageProfile;
import org.junit.jupiter.api.Test;

class SourceRuntimeIntegrationTest {
    @Test
    void sourceCompiledModuleRunsThroughExistingComputerRuntime() {
        StorageProfile profile = StorageProfile.defaults();
        ComputerStorageBackend backend = new ComputerStorageBackend(profile);
        SourceProgramManager manager = new SourceProgramManager(new ComputerFileSystem(backend, profile,
                new ProgramRepository(backend, PbcVerificationProfile.defaults())));
        long revision = manager.create("/programs/demo.pys", "def main():\n    return 42\n");
        assertTrue(manager.compile("/programs/demo.pys", revision, -1).success());
        LoadedProgram loaded = manager.loadCompiled("/programs/demo.pys");

        ComputerHardwareProfile hardware = ComputerHardwareProfile.defaults();
        DeviceId deviceId = DeviceId.of("computer-source-test");
        DeviceMetadata metadata = new DeviceMetadata(deviceId, "test.device", "Test computer",
                hardware.supportedCapabilities(), dev.powerup.runtime.device.DeviceState.AVAILABLE,
                hardware.toDeviceResourceProfile(), ApiVersion.V1_0);
        ComputerRuntime runtime = new ComputerRuntime(deviceId, hardware, new TestDeviceAdapter(metadata));
        assertTrue(runtime.activate());
        runtime.installProgram(ComputerProgramReference.forModule(ProgramId.of("demo"), loaded.module()), loaded.module());
        assertTrue(runtime.start(true).isSuccess());
        for (int index = 0; index < 100 && runtime.state() == ComputerRuntimeState.RUNNING; index++) {
            assertTrue(runtime.tick(true).isSuccess());
        }
        assertEquals(ComputerRuntimeState.STOPPED, runtime.state());
        runtime.remove();
    }
}
