package dev.powerup.runtime.vm;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pkg.PackageId;
import dev.powerup.runtime.pkg.PackageException;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.pkg.PackageModule;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

public final class PackageModuleLoader implements VmModuleLoader {
    private final VmModuleLoader delegate;
    private final PackageManager packages;

    public PackageModuleLoader(PackageManager packages) {
        this(null, packages);
    }

    public PackageModuleLoader(VmModuleLoader delegate, PackageManager packages) {
        this.delegate = delegate;
        this.packages = Objects.requireNonNull(packages, "packages");
    }

    public PackageModuleLoader(PackageManager packages, VmModuleLoader delegate) {
        this(delegate, packages);
    }

    @Override
    public PbcModule loadModule(String moduleName) {
        Objects.requireNonNull(moduleName, "moduleName");
        if (PackageId.isProtectedModule(moduleName)) {
            return delegate == null ? null : delegate.loadModule(moduleName);
        }
        PbcModule delegated = delegate == null ? null : delegate.loadModule(moduleName);
        PackageModule installed = packages.module(moduleName);
        if (installed != null && delegated != null) {
            throw new PackageException("PACKAGE_MODULE_COLLISION", "Package and storage modules both provide " + moduleName);
        }
        if (installed != null) {
            return decode(installed);
        }
        return delegated;
    }

    @Override
    public List<String> resolveModuleName(String requestingModule, String importedName) {
        return delegate == null ? List.of(importedName) : delegate.resolveModuleName(requestingModule, importedName);
    }

    public PackageManager packages() {
        return packages;
    }

    private static PbcModule decode(PackageModule module) {
        try {
            if (module.bytecode()) {
                PbcDecodingResult decoded = PbcCodec.decode(module.content());
                if (!decoded.isSuccess()) {
                    throw new PackageException("PACKAGE_MODULE_INVALID", "Installed package contains invalid PBC");
                }
                return decoded.moduleOrThrow();
            }
            String source = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(module.content())).toString();
            LexerResult lexed = Lexer.lex(source);
            if (lexed.hasErrors()) {
                throw new PackageException("PACKAGE_MODULE_INVALID", "Installed package contains invalid source");
            }
            ParseResult parsed = Parser.parse(lexed.tokens());
            if (parsed.hasErrors()) {
                throw new PackageException("PACKAGE_MODULE_INVALID", "Installed package contains invalid source");
            }
            CompilationResult compiled = Compiler.compile(parsed.program());
            if (!compiled.isSuccess()) {
                throw new PackageException("PACKAGE_MODULE_INVALID", "Installed package contains uncompilable source");
            }
            return compiled.moduleOrThrow();
        } catch (CharacterCodingException error) {
            throw new PackageException("PACKAGE_MODULE_INVALID", "Installed package source is not UTF-8");
        }
    }
}
