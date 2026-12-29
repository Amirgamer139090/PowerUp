package dev.powerup.runtime.vm;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Module loader that provides built-in standard library modules.
 * Standard modules are embedded as Power Up! source code, compiled on
 * first access, and cached. Non-standard modules delegate to the
 * wrapped loader.
 */
public final class StandardLibraryModuleLoader implements VmModuleLoader {
    private final VmModuleLoader delegate;
    private final Map<String, PbcModule> standardCache = new HashMap<>();

    public StandardLibraryModuleLoader(VmModuleLoader delegate) {
        this.delegate = delegate;
    }

    @Override
    public PbcModule loadModule(String moduleName) {
        String source = standardSource(moduleName);
        if (source != null) {
            return standardCache.computeIfAbsent(moduleName, name -> compile(name, source));
        }
        return delegate != null ? delegate.loadModule(moduleName) : null;
    }

    @Override
    public List<String> resolveModuleName(String requestingModule, String importedName) {
        if (delegate != null) {
            return delegate.resolveModuleName(requestingModule, importedName);
        }
        return List.of(importedName);
    }

    private static PbcModule compile(String name, String source) {
        LexerResult lexed = Lexer.lex(source);
        if (lexed.hasErrors()) {
            throw new IllegalStateException("Standard module '" + name + "' has lexer errors: "
                    + lexed.diagnostics());
        }
        ParseResult parsed = Parser.parse(lexed.tokens());
        if (parsed.hasErrors()) {
            throw new IllegalStateException("Standard module '" + name + "' has parse errors: "
                    + parsed.diagnostics());
        }
        CompilationResult compiled = Compiler.compile(parsed.program());
        if (!compiled.isSuccess()) {
            throw new IllegalStateException("Standard module '" + name + "' failed to compile: "
                    + compiled.diagnostics());
        }
        return compiled.moduleOrThrow();
    }

    private static String standardSource(String moduleName) {
        return switch (moduleName) {
            case "math" -> StandardSources.MATH;
            case "string" -> StandardSources.STRING;
            case "json" -> StandardSources.JSON;
            case "itertools" -> StandardSources.ITERTOOLS;
            case "statistics" -> StandardSources.STATISTICS;
            case "random" -> StandardSources.RANDOM;
            case "collections" -> StandardSources.COLLECTIONS;
            default -> null;
        };
    }
}
