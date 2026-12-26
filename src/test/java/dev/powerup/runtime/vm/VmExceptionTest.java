package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ObjectIdentity;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueKind;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmExceptionTest {
    @Test
    void typedHandlerReceivesExceptionValueAndMessage() {
        VmExecutionResult result = run("try:\n    raise ValueError(\"bad\")\nexcept ValueError as error:\n    saved = error\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        GuestExceptionValue error = assertInstanceOf(GuestExceptionValue.class, result.globals().get("saved"));
        assertEquals("ValueError", error.type().languageName());
        assertEquals("bad", error.message());
    }

    @Test
    void nonMatchingHandlerLeavesUnhandledFailure() {
        VmExecutionResult result = run("try:\n    raise ValueError(\"bad\")\nexcept TypeError:\n    x = 1\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("VALUE_ERROR", result.diagnostics().get(0).code());
        assertEquals("bad", result.diagnostics().get(0).message());
        assertFalse(result.globals().containsKey("x"));
    }

    @Test
    void ordinaryHierarchyAndCatchAllMatch() {
        VmExecutionResult result = run("try:\n    raise ValueError(\"bad\")\nexcept Exception:\n    x = 1\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        assertEquals(1, intGlobal(result, "x"));
        VmExecutionResult bare = run("try:\n    raise ValueError(\"bad\")\nexcept:\n    x = 2\n");
        assertEquals(VmExecutionStatus.COMPLETED, bare.status());
        assertEquals(2, intGlobal(bare, "x"));
    }

    @Test
    void handlersUseSourceOrderWhenSeveralMatch() {
        VmExecutionResult first = run("try:\n    raise ValueError(\"x\")\nexcept Exception:\n    x = 1\nexcept ValueError:\n    x = 2\n");
        assertEquals(VmExecutionStatus.COMPLETED, first.status());
        assertEquals(1, intGlobal(first, "x"));
        VmExecutionResult second = run("try:\n    raise ValueError(\"x\")\nexcept ValueError:\n    x = 1\nexcept Exception:\n    x = 2\n");
        assertEquals(VmExecutionStatus.COMPLETED, second.status());
        assertEquals(1, intGlobal(second, "x"));
    }

    @Test
    void nestedCallPropagatesToCallerHandler() {
        VmExecutionResult result = run("def fail():\n    raise ValueError(\"bad\")\ndef run():\n    try:\n        fail()\n    except ValueError:\n        return 4\n    return 0\nresult = run()\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        assertEquals(4, intGlobal(result, "result"));
    }

    @Test
    void nestedHandlersAreIndependentOfSiblingHandlers() {
        VmExecutionResult nested = run("try:\n    raise ValueError(\"old\")\nexcept ValueError:\n    try:\n        raise TypeError(\"new\")\n    except TypeError:\n        x = 1\n");
        assertEquals(VmExecutionStatus.COMPLETED, nested.status());
        assertEquals(1, intGlobal(nested, "x"));
        VmExecutionResult sibling = run("try:\n    raise ValueError(\"old\")\nexcept ValueError:\n    raise TypeError(\"new\")\nexcept Exception:\n    x = 1\n");
        assertEquals(VmExecutionStatus.FAILED, sibling.status());
        assertEquals("TYPE_ERROR", sibling.diagnostics().get(0).code());
        assertFalse(sibling.globals().containsKey("x"));
    }

    @Test
    void callerFinallyRunsWhileCalleeExceptionUnwinds() {
        VmExecutionResult result = run("def fail():\n    raise ValueError(\"x\")\ndef run():\n    try:\n        fail()\n    finally:\n        raise TypeError(\"cleanup\")\nrun()\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("TYPE_ERROR", result.diagnostics().get(0).code());
        assertEquals("cleanup", result.diagnostics().get(0).message());
    }

    @Test
    void unhandledExceptionRetainsOriginalRaiseLocationAfterCleanup() {
        VmExecutionResult result = run("def fail():\n    raise ValueError(\"x\")\ndef run():\n    try:\n        fail()\n    finally:\n        x = 1\nrun()\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("VALUE_ERROR", result.diagnostics().get(0).code());
        assertEquals(1, result.diagnostics().get(0).functionId());
        assertEquals(31, result.diagnostics().get(0).offset());
    }

    @Test
    void unhandledNestedCallHasOriginalTypeAndMessage() {
        VmExecutionResult result = run("def fail():\n    raise ValueError(\"bad\")\ndef run():\n    fail()\nrun()\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("VALUE_ERROR", result.diagnostics().get(0).code());
        assertEquals("bad", result.diagnostics().get(0).message());
    }

    @Test
    void finallyRunsOnNormalAndExceptionalPaths() {
        VmExecutionResult normal = run("try:\n    x = 1\nfinally:\n    y = 2\n");
        assertEquals(VmExecutionStatus.COMPLETED, normal.status());
        assertEquals(1, intGlobal(normal, "x"));
        assertEquals(2, intGlobal(normal, "y"));
        VmExecutionResult exceptional = run("try:\n    raise ValueError(\"bad\")\nfinally:\n    y = 3\n");
        assertEquals(VmExecutionStatus.FAILED, exceptional.status());
        assertEquals(3, intGlobal(exceptional, "y"));
        assertEquals("VALUE_ERROR", exceptional.diagnostics().get(0).code());
    }

    @Test
    void finallyReplacementAndPendingExceptionPrecedence() {
        VmExecutionResult replaced = run("try:\n    raise ValueError(\"old\")\nfinally:\n    raise TypeError(\"new\")\n");
        assertEquals(VmExecutionStatus.FAILED, replaced.status());
        assertEquals("TYPE_ERROR", replaced.diagnostics().get(0).code());
        assertEquals("new", replaced.diagnostics().get(0).message());
        VmExecutionResult returned = run("def f():\n    try:\n        raise ValueError(\"old\")\n    finally:\n        return 3\nresult = f()\n");
        assertEquals(VmExecutionStatus.COMPLETED, returned.status());
        assertEquals(3, intGlobal(returned, "result"));
    }

    @Test
    void finallyContextPreservesRaisedExceptionIdentity() {
        VmExecutionResult result = run("newError = TypeError(\"new\")\ntry:\n    try:\n        raise ValueError(\"old\")\n    finally:\n        raise newError\nexcept TypeError as caught:\n    saved = caught\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        GuestExceptionValue original = assertInstanceOf(GuestExceptionValue.class, result.globals().get("newError"));
        GuestExceptionValue caught = assertInstanceOf(GuestExceptionValue.class, result.globals().get("saved"));
        assertSame(original, caught);
        GuestExceptionValue context = caught.context().orElseThrow();
        assertEquals("ValueError", context.type().languageName());
        assertEquals("old", context.message());
    }

    @Test
    void finallyContextSurvivesInnerHandlerCatch() {
        VmExecutionResult result = run("newError = TypeError(\"new\")\ntry:\n    try:\n        raise ValueError(\"old\")\n    finally:\n        try:\n            raise newError\n        except TypeError as caught:\n            saved = caught\nexcept ValueError:\n    pass\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        GuestExceptionValue original = assertInstanceOf(GuestExceptionValue.class, result.globals().get("newError"));
        GuestExceptionValue caught = assertInstanceOf(GuestExceptionValue.class, result.globals().get("saved"));
        assertSame(original, caught);
        assertEquals("old", caught.context().orElseThrow().message());
    }

    @Test
    void exceptionInsideHandlerRunsOuterFinally() {
        VmExecutionResult result = run("try:\n    try:\n        raise ValueError(\"old\")\n    except ValueError:\n        raise TypeError(\"handler\")\nfinally:\n    cleaned = 1\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("TYPE_ERROR", result.diagnostics().get(0).code());
        assertEquals("handler", result.diagnostics().get(0).message());
        assertEquals(1, intGlobal(result, "cleaned"));
    }

    @Test
    void elseRunsOnlyAfterNormalTryCompletion() {
        VmExecutionResult normal = run("try:\n    x = 1\nexcept ValueError:\n    y = 2\nelse:\n    z = 3\n");
        assertEquals(VmExecutionStatus.COMPLETED, normal.status());
        assertEquals(3, intGlobal(normal, "z"));
        VmExecutionResult handled = run("try:\n    raise ValueError(\"bad\")\nexcept ValueError:\n    y = 2\nelse:\n    z = 3\n");
        assertEquals(VmExecutionStatus.COMPLETED, handled.status());
        assertFalse(handled.globals().containsKey("z"));
    }

    @Test
    void returnAndLoopControlResumeAfterFinally() {
        VmExecutionResult returned = run("def f():\n    try:\n        return 1\n    finally:\n        x = 2\nresult = f()\n");
        assertEquals(VmExecutionStatus.COMPLETED, returned.status());
        assertEquals(1, intGlobal(returned, "result"));
        VmExecutionResult loop = run("for x in range(3):\n    try:\n        if x == 1:\n            continue\n        if x == 2:\n            break\n    finally:\n        y = x\nz = x\n");
        assertEquals(VmExecutionStatus.COMPLETED, loop.status());
        assertEquals(2, intGlobal(loop, "y"));
        assertEquals(2, intGlobal(loop, "z"));
    }

    @Test
    void loopControlInsideFinallySupersedesPendingException() {
        VmExecutionResult broken = run("for x in range(3):\n    try:\n        try:\n            raise ValueError(\"x\")\n        finally:\n            if x == 1:\n                break\n    except ValueError:\n        y = x\nz = x\n");
        assertEquals(VmExecutionStatus.COMPLETED, broken.status());
        assertEquals(1, intGlobal(broken, "z"));
        assertEquals(0, intGlobal(broken, "y"));
        VmExecutionResult continued = run("for x in range(3):\n    try:\n        try:\n            raise ValueError(\"x\")\n        finally:\n            if x == 1:\n                continue\n    except ValueError:\n        y = x\nz = x\n");
        assertEquals(VmExecutionStatus.COMPLETED, continued.status());
        assertEquals(2, intGlobal(continued, "z"));
        assertEquals(2, intGlobal(continued, "y"));
    }

    @Test
    void nestedFinallyRunsInsideOut() {
        VmExecutionResult result = run("trace = 0\ntry:\n    try:\n        raise ValueError(\"bad\")\n    finally:\n        trace = trace * 10 + 1\nfinally:\n        trace = trace * 10 + 2\n");
        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals(12, intGlobal(result, "trace"));
    }

    @Test
    void runtimeFailuresBecomeCatchableGuestExceptions() {
        VmExecutionResult zero = run("try:\n    x = 1 // 0\nexcept ZeroDivisionError:\n    y = 1\n");
        assertEquals(VmExecutionStatus.COMPLETED, zero.status());
        assertEquals(1, intGlobal(zero, "y"));
        VmExecutionResult missing = run("try:\n    x = missing\nexcept NameError:\n    y = 2\n");
        assertEquals(VmExecutionStatus.COMPLETED, missing.status());
        assertEquals(2, intGlobal(missing, "y"));
        VmExecutionResult type = run("try:\n    x = 1 + \"a\"\nexcept TypeError:\n    y = 3\n");
        assertEquals(VmExecutionStatus.COMPLETED, type.status());
        assertEquals(3, intGlobal(type, "y"));
    }

    @Test
    void checkedGuestMemoryExceptionIsDistinctFromHardLimit() {
        VmExecutionResult result = run("try:\n    raise MemoryError(\"checked\")\nexcept MemoryError:\n    x = 1\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        assertEquals(1, intGlobal(result, "x"));
    }

    @Test
    void invalidRaiseValueBecomesTypeError() {
        VmExecutionResult result = run("try:\n    raise \"not an exception\"\nexcept TypeError:\n    x = 1\n");
        assertEquals(VmExecutionStatus.COMPLETED, result.status());
        assertEquals(1, intGlobal(result, "x"));
    }

    @Test
    void hardInstructionLimitCannotBeCaught() {
        CompilationResult compiled = compile("try:\n    while 1:\n        pass\nexcept Exception:\n    x = 1\n");
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 20, 64, 256,
                4_194_304, 1_000, 64);
        VmExecutionResult result = VirtualMachine.execute(compiled.moduleOrThrow(), profile);
        assertEquals(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, result.status());
        assertFalse(result.globals().containsKey("x"));
    }

    @Test
    void executeFunctionReturnsValueAndUnhandledException() {
        CompilationResult compiled = compile("def f():\n    try:\n        raise ValueError(\"bad\")\n    except ValueError:\n        return 4\n");
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        VmExecutionResult success = VirtualMachine.executeFunction(compiled.moduleOrThrow(), "f", List.of());
        assertEquals(VmExecutionStatus.COMPLETED, success.status());
        assertEquals(4, ((IntValue) success.valueOrThrow()).value());
        CompilationResult failing = compile("def f():\n    raise ValueError(\"bad\")\n");
        assertTrue(failing.isSuccess(), failing.diagnostics().toString());
        VmExecutionResult failure = VirtualMachine.executeFunction(failing.moduleOrThrow(), "f", List.of());
        assertEquals(VmExecutionStatus.FAILED, failure.status());
        assertEquals("VALUE_ERROR", failure.diagnostics().get(0).code());
    }

    @Test
    void unexpectedHostFailureIsNotGuestCatchable() {
        CompilationResult compiled = compile("def f(x):\n    try:\n        if x:\n            y = 1\n    except Exception:\n        y = 2\n");
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        VmExecutionResult result = VirtualMachine.executeFunction(compiled.moduleOrThrow(), "f",
                List.of(new BrokenValue()));
        assertEquals(VmExecutionStatus.INTERNAL_ERROR, result.status());
        assertEquals("INTERNAL_ERROR", result.diagnostics().get(0).code());
    }

    @Test
    void repeatedExecutionIsDeterministic() {
        CompilationResult compiled = compile("try:\n    raise ValueError(\"bad\")\nexcept ValueError as error:\n    saved = error\n");
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        VmExecutionResult first = VirtualMachine.execute(compiled.moduleOrThrow());
        VmExecutionResult second = VirtualMachine.execute(compiled.moduleOrThrow());
        assertEquals(first.status(), second.status());
        assertEquals(first.diagnostics(), second.diagnostics());
        assertEquals(((GuestExceptionValue) first.globals().get("saved")).message(),
                ((GuestExceptionValue) second.globals().get("saved")).message());
    }

    private static final class BrokenValue implements Value {
        private final ObjectIdentity identity = new ObjectIdentity(ValueKind.REFERENCE, 999, null);

        @Override
        public ValueKind kind() {
            throw new NullPointerException("broken host value");
        }

        @Override
        public ObjectIdentity identity() {
            return identity;
        }

        @Override
        public long resourceBytes() {
            return 0;
        }
    }

    private static VmExecutionResult run(String source) {
        CompilationResult compiled = compile(source);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return VirtualMachine.execute(compiled.moduleOrThrow());
    }

    private static CompilationResult compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        return Compiler.compile(program);
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return (int) assertInstanceOf(IntValue.class, result.globals().get(name)).value();
    }
}
