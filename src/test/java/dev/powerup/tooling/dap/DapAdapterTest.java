package dev.powerup.tooling.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.Lexer;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.vm.MapModuleLoader;
import dev.powerup.runtime.vm.VmExecutionProfile;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmSessionCreationResult;
import dev.powerup.runtime.vm.VirtualMachine;
import dev.powerup.tooling.json.Json;
import dev.powerup.tooling.lsp.JsonRpcFraming;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DapAdapterTest {
    private static PbcModule compile(String source, String sourceId) {
        var lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        var parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program(),
                CompilerOptions.defaultsWithSourceMaps(sourceId));
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }

    private static VmExecutionSession session(PbcModule module, String function, MapModuleLoader loader) {
        VmSessionCreationResult created;
        if (loader == null) {
            created = function == null ? VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                    : VirtualMachine.createSession(module, VmExecutionProfile.defaults(), function, List.of());
        } else {
            created = function == null
                    ? VirtualMachine.createSession(module, VmExecutionProfile.defaults(), null, null, null, null, loader)
                    : VirtualMachine.createSession(module, VmExecutionProfile.defaults(), function, List.of(),
                            null, null, loader);
        }
        assertTrue(created.isSuccess(), created.diagnostics().toString());
        return created.sessionOrThrow();
    }

    private static List<Map<String, Object>> call(DapAdapter adapter, long sequence, String command,
                                                   Map<String, Object> arguments) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("seq", sequence);
        message.put("type", "request");
        message.put("command", command);
        message.put("arguments", arguments);
        List<Map<String, Object>> result = new ArrayList<>();
        for (String frame : adapter.handle(Json.stringify(message))) {
            result.add(Json.object(Json.parse(JsonRpcFraming.decode(frame))));
        }
        return result;
    }

    private static Map<String, Object> response(List<Map<String, Object>> messages, long sequence) {
        return messages.stream().filter(message -> message.get("type").equals("response")
                && ((Long) message.get("request_seq")) == sequence).findFirst().orElseThrow();
    }

    private static Map<String, Object> event(List<Map<String, Object>> messages, String name) {
        return messages.stream().filter(message -> message.get("type").equals("event")
                && message.get("event").equals(name)).findFirst().orElseThrow();
    }

    private static DapAdapter launched(VmExecutionSession session) {
        DapAdapter adapter = new DapAdapter(session, null, "main");
        assertTrue((Boolean) response(call(adapter, 1, "initialize", Map.of()), 1).get("success"));
        assertTrue((Boolean) response(call(adapter, 2, "launch", Map.of()), 2).get("success"));
        return adapter;
    }

    @Test
    void lifecycleUnsupportedRequestsAndDisconnectAreExplicit() {
        VmExecutionSession session = session(compile("def t():\n    return 1\n", "main"), "t", null);
        DapAdapter adapter = launched(session);
        Map<String, Object> unsupported = response(call(adapter, 3, "evaluate", Map.of()), 3);
        assertFalse((Boolean) unsupported.get("success"));
        assertTrue(((String) unsupported.get("message")).contains("Unsupported"));
        assertTrue((Boolean) response(call(adapter, 4, "disconnect", Map.of()), 4).get("success"));
        assertFalse((Boolean) response(call(adapter, 5, "threads", Map.of()), 5).get("success"));
    }

    @Test
    void breakpointsStackScopesVariablesAndStepsUseExistingDebugger() {
        VmExecutionSession session = session(compile("def t():\n    x = 1\n    return x\n", "main"), "t", null);
        DapAdapter adapter = launched(session);
        Map<String, Object> set = response(call(adapter, 3, "setBreakpoints", Map.of(
                "source", Map.of("name", "main.pu"), "breakpoints", List.of(Map.of("line", 3)))), 3);
        assertEquals(1, Json.array(Json.object(set.get("body")).get("breakpoints")).size());
        assertEquals(true, Json.object(Json.array(Json.object(set.get("body")).get("breakpoints")).get(0))
                .get("verified"));
        List<Map<String, Object>> continued = call(adapter, 4, "continue", Map.of());
        assertEquals("breakpoint", event(continued, "stopped").get("body") instanceof Map
                ? Json.object(event(continued, "stopped").get("body")).get("reason") : null);
        Map<String, Object> stack = response(call(adapter, 5, "stackTrace", Map.of("threadId", 1)), 5);
        List<Object> frames = Json.array(Json.object(stack.get("body")).get("stackFrames"));
        assertFalse(frames.isEmpty());
        long frameId = (Long) Json.object(frames.get(0)).get("id");
        Map<String, Object> scopes = response(call(adapter, 6, "scopes", Map.of("frameId", frameId)), 6);
        List<Object> scopeList = Json.array(Json.object(scopes.get("body")).get("scopes"));
        assertEquals(2, scopeList.size());
        long localReference = (Long) Json.object(scopeList.get(0)).get("variablesReference");
        Map<String, Object> variables = response(call(adapter, 7, "variables",
                Map.of("variablesReference", localReference)), 7);
        assertTrue(Json.array(Json.object(variables.get("body")).get("variables")).size() > 0);
        List<Map<String, Object>> stepped = call(adapter, 8, "next", Map.of());
        assertEquals("step", Json.object(event(stepped, "stopped").get("body")).get("reason"));
        assertTrue((Boolean) response(call(adapter, 9, "disconnect", Map.of()), 9).get("success"));
    }

    @Test
    void stepInAndStepOutUseDebuggerSteppingOperations() {
        String source = "def add(a, b):\n    return a + b\ndef t():\n    x = add(1, 2)\n    return x\n";
        VmExecutionSession session = session(compile(source, "main"), "t", null);
        DapAdapter adapter = launched(session);
        response(call(adapter, 3, "setBreakpoints", Map.of("source", Map.of("name", "main"),
                "breakpoints", List.of(Map.of("line", 2)))), 3);
        call(adapter, 4, "continue", Map.of());
        List<Map<String, Object>> out = call(adapter, 5, "stepOut", Map.of());
        assertEquals("step", Json.object(event(out, "stopped").get("body")).get("reason"));
        List<Map<String, Object>> into = call(adapter, 6, "stepIn", Map.of());
        assertEquals("step", Json.object(event(into, "stopped").get("body")).get("reason"));
        response(call(adapter, 7, "disconnect", Map.of()), 7);
    }

    @Test
    void importedModuleBreakpointStopsInImportedSource() {
        PbcModule alpha = compile("def value():\n    return 7\nexport value\n", "alpha");
        PbcModule main = compile("import alpha\nresult = alpha.value()\n", "main");
        MapModuleLoader loader = new MapModuleLoader().register("alpha", alpha);
        VmExecutionSession session = session(main, null, loader);
        DapAdapter adapter = new DapAdapter(session, null, "main");
        response(call(adapter, 1, "initialize", Map.of()), 1);
        response(call(adapter, 2, "launch", Map.of()), 2);
        Map<String, Object> set = response(call(adapter, 3, "setBreakpoints", Map.of(
                "source", Map.of("name", "alpha"), "breakpoints", List.of(Map.of("line", 2)))), 3);
        Map<String, Object> importedBreakpoint = Json.object(Json.array(Json.object(set.get("body"))
                .get("breakpoints")).get(0));
        assertEquals(false, importedBreakpoint.get("verified"));
        assertTrue(importedBreakpoint.containsKey("message"));
        List<Map<String, Object>> stopped = call(adapter, 4, "continue", Map.of());
        assertEquals("breakpoint", Json.object(event(stopped, "stopped").get("body")).get("reason"));
        Map<String, Object> stack = response(call(adapter, 5, "stackTrace", Map.of("threadId", 1)), 5);
        assertFalse(Json.array(Json.object(stack.get("body")).get("stackFrames")).isEmpty());
        response(call(adapter, 6, "disconnect", Map.of()), 6);
    }

    @Test
    void asyncTasksAreRepresentedAsGuestTasks() {
        String source = "async def inner():\n"
                + "    return 5\n"
                + "async def worker():\n"
                + "    a = await inner()\n"
                + "    b = 2\n"
                + "    return a + b\n"
                + "task = spawn(worker())\n"
                + "result = await task\n";
        VmExecutionSession session = session(compile(source, "async-test"), null, null);
        DapAdapter adapter = new DapAdapter(session, null, "async-test");
        response(call(adapter, 1, "initialize", Map.of()), 1);
        response(call(adapter, 2, "launch", Map.of()), 2);
        response(call(adapter, 3, "setBreakpoints", Map.of("source", Map.of("name", "async-test"),
                "breakpoints", List.of(Map.of("line", 5)))), 3);
        call(adapter, 4, "continue", Map.of());
        Map<String, Object> threads = response(call(adapter, 5, "threads", Map.of()), 5);
        List<Object> values = Json.array(Json.object(threads.get("body")).get("threads"));
        assertTrue(values.size() >= 1);
        assertTrue(values.stream().anyMatch(value -> Json.object(value).get("name").toString().contains("task")));
        response(call(adapter, 6, "disconnect", Map.of()), 6);
    }

    @Test
    void pauseIsCooperativeAndBreakpointLimitsAreErrors() {
        VmExecutionSession session = session(compile("def t():\n    x = 1\n    return x\n", "main"), "t", null);
        DapAdapter adapter = launched(session);
        response(call(adapter, 3, "pause", Map.of()), 3);
        List<Map<String, Object>> stopped = call(adapter, 4, "continue", Map.of());
        assertEquals("pause", Json.object(event(stopped, "stopped").get("body")).get("reason"));
        List<Object> tooMany = new ArrayList<>();
        for (int line = 1; line <= 65; line++) {
            tooMany.add(Map.of("line", line));
        }
        Map<String, Object> error = response(call(adapter, 5, "setBreakpoints", Map.of(
                "source", Map.of("name", "main"), "breakpoints", tooMany)), 5);
        assertFalse((Boolean) error.get("success"));
        response(call(adapter, 6, "disconnect", Map.of()), 6);
    }
}
