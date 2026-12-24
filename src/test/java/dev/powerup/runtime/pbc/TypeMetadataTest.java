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
import dev.powerup.language.ast.Ast.Assignment;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.language.types.TypeDescriptor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
        PbcModule module = compile("def foo(x: int | str) -> list[int | str]:\n    return [x]\n");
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
    void classRefWithMissingNameFailsEncoding() {
        // Create a ClassRef that is not in the names table
        TypeDescriptor.ClassRef orphanRef = new TypeDescriptor.ClassRef("NonExistentClass");
        List<TypeMetadata.FunctionTypes> records = List.of(
                new TypeMetadata.FunctionTypes(1, List.of(orphanRef),
                        TypeDescriptor.unknown(), true));
        List<PbcModule.Text> emptyNames = List.of();
        try {
            TypeMetadata.encode(records, emptyNames);
            assertTrue(false, "Expected encoding to fail for missing class name");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("not present in the PBC names table"));
        }
    }

    @Test
    void classRefWithSentinelIndexIsRejectedOnDecode() {
        // Manually craft a type descriptor with the sentinel index
        // kind=3 (classRef), nameIndex=0xFFFFFFFF
        byte[] malformed = {
            0, 0, 0, 1,       // record count = 1
            0, 0, 0, 1,       // functionId = 1
            0, 0, 0, 1,       // paramCount = 1
            3,                 // kind = classRef
            (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,  // nameIndex = 0xFFFFFFFF
            5                  // return type = unknown
        };
        try {
            TypeMetadata.decode(malformed, List.of(PbcModule.Text.of("Foo")));
            assertTrue(false, "Expected decode to fail for sentinel index");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("unresolved name index sentinel"));
        }
    }

    @Test
    void classRefWithOutOfBoundsIndexIsRejectedOnDecode() {
        // kind=3 (classRef), nameIndex=99 (out of bounds for 1-name table)
        byte[] malformed = {
            0, 0, 0, 1,       // record count = 1
            0, 0, 0, 1,       // functionId = 1
            0, 0, 0, 1,       // paramCount = 1
            3,                 // kind = classRef
            0, 0, 0, 99,      // nameIndex = 99
            5                  // return type = unknown
        };
        try {
            TypeMetadata.decode(malformed, List.of(PbcModule.Text.of("Foo")));
            assertTrue(false, "Expected decode to fail for out-of-bounds index");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("out of bounds"));
        }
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

    @Test
    void moduleQualifiedClassRefRoundTripsThroughCodec() {
        // Build a names table with module and class names
        List<PbcModule.Text> names = new ArrayList<>();
        names.add(new PbcModule.Text("entities".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        names.add(new PbcModule.Text("Player".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        
        TypeDescriptor.ClassRef original = new TypeDescriptor.ClassRef("Player",
                java.util.Optional.of("entities"));
        Map<Integer, TypeDescriptor> types = new HashMap<>();
        types.put(0, original);
        
        byte[] encoded = GlobalTypeMetadata.encode(types, names);
        Map<Integer, TypeDescriptor> decoded = GlobalTypeMetadata.decode(encoded, names);
        TypeDescriptor result = decoded.get(0);
        
        assertTrue(result instanceof TypeDescriptor.ClassRef);
        TypeDescriptor.ClassRef cr = (TypeDescriptor.ClassRef) result;
        assertEquals("Player", cr.className());
        assertTrue(cr.moduleName().isPresent());
        assertEquals("entities", cr.moduleName().orElseThrow());
        assertEquals("entities.Player", cr.displayName());
    }

    @Test
    void sameNamedClassesFromDifferentModulesAreDistinct() {
        TypeDescriptor.ClassRef entitiesPlayer = new TypeDescriptor.ClassRef("Player",
                java.util.Optional.of("entities"));
        TypeDescriptor.ClassRef enemiesPlayer = new TypeDescriptor.ClassRef("Player",
                java.util.Optional.of("enemies"));
        TypeDescriptor.ClassRef localPlayer = new TypeDescriptor.ClassRef("Player");
        
        assertFalse(entitiesPlayer.equals(enemiesPlayer));
        assertFalse(entitiesPlayer.equals(localPlayer));
        assertFalse(entitiesPlayer.isAssignableFrom(enemiesPlayer));
        assertTrue(entitiesPlayer.isAssignableFrom(
                new TypeDescriptor.ClassRef("Player", java.util.Optional.of("entities"))));
    }

    @Test
    void dottedTypeAnnotationParsesAndResolves() {
        LexerResult lexed = Lexer.lex("value: entities.Player = None\n");
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        ParseResult parsed = Parser.parse(lexed.tokens());
        assertFalse(parsed.hasErrors(), parsed.diagnostics().toString());
        Program program = parsed.program();
        Assignment assignment = (Assignment) program.statements().get(0);
        assertTrue(assignment.annotation().isPresent());
        var resolved = dev.powerup.language.types.TypeResolver.resolve(
                assignment.annotation().orElseThrow());
        assertTrue(resolved.descriptor() instanceof TypeDescriptor.ClassRef);
        TypeDescriptor.ClassRef cr = (TypeDescriptor.ClassRef) resolved.descriptor();
        assertEquals("Player", cr.className());
        assertEquals("entities", cr.moduleName().orElseThrow());
    }

    @Test
    void importedClassRefResolvesToDefiningModule() {
        PbcModule module = compile(
                "from entities import Player\ndef make():\n    return Player()\nvalue: Player = make()\n");
        byte[] payload = module.optionalSectionPayloads().get(PbcModule.SECTION_GLOBAL_TYPES);
        assertTrue(payload != null, "Expected global types section");
        Map<Integer, TypeDescriptor> decoded = GlobalTypeMetadata.decode(payload, module.names());
        boolean foundModuleQualified = false;
        for (TypeDescriptor d : decoded.values()) {
            if (d instanceof TypeDescriptor.ClassRef cr && cr.moduleName().isPresent()
                    && cr.moduleName().orElseThrow().equals("entities")
                    && cr.className().equals("Player")) {
                foundModuleQualified = true;
            }
        }
        assertTrue(foundModuleQualified,
                "Expected module-qualified ClassRef for imported Player");
    }

    @Test
    void moduleQualifiedClassRefWithOutOfBoundsModuleIndexRejected() {
        // Craft a kind=6 descriptor with out-of-bounds module index
        byte[] data = new byte[] {
            0, 0, 0, 1,       // 1 entry
            0, 0, 0, 0,       // slot 0
            6,                 // kind = 6 (module-qualified ClassRef)
            0, 0, 0, 99,      // module index 99 (out of bounds)
            0, 0, 0, 1        // class index 1
        };
        List<PbcModule.Text> names = List.of(
                new PbcModule.Text("Player".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try {
            GlobalTypeMetadata.decode(data, names);
            assertTrue(false, "Expected decode to fail for out-of-bounds module index");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("out of bounds"));
        }
    }

    @Test
    void moduleQualifiedClassRefWithSentinelIndexRejected() {
        byte[] data = new byte[] {
            0, 0, 0, 1,       // 1 entry
            0, 0, 0, 0,       // slot 0
            6,                 // kind = 6
            (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,  // module index = sentinel
            0, 0, 0, 0        // class index 0
        };
        List<PbcModule.Text> names = List.of(
                new PbcModule.Text("Player".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try {
            GlobalTypeMetadata.decode(data, names);
            assertTrue(false, "Expected decode to fail for sentinel module index");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("sentinel"));
        }
    }

    @Test
    void truncatedModuleQualifiedClassRefRejected() {
        byte[] data = new byte[] {
            0, 0, 0, 1,       // 1 entry
            0, 0, 0, 0,       // slot 0
            6,                 // kind = 6
            0, 0, 0           // truncated module index (only 3 bytes)
        };
        List<PbcModule.Text> names = List.of(
                new PbcModule.Text("Player".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try {
            GlobalTypeMetadata.decode(data, names);
            assertTrue(false, "Expected decode to fail for truncated descriptor");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Truncated"));
        }
    }

    @Test
    void unknownDescriptorKindRejected() {
        byte[] data = new byte[] {
            0, 0, 0, 1,       // 1 entry
            0, 0, 0, 0,       // slot 0
            99                 // unknown kind
        };
        List<PbcModule.Text> names = List.of(
                new PbcModule.Text("Player".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try {
            GlobalTypeMetadata.decode(data, names);
            assertTrue(false, "Expected decode to fail for unknown descriptor kind");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Invalid type descriptor kind"));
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
