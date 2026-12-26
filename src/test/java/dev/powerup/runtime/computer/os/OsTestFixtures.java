package dev.powerup.runtime.computer.os;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.Set;

final class OsTestFixtures {
    private OsTestFixtures() {
    }

    static OsPackage pkg(String id, String version) {
        return pkg(id, version, ApiVersion.V1_0, Set.of(Capability.SYSTEM), "def main():\n    return 1\n");
    }

    static OsPackage pkg(String id, String version, ApiVersion minimum, Set<Capability> capabilities, String source) {
        OsManifest manifest = new OsManifest(id, "Test " + id, OsVersion.parse(version), minimum, "main", capabilities,
                OsManifest.FORMAT_VERSION);
        return new OsPackage(manifest, encode(module(source)));
    }

    static OsPackage invalidPbc(String id) {
        OsManifest manifest = new OsManifest(id, "Invalid", new OsVersion(1, 0, 0), ApiVersion.V1_0, "main",
                Set.of(), OsManifest.FORMAT_VERSION);
        return new OsPackage(manifest, new byte[] {1, 2, 3, 4});
    }

    static PbcModule module(String source) {
        LexerResult lexed = Lexer.lex(source);
        if (lexed.hasErrors()) {
            throw new IllegalArgumentException(lexed.diagnostics().toString());
        }
        ParseResult parsed = Parser.parse(lexed.tokens());
        if (parsed.hasErrors()) {
            throw new IllegalArgumentException(parsed.diagnostics().toString());
        }
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        if (!compiled.isSuccess()) {
            throw new IllegalArgumentException(compiled.diagnostics().toString());
        }
        PbcModule module = compiled.moduleOrThrow();
        if (!PbcVerifier.verify(module).isValid()) {
            throw new IllegalArgumentException("Invalid test PBC");
        }
        return module;
    }

    static byte[] encode(PbcModule module) {
        return PbcCodec.encode(module, PbcVerificationProfile.defaults()).bytesOrThrow();
    }
}
