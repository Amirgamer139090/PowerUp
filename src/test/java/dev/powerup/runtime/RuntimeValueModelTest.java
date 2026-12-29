package dev.powerup.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuntimeValueModelTest {
    private static ValueRuntime runtime() {
        return new ValueRuntime(new ResourceAccounting(1_000_000, 10_000));
    }

    private static long integer(Value value) {
        return ((IntValue) value).value();
    }

    private static String string(Value value) {
        return ((StringValue) value).value();
    }

    @Test
    void primitiveTypesExposeTheirValuesAndKinds() {
        ValueRuntime runtime = runtime();
        assertSame(NoneValue.INSTANCE, runtime.none());
        assertTrue(runtime.bool(true).value());
        assertFalse(runtime.bool(false).value());
        assertEquals(42, runtime.integer(42).value());
        assertEquals(3.5, runtime.floating(3.5).value());
        assertEquals("Power Up!", runtime.string("Power Up!").value());
        assertEquals(ValueKind.NONE, runtime.none().kind());
        assertEquals(ValueKind.BOOL, runtime.bool(true).kind());
        assertEquals(ValueKind.INT, runtime.integer(1).kind());
        assertEquals(ValueKind.FLOAT, runtime.floating(1).kind());
        assertEquals(ValueKind.STRING, runtime.string("x").kind());
    }

    @Test
    void noneAndBooleansAreCanonicalSingletons() {
        ValueRuntime runtime = runtime();
        assertSame(runtime.none(), runtime.none());
        assertSame(BooleanValue.TRUE, runtime.bool(true));
        assertSame(BooleanValue.FALSE, runtime.bool(false));
        assertTrue(Values.identical(runtime.none(), NoneValue.INSTANCE));
    }

    @Test
    void booleanIsDistinctFromIntegerAndFloat() {
        ValueRuntime runtime = runtime();
        assertFalse(Values.equal(runtime.bool(true), runtime.integer(1)));
        assertFalse(Values.equal(runtime.bool(true), runtime.floating(1.0)));
        assertFalse(Values.equal(runtime.integer(0), runtime.bool(false)));
        assertTrue(Values.equal(runtime.bool(true), runtime.bool(true)));
    }

    @Test
    void integerBoundariesAndCheckedArithmeticAreExact() {
        ValueRuntime runtime = runtime();
        assertEquals(Long.MIN_VALUE, runtime.integer(Long.MIN_VALUE).value());
        assertEquals(Long.MAX_VALUE, runtime.integer(Long.MAX_VALUE).value());
        assertEquals(Long.MAX_VALUE, Values.addExact(Long.MAX_VALUE - 1, 1));
        assertEquals(Long.MIN_VALUE, Values.subtractExact(Long.MIN_VALUE + 1, 1));
        assertThrows(OverflowError.class, () -> Values.addExact(Long.MAX_VALUE, 1));
        assertThrows(OverflowError.class, () -> Values.subtractExact(Long.MIN_VALUE, 1));
        assertThrows(OverflowError.class, () -> Values.multiplyExact(Long.MAX_VALUE, 2));
        assertThrows(OverflowError.class, () -> Values.negateExact(Long.MIN_VALUE));
    }

    @Test
    void integerFloatEqualityDoesNotLoseIntegerPrecision() {
        ValueRuntime runtime = runtime();
        assertTrue(Values.equal(runtime.integer(1), runtime.floating(1.0)));
        assertTrue(Values.equal(runtime.floating(1.0), runtime.integer(1)));
        assertFalse(Values.equal(runtime.integer(9_007_199_254_740_993L),
                runtime.floating(9_007_199_254_740_992.0)));
        assertTrue(Values.equal(runtime.integer(Long.MIN_VALUE), runtime.floating(-0x1.0p63)));
        assertFalse(Values.equal(runtime.integer(Long.MAX_VALUE), runtime.floating(0x1.0p63)));
        assertFalse(Values.equal(runtime.integer(0), runtime.floating(Double.POSITIVE_INFINITY)));
    }

    @Test
    void nanIsUnequalAndSignedZeroIsValueEqualButNotIdentical() {
        ValueRuntime runtime = runtime();
        FloatValue nan = runtime.floating(Double.NaN);
        assertFalse(Values.equal(nan, nan));
        assertTrue(Values.notEqual(nan, nan));
        assertTrue(Values.equal(runtime.floating(0.0), runtime.floating(-0.0)));
        assertFalse(Values.identical(runtime.floating(0.0), runtime.floating(-0.0)));
        assertTrue(Values.identical(nan, nan));
        assertTrue(Values.equal(runtime.floating(Double.POSITIVE_INFINITY),
                runtime.floating(Double.POSITIVE_INFINITY)));
    }

    @Test
    void floatToIntConversionTruncatesAndChecksRange() {
        assertEquals(1, Values.intFromFloat(1.9));
        assertEquals(-1, Values.intFromFloat(-1.9));
        assertEquals(Long.MIN_VALUE, Values.intFromFloat(-0x1.0p63));
        assertThrows(ValueError.class, () -> Values.intFromFloat(Double.NaN));
        assertThrows(OverflowError.class, () -> Values.intFromFloat(Double.POSITIVE_INFINITY));
        assertThrows(OverflowError.class, () -> Values.intFromFloat(0x1.0p63));
        assertThrows(OverflowError.class, () -> Values.intFromFloat(-0x1.0p63 - 0x1.0p62));
    }

    @Test
    void truthinessUsesLanguageFalseValues() {
        ValueRuntime runtime = runtime();
        assertFalse(Values.truthy(runtime.none()));
        assertFalse(Values.truthy(runtime.bool(false)));
        assertFalse(Values.truthy(runtime.integer(0)));
        assertFalse(Values.truthy(runtime.floating(-0.0)));
        assertFalse(Values.truthy(runtime.string("")));
        assertFalse(Values.truthy(runtime.list()));
        assertFalse(Values.truthy(runtime.dictionary()));
        assertTrue(Values.truthy(runtime.floating(Double.NaN)));
        assertTrue(Values.truthy(runtime.string("0")));
        assertTrue(Values.truthy(runtime.range(0, 0, 1)));
    }

    @Test
    void listSupportsMutationOrderingAndNegativeIndexes() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1), runtime.integer(2), runtime.integer(3));
        assertEquals(3, list.size());
        assertEquals(1, integer(list.get(0)));
        assertEquals(3, integer(list.get(-1)));
        list.set(1, runtime.integer(9));
        assertEquals(9, integer(list.get(1)));
        list.add(runtime.integer(4));
        assertEquals(4, integer(list.get(-1)));
        list.add(1, runtime.integer(7));
        assertEquals(7, integer(list.get(1)));
        assertEquals(7, integer(list.remove(1)));
        assertEquals(4, list.size());
    }

    @Test
    void listRejectsInvalidIndexesAndBooleanIndexes() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1));
        assertThrows(IndexError.class, () -> list.get(1));
        assertThrows(IndexError.class, () -> list.get(-2));
        assertThrows(IndexError.class, () -> list.remove(-2));
        assertThrows(TypeError.class, () -> list.get(BooleanValue.TRUE));
        assertThrows(TypeError.class, () -> list.set(BooleanValue.FALSE, runtime.integer(2)));
    }

    @Test
    void listModificationCounterTracksOnlyStructuralChanges() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1), runtime.integer(2));
        long initial = list.modificationCounter();
        list.set(0, runtime.integer(8));
        assertEquals(initial, list.modificationCounter());
        list.add(runtime.integer(3));
        assertEquals(initial + 1, list.modificationCounter());
        list.remove(0);
        assertEquals(initial + 2, list.modificationCounter());
        list.clear();
        assertEquals(initial + 3, list.modificationCounter());
        list.clear();
        assertEquals(initial + 3, list.modificationCounter());
    }

    @Test
    void listElementsSnapshotIsImmutableAndIndependent() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1));
        List<Value> snapshot = list.elements();
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        list.add(runtime.integer(2));
        assertEquals(1, snapshot.size());
        assertEquals(2, list.size());
    }

    @Test
    void listIteratorPreservesOrderAndStops() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1), runtime.integer(2), runtime.integer(3));
        IteratorValue iterator = runtime.iterator(list);
        assertTrue(iterator.hasNext());
        assertEquals(1, integer(iterator.next()));
        assertEquals(2, integer(iterator.next()));
        assertEquals(3, integer(iterator.next()));
        assertFalse(iterator.hasNext());
        assertThrows(StopIteration.class, iterator::next);
        assertSame(iterator, runtime.iterator(iterator));
    }

    @Test
    void listIteratorIsFailFastAfterStructuralMutation() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1), runtime.integer(2));
        IteratorValue iterator = runtime.iterator(list);
        iterator.next();
        list.add(runtime.integer(3));
        assertThrows(RuntimeError.class, iterator::next);
        assertThrows(RuntimeError.class, iterator::hasNext);
    }

    @Test
    void listReplacementDoesNotInvalidateIterator() {
        ValueRuntime runtime = runtime();
        ListValue list = runtime.list(runtime.integer(1), runtime.integer(2));
        IteratorValue iterator = runtime.iterator(list);
        assertEquals(1, integer(iterator.next()));
        list.set(1, runtime.integer(9));
        assertEquals(9, integer(iterator.next()));
        assertFalse(iterator.hasNext());
    }

    @Test
    void dictionaryPreservesInsertionOrderAndReplacementDoesNotMoveKeys() {
        ValueRuntime runtime = runtime();
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.string("a"), runtime.integer(1));
        dictionary.put(runtime.string("b"), runtime.integer(2));
        assertEquals(List.of("a", "b"), dictionary.keys().stream().map(RuntimeValueModelTest::string).toList());
        long counter = dictionary.modificationCounter();
        dictionary.put(runtime.string("a"), runtime.integer(9));
        assertEquals(counter, dictionary.modificationCounter());
        assertEquals(List.of("a", "b"), dictionary.keys().stream().map(RuntimeValueModelTest::string).toList());
        assertEquals(9, integer(dictionary.get(runtime.string("a"))));
        dictionary.put(runtime.string("c"), runtime.integer(3));
        assertEquals(counter + 1, dictionary.modificationCounter());
    }

    @Test
    void dictionaryKeysUseLanguageEqualityAndRestrictedTypes() {
        ValueRuntime runtime = runtime();
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.bool(true), runtime.integer(1));
        dictionary.put(runtime.integer(1), runtime.integer(2));
        dictionary.put(runtime.none(), runtime.integer(3));
        assertEquals(3, dictionary.size());
        assertEquals(1, integer(dictionary.get(runtime.bool(true))));
        assertEquals(2, integer(dictionary.get(runtime.integer(1))));
        assertEquals(3, integer(dictionary.get(runtime.none())));
        assertThrows(TypeError.class, () -> dictionary.put(runtime.floating(1), runtime.integer(4)));
        assertThrows(TypeError.class, () -> dictionary.put(runtime.list(), runtime.integer(4)));
    }

    @Test
    void dictionaryMissingKeysAndRemovalAreControlled() {
        ValueRuntime runtime = runtime();
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.string("a"), runtime.integer(1));
        assertThrows(KeyError.class, () -> dictionary.get(runtime.string("missing")));
        assertTrue(dictionary.containsKey(runtime.string("a")));
        assertEquals(1, integer(dictionary.remove(runtime.string("a"))));
        assertFalse(dictionary.containsKey(runtime.string("a")));
        assertThrows(KeyError.class, () -> dictionary.remove(runtime.string("a")));
    }

    @Test
    void dictionaryIteratorUsesKeyInsertionOrder() {
        ValueRuntime runtime = runtime();
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.string("a"), runtime.integer(1));
        dictionary.put(runtime.string("b"), runtime.integer(2));
        IteratorValue iterator = runtime.iterator(dictionary);
        assertEquals("a", string(iterator.next()));
        assertEquals("b", string(iterator.next()));
        assertFalse(iterator.hasNext());
        assertThrows(StopIteration.class, iterator::next);
    }

    @Test
    void dictionaryIteratorIsFailFastButAllowsValueReplacement() {
        ValueRuntime runtime = runtime();
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.string("a"), runtime.integer(1));
        dictionary.put(runtime.string("b"), runtime.integer(2));
        IteratorValue iterator = runtime.iterator(dictionary);
        assertEquals("a", string(iterator.next()));
        dictionary.put(runtime.string("a"), runtime.integer(9));
        assertEquals("b", string(iterator.next()));
        dictionary.put(runtime.string("c"), runtime.integer(3));
        assertThrows(RuntimeError.class, iterator::next);
        assertThrows(RuntimeError.class, iterator::hasNext);
    }

    @Test
    void stringsUseUnicodeCodePointsForLengthAndIndexing() {
        ValueRuntime runtime = runtime();
        StringValue value = runtime.string("Aπ😀");
        assertEquals(3, value.length());
        assertEquals('A', value.codePoint(0));
        assertEquals(0x03C0, value.codePoint(1));
        assertEquals(0x1F600, value.codePoint(2));
        assertEquals(0x1F600, value.codePoint(-1));
        assertThrows(IndexError.class, () -> value.codePoint(3));
        assertThrows(TypeError.class, () -> value.codePoint(BooleanValue.TRUE));
    }

    @Test
    void stringsSupportPositiveNegativeAndClampedSlices() {
        ValueRuntime runtime = runtime();
        StringValue value = runtime.string("aπ😀b");
        assertEquals("π😀", value.slice(runtime, 1, 3, 1).value());
        assertEquals("b😀πa", value.slice(runtime, -1, -5, -1).value());
        assertEquals("b😀π", value.slice(runtime, 3, 0, -1).value());
        assertEquals("aπ😀b", value.slice(runtime, -100, 100, 1).value());
        assertEquals("", value.slice(runtime, 2, 2, 1).value());
        assertThrows(ValueError.class, () -> value.slice(runtime, 0, 2, 0));
    }

    @Test
    void stringsExposeUtf8AndDefensiveCodePointArrays() {
        ValueRuntime runtime = runtime();
        StringValue value = runtime.string("π");
        assertArrayEquals("π".getBytes(StandardCharsets.UTF_8), value.utf8Bytes());
        assertEquals(2, value.utf8Length());
        int[] codePoints = value.codePoints();
        codePoints[0] = 0;
        assertEquals(0x03C0, value.codePoint(0));
        assertThrows(ValueError.class, () -> runtime.string("\uD800"));
        assertThrows(ValueError.class, () -> runtime.string("\uDC00"));
    }

    @Test
    void stringIteratorYieldsCodePointStrings() {
        ValueRuntime runtime = runtime();
        StringValue value = runtime.string("Aπ😀");
        IteratorValue iterator = runtime.iterator(value);
        assertEquals("A", string(iterator.next()));
        assertEquals("π", string(iterator.next()));
        assertEquals("😀", string(iterator.next()));
        assertFalse(iterator.hasNext());
        assertThrows(StopIteration.class, iterator::next);
    }

    @Test
    void rangesAreLazyAndSupportPositiveSteps() {
        ValueRuntime runtime = runtime();
        long before = runtime.accounting().usedBytes();
        RangeValue range = runtime.range(1, 6, 2);
        assertEquals(ResourceAccounting.RANGE_BYTES, runtime.accounting().usedBytes() - before);
        assertEquals(3, range.length());
        IteratorValue iterator = runtime.iterator(range);
        assertEquals(1, integer(iterator.next()));
        assertEquals(3, integer(iterator.next()));
        assertEquals(5, integer(iterator.next()));
        assertFalse(iterator.hasNext());
        assertThrows(StopIteration.class, iterator::next);
    }

    @Test
    void rangesSupportNegativeStepsAndEmptyDirections() {
        ValueRuntime runtime = runtime();
        RangeValue range = runtime.range(5, 0, -2);
        assertEquals(3, range.length());
        IteratorValue iterator = runtime.iterator(range);
        assertEquals(5, integer(iterator.next()));
        assertEquals(3, integer(iterator.next()));
        assertEquals(1, integer(iterator.next()));
        assertFalse(iterator.hasNext());
        assertEquals(0, runtime.range(0, 5, -1).length());
        assertEquals(0, runtime.range(5, 0, 1).length());
    }

    @Test
    void rangesRejectZeroStepAndCheckLengthWithoutLengthAllocation() {
        ValueRuntime runtime = runtime();
        assertThrows(ValueError.class, () -> runtime.range(0, 10, 0));
        ResourceAccounting accounting = new ResourceAccounting(10_000, 2);
        ValueRuntime limited = new ValueRuntime(accounting);
        assertThrows(MemoryError.class, () -> limited.range(0, 3, 1));
        assertEquals(0, accounting.usedBytes());
    }

    @Test
    void rangeIterationHandlesSigned64BoundariesWithoutOverflow() {
        ValueRuntime runtime = runtime();
        IteratorValue positive = runtime.iterator(runtime.range(Long.MAX_VALUE - 1, Long.MAX_VALUE, 1));
        assertEquals(Long.MAX_VALUE - 1, integer(positive.next()));
        assertFalse(positive.hasNext());
        assertThrows(StopIteration.class, positive::next);
        IteratorValue negative = runtime.iterator(runtime.range(Long.MIN_VALUE + 1, Long.MIN_VALUE, -1));
        assertEquals(Long.MIN_VALUE + 1, integer(negative.next()));
        assertFalse(negative.hasNext());
        assertThrows(StopIteration.class, negative::next);
    }

    @Test
    void recursiveListEqualityIsStructuralButIdentityIsDistinct() {
        ValueRuntime runtime = runtime();
        ListValue left = runtime.list(runtime.integer(1), runtime.list(runtime.string("x")));
        ListValue right = runtime.list(runtime.integer(1), runtime.list(runtime.string("x")));
        assertTrue(Values.equal(left, right));
        assertFalse(Values.identical(left, right));
        right.set(1, runtime.list(runtime.string("y")));
        assertFalse(Values.equal(left, right));
    }

    @Test
    void dictionaryEqualityIgnoresInsertionOrder() {
        ValueRuntime runtime = runtime();
        DictValue left = runtime.dictionary();
        left.put(runtime.string("a"), runtime.integer(1));
        left.put(runtime.string("b"), runtime.integer(2));
        DictValue right = runtime.dictionary();
        right.put(runtime.string("b"), runtime.integer(2));
        right.put(runtime.string("a"), runtime.integer(1));
        assertTrue(Values.equal(left, right));
        assertFalse(Values.identical(left, right));
        right.put(runtime.string("a"), runtime.integer(3));
        assertFalse(Values.equal(left, right));
    }

    @Test
    void cyclicCollectionEqualityRaisesValueErrorInsteadOfRecursing() {
        ValueRuntime runtime = runtime();
        ListValue cyclic = runtime.list();
        cyclic.add(cyclic);
        assertThrows(ValueError.class, () -> Values.equal(cyclic, cyclic));
        ListValue other = runtime.list();
        other.add(other);
        assertThrows(ValueError.class, () -> Values.equal(cyclic, other));
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.string("self"), dictionary);
        assertThrows(ValueError.class, () -> Values.equal(dictionary, dictionary));
    }

    @Test
    void identityComparisonIsSeparateFromStructuralEquality() {
        ValueRuntime runtime = runtime();
        ListValue left = runtime.list();
        ListValue right = runtime.list();
        assertTrue(Values.equal(left, right));
        assertFalse(Values.identical(left, right));
        assertTrue(Values.identical(left, left));
        assertFalse(Values.identical(runtime.integer(1), runtime.floating(1.0)));
        assertTrue(Values.identical(runtime.string("same"), runtime.string("same")));
    }

    @Test
    void resourceAccountingTracksAllocationGrowthAndRelease() {
        ResourceAccounting accounting = new ResourceAccounting(10_000, 10);
        ValueRuntime runtime = new ValueRuntime(accounting);
        long initial = accounting.usedBytes();
        runtime.integer(1);
        assertEquals(initial + ResourceAccounting.INT_BYTES, accounting.usedBytes());
        ListValue list = runtime.list();
        long afterList = accounting.usedBytes();
        list.add(runtime.integer(2));
        assertEquals(afterList + ResourceAccounting.INT_BYTES + ResourceAccounting.REFERENCE_BYTES,
                accounting.usedBytes());
        list.remove(0);
        assertEquals(afterList + ResourceAccounting.INT_BYTES, accounting.usedBytes());
        assertEquals(ResourceAccounting.LIST_HEADER_BYTES, list.resourceBytes());
    }

    @Test
    void memoryLimitsFailBeforeMutationAndReportControlledErrors() {
        ResourceAccounting accounting = new ResourceAccounting(8, 10);
        ValueRuntime runtime = new ValueRuntime(accounting);
        MemoryError error = assertThrows(MemoryError.class, () -> runtime.integer(1));
        assertEquals(8, error.limitBytes());
        assertEquals(0, error.usedBytes());
        assertEquals(0, accounting.usedBytes());

        ResourceAccounting collectionAccounting = new ResourceAccounting(10_000, 1);
        ValueRuntime collectionRuntime = new ValueRuntime(collectionAccounting);
        ListValue list = collectionRuntime.list();
        list.add(collectionRuntime.integer(1));
        IntValue second = collectionRuntime.integer(2);
        long before = collectionAccounting.usedBytes();
        long counter = list.modificationCounter();
        assertThrows(MemoryError.class, () -> list.add(second));
        assertEquals(before, collectionAccounting.usedBytes());
        assertEquals(1, list.size());
        assertEquals(counter, list.modificationCounter());
    }

    @Test
    void primitiveValuesAndCollectionSnapshotsRemainImmutable() {
        ValueRuntime runtime = runtime();
        IntValue integer = runtime.integer(4);
        assertEquals(4, integer.value());
        StringValue string = runtime.string("abc");
        assertEquals("abc", string.value());
        assertArrayEquals(new int[] {'a', 'b', 'c'}, string.codePoints());
        assertEquals("a", string.slice(runtime, 0, 1).value());
        assertEquals("abc", string.value());
    }
}
