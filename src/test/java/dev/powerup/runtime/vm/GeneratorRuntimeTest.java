package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcV2Fixtures;
import dev.powerup.runtime.pbc.PbcV2Fixtures.FunctionSpec;
import dev.powerup.runtime.pbc.PbcV2Fixtures.Instruction;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class GeneratorRuntimeTest {
    @Test
    void generatorFunctionCallIsLazy() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "started", "g");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "started"),
                global(names, "g")));
        sortGlobals(globals);
        int started = globalIndex(globals, "started", names);
        int generatorGlobal = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "f", names)),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, started),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f", names)),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, generatorGlobal),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.DIV),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(0, 1), moduleCode, globals, List.of(), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(0, assertInstanceOf(IntValue.class, result.globals().get("started")).value());
        assertInstanceOf(VmGenerator.class, result.globals().get("g"));
    }

    @Test
    void nextResumesAndExhaustionIsDeterministic() {
        PbcModule module = nextModule(false);

        VmExecutionResult result = VirtualMachine.execute(module);
        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertEquals(2, assertInstanceOf(IntValue.class, result.globals().get("second")).value());
        VmGenerator generator = (VmGenerator) result.globals().get("g");
        assertSame(generator, generator.iterator(null));
        assertTrue(generator.hasNext());
        assertTrue(generator.hasNext());
    }

    @Test
    void completedGeneratorRaisesStopIterationOnRepeatedNext() {
        PbcModule module = nextModule(true);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertEquals(2, assertInstanceOf(IntValue.class, result.globals().get("second")).value());
        assertTrue(!((VmGenerator) result.globals().get("g")).hasNext());
    }

    @Test
    void reentrantNextRaisesRuntimeError() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "next");
        List<PbcModule.GlobalSlot> globals = List.of(global(names, "f"), global(names, "g"));
        List<PbcModule.BuiltinSlot> builtins = List.of(builtin(names, "next"));
        List<Instruction> moduleCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 1),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, 1),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, 1),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, List.of(), moduleCode, globals, builtins, generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
    }

    @Test
    void forLoopConsumesGeneratorAndStopsAtCompletion() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "total", "value");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "total"), global(names, "value")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        int total = globalIndex(globals, "total", names);
        int value = globalIndex(globals, "value", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, total),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.GET_ITER),
                PbcV2Fixtures.ins(PbcOpcode.FOR_ITER, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, value),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, total),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, value),
                PbcV2Fixtures.ins(PbcOpcode.ADD),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, total),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.GET_ITER),
                PbcV2Fixtures.ins(PbcOpcode.FOR_ITER, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)));
        link(code, 9, 16);
        link(code, 15, 9);
        link(code, 18, 21);
        link(code, 20, 18);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(0, 1, 2), code, globals, List.of(), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(3, assertInstanceOf(IntValue.class, result.globals().get("total")).value());
    }

    @Test
    void generatorYieldsShareInstructionBudget() {
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 15, 64, 256,
                4_194_304, 1_000_000, 64);

        VmExecutionResult result = VirtualMachine.execute(nextModule(false), profile);

        assertEquals(VmExecutionStatus.INSTRUCTION_LIMIT_EXCEEDED, result.status());
        assertEquals("INSTRUCTION_LIMIT_EXCEEDED", result.diagnostics().get(0).code());
    }

    @Test
    void generatorArgumentsAreBoundAtCallTime() {
        VmExecutionResult result = VirtualMachine.execute(argumentModule(false));

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertInstanceOf(NoneValue.class, result.globals().get("second"));
    }

    @Test
    void generatorMissingArgumentsFailAtCallTime() {
        VmExecutionResult result = VirtualMachine.execute(argumentModule(true));

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("TYPE_ERROR", result.diagnostics().get(0).code());
    }

    private static PbcModule argumentModule(boolean missing) {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "next", "value");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f)));
        if (!missing) {
            code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0));
        }
        code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, missing ? 0 : 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g));
        code.addAll(nextCall(names, globals, "first"));
        if (!missing) {
            code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f));
            code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
            code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
            code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g));
            code.addAll(nextCall(names, globals, "second"));
        }
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 1, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "value"), 1)));
        return module(names, PbcV2Fixtures.integers(42), code, globals, List.of(builtin(names, "next")), generator);
    }

    @Test
    void generatorCannotResumeInAnotherExecutionContext() {
        VmExecutionResult provided = VirtualMachine.execute(nextModule(false));
        assertTrue(provided.isSuccess(), provided.diagnostics().toString());
        dev.powerup.runtime.Value generator = provided.globals().get("g");
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "op", "next");
        List<PbcModule.GlobalSlot> globals = List.of(global(names, "f"));
        List<Instruction> moduleCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 1, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "op"), 1)));
        PbcModule host = module(names, List.of(), moduleCode, globals, List.of(builtin(names, "next")), function);

        VmExecutionResult result = VirtualMachine.executeFunction(host, "f", List.of(generator));

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
        assertTrue(result.diagnostics().get(0).message().contains("different execution context"));
    }

    @Test
    void terminalFailureReleasesActiveGeneratorDriver() {
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 15, 64, 256,
                4_194_304, 1_000_000, 64);
        VmExecutionSession session = VirtualMachine.createSession(nextModule(false), profile).sessionOrThrow();
        VmExecutionContext context = session.context();

        VmExecutionSlice slice = session.runSlice(1_000);

        assertEquals(VmSliceStatus.FAILED, slice.status());
        assertEquals(0, context.generatorDepth());
        session.release();
        context.heap().validate();
    }

    @Test
    void sessionReleaseResetsSuspendedGeneratorAccounting() {
        VmExecutionSession session = VirtualMachine.createSession(nextModule(false), VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmExecutionContext context = session.context();

        assertEquals(VmSliceStatus.COMPLETED, session.runSlice(1_000).status());
        assertEquals(1, context.suspendedGeneratorCount());

        session.release();

        assertEquals(0, context.suspendedGeneratorCount());
        context.heap().validate();
    }

    @Test
    void nestedGeneratorDepthLimitIsEnforced() {
        List<String> nameValues = new ArrayList<>();
        for (int index = 1; index <= 65; index++) {
            nameValues.add("f" + index);
        }
        nameValues.addAll(List.of("g", "next", "value"));
        List<PbcModule.Text> names = PbcV2Fixtures.names(nameValues.toArray(String[]::new));
        List<PbcModule.GlobalSlot> globals = new ArrayList<>();
        for (int index = 1; index <= 65; index++) {
            globals.add(global(names, "f" + index));
        }
        globals.add(global(names, "g"));
        sortGlobals(globals);
        List<Instruction> moduleCode = new ArrayList<>();
        for (int index = 1; index <= 65; index++) {
            moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, index));
            moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "f" + index, names)));
        }
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f1", names)));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 0));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "g", names)));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "g", names)));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.POP));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<FunctionSpec> functions = new ArrayList<>();
        for (int index = 1; index <= 65; index++) {
            List<Instruction> body = new ArrayList<>();
            if (index < 65) {
                body.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f" + (index + 1), names)));
                body.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 0));
                body.add(PbcV2Fixtures.ins(PbcOpcode.STORE_LOCAL, 0));
                body.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0));
                body.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0));
                body.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
                body.add(PbcV2Fixtures.ins(PbcOpcode.POP));
            }
            body.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
            body.add(PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE));
            body.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
            body.add(PbcV2Fixtures.ins(PbcOpcode.RETURN));
            List<PbcModule.LocalSlot> locals = index < 65
                    ? List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "value"), 0)) : List.of();
            functions.add(PbcV2Fixtures.nested(PbcV2Fixtures.code(body.toArray(Instruction[]::new)), 0, 0,
                    PbcV2Fixtures.nameIndex(names, "f" + index), locals));
        }
        PbcModule module = module(names, List.of(), moduleCode, globals, List.of(builtin(names, "next")),
                functions.toArray(FunctionSpec[]::new));
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 100, 256,
                4_194_304, 1_000_000, 64);

        VmExecutionResult result = VirtualMachine.execute(module, profile);

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
        assertTrue(result.diagnostics().get(0).message().contains("Generator nesting limit"),
                result.diagnostics().toString());
    }

    @Test
    void suspendedGeneratorLimitIsEnforced() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "generators", "counter", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "generators"),
                global(names, "counter")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int generators = globalIndex(globals, "generators", names);
        int counter = globalIndex(globals, "counter", names);
        List<Instruction> code = new ArrayList<>();
        code.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f));
        for (int index = 0; index < 65; index++) {
            code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
        }
        code.add(PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 65));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, generators));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, counter));
        int loop = code.size();
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, generators));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, counter));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f));
        code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 0));
        code.add(PbcV2Fixtures.ins(PbcOpcode.DUP));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0));
        code.add(PbcV2Fixtures.ins(PbcOpcode.ROT, 2));
        code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.POP));
        code.add(PbcV2Fixtures.ins(PbcOpcode.SET_ITEM));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, counter));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.ADD));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, counter));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, counter));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2));
        code.add(PbcV2Fixtures.ins(PbcOpcode.COMPARE_LT));
        int branch = code.size();
        code.add(PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_TRUE, 0));
        link(code, branch, loop);
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(0, 1, 65), code, globals,
                List.of(builtin(names, "next")), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
        assertTrue(result.diagnostics().get(0).message().contains("Suspended generator limit"),
                result.diagnostics().toString());
    }

    @Test
    void callerStackLimitDoesNotLeaveSuspendedGenerator() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.GET_ITER),
                PbcV2Fixtures.ins(PbcOpcode.FOR_ITER, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.HALT)));
        link(code, 7, 10);
        link(code, 9, 7);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(1), code, globals, List.of(), generator);
        VmExecutionProfile profile = new VmExecutionProfile(PbcVerificationProfile.defaults(), 100_000, 64, 1,
                4_194_304, 1_000_000, 64);
        VmExecutionSession session = VirtualMachine.createSession(module, profile).sessionOrThrow();
        VmExecutionContext context = session.context();

        VmExecutionSlice slice = session.runSlice(1_000);

        assertEquals(VmSliceStatus.FAILED, slice.status());
        assertEquals(0, context.generatorDepth());
        assertEquals(0, context.suspendedGeneratorCount());
        assertEquals(VmGenerator.State.FAILED,
                ((VmGenerator) session.globalsSnapshot().get("g")).state());
        session.release();
        context.heap().validate();
    }

    @Test
    void schedulerYieldPausesRunningGeneratorWithoutSuspendingIt() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        code.addAll(nextCall(names, globals, "first"));
        code.addAll(nextCall(names, globals, "second"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(1, 2), code, globals,
                List.of(builtin(names, "next")), generator);
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmExecutionContext context = session.context();

        assertEquals(VmSliceStatus.YIELDED, session.runSlice(1_000).status());
        assertEquals(1, assertInstanceOf(IntValue.class, session.globalsSnapshot().get("first")).value());
        assertTrue(!session.globalsSnapshot().containsKey("second"));
        assertEquals(1, context.generatorDepth());
        assertEquals(0, context.suspendedGeneratorCount());

        assertEquals(VmSliceStatus.COMPLETED, session.runSlice(1_000).status());
        assertEquals(2, assertInstanceOf(IntValue.class, session.globalsSnapshot().get("second")).value());
        assertEquals(0, context.generatorDepth());
        session.release();
    }

    @Test
    void generatorClosureRetainsCapturedCellAfterOuterReturn() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("outer", "g", "result", "next", "x", "inner");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "outer"), global(names, "g"),
                global(names, "result")));
        sortGlobals(globals);
        int outerGlobal = globalIndex(globals, "outer", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, outerGlobal),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, outerGlobal),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        moduleCode.addAll(nextCall(names, globals, "result"));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec outer = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_CELL, 0),
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 2),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 0, PbcV2Fixtures.nameIndex(names, "outer"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "x"), 2)),
                List.of(new PbcModule.CellSlot(0, 0)), List.of());
        FunctionSpec inner = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_FREE, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 1, 0, PbcV2Fixtures.nameIndex(names, "inner"), List.of(),
                List.of(), List.of(new PbcModule.FreeVariable(PbcV2Fixtures.nameIndex(names, "x"), 1, 0)));
        PbcModule module = module(names, PbcV2Fixtures.integers(42), moduleCode, globals,
                List.of(builtin(names, "next")), outer, inner);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(42, assertInstanceOf(IntValue.class, result.globals().get("result")).value());
    }

    @Test
    void yieldInsideRunningFinallyPreservesPendingAction() {
        VmExecutionResult result = VirtualMachine.execute(finallyYieldModule());

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code(), result.diagnostics().toString());
        assertEquals(0, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertEquals(0, assertInstanceOf(IntValue.class, result.globals().get("second")).value());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("third")).value());
    }

    private static PbcModule finallyYieldModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "third", "fourth", "next",
                "cleaned");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second"), global(names, "third"), global(names, "fourth")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        moduleCode.addAll(nextCall(names, globals, "first"));
        moduleCode.addAll(nextCall(names, globals, "second"));
        moduleCode.addAll(nextCall(names, globals, "third"));
        moduleCode.addAll(nextCall(names, globals, "fourth"));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.END_FINALLY),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        link(generatorCode, 3, 6);
        link(generatorCode, 6, 7);
        link(generatorCode, 9, 14);
        long base = moduleCode.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 1, base + offset(generatorCode, 0),
                offset(generatorCode, 7) - offset(generatorCode, 0), base + offset(generatorCode, 7),
                base + offset(generatorCode, 15), PbcV2Fixtures.NO_NAME, 0);
        FunctionSpec generator = PbcV2Fixtures.nested(PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)),
                0, 0, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "cleaned"), 0)));
        return moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(0, 1), moduleCode, globals,
                List.of(builtin(names, "next")), List.of(exception), List.of(2L, 1L), generator);
    }

    @Test
    void closePropagatesFinallyFailure() {
        VmExecutionResult result = VirtualMachine.execute(closeFinallyModule(false));

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("ZERO_DIVISION_ERROR", result.diagnostics().get(0).code(), result.diagnostics().toString());
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void yieldDuringCloseFailsGeneratorDeterministically() {
        VmExecutionResult result = VirtualMachine.execute(closeFinallyModule(true));

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code(), result.diagnostics().toString());
        assertTrue(result.diagnostics().get(0).message().contains("yielded during close"));
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    private static PbcModule closeFinallyModule(boolean yieldDuringFinally) {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "closed", "next", "close", "cleaned");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "closed")));
        sortGlobals(globals);
        List<PbcModule.BuiltinSlot> builtins = new ArrayList<>(List.of(builtin(names, "next"), builtin(names, "close")));
        builtins.sort((left, right) -> Long.compare(left.nameIndex(), right.nameIndex()));
        int nextBuiltin = builtinIndex(builtins, "next", names);
        int closeBuiltin = builtinIndex(builtins, "close", names);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "first", names)),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, closeBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "closed", names)),
                PbcV2Fixtures.ins(PbcOpcode.HALT)));
        List<Instruction> generatorCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0)));
        if (yieldDuringFinally) {
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.STORE_LOCAL, 0));
        } else {
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.DIV));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.POP));
        }
        int endFinally = generatorCode.size();
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.END_FINALLY));
        int cleanup = generatorCode.size();
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.RETURN));
        link(generatorCode, 3, 6);
        link(generatorCode, 6, 7);
        link(generatorCode, 9, endFinally);
        long base = moduleCode.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 1, base + offset(generatorCode, 0),
                offset(generatorCode, 7) - offset(generatorCode, 0), base + offset(generatorCode, 7),
                base + offset(generatorCode, cleanup), PbcV2Fixtures.NO_NAME, 0);
        FunctionSpec generator = PbcV2Fixtures.nested(PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)),
                0, 0, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "cleaned"), 0)));
        return moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(0, 1, 2), moduleCode, globals,
                builtins, List.of(exception), List.of(2L, yieldDuringFinally ? 1L : 2L), generator);
    }

    @Test
    void closeYieldCannotBeSuppressedByOrdinaryExcept() {
        VmExecutionResult result = VirtualMachine.execute(closeYieldCaughtModule());

        assertEquals(VmExecutionStatus.FAILED, result.status(), result.diagnostics().toString());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code(), result.diagnostics().toString());
        assertTrue(result.diagnostics().get(0).message().contains("yielded during close"),
                result.diagnostics().toString());
        assertTrue(!result.globals().containsKey("closed"), result.globals().toString());
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void finallyRunsAcrossYieldAndResume() {
        VmExecutionResult result = VirtualMachine.execute(finallyModule());

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code(), result.diagnostics().toString());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertEquals(2, assertInstanceOf(IntValue.class, result.globals().get("second")).value());
    }

    private static PbcModule closeYieldCaughtModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "closed", "next", "close", "Exception");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "closed")));
        sortGlobals(globals);
        List<PbcModule.BuiltinSlot> builtins = new ArrayList<>(List.of(builtin(names, "next"), builtin(names, "close")));
        builtins.sort((left, right) -> Long.compare(left.nameIndex(), right.nameIndex()));
        int nextBuiltin = builtinIndex(builtins, "next", names);
        int closeBuiltin = builtinIndex(builtins, "close", names);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "first", names)),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, closeBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "closed", names)),
                PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.SETUP_EXCEPT, 1),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN),
                PbcV2Fixtures.ins(PbcOpcode.END_FINALLY),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        link(generatorCode, 3, 6);
        link(generatorCode, 6, 7);
        link(generatorCode, 9, 19);
        link(generatorCode, 15, 19);
        long base = moduleCode.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord outer = new PbcModule.ExceptionRecord(1, 1, base + offset(generatorCode, 0),
                offset(generatorCode, 7) - offset(generatorCode, 0), base + offset(generatorCode, 7),
                base + offset(generatorCode, 20), PbcV2Fixtures.NO_NAME, 0);
        PbcModule.ExceptionRecord inner = new PbcModule.ExceptionRecord(1, 0, base + offset(generatorCode, 10),
                offset(generatorCode, 16) - offset(generatorCode, 10), base + offset(generatorCode, 16),
                PbcV2Fixtures.NO_NAME, PbcV2Fixtures.nameIndex(names, "Exception"), 0);
        FunctionSpec generator = PbcV2Fixtures.nested(PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)),
                0, 0, PbcV2Fixtures.nameIndex(names, "f"), List.of());
        return moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(0, 1), moduleCode, globals,
                builtins, List.of(outer, inner), List.of(2L, 1L), generator);
    }

    private static PbcModule finallyModule() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "third", "next", "cleaned");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second"), global(names, "third")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        moduleCode.addAll(nextCall(names, globals, "first"));
        moduleCode.addAll(nextCall(names, globals, "second"));
        moduleCode.addAll(nextCall(names, globals, "third"));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.NOT),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.END_FINALLY),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        link(generatorCode, 3, 6);
        link(generatorCode, 6, 7);
        link(generatorCode, 9, 12);
        long base = moduleCode.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 1, base + offset(generatorCode, 0),
                offset(generatorCode, 7) - offset(generatorCode, 0), base + offset(generatorCode, 7),
                base + offset(generatorCode, 13), PbcV2Fixtures.NO_NAME, 0);
        FunctionSpec generator = PbcV2Fixtures.nested(PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)),
                0, 0, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "cleaned"), 0)));
        return moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(1, 2), moduleCode, globals,
                List.of(builtin(names, "next")), List.of(exception), List.of(2L, 1L), generator);
    }

    @Test
    void nonNoneGeneratorReturnFailsClosed() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        code.addAll(nextCall(names, globals, "first"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g));
        code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.POP));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(0, 1), code, globals,
                List.of(builtin(names, "next")), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
        assertTrue(result.diagnostics().get(0).message().contains("return values must be None"));
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void nonNoneGeneratorReturnCannotBeCaughtInsideGenerator() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "next", "RuntimeError");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        code.addAll(nextCall(names, globals, "first"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_EXCEPT, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(1, 2), 1)),
                PbcV2Fixtures.ins(PbcOpcode.RETURN),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(1, 2), 2)),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN));
        long base = code.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 0,
                base + offset(generatorCode, 0), offset(generatorCode, 3) - offset(generatorCode, 0),
                base + offset(generatorCode, 3), PbcV2Fixtures.NO_NAME,
                PbcV2Fixtures.nameIndex(names, "RuntimeError"), 0);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)));
        PbcModule module = moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(1, 2), code, globals,
                List.of(builtin(names, "next")), List.of(exception), List.of(2L, 1L), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status(), result.diagnostics().toString());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void nonNoneGeneratorReturnCannotBeHiddenByFinally() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        code.addAll(nextCall(names, globals, "first"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(1, 2), 1)),
                PbcV2Fixtures.ins(PbcOpcode.RETURN),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(1, 2), 1)),
                PbcV2Fixtures.ins(PbcOpcode.JUMP_IF_FALSE, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN),
                PbcV2Fixtures.ins(PbcOpcode.END_FINALLY),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(1, 2), 2)),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        link(generatorCode, 4, 7);
        long base = code.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 1,
                base + offset(generatorCode, 0), offset(generatorCode, 3) - offset(generatorCode, 0),
                base + offset(generatorCode, 3), base + offset(generatorCode, 8), PbcV2Fixtures.NO_NAME, 0);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)));
        PbcModule module = moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(1, 2), code, globals,
                List.of(builtin(names, "next")), List.of(exception), List.of(2L, 1L), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status(), result.diagnostics().toString());
        assertEquals("RUNTIME_ERROR", result.diagnostics().get(0).code());
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void yieldAtProtectedRegionEndResumesFinally() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        code.addAll(nextCall(names, globals, "first"));
        code.addAll(nextCall(names, globals, "second"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.END_FINALLY),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN));
        long base = code.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 1,
                base + offset(generatorCode, 0), offset(generatorCode, 3) - offset(generatorCode, 0),
                base + offset(generatorCode, 3), base + offset(generatorCode, 4), PbcV2Fixtures.NO_NAME, 0);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)));
        PbcModule module = moduleWithExceptionsAndMaxStacks(names, List.of(), code, globals,
                List.of(builtin(names, "next")), List.of(exception), List.of(2L, 1L), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status(), result.diagnostics().toString());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code());
        assertInstanceOf(NoneValue.class, result.globals().get("first"));
        assertEquals(VmGenerator.State.COMPLETED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void closeAtProtectedRegionEndRunsFinally() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "closed", "next", "close");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "closed")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<PbcModule.BuiltinSlot> builtins = new ArrayList<>(List.of(builtin(names, "next"), builtin(names, "close")));
        builtins.sort((left, right) -> Long.compare(left.nameIndex(), right.nameIndex()));
        int nextBuiltin = builtinIndex(builtins, "next", names);
        int closeBuiltin = builtinIndex(builtins, "close", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "first", names)),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, closeBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "closed", names)),
                PbcV2Fixtures.ins(PbcOpcode.HALT)));
        List<Instruction> generatorCode = List.of(
                PbcV2Fixtures.ins(PbcOpcode.SETUP_FINALLY, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(0, 1), 1)),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, PbcV2Fixtures.constantIndex(
                        PbcV2Fixtures.integers(0, 1), 0)),
                PbcV2Fixtures.ins(PbcOpcode.DIV),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.END_FINALLY),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN));
        long base = code.stream().mapToInt(instruction -> 1 + instruction.opcode().operandBytes()).sum();
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(1, 1,
                base + offset(generatorCode, 0), offset(generatorCode, 3) - offset(generatorCode, 0),
                base + offset(generatorCode, 3), base + offset(generatorCode, 8), PbcV2Fixtures.NO_NAME, 0);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)));
        PbcModule module = moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(0, 1), code, globals,
                builtins, List.of(exception), List.of(2L, 2L), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status(), result.diagnostics().toString());
        assertEquals("ZERO_DIVISION_ERROR", result.diagnostics().get(0).code());
        assertEquals(VmGenerator.State.FAILED, ((VmGenerator) result.globals().get("g")).state());
    }

    @Test
    void explicitGeneratorStopIterationBecomesRuntimeError() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "caught", "next", "StopIteration", "RuntimeError");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "caught")));
        sortGlobals(globals);
        List<PbcModule.BuiltinSlot> builtins = new ArrayList<>(List.of(builtin(names, "next"),
                builtin(names, "StopIteration")));
        builtins.sort((left, right) -> Long.compare(left.nameIndex(), right.nameIndex()));
        int nextBuiltin = builtinIndex(builtins, "next", names);
        int stopBuiltin = builtinIndex(builtins, "StopIteration", names);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        int caught = globalIndex(globals, "caught", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.SETUP_EXCEPT, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, caught),
                PbcV2Fixtures.ins(PbcOpcode.HALT)));
        link(code, 16, 20);
        PbcModule.ExceptionRecord exception = new PbcModule.ExceptionRecord(0, 0, offset(code, 9),
                offset(code, 17) - offset(code, 9), offset(code, 17), 0xFFFFFFFFL,
                PbcV2Fixtures.nameIndex(names, "RuntimeError"), 0);
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, stopBuiltin),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.RAISE)));
        PbcModule module = moduleWithExceptionsAndMaxStacks(names, PbcV2Fixtures.integers(1), code, globals,
                builtins, List.of(exception), List.of(2L, 1L), generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("caught")).value());
    }

    @Test
    void generatorFailurePropagatesAndFailedStateIsDeterministic() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "caught", "failedCaught", "next",
                "ZeroDivisionError", "RuntimeError");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "caught"), global(names, "failedCaught")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        int caught = globalIndex(globals, "caught", names);
        int failedCaught = globalIndex(globals, "failedCaught", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.SETUP_EXCEPT, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, caught),
                PbcV2Fixtures.ins(PbcOpcode.SETUP_EXCEPT, 1),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.JUMP, 0),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, failedCaught),
                PbcV2Fixtures.ins(PbcOpcode.HALT)));
        link(code, 12, 16);
        link(code, 23, 27);
        List<PbcModule.ExceptionRecord> exceptions = List.of(
                new PbcModule.ExceptionRecord(0, 0, offset(code, 5), offset(code, 13) - offset(code, 5),
                        offset(code, 13), 0xFFFFFFFFL, PbcV2Fixtures.nameIndex(names, "ZeroDivisionError"), 0),
                new PbcModule.ExceptionRecord(0, 0, offset(code, 16), offset(code, 24) - offset(code, 16),
                        offset(code, 24), 0xFFFFFFFFL, PbcV2Fixtures.nameIndex(names, "RuntimeError"), 0));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.DIV),
                PbcV2Fixtures.ins(PbcOpcode.POP),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = moduleWithExceptions(names, PbcV2Fixtures.integers(0, 1, 2), code, globals,
                List.of(builtin(names, "next")), exceptions, generator);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertTrue(result.isSuccess(), result.diagnostics().toString());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("caught")).value());
        assertEquals(2, assertInstanceOf(IntValue.class, result.globals().get("failedCaught")).value());
    }

    @Test
    void gcRetainsLiveGeneratorAndReclaimsAbandonedFrames() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        code.addAll(nextCall(names, globals, "first"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.YIELD));
        code.addAll(nextCall(names, globals, "second"));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g));
        code.add(PbcV2Fixtures.ins(PbcOpcode.YIELD));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        PbcModule module = module(names, PbcV2Fixtures.integers(1, 2), code, globals,
                List.of(builtin(names, "next")), generator);
        VmExecutionSession session = VirtualMachine.createSession(module, VmExecutionProfile.defaults())
                .sessionOrThrow();
        VmExecutionContext context = session.context();

        assertEquals(VmSliceStatus.YIELDED, session.runSlice(1_000).status());
        dev.powerup.runtime.Value generatorValue = session.globalsSnapshot().get("g");
        assertInstanceOf(VmGenerator.class, generatorValue);
        VmCheckpointResult checkpoint = session.checkpoint(VmCheckpointProfile.defaults());
        assertTrue(!checkpoint.isSuccess());
        assertEquals("CHECKPOINT_NOT_ELIGIBLE", checkpoint.diagnostics().get(0).code());
        assertEquals(1, context.suspendedGeneratorCount());
        session.collectGarbage();
        assertTrue(context.heap().isManaged(generatorValue));
        assertEquals(1, context.suspendedGeneratorCount());

        assertEquals(VmSliceStatus.YIELDED, session.runSlice(1_000).status());
        assertEquals(2, assertInstanceOf(IntValue.class, session.globalsSnapshot().get("second")).value());
        long beforeAbandonment = context.heap().usedBytes();
        session.collectGarbage();
        assertEquals(0, context.suspendedGeneratorCount());
        assertTrue(!context.heap().isManaged(generatorValue));
        assertTrue(context.heap().usedBytes() <= beforeAbandonment);
        context.heap().validate();

        session.runSlice(1_000);
        session.release();
    }

    @Test
    void nestedGeneratorsHaveIndependentSuspensionState() {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "inner", "g", "first", "second", "third", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second"), global(names, "third")));
        sortGlobals(globals);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> moduleCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        moduleCode.addAll(nextCall(names, globals, "first"));
        moduleCode.addAll(nextCall(names, globals, "second"));
        moduleCode.addAll(nextCall(names, globals, "third"));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec outer = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 2),
                PbcV2Fixtures.ins(PbcOpcode.STORE_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 0, PbcV2Fixtures.nameIndex(names, "f"),
                List.of(new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "inner"), 0)));
        FunctionSpec inner = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 1, 0, PbcV2Fixtures.nameIndex(names, "inner"), List.of());
        PbcModule module = module(names, PbcV2Fixtures.integers(10, 20), moduleCode, globals,
                List.of(builtin(names, "next")), outer, inner);

        VmExecutionResult result = VirtualMachine.execute(module);

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code(), result.diagnostics().toString());
        assertEquals(10, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertEquals(20, assertInstanceOf(IntValue.class, result.globals().get("second")).value());
    }

    @Test
    void closeCreatedGeneratorDoesNotExecuteBody() {
        VmExecutionResult result = VirtualMachine.execute(closeModule(true));

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code());
        assertInstanceOf(NoneValue.class, result.globals().get("closed"));
    }

    @Test
    void closeSuspendedGeneratorReleasesItAndRejectsLaterResume() {
        VmExecutionResult result = VirtualMachine.execute(closeModule(false));

        assertEquals(VmExecutionStatus.FAILED, result.status());
        assertEquals("STOP_ITERATION", result.diagnostics().get(0).code());
        assertEquals(1, assertInstanceOf(IntValue.class, result.globals().get("first")).value());
        assertInstanceOf(NoneValue.class, result.globals().get("closed"));
        assertTrue(!((VmGenerator) result.globals().get("g")).hasNext());
    }

    private static PbcModule closeModule(boolean created) {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "closed", "next", "close");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "closed")));
        sortGlobals(globals);
        List<PbcModule.BuiltinSlot> builtins = new ArrayList<>(List.of(builtin(names, "next"), builtin(names, "close")));
        builtins.sort((left, right) -> Long.compare(left.nameIndex(), right.nameIndex()));
        int nextBuiltin = builtinIndex(builtins, "next", names);
        int closeBuiltin = builtinIndex(builtins, "close", names);
        int f = globalIndex(globals, "f", names);
        int g = globalIndex(globals, "g", names);
        List<Instruction> code = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, f),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, g)));
        if (!created) {
            code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin));
            code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g));
            code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
            code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "first", names)));
        }
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, closeBuiltin));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g));
        code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "closed", names)));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, nextBuiltin));
        code.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, g));
        code.add(PbcV2Fixtures.ins(PbcOpcode.CALL, 1));
        code.add(PbcV2Fixtures.ins(PbcOpcode.POP));
        code.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        List<Instruction> generatorCode = new ArrayList<>();
        if (created) {
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.DIV));
            generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.POP));
        }
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 2));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
        generatorCode.add(PbcV2Fixtures.ins(PbcOpcode.RETURN));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(generatorCode.toArray(Instruction[]::new)));
        return module(names, PbcV2Fixtures.integers(0, 1, 2), code, globals, builtins, generator);
    }

    private static PbcModule nextModule(boolean exhaust) {
        List<PbcModule.Text> names = PbcV2Fixtures.names("f", "g", "first", "second", "third", "next");
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(global(names, "f"), global(names, "g"),
                global(names, "first"), global(names, "second")));
        if (exhaust) {
            globals.add(global(names, "third"));
        }
        sortGlobals(globals);
        List<Instruction> moduleCode = new ArrayList<>(List.of(
                PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "f", names)),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "f", names)),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 0),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, "g", names))));
        moduleCode.addAll(nextCall(names, globals, "first"));
        moduleCode.addAll(nextCall(names, globals, "second"));
        if (exhaust) {
            moduleCode.addAll(nextCall(names, globals, "third"));
        }
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec generator = generator(names, "f", PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 0),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, 1),
                PbcV2Fixtures.ins(PbcOpcode.YIELD_VALUE),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)));
        return module(names, PbcV2Fixtures.integers(1, 2), moduleCode, globals,
                List.of(builtin(names, "next")), generator);
    }

    private static List<Instruction> nextCall(List<PbcModule.Text> names, List<PbcModule.GlobalSlot> globals,
                                               String result) {
        return List.of(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_BUILTIN, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, globalIndex(globals, "g", names)),
                PbcV2Fixtures.ins(PbcOpcode.CALL, 1),
                PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, globalIndex(globals, result, names)));
    }

    private static FunctionSpec generator(List<PbcModule.Text> names, String name, byte[] code) {
        return PbcV2Fixtures.nested(code, 0, 0, PbcV2Fixtures.nameIndex(names, name), List.of());
    }

    private static PbcModule module(List<PbcModule.Text> names, List<PbcModule.Constant> constants,
                                    List<Instruction> moduleCode, List<PbcModule.GlobalSlot> globals,
                                    List<PbcModule.BuiltinSlot> builtins, FunctionSpec... functions) {
        return moduleWithExceptions(names, constants, moduleCode, globals, builtins, List.of(), functions);
    }

    private static PbcModule moduleWithExceptions(List<PbcModule.Text> names, List<PbcModule.Constant> constants,
                                                  List<Instruction> moduleCode, List<PbcModule.GlobalSlot> globals,
                                                  List<PbcModule.BuiltinSlot> builtins,
                                                  List<PbcModule.ExceptionRecord> exceptions, FunctionSpec... functions) {
        return moduleWithExceptionsAndMaxStacks(names, constants, moduleCode, globals, builtins, exceptions, List.of(),
                functions);
    }

    private static PbcModule moduleWithExceptionsAndMaxStacks(List<PbcModule.Text> names,
                                                              List<PbcModule.Constant> constants,
                                                              List<Instruction> moduleCode,
                                                              List<PbcModule.GlobalSlot> globals,
                                                              List<PbcModule.BuiltinSlot> builtins,
                                                              List<PbcModule.ExceptionRecord> exceptions,
                                                              List<Long> maxStackOverrides, FunctionSpec... functions) {
        List<FunctionSpec> specs = new ArrayList<>();
        specs.add(new FunctionSpec(1, 0xFFFF, 0, PbcV2Fixtures.NO_NAME, List.of(), List.of(), List.of(), globals,
                builtins, PbcV2Fixtures.code(moduleCode.toArray(Instruction[]::new))));
        specs.addAll(List.of(functions));
        List<PbcModule.FunctionSignature> signatures = new ArrayList<>();
        for (FunctionSpec spec : specs) {
            signatures.add(PbcModule.FunctionSignature.legacy(spec.parameterCount()));
        }
        return PbcV2Fixtures.verified(PbcV2Fixtures.buildWithExceptionsAndMaxStacks(constants, names, specs, signatures,
                List.of(), exceptions, maxStackOverrides, PbcModule.FORMAT_V2));
    }

    private static void link(List<Instruction> code, int source, int target) {
        int sourceOffset = offset(code, source);
        int next = sourceOffset + 1 + code.get(source).opcode().operandBytes();
        int displacement = offset(code, target) - next;
        code.set(source, PbcV2Fixtures.ins(code.get(source).opcode(), displacement));
    }

    private static int offset(List<Instruction> code, int target) {
        int offset = 0;
        for (int index = 0; index < target; index++) {
            offset += 1 + code.get(index).opcode().operandBytes();
        }
        return offset;
    }

    private static void sortGlobals(List<PbcModule.GlobalSlot> globals) {
        globals.sort((left, right) -> Long.compare(left.nameIndex(), right.nameIndex()));
    }

    private static PbcModule.GlobalSlot global(List<PbcModule.Text> names, String name) {
        return new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, name), 1);
    }

    private static PbcModule.BuiltinSlot builtin(List<PbcModule.Text> names, String name) {
        return new PbcModule.BuiltinSlot(PbcV2Fixtures.nameIndex(names, name), 0);
    }

    private static int builtinIndex(List<PbcModule.BuiltinSlot> builtins, String name, List<PbcModule.Text> names) {
        long nameIndex = PbcV2Fixtures.nameIndex(names, name);
        for (int index = 0; index < builtins.size(); index++) {
            if (builtins.get(index).nameIndex() == nameIndex) {
                return index;
            }
        }
        throw new IllegalArgumentException(name);
    }

    private static int globalIndex(List<PbcModule.GlobalSlot> globals, String name, List<PbcModule.Text> names) {
        long nameIndex = PbcV2Fixtures.nameIndex(names, name);
        for (int index = 0; index < globals.size(); index++) {
            if (globals.get(index).nameIndex() == nameIndex) {
                return index;
            }
        }
        throw new IllegalArgumentException(name);
    }
}
