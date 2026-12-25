package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import org.junit.jupiter.api.Test;

class Stage15AsyncValidationTest {
    private static final String SOURCE = "events = [0]\n"
            + "async def worker():\n"
            + "    events[0] = 1\n"
            + "    return 1\n"
            + "async def main():\n"
            + "    task = worker()\n"
            + "    try:\n"
            + "        await task\n"
            + "    except RuntimeError:\n"
            + "        return 7\n"
            + "    return 0\n"
            + "task = spawn(main())\n"
            + "result = await task\n";

    @Test
    void failedAwaitDoesNotScheduleTaskBeyondSuspendedLimit() {
        VmExecutionResult result = execute(profile(64, 0, 65, 64));
        assertSuccessfulResult(result);
    }

    private static void assertSuccessfulResult(VmExecutionResult result) {
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, ((IntValue) result.globals().get("result")).value());
        assertEquals(0, ((IntValue) ((ListValue) result.globals().get("events")).get(0)).value());
    }

    private static VmExecutionResult execute(VmExecutionProfile profile) {
        return VirtualMachine.execute(compile(SOURCE), profile);
    }

    private static VmExecutionProfile profile(int maxTasks, int maxSuspendedTasks, int maxRunnableTasks,
                                               int maxTaskWaiters) {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256, 4_194_304,
                1_000_000, 64, maxTasks, maxSuspendedTasks, maxRunnableTasks, maxTaskWaiters, 100_000, 32);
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
}
