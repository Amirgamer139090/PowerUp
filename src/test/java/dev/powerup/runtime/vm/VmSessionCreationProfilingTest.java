package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * M39 session-creation cost breakdown. Measures PBC verification, module view
 * decoding, full VM context construction, and the public createSession path
 * separately so the cost of each stage is known before any optimization is
 * considered. Simulated JVM measurements of the JDK-only runtime core; results
 * are appended to {@code build/reports/powerup-benchmarks/m39-profiling.txt}.
 */
class VmSessionCreationProfilingTest {
    private static final Path REPORT = Path.of("build/reports/powerup-benchmarks/m39-profiling.txt");

    private static final String PROGRAM = """
            def compute(n):
                total = 0
                i = 0
                while i < n:
                    total = total + i * i
                    i = i + 1
                return total

            def main():
                total = 0
                i = 0
                while i < 20:
                    total = total + compute(8)
                    i = i + 1
                return total
            """;

    @BeforeAll
    static void resetReport() throws IOException {
        Files.deleteIfExists(REPORT);
    }

    @Test
    void sessionCreationStageBreakdown() {
        PbcModule module = compile(PROGRAM);
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256,
                1_000_000, 10_000, 64);
        benchmark("m39_stage_verify_ns", 3, 50, () -> PbcVerifier.verify(module, profile.verificationProfile()));
        benchmark("m39_stage_module_view_decode_ns", 3, 50, () -> VmModuleView.decode(module));
        benchmark("m39_stage_context_construct_ns", 3, 50,
                () -> new VmExecutionContext(module, profile, "main", List.of()));
        benchmark("m39_stage_create_session_ns", 3, 50,
                () -> VirtualMachine.createSession(module, profile, "main", List.of()));
    }

    private static void benchmark(String name, int warmup, int iterations, BenchmarkOperation operation) {
        for (int index = 0; index < warmup; index++) {
            operation.run();
        }
        long start = System.nanoTime();
        for (int index = 0; index < iterations; index++) {
            operation.run();
        }
        long total = System.nanoTime() - start;
        record(name, total / iterations);
    }

    private static void record(String name, long value) {
        String line = name + "=" + value;
        System.out.println("BENCH " + line);
        try {
            Files.createDirectories(REPORT.getParent());
            Files.writeString(REPORT, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException error) {
            throw new IllegalStateException("Could not write benchmark report", error);
        }
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    @FunctionalInterface
    private interface BenchmarkOperation {
        void run();
    }
}
