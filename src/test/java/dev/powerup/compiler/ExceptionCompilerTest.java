package dev.powerup.compiler;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import org.junit.jupiter.api.Test;

class ExceptionCompilerTest {
    @Test
    void typedRaiseAndHandlerVerify() {
        CompilationResult result = compile("try:\n    raise ValueError(\"bad\")\nexcept ValueError:\n    x = 1\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        assertFalse(module.exceptionRecords().isEmpty());
    }

    @Test
    void finallyAndMultipleHandlersVerify() {
        assertVerified("try:\n    raise ValueError(\"bad\")\nexcept TypeError:\n    x = 1\nexcept ValueError as error:\n    y = error\nelse:\n    z = 2\nfinally:\n    cleanup = 3\n");
        assertVerified("try:\n    try:\n        raise ValueError(\"bad\")\n    finally:\n        x = 1\nexcept ValueError:\n    y = 2\n");
    }

    @Test
    void functionPropagationAndReturnsVerify() {
        assertVerified("def fail():\n    raise ValueError(\"bad\")\ndef run():\n    try:\n        fail()\n    except ValueError:\n        return 4\n    finally:\n        x = 1\n    return 0\nresult = run()\n");
        assertVerified("def f():\n    try:\n        return 1\n    finally:\n        x = 2\n");
    }

    @Test
    void exceptionRecordsAreCanonicalAndFunctionScoped() {
        CompilationResult result = compile("def first():\n    try:\n        raise ValueError(\"x\")\n    except ValueError:\n        return 1\ndef second():\n    try:\n        return 2\n    finally:\n        x = 3\n");
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        PbcModule module = result.moduleOrThrow();
        assertEquals(3, module.functions().size());
        assertEquals(2, module.exceptionRecords().size());
        assertEquals(1, module.functions().get(1).exceptionCount());
        assertEquals(1, module.functions().get(2).exceptionCount());
        assertEquals(0, module.functions().get(0).exceptionCount());
        for (int function = 0; function < module.functions().size(); function++) {
            PbcModule.Function metadata = module.functions().get(function);
            for (int index = 0; index < module.exceptionRecords().size(); index++) {
                PbcModule.ExceptionRecord record = module.exceptionRecords().get(index);
                if (record.functionId() == function) {
                    assertTrue(index >= metadata.exceptionStart());
                    assertTrue(index < metadata.exceptionStart() + metadata.exceptionCount());
                }
            }
        }
        assertTrue((module.header().featureFlags() & 1) != 0);
    }

    @Test
    void exceptionCompilationIsDeterministic() {
        String source = "try:\n    raise ValueError(\"x\")\nexcept ValueError as error:\n    saved = error\nfinally:\n    done = 1\n";
        CompilationResult first = compile(source);
        CompilationResult second = compile(source);
        assertTrue(first.isSuccess(), first.diagnostics().toString());
        assertTrue(second.isSuccess(), second.diagnostics().toString());
        assertArrayEquals(first.moduleOrThrow().instructionStream(), second.moduleOrThrow().instructionStream());
        assertEquals(first.moduleOrThrow().exceptionRecords(), second.moduleOrThrow().exceptionRecords());
        assertEquals(first.moduleOrThrow().functions(), second.moduleOrThrow().functions());
    }

    @Test
    void unknownExceptionTypeAndBareRaiseAreDiagnosed() {
        CompilationResult unknown = compile("try:\n    pass\nexcept MissingError:\n    pass\n");
        assertFalse(unknown.isSuccess());
        assertEquals(CompilationDiagnosticCodes.RESOLUTION_FAILED, unknown.diagnostics().get(0).code());
        assertTrue(unknown.diagnostics().get(0).message().contains("UNKNOWN_EXCEPTION_TYPE"));
        LexerResult lexed = Lexer.lex("raise\n");
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(parsed.hasErrors());
        assertEquals("UNSUPPORTED_SYNTAX", parsed.diagnostics().get(0).code());
    }

    private static void assertVerified(String source) {
        CompilationResult result = compile(source);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertTrue(PbcVerifier.verify(result.moduleOrThrow()).isValid(),
                PbcVerifier.verify(result.moduleOrThrow()).diagnostics().toString());
    }

    private static CompilationResult compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        return Compiler.compile(program);
    }
}
