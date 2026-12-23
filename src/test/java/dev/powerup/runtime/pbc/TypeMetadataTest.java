package dev.powerup.runtime.pbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.types.TypeDescriptor;
import java.util.List;
import org.junit.jupiter.api.Test;

class TypeMetadataTest {
    @Test
    void typeMetadataIsEmbeddedForAnnotatedFunction() {
        PbcModule module = compile("def foo(x: int) -> str:\n    return \"hello\"\n");
        byte[] typePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_TYPES);
        assertTrue(typePayload != null, "Expected type metadata section");
        List<TypeMetadata.FunctionTypes> records = TypeMetadata.decode(typePayload,
                module.names());
        assertEquals(1, records.size());
        TypeMetadata.FunctionTypes record = records.get(0);
        assertTrue(record.hasAnnotations());
        assertEquals(1, record.parameterTypes().size());
        assertTrue(record.parameterTypes().get(0) instanceof TypeDescriptor.Primitive);
        assertEquals(TypeDescriptor.PrimitiveKind.INT,
                ((TypeDescriptor.Primitive) record.parameterTypes().get(0)).kind());
        assertTrue(record.returnType() instanceof TypeDescriptor.Primitive);
        assertEquals(TypeDescriptor.PrimitiveKind.STR,
                ((TypeDescriptor.Primitive) record.returnType()).kind());
    }

    @Test
    void typeMetadataRoundTripsThroughCodec() {
        PbcModule module = compile("def foo(x: int | str) -> list[int]:\n    return [x]\n");
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        PbcModule decodedModule = decoded.moduleOrThrow();
        byte[] typePayload = decodedModule.optionalSectionPayloads().get(PbcModule.SECTION_TYPES);
        assertTrue(typePayload != null, "Expected type metadata after round-trip");
        List<TypeMetadata.FunctionTypes> records = TypeMetadata.decode(typePayload,
                decodedModule.names());
        assertEquals(1, records.size());
        TypeMetadata.FunctionTypes record = records.get(0);
        assertTrue(record.parameterTypes().get(0) instanceof TypeDescriptor.Union);
    }

    @Test
    void noTypeMetadataForUnannotatedFunction() {
        PbcModule module = compile("def foo(x):\n    return x\n");
        byte[] typePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_TYPES);
        assertTrue(typePayload == null, "Expected no type metadata for unannotated function");
    }

    @Test
    void classRefRoundTripsThroughCodec() {
        PbcModule module = compile("class Foo:\n    pass\ndef bar(x: Foo) -> Foo:\n    return x\n");
        byte[] typePayload = module.optionalSectionPayloads().get(PbcModule.SECTION_TYPES);
        assertTrue(typePayload != null, "Expected type metadata section");
        List<TypeMetadata.FunctionTypes> records = TypeMetadata.decode(typePayload, module.names());
        assertEquals(1, records.size());
        TypeMetadata.FunctionTypes record = records.get(0);
        assertTrue(record.parameterTypes().get(0) instanceof TypeDescriptor.ClassRef,
                "Expected ClassRef, got: " + record.parameterTypes().get(0));
        TypeDescriptor.ClassRef paramRef = (TypeDescriptor.ClassRef) record.parameterTypes().get(0);
        assertFalse(paramRef.className().equals("<unresolved>"),
                "ClassRef should not be unresolved after round-trip");
        assertTrue(record.returnType() instanceof TypeDescriptor.ClassRef);
    }

    @Test
    void malformedTypeMetadataIsRejected() {
        byte[] malformed = {0, 0, 0, 1, 0, 0, 0, 1, 99};
        try {
            TypeMetadata.decode(malformed, List.of());
            assertTrue(false, "Expected exception for malformed metadata");
        } catch (IllegalArgumentException expected) {
        }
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
        return module;
    }
}
