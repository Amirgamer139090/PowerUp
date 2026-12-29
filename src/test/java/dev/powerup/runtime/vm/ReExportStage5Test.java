package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import org.junit.jupiter.api.Test;

class ReExportStage5Test {
    @Test
    void simpleReExportFunction() {
        PbcModule moduleA = compile("def foo():\n"
                + "    return 42\n"
                + "export foo\n");
        PbcModule moduleB = compile("from a import foo\n"
                + "export foo\n");
        PbcModule mainModule = compile("from b import foo\n"
                + "result = foo()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void aliasedReExport() {
        PbcModule moduleA = compile("def foo():\n"
                + "    return 42\n"
                + "export foo\n");
        PbcModule moduleB = compile("from a import foo as bar\n"
                + "export bar\n");
        PbcModule mainModule = compile("from b import bar\n"
                + "result = bar()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void multiHopReExportChain() {
        PbcModule moduleA = compile("def foo():\n"
                + "    return 42\n"
                + "export foo\n");
        PbcModule moduleB = compile("from a import foo\n"
                + "export foo\n");
        PbcModule moduleC = compile("from b import foo\n"
                + "export foo\n");
        PbcModule mainModule = compile("from c import foo\n"
                + "result = foo()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB)
                .register("c", moduleC);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void reExportClass() {
        PbcModule moduleA = compile("class Foo:\n"
                + "    field x\n"
                + "    def __init__(self, x):\n"
                + "        self.x = x\n"
                + "    def get(self):\n"
                + "        return self.x\n"
                + "export Foo\n");
        PbcModule moduleB = compile("from a import Foo\n"
                + "export Foo\n");
        PbcModule mainModule = compile("from b import Foo\n"
                + "f = Foo(7)\n"
                + "result = f.get()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, intGlobal(result, "result"));
    }

    @Test
    void reExportPrivateSymbolRejected() {
        PbcModule moduleA = compile("def hidden():\n"
                + "    return 42\n");
        PbcModule moduleB = compile("from a import hidden\n"
                + "export hidden\n");
        PbcModule mainModule = compile("from b import hidden\n"
                + "result = hidden()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertFalse(result.isSuccess(), "Expected private re-export to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("ATTRIBUTE")
                || d.code().contains("IMPORT") || d.code().contains("NAME")),
                "Expected attribute/import error, got: " + result.diagnostics());
    }

    @Test
    void reExportMissingSymbolRejected() {
        PbcModule moduleA = compile("def foo():\n"
                + "    return 42\n"
                + "export foo\n");
        PbcModule moduleB = compile("from a import nonexistent\n"
                + "export nonexistent\n");
        PbcModule mainModule = compile("from b import nonexistent\n"
                + "result = 1\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertFalse(result.isSuccess(), "Expected missing symbol re-export to fail");
    }

    @Test
    void circularReExportDetected() {
        PbcModule moduleA = compile("from b import foo\n"
                + "export foo\n");
        PbcModule moduleB = compile("from a import foo\n"
                + "export foo\n");
        PbcModule mainModule = compile("from a import foo\n"
                + "result = foo()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertFalse(result.isSuccess(), "Expected circular re-export to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("IMPORT")
                || d.message().contains("Circular")),
                "Expected circular import error, got: " + result.diagnostics());
    }

    @Test
    void moduleInitializationExactlyOnce() {
        PbcModule moduleA = compile("def make():\n"
                + "    return 42\n"
                + "export make\n");
        PbcModule moduleB = compile("from a import make\n"
                + "export make\n"
                + "value = make()\n"
                + "export value\n");
        PbcModule mainModule = compile("from b import value\n"
                + "from b import make\n"
                + "result = [value, make()]\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmExecutionResult result = execute(mainModule, loader);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        dev.powerup.runtime.ListValue values = assertInstanceOf(dev.powerup.runtime.ListValue.class,
                result.globals().get("result"));
        assertEquals(42, intValue(values.get(0)));
        assertEquals(42, intValue(values.get(1)));
    }

    private static VmExecutionResult execute(PbcModule module, MapModuleLoader loader) {
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        session.release();
        return result;
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        CompilationResult result = Compiler.compile(parsed.program());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        return decoded.moduleOrThrow();
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return intValue(result.globals().get(name));
    }

    private static int intValue(dev.powerup.runtime.Value value) {
        return (int) assertInstanceOf(IntValue.class, value).value();
    }
}
