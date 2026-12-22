package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.network.NetworkAddress;
import dev.powerup.runtime.network.NetworkPayload;
import dev.powerup.runtime.network.NetworkPos;
import dev.powerup.runtime.network.NetworkScope;
import dev.powerup.runtime.network.WiredNetworkManager;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageProfile;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComputerNetworkShellTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void networkDiagnosticsAreServerSideAndBounded() {
        NetworkScope scope = NetworkScope.of("world", "minecraft:overworld");
        DeviceId first = DeviceId.of("computer-a");
        DeviceId second = DeviceId.of("computer-b");
        WiredNetworkManager networks = new WiredNetworkManager();
        networks.registerNode(scope, first, NetworkPos.of(0, 0, 0));
        networks.registerNode(scope, second, NetworkPos.of(3, 0, 0));
        networks.registerCable(scope, NetworkPos.of(1, 0, 0));
        networks.registerCable(scope, NetworkPos.of(2, 0, 0));
        ComputerNetworkService firstService = new ComputerNetworkService(networks, scope, first);
        ComputerNetworkService secondService = new ComputerNetworkService(networks, scope, second);
        ComputerShell firstShell = shell(() -> firstService);
        ComputerShell secondShell = shell(() -> secondService);

        assertEquals("address=wired:computer-a", firstShell.execute("net address", "/").output().getFirst());
        assertTrue(firstShell.execute("net status", "/").output().contains("connected=true"));
        assertTrue(firstShell.execute("net scan", "/").output().stream()
                .anyMatch(line -> line.contains("computer-b") && line.contains("wired:computer-b")));
        networks.send(scope, first, NetworkAddress.of(second), NetworkPayload.text("hello"));
        assertEquals("pending=1", secondShell.execute("net pending", "/").output().getFirst());
        assertEquals("pending=0", firstShell.execute("net pending", "/").output().getFirst());
        assertFalse(firstShell.execute("net send wired:computer-b hello", "/").success());
        assertTrue(firstShell.execute("net help", "/").output().size() <= ComputerShell.MAX_OUTPUT_LINES);
    }

    @Test
    void networkDiagnosticsAreUnavailableWithoutNetworkHardware() {
        ComputerShell shell = shell(() -> null);
        assertEquals("NETWORK_UNAVAILABLE", shell.execute("net status", "/").code());
    }

    private ComputerShell shell(java.util.function.Supplier<ComputerNetworkService> service) {
        FileStorageBackend backend = new FileStorageBackend(temporaryDirectory);
        return new ComputerShell(new ComputerFileSystem(backend, StorageProfile.defaults(),
                new ProgramRepository(backend, PbcVerificationProfile.defaults())), null, service);
    }
}
