package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.Values;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcV2Fixtures;
import dev.powerup.runtime.pbc.PbcV2Fixtures.FunctionSpec;
import dev.powerup.runtime.pbc.PbcV2Fixtures.Instruction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class PbcV2CallSweepTest {
    @Test
    void deterministicValidExpandedCallsPreserveBindingAndOrdering() {
        Random random = new Random(0x4C32L);
        ValueRuntime values = new ValueRuntime();
        for (int iteration = 0; iteration < 32; iteration++) {
            boolean expandPositional = random.nextBoolean();
            boolean expandKeyword = random.nextBoolean();
            List<Value> fixed = integers(values, 1 + random.nextInt(3), iteration * 100);
            List<Value> expanded = integers(values, random.nextInt(4), iteration * 100 + 20);
            if (iteration % 5 == 0 && !expanded.isEmpty()) {
                expanded.set(0, values.list(values.integer(9_000 + iteration)));
            }
            List<String> names = new ArrayList<>(List.of("x", "y", "z", "w", "u", "v"));
            Collections.shuffle(names, random);
            int explicitCount = random.nextInt(4);
            int dictionaryCount = random.nextInt(4);
            List<NamedValue> explicit = new ArrayList<>();
            for (int index = 0; index < explicitCount; index++) {
                explicit.add(new NamedValue(names.get(index), values.integer(1_000 + iteration * 10 + index)));
            }
            DictValue dictionary = values.dictionary();
            for (int index = 0; index < dictionaryCount; index++) {
                String name = names.get(explicitCount + index);
                Value value = iteration % 7 == 0
                        ? values.dictionary()
                        : values.integer(2_000 + iteration * 10 + index);
                dictionary.put(values.string(name), value);
            }
            List<Value> allPositional = new ArrayList<>(fixed);
            if (expandPositional) {
                allPositional.addAll(expanded);
            }
            Map<String, Value> expectedKeywords = new LinkedHashMap<>();
            for (NamedValue keyword : explicit) {
                expectedKeywords.put(keyword.name(), keyword.value());
            }
            if (expandKeyword) {
                for (DictionaryEntry entry : dictionary.entries()) {
                    expectedKeywords.put(((StringValue) entry.key()).value(), entry.value());
                }
            }
            PbcModule module = expandedCallModule(fixed, values.list(expanded.toArray(Value[]::new)), expandPositional,
                    explicit, dictionary, expandKeyword);
            VmExecutionResult result = VirtualMachine.execute(module);
            assertTrue(result.isSuccess(), "iteration " + iteration + ": " + result.diagnostics());
            ListValue actual = assertInstanceOf(ListValue.class, result.globals().get("result"));
            Value expected = expectedResult(values, allPositional, expectedKeywords);
            assertTrue(Values.equal(expected, actual), "iteration " + iteration + ": expected " + expected
                    + " but got " + actual);
            DictValue actualKeywords = assertInstanceOf(DictValue.class, actual.get(2));
            assertEquals(List.copyOf(expectedKeywords.keySet()), actualKeywords.keys().stream()
                    .map(key -> ((StringValue) key).value()).toList());
        }
    }

    @Test
    void maximumNormalizedArgumentCountIsAcceptedAndNextIsRejected() {
        ValueRuntime values = new ValueRuntime();
        List<Value> fixed = integers(values, 32, 0);
        List<Value> expanded = integers(values, 32, 100);
        PbcModule maximum = expandedCallModule(fixed, values.list(expanded.toArray(Value[]::new)), true,
                List.of(), values.dictionary(), false);
        VmExecutionResult accepted = VirtualMachine.execute(maximum);
        assertTrue(accepted.isSuccess(), accepted.diagnostics().toString());
        ListValue result = assertInstanceOf(ListValue.class, accepted.globals().get("result"));
        assertEquals(63, assertInstanceOf(ListValue.class, result.get(1)).size());
        assertEquals(0, assertInstanceOf(DictValue.class, result.get(2)).size());

        List<Value> excessive = integers(values, 33, 200);
        PbcModule overLimit = expandedCallModule(fixed, values.list(excessive.toArray(Value[]::new)), true,
                List.of(), values.dictionary(), false);
        VmExecutionResult rejected = VirtualMachine.execute(overLimit);
        assertTrue(!rejected.isSuccess(), rejected.diagnostics().toString());
        assertTrue(rejected.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.code().equals("ARGUMENT_LIMIT_EXCEEDED")));
    }

    private static Value expectedResult(ValueRuntime values, List<Value> positional, Map<String, Value> keywords) {
        ListValue variadic = values.list(positional.subList(1, positional.size()).toArray(Value[]::new));
        DictValue keywordDictionary = values.dictionary();
        for (Map.Entry<String, Value> entry : keywords.entrySet()) {
            keywordDictionary.put(values.string(entry.getKey()), entry.getValue());
        }
        return values.list(positional.getFirst(), variadic, keywordDictionary);
    }

    private static List<Value> integers(ValueRuntime values, int count, long start) {
        List<Value> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            result.add(values.integer(start + index));
        }
        return result;
    }

    private static PbcModule expandedCallModule(List<Value> fixed, ListValue expanded, boolean expandPositional,
                                                 List<NamedValue> explicit, DictValue dictionary,
                                                 boolean expandKeyword) {
        Set<String> nameValues = new TreeSet<>(List.of("a", "args", "f", "kwargs", "result"));
        Set<Long> integerConstants = new TreeSet<>();
        Set<String> stringConstants = new TreeSet<>();
        for (Value value : fixed) {
            collectConstants(value, integerConstants, stringConstants);
        }
        collectConstants(expanded, integerConstants, stringConstants);
        for (NamedValue keyword : explicit) {
            nameValues.add(keyword.name());
            collectConstants(keyword.value(), integerConstants, stringConstants);
        }
        for (DictionaryEntry entry : dictionary.entries()) {
            nameValues.add(((StringValue) entry.key()).value());
            collectConstants(entry.key(), integerConstants, stringConstants);
            collectConstants(entry.value(), integerConstants, stringConstants);
        }
        List<PbcModule.Text> names = PbcV2Fixtures.names(nameValues.toArray(String[]::new));
        List<PbcModule.Constant> constants = new ArrayList<>();
        for (long value : integerConstants) {
            constants.add(PbcModule.Constant.integer(value));
        }
        for (String value : stringConstants) {
            constants.add(PbcModule.Constant.string(PbcModule.Text.of(value)));
        }
        List<PbcModule.GlobalSlot> globals = new ArrayList<>(List.of(
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "f"), 1),
                new PbcModule.GlobalSlot(PbcV2Fixtures.nameIndex(names, "result"), 1)));
        globals.sort(Comparator.comparingLong(PbcModule.GlobalSlot::nameIndex));
        int functionGlobal = globalIndex(globals, "f", names);
        int resultGlobal = globalIndex(globals, "result", names);
        List<Instruction> moduleCode = new ArrayList<>();
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.MAKE_FUNCTION, 1));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, functionGlobal));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_GLOBAL, functionGlobal));
        for (Value value : fixed) {
            emit(value, constants, moduleCode);
        }
        if (expandPositional) {
            emit(expanded, constants, moduleCode);
        }
        for (NamedValue keyword : explicit) {
            emit(keyword.value(), constants, moduleCode);
        }
        if (expandKeyword) {
            emit(dictionary, constants, moduleCode);
        }
        int descriptorFlags = (expandPositional ? PbcModule.CALL_EXPAND_POSITIONAL : 0)
                | (expandKeyword ? PbcModule.CALL_EXPAND_KEYWORD : 0);
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.CALL_V2, 0));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.STORE_GLOBAL, resultGlobal));
        moduleCode.add(PbcV2Fixtures.ins(PbcOpcode.HALT));
        FunctionSpec moduleFunction = PbcV2Fixtures.module(
                PbcV2Fixtures.code(moduleCode.toArray(Instruction[]::new)), globals);
        FunctionSpec function = PbcV2Fixtures.nested(PbcV2Fixtures.code(
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 0),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 1),
                PbcV2Fixtures.ins(PbcOpcode.LOAD_LOCAL, 2),
                PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, 3),
                PbcV2Fixtures.ins(PbcOpcode.RETURN)), 0, 2, PbcV2Fixtures.nameIndex(names, "f"), List.of(
                        new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "a"), 1),
                        new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "args"), 1),
                        new PbcModule.LocalSlot(PbcV2Fixtures.nameIndex(names, "kwargs"), 0)));
        List<Long> keywordNames = explicit.stream()
                .map(keyword -> (long) PbcV2Fixtures.nameIndex(names, keyword.name())).toList();
        return PbcV2Fixtures.verified(PbcV2Fixtures.build(constants, names, List.of(moduleFunction, function),
                List.of(PbcModule.FunctionSignature.legacy(0),
                        new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, 3, 2, 0, List.of(
                                0, PbcModule.PARAM_VARIADIC_POSITIONAL, PbcModule.PARAM_VARIADIC_KEYWORD))),
                List.of(new PbcModule.CallDescriptor(descriptorFlags, fixed.size(), explicit.size(), 0, keywordNames)),
                PbcModule.FORMAT_V2));
    }

    private static void collectConstants(Value value, Set<Long> integers, Set<String> strings) {
        if (value instanceof IntValue integer) {
            integers.add(integer.value());
        } else if (value instanceof StringValue string) {
            strings.add(string.value());
        } else if (value instanceof ListValue list) {
            for (Value element : list.elements()) {
                collectConstants(element, integers, strings);
            }
        } else if (value instanceof DictValue dictionary) {
            for (DictionaryEntry entry : dictionary.entries()) {
                collectConstants(entry.key(), integers, strings);
                collectConstants(entry.value(), integers, strings);
            }
        }
    }

    private static void emit(Value value, List<PbcModule.Constant> constants, List<Instruction> output) {
        if (value instanceof IntValue integer) {
            output.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, constantIndex(constants, integer)));
        } else if (value instanceof NoneValue) {
            output.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_NONE));
        } else if (value instanceof StringValue string) {
            output.add(PbcV2Fixtures.ins(PbcOpcode.LOAD_CONST, constantIndex(constants, string)));
        } else if (value instanceof ListValue list) {
            for (Value element : list.elements()) {
                emit(element, constants, output);
            }
            output.add(PbcV2Fixtures.ins(PbcOpcode.BUILD_LIST, list.size()));
        } else if (value instanceof DictValue dictionary) {
            for (DictionaryEntry entry : dictionary.entries()) {
                emit(entry.key(), constants, output);
                emit(entry.value(), constants, output);
            }
            output.add(PbcV2Fixtures.ins(PbcOpcode.BUILD_DICT, dictionary.size()));
        } else {
            throw new IllegalArgumentException("Unsupported sweep value");
        }
    }

    private static int constantIndex(List<PbcModule.Constant> constants, Value value) {
        for (int index = 0; index < constants.size(); index++) {
            PbcModule.Constant constant = constants.get(index);
            if (value instanceof IntValue integer && constant.kind() == 2
                    && constant.integerValue() == integer.value()) {
                return index;
            }
            if (value instanceof StringValue string && constant.kind() == 4
                    && new String(constant.stringValue().utf8(), StandardCharsets.UTF_8).equals(string.value())) {
                return index;
            }
        }
        throw new IllegalArgumentException("Missing constant");
    }

    private static int globalIndex(List<PbcModule.GlobalSlot> globals, String name, List<PbcModule.Text> names) {
        long nameIndex = PbcV2Fixtures.nameIndex(names, name);
        for (int index = 0; index < globals.size(); index++) {
            if (globals.get(index).nameIndex() == nameIndex) {
                return index;
            }
        }
        throw new IllegalArgumentException("Unknown global");
    }

    private record NamedValue(String name, Value value) {
    }
}
