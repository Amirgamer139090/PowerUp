package dev.powerup.standalone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionResult;
import dev.powerup.runtime.vm.VirtualMachine;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class Stage15ConformanceTest {
    @Test
    void closuresCollectionsAndOutputMatchCanonicalVm() {
        String source = "def outer(x):\n"
                + "    def inner(y):\n"
                + "        return x + y\n"
                + "    return inner\n"
                + "add = outer(5)\n"
                + "values = [1, 2, 3]\n"
                + "total = 0\n"
                + "for value in values:\n"
                + "    total = total + value\n"
                + "result = add(total)\n"
                + "print(result)\n";
        Comparison comparison = compare(source, "conformance");
        assertEquals(11, ((IntValue) comparison.standalone().globals().get("result")).value());
        assertEquals(List.of("11"), comparison.standaloneOutput());
    }

    @Test
    void guestExceptionAndTracebackMatchCanonicalVm() {
        String source = "def inner():\n"
                + "    raise ValueError(\"bad\")\n"
                + "def outer():\n"
                + "    return inner()\n"
                + "outer()\n";
        Comparison comparison = compare(source, "conformance");
        assertEquals(comparison.canonical().status(), comparison.standalone().status());
        assertEquals(comparison.canonical().traceback().orElseThrow().format(), comparison.standalone().formattedTraceback());
        assertTrue(comparison.standalone().formattedTraceback().contains("ValueError: bad"));
    }

    @Test
    void asyncResultsMatchCanonicalVm() {
        String source = "async def inner():\n"
                + "    return 5\n"
                + "async def worker():\n"
                + "    value = await inner()\n"
                + "    return value + 2\n"
                + "task = spawn(worker())\n"
                + "result = await task\n";
        Comparison comparison = compare(source, "conformance");
        assertEquals(comparison.canonical().status(), comparison.standalone().status());
        assertEquals(7, ((IntValue) comparison.standalone().globals().get("result")).value());
    }

    @Test
    void verifiedPbcExecutionMatchesCanonicalVm() {
        String source = "print(\"pbc\")\nvalue = 6 * 7\n";
        PbcModule module = compile(source, "conformance");
        SourceCompilationResult compiled = ProgramCompiler.compile(ProgramSource.source("conformance", source),
                RuntimeLimits.defaults(), true);
        assertTrue(compiled.success(), compiled.diagnostics().toString());
        List<String> canonicalOutput = new ArrayList<>();
        VmExecutionResult canonical = VirtualMachine.execute(module, VmExecutionProfile.defaults(), canonicalOutput::add);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        RuntimeResult standalone;
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            standalone = runtime.executePbc("conformance", compiled.pbc());
        }
        assertEquals(canonical.status(), standalone.status());
        assertEquals(canonicalOutput, out.toString().lines().toList());
        assertEquals(42, ((IntValue) standalone.globals().get("value")).value());
    }

    private static Comparison compare(String source, String moduleName) {
        PbcModule module = compile(source, moduleName);
        List<String> canonicalOutput = new ArrayList<>();
        VmExecutionResult canonical = VirtualMachine.execute(module, VmExecutionProfile.defaults(), canonicalOutput::add);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        RuntimeResult standalone;
        try (StandaloneRuntime runtime = StandaloneRuntime.create(StandaloneTestSupport.configuration(
                RuntimeLimits.defaults(), CapabilityPolicy.defaults(), out, err))) {
            standalone = runtime.executeSource(moduleName, source);
        }
        return new Comparison(canonical, standalone, canonicalOutput, out.toString().lines().toList());
    }

    private static PbcModule compile(String source, String moduleName) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program(), CompilerOptions.defaultsWithSourceMaps(moduleName));
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private record Comparison(VmExecutionResult canonical, RuntimeResult standalone,
                              List<String> canonicalOutput, List<String> standaloneOutput) {
    }
}
