package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.vm.VmDebugger;
import dev.powerup.runtime.vm.VmExecutionStatus;
import dev.powerup.tooling.dap.DapAdapter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Stage15StandaloneStressTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/stage15-standalone-stress.txt");

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }

    @Test
    void repeatedDebuggerAttachAndDapDisconnectReleaseCleanly() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            RuntimeSession session = runtime.createSession(ProgramSource.source("debugger_reuse", "value = 1\n"));
            for (int index = 0; index < 20; index++) {
                VmDebugger debugger = session.attachDebugger();
                assertTrue(debugger.isAttached());
                debugger.detach();
            }
            assertTrue(session.attachDebugger().isAttached());
            DapAdapter adapter = session.dapAdapter();
            adapter.disconnect();
            assertTrue(session.attachDebugger().isAttached());
            session.close();
        }
        record("debugger_reuse_20", "COMPLETED", "attaches=20,dapDisconnects=1");
    }

    @Test
    void repeatedFileHandlesAreReleasedOnSuccessAndFailure() {
        RuntimeLimits limits = RuntimeLimits.defaults();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(limits,
                CapabilityPolicy.defaults().with(CapabilityPolicy.Capability.VIRTUAL_STORAGE), out, err))) {
            for (int index = 0; index < 20; index++) {
                String path = "/data/file" + index;
                RuntimeSession session = runtime.createSession(ProgramSource.source("handles_" + index,
                        "handle = powerup.file.open(\"" + path + "\", \"w\")\n"
                                + "powerup.file.write(handle, \"data\")\n"
                                + "powerup.file.close(handle)\n"));
                assertTrue(session.run().isSuccess(), session.resultOrThrow().diagnostics().toString());
                assertEquals(0, session.openFileHandles());
                session.close();
            }
            for (int index = 0; index < 10; index++) {
                RuntimeSession session = runtime.createSession(ProgramSource.source("failed_handles_" + index,
                        "handle = powerup.file.open(\"/data/failed" + index + "\", \"w\")\n"
                                + "powerup.file.write(handle, \"data\")\n"
                                + "raise ValueError(\"boom\")\n"));
                assertEquals(VmExecutionStatus.FAILED, session.run().status());
                session.close();
                assertEquals(0, session.openFileHandles());
            }
        }
        record("file_handle_cleanup_30", "COMPLETED", "success=20,failure=10");
    }

    @Test
    void largeOutputIsBoundedAndReported() {
        RuntimeLimits limits = RuntimeLimits.builder().maxOutputBytes(64).maxInstructions(10_000).build();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                limits, CapabilityPolicy.defaults(), out, err))) {
            RuntimeSession session = runtime.createSession(ProgramSource.source("output_stress",
                    "for value in range(100):\n    print(\"0123456789abcdef\")\n"));
            RuntimeResult result = session.run();
            assertEquals(4, result.exitCode(), result.diagnostics().toString());
            assertTrue(result.outputLimitExceeded());
            assertTrue(session.outputBytes() <= 64);
            assertTrue(out.size() <= 64);
            session.close();
        }
        record("output_limit_stress", "LIMIT_EXCEEDED", "maxOutputBytes=64,prints=100");
    }

    @Test
    void malformedInputsRemainDeterministicUnderRepetition() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            for (int index = 0; index < 100; index++) {
                RuntimeResult source = runtime.executeSource("bad_source_" + index, "x = $\n");
                assertEquals(1, source.exitCode());
                RuntimeResult pbc = runtime.executePbc("bad_pbc_" + index, new byte[] {1, 2, 3, 4});
                assertEquals(1, pbc.exitCode());
            }
        }
        record("malformed_input_repetition_100", "COMPLETED", "source=100,pbc=100");
    }

    private static void record(String workload, String status, String parameters) {
        String line = workload + "|status=" + status + "|" + parameters;
        try {
            Files.createDirectories(REPORT.getParent());
            Files.writeString(REPORT, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write standalone stress report", error);
        }
    }
}
