package dev.powerup.tooling.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.standalone.ProgramCompiler;
import dev.powerup.standalone.ProgramSource;
import dev.powerup.standalone.RuntimeLimits;
import dev.powerup.runtime.computer.SourceCompilationResult;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PowerUpToolsRunTest {
    @TempDir
    Path directory;

    private record Result(int code, String out, String err) {
    }

    private Result run(String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = PowerUpTools.run(args, new PrintStream(out), new PrintStream(err));
        return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private Path source(String name, String text) throws Exception {
        Path file = directory.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void runExecutesSourceAndVerifiedPbc() throws Exception {
        Path source = source("main.pu", "print(\"standalone\")\n");
        Result sourceResult = run("run", source.toString());
        assertEquals(0, sourceResult.code(), sourceResult.err());
        assertEquals("standalone\n", sourceResult.out());

        RuntimeLimits limits = RuntimeLimits.defaults();
        SourceCompilationResult compiled = ProgramCompiler.compile(ProgramSource.source("main", "print(\"pbc\")\n"),
                limits, true);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        Path pbc = directory.resolve("main.pbc");
        Files.write(pbc, compiled.pbc());
        Result pbcResult = run("run", "--pbc", pbc.toString());
        assertEquals(0, pbcResult.code(), pbcResult.err());
        assertEquals("pbc\n", pbcResult.out());
    }

    @Test
    void runReportsGuestFailuresAndInvalidPbc() throws Exception {
        Path failure = source("failure.pu", "raise ValueError(\"boom\")\n");
        Result guest = run("run", failure.toString());
        assertEquals(1, guest.code());
        assertTrue(guest.err().contains("ValueError"));
        assertTrue(guest.err().contains("line 1"));

        Path invalid = source("invalid.pu", "x = $\n");
        assertEquals(1, run("run", invalid.toString()).code());
        Path pbc = directory.resolve("invalid.pbc");
        Files.writeString(pbc, "not a pbc");
        Result invalidPbc = run("run", "--pbc", pbc.toString());
        assertEquals(1, invalidPbc.code());
        assertTrue(invalidPbc.err().contains("PBC"));
    }

    @Test
    void runEnforcesOutputLimitsAndCheckRemainsStatic() throws Exception {
        Path output = source("output.pu", "print(\"12345\")\nprint(\"67890\")\n");
        Result limited = run("run", "--max-output-bytes", "8", output.toString());
        assertEquals(4, limited.code());
        assertEquals("12345\n", limited.out());

        Path marker = source("marker.pu", "print(\"GUEST_CODE_RAN\")\n");
        Result check = run("check", marker.toString());
        assertEquals(0, check.code());
        assertFalse(check.out().contains("GUEST_CODE_RAN"));
    }

    @Test
    void runUsageErrorsHaveDeterministicExitCodes() {
        assertEquals(2, run("run").code());
        assertEquals(2, run("run", "--unknown").code());
        assertEquals(2, run("run", directory.resolve("missing.pu").toString()).code());
    }
}
