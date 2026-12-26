package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class OopStage4Test {
    @Test
    void constructionInheritanceAndSuperDispatch() {
        VmExecutionResult result = execute("class Entity:\n"
                + "    field id\n"
                + "    def __init__(self, id):\n"
                + "        self.id = id\n"
                + "    def describe(self):\n"
                + "        return self.id\n"
                + "class Special(Entity):\n"
                + "    field owner\n"
                + "    def __init__(self, id, owner):\n"
                + "        super().__init__(id)\n"
                + "        self.owner = owner\n"
                + "    def describe(self):\n"
                + "        return super().describe()\n"
                + "s = Special(7, \"owner\")\n"
                + "result = s.describe()\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, intGlobal(result, "result"));
    }

    @Test
    void propertiesStaticMethodsAndClosureCapture() {
        VmExecutionResult result = execute("class Box:\n"
                + "    field value\n"
                + "    def __init__(self, value):\n"
                + "        self.value = value\n"
                + "    property def label(self):\n"
                + "        return self.value\n"
                + "    property def label(self, value):\n"
                + "        self.value = value\n"
                + "    static def make(value):\n"
                + "        return Box(value)\n"
                + "    def nested(self):\n"
                + "        def read():\n"
                + "            return self.value\n"
                + "        return read()\n"
                + "b = Box.make(9)\n"
                + "observed = b.label\n"
                + "b.label = 12\n"
                + "result = [observed, b.label, b.nested()]\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue values = assertInstanceOf(ListValue.class, result.globals().get("result"));
        assertEquals(9, intValue(values.get(0)));
        assertEquals(12, intValue(values.get(1)));
        assertEquals(12, intValue(values.get(2)));
    }

    @Test
    void generatorMethodsAndCustomEqualityRetainObjectSemantics() {
        VmExecutionResult generated = execute("class Gen:\n"
                + "    def values(self):\n"
                + "        yield 1\n"
                + "        yield 2\n"
                + "g = Gen().values()\n"
                + "a = next(g)\n"
                + "b = next(g)\n");
        assertTrue(generated.isSuccess(), generated.diagnostics().toString());
        assertEquals(1, intGlobal(generated, "a"));
        assertEquals(2, intGlobal(generated, "b"));

        VmExecutionResult equality = execute("class A:\n"
                + "    field value\n"
                + "    def __init__(self, value):\n"
                + "        self.value = value\n"
                + "    def __eq__(self, other):\n"
                + "        return self.value == other.value\n"
                + "a = A(4)\n"
                + "b = A(4)\n"
                + "c = A(5)\n"
                + "r1 = a == b\n"
                + "r2 = a != b\n"
                + "r3 = a == c\n");
        assertTrue(equality.isSuccess(), equality.diagnostics().toString());
        assertTrue(booleanGlobal(equality, "r1"));
        assertFalse(booleanGlobal(equality, "r2"));
        assertFalse(booleanGlobal(equality, "r3"));
    }

    @Test
    void defaultsKeywordsAndVariadicCallsUseCentralBinder() {
        VmExecutionResult result = execute("def f(a, *args, b=2, **kwargs):\n"
                + "    return [a, args, b, kwargs[\"x\"]]\n"
                + "r = f(1, *[3, 4], b=5, **{\"x\": 6})\n"
                + "def ordinary(x=3):\n"
                + "    return x\n"
                + "default = ordinary()\n"
                + "explicit = ordinary(None)\n"
                + "def shared(x=[0]):\n"
                + "    return x\n"
                + "first = shared()\n"
                + "second = shared()\n"
                + "first[0] = 7\n"
                + "sharedValue = second[0]\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue values = assertInstanceOf(ListValue.class, result.globals().get("r"));
        assertEquals(1, intValue(values.get(0)));
        ListValue args = assertInstanceOf(ListValue.class, values.get(1));
        assertEquals(2, args.size());
        assertEquals(3, intValue(args.get(0)));
        assertEquals(4, intValue(args.get(1)));
        assertEquals(5, intValue(values.get(2)));
        assertEquals(6, intValue(values.get(3)));
        assertEquals(3, intGlobal(result, "default"));
        assertInstanceOf(NoneValue.class, result.globals().get("explicit"));
        assertEquals(7, intGlobal(result, "sharedValue"));
    }

    @Test
    void invalidCallsAndVisibilityFailAsGuestErrors() {
        VmExecutionResult unknown = execute("def f(a):\n    return a\nfuncs = [f]\nr = funcs[0](b=2)\n");
        assertFalse(unknown.isSuccess());
        assertEquals("TYPE_ERROR", unknown.diagnostics().get(0).code());

        VmExecutionResult privateAccess = execute("class A:\n"
                + "    private def hidden(self):\n"
                + "        return 1\n"
                + "a = A()\n"
                + "r = a.hidden()\n");
        assertFalse(privateAccess.isSuccess());
        assertEquals("PERMISSION_ERROR", privateAccess.diagnostics().get(0).code());
    }

    @Test
    void constructorFailureIsCaughtWithoutHostFailure() {
        VmExecutionResult result = execute("class A:\n"
                + "    field value\n"
                + "    def __init__(self):\n"
                + "        self.value = 1 / 0\n"
                + "try:\n"
                + "    a = A()\n"
                + "except Exception:\n"
                + "    caught = True\n"
                + "result = caught\n");

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertTrue(booleanGlobal(result, "result"));

        VmExecutionResult escaped = execute("class A:\n"
                + "    field value\n"
                + "    escaped = None\n"
                + "    def __init__(self):\n"
                + "        A.escaped = self\n"
                + "        self.value = 1 / 0\n"
                + "try:\n"
                + "    a = A()\n"
                + "except Exception:\n"
                + "    caught = True\n"
                + "result = A.escaped.value\n");
        assertFalse(escaped.isSuccess());
        assertEquals("RUNTIME_ERROR", escaped.diagnostics().get(0).code());
    }

    @Test
    void invalidSourceDeclarationsAreRejected() {
        CompilationResult missingSelf = compileResult("class A:\n    def f(x):\n        return x\n");
        assertFalse(missingSelf.isSuccess());
        assertTrue(missingSelf.diagnostics().stream().anyMatch(d -> d.message().contains("MISSING_SELF")));

        CompilationResult badSuper = compileResult("class A:\n    static def f():\n        return super()\n");
        assertFalse(badSuper.isSuccess());
        assertTrue(badSuper.diagnostics().stream().anyMatch(d -> d.message().contains("SUPER_OUTSIDE_METHOD")));

        ParseResult duplicateProperty = Parser.parse(Lexer.lex("class A:\n"
                + "    property def x(self):\n        return 1\n"
                + "    property def x(self, value):\n        pass\n"
                + "    property def x(self):\n        return 2\n").tokens());
        assertFalse(duplicateProperty.hasErrors());
        CompilationResult duplicate = Compiler.compile(duplicateProperty.program());
        assertFalse(duplicate.isSuccess());
        assertTrue(duplicate.diagnostics().stream().anyMatch(d -> d.message().contains("DUPLICATE_CLASS_MEMBER")));
    }

    @Test
    void invalidExpansionsAndOrderingAreRejectedDeterministically() {
        VmExecutionResult wrongPositionalType = execute("def f(a):\n    return a\nr = f(*1)\n");
        assertFalse(wrongPositionalType.isSuccess());
        assertEquals("TYPE_ERROR", wrongPositionalType.diagnostics().get(0).code());

        VmExecutionResult wrongKeywordType = execute("def f(**options):\n    return options\nr = f(**[1])\n");
        assertFalse(wrongKeywordType.isSuccess());
        assertEquals("TYPE_ERROR", wrongKeywordType.diagnostics().get(0).code());

        VmExecutionResult duplicate = execute("def f(a):\n    return a\nr = f(1, **{\"a\": 2})\n");
        assertFalse(duplicate.isSuccess());
        assertEquals("TYPE_ERROR", duplicate.diagnostics().get(0).code());

        ParseResult ordering = Parser.parse(Lexer.lex("def f(*args):\n    return args\nr = f(*[1], 2)\n").tokens());
        assertTrue(ordering.hasErrors());
        assertTrue(ordering.diagnostics().stream().anyMatch(d -> d.code().equals("INVALID_ARGUMENT_ORDER")));
    }

    @Test
    void ordinaryProgramsRemainV1AndOopMetadataRoundTrips() {
        PbcModule ordinary = compile("x = 1\ny = x + 2\n");
        assertEquals(PbcModule.FORMAT_V1, ordinary.header().formatVersion());
        assertEquals(6, ordinary.sections().size());
        PbcEncodingResult ordinaryEncoded = PbcCodec.encode(ordinary);
        assertTrue(ordinaryEncoded.isSuccess(), ordinaryEncoded.diagnostics().toString());
        PbcDecodingResult ordinaryDecoded = PbcCodec.decode(ordinaryEncoded.bytesOrThrow());
        assertTrue(ordinaryDecoded.isSuccess(), ordinaryDecoded.diagnostics().toString());
        assertArrayEquals(ordinaryEncoded.bytesOrThrow(), PbcCodec.encode(ordinaryDecoded.moduleOrThrow()).bytesOrThrow());

        PbcModule oop = compile("class A:\n    pass\n");
        assertEquals(PbcModule.LANGUAGE_OOP, oop.header().languageVersion());
        assertEquals(PbcModule.FORMAT_V2, oop.header().formatVersion());
        PbcEncodingResult encoded = PbcCodec.encode(oop);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertTrue(PbcVerifier.verify(decoded.moduleOrThrow()).isValid());
    }

    @Test
    void methodOwnershipMutationIsRejectedByVerifier() {
        PbcModule module = compile("def unrelated():\n    return 1\nclass A:\n    def f(self):\n        return 2\n");
        PbcModule.MemberRecord method = module.members().stream()
                .filter(member -> member.kind() == PbcModule.MEMBER_INSTANCE_METHOD).findFirst().orElseThrow();
        int unrelated = -1;
        for (int index = 1; index < module.functions().size(); index++) {
            PbcModule.Function function = module.functions().get(index);
            String name = new String(module.names().get(Math.toIntExact(function.nameIndex())).utf8(),
                    StandardCharsets.UTF_8);
            if (name.equals("unrelated")) {
                unrelated = index;
                break;
            }
        }
        assertTrue(unrelated > 0);
        List<PbcModule.MemberRecord> members = new ArrayList<>(module.members());
        int index = members.indexOf(method);
        members.set(index, new PbcModule.MemberRecord(method.nameIndex(), method.visibility(), method.kind(),
                unrelated, method.slotIndex(), method.reserved()));
        PbcModule malformed = new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(),
                module.names(), module.functions(), module.moduleRequirements(), module.exceptionRecords(),
                module.instructionStream(), module.instructionCount(), module.optionalSectionPayloads(),
                module.signatures(), module.callDescriptors(), module.classes(), members);
        assertFalse(PbcVerifier.verify(malformed).isValid());
    }

    @Test
    void cyclicInheritanceMetadataIsRejectedWithinBoundedVerification() {
        PbcModule module = compile("class A:\n"
                + "    field value\n"
                + "    def __init__(self):\n"
                + "        self.value = 1\n");
        PbcModule.ClassRecord original = module.classes().get(0);
        PbcModule.ClassRecord cyclic = new PbcModule.ClassRecord(original.nameIndex(), 0,
                original.classFunctionId(), original.firstMemberIndex(), original.memberCount(),
                original.fieldCount(), original.classAttributeCount(), original.reserved());
        PbcModule malformed = new PbcModule(module.header(), module.fileSize(), module.sections(), module.constants(),
                module.names(), module.functions(), module.moduleRequirements(), module.exceptionRecords(),
                module.instructionStream(), module.instructionCount(), module.optionalSectionPayloads(),
                module.signatures(), module.callDescriptors(), List.of(cyclic), module.members());
        assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> assertFalse(PbcVerifier.verify(malformed).isValid()));
    }

    @Test
    void v2CheckpointIsExplicitlyRejected() {
        PbcModule module = compile("class A:\n    pass\na = A()\n");
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                .sessionOrThrow();
        session.runSlice(2);
        VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
        assertFalse(checkpoint.isSuccess());
        assertEquals("CHECKPOINT_NOT_ELIGIBLE", checkpoint.diagnostics().get(0).code());
        session.requestCancellation();
        session.runSlice(10);
        if (session.isTerminated()) {
            session.release();
        }
    }

    @Test
    void gcRetainsLiveCyclesAndReclaimsUnreachableObjectGraphs() {
        PbcModule module = compile("class A:\n"
                + "    field value\n"
                + "    def __init__(self, value):\n"
                + "        self.value = value\n"
                + "a = A(1)\n"
                + "a.value = a\n"
                + "a = None\n"
                + "while True:\n"
                + "    pass\n");
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmExecutionContext context = session.context();
        VmObjectValue object = null;
        for (int step = 0; step < 1_000 && object == null; step++) {
            session.runSlice(1);
            if (session.globalsSnapshot().get("a") instanceof VmObjectValue value) {
                object = value;
            }
        }
        assertNotNull(object, "constructed object was not published");
        session.collectGarbage();
        assertTrue(context.heap().isManaged(object), "live cyclic object must remain reachable");

        for (int step = 0; step < 1_000
                && !(session.globalsSnapshot().get("a") instanceof NoneValue); step++) {
            session.runSlice(1);
        }
        assertInstanceOf(NoneValue.class, session.globalsSnapshot().get("a"));
        session.runSlice(1);
        session.collectGarbage();
        assertFalse(context.heap().isManaged(object), "unreachable cycle must be reclaimed");
        context.heap().validate();

        session.requestCancellation();
        for (int step = 0; step < 10 && !session.isTerminated(); step++) {
            session.runSlice(10);
        }
        assertTrue(session.isTerminated());
        session.release();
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
        PbcModule module = result.moduleOrThrow();
        assertTrue(PbcVerifier.verify(module).isValid(), PbcVerifier.verify(module).diagnostics().toString());
        PbcEncodingResult encoded = PbcCodec.encode(module);
        assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
        PbcDecodingResult decoded = PbcCodec.decode(encoded.bytesOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        return decoded.moduleOrThrow();
    }

    private static int intGlobal(VmExecutionResult result, String name) {
        return intValue(result.globals().get(name));
    }

    private static int intValue(dev.powerup.runtime.Value value) {
        return (int) assertInstanceOf(IntValue.class, value).value();
    }

    private static boolean booleanGlobal(VmExecutionResult result, String name) {
        return assertInstanceOf(dev.powerup.runtime.BooleanValue.class, result.globals().get(name)).value();
    }
}
