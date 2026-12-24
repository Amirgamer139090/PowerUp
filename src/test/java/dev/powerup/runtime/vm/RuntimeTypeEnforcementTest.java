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

class RuntimeTypeEnforcementTest {
    @Test
    void correctArgumentTypePasses() {
        VmExecutionResult result = execute("def foo(x: int):\n    return x\nresult = foo(42)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void wrongArgumentTypeFails() {
        VmExecutionResult result = execute(
                "def foo(x: int):\n    return x\ndef bar(y):\n    return foo(y)\nresult = bar(\"hello\")\n");
        assertFalse(result.isSuccess(), "Expected argument type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void correctReturnTypePasses() {
        VmExecutionResult result = execute("def foo() -> int:\n    return 42\nresult = foo()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void wrongReturnTypeFails() {
        VmExecutionResult result = execute(
                "def foo() -> int:\n    return dynamic()\ndef dynamic():\n    return \"hello\"\nresult = foo()\n");
        assertFalse(result.isSuccess(), "Expected return type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void unionArgumentAcceptsEitherType() {
        VmExecutionResult result = execute(
                "def foo(x: int | str):\n    return x\nr1 = foo(42)\nr2 = foo(\"hello\")\nresult = [r1, r2]\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void unionArgumentRejectsWrongType() {
        VmExecutionResult result = execute(
                "def foo(x: int | str):\n    return x\ndef bar(y):\n    return foo(y)\nresult = bar(True)\n");
        assertFalse(result.isSuccess(), "Expected union type error");
    }

    @Test
    void nullableArgumentAcceptsNone() {
        VmExecutionResult result = execute(
                "def foo(x: int | None):\n    return x\nresult = foo(None)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void nullableArgumentAcceptsInt() {
        VmExecutionResult result = execute(
                "def foo(x: int | None):\n    return x\nresult = foo(42)\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void nullableArgumentRejectsString() {
        VmExecutionResult result = execute(
                "def foo(x: int | None):\n    return x\ndef bar(y):\n    return foo(y)\nresult = bar(\"hello\")\n");
        assertFalse(result.isSuccess(), "Expected nullable type error");
    }

    @Test
    void intToFloatWideningPasses() {
        VmExecutionResult result = execute("def foo(x: float):\n    return x\nresult = foo(42)\n");
        assertTrue(result.isSuccess(), "int should be assignable to float: "
                + result.diagnostics());
    }

    @Test
    void unannotatedFunctionHasNoRuntimeChecks() {
        VmExecutionResult result = execute("def foo(x):\n    return x\nresult = foo(\"hello\")\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void annotatedGlobalAcceptsCorrectType() {
        VmExecutionResult result = execute("value: int = 42\nresult = value\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void annotatedGlobalRejectsWrongTypeAtRuntime() {
        VmExecutionResult result = execute(
                "value: int = 0\ndef dynamic():\n    return \"hello\"\nvalue = dynamic()\n");
        assertFalse(result.isSuccess(), "Expected runtime type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void annotatedGlobalUnionAcceptsEitherType() {
        VmExecutionResult result = execute(
                "value: int | str = 42\nresult = value\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void annotatedGlobalNullableAcceptsNone() {
        VmExecutionResult result = execute(
                "value: int | None = None\nresult = value\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void unannotatedGlobalHasNoRuntimeCheck() {
        VmExecutionResult result = execute(
                "value = 42\ndef dynamic():\n    return \"hello\"\nvalue = dynamic()\nresult = value\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void typedFieldAcceptsCorrectType() {
        VmExecutionResult result = execute(
                "class Foo:\n    field x: int\n    def __init__(self, v):\n        self.x = v\nobj = Foo(42)\nresult = obj.x\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void typedFieldRejectsWrongTypeAtRuntime() {
        VmExecutionResult result = execute(
                "class Foo:\n    field x: int\n    def __init__(self, v):\n        self.x = v\ndef dynamic():\n    return \"hello\"\nobj = Foo(dynamic())\n");
        assertFalse(result.isSuccess(), "Expected runtime type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void typedFieldReassignmentRejectsWrongType() {
        VmExecutionResult result = execute(
                "class Foo:\n    field x: int\n    def __init__(self):\n        self.x = 0\n    def set_bad(self, v):\n        self.x = v\ndef dynamic():\n    return \"hello\"\nobj = Foo()\nobj.set_bad(dynamic())\n");
        assertFalse(result.isSuccess(), "Expected runtime type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void typedClassAttributeAcceptsCorrectType() {
        VmExecutionResult result = execute(
                "class Foo:\n    count: int = 0\nresult = Foo.count\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(0, intGlobal(result, "result"));
    }

    @Test
    void untypedFieldHasNoRuntimeCheck() {
        VmExecutionResult result = execute(
                "class Foo:\n    field x\n    def __init__(self, v):\n        self.x = v\nobj = Foo(\"hello\")\nresult = obj.x\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void typedLocalAcceptsCorrectType() {
        VmExecutionResult result = execute(
                "def foo():\n    x: int = 42\n    return x\nresult = foo()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, intGlobal(result, "result"));
    }

    @Test
    void typedLocalRejectsWrongTypeAtRuntime() {
        VmExecutionResult result = execute(
                "def foo():\n    x: int = 0\n    def dynamic():\n        return \"hello\"\n    x = dynamic()\n    return x\nresult = foo()\n");
        assertFalse(result.isSuccess(), "Expected runtime type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void typedLocalReassignmentRejectsWrongType() {
        VmExecutionResult result = execute(
                "def foo():\n    x: int = 0\n    def dynamic():\n        return \"hello\"\n    x = 42\n    x = dynamic()\n    return x\nresult = foo()\n");
        assertFalse(result.isSuccess(), "Expected runtime type error");
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.code().equals("TYPE_ERROR")),
                "Expected TYPE_ERROR, got: " + result.diagnostics());
    }

    @Test
    void typedLocalUnionAcceptsEitherType() {
        VmExecutionResult result = execute(
                "def foo():\n    x: int | str = 42\n    return x\nresult = foo()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void typedLocalNullableAcceptsNone() {
        VmExecutionResult result = execute(
                "def foo():\n    x: int | None = None\n    return x\nresult = foo()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    @Test
    void untypedLocalHasNoRuntimeCheck() {
        VmExecutionResult result = execute(
                "def foo():\n    x = 0\n    def dynamic():\n        return \"hello\"\n    x = dynamic()\n    return x\nresult = foo()\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
    }

    private static VmExecutionResult execute(String source) {
        PbcModule module = compile(source);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(module,
                VmExecutionProfile.defaults());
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
        return (int) assertInstanceOf(IntValue.class, result.globals().get(name)).value();
    }
}
