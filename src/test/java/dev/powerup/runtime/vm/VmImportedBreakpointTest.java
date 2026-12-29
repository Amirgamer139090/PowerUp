package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmImportedBreakpointTest {
    private static PbcModule compile(String source, String sourceId) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps(sourceId));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionSession session(PbcModule main, MapModuleLoader loader) {
        VmSessionCreationResult created = VirtualMachine.createSession(main,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    private static VmDebugStop untilBreakpoint(VmDebugger debugger) {
        for (int step = 0; step < 10_000; step++) {
            VmDebugStop stop = debugger.continueExecution();
            if (stop.reason() == VmDebugStop.Reason.BREAKPOINT || stop.isTerminal()) {
                return stop;
            }
        }
        throw new AssertionError("breakpoint was not reached");
    }

    @Test
    void importedModulesWithIdenticalSourceIdsAndLinesDoNotCollide() {
        PbcModule alpha = compile("def value():\n    x = 1\n    return x\nexport value\n", "shared");
        PbcModule beta = compile("def value():\n    x = 2\n    return x\nexport value\n", "shared");
        PbcModule main = compile("import alpha\nimport beta\n"
                + "a = alpha.value()\nb = beta.value()\nresult = a + b\n", "main");
        MapModuleLoader loader = new MapModuleLoader().register("alpha", alpha).register("beta", beta);
        VmExecutionSession session = session(main, loader);
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint alphaBreakpoint = debugger.addBreakpoint("alpha", 3);
            VmBreakpoint betaBreakpoint = debugger.addBreakpoint("beta", 3);
            assertTrue(alphaBreakpoint.resolutionSupported());
            assertTrue(betaBreakpoint.resolutionSupported());
            VmDebugStop first = untilBreakpoint(debugger);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, first.reason());
            assertEquals("alpha", first.location().moduleName());
            assertEquals(3, first.location().line());
            VmDebugStop second = untilBreakpoint(debugger);
            for (int attempt = 0; attempt < 20 && second.reason() == VmDebugStop.Reason.BREAKPOINT
                    && !"beta".equals(second.location().moduleName()); attempt++) {
                second = untilBreakpoint(debugger);
            }
            assertEquals(VmDebugStop.Reason.BREAKPOINT, second.reason());
            assertEquals("beta", second.location().moduleName());
            assertEquals(3, second.location().line());
            assertTrue(alphaBreakpoint.resolvedInstructionCount() >= 1);
            assertTrue(betaBreakpoint.resolvedInstructionCount() >= 1);
            assertEquals(List.of("alpha"), alphaBreakpoint.resolvedModuleNames());
            assertEquals(List.of("beta"), betaBreakpoint.resolvedModuleNames());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void importedSourceIdsResolveToDistinctModules() {
        PbcModule alpha = compile("def value():\n    x = 1\n    return x\nexport value\n", "alpha-source");
        PbcModule beta = compile("def value():\n    x = 2\n    return x\nexport value\n", "beta-source");
        PbcModule main = compile("import alpha\nimport beta\n"
                + "a = alpha.value()\nb = beta.value()\nresult = a + b\n", "main");
        VmExecutionSession session = session(main,
                new MapModuleLoader().register("alpha", alpha).register("beta", beta));
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint alphaBreakpoint = debugger.addBreakpoint("alpha-source", 3);
            VmBreakpoint betaBreakpoint = debugger.addBreakpoint("beta-source", 3);
            assertTrue(alphaBreakpoint.resolutionSupported());
            assertTrue(betaBreakpoint.resolutionSupported());
            VmDebugStop stop = debugger.continueExecution();
            for (int step = 0; step < 10_000 && !stop.isTerminal(); step++) {
                stop = debugger.continueExecution();
            }
            assertTrue(stop.isTerminal());
            assertEquals(List.of("alpha"), alphaBreakpoint.resolvedModuleNames());
            assertEquals(List.of("beta"), betaBreakpoint.resolvedModuleNames());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void nestedImportUsesTheImportedModulesOwnSourceMap() {
        PbcModule alpha = compile("def value():\n    x = 1\n    return x\nexport value\n", "shared");
        PbcModule middle = compile("import alpha\ndef middle():\n    return alpha.value()\nexport middle\n",
                "shared");
        PbcModule main = compile("import middle\nresult = middle.middle()\n", "main");
        MapModuleLoader loader = new MapModuleLoader().register("alpha", alpha).register("middle", middle);
        VmExecutionSession session = session(main, loader);
        VmDebugger debugger = VmDebugger.attach(session);
        try {
            VmBreakpoint breakpoint = debugger.addBreakpoint("alpha", 3);
            assertTrue(breakpoint.resolutionSupported());
            VmDebugStop stop = untilBreakpoint(debugger);
            assertEquals(VmDebugStop.Reason.BREAKPOINT, stop.reason());
            assertEquals("alpha", stop.location().moduleName());
            assertEquals("value", stop.location().functionName());
            assertEquals(3, stop.location().line());
        } finally {
            debugger.detach();
        }
    }

    @Test
    void releasingSessionDetachesDebuggerAndClearsModuleState() {
        PbcModule alpha = compile("def value():\n    return 1\nexport value\n", "alpha-source");
        PbcModule main = compile("import alpha\nresult = alpha.value()\n", "main");
        VmExecutionSession session = session(main, new MapModuleLoader().register("alpha", alpha));
        VmDebugger debugger = VmDebugger.attach(session);
        debugger.addBreakpoint("alpha", 2);
        VmDebugStop stop = untilBreakpoint(debugger);
        assertTrue(stop.isTerminal() || stop.reason() == VmDebugStop.Reason.BREAKPOINT);
        while (!stop.isTerminal()) {
            stop = debugger.continueExecution();
        }
        session.release();
        assertFalse(debugger.isAttached());
        assertThrows(IllegalStateException.class, debugger::breakpoints);
    }
}
