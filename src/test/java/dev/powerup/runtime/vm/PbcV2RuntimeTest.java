package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcV2Fixtures;
import dev.powerup.runtime.pbc.PbcV2Fixtures.FunctionSpec;
import dev.powerup.runtime.pbc.PbcV2Fixtures.Instruction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

class PbcV2RuntimeTest {
    @Test
    void defaultIsUsedWhenArgumentIsMissing() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                1, List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)),
                new PbcModule.CallDescriptor(0, 0, 0, 0, List.of()), List.of());
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void explicitNoneDoesNotTriggerDefault() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                1, List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)),
                new PbcModule.CallDescriptor(0, 1, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertInstanceOf(NoneValue.class, result.globals().get("result"));
    }

    @Test
    void keywordArgumentBindsOrdinaryParameter() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0)),
                1, List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "a"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void variadicPositionalCollectsGuestList() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "result", "values");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1, 2, 3);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_VARIADIC_POSITIONAL)),
                1, List.of(local(names, "values", true)), List.of(),
                new PbcModule.CallDescriptor(0, 3, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue list = assertInstanceOf(ListValue.class, result.globals().get("result"));
        assertEquals(3, list.size());
        assertEquals(1, assertInstanceOf(IntValue.class, list.get(0)).value());
        assertEquals(3, assertInstanceOf(IntValue.class, list.get(2)).value());
    }

    @Test
    void variadicKeywordCollectsGuestDictionary() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("color", "f", "options", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(7);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_VARIADIC_KEYWORD)),
                0, List.of(local(names, "options", false)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "color"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        DictValue dictionary = assertInstanceOf(DictValue.class, result.globals().get("result"));
        assertEquals(7, assertInstanceOf(IntValue.class,
                dictionary.get(new dev.powerup.runtime.ValueRuntime().string("color"))).value());
    }

    @Test
    void keywordOnlyParameterUsesExtendedLocalSlot() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_KEYWORD_ONLY)),
                0, List.of(local(names, "a", false)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "a"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void missingRequiredParameterIsGuestTypeError() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        PbcModule module = fixture(names, List.of(),
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0)),
                1, List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 0, 0, List.of()), List.of());
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void duplicatePositionalAndKeywordAssignmentIsRejected() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1, 2);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0)),
                1, List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 1, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "a"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void unknownKeywordIsRejected() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result", "unknown");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0)),
                1, List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "unknown"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void excessivePositionalArgumentsAreRejected() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1, 2);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0)),
                1, List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 2, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void positionalExpansionIsFlattenedAfterFixedArguments() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "result", "values");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1, 2, 3);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_VARIADIC_POSITIONAL)),
                1, List.of(local(names, "values", true)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_POSITIONAL, 1, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2),
                        PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 2)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue list = assertInstanceOf(ListValue.class, result.globals().get("result"));
        assertEquals(3, list.size());
        assertEquals(2, assertInstanceOf(IntValue.class, list.get(1)).value());
    }

    @Test
    void keywordExpansionIsMergedIntoGuestDictionary() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("color", "f", "options", "result");
        List<PbcModule.Constant> constants = new ArrayList<>(PbcV2Fixtures.integers(7));
        constants.add(PbcModule.Constant.string(PbcModule.Text.of("color")));
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_VARIADIC_KEYWORD)),
                0, List.of(local(names, "options", false)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_KEYWORD, 0, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.BUILD_DICT, 1)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        DictValue dictionary = assertInstanceOf(DictValue.class, result.globals().get("result"));
        assertEquals(7, assertInstanceOf(IntValue.class,
                dictionary.get(new dev.powerup.runtime.ValueRuntime().string("color"))).value());
    }

    @Test
    void wrongExpansionTypeIsGuestTypeError() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "result", "values");
        PbcModule module = fixture(names, List.of(),
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_VARIADIC_POSITIONAL)),
                1, List.of(local(names, "values", true)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_POSITIONAL, 0, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void duplicateKeywordFromExpansionIsRejected() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("color", "f", "options", "result");
        List<PbcModule.Constant> constants = new ArrayList<>(PbcV2Fixtures.integers(7, 8));
        constants.add(PbcModule.Constant.string(PbcModule.Text.of("color")));
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_VARIADIC_KEYWORD)),
                0, List.of(local(names, "options", false)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_KEYWORD, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "color"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.BUILD_DICT, 1)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void mutableDefaultIsEvaluatedOnceSharedAndRetainedByGc() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "first", "second");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "first"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "second"), 1)));
        globals.sort(Comparator.comparingLong(PbcModule.GlobalSlot::nameIndex));
        List<Instruction> instructions = new ArrayList<>();
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 0));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "f", names)));
        for (String global : List.of("first", "second")) {
            instructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f", names)));
            instructions.add(PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0));
            instructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, global, names)));
        }
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(instructions.toArray(Instruction[]::new)), globals);
        FunctionSpec function = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                        PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 1, PbcV2Fixtures.nameIndex(names, "f"), List.of(local(names, "a", true)));
        PbcModule module = PbcV2Fixtures.verified(PbcV2Fixtures.build(List.of(), names,
                List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                                List.of(PbcModule.PARAM_HAS_DEFAULT))),
                List.of(new PbcModule.CallDescriptor(0, 0, 0, 0, List.of())), PbcModule.FORMAT_V2));
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                .sessionOrThrow();
        session.runSlice(3);
        session.collectGarbage();
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            session.runSlice(20);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue first = assertInstanceOf(ListValue.class, result.globals().get("first"));
        ListValue second = assertInstanceOf(ListValue.class, result.globals().get("second"));
        assertTrue(dev.powerup.runtime.Values.identical(first, second));
        first.add(NoneValue.INSTANCE);
        assertEquals(1, second.size());
    }

    @Test
    void combinedSignatureBindsDefaultsVariadicsAndKeywords() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("args", "color", "f", "host", "kwargs", "port",
                "result", "secure");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1, 2, 3, 4, 5);
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "result"), 1)));
        globals.sort(Comparator.comparingLong(PbcModule.GlobalSlot::nameIndex));
        List<Instruction> instructions = new ArrayList<>();
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 3));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "f", names)));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f", names)));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 4));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "result", names)));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(instructions.toArray(Instruction[]::new)), globals);
        List<Instruction> body = new ArrayList<>();
        for (int slot = 0; slot < 5; slot++) {
            body.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, slot));
        }
        body.add(PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 5));
        body.add(PbcV2Fixtures.ins(PbcOpcode.RETURN));
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(body.toArray(Instruction[]::new)), 0, 3,
                PbcV2Fixtures.nameIndex(names, "f"), List.of(
                        local(names, "host", true), local(names, "port", true), local(names, "args", true),
                        local(names, "secure", false), local(names, "kwargs", false)));
        PbcModule module = PbcV2Fixtures.verified(PbcV2Fixtures.build(constants, names,
                List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 5, 3, 0, List.of(
                                0, PbcModule.PARAM_HAS_DEFAULT, PbcModule.PARAM_VARIADIC_POSITIONAL,
                                PbcModule.PARAM_KEYWORD_ONLY | PbcModule.PARAM_HAS_DEFAULT,
                                PbcModule.PARAM_VARIADIC_KEYWORD))),
                List.of(new PbcModule.CallDescriptor(0, 1, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "color")))), PbcModule.FORMAT_V2));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue values = assertInstanceOf(ListValue.class, result.globals().get("result"));
        assertEquals(1, assertInstanceOf(IntValue.class, values.get(0)).value());
        assertEquals(2, assertInstanceOf(IntValue.class, values.get(1)).value());
        assertEquals(0, assertInstanceOf(ListValue.class, values.get(2)).size());
        assertEquals(4, assertInstanceOf(IntValue.class, values.get(3)).value());
        DictValue kwargs = assertInstanceOf(DictValue.class, values.get(4));
        assertEquals(5, assertInstanceOf(IntValue.class,
                kwargs.get(new dev.powerup.runtime.ValueRuntime().string("color"))).value());
    }

    @Test
    void legacyCallUsesV2DefaultsThroughCentralBinder() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                1, List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)),
                new PbcModule.CallDescriptor(0, 0, 0, 0, List.of()), List.of(), true);
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void v2CallToLegacySignatureAcceptsExactPositionalArguments() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants, PbcModule.FunctionSignature.legacy(1), 1,
                List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 1, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void v2CallToLegacySignatureRejectsKeywords() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = fixture(names, constants, PbcModule.FunctionSignature.legacy(1), 1,
                List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "a"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void hostEntryPointUsesDefaultsAndDistinguishesNone() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(42);
        PbcModule module = definitionOnly(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult missing = VirtualMachine.executeFunction(module, "f", List.of());
        assertTrue(missing.isSuccess(), missing.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, missing.valueOrThrow()).value());
        VmExecutionResult explicit = VirtualMachine.executeFunction(module, "f",
                List.of(NoneValue.INSTANCE));
        assertTrue(explicit.isSuccess(), explicit.diagnostics().toString());
        assertInstanceOf(NoneValue.class, explicit.valueOrThrow());
    }

    @Test
    void multipleDefaultsDoNotExceedVerifiedStackBoundary() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "b", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(10, 20);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 2, 2, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT, PbcModule.PARAM_HAS_DEFAULT)),
                2, List.of(local(names, "a", true), local(names, "b", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1)),
                new PbcModule.CallDescriptor(0, 0, 0, 0, List.of()), List.of());
        VmExecutionProfile profile = new VmExecutionProfile(
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(), 100_000, 64,
                (int) module.functions().get(0).maxStack(), 4_194_304, 1_000_000, 64);
        VmExecutionResult result = VirtualMachine.execute(module, profile);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(10, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void callArgumentLimitIsEnforcedBeforeExecution() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0)),
                1, List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 1, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionProfile profile = new VmExecutionProfile(
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(), 100_000, 64, 256, 4_194_304,
                1_000_000, 0);
        VmExecutionResult result = VirtualMachine.execute(module, profile);
        assertTrue(!result.isSuccess());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.code().equals("ARGUMENT_LIMIT_EXCEEDED")), result.diagnostics().toString());
    }

    @Test
    void wrongKeywordExpansionTypeIsGuestTypeError() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "options", "result");
        PbcModule module = fixture(names, List.of(),
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_VARIADIC_KEYWORD)),
                0, List.of(local(names, "options", false)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_KEYWORD, 0, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE)));
        assertFailure(VirtualMachine.execute(module));
    }

    @Test
    void nonStringKeywordExpansionKeyIsGuestTypeError() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "options", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1, 2);
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_VARIADIC_KEYWORD)),
                0, List.of(local(names, "options", false)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_KEYWORD, 0, 0, 0, List.of()),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.BUILD_DICT, 1)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertFailure(result);
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.message().equals("Keyword expansion keys must be strings")));
    }

    @Test
    void normalizedArgumentLimitPrecedesKeywordExpansionKeyValidation() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("color", "f", "options", "result", "x");
        List<PbcModule.Constant> constants = new ArrayList<>(PbcV2Fixtures.integers(1, 2));
        constants.add(PbcModule.Constant.string(PbcModule.Text.of("x")));
        PbcModule module = fixture(names, constants,
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 0, 0,
                        List.of(PbcModule.PARAM_VARIADIC_KEYWORD)),
                0, List.of(local(names, "options", false)), List.of(),
                new PbcModule.CallDescriptor(PbcModule.CALL_EXPAND_KEYWORD, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "color"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2),
                        PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                        PbcV2Fixtures.ins(PbcOpcode.BUILD_DICT, 2)));
        VmExecutionProfile profile = new VmExecutionProfile(
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(), 100_000, 64, 256, 4_194_304, 1_000, 2);
        VmExecutionResult result = VirtualMachine.execute(module, profile);
        assertTrue(!result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("ARGUMENT_LIMIT_EXCEEDED")),
                result.diagnostics().toString());
    }

    @Test
    void legacyAdapterReportsArityBeforeKeywordConvention() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(1);
        PbcModule module = fixture(names, constants, PbcModule.FunctionSignature.legacy(1), 1,
                List.of(local(names, "a", true)), List.of(),
                new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "a"))),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(!result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().equals("Function argument count does not match parameters")),
                result.diagnostics().toString());
    }

    @Test
    void cyclicDefaultSurvivesGcWithoutTheOriginalGlobalReference() {
        PbcModule module = cyclicDefaultModule();
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                .sessionOrThrow();
        for (int index = 0; index < 8 && !session.isTerminated(); index++) {
            session.runSlice(1);
            if (!session.isTerminated()) {
                session.collectGarbage();
            }
        }
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            session.runSlice(20);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        ListValue list = assertInstanceOf(ListValue.class, result.valueOrThrow());
        assertEquals(1, list.size());
        assertTrue(dev.powerup.runtime.Values.identical(list, list.get(0)));
        session.release();
    }

    @Test
    void defaultsSurviveGcAtEverySuspensionPoint() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f");
        PbcModule module = definitionOnly(names, List.of(),
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 0)));
        for (int step = 0; step < 13; step++) {
            VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                    .sessionOrThrow();
            for (int index = 0; index < step && !session.isTerminated(); index++) {
                session.runSlice(1);
            }
            if (!session.isTerminated()) {
                session.collectGarbage();
            }
            for (int index = 0; index < 100 && !session.isTerminated(); index++) {
                session.runSlice(20);
            }
            VmExecutionResult result = session.result().orElseThrow();
            assertTrue(result.isSuccess(), "step " + step + ": " + result.diagnostics());
            assertEquals(0, assertInstanceOf(ListValue.class, result.valueOrThrow()).size());
            session.release();
        }
    }

    @Test
    void failedV2CallCanBeCaughtWithoutCorruptingStack() {
        VmExecutionResult result = VirtualMachine.execute(exceptionCallModule());
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(7, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void recursiveV2CallsRemainBounded() {
        PbcModule module = recursiveModule();
        VmExecutionProfile profile = new VmExecutionProfile(
                dev.powerup.runtime.pbc.PbcVerificationProfile.defaults(), 1_000, 4, 256, 4_194_304, 1_000, 64);
        VmExecutionSession session = VirtualMachine.createSession(module, profile, "f", List.of()).sessionOrThrow();
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            session.runSlice(20);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertTrue(!result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("CALL_DEPTH_EXCEEDED")),
                result.diagnostics().toString());
        session.context().heap().validate();
        session.release();
    }

    @Test
    void v2CheckpointIsExplicitlyRejected() {
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.HALT)), List.of());
        PbcModule module = PbcV2Fixtures.verified(PbcV2Fixtures.build(List.of(), List.of(),
                List.of(moduleFunction), List.of(PbcModule.FunctionSignature.legacy(0)), List.of(),
                PbcModule.FORMAT_V2));
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(!checkpoint.isSuccess());
        assertTrue(checkpoint.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("CHECKPOINT_NOT_ELIGIBLE")),
                checkpoint.diagnostics().toString());
    }

    @Test
    void v2CheckpointRejectionPreservesSessionAndRejectsRestoreBeforeDecoding() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f");
        PbcModule module = definitionOnly(names, PbcV2Fixtures.integers(42),
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f", List.of())
                .sessionOrThrow();
        session.runSlice(2);
        VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(!checkpoint.isSuccess());
        assertTrue(checkpoint.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("CHECKPOINT_NOT_ELIGIBLE")));
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            session.runSlice(20);
        }
        VmExecutionResult result = session.result().orElseThrow();
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.valueOrThrow()).value());
        VmSessionCreationResult restored = VirtualMachine.restoreSession(module, VmExecutionProfile.defaults(),
                new byte[] {1, 2, 3}, VmCheckpointProfile.defaults());
        assertTrue(!restored.isSuccess());
        assertTrue(restored.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("CHECKPOINT_NOT_ELIGIBLE")));
        session.release();
    }

    @Test
    void foreignModuleClosureIsRejectedInsteadOfUsingCallerIdentity() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "f");
        PbcModule provider = definitionOnly(names, PbcV2Fixtures.integers(42),
                new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                        List.of(PbcModule.PARAM_HAS_DEFAULT)),
                List.of(local(names, "a", true)),
                List.of(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0)));
        VmExecutionResult provided = VirtualMachine.execute(provider);
        assertTrue(provided.isSuccess(), provided.diagnostics().toString());
        VmClosure closure = assertInstanceOf(VmClosure.class, provided.globals().get("f"));
        VmExecutionResult result = executeHostCallable(closure, null);
        assertTrue(!result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("REFERENCE_INVALID")
                        && diagnostic.message().contains("unknown module")),
                result.diagnostics().toString());
    }

    @Test
    void builtinRejectsKeywordCallThroughV2Adapter() {
        VmBuiltin builtin = new VmBuiltin("len",
                new dev.powerup.runtime.ObjectIdentity(dev.powerup.runtime.ValueKind.REFERENCE, 9_001, null));
        VmExecutionResult result = executeHostCallable(builtin, null);
        assertFailure(result);
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.message().equals("Built-in functions do not accept keyword arguments")));
    }

    @Test
    void deviceFunctionRejectsKeywordCallWithoutInvokingBridge() {
        RecordingDeviceBridge bridge = new RecordingDeviceBridge();
        VmDeviceFunctionValue function = new VmDeviceFunctionValue("powerup.test", "call",
                new dev.powerup.runtime.ObjectIdentity(dev.powerup.runtime.ValueKind.REFERENCE, 9_002, null));
        VmExecutionResult result = executeHostCallable(function, bridge);
        assertFailure(result);
        assertEquals(0, bridge.invocations);
        assertTrue(result.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.message().equals("Device functions do not accept keyword arguments")));
    }

    private static VmExecutionResult executeHostCallable(Value callable, VmDeviceBridge bridge) {
        PbcModule module = hostCallableModule();
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults(), "f",
                List.of(callable), bridge).sessionOrThrow();
        for (int index = 0; index < 100 && !session.isTerminated(); index++) {
            session.runSlice(20);
        }
        VmExecutionResult result = session.result().orElseThrow();
        session.release();
        return result;
    }

    private static PbcModule hostCallableModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "op", "x");
        List<PbcModule.GlobalSlot> globals = List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)), globals);
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 1, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(local(names, "op", true)));
        return PbcV2Fixtures.verified(PbcV2Fixtures.build(PbcV2Fixtures.integers(1), names,
                List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0))),
                List.of(new PbcModule.CallDescriptor(0, 0, 1, 0,
                        List.of((long) PbcV2Fixtures.nameIndex(names, "x")))), PbcModule.FORMAT_V2));
    }

    private static final class RecordingDeviceBridge implements VmDeviceBridge {
        private int invocations;

        @Override
        public boolean isKnownModule(String modulePath) {
            return true;
        }

        @Override
        public boolean isKnownFunction(String module, String function) {
            return true;
        }

        @Override
        public VmDeviceResult invoke(String module, String function, List<Value> arguments) {
            invocations++;
            return VmDeviceResult.success(NoneValue.INSTANCE);
        }
    }

    private static void assertFailure(VmExecutionResult result) {
        assertTrue(!result.isSuccess(), result.diagnostics().toString());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("TYPE_ERROR")),
                result.diagnostics().toString());
    }

    private static PbcModule exceptionCallModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("TypeError", "a", "f", "result");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(7);
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "result"), 1)));
        globals.sort(Comparator.comparingLong(PbcModule.GlobalSlot::nameIndex));
        int functionGlobal = globalIndex(globals, "f", names);
        int resultGlobal = globalIndex(globals, "result", names);
        List<Instruction> instructions = List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_EXCEPT, 0),
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, functionGlobal),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, functionGlobal),
                PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, resultGlobal),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 15),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, resultGlobal),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(instructions.toArray(Instruction[]::new)), globals);
        FunctionSpec function = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                        PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 1, PbcV2Fixtures.nameIndex(names, "f"), List.of(local(names, "a", true)));
        PbcModule base = PbcV2Fixtures.build(constants, names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0, List.of(0))),
                List.of(new PbcModule.CallDescriptor(0, 0, 0, 0, List.of())), PbcModule.FORMAT_V2);
        return withExceptionRecord(base, names);
    }

    private static PbcModule withExceptionRecord(PbcModule base, List<PbcModule.Text> names) {
        List<PbcModule.Function> functions = new ArrayList<>(base.functions());
        functions.set(0, withExceptionStart(functions.get(0), 0, 1));
        List<PbcModule.ExceptionRecord> records = List.of(new PbcModule.ExceptionRecord(0, 0, 0, 19, 28,
                0xFFFFFFFFL, PbcV2Fixtures.nameIndex(names, "TypeError"), 0));
        List<PbcModule.Section> sections = new ArrayList<>();
        long offset = base.header().headerSize();
        for (PbcModule.Section section : base.sections()) {
            long length = section.id() == 5 ? 28 : section.length();
            long count = section.id() == 5 ? 1 : section.elementCount();
            sections.add(new PbcModule.Section(section.id(), section.flags(), offset, length, count, 0));
            offset += length;
        }
        return new PbcModule(base.header(), offset + 8, sections, base.constants(), base.names(), functions,
                base.moduleRequirements(), records, base.instructionStream(), base.instructionCount(),
                base.optionalSectionPayloads(), base.signatures(), base.callDescriptors());
    }

    private static PbcModule.Function withExceptionStart(PbcModule.Function function, long start, int count) {
        return new PbcModule.Function(function.flags(), function.parentFunctionId(), function.parameterCount(),
                function.reserved(), function.nameIndex(), function.codeOffset(), function.codeLength(),
                function.localCount(), function.cellCount(), function.freeCount(), function.globalCount(),
                function.builtinCount(), function.maxStack(), function.recursionLimit(), function.resourceFlags(),
                start, count, function.reserved2(), function.localSlots(), function.cellSlots(),
                function.freeVariables(), function.globalSlots(), function.builtinSlots());
    }

    private static PbcModule recursiveModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f");
        List<PbcModule.GlobalSlot> globals = List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)), globals);
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 0, PbcV2Fixtures.nameIndex(names, "f"), List.of());
        return PbcV2Fixtures.verified(PbcV2Fixtures.build(List.of(), names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 0, 0, 0, List.of())),
                List.of(new PbcModule.CallDescriptor(0, 0, 0, 0, List.of())), PbcModule.FORMAT_V2));
    }

    private static PbcModule cyclicDefaultModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("a", "cyclic", "f");
        List<PbcModule.Constant> constants = PbcV2Fixtures.integers(0);
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "cyclic"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1)));
        globals.sort(Comparator.comparingLong(PbcModule.GlobalSlot::nameIndex));
        int cyclic = globalIndex(globals, "cyclic", names);
        int function = globalIndex(globals, "f", names);
        List<Instruction> instructions = List.of(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, cyclic),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, cyclic),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, cyclic),
                PbcV2Fixtures.ins(PbcOpcode.SET_ITEM),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, cyclic),
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, function),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, cyclic),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(instructions.toArray(Instruction[]::new)), globals);
        FunctionSpec functionSpec = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                        PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, 1, PbcV2Fixtures.nameIndex(names, "f"), List.of(local(names, "a", true)));
        return PbcV2Fixtures.verified(PbcV2Fixtures.build(constants, names,
                List.of(moduleFunction, functionSpec),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 1, 1, 0,
                                List.of(PbcModule.PARAM_HAS_DEFAULT))),
                List.of(), PbcModule.FORMAT_V2));
    }

    private static PbcModule definitionOnly(List<PbcModule.Text> names, List<PbcModule.Constant> constants,
                                            PbcModule.FunctionSignature signature,
                                            List<PbcModule.LocalSlot> locals, List<Instruction> definitionPrefix) {
        List<PbcModule.GlobalSlot> globals = List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1));
        List<Instruction> instructions = new ArrayList<>(definitionPrefix);
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0));
        instructions.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(instructions.toArray(Instruction[]::new)), globals);
        FunctionSpec function = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                        PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, locals.size(), PbcV2Fixtures.nameIndex(names, "f"), locals);
        return PbcV2Fixtures.verified(PbcV2Fixtures.build(constants, names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), signature), List.of(), PbcModule.FORMAT_V2));
    }

    private static PbcModule fixture(List<PbcModule.Text> names, List<PbcModule.Constant> constants,
                                     PbcModule.FunctionSignature signature, int parameterCount,
                                     List<PbcModule.LocalSlot> locals, List<Instruction> definitionPrefix,
                                     PbcModule.CallDescriptor descriptor, List<Instruction> callArguments) {
        return fixture(names, constants, signature, parameterCount, locals, definitionPrefix, descriptor, callArguments,
                false);
    }

    private static PbcModule fixture(List<PbcModule.Text> names, List<PbcModule.Constant> constants,
                                     PbcModule.FunctionSignature signature, int parameterCount,
                                     List<PbcModule.LocalSlot> locals, List<Instruction> definitionPrefix,
                                     PbcModule.CallDescriptor descriptor, List<Instruction> callArguments,
                                     boolean legacyCall) {
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "result"), 1)));
        globals.sort(Comparator.comparingLong(PbcModule.GlobalSlot::nameIndex));
        List<Instruction> moduleInstructions = new ArrayList<>();
        moduleInstructions.addAll(definitionPrefix);
        moduleInstructions.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1));
        moduleInstructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "f", names)));
        moduleInstructions.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f", names)));
        moduleInstructions.addAll(callArguments);
        moduleInstructions.add(PbcV2Fixtures.ins(legacyCall ? PbcOpcode.CALL : PbcOpcode.CALL_V2,
                legacyCall ? callArguments.size() : 0));
        moduleInstructions.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "result", names)));
        moduleInstructions.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(PbcV2Fixtures.code(moduleInstructions.toArray(Instruction[]::new)),
                globals);
        FunctionSpec function = PbcV2Fixtures.nested(
                PbcV2Fixtures.code(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                        PbcV2Fixtures.ins(PbcOpcode.RETURN)),
                0, parameterCount, PbcV2Fixtures.nameIndex(names, "f"), locals);
        return PbcV2Fixtures.verified(PbcV2Fixtures.build(constants, names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0), signature),
                legacyCall ? List.of() : List.of(descriptor), PbcModule.FORMAT_V2));
    }

    private static int globalIndex(List<PbcModule.GlobalSlot> globals, String name, List<PbcModule.Text> names) {
        long nameIndex = PbcV2Fixtures.nameIndex(names, name);
        for (int index = 0; index < globals.size(); index++) {
            if (globals.get(index).nameIndex() == nameIndex) {
                return index;
            }
        }
        throw new IllegalArgumentException("Unknown global: " + name);
    }

    private static PbcModule.LocalSlot local(List<PbcModule.Text> names, String name, boolean parameter) {
        return new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, name), parameter ? 1 : 0);
    }
}
