package dev.powerup.runtime.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.pkg.PackageManifest;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.RuntimeCompatibility;
import dev.powerup.runtime.pkg.SemanticVersion;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackageDeviceApiTest {
    private static final DeviceId DEVICE = DeviceId.of("package-device");
    private static final ProgramId PROGRAM = ProgramId.of("package-program");

    @TempDir
    Path temporaryDirectory;

    @Test
    void guestCanListInspectAndVerifyInstalledPackages() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        harness.adapter.packages().install(archive());
        TaskSnapshot listed = harness.run("def main():\n    return powerup.package.list()\n");
        assertEquals(TaskStatus.COMPLETED, listed.status(), listed.diagnostics().toString());
        ListValue list = (ListValue) listed.result().orElseThrow().valueOrThrow();
        assertEquals(1, list.size());
        assertEquals("demo", ((StringValue) list.get(0)).value());

        TaskSnapshot inspected = harness.run("def main():\n    return powerup.package.inspect(\"demo\")\n");
        assertEquals(TaskStatus.COMPLETED, inspected.status(), inspected.diagnostics().toString());
        DictValue info = (DictValue) inspected.result().orElseThrow().valueOrThrow();
        assertEquals("demo", ((StringValue) info.get(new ValueRuntime().string("id"))).value());

        TaskSnapshot verified = harness.run("def main():\n    return powerup.package.verify(\"demo\")\n");
        assertEquals(TaskStatus.COMPLETED, verified.status(), verified.diagnostics().toString());
        DictValue verification = (DictValue) verified.result().orElseThrow().valueOrThrow();
        assertTrue(((BooleanValue) verification.get(new ValueRuntime().string("valid"))).value());
    }

    @Test
    void guestWithoutStorageCapabilityCannotReadPackageMetadata() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.SYSTEM));
        harness.adapter.packages().install(archive());
        TaskSnapshot result = harness.run("def main():\n    return powerup.package.list()\n");
        assertEquals(TaskStatus.FAILED, result.status());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().contains("PERMISSION")));
    }

    @Test
    void guestCannotInvokePackageMutations() {
        Harness harness = new Harness(CapabilityProfile.of(Capability.STORAGE));
        TaskSnapshot result = harness.run("def main():\n    return powerup.package.install(\"demo\")\n");
        assertEquals(TaskStatus.FAILED, result.status());
        assertTrue(harness.adapter.packages().list().isEmpty());
        assertFalse(DeviceApis.operations().stream().anyMatch(operation -> operation.module().equals("powerup.package")
                && (operation.function().equals("install") || operation.function().equals("remove")
                || operation.function().equals("update"))));
    }

    private static PackageArchive archive() {
        RuntimeCompatibility runtime = new RuntimeCompatibility(1, 0, SemanticVersion.parse("0.1.0"),
                SemanticVersion.parse("1.0.0"));
        PackageManifest manifest = new PackageManifest(PackageId.of("demo"), "demo", SemanticVersion.parse("1.0.0"),
                "description", "maintainer", "demo", PackageManifest.FORMAT_VERSION, runtime, List.of(), List.of("demo"),
                Map.of());
        return new PackageArchive(manifest, List.of(new PackageArchive.Entry("demo.pu",
                "def answer():\n    return 42\nexport answer\n".getBytes())));
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private final class Harness {
        private final Scheduler scheduler = new Scheduler();
        private final DeviceRegistry registry = new DeviceRegistry();
        private final TestDeviceAdapter adapter;
        private final DeviceBindingRegistry bindings = DeviceBindingRegistry.standard();
        private final CapabilityProfile capabilities;

        private Harness(CapabilityProfile capabilities) {
            this.capabilities = capabilities;
            this.adapter = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(DEVICE), registry,
                    new FileStorageBackend(temporaryDirectory));
            this.registry.register(adapter);
        }

        private TaskSnapshot run(String source) {
            TaskSnapshot task = scheduler.register(compile(source), VmExecutionProfile.defaults(), "main", List.of(),
                    taskId -> {
                        DeviceExecutionContext context = new DeviceExecutionContext(scheduler, taskId, PROGRAM, DEVICE,
                                capabilities, registry, bindings, DeviceQuota.defaults());
                        return new DeviceVmBridge(context);
                    });
            for (int index = 0; index < 100 && scheduler.task(task.taskId()).status() == TaskStatus.READY; index++) {
                scheduler.advanceCycle();
            }
            return scheduler.task(task.taskId());
        }
    }
}
