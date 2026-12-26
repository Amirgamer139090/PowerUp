package dev.powerup.tooling.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.tooling.json.Json;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class Stage15ToolingStressTest {
    private LspServer server;
    private int nextId;

    @BeforeEach
    void setUp() {
        server = new LspServer(InputStream.nullInputStream(), new ByteArrayOutputStream(),
                new PrintStream(new ByteArrayOutputStream()));
        nextId = 1;
        call("initialize", Map.of(), true);
    }

    @Test
    void repeatedUpdatesStaleVersionsAndDocumentLimitsAreSafe() {
        String uri = "file:///stress.pu";
        open(uri, 1, "x = 0\n");
        for (int version = 2; version <= 201; version++) {
            call("textDocument/didChange", Map.of("textDocument", Map.of("uri", uri, "version", version),
                    "contentChanges", List.of(Map.of("text", "x = " + version + "\n"))), false);
        }
        assertEquals(201, server.documentVersion(uri).orElseThrow());
        assertEquals("x = 201\n", server.documentText(uri).orElseThrow());
        call("textDocument/didChange", Map.of("textDocument", Map.of("uri", uri, "version", 2),
                "contentChanges", List.of(Map.of("text", "x = $\n"))), false);
        assertEquals("x = 201\n", server.documentText(uri).orElseThrow());
        call("textDocument/didClose", Map.of("textDocument", Map.of("uri", uri)), false);
        assertTrue(server.documentText(uri).isEmpty());

        for (int index = 0; index < LspServer.MAX_DOCUMENTS; index++) {
            open("file:///doc" + index + ".pu", 1, "x = 1\n");
        }
        Map<String, Object> overflow = response("textDocument/didOpen", Map.of("textDocument", Map.of(
                "uri", "file:///overflow.pu", "version", 1, "text", "x = 1\n")), true);
        assertTrue(overflow.containsKey("error"));
        assertTrue(server.documentText("file:///overflow.pu").isEmpty());
    }

    @Test
    void malformedMessagesAndOversizedDocumentsDoNotCorruptServerState() {
        Random random = new Random(0x15A50L);
        for (int index = 0; index < 200; index++) {
            byte[] bytes = new byte[random.nextInt(80)];
            random.nextBytes(bytes);
            server.handleMessage(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1));
        }
        String uri = "file:///oversized.pu";
        Map<String, Object> response = response("textDocument/didOpen", Map.of("textDocument", Map.of(
                "uri", uri, "version", 1, "text", " ".repeat(LspServer.MAX_DOCUMENT_CHARS + 1))), true);
        assertTrue(response.containsKey("error"));
        assertTrue(server.documentText(uri).isEmpty());
        open("file:///valid.pu", 1, "x = 1\n");
        assertEquals("x = 1\n", server.documentText("file:///valid.pu").orElseThrow());
    }

    private Map<String, Object> response(String method, Object params, boolean request) {
        return call(method, params, request).stream().filter(message -> message.containsKey("id")).findFirst().orElseThrow();
    }

    private void open(String uri, int version, String text) {
        call("textDocument/didOpen", Map.of("textDocument", Map.of("uri", uri, "version", version, "text", text)), false);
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
}
