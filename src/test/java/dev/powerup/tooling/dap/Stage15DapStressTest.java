package dev.powerup.tooling.dap;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ParseResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VirtualMachine;
import dev.powerup.tooling.json.Json;
import dev.powerup.tooling.lsp.JsonRpcFraming;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Stage15DapStressTest {
    @Test
    void repeatedRequestsMalformedInputAndDisconnectAreSafe() {
        PbcModule module = compile("def t():\n    x = 1\n    return x\n");
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "t", List.of())
                .sessionOrThrow();
        DapAdapter adapter = new DapAdapter(session, null, "main");
        assertTrue(response(call(adapter, 1, "initialize", Map.of()), 1).get("success").equals(true));
        assertTrue(response(call(adapter, 2, "launch", Map.of()), 2).get("success").equals(true));
        long sequence = 3;
        for (int index = 0; index < 100; index++) {
            assertTrue((Boolean) response(call(adapter, sequence++, "threads", Map.of()), sequence - 1).get("success"));
            assertTrue((Boolean) response(call(adapter, sequence++, "stackTrace", Map.of("threadId", 1)),
                    sequence - 1).get("success"));
            assertFalse((Boolean) response(call(adapter, sequence++, "evaluate", Map.of()), sequence - 1).get("success"));
            assertTrue((Boolean) response(call(adapter, sequence++, "setBreakpoints", Map.of(
                    "source", Map.of("name", "main"), "breakpoints", List.of(Map.of("line", 3)))), sequence - 1)
                    .get("success"));
        }
        Map<String, Object> malformed = response(callRaw(adapter, "{not json"), 0);
        assertFalse((Boolean) malformed.get("success"));
        assertTrue((Boolean) response(call(adapter, sequence++, "disconnect", Map.of()), sequence - 1).get("success"));
        assertFalse((Boolean) response(call(adapter, sequence, "threads", Map.of()), sequence).get("success"));
        session.requestCancellation();
        for (int index = 0; index < 1_000 && !session.isTerminated(); index++) {
            session.runSlice(100);
        }
        assertTrue(session.isTerminated());
        session.release();
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult compiled = Compiler.compile(parsed.program(), CompilerOptions.defaultsWithSourceMaps("main"));
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }

    private static List<Map<String, Object>> call(DapAdapter adapter, long sequence, String command,
                                                   Map<String, Object> arguments) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("seq", sequence);
        message.put("type", "request");
        message.put("command", command);
        message.put("arguments", arguments);
        return decode(adapter.handle(Json.stringify(message)));
    }

    private static List<Map<String, Object>> callRaw(DapAdapter adapter, String body) {
        return decode(adapter.handle(body));
    }

    private static List<Map<String, Object>> decode(List<String> frames) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String frame : frames) {
            result.add(Json.object(Json.parse(JsonRpcFraming.decode(frame))));
        }
        return result;
    }

    private static Map<String, Object> response(List<Map<String, Object>> messages, long sequence) {
        return messages.stream().filter(message -> message.get("type").equals("response")
                && ((Number) message.get("request_seq")).longValue() == sequence).findFirst().orElseThrow();
    }
}
