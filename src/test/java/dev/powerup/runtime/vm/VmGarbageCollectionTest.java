package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.GuestExceptionValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.List;
import org.junit.jupiter.api.Test;

class VmGarbageCollectionTest {
    @Test
    void safePointCollectionPreservesLoopResultsAndReclaimsTransientValues() {
        PbcModule module = compile("def f():\n    total = 0\n    i = 0\n    while i < 200:\n        total = total + len(\"abcdef\")\n        i = i + 1\n    return total\n");
        VmExecutionContext context = new VmExecutionContext(module, profile(), "f", List.of());

        VmExecutionResult result = context.run();

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1200, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(context.heap().collectionCount() > 0);
        assertTrue(context.heap().reclaimedAllocationCount() > 0);
        context.heap().validate();
    }

    @Test
    void collectionPreservesClosureCellsAfterEnclosingFrameReturns() {
        PbcModule module = compile("def outer():\n    x = 1\n    def inner():\n        return x\n    i = 0\n    while i < 100:\n        i = i + 1\n        x = x + 1\n    return inner\nf = outer()\n");
        VmExecutionContext context = new VmExecutionContext(module, profile(), "f", List.of());

        VmExecutionResult result = context.run();

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(101, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(context.heap().collectionCount() > 0);
        assertFalse(context.heap().managedObjectCount() == 0);
        context.heap().validate();
    }

    @Test
    void collectionPreservesActiveIteratorAndRange() {
        PbcModule module = compile("def f():\n    total = 0\n    for x in range(200):\n        total = total + x\n    return total\n");
        VmExecutionContext context = new VmExecutionContext(module, profile(), "f", List.of());

        VmExecutionResult result = context.run();

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(19_900, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        assertTrue(context.heap().collectionCount() > 0);
        context.heap().validate();
    }

    @Test
    void collectionPreservesPendingReturnThroughFinally() {
        PbcModule module = compile("def f():\n    try:\n        return 5\n    finally:\n        i = 0\n        while i < 100:\n            i = i + 1\nresult = f()\n");
        VmExecutionContext context = new VmExecutionContext(module, profile(), null, null);

        VmExecutionResult result = context.run();

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        IntValue returned = assertInstanceOf(IntValue.class, result.globals().get("result"));
        assertEquals(5, returned.value());
        assertTrue(context.heap().isAllocationTracked(returned));
        assertTrue(context.heap().collectionCount() > 0);
        context.heap().validate();
    }

    @Test
    void collectionPreservesPendingExceptionThroughFinallyAndUnwinding() {
        PbcModule module = compile("def f():\n    try:\n        raise ValueError(\"old\")\n    finally:\n        i = 0\n        while i < 100:\n            i = i + 1\n    return 0\ntry:\n    f()\nexcept ValueError as error:\n    saved = error\n");
        VmExecutionContext context = new VmExecutionContext(module, profile(), null, null);

        VmExecutionResult result = context.run();

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        GuestExceptionValue saved = assertInstanceOf(GuestExceptionValue.class, result.globals().get("saved"));
        assertEquals("old", saved.message());
        assertTrue(context.heap().collectionCount() > 0);
        context.heap().validate();
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        PbcModule module = compiled.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        return module;
    }

    private static VmExecutionProfile profile() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 256, 4_096, 1_000, 64);
    }
}
