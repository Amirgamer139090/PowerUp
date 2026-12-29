package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for the bounded PBC verification cache in {@link PbcVerifier}.
 * The cache must return identical verdicts for repeated checks of the same
 * immutable module and profile, must key on the profile, must keep rejecting
 * invalid modules on every call, and must stay bounded.
 */
class PbcVerifierCacheTest {
    private static final String PROGRAM = """
            def main():
                print("hello")
                return 42
            """;

    @Test
    void repeatedVerificationReturnsCachedVerdict() {
        PbcModule module = compile(PROGRAM);
        PbcVerificationResult first = PbcVerifier.verify(module);
        PbcVerificationResult second = PbcVerifier.verify(module);
        assertTrue(first.isValid());
        assertTrue(second.isValid());
        assertSame(first, second, "Repeated verification of the same module and profile must hit the cache");
        assertEquals(first.diagnostics(), second.diagnostics());
    }

    @Test
    void cacheKeyIncludesTheVerificationProfile() {
        PbcModule module = compile(PROGRAM);
        PbcVerificationProfile defaults = PbcVerificationProfile.defaults();
        PbcVerificationProfile noBuiltins = new PbcVerificationProfile(defaults.limits(), Set.of(),
                defaults.exceptionNames(), defaults.grantedCapabilities(), defaults.moduleRegistry());
        PbcVerificationResult withDefaults = PbcVerifier.verify(module, defaults);
        PbcVerificationResult withoutBuiltins = PbcVerifier.verify(module, noBuiltins);
        assertTrue(withDefaults.isValid(), "Default profile must accept the program");
        assertFalse(withoutBuiltins.isValid(),
                "A profile without builtin names must reject the same module; the cache must not leak verdicts across profiles");
        PbcVerificationResult again = PbcVerifier.verify(module, defaults);
        assertTrue(again.isValid());
        assertSame(withDefaults, again);
    }

    @Test
    void invalidVerdictsAreStillRejectedOnEveryCall() {
        PbcModule module = compile(PROGRAM);
        PbcVerificationProfile defaults = PbcVerificationProfile.defaults();
        PbcLimits tightLimits = new PbcLimits(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
        PbcVerificationProfile tight = new PbcVerificationProfile(tightLimits, defaults.builtinNames(),
                defaults.exceptionNames(), defaults.grantedCapabilities(), defaults.moduleRegistry());
        PbcVerificationResult first = PbcVerifier.verify(module, tight);
        PbcVerificationResult second = PbcVerifier.verify(module, tight);
        assertFalse(first.isValid(), "A module exceeding every limit must be rejected");
        assertFalse(second.isValid(), "A cached invalid verdict must still reject the module");
        assertSame(first, second);
    }

    @Test
    void distinctModulesAreCachedIndependently() {
        PbcModule first = compile("def main():\n    return 1\n");
        PbcModule second = compile("def main():\n    return 2\n");
        PbcVerificationResult firstResult = PbcVerifier.verify(first);
        PbcVerificationResult secondResult = PbcVerifier.verify(second);
        assertTrue(firstResult.isValid());
        assertTrue(secondResult.isValid());
        PbcVerificationResult firstAgain = PbcVerifier.verify(first);
        assertSame(firstResult, firstAgain);
    }

    @Test
    void cacheStaysBounded() throws Exception {
        for (int index = 0; index < 100; index++) {
            PbcModule module = compile("def main():\n    return " + index + "\n");
            assertTrue(PbcVerifier.verify(module).isValid());
        }
        Field cacheField = PbcVerifier.class.getDeclaredField("VERIFICATION_CACHE");
        cacheField.setAccessible(true);
        Map<?, ?> cache = (Map<?, ?>) cacheField.get(null);
        synchronized (cache) {
            assertTrue(cache.size() <= 64, "Verification cache must stay bounded, was " + cache.size());
        }
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertTrue(lexed.diagnostics().isEmpty(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertTrue(!parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        assertTrue(compiled.isSuccess(), compiled.diagnostics().toString());
        return compiled.moduleOrThrow();
    }
}
