package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class PbcHardeningTest {
    @Test
    void validCrossModuleBaseReferenceIsAccepted() {
        PbcModule baseModule = compile("class Animal:\n"
                + "    field name\n"
                + "    def __init__(self, name):\n"
                + "        self.name = name\n"
                + "export Animal\n");
        PbcModule mainModule = compile("from base import Animal\n"
                + "class Dog(Animal):\n"
                + "    pass\n"
                + "d = Dog(\"rex\")\n");

        MapModuleLoader loader = new MapModuleLoader().register("base", baseModule);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.result().orElseThrow().isSuccess(), slice.result().orElseThrow().diagnostics().toString());
        session.release();
    }

    @Test
    void negativeReservedIsRejectedByVerifier() {
        PbcModule module = compile("class A:\n    pass\n");
        PbcModule.ClassRecord original = module.classes().get(0);
        PbcModule.ClassRecord malformed = new PbcModule.ClassRecord(original.nameIndex(),
                original.baseClassId(), original.classFunctionId(), original.firstMemberIndex(),
                original.memberCount(), original.fieldCount(), original.classAttributeCount(), -1L);
        PbcModule mutated = mutateClasses(module, List.of(malformed));
        assertFalse(PbcVerifier.verify(mutated).isValid(),
                "Negative reserved should be rejected");
    }

    @Test
    void invalidModuleRequirementIndexIsRejected() {
        PbcModule baseModule = compile("class Animal:\n    pass\nexport Animal\n");
        PbcModule mainModule = compile("from base import Animal\n"
                + "class Dog(Animal):\n"
                + "    pass\n");
        PbcModule.ClassRecord original = findCrossModuleClassRecord(mainModule);
        PbcModule.ClassRecord malformed = new PbcModule.ClassRecord(original.nameIndex(),
                999L, original.classFunctionId(), original.firstMemberIndex(),
                original.memberCount(), original.fieldCount(), original.classAttributeCount(),
                original.reserved());
        PbcModule mutated = mutateClasses(mainModule, List.of(malformed));
        assertFalse(PbcVerifier.verify(mutated).isValid(),
                "Invalid module requirement index should be rejected");
    }

    @Test
    void invalidClassNameIndexIsRejected() {
        PbcModule baseModule = compile("class Animal:\n    pass\nexport Animal\n");
        PbcModule mainModule = compile("from base import Animal\n"
                + "class Dog(Animal):\n"
                + "    pass\n");
        PbcModule.ClassRecord original = findCrossModuleClassRecord(mainModule);
        long invalidReserved = 9999L;
        PbcModule.ClassRecord malformed = new PbcModule.ClassRecord(original.nameIndex(),
                original.baseClassId(), original.classFunctionId(), original.firstMemberIndex(),
                original.memberCount(), original.fieldCount(), original.classAttributeCount(),
                invalidReserved);
        PbcModule mutated = mutateClasses(mainModule, List.of(malformed));
        assertFalse(PbcVerifier.verify(mutated).isValid(),
                "Invalid class name index should be rejected");
    }

    @Test
    void localBaseWithNonzeroReservedIsRejected() {
        PbcModule module = compile("class A:\n    pass\nclass B(A):\n    pass\n");
        PbcModule.ClassRecord original = module.classes().get(1);
        PbcModule.ClassRecord malformed = new PbcModule.ClassRecord(original.nameIndex(),
                original.baseClassId(), original.classFunctionId(), original.firstMemberIndex(),
                original.memberCount(), original.fieldCount(), original.classAttributeCount(), 5L);
        PbcModule mutated = mutateClasses(module, List.of(malformed));
        assertFalse(PbcVerifier.verify(mutated).isValid(),
                "Local base with nonzero reserved should be rejected or misinterpreted");
    }

    @Test
    void reExportedBaseClassWithValidIdentityIsAccepted() {
        PbcModule moduleA = compile("class Animal:\n"
                + "    field name\n"
                + "    def __init__(self, name):\n"
                + "        self.name = name\n"
                + "export Animal\n");
        PbcModule moduleB = compile("from a import Animal\n"
                + "export Animal\n");
        PbcModule mainModule = compile("from b import Animal\n"
                + "class Dog(Animal):\n"
                + "    pass\n"
                + "d = Dog(\"rex\")\n");

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mainModule,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        assertTrue(sessionResult.isSuccess(), sessionResult.diagnostics().toString());
        VmExecutionSession session = sessionResult.sessionOrThrow();
        VmExecutionSlice slice = session.runSlice(10000);
        assertTrue(slice.result().orElseThrow().isSuccess(), slice.result().orElseThrow().diagnostics().toString());
        session.release();
    }

    @Test
    void runtimeBaseFromWrongModuleIsRejected() {
        PbcModule moduleA = compile("class AnimalA:\n    pass\nexport AnimalA\n");
        PbcModule moduleB = compile("class AnimalB:\n    pass\nexport AnimalB\n");
        PbcModule mainModule = compile("from a import AnimalA\n"
                + "from b import AnimalB\n"
                + "class Dog(AnimalA):\n"
                + "    pass\n");

        PbcModule.ClassRecord original = findCrossModuleClassRecord(mainModule);
        long originalReqIndex = original.baseClassId();
        long wrongReqIndex = originalReqIndex == 0 ? 1 : 0;
        PbcModule.ClassRecord wrongModule = new PbcModule.ClassRecord(original.nameIndex(),
                wrongReqIndex, original.classFunctionId(), original.firstMemberIndex(),
                original.memberCount(), original.fieldCount(), original.classAttributeCount(),
                original.reserved());
        List<PbcModule.ClassRecord> mutatedClasses = new ArrayList<>(mainModule.classes());
        mutatedClasses.set(mainModule.classes().indexOf(original), wrongModule);
        PbcModule mutated = mutateClasses(mainModule, mutatedClasses);

        MapModuleLoader loader = new MapModuleLoader()
                .register("a", moduleA)
                .register("b", moduleB);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mutated,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        if (sessionResult.isSuccess()) {
            VmExecutionSession session = sessionResult.sessionOrThrow();
            VmExecutionSlice slice = session.runSlice(10000);
            VmExecutionResult result = slice.result().orElseThrow();
            session.release();
            assertFalse(result.isSuccess(),
                    "Runtime base identity mismatch should be rejected");
        }
    }

    @Test
    void runtimeBaseWithWrongClassNameIsRejected() {
        PbcModule moduleA = compile("class AnimalA:\n    pass\n"
                + "class AnimalB:\n    pass\n"
                + "export AnimalA\n"
                + "export AnimalB\n");
        PbcModule mainModule = compile("from a import AnimalA\n"
                + "class Dog(AnimalA):\n"
                + "    pass\n");

        PbcModule.ClassRecord original = findCrossModuleClassRecord(mainModule);
        long nameIndex = original.reserved() - 1;
        int namesCount = mainModule.names().size();
        long wrongNameIndex = (nameIndex + 1) % namesCount;
        PbcModule.ClassRecord wrongName = new PbcModule.ClassRecord(original.nameIndex(),
                original.baseClassId(), original.classFunctionId(), original.firstMemberIndex(),
                original.memberCount(), original.fieldCount(), original.classAttributeCount(),
                wrongNameIndex + 1);
        List<PbcModule.ClassRecord> mutatedClasses = new ArrayList<>(mainModule.classes());
        mutatedClasses.set(mainModule.classes().indexOf(original), wrongName);
        PbcModule mutated = mutateClasses(mainModule, mutatedClasses);

        MapModuleLoader loader = new MapModuleLoader().register("a", moduleA);
        VmSessionCreationResult sessionResult = VirtualMachine.createSession(mutated,
                VmExecutionProfile.defaults(), null, null, null, null, loader);
        if (sessionResult.isSuccess()) {
            VmExecutionSession session = sessionResult.sessionOrThrow();
            VmExecutionSlice slice = session.runSlice(10000);
            VmExecutionResult result = slice.result().orElseThrow();
            session.release();
            assertFalse(result.isSuccess(),
                    "Runtime base class name mismatch should be rejected");
        }
    }

    @Test
    void v1RecordsRemainAccepted() {
        PbcModule module = compile("class A:\n    pass\n");
        assertTrue(module.header().formatVersion() == PbcModule.FORMAT_V1
                || module.header().formatVersion() == PbcModule.FORMAT_V2);
        PbcModule.ClassRecord record = module.classes().get(0);
        if (record != null) {
            assertTrue(PbcVerifier.verify(module).isValid(),
                    "Valid module should pass verification");
        }
    }

    private static PbcModule.ClassRecord findCrossModuleClassRecord(PbcModule module) {
        for (PbcModule.ClassRecord record : module.classes()) {
            if (record.reserved() > 0) {
                return record;
            }
        }
        throw new IllegalStateException("No cross-module class record found");
    }

    private static PbcModule mutateClasses(PbcModule module, List<PbcModule.ClassRecord> newClasses) {
        return new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(),
                module.names(), module.functions(), module.moduleRequirements(), module.exceptionRecords(),
                module.instructionStream(), module.instructionCount(), module.optionalSectionPayloads(),
                module.signatures(), module.callDescriptors(), newClasses, module.members());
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
}
