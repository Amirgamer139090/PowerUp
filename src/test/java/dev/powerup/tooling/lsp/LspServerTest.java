package dev.powerup.tooling.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.tooling.json.Json;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LspServerTest {
    private LspServer server;
    private int nextId;

    @BeforeEach
    void setUp() {
        server = new LspServer(InputStream.nullInputStream(), new ByteArrayOutputStream(),
                new PrintStream(new ByteArrayOutputStream()));
        nextId = 1;
        call("initialize", Map.of(), true);
    }

    private List<Map<String, Object>> call(String method, Object params, boolean request) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        message.put("params", params);
        if (request) {
            message.put("id", nextId++);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (String frame : server.handleMessage(Json.stringify(message))) {
            result.add(Json.object(Json.parse(JsonRpcFraming.decode(frame))));
        }
        return result;
    }

    private Map<String, Object> response(List<Map<String, Object>> messages) {
        return messages.stream().filter(message -> message.containsKey("id")).findFirst().orElseThrow();
    }

    private List<Object> diagnostics(List<Map<String, Object>> messages) {
        return messages.stream().filter(message -> message.get("method").equals("textDocument/publishDiagnostics"))
                .map(message -> Json.array(Json.object(message.get("params")).get("diagnostics")))
                .findFirst().orElseThrow();
    }

    private void open(String uri, int version, String text) {
        call("textDocument/didOpen", Map.of("textDocument", Map.of("uri", uri, "version", version,
                "text", text)), false);
    }

    private Map<String, Object> position(int line, int character) {
        return Map.of("line", line, "character", character);
    }

    private Map<String, Object> documentPosition(String uri, int line, int character) {
        return Map.of("textDocument", Map.of("uri", uri), "position", position(line, character));
    }

    @Test
    void framingHandlesMultipleMessagesAndMalformedInput() {
        String first = JsonRpcFraming.encode(Map.of("jsonrpc", "2.0", "id", 1, "result", "😀"));
        String second = JsonRpcFraming.encode(Map.of("jsonrpc", "2.0", "id", 2, "result", true));
        JsonRpcFraming.Decoder decoder = new JsonRpcFraming.Decoder();
        byte[] bytes = (first + second).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        decoder.feed(bytes, 0, bytes.length);
        assertTrue(Json.object(Json.parse(decoder.next())).containsKey("result"));
        assertTrue(Json.object(Json.parse(decoder.next())).containsKey("result"));
        assertEquals(null, decoder.next());
        assertThrows(IllegalArgumentException.class, () -> JsonRpcFraming.decode("Content-Length: no\r\n\r\n{}"));
        assertDoesNotThrow(() -> server.handleMessage("{not json"));
        assertTrue(response(call("unknown/method", Map.of(), true)).containsKey("error"));
    }

    @Test
    void stdioRunUsesFramedProtocolInputAndOutput() {
        String input = JsonRpcFraming.encode(Map.of("jsonrpc", "2.0", "id", 1,
                "method", "initialize", "params", Map.of()))
                + JsonRpcFraming.encode(Map.of("jsonrpc", "2.0", "id", 2,
                "method", "shutdown", "params", Map.of()))
                + JsonRpcFraming.encode(Map.of("jsonrpc", "2.0", "method", "exit"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        LspServer stdio = new LspServer(new java.io.ByteArrayInputStream(
                input.getBytes(java.nio.charset.StandardCharsets.UTF_8)), output,
                new PrintStream(new ByteArrayOutputStream()));
        stdio.run();
        String protocol = output.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(protocol.contains("Content-Length:"));
        assertTrue(protocol.contains("capabilities"));
    }

    @Test
    void lifecycleShutdownAndExitAreSupported() {
        Map<String, Object> initialized = response(call("initialize", Map.of(), true));
        assertTrue(Json.object(initialized.get("result")).containsKey("capabilities"));
        Map<String, Object> shutdown = response(call("shutdown", Map.of(), true));
        assertEquals(null, shutdown.get("result"));
        assertTrue(call("exit", Map.of(), false).isEmpty());
    }

    @Test
    void documentsVersionsDiagnosticsAndCloseAreIsolated() {
        open("file:///one.pu", 1, "x = 1\n");
        open("file:///two.pu", 1, "x = $\n");
        assertTrue(diagnostics(call("textDocument/didSave", Map.of("textDocument", Map.of("uri",
                "file:///two.pu")), false)).size() > 0);
        call("textDocument/didChange", Map.of("textDocument", Map.of("uri", "file:///two.pu", "version", 2),
                "contentChanges", List.of(Map.of("text", "x = 2\n"))), false);
        assertEquals("x = 2\n", server.documentText("file:///two.pu").orElseThrow());
        call("textDocument/didChange", Map.of("textDocument", Map.of("uri", "file:///two.pu", "version", 1),
                "contentChanges", List.of(Map.of("text", "x = $\n"))), false);
        assertEquals("x = 2\n", server.documentText("file:///two.pu").orElseThrow());
        assertEquals(2, server.documentVersion("file:///two.pu").orElseThrow());
        call("textDocument/didClose", Map.of("textDocument", Map.of("uri", "file:///two.pu")), false);
        assertTrue(server.documentText("file:///two.pu").isEmpty());
        assertTrue(server.documentText("file:///one.pu").isPresent());
        assertTrue(diagnostics(call("textDocument/didClose", Map.of("textDocument", Map.of("uri",
                "file:///one.pu")), false)).isEmpty());
    }

    @Test
    void incrementalUnicodeChangesAndDiagnosticsClearingWork() {
        String uri = "file:///unicode.pu";
        open(uri, 1, "x = \"😀\"\n");
        Map<String, Object> change = Map.of("range", Map.of("start", position(0, 5), "end", position(0, 7)),
                "rangeLength", 2, "text", "A");
        call("textDocument/didChange", Map.of("textDocument", Map.of("uri", uri, "version", 2),
                "contentChanges", List.of(change)), false);
        assertEquals("x = \"A\"\n", server.documentText(uri).orElseThrow());
        call("textDocument/didChange", Map.of("textDocument", Map.of("uri", uri, "version", 3),
                "contentChanges", List.of(Map.of("text", "x = $\n"))), false);
        assertTrue(diagnostics(call("textDocument/didSave", Map.of("textDocument", Map.of("uri", uri)),
                false)).size() > 0);
        call("textDocument/didChange", Map.of("textDocument", Map.of("uri", uri, "version", 4),
                "contentChanges", List.of(Map.of("text", "x = 1\n"))), false);
        assertTrue(diagnostics(call("textDocument/didSave", Map.of("textDocument", Map.of("uri", uri)),
                false)).isEmpty());
    }

    @Test
    void navigationSymbolsHoverSignatureAndFormattingAreRealEndpoints() {
        String uri = "file:///main.pu";
        String source = "def add(a, b):\n    return a + b\nresult = add(1, 2)   \n";
        open(uri, 1, source);
        int callOffset = source.indexOf("add(1");
        LspPositions.Position callPosition = LspPositions.positionAt(source, callOffset);
        Map<String, Object> definition = response(call("textDocument/definition", documentPosition(uri,
                callPosition.line(), callPosition.character()), true));
        assertFalse(Json.array(definition.get("result")).isEmpty());
        Map<String, Object> references = response(call("textDocument/references", Map.of(
                "textDocument", Map.of("uri", uri),
                "position", position(callPosition.line(), callPosition.character()),
                "context", Map.of("includeDeclaration", true)), true));
        assertTrue(Json.array(references.get("result")).size() >= 2);
        Map<String, Object> symbols = response(call("textDocument/documentSymbol", Map.of(
                "textDocument", Map.of("uri", uri)), true));
        assertFalse(Json.array(symbols.get("result")).isEmpty());
        Map<String, Object> workspace = response(call("workspace/symbol", Map.of("query", "add"), true));
        assertFalse(Json.array(workspace.get("result")).isEmpty());
        Map<String, Object> hover = response(call("textDocument/hover", documentPosition(uri,
                callPosition.line(), callPosition.character()), true));
        assertTrue(Json.object(hover.get("result")).containsKey("contents"));
        LspPositions.Position signaturePosition = LspPositions.positionAt(source, source.indexOf("1, 2") + 3);
        Map<String, Object> signature = response(call("textDocument/signatureHelp", documentPosition(uri,
                signaturePosition.line(), signaturePosition.character()), true));
        assertEquals(1L, Json.object(signature.get("result")).get("activeParameter"));
        Map<String, Object> formatting = response(call("textDocument/formatting", Map.of(
                "textDocument", Map.of("uri", uri), "options", Map.of()), true));
        assertEquals(1, Json.array(formatting.get("result")).size());
    }

    @Test
    void importedDefinitionAndCompletionUseOpenWorkspaceModules() {
        open("file:///alpha.pu", 1, "def value():\n    return 7\nexport value\n");
        String uri = "file:///main.pu";
        String source = "import alpha\nresult = alpha.value()\n";
        open(uri, 1, source);
        int member = source.indexOf("value", source.indexOf("alpha."));
        LspPositions.Position memberPosition = LspPositions.positionAt(source, member);
        Map<String, Object> definition = response(call("textDocument/definition", documentPosition(uri,
                memberPosition.line(), memberPosition.character()), true));
        List<Object> locations = Json.array(definition.get("result"));
        assertEquals(1, locations.size());
        assertEquals("file:///alpha.pu", Json.object(locations.get(0)).get("uri"));
        LspPositions.Position completionPosition = LspPositions.positionAt(source, member + 2);
        Map<String, Object> completion = response(call("textDocument/completion", documentPosition(uri,
                completionPosition.line(), completionPosition.character()), true));
        assertTrue(Json.array(Json.object(completion.get("result")).get("items")).stream()
                .anyMatch(item -> Json.object(item).get("label").equals("value")));
    }

    @Test
    void renameReturnsOnlyIdentifierEdits() {
        String uri = "file:///rename.pu";
        String source = "x = 1\ndef f(x):\n    return x\ntext = \"x\"\n";
        open(uri, 1, source);
        int use = source.indexOf("return x") + 7;
        LspPositions.Position position = LspPositions.positionAt(source, use);
        Map<String, Object> result = response(call("textDocument/rename", Map.of(
                "textDocument", Map.of("uri", uri),
                "position", position(position.line(), position.character()), "newName", "renamed"), true));
        Map<String, Object> changes = Json.object(Json.object(result.get("result")).get("changes"));
        List<Object> edits = Json.array(changes.get(uri));
        assertEquals(2, edits.size());
        for (Object edit : edits) {
            assertEquals("renamed", Json.object(edit).get("newText"));
        }
    }

    private static void assertDoesNotThrow(Runnable runnable) {
        try {
            runnable.run();
        } catch (RuntimeException error) {
            throw new AssertionError(error);
        }
    }
}
