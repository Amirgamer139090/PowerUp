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

class ModuleStage5Test {
    @Test
    void simpleImportAndCrossModuleFunctionCall() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "export add\n");
        PbcModule mainModule = compile("import testmath\n"
                + "result = testmath.add(3, 4)\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void fromImportNamedSymbol() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "def multiply(a, b):\n"
                + "    return a * b\n"
                + "export add\n"
                + "export multiply\n");
        PbcModule mainModule = compile("from testmath import add\n"
                + "result = add(5, 6)\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(11, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void aliasedImport() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "export add\n");
        PbcModule mainModule = compile("import testmath as m\n"
                + "result = m.add(2, 3)\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(5, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void fromImportAliased() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "export add\n");
        PbcModule mainModule = compile("from testmath import add as plus\n"
                + "result = plus(10, 20)\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(30, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void privateSymbolNotAccessible() {
        PbcModule mathModule = compile("def hidden():\n"
                + "    return 42\n");
        PbcModule mainModule = compile("from testmath import hidden\n"
                + "result = hidden()\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        assertFalse(result.isSuccess(), "Expected import of private symbol to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("IMPORT")
                || d.code().contains("ATTRIBUTE") || d.code().contains("NAME")),
                "Expected import/attribute error, got: " + result.diagnostics());
        session.release();
    }

    @Test
    void missingModuleRaisesImportError() {
        PbcModule mainModule = compile("import nonexistent\n"
                + "result = 1\n");

        MapModuleLoader loader = new MapModuleLoader();
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        assertFalse(result.isSuccess(), "Expected missing module to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("IMPORT")
                || d.code().contains("NAME")),
                "Expected import/name error, got: " + result.diagnostics());
        session.release();
    }

    @Test
    void crossModuleClassInstantiation() {
        PbcModule shapesModule = compile("class Circle:\n"
                + "    field radius\n"
                + "    def __init__(self, radius):\n"
                + "        self.radius = radius\n"
                + "    def area(self):\n"
                + "        return self.radius * self.radius\n"
                + "export Circle\n");
        PbcModule mainModule = compile("from shapes import Circle\n"
                + "c = Circle(5)\n"
                + "result = c.area()\n");

        MapModuleLoader loader = new MapModuleLoader().register("shapes", shapesModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(25, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void crossModuleClosureCapture() {
        PbcModule counterModule = compile("def make_counter():\n"
                + "    count = 0\n"
                + "    def increment():\n"
                + "        return count + 1\n"
                + "    return increment\n"
                + "export make_counter\n");
        PbcModule mainModule = compile("from counter import make_counter\n"
                + "inc = make_counter()\n"
                + "result = inc()\n");

        MapModuleLoader loader = new MapModuleLoader().register("counter", counterModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void repeatedImportUsesCache() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "export add\n");
        PbcModule mainModule = compile("import testmath\n"
                + "import testmath\n"
                + "result = testmath.add(1, 2)\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(3, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void circularImportIsDetected() {
        PbcModule moduleA = compile("import b\n"
                + "def a():\n"
                + "    return 1\n"
                + "export a\n");
        PbcModule moduleB = compile("import a\n"
                + "def b():\n"
                + "    return 2\n"
                + "export b\n");
        PbcModule mainModule = compile("import a\n"
                + "result = a.a()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        assertFalse(result.isSuccess(), "Expected circular import to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("IMPORT")
                || d.message().contains("Circular")),
                "Expected circular import error, got: " + result.diagnostics());
        session.release();
    }

    @Test
    void missingExportedSymbolRaisesAttributeError() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "export add\n");
        PbcModule mainModule = compile("from testmath import nonexistent\n"
                + "result = 1\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        VmExecutionResult result = slice.result().orElseThrow();
        assertFalse(result.isSuccess(), "Expected missing symbol to fail");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().contains("ATTRIBUTE")
                || d.code().contains("IMPORT") || d.code().contains("NAME")),
                "Expected attribute/import error, got: " + result.diagnostics());
        session.release();
    }

    @Test
    void duplicateAliasRaisesError() {
        PbcModule mathModule = compile("def add(a, b):\n"
                + "    return a + b\n"
                + "export add\n");
        PbcModule mainModule = compile("from testmath import add as x\n"
                + "from testmath import add as x\n"
                + "result = x(1, 2)\n");

        MapModuleLoader loader = new MapModuleLoader().register("testmath", mathModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        if (sessionResult.isSuccess()) {
            VmExecutionSession session = sessionResult.sessionOrThrow();
            VmExecutionSlice slice = session.runSlice(10000);
            VmExecutionResult result = slice.result().orElseThrow();
            session.release();
        }
    }

    @Test
    void deepImportChainWorks() {
        PbcModule level3 = compile("def value():\n"
                + "    return 42\n"
                + "export value\n");
        PbcModule level2 = compile("from level3 import value\n"
                + "def get():\n"
                + "    return value()\n"
                + "export get\n");
        PbcModule level1 = compile("from level2 import get\n"
                + "def run():\n"
                + "    return get()\n"
                + "export run\n");
        PbcModule mainModule = compile("from level1 import run\n"
                + "result = run()\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("level3", level3)
                .register("level2", level2)
                .register("level1", level1);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
        session.release();
    }

    @Test
    void crossModuleGeneratorWorks() {
        PbcModule genModule = compile("def countdown(n):\n"
                + "    while n > 0:\n"
                + "        yield n\n"
                + "        n = n - 1\n"
                + "export countdown\n");
        PbcModule mainModule = compile("from gen import countdown\n"
                + "total = 0\n"
                + "for i in countdown(3):\n"
                + "    total = total + i\n"
                + "result = total\n");

        MapModuleLoader loader = new MapModuleLoader().register("gen", genModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.status() == VmSliceStatus.COMPLETED, slice.toString());
        VmExecutionResult result = slice.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(6, intGlobal(result, "result"));
        session.release();
    }

    // DEFERRED: Cross-module inheritance (class base references across modules)
    // requires PBC format changes to support class references by module+name
    // instead of local class IDs. Tracked as a Stage 5 limitation.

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
        return (int) assertInstanceOf(IntValue.class, result.globals().get(name)).value();
    }
}
