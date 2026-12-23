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
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import org.junit.jupiter.api.Test;

class OopStage4AdversarialTest {
    @Test
    void recursiveObjectOperationsStopAtTheCallDepthLimit() {
        assertCallDepth(execute("class A:\n"
                + "    property def x(self):\n"
                + "        return self.x\n"
                + "a = A()\n"
                + "r = a.x\n"));
        assertCallDepth(execute("class A:\n"
                + "    def __init__(self):\n"
                + "        A()\n"
                + "a = A()\n"));
        assertCallDepth(execute("class A:\n"
                + "    def __eq__(self, other):\n"
                + "        return self == other\n"
                + "a = A()\n"
                + "b = A()\n"
                + "r = a == b\n"));
    }

    @Test
    void visibilityIsEnforcedAcrossInheritance() {
        VmExecutionResult privateAccess = execute("class A:\n"
                + "    private field x\n"
                + "    def __init__(self):\n"
                + "        self.x = 1\n"
                + "class B(A):\n"
                + "    def get(self):\n"
                + "        return self.x\n"
                + "b = B()\n"
                + "r = b.get()\n");
        assertFalse(privateAccess.isSuccess());
        assertEquals("PERMISSION_ERROR", privateAccess.diagnostics().get(0).code());

        VmExecutionResult protectedAccess = execute("class A:\n"
                + "    protected field x\n"
                + "    def __init__(self):\n"
                + "        self.x = 1\n"
                + "class B(A):\n"
                + "    def get(self):\n"
                + "        return self.x\n"
                + "b = B()\n"
                + "r = b.get()\n");
        assertTrue(protectedAccess.isSuccess(), protectedAccess.diagnostics().toString());
        assertEquals(1, assertInstanceOf(IntValue.class, protectedAccess.globals().get("r")).value());
    }

    @Test
    void selfRebindingIsRejectedAtCompileTime() {
        CompilationResult result = compileResult("class A:\n    def f(self):\n        self = 1\n");
        assertFalse(result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(d -> d.message().contains("READ_ONLY_SELF")));
    }

    @Test
    void constructorArgumentLimitsFailBeforeAllocation() {
        PbcModule module = compile("class A:\n"
                + "    field x\n"
                + "    def __init__(self, x):\n"
                + "        self.x = x\n"
                + "a = A(1, 2)\n");
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000,
                64, 256, 4_194_304, 1_000_000, 1);
        VmExecutionResult result = VirtualMachine.execute(module, profile);
        assertFalse(result.isSuccess());
        assertEquals("ARGUMENT_LIMIT_EXCEEDED", result.diagnostics().get(0).code());
    }

    private static void assertCallDepth(VmExecutionResult result) {
        assertFalse(result.isSuccess());
        assertEquals("CALL_DEPTH_EXCEEDED", result.diagnostics().get(0).code());
    }

    private static VmExecutionResult execute(String source) {
        return VirtualMachine.execute(compile(source));
    }

    private static CompilationResult compileResult(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        return Compiler.compile(parsed.program());
    }

    private static PbcModule compile(String source) {
        CompilationResult result = compileResult(source);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        return result.moduleOrThrow();
    }
}
