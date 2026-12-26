package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.CapabilityProfile;
import dev.powerup.runtime.device.DeviceBindingRegistry;
import dev.powerup.runtime.device.DeviceExecutionContext;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.device.DeviceRegistry;
import dev.powerup.runtime.device.DeviceVmBridge;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.TestDeviceAdapter;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.scheduler.TaskSnapshot;
import dev.powerup.runtime.scheduler.TaskStatus;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.runtime.vm.VirtualMachine;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StandaloneConformanceTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void languageSemanticsMatchCanonicalVm() {
        String source = "total = 0\nfor value in range(4):\n    total = total + value\nprint(total)\n";
        List<String> canonicalOutput = new ArrayList<>();
        VmExecutionResult canonical = VirtualMachine.execute(compile(source), VmExecutionProfile.defaults(), canonicalOutput::add);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        RuntimeResult standalone;
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            standalone = runtime.executeSource("main", source);
        }
        assertEquals(canonical.status(), standalone.status());
        assertEquals(canonicalOutput, out.toString().lines().toList());
        assertEquals(((IntValue) canonical.globals().get("total")).value(),
                ((IntValue) standalone.globals().get("total")).value());
    }

    @Test
    void asyncAndExceptionBehaviorMatchCanonicalVm() {
        String asyncSource = "async def inner():\n    return 5\nasync def worker():\n    value = await inner()\n    return value + 2\n"
                + "task = spawn(worker())\nresult = await task\n";
        VmExecutionResult canonicalAsync = VirtualMachine.execute(compile(asyncSource));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        RuntimeResult standaloneAsync;
        RuntimeResult standaloneFailure;
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            standaloneAsync = runtime.executeSource("async", asyncSource);
            standaloneFailure = runtime.executeSource("failure", "raise ValueError(\"boom\")\n");
        }
        assertEquals(canonicalAsync.status(), standaloneAsync.status());
        assertEquals(((IntValue) canonicalAsync.globals().get("result")).value(),
                ((IntValue) standaloneAsync.globals().get("result")).value());
        VmExecutionResult canonicalFailure = VirtualMachine.execute(compile("raise ValueError(\"boom\")\n"));
        assertEquals(canonicalFailure.status(), standaloneFailure.status());
        assertEquals(canonicalFailure.diagnostics().getFirst().code(), standaloneFailure.diagnostics().getFirst().code());
    }

    @Test
    void vfsFileHandlesMatchCanonicalDeviceHost() {
        String source = "handle = powerup.file.open(\"/data/a\", \"w\")\n"
                + "powerup.file.write(handle, \"hello\")\npowerup.file.close(handle)\n"
                + "reader = powerup.file.open(\"/data/a\", \"r\")\n"
                + "text = powerup.file.read(reader, -1)\npowerup.file.close(reader)\n";
        DeviceId device = DeviceId.of("conformance-device");
        ProgramId program = ProgramId.of("conformance-program");
        Scheduler scheduler = new Scheduler();
        DeviceRegistry registry = new DeviceRegistry();
        TestDeviceAdapter adapter = new TestDeviceAdapter(TestDeviceAdapter.defaultMetadata(device), registry,
                new FileStorageBackend(temporaryDirectory));
        registry.register(adapter);
        TaskSnapshot task = scheduler.register(compile(source), VmExecutionProfile.defaults(), null, null, taskId -> {
            DeviceExecutionContext context = new DeviceExecutionContext(scheduler, taskId, program, device,
                    CapabilityProfile.of(Capability.STORAGE), registry, DeviceBindingRegistry.standard(), DeviceQuota.defaults());
            return new DeviceVmBridge(context);
        });
        for (int index = 0; index < 5_000 && !isTerminal(scheduler.task(task.taskId()).status()); index++) {
            scheduler.advanceCycle();
        }
        TaskSnapshot canonical = scheduler.task(task.taskId());
        assertEquals(TaskStatus.COMPLETED, canonical.status(), canonical.diagnostics().toString());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        RuntimeResult standalone;
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults().with(CapabilityPolicy.Capability.VIRTUAL_STORAGE), out, err))) {
            standalone = runtime.executeSource("conformance_program", source);
        }
        assertTrue(standalone.isSuccess(), standalone.diagnostics().toString());
        assertEquals(((StringValue) canonical.result().orElseThrow().globals().get("text")).value(),
                ((StringValue) standalone.globals().get("text")).value());
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program());
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static boolean isTerminal(TaskStatus status) {
        return status == TaskStatus.COMPLETED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED;
    }
}
