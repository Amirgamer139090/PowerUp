package dev.powerup.runtime.vm;

import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;

public final class StorageModuleLoader implements VmModuleLoader {
    private static final String SOURCE_EXTENSION = ".pu";
    private static final String PBC_EXTENSION = ".pbc";

    private final StorageBackend storage;

    public StorageModuleLoader(StorageBackend storage) {
        this.storage = storage;
    }

    @Override
    public PbcModule loadModule(String moduleName) {
        StorageIdentifier pbcId = storageId(moduleName, PBC_EXTENSION);
        if (storage.exists(pbcId)) {
            byte[] bytes = storage.read(pbcId);
            dev.powerup.runtime.pbc.PbcDecodingResult decoded =
                    dev.powerup.runtime.pbc.PbcCodec.decode(bytes);
            if (decoded.isSuccess()) {
                return decoded.moduleOrThrow();
            }
        }
        StorageIdentifier sourceId = storageId(moduleName, SOURCE_EXTENSION);
        if (!storage.exists(sourceId)) {
            return null;
        }
        String source = new String(storage.read(sourceId), java.nio.charset.StandardCharsets.UTF_8);
        dev.powerup.language.LexerResult lexed = dev.powerup.language.Lexer.lex(source);
        if (lexed.hasErrors()) {
            return null;
        }
        dev.powerup.language.ParseResult parsed = dev.powerup.language.Parser.parse(lexed.tokens());
        if (parsed.hasErrors()) {
            return null;
        }
        dev.powerup.compiler.CompilationResult compiled =
                dev.powerup.compiler.Compiler.compile(parsed.program());
        if (!compiled.isSuccess()) {
            return null;
        }
        return compiled.moduleOrThrow();
    }

    @Override
    public java.util.List<String> resolveModuleName(String requestingModule, String importedName) {
        return java.util.List.of(importedName);
    }

    private static StorageIdentifier storageId(String moduleName, String extension) {
        StringBuilder path = new StringBuilder("modules");
        for (String segment : moduleName.split("\\.")) {
            if (segment.isEmpty() || !segment.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException("Invalid module name segment: " + segment);
            }
            path.append('/').append(segment);
        }
        path.append(extension);
        return StorageIdentifier.of("program", path.toString());
    }
}
