package dev.powerup.tooling.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.tooling.json.Json;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PowerUpToolsTest {
    @TempDir
    Path directory;

    private static final class Result {
        private final int code;
        private final String out;
        private final String err;

        private Result(int code, String out, String err) {
            this.code = code;
            this.out = out;
            this.err = err;
        }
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
    void versionAndUsageHaveDeterministicExitCodes() {
        assertEquals(0, run("version").code);
        assertEquals("powerup-tooling 0.1.0-alpha.1\n", run("--version").out);
        assertEquals(2, run().code);
        assertEquals(2, run("unknown").code);
    }

    @Test
    void checkReportsDiagnosticsWithoutExecutingGuestCode() throws Exception {
        Path valid = source("valid.pu", "print(\"GUEST_CODE_RAN\")\n");
        Result validResult = run("check", valid.toString());
        assertEquals(0, validResult.code, validResult.err);
        assertFalse(validResult.out.contains("GUEST_CODE_RAN"));
        Path invalid = source("invalid.pu", "x = $\n");
        Result invalidResult = run("check", invalid.toString());
        assertEquals(1, invalidResult.code);
        assertTrue(invalidResult.out.contains("ILLEGAL_CHARACTER"));
        Result json = run("check-json", invalid.toString());
        assertEquals(1, json.code);
        List<Object> diagnostics = Json.array(Json.parse(json.out));
        assertEquals("ILLEGAL_CHARACTER", Json.object(diagnostics.get(0)).get("code"));
    }

    @Test
    void formatWritesOnlySafeFormattedSourceToStdout() throws Exception {
        Path valid = source("format.pu", "x = 1   \n# keep   \n");
        Result formatted = run("format", valid.toString());
        assertEquals(0, formatted.code, formatted.err);
        assertEquals("x = 1\n# keep   \n", formatted.out);
        Path invalid = source("bad-format.pu", "def broken(:   \n");
        Result rejected = run("format", invalid.toString());
        assertEquals(1, rejected.code);
        assertEquals("", rejected.out);
    }
}
