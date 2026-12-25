package dev.powerup.tooling.dap;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.vm.VmBreakpoint;
import dev.powerup.runtime.vm.VmDebugSnapshotValue;
import dev.powerup.runtime.vm.VmDebugStop;
import dev.powerup.runtime.vm.VmDebugger;
import dev.powerup.runtime.vm.VmExecutionSession;
import dev.powerup.runtime.vm.VmFrameInfo;
import dev.powerup.runtime.vm.VmTaskInfo;
import dev.powerup.tooling.json.Json;
import dev.powerup.tooling.lsp.JsonRpcFraming;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DapAdapter {
    private static final int ROOT_THREAD_ID = 1;
    private static final int MAX_VARIABLE_HANDLES = 1024;
    private static final int MAX_STACK_FRAMES = 64;

    private final VmExecutionSession session;
    private final String rootModuleName;
    private VmDebugger debugger;
    private boolean initialized;
    private boolean launched;
    private boolean disconnected;
    private int sequence = 1;
    private int nextBreakpointId = 1;
    private int nextVariableHandle = 1;
    private final Map<String, List<Long>> sourceBreakpoints = new HashMap<>();
    private final Map<Integer, Long> breakpointIds = new HashMap<>();
    private final Map<Integer, VariableScope> variableScopes = new HashMap<>();
    private final Map<Integer, FrameRef> frames = new HashMap<>();
    private final Map<Long, VmTaskInfo> tasks = new HashMap<>();

    private record FrameRef(long threadId, int depth, VmFrameInfo frame, boolean current) {
    }

    private record VariableScope(long threadId, int depth, boolean current, boolean global) {
    }

    public DapAdapter(VmExecutionSession session) {
        this(session, null, "");
    }

    public DapAdapter(VmExecutionSession session, VmDebugger debugger) {
        this(session, debugger, "");
    }

    public DapAdapter(VmExecutionSession session, VmDebugger debugger, String rootModuleName) {
        this.session = Objects.requireNonNull(session, "session");
        this.debugger = debugger;
        this.rootModuleName = Objects.requireNonNull(rootModuleName, "rootModuleName");
    }

    public List<String> handle(String body) {
        long requestSequence = 0;
        String command = "unknown";
        try {
            Map<String, Object> message = Json.object(Json.parse(body));
            requestSequence = message.get("seq") == null ? 0 : Json.integer(message.get("seq"));
            command = message.get("command") == null ? "unknown" : Json.string(message.get("command"));
            String type = message.get("type") == null ? "request" : Json.string(message.get("type"));
            if (!type.equals("request")) {
                throw new IllegalArgumentException("Expected a DAP request");
            }
            Map<String, Object> arguments = message.get("arguments") == null ? Map.of()
                    : Json.object(message.get("arguments"));
            return dispatch(command, arguments, requestSequence);
        } catch (RuntimeException error) {
            return List.of(encode(response(requestSequence, command, false, error.getMessage(), null)));
        }
    }

    public void run(InputStream input, OutputStream output, PrintStream errors) {
        JsonRpcFraming.Decoder decoder = new JsonRpcFraming.Decoder();
        byte[] buffer = new byte[8192];
        try {
            while (!disconnected) {
                int count = input.read(buffer);
                if (count < 0) {
                    break;
                }
                decoder.feed(buffer, 0, count);
                while (true) {
                    String message;
                    try {
                        message = decoder.next();
                    } catch (RuntimeException error) {
                        errors.println("DAP framing error: " + error.getMessage());
                        break;
                    }
                    if (message == null) {
                        break;
                    }
                    for (String response : handle(message)) {
                        output.write(response.getBytes(StandardCharsets.UTF_8));
                    }
                    output.flush();
                }
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public void disconnect() {
        if (debugger != null) {
            debugger.detach();
        }
        if (session.isTerminated()) {
            session.release();
        }
        debugger = null;
        launched = false;
        disconnected = true;
        sourceBreakpoints.clear();
        breakpointIds.clear();
        variableScopes.clear();
        frames.clear();
        tasks.clear();
    }

    private List<String> dispatch(String command, Map<String, Object> arguments, long requestSequence) {
        List<String> result = new ArrayList<>();
        switch (command) {
            case "initialize" -> {
                initialized = true;
                result.add(encode(response(requestSequence, command, true, null, map(
                        "supportsConfigurationDoneRequest", true,
                        "supportsEvaluateForHovers", false,
                        "supportsSetVariable", false,
                        "supportsConditionalBreakpoints", false))));
            }
            case "launch", "attach" -> {
                requireInitialized();
                ensureDebugger();
                launched = true;
                disconnected = false;
                result.add(encode(response(requestSequence, command, true, null, Map.of())));
                result.add(encode(event("initialized", Map.of())));
            }
            case "configurationDone" -> {
                requireLaunched();
                result.add(encode(response(requestSequence, command, true, null, Map.of())));
            }
            case "setBreakpoints" -> result.addAll(setBreakpoints(arguments, requestSequence, command));
            case "continue" -> result.addAll(drive(requestSequence, command, "continue"));
            case "pause" -> {
                debugger().pause();
                result.add(encode(response(requestSequence, command, true, null, Map.of())));
            }
            case "next" -> result.addAll(drive(requestSequence, command, "next"));
            case "stepIn" -> result.addAll(drive(requestSequence, command, "stepIn"));
            case "stepOut" -> result.addAll(drive(requestSequence, command, "stepOut"));
            case "stackTrace" -> result.add(encode(stackTrace(arguments, requestSequence, command)));
            case "scopes" -> result.add(encode(scopes(arguments, requestSequence, command)));
            case "variables" -> result.add(encode(variables(arguments, requestSequence, command)));
            case "threads" -> result.add(encode(threads(requestSequence, command)));
            case "disconnect" -> {
                disconnect();
                result.add(encode(response(requestSequence, command, true, null, Map.of())));
            }
            default -> throw new IllegalArgumentException("Unsupported DAP request: " + command);
        }
        return result;
    }

    private List<String> setBreakpoints(Map<String, Object> arguments, long requestSequence, String command) {
        requireLaunched();
        Map<String, Object> source = arguments.get("source") == null ? Map.of()
                : Json.object(arguments.get("source"));
        String module = sourceName(source);
        if (module.isEmpty()) {
            throw new IllegalArgumentException("A source name is required for breakpoints");
        }
        List<Object> requested = arguments.get("breakpoints") == null ? List.of()
                : Json.array(arguments.get("breakpoints"));
        List<Integer> lines = new ArrayList<>();
        for (Object value : requested) {
            Map<String, Object> breakpoint = Json.object(value);
            if (breakpoint.get("condition") != null) {
                throw new IllegalArgumentException("Conditional breakpoints are not supported");
            }
            long line = Json.integer(breakpoint.get("line"));
            if (line < 1 || line > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Breakpoint lines are one-based");
            }
            lines.add((int) line);
        }
        List<Long> oldIds = sourceBreakpoints.getOrDefault(module, List.of());
        for (long old : oldIds) {
            debugger().removeBreakpoint(old);
        }
        breakpointIds.entrySet().removeIf(entry -> oldIds.contains(entry.getValue()));
        sourceBreakpoints.remove(module);
        List<Map<String, Object>> responseBreakpoints = new ArrayList<>();
        List<Long> vmIds = new ArrayList<>();
        for (int line : lines) {
            VmBreakpoint vmBreakpoint = debugger().addBreakpoint(module, line);
            int dapId = nextBreakpointId++;
            breakpointIds.put(dapId, vmBreakpoint.id());
            vmIds.add(vmBreakpoint.id());
            boolean verified = vmBreakpoint.resolutionSupported() && vmBreakpoint.resolvedInstructionCount() > 0;
            Map<String, Object> result = map("id", dapId, "verified", verified, "line", line);
            if (!vmBreakpoint.resolutionSupported()) {
                result.put("message", "Breakpoint could not be resolved in module " + module);
            } else if (!verified) {
                result.put("message", "Breakpoint is pending module loading or has no executable instruction on this line");
            }
            responseBreakpoints.add(result);
        }
        sourceBreakpoints.put(module, vmIds);
        return List.of(encode(response(requestSequence, command, true, null,
                map("breakpoints", responseBreakpoints))));
    }

    private List<String> drive(long requestSequence, String command, String operation) {
        requireLaunched();
        VmDebugStop stop = switch (operation) {
            case "continue" -> debugger().continueExecution();
            case "next" -> debugger().stepOver();
            case "stepIn" -> debugger().stepInto();
            case "stepOut" -> debugger().stepOut();
            default -> throw new IllegalArgumentException("Unsupported stepping operation");
        };
        List<String> result = new ArrayList<>();
        result.add(encode(response(requestSequence, command, true, null, Map.of())));
        if (stop.isTerminal()) {
            result.add(encode(event("terminated", Map.of())));
        } else {
            result.add(encode(event("stopped", map("reason", stopReason(stop),
                    "threadId", currentThreadId()))));
        }
        return result;
    }

    private long currentThreadId() {
        tasks.clear();
        List<VmFrameInfo> current = debugger().callStack();
        for (VmTaskInfo task : debugger().tasks()) {
            long dapId = dapTaskId(task);
            tasks.put(dapId, task);
            if (sameFrames(task.frames(), current)) {
                return dapId;
            }
        }
        return ROOT_THREAD_ID;
    }

    private static boolean sameFrames(List<VmFrameInfo> left, List<VmFrameInfo> right) {
        if (left.size() != right.size()) {
            return false;
        }
        for (int index = 0; index < left.size(); index++) {
            VmFrameInfo first = left.get(index);
            VmFrameInfo second = right.get(index);
            if (first.functionId() != second.functionId()
                    || first.instructionOffset() != second.instructionOffset()
                    || !first.moduleName().equals(second.moduleName())) {
                return false;
            }
        }
        return true;
    }

    private Map<String, Object> stackTrace(Map<String, Object> arguments, long requestSequence,
                                           String command) {
        requireLaunched();
        long threadId = arguments.get("threadId") == null ? ROOT_THREAD_ID : Json.integer(arguments.get("threadId"));
        int startFrame = arguments.get("startFrame") == null ? 0 : (int) Json.integer(arguments.get("startFrame"));
        int levels = arguments.get("levels") == null ? MAX_STACK_FRAMES : (int) Json.integer(arguments.get("levels"));
        if (startFrame < 0 || levels < 0) {
            throw new IllegalArgumentException("Invalid stack range");
        }
        VmTaskInfo task = threadId == ROOT_THREAD_ID ? null : tasks.get(threadId);
        if (threadId != ROOT_THREAD_ID && task == null) {
            throw new IllegalArgumentException("Unknown guest task thread");
        }
        List<VmFrameInfo> source = task == null ? debugger().callStack() : task.frames();
        boolean current = task == null;
        List<Map<String, Object>> result = new ArrayList<>();
        int total = Math.max(0, source.size() - startFrame);
        int end = Math.min(source.size(), startFrame + Math.min(levels, MAX_STACK_FRAMES));
        for (int depth = startFrame; depth < end; depth++) {
            VmFrameInfo frame = source.get(depth);
            int handle = nextFrameHandle();
            frames.put(handle, new FrameRef(threadId, depth, frame, current));
            Map<String, Object> item = map("id", handle, "name", frame.functionName(),
                    "line", frame.line(), "column", frame.column());
            String module = frame.moduleName().isEmpty() && current ? rootModuleName : frame.moduleName();
            if (!module.isEmpty()) {
                item.put("source", map("name", module));
            }
            result.add(item);
        }
        return response(requestSequence, command, true, null, map("stackFrames", result, "totalFrames", total));
    }

    private Map<String, Object> scopes(Map<String, Object> arguments, long requestSequence,
                                       String command) {
        requireLaunched();
        int frameId = (int) Json.integer(arguments.get("frameId"));
        FrameRef frame = frames.get(frameId);
        if (frame == null) {
            throw new IllegalArgumentException("Unknown stack frame");
        }
        List<Map<String, Object>> result = new ArrayList<>();
        result.add(scope("Local", frame, false));
        result.add(scope("Global", frame, true));
        return response(requestSequence, command, true, null, map("scopes", result));
    }

    private Map<String, Object> scope(String name, FrameRef frame, boolean global) {
        int handle = nextVariableHandle();
        variableScopes.put(handle, new VariableScope(frame.threadId(), frame.depth(), frame.current(), global));
        return map("name", name, "variablesReference", handle, "expensive", false);
    }

    private Map<String, Object> variables(Map<String, Object> arguments, long requestSequence,
                                          String command) {
        requireLaunched();
        int reference = (int) Json.integer(arguments.get("variablesReference"));
        VariableScope scope = variableScopes.get(reference);
        if (scope == null) {
            throw new IllegalArgumentException("Unknown variables reference");
        }
        if (!scope.current()) {
            throw new IllegalArgumentException("Suspended-task variables are not available through the current-frame API");
        }
        Map<String, Value> values = scope.global() ? debugger().globals() : debugger().locals((int) scope.depth());
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<String, Value> entry : values.entrySet()) {
            result.add(map("name", entry.getKey(), "value", displayValue(entry.getValue()),
                    "variablesReference", 0));
        }
        return response(requestSequence, command, true, null, map("variables", result));
    }

    private Map<String, Object> threads(long requestSequence, String command) {
        requireLaunched();
        tasks.clear();
        List<Map<String, Object>> result = new ArrayList<>();
        result.add(map("id", ROOT_THREAD_ID, "name", "root guest task"));
        List<VmTaskInfo> guestTasks = debugger().tasks();
        for (VmTaskInfo task : guestTasks) {
            long dapId = dapTaskId(task);
            tasks.put(dapId, task);
            result.add(map("id", dapId, "name", task.state() + " task " + task.taskId()));
        }
        return response(requestSequence, command, true, null, map("threads", result));
    }

    private static long dapTaskId(VmTaskInfo task) {
        return task.taskId() == ROOT_THREAD_ID ? -task.taskId() : task.taskId();
    }

    private void ensureDebugger() {
        if (debugger == null) {
            debugger = VmDebugger.attach(session);
        }
        disconnected = false;
    }

    private VmDebugger debugger() {
        requireLaunched();
        if (debugger == null) {
            ensureDebugger();
        }
        return debugger;
    }

    private void requireInitialized() {
        if (!initialized || disconnected) {
            throw new IllegalStateException("DAP adapter is not initialized");
        }
    }

    private void requireLaunched() {
        requireInitialized();
        if (!launched) {
            throw new IllegalStateException("DAP launch/attach has not completed");
        }
    }

    private static String sourceName(Map<String, Object> source) {
        if (source.get("name") != null) {
            return stripExtension(Json.string(source.get("name")));
        }
        if (source.get("path") == null) {
            return "";
        }
        String path = Json.string(source.get("path"));
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        return stripExtension(name);
    }

    private static String stripExtension(String name) {
        return name.endsWith(".pu") ? name.substring(0, name.length() - 3) : name;
    }

    private static String stopReason(VmDebugStop stop) {
        return switch (stop.reason()) {
            case BREAKPOINT -> "breakpoint";
            case STEP_INTO, STEP_OVER, STEP_OUT -> "step";
            case PAUSED, YIELDED -> "pause";
            case FAILED, CANCELLED -> "exception";
            case COMPLETED -> "terminated";
        };
    }

    private static String displayValue(Value value) {
        if (value instanceof IntValue integer) {
            return Long.toString(integer.value());
        }
        if (value instanceof StringValue string) {
            String text = string.value();
            if (text.length() > 256) {
                text = text.substring(0, 256) + "...";
            }
            return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("\n", "\\n").replace("\r", "\\r") + "\"";
        }
        if (value instanceof FloatValue floating) {
            return Double.toString(floating.value());
        }
        if (value instanceof ListValue list) {
            return "list[" + list.size() + "]";
        }
        if (value instanceof DictValue dict) {
            return "dict[" + dict.size() + "]";
        }
        if (value instanceof VmDebugSnapshotValue snapshot) {
            return snapshot.summary();
        }
        return value.kind().name();
    }

    private int nextFrameHandle() {
        int handle = nextVariableHandle++;
        if (nextVariableHandle > MAX_VARIABLE_HANDLES) {
            throw new IllegalStateException("DAP inspection handle limit reached");
        }
        return handle;
    }

    private int nextVariableHandle() {
        int handle = nextVariableHandle++;
        if (nextVariableHandle > MAX_VARIABLE_HANDLES) {
            throw new IllegalStateException("DAP inspection handle limit reached");
        }
        return handle;
    }

    private static Map<String, Object> response(long requestSequence, String command, boolean success,
                                                String error, Map<String, Object> body) {
        Map<String, Object> result = map("seq", 0, "type", "response", "request_seq", requestSequence,
                "success", success, "command", command);
        if (error != null) {
            result.put("message", error);
        }
        if (body != null) {
            result.put("body", body);
        }
        return result;
    }

    private Map<String, Object> event(String name, Map<String, Object> body) {
        return map("seq", sequence++, "type", "event", "event", name, "body", body);
    }

    private String encode(Map<String, Object> message) {
        if (message.get("type").equals("response")) {
            message.put("seq", sequence++);
        }
        return JsonRpcFraming.encode(message);
    }

    private static Map<String, Object> map(Object... values) {
        if (values.length % 2 != 0) {
            throw new IllegalArgumentException("Expected key/value pairs");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            result.put((String) values[index], values[index + 1]);
        }
        return result;
    }
}
