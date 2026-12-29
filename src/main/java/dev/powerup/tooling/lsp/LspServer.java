package dev.powerup.tooling.lsp;

import dev.powerup.tooling.json.Json;
import dev.powerup.tooling.lang.LanguageService;
import dev.powerup.tooling.lang.LanguageService.Analysis;
import dev.powerup.tooling.lang.LanguageService.CompletionItem;
import dev.powerup.tooling.lang.LanguageService.CompletionResult;
import dev.powerup.tooling.lang.LanguageService.HoverInfo;
import dev.powerup.tooling.lang.LanguageService.ModuleMember;
import dev.powerup.tooling.lang.LanguageService.SignatureInfo;
import dev.powerup.tooling.lang.LanguageService.SymbolInfo;
import dev.powerup.tooling.lang.ToolDiagnostic;
import dev.powerup.tooling.lang.LanguageService.ToolEdit;
import dev.powerup.tooling.lang.LanguageService.ToolLocation;
import dev.powerup.tooling.lang.SourceFormatter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public final class LspServer {
    public static final int MAX_DOCUMENTS = 64;
    public static final int MAX_DOCUMENT_CHARS = 512 * 1024;
    public static final int MAX_WORKSPACE_SYMBOLS = 256;

    private final LanguageService language;
    private final InputStream input;
    private final OutputStream output;
    private final PrintStream errors;
    private final Map<String, Document> documents = new LinkedHashMap<>();
    private JsonRpcFraming.Decoder decoder = new JsonRpcFraming.Decoder();
    private ArrayList<String> currentOutgoing = new ArrayList<>();
    private boolean initialized;
    private boolean shutdown;
    private boolean running = true;
    private int exitCode;

    private static final class Document {
        private String uri;
        private int version;
        private String text;
        private Analysis analysis;

        private Document(String uri, int version, String text, Analysis analysis) {
            this.uri = uri;
            this.version = version;
            this.text = text;
            this.analysis = analysis;
        }
    }

    public LspServer(InputStream input, OutputStream output, PrintStream errors) {
        this(new LanguageService(), input, output, errors);
    }

    public LspServer(LanguageService language, InputStream input, OutputStream output, PrintStream errors) {
        this.language = Objects.requireNonNull(language, "language");
        this.input = Objects.requireNonNull(input, "input");
        this.output = Objects.requireNonNull(output, "output");
        this.errors = Objects.requireNonNull(errors, "errors");
    }

    public static void main(String[] args) {
        new LspServer(System.in, System.out, System.err).run();
    }

    public void run() {
        byte[] buffer = new byte[8192];
        try {
            while (running) {
                int count = input.read(buffer);
                if (count < 0) {
                    break;
                }
                if (count == 0) {
                    continue;
                }
                decoder.feed(buffer, 0, count);
                while (running) {
                    String message;
                    try {
                        message = decoder.next();
                    } catch (RuntimeException error) {
                        errors.println("JSON-RPC framing error: " + error.getMessage());
                        decoder = new JsonRpcFraming.Decoder();
                        break;
                    }
                    if (message == null) {
                        break;
                    }
                    handleMessage(message);
                }
            }
        } catch (IOException error) {
            errors.println("Language server I/O error: " + error.getMessage());
            exitCode = 1;
        } catch (RuntimeException error) {
            errors.println("Language server error: " + error.getClass().getSimpleName() + ": "
                    + error.getMessage());
            exitCode = 1;
        }
        documents.clear();
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    public Optional<String> documentText(String uri) {
        Document document = documents.get(uri);
        return document == null ? Optional.empty() : Optional.of(document.text);
    }

    public OptionalInt documentVersion(String uri) {
        Document document = documents.get(uri);
        return document == null ? OptionalInt.empty() : OptionalInt.of(document.version);
    }

    public List<String> handleMessage(String body) {
        currentOutgoing = new ArrayList<>();
        Object id = null;
        boolean request = false;
        try {
            Object parsed;
            try {
                parsed = Json.parse(body);
            } catch (RuntimeException error) {
                sendError(null, -32700, "Parse error");
                return outgoing();
            }
            Map<String, Object> message = Json.object(parsed);
            request = message.containsKey("id");
            id = message.get("id");
            String method = Json.string(message.get("method"));
            Map<String, Object> params = message.get("params") == null ? Map.of()
                    : Json.object(message.get("params"));
            dispatch(method, params, request, id);
        } catch (RuntimeException error) {
            if (request) {
                sendError(id, error instanceof IllegalArgumentException ? -32602 : -32603,
                        error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            } else {
                errors.println("Invalid JSON-RPC message: " + error.getMessage());
            }
        }
        return outgoing();
    }

    private List<String> outgoing() {
        List<String> result = List.copyOf(currentOutgoing);
        currentOutgoing = new ArrayList<>();
        return result;
    }

    private void dispatch(String method, Map<String, Object> params, boolean request, Object id) {
        if (shutdown && !method.equals("exit")) {
            if (request) {
                sendError(id, -32600, "Server has been shut down");
            }
            return;
        }
        switch (method) {
            case "initialize" -> {
                initialized = true;
                shutdown = false;
                if (request) {
                    sendResult(id, initializeResult());
                }
            }
            case "initialized" -> {
            }
            case "shutdown" -> {
                shutdown = true;
                documents.clear();
                if (request) {
                    sendResult(id, null);
                }
            }
            case "exit" -> {
                running = false;
                documents.clear();
                if (!shutdown) {
                    exitCode = 1;
                }
            }
            default -> {
                if (!initialized && !method.equals("exit")) {
                    if (request) {
                        sendError(id, -32002, "Server is not initialized");
                    }
                    return;
                }
                dispatchInitialized(method, params, request, id);
            }
        }
    }

    private void dispatchInitialized(String method, Map<String, Object> params, boolean request, Object id) {
        switch (method) {
            case "textDocument/didOpen" -> didOpen(params);
            case "textDocument/didChange" -> didChange(params);
            case "textDocument/didSave" -> didSave(params);
            case "textDocument/didClose" -> didClose(params);
            case "textDocument/completion" -> {
                DocumentAccess access = documentAt(params);
                CompletionResult completion = language.completion(access.document.analysis, access.offset,
                        workspace());
                if (request) {
                    sendResult(id, completionResult(completion));
                }
            }
            case "textDocument/definition" -> {
                DocumentAccess access = documentAt(params);
                List<Map<String, Object>> result = new ArrayList<>();
                for (ToolLocation location : language.definition(access.document.analysis, access.offset)) {
                    result.add(location(location));
                }
                if (result.isEmpty()) {
                    Optional<ModuleMember> member = language.moduleMemberAt(access.document.analysis, access.offset);
                    if (member.isPresent()) {
                        List<Analysis> matches = new ArrayList<>();
                        for (Analysis candidate : workspace().values()) {
                            if (LanguageService.moduleNameMatches(candidate.uri(), member.get().moduleName())) {
                                matches.add(candidate);
                            }
                        }
                        if (matches.size() == 1) {
                            for (ToolLocation location : language.exportedDefinition(matches.get(0),
                                    member.get().memberName())) {
                                result.add(location(location));
                            }
                        }
                    }
                }
                if (request) {
                    sendResult(id, result);
                }
            }
            case "textDocument/references" -> {
                DocumentAccess access = documentAt(params);
                boolean includeDeclaration = params.get("context") == null || Json.object(params.get("context"))
                        .get("includeDeclaration") == null || Json.bool(Json.object(params.get("context"))
                        .get("includeDeclaration"));
                List<ToolLocation> references = language.references(access.document.analysis, access.offset);
                if (!includeDeclaration) {
                    List<ToolLocation> definitions = language.definition(access.document.analysis, access.offset);
                    references = references.stream().filter(reference -> definitions.stream()
                            .noneMatch(definition -> definition.startOffset() == reference.startOffset())).toList();
                }
                if (request) {
                    sendResult(id, references.stream().map(this::location).toList());
                }
            }
            case "textDocument/rename" -> {
                DocumentAccess access = documentAt(params);
                if (documents.size() > 1) {
                    throw new IllegalArgumentException("Cross-document rename is not supported safely");
                }
                String newName = Json.string(params.get("newName"));
                List<Map<String, Object>> edits = new ArrayList<>();
                for (ToolEdit edit : language.rename(access.document.analysis, access.offset, newName)) {
                    edits.add(textEdit(access.document.text, edit));
                }
                if (request) {
                    sendResult(id, map("changes", map(access.document.uri, edits)));
                }
            }
            case "textDocument/documentSymbol" -> {
                Document document = document(params);
                List<Map<String, Object>> result = new ArrayList<>();
                for (SymbolInfo symbol : language.documentSymbols(document.analysis)) {
                    result.add(documentSymbol(document, symbol));
                }
                if (request) {
                    sendResult(id, result);
                }
            }
            case "workspace/symbol" -> {
                String query = params.get("query") == null ? "" : Json.string(params.get("query"));
                List<Map<String, Object>> result = new ArrayList<>();
                for (Document document : documents.values()) {
                    for (SymbolInfo symbol : language.documentSymbols(document.analysis)) {
                        if (!symbol.name().contains(query)) {
                            continue;
                        }
                        result.add(symbolInformation(document, symbol));
                        if (result.size() >= MAX_WORKSPACE_SYMBOLS) {
                            break;
                        }
                    }
                    if (result.size() >= MAX_WORKSPACE_SYMBOLS) {
                        break;
                    }
                }
                if (request) {
                    sendResult(id, result);
                }
            }
            case "textDocument/hover" -> {
                DocumentAccess access = documentAt(params);
                Optional<HoverInfo> hover = language.hover(access.document.analysis, access.offset);
                if (request) {
                    sendResult(id, hover.map(value -> map("contents", map("kind", "markdown", "value",
                            value.markdown()))).orElse(null));
                }
            }
            case "textDocument/signatureHelp" -> {
                DocumentAccess access = documentAt(params);
                Optional<SignatureInfo> signature = language.signatureHelp(access.document.analysis, access.offset);
                if (request) {
                    sendResult(id, signature.map(LspServer::signatureResult).orElse(null));
                }
            }
            case "textDocument/formatting" -> {
                Document document = document(params);
                String formatted = SourceFormatter.format(document.text);
                List<Map<String, Object>> edits = new ArrayList<>();
                if (!formatted.equals(document.text)) {
                    edits.add(textEdit(document.text, new ToolEdit(0, document.text.length(), formatted)));
                }
                if (request) {
                    sendResult(id, edits);
                }
            }
            default -> {
                if (request) {
                    sendError(id, -32601, "Method not found: " + method);
                } else {
                    errors.println("Unknown notification: " + method);
                }
            }
        }
    }

    private Map<String, Object> initializeResult() {
        return map("capabilities", map(
                "textDocumentSync", map("openClose", true, "change", 2, "save", map("includeText", true)),
                "completionProvider", map("triggerCharacters", List.of(".", ":")),
                "definitionProvider", true,
                "referencesProvider", true,
                "renameProvider", map("prepareProvider", false),
                "documentSymbolProvider", true,
                "workspaceSymbolProvider", true,
                "hoverProvider", true,
                "signatureHelpProvider", map("triggerCharacters", List.of("(", ","),
                        "retriggerCharacters", List.of(",")),
                "documentFormattingProvider", true));
    }

    private void didOpen(Map<String, Object> params) {
        Map<String, Object> textDocument = requiredObject(params, "textDocument");
        String uri = requiredUri(textDocument.get("uri"));
        int version = requiredVersion(textDocument.get("version"));
        String text = Json.string(textDocument.get("text"));
        checkDocumentSize(text);
        if (documents.containsKey(uri)) {
            throw new IllegalArgumentException("Document is already open: " + uri);
        }
        if (documents.size() >= MAX_DOCUMENTS) {
            throw new IllegalArgumentException("Document limit reached");
        }
        Document document = new Document(uri, version, text, language.analyze(uri, text));
        documents.put(uri, document);
        publish(document);
    }

    private void didChange(Map<String, Object> params) {
        Map<String, Object> textDocument = requiredObject(params, "textDocument");
        String uri = requiredUri(textDocument.get("uri"));
        int version = requiredVersion(textDocument.get("version"));
        Document document = documents.get(uri);
        if (document == null) {
            throw new IllegalArgumentException("Document is not open: " + uri);
        }
        if (version <= document.version) {
            errors.println("Ignoring stale document update: " + uri);
            return;
        }
        List<Object> changes = Json.array(params.get("contentChanges"));
        String updated = document.text;
        for (Object value : changes) {
            Map<String, Object> change = Json.object(value);
            String replacement = Json.string(change.get("text"));
            if (change.get("range") == null) {
                updated = replacement;
            } else {
                LspPositions.Range range = range(Json.object(change.get("range")));
                int start = LspPositions.offsetAt(updated, range.start());
                int end = LspPositions.offsetAt(updated, range.end());
                if (start < 0 || end < start) {
                    throw new IllegalArgumentException("Invalid incremental change range");
                }
                if (change.get("rangeLength") != null) {
                    long length = Json.integer(change.get("rangeLength"));
                    if (length != end - start) {
                        throw new IllegalArgumentException("Incremental rangeLength mismatch");
                    }
                }
                updated = LspPositions.replace(updated, range, replacement);
            }
            checkDocumentSize(updated);
        }
        document.text = updated;
        document.version = version;
        document.analysis = language.analyze(uri, updated);
        publish(document);
    }

    private void didSave(Map<String, Object> params) {
        Document document = document(params);
        Map<String, Object> textDocument = requiredObject(params, "textDocument");
        if (textDocument.get("text") != null) {
            String text = Json.string(textDocument.get("text"));
            checkDocumentSize(text);
            document.text = text;
        }
        document.analysis = language.analyze(document.uri, document.text);
        publish(document);
    }

    private void didClose(Map<String, Object> params) {
        Map<String, Object> textDocument = requiredObject(params, "textDocument");
        String uri = requiredUri(textDocument.get("uri"));
        Document removed = documents.remove(uri);
        send(map("jsonrpc", "2.0", "method", "textDocument/publishDiagnostics",
                "params", map("uri", uri, "diagnostics", List.of())));
        if (removed == null) {
            errors.println("Closed unknown document: " + uri);
        }
    }

    private void publish(Document document) {
        List<Map<String, Object>> diagnostics = new ArrayList<>();
        for (ToolDiagnostic diagnostic : document.analysis.diagnostics()) {
            diagnostics.add(map("range", rangeMap(document.text, diagnostic.startOffset(),
                            diagnostic.endOffset()),
                    "severity", diagnostic.severity(), "code", diagnostic.code(), "source", "powerup",
                    "message", diagnostic.message()));
        }
        send(map("jsonrpc", "2.0", "method", "textDocument/publishDiagnostics",
                "params", map("uri", document.uri, "diagnostics", diagnostics)));
    }

    private Map<String, Analysis> workspace() {
        Map<String, Analysis> result = new LinkedHashMap<>();
        for (Document document : documents.values()) {
            result.put(document.uri, document.analysis);
        }
        return result;
    }

    private Document document(Map<String, Object> params) {
        Map<String, Object> textDocument = requiredObject(params, "textDocument");
        String uri = requiredUri(textDocument.get("uri"));
        Document document = documents.get(uri);
        if (document == null) {
            throw new IllegalArgumentException("Document is not open: " + uri);
        }
        return document;
    }

    private DocumentAccess documentAt(Map<String, Object> params) {
        Document document = document(params);
        LspPositions.Position lspPosition = position(requiredObject(params, "position"));
        int offset = LspPositions.offsetAt(document.text, lspPosition);
        if (offset < 0) {
            throw new IllegalArgumentException("Position is outside the document");
        }
        return new DocumentAccess(document, offset);
    }

    private record DocumentAccess(Document document, int offset) {
    }

    private static Map<String, Object> completionResult(CompletionResult completion) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (CompletionItem item : completion.items()) {
            items.add(map("label", item.label(), "kind", completionKind(item.kind()), "detail", item.detail()));
        }
        return map("isIncomplete", completion.incomplete(), "items", items);
    }

    private static int completionKind(String kind) {
        return switch (kind) {
            case "keyword" -> 14;
            case "function" -> 3;
            case "class" -> 7;
            case "module" -> 9;
            default -> 6;
        };
    }

    private Map<String, Object> location(ToolLocation location) {
        Document document = documents.get(location.uri());
        if (document == null) {
            throw new IllegalArgumentException("Location document is not open");
        }
        return map("uri", location.uri(), "range", rangeMap(document.text, location.startOffset(),
                location.endOffset()));
    }

    private static Map<String, Object> rangeMap(String text, int start, int end) {
        LspPositions.Range range = LspPositions.range(text, start, end);
        return map("start", positionMap(range.start()), "end", positionMap(range.end()));
    }

    private static Map<String, Object> positionMap(LspPositions.Position position) {
        return map("line", position.line(), "character", position.character());
    }

    private static Map<String, Object> textEdit(String text, ToolEdit edit) {
        return map("range", rangeMap(text, edit.startOffset(), edit.endOffset()), "newText", edit.newText());
    }

    private static Map<String, Object> documentSymbol(Document document, SymbolInfo symbol) {
        Map<String, Object> range = rangeMap(document.text, symbol.startOffset(), symbol.endOffset());
        return map("name", symbol.name(), "kind", symbolKind(symbol.kind()), "range", range,
                "selectionRange", range);
    }

    private static Map<String, Object> symbolInformation(Document document, SymbolInfo symbol) {
        return map("name", symbol.name(), "kind", symbolKind(symbol.kind()),
                "location", map("uri", document.uri,
                        "range", rangeMap(document.text, symbol.startOffset(), symbol.endOffset())));
    }

    private static int symbolKind(String kind) {
        return switch (kind) {
            case "CLASS" -> 5;
            case "FUNCTION" -> 12;
            case "METHOD" -> 6;
            case "FIELD", "CLASS_ATTRIBUTE" -> 8;
            case "MODULE_GLOBAL" -> 2;
            default -> 13;
        };
    }

    private static Map<String, Object> signatureResult(SignatureInfo signature) {
        List<Map<String, Object>> parameters = new ArrayList<>();
        for (String parameter : signature.parameters()) {
            parameters.add(map("label", parameter));
        }
        return map("signatures", List.of(map("label", signature.label(), "parameters", parameters)),
                "activeSignature", 0, "activeParameter", signature.activeParameter());
    }

    private static LspPositions.Range range(Map<String, Object> value) {
        return new LspPositions.Range(position(value.get("start")), position(value.get("end")));
    }

    private static LspPositions.Position position(Object value) {
        Map<String, Object> object = Json.object(value);
        return new LspPositions.Position((int) Json.integer(object.get("line")),
                (int) Json.integer(object.get("character")));
    }

    private static Map<String, Object> requiredObject(Map<String, Object> params, String key) {
        if (params.get(key) == null) {
            throw new IllegalArgumentException("Missing parameter: " + key);
        }
        return Json.object(params.get(key));
    }

    private static String requiredUri(Object value) {
        String uri = Json.string(value);
        if (uri.isBlank() || uri.length() > 2048) {
            throw new IllegalArgumentException("Invalid document URI");
        }
        return uri;
    }

    private static int requiredVersion(Object value) {
        long version = Json.integer(value);
        if (version < 0 || version > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid document version");
        }
        return (int) version;
    }

    private static void checkDocumentSize(String text) {
        if (text.length() > MAX_DOCUMENT_CHARS) {
            throw new IllegalArgumentException("Document size limit reached");
        }
    }

    private void sendResult(Object id, Object result) {
        send(map("jsonrpc", "2.0", "id", id, "result", result));
    }

    private void sendError(Object id, int code, String message) {
        send(map("jsonrpc", "2.0", "id", id, "error", map("code", code, "message", message)));
    }

    private void send(Map<String, Object> message) {
        String encoded = JsonRpcFraming.encode(message);
        currentOutgoing.add(encoded);
        try {
            output.write(encoded.getBytes(StandardCharsets.UTF_8));
            output.flush();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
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
