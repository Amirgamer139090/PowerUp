package dev.powerup.tooling.lang;

import dev.powerup.compiler.CompilationDiagnostic;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilerOptions;
import dev.powerup.language.BindingReference;
import dev.powerup.language.BuiltinRegistry;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.LexicalDiagnostic;
import dev.powerup.language.NameResolver;
import dev.powerup.language.Parser;
import dev.powerup.language.ParserDiagnostic;
import dev.powerup.language.ParseResult;
import dev.powerup.language.ResolutionResult;
import dev.powerup.language.Scope;
import dev.powerup.language.SourceLocation;
import dev.powerup.language.Symbol;
import dev.powerup.language.Token;
import dev.powerup.language.TokenType;
import dev.powerup.language.ValidationResult;
import dev.powerup.language.Validator;
import dev.powerup.language.ast.Ast.ExportStatement;
import dev.powerup.language.ast.Ast.FromImportStatement;
import dev.powerup.language.ast.Ast.FunctionDefinition;
import dev.powerup.language.ast.Ast.ImportStatement;
import dev.powerup.language.ast.Ast.Name;
import dev.powerup.language.ast.Ast.Statement;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.vm.NativeRegistries;
import dev.powerup.runtime.vm.StandardLibraryModuleLoader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class LanguageService {
    public static final int MAX_DIAGNOSTICS = 256;
    public static final int MAX_COMPLETIONS = 256;
    public static final int MAX_REFERENCES = 512;
    public static final int MAX_SYMBOLS = 256;

    public record Analysis(String uri, String text, LexerResult lexed, ParseResult parsed,
                           Optional<ResolutionResult> resolution, Optional<ValidationResult> validation,
                           Optional<CompilationResult> compilation, List<ToolDiagnostic> diagnostics) {
        public Analysis {
            diagnostics = List.copyOf(diagnostics);
        }

        public boolean isUsable() {
            return lexed.diagnostics().isEmpty() && !parsed.hasErrors()
                    && resolution.isPresent() && !resolution.orElseThrow().hasErrors()
                    && validation.isPresent() && !validation.orElseThrow().hasErrors();
        }
    }

    public record ToolLocation(String uri, int startOffset, int endOffset) {
    }

    public record ToolEdit(int startOffset, int endOffset, String newText) {
    }

    public record CompletionItem(String label, String kind, String detail) {
    }

    public record CompletionResult(List<CompletionItem> items, boolean incomplete) {
        public CompletionResult {
            items = List.copyOf(items);
        }
    }

    public record HoverInfo(String markdown) {
    }

    public record SignatureInfo(String label, List<String> parameters, int activeParameter) {
        public SignatureInfo {
            parameters = List.copyOf(parameters);
        }
    }

    public record SymbolInfo(String name, String kind, int startOffset, int endOffset) {
    }

    public record ModuleMember(String moduleName, String memberName, int moduleOffset) {
    }

    private Map<String, Set<String>> standardExports;

    public Analysis analyze(String uri, String text) {
        LexerResult lexed;
        List<ToolDiagnostic> diagnostics = new ArrayList<>();
        try {
            lexed = Lexer.lex(text);
        } catch (RuntimeException error) {
            lexed = Lexer.lex("");
            diagnostics.add(new ToolDiagnostic("LEXER_INTERNAL_ERROR",
                    "Lexer failed: " + error.getClass().getSimpleName(), 1, 0, 0));
        }
        for (LexicalDiagnostic diagnostic : lexed.diagnostics()) {
            add(diagnostics, diagnostic.location(), diagnostic.code(), diagnostic.message(), text);
        }
        ParseResult parsed;
        try {
            parsed = Parser.parse(lexed.tokens());
        } catch (RuntimeException error) {
            parsed = Parser.parse(List.of());
            diagnostics.add(new ToolDiagnostic("PARSER_INTERNAL_ERROR",
                    "Parser failed: " + error.getClass().getSimpleName(), 1, 0, 0));
        }
        for (ParserDiagnostic diagnostic : parsed.diagnostics()) {
            add(diagnostics, diagnostic.location(), diagnostic.code(), diagnostic.message(), text);
        }
        Optional<ResolutionResult> resolution = Optional.empty();
        Optional<ValidationResult> validation = Optional.empty();
        Optional<CompilationResult> compilation = Optional.empty();
        if (!parsed.hasErrors()) {
            try {
                ValidationResult validated = Validator.validate(parsed.program());
                validation = Optional.of(validated);
                for (var diagnostic : validated.diagnostics()) {
                    add(diagnostics, diagnostic.location(), diagnostic.code(), diagnostic.message(), text);
                }
            } catch (RuntimeException error) {
                diagnostics.add(new ToolDiagnostic("VALIDATION_INTERNAL_ERROR",
                        "Validation failed: " + error.getClass().getSimpleName(), 1, 0, 0));
            }
            try {
                ResolutionResult resolved = NameResolver.resolve(parsed.program());
                resolution = Optional.of(resolved);
                for (var diagnostic : resolved.diagnostics()) {
                    add(diagnostics, diagnostic.location(), diagnostic.code(), diagnostic.message(), text);
                }
            } catch (RuntimeException error) {
                diagnostics.add(new ToolDiagnostic("RESOLUTION_INTERNAL_ERROR",
                        "Name resolution failed: " + error.getClass().getSimpleName(), 1, 0, 0));
            }
            if (lexed.diagnostics().isEmpty() && validation.isPresent() && !validation.orElseThrow().hasErrors()
                    && resolution.isPresent() && !resolution.orElseThrow().hasErrors()) {
                try {
                    CompilationResult compiled = Compiler.compile(parsed.program(),
                            CompilerOptions.defaultsWithSourceMaps(uri));
                    compilation = Optional.of(compiled);
                    for (CompilationDiagnostic diagnostic : compiled.diagnostics()) {
                        add(diagnostics, diagnostic.location(), diagnostic.code(), diagnostic.message(), text);
                    }
                } catch (RuntimeException error) {
                    diagnostics.add(new ToolDiagnostic("COMPILER_INTERNAL_ERROR",
                            "Compiler failed: " + error.getClass().getSimpleName(), 1, 0, 0));
                }
            }
        }
        if (diagnostics.size() > MAX_DIAGNOSTICS) {
            diagnostics = new ArrayList<>(diagnostics.subList(0, MAX_DIAGNOSTICS - 1));
            diagnostics.add(new ToolDiagnostic("DIAGNOSTIC_LIMIT",
                    "Additional frontend diagnostics were omitted to enforce the diagnostic limit", 1, 0, 0));
        }
        return new Analysis(uri, text, lexed, parsed, resolution, validation, compilation, diagnostics);
    }

    public List<ToolLocation> definition(Analysis analysis, int offset) {
        Optional<Symbol> found = findSymbol(analysis, offset);
        if (found.isEmpty()) {
            return List.of();
        }
        Symbol symbol = found.orElseThrow();
        List<ToolLocation> result = new ArrayList<>();
        for (SourceLocation location : symbol.declarationLocations()) {
            result.add(location(analysis, location, symbol.name()));
        }
        result.sort(Comparator.comparingInt(ToolLocation::startOffset));
        return List.copyOf(result);
    }

    public List<ToolLocation> references(Analysis analysis, int offset) {
        Optional<Symbol> found = findSymbol(analysis, offset);
        if (found.isEmpty()) {
            return List.of();
        }
        Symbol symbol = found.orElseThrow();
        Map<Integer, ToolLocation> locations = new TreeMap<>();
        for (BindingReference reference : analysis.resolution.orElseThrow().references()) {
            if (reference.symbolId() == symbol.id()) {
                ToolLocation location = location(analysis, reference.location(), reference.name());
                locations.put(location.startOffset(), location);
            }
        }
        for (SourceLocation declaration : symbol.declarationLocations()) {
            ToolLocation location = location(analysis, declaration, symbol.name());
            locations.putIfAbsent(location.startOffset(), location);
        }
        if (locations.size() > MAX_REFERENCES) {
            throw new IllegalArgumentException("Reference limit exceeded");
        }
        return List.copyOf(locations.values());
    }

    public List<ToolEdit> rename(Analysis analysis, int offset, String newName) {
        if (!isIdentifier(newName)) {
            throw new IllegalArgumentException("Rename target is not a valid identifier");
        }
        Symbol symbol = requireSymbol(analysis, offset);
        Map<Integer, ToolEdit> edits = new TreeMap<>();
        for (BindingReference reference : analysis.resolution.orElseThrow().references()) {
            if (reference.symbolId() == symbol.id()) {
                addRename(analysis, reference.location(), reference.name(), symbol.name(), newName, edits);
            }
        }
        for (SourceLocation declaration : symbol.declarationLocations()) {
            addRename(analysis, declaration, symbol.name(), symbol.name(), newName, edits);
        }
        if (edits.isEmpty()) {
            throw new IllegalArgumentException("No safe rename edits were found");
        }
        int previousEnd = -1;
        for (ToolEdit edit : edits.values()) {
            if (edit.startOffset() < previousEnd) {
                throw new IllegalArgumentException("Overlapping rename edits");
            }
            previousEnd = edit.endOffset();
        }
        return List.copyOf(edits.values());
    }

    public List<SymbolInfo> documentSymbols(Analysis analysis) {
        if (!analysis.isUsable()) {
            return List.of();
        }
        List<SymbolInfo> result = new ArrayList<>();
        for (Symbol symbol : analysis.resolution.orElseThrow().symbols()) {
            if (!symbol.declared() || symbol.name().startsWith("<")) {
                continue;
            }
            for (SourceLocation location : symbol.declarationLocations()) {
                if (result.size() >= MAX_SYMBOLS) {
                    return List.copyOf(result);
                }
                ToolLocation toolLocation = location(analysis, location, symbol.name());
                result.add(new SymbolInfo(symbol.name(), symbol.kind().name(), toolLocation.startOffset(),
                        toolLocation.endOffset()));
            }
        }
        result.sort(Comparator.comparingInt(SymbolInfo::startOffset).thenComparing(SymbolInfo::name));
        return List.copyOf(result);
    }

    public Set<String> exportedSymbols(Analysis analysis) {
        Set<String> result = new TreeSet<>();
        for (Statement statement : analysis.parsed.program().statements()) {
            if (statement instanceof ExportStatement export) {
                for (Name name : export.names()) {
                    result.add(name.name());
                }
            }
        }
        return Set.copyOf(result);
    }

    public Optional<ModuleMember> moduleMemberAt(Analysis analysis, int offset) {
        if (!analysis.isUsable()) {
            return Optional.empty();
        }
        List<Token> tokens = analysis.lexed().tokens().stream()
                .filter(token -> token.type() != TokenType.NEWLINE && token.type() != TokenType.INDENT
                        && token.type() != TokenType.DEDENT && token.type() != TokenType.EOF)
                .toList();
        for (int index = 2; index < tokens.size(); index++) {
            Token member = tokens.get(index);
            if (member.type() != TokenType.IDENTIFIER || !contains(member.location(), member.lexeme().length(), offset)
                    || tokens.get(index - 1).type() != TokenType.DOT
                    || tokens.get(index - 2).type() != TokenType.IDENTIFIER) {
                continue;
            }
            Token moduleToken = tokens.get(index - 2);
            for (BindingReference reference : analysis.resolution.orElseThrow().references()) {
                if (reference.location().offset() == moduleToken.location().offset()
                        && reference.name().equals(moduleToken.lexeme())) {
                    String module = moduleForBinding(analysis, reference.name());
                    if (!module.isEmpty()) {
                        return Optional.of(new ModuleMember(module, member.lexeme(), moduleToken.location().offset()));
                    }
                }
            }
        }
        return Optional.empty();
    }

    public List<ToolLocation> exportedDefinition(Analysis module, String memberName) {
        if (!module.isUsable() || !exportedSymbols(module).contains(memberName)) {
            return List.of();
        }
        ResolutionResult resolution = module.resolution.orElseThrow();
        List<ToolLocation> result = new ArrayList<>();
        for (Symbol symbol : resolution.symbols()) {
            if (symbol.scopeId() != resolution.moduleScope().id() || !symbol.name().equals(memberName)
                    || !symbol.declared()) {
                continue;
            }
            for (SourceLocation declaration : symbol.declarationLocations()) {
                result.add(location(module, declaration, symbol.name()));
            }
        }
        return List.copyOf(result);
    }

    public static boolean moduleNameMatches(String uri, String moduleName) {
        String path = uri;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String filename = path.substring(path.lastIndexOf('/') + 1);
        if (filename.endsWith(".pu")) {
            filename = filename.substring(0, filename.length() - 3);
        }
        if (filename.equals(moduleName)) {
            return true;
        }
        return path.endsWith("/" + moduleName.replace('.', '/') + ".pu");
    }

    public static String moduleName(String uri) {
        String path = uri;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String filename = path.substring(path.lastIndexOf('/') + 1);
        return filename.endsWith(".pu") ? filename.substring(0, filename.length() - 3) : filename;
    }

    private static String moduleForBinding(Analysis analysis, String binding) {
        for (Statement statement : analysis.parsed.program().statements()) {
            if (statement instanceof ImportStatement importStatement) {
                for (ImportStatement.ModuleAlias module : importStatement.modules()) {
                    if (module.bindingName().equals(binding)) {
                        return module.moduleName();
                    }
                }
            } else if (statement instanceof FromImportStatement importStatement) {
                for (FromImportStatement.ImportName imported : importStatement.names()) {
                    if (imported.bindingName().equals(binding)) {
                        return importStatement.moduleName();
                    }
                }
            }
        }
        return "";
    }

    public CompletionResult completion(Analysis analysis, int offset) {
        return completion(analysis, offset, Map.of());
    }

    public CompletionResult completion(Analysis analysis, int offset, Map<String, Analysis> workspace) {
        if (offset < 0 || offset > analysis.text().length()) {
            return new CompletionResult(List.of(), true);
        }
        String prefix = identifierPrefix(analysis.text(), offset);
        String memberModule = memberAccessModule(analysis.text(), offset, prefix);
        if (!memberModule.isEmpty()) {
            Set<String> exports = new TreeSet<>(standardExports().getOrDefault(memberModule, Set.of()));
            boolean known = standardExports().containsKey(memberModule);
            for (Analysis document : workspace.values()) {
                if (moduleNameMatches(document.uri(), memberModule)) {
                    known = true;
                    exports.addAll(exportedSymbols(document));
                }
            }
            List<CompletionItem> result = completionItems(exports, "module-" + memberModule, prefix, 9);
            return new CompletionResult(result, !known);
        }
        Map<String, CompletionItem> items = new TreeMap<>();
        for (String keyword : Lexer.keywords()) {
            items.putIfAbsent(keyword, new CompletionItem(keyword, "keyword", "Power Up! keyword"));
        }
        for (String builtin : BuiltinRegistry.defaults().names()) {
            items.putIfAbsent(builtin, new CompletionItem(builtin, "function", "built-in"));
        }
        for (String module : standardExports().keySet()) {
            items.putIfAbsent(module, new CompletionItem(module, "module", "standard-library module"));
        }
        for (Analysis document : workspace.values()) {
            String module = moduleName(document.uri());
            if (!module.isEmpty()) {
                items.putIfAbsent(module, new CompletionItem(module, "module", "workspace module"));
            }
        }
        if (analysis.resolution.isPresent()) {
            Scope scope = scopeAt(analysis, offset);
            Map<String, Symbol> visible = visibleSymbols(analysis.resolution.orElseThrow(), scope);
            for (Symbol symbol : visible.values()) {
                if (symbol.name().startsWith("<")) {
                    continue;
                }
                items.putIfAbsent(symbol.name(), new CompletionItem(symbol.name(), completionKind(symbol),
                        symbol.kind().name().toLowerCase()));
            }
        }
        List<CompletionItem> result = new ArrayList<>();
        for (CompletionItem item : items.values()) {
            if (prefix.isEmpty() || item.label().startsWith(prefix)) {
                result.add(item);
                if (result.size() >= MAX_COMPLETIONS) {
                    return new CompletionResult(List.copyOf(result), true);
                }
            }
        }
        return new CompletionResult(List.copyOf(result), !analysis.resolution.isPresent());
    }

    public Optional<HoverInfo> hover(Analysis analysis, int offset) {
        if (offset < 0 || offset > analysis.text().length()) {
            return Optional.empty();
        }
        Token token = tokenAt(analysis.lexed().tokens(), offset);
        if (token != null && token.type() != TokenType.IDENTIFIER && Lexer.keywords().contains(token.lexeme())) {
            return Optional.of(new HoverInfo("Power Up! keyword `" + token.lexeme() + "`"));
        }
        Symbol symbol = findSymbol(analysis, offset).orElse(null);
        if (symbol != null) {
            String kind = symbol.kind().name().toLowerCase();
            if (symbol.kind() == dev.powerup.language.SymbolKind.FUNCTION) {
                FunctionDefinition function = functionFor(analysis.resolution.orElseThrow(), symbol).orElse(null);
                if (function != null) {
                    return Optional.of(new HoverInfo("function `" + signature(function) + "`"));
                }
            }
            return Optional.of(new HoverInfo(kind + " `" + symbol.name() + "`"));
        }
        String module = moduleAt(analysis.text(), offset);
        if (!module.isEmpty() && standardExports().containsKey(module)) {
            return Optional.of(new HoverInfo("standard-library module `" + module + "`"));
        }
        return Optional.empty();
    }

    public Optional<SignatureInfo> signatureHelp(Analysis analysis, int offset) {
        if (!analysis.isUsable()) {
            return Optional.empty();
        }
        CallCandidate call = callAt(analysis.lexed().tokens(), offset);
        if (call == null) {
            return Optional.empty();
        }
        Symbol symbol = null;
        int bestReference = -1;
        for (BindingReference reference : analysis.resolution.orElseThrow().references()) {
            if (reference.name().equals(call.name) && reference.location().offset() <= call.openOffset
                    && reference.location().offset() > bestReference) {
                symbol = analysis.resolution.orElseThrow().symbol(reference.symbolId());
                bestReference = reference.location().offset();
            }
        }
        if (symbol == null) {
            Scope scope = scopeAt(analysis, call.openOffset);
            symbol = visibleSymbols(analysis.resolution.orElseThrow(), scope).get(call.name);
        }
        if (symbol == null) {
            return Optional.empty();
        }
        FunctionDefinition function = functionFor(analysis.resolution.orElseThrow(), symbol).orElse(null);
        if (function == null) {
            return Optional.empty();
        }
        List<String> parameters = function.parameters().stream().map(Name::name).toList();
        int active = (int) call.commaOffsets.stream().filter(position -> position < offset).count();
        if (!parameters.isEmpty()) {
            active = Math.min(active, parameters.size() - 1);
        }
        return Optional.of(new SignatureInfo(signature(function), parameters, active));
    }

    public Map<String, Set<String>> standardExports() {
        if (standardExports != null) {
            return standardExports;
        }
        Map<String, Set<String>> result = new TreeMap<>();
        try {
            StandardLibraryModuleLoader loader = new StandardLibraryModuleLoader(null);
            for (String name : NativeRegistries.createDefault().moduleNames()) {
                result.put(name, Set.of());
                try {
                    PbcModule module = loader.loadModule(name);
                    if (module == null || module.functions().isEmpty()) {
                        continue;
                    }
                    Set<String> exports = new TreeSet<>();
                    PbcModule.Function function = module.functions().getFirst();
                    for (PbcModule.GlobalSlot slot : function.globalSlots()) {
                        if ((slot.flags() & 2) != 0 && slot.nameIndex() >= 0
                                && slot.nameIndex() < module.names().size()) {
                            exports.add(new String(module.names().get((int) slot.nameIndex()).utf8(),
                                    StandardCharsets.UTF_8));
                        }
                    }
                    result.put(name, Set.copyOf(exports));
                } catch (RuntimeException ignored) {
                    result.put(name, Set.of());
                }
            }
        } catch (RuntimeException ignored) {
            result.clear();
        }
        standardExports = Map.copyOf(result);
        return standardExports;
    }

    private static void add(List<ToolDiagnostic> diagnostics, SourceLocation location, String code,
                            String message, String text) {
        int start = Math.min(location.offset(), text.length());
        int end = start;
        if (start < text.length()) {
            end = start + 1;
            if (start + 1 < text.length() && Character.isHighSurrogate(text.charAt(start))
                    && Character.isLowSurrogate(text.charAt(start + 1))) {
                end = start + 2;
            }
        }
        ToolDiagnostic diagnostic = new ToolDiagnostic(code, message, 1, start, end);
        for (ToolDiagnostic existing : diagnostics) {
            if (existing.equals(diagnostic)) {
                return;
            }
        }
        diagnostics.add(diagnostic);
    }

    private static ToolLocation location(Analysis analysis, SourceLocation location, String name) {
        int start = Math.min(location.offset(), analysis.text().length());
        int end = Math.min(analysis.text().length(), start + name.length());
        return new ToolLocation(analysis.uri(), start, end);
    }

    private static void addRename(Analysis analysis, SourceLocation location, String actualName,
                                  String expectedName, String newName, Map<Integer, ToolEdit> edits) {
        int start = location.offset();
        int end = start + expectedName.length();
        if (start < 0 || end > analysis.text().length() || !actualName.equals(expectedName)
                || !analysis.text().substring(start, end).equals(expectedName)) {
            throw new IllegalArgumentException("Unsafe rename location");
        }
        edits.put(start, new ToolEdit(start, end, newName));
    }

    private static Symbol requireSymbol(Analysis analysis, int offset) {
        return findSymbol(analysis, offset).orElseThrow(
                () -> new IllegalArgumentException("No unambiguous symbol at the requested position"));
    }

    private static Optional<Symbol> findSymbol(Analysis analysis, int offset) {
        if (!analysis.isUsable() || offset < 0 || offset > analysis.text().length()) {
            return Optional.empty();
        }
        ResolutionResult resolution = analysis.resolution.orElseThrow();
        Map<Integer, Symbol> candidates = new HashMap<>();
        for (BindingReference reference : resolution.references()) {
            if (contains(reference.location(), reference.name().length(), offset)) {
                candidates.put(reference.symbolId(), resolution.symbol(reference.symbolId()));
            }
        }
        for (Symbol symbol : resolution.symbols()) {
            for (SourceLocation declaration : symbol.declarationLocations()) {
                if (contains(declaration, symbol.name().length(), offset)) {
                    candidates.put(symbol.id(), symbol);
                }
            }
        }
        if (candidates.size() != 1) {
            return Optional.empty();
        }
        return Optional.of(candidates.values().iterator().next());
    }

    private static boolean contains(SourceLocation location, int length, int offset) {
        return offset >= location.offset() && offset <= location.offset() + length;
    }

    private static boolean isIdentifier(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        LexerResult result = Lexer.lex(name);
        if (result.hasErrors() || result.tokens().isEmpty()
                || result.tokens().get(0).type() != TokenType.IDENTIFIER) {
            return false;
        }
        int last = result.tokens().size() - 1;
        if (result.tokens().get(last).type() != TokenType.EOF) {
            return false;
        }
        for (int index = 1; index < last; index++) {
            if (result.tokens().get(index).type() != TokenType.NEWLINE) {
                return false;
            }
        }
        return true;
    }

    private static String identifierPrefix(String text, int offset) {
        int start = offset;
        while (start > 0 && isIdentifierPart(text.charAt(start - 1))) {
            start--;
        }
        return text.substring(start, offset);
    }

    private static String memberAccessModule(String text, int offset, String prefix) {
        int cursor = offset - prefix.length();
        int dot = cursor - 1;
        while (dot >= 0 && Character.isWhitespace(text.charAt(dot))) {
            dot--;
        }
        if (dot < 0 || text.charAt(dot) != '.') {
            return "";
        }
        int end = dot;
        int start = end;
        while (start > 0 && isIdentifierPart(text.charAt(start - 1))) {
            start--;
        }
        return start == end ? "" : text.substring(start, end);
    }

    private static String moduleAt(String text, int offset) {
        int start = offset;
        int end = offset;
        while (start > 0 && isIdentifierPart(text.charAt(start - 1))) {
            start--;
        }
        while (end < text.length() && isIdentifierPart(text.charAt(end))) {
            end++;
        }
        return text.substring(start, end);
    }

    private static boolean isIdentifierPart(char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }

    private static List<CompletionItem> completionItems(Set<String> names, String detail, String prefix,
                                                        int kind) {
        List<CompletionItem> result = new ArrayList<>();
        for (String name : new TreeSet<>(names)) {
            if (prefix.isEmpty() || name.startsWith(prefix)) {
                result.add(new CompletionItem(name, kindName(kind), detail));
                if (result.size() >= MAX_COMPLETIONS) {
                    break;
                }
            }
        }
        return result;
    }

    private static String kindName(int kind) {
        return switch (kind) {
            case 9 -> "module";
            default -> "value";
        };
    }

    private static String completionKind(Symbol symbol) {
        return switch (symbol.kind()) {
            case FUNCTION, METHOD -> "function";
            case CLASS -> "class";
            case MODULE_GLOBAL -> "module";
            default -> "variable";
        };
    }

    private static Scope scopeAt(Analysis analysis, int offset) {
        ResolutionResult resolution = analysis.resolution.orElseThrow();
        Scope best = resolution.moduleScope();
        int bestSize = Integer.MAX_VALUE;
        for (Scope scope : resolution.scopes()) {
            if (scope.isBuiltin() || scope.function().isEmpty()) {
                continue;
            }
            FunctionDefinition function = scope.function().orElseThrow();
            int start = function.location().offset();
            int end = functionEnd(analysis.text(), function);
            int size = end - start;
            if (offset >= start && offset <= end && size < bestSize) {
                best = scope;
                bestSize = size;
            }
        }
        return best;
    }

    private static int functionEnd(String text, FunctionDefinition function) {
        int definitionLine = function.location().line();
        int indentation = Math.max(0, function.location().column() - 1);
        int lineStart = lineStart(text, definitionLine);
        int lineEnd = lineEnd(text, definitionLine);
        if (lineEnd < text.length() && text.substring(lineStart, lineEnd).indexOf(':') >= 0
                && lineEnd > lineStart && !text.substring(lineStart, lineEnd).trim().endsWith(":")) {
            return lineEnd;
        }
        int bracketBalance = 0;
        int currentLine = definitionLine;
        while (currentLine < lineCount(text)) {
            currentLine++;
            int start = lineStart(text, currentLine);
            int end = lineEnd(text, currentLine);
            String line = text.substring(start, end);
            if (line.isBlank() || line.stripLeading().startsWith("#")) {
                continue;
            }
            int currentIndent = indentation(line);
            if (bracketBalance == 0 && currentIndent <= indentation) {
                return start;
            }
            bracketBalance += bracketDelta(line);
        }
        return text.length();
    }

    private static int indentation(String line) {
        int result = 0;
        while (result < line.length() && (line.charAt(result) == ' ' || line.charAt(result) == '\t')) {
            result++;
        }
        return result;
    }

    private static int bracketDelta(String line) {
        int result = 0;
        char quote = 0;
        boolean escaped = false;
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (character == '\\' && quote != 0) {
                escaped = true;
                continue;
            }
            if (quote != 0) {
                if (character == quote) {
                    quote = 0;
                }
                continue;
            }
            if (character == '#' ) {
                break;
            }
            if (character == '\'' || character == '"') {
                quote = character;
            } else if (character == '(' || character == '[' || character == '{') {
                result++;
            } else if (character == ')' || character == ']' || character == '}') {
                result--;
            }
        }
        return result;
    }

    private static int lineCount(String text) {
        int result = 1;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) == '\n') {
                result++;
            }
        }
        return result;
    }

    private static int lineStart(String text, int line) {
        if (line <= 1) {
            return 0;
        }
        int current = 1;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) == '\n' && ++current == line) {
                return index + 1;
            }
        }
        return text.length();
    }

    private static int lineEnd(String text, int line) {
        int start = lineStart(text, line);
        int newline = text.indexOf('\n', start);
        return newline < 0 ? text.length() : newline;
    }

    private static Map<String, Symbol> visibleSymbols(ResolutionResult resolution, Scope initial) {
        Map<String, Symbol> result = new LinkedHashMap<>();
        Set<Integer> visited = new HashSet<>();
        Scope current = initial;
        boolean skipClass = false;
        while (current != null && visited.add(current.id())) {
            if (!(skipClass && current.isClass())) {
                for (Symbol symbol : current.localSymbols()) {
                    result.putIfAbsent(symbol.name(), symbol);
                }
                for (Symbol symbol : current.freeVariables()) {
                    result.putIfAbsent(symbol.name(), symbol);
                }
                for (Symbol symbol : current.capturedSymbols()) {
                    result.putIfAbsent(symbol.name(), symbol);
                }
            }
            skipClass = current.isFunction();
            if (current.parentId().isEmpty()) {
                break;
            }
            current = resolution.scope(current.parentId().orElseThrow());
        }
        for (Scope scope : resolution.scopes()) {
            if (scope.isBuiltin()) {
                for (Symbol symbol : scope.localSymbols()) {
                    result.putIfAbsent(symbol.name(), symbol);
                }
            }
        }
        return result;
    }

    private static Optional<FunctionDefinition> functionFor(ResolutionResult resolution, Symbol symbol) {
        for (Scope scope : resolution.scopes()) {
            if (scope.function().isEmpty()) {
                continue;
            }
            FunctionDefinition function = scope.function().orElseThrow();
            if (!function.name().name().equals(symbol.name())) {
                continue;
            }
            for (SourceLocation declaration : symbol.declarationLocations()) {
                if (declaration.offset() == function.name().location().offset()) {
                    return Optional.of(function);
                }
            }
        }
        return Optional.empty();
    }

    private static String signature(FunctionDefinition function) {
        return function.name().name() + "(" + function.parameters().stream().map(Name::name)
                .reduce((left, right) -> left + ", " + right).orElse("") + ")";
    }

    private static Token tokenAt(List<Token> tokens, int offset) {
        Token result = null;
        for (Token token : tokens) {
            int start = token.location().offset();
            int end = start + token.lexeme().length();
            if (offset >= start && offset <= end && token.type() != TokenType.EOF) {
                if (result == null || start >= result.location().offset()) {
                    result = token;
                }
            }
        }
        return result;
    }

    private static CallCandidate callAt(List<Token> tokens, int offset) {
        List<CallCandidate> candidates = new ArrayList<>();
        List<Delimiter> stack = new ArrayList<>();
        Token previous = null;
        for (Token token : tokens) {
            if (token.type() == TokenType.EOF) {
                break;
            }
            if (token.type() == TokenType.LPAREN) {
                CallCandidate candidate = previous != null && previous.type() == TokenType.IDENTIFIER
                        ? new CallCandidate(previous.lexeme(), previous.location().offset(),
                        token.location().offset(), -1, new ArrayList<>()) : null;
                if (candidate != null) {
                    candidates.add(candidate);
                }
                stack.add(new Delimiter(token.type(), candidate));
            } else if (token.type() == TokenType.LBRACKET || token.type() == TokenType.LBRACE) {
                stack.add(new Delimiter(token.type(), null));
            } else if (token.type() == TokenType.COMMA && !stack.isEmpty()
                    && stack.getLast().type == TokenType.LPAREN && stack.getLast().candidate != null) {
                stack.getLast().candidate.commaOffsets.add(token.location().offset());
            } else if (token.type() == TokenType.RPAREN || token.type() == TokenType.RBRACKET
                    || token.type() == TokenType.RBRACE) {
                if (!stack.isEmpty()) {
                    Delimiter delimiter = stack.removeLast();
                    if (delimiter.candidate != null) {
                        delimiter.candidate.closeOffset = token.location().offset();
                    }
                }
            }
            if (token.type() != TokenType.NEWLINE && token.type() != TokenType.INDENT
                    && token.type() != TokenType.DEDENT) {
                previous = token;
            }
        }
        CallCandidate result = null;
        for (CallCandidate candidate : candidates) {
            if (candidate.openOffset < offset && (candidate.closeOffset < 0 || offset <= candidate.closeOffset)) {
                if (result == null || candidate.openOffset > result.openOffset) {
                    result = candidate;
                }
            }
        }
        return result;
    }

    private static final class Delimiter {
        private final TokenType type;
        private final CallCandidate candidate;

        private Delimiter(TokenType type, CallCandidate candidate) {
            this.type = type;
            this.candidate = candidate;
        }
    }

    private static final class CallCandidate {
        private final String name;
        private final int nameOffset;
        private final int openOffset;
        private int closeOffset;
        private final List<Integer> commaOffsets;

        private CallCandidate(String name, int nameOffset, int openOffset, int closeOffset,
                              List<Integer> commaOffsets) {
            this.name = name;
            this.nameOffset = nameOffset;
            this.openOffset = openOffset;
            this.closeOffset = closeOffset;
            this.commaOffsets = commaOffsets;
        }
    }
}
