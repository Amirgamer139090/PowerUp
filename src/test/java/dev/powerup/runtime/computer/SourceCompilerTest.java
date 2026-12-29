package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.vm.VmExecutionProfile;
import org.junit.jupiter.api.Test;

class SourceCompilerTest {
    @Test
    void validSourceProducesVerifiedPbc() {
        SourceCompilationResult result = SourceCompiler.compile("def main():\n    return 42\n", "demo",
                VmExecutionProfile.defaults());
        assertTrue(result.success(), result.diagnostics().toString());
        assertTrue(PbcVerifier.verify(result.module()).isValid());
        assertTrue(result.pbc().length > 0);
    }

    @Test
    void frontendStagesHaveDeterministicDiagnostics() {
        assertStage("def main():\n    return \"open\n", SourceDiagnostic.Stage.LEXER);
        assertStage("def main():\n    if\n", SourceDiagnostic.Stage.PARSER);
        assertStage("return 1\n", SourceDiagnostic.Stage.VALIDATOR);
        assertStage("try:\n    pass\nexcept Missing:\n    pass\n", SourceDiagnostic.Stage.RESOLVER);
    }

    private static void assertStage(String source, SourceDiagnostic.Stage stage) {
        SourceCompilationResult result = SourceCompiler.compile(source, "demo", VmExecutionProfile.defaults());
        assertFalse(result.success());
        assertEquals(stage, result.diagnostics().getFirst().stage(), result.diagnostics().toString());
        for (int index = 1; index < result.diagnostics().size(); index++) {
            SourceDiagnostic previous = result.diagnostics().get(index - 1);
            SourceDiagnostic current = result.diagnostics().get(index);
            assertTrue(previous.stage().ordinal() <= current.stage().ordinal());
        }
    }
}
