package dev.powerup.runtime.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import org.junit.jupiter.api.Test;

class PersistentDataCodecTest {
    @Test
    void primitiveValuesRoundTrip() {
        ValueRuntime runtime = runtime();
        for (Value value : new Value[] {NoneValue.INSTANCE, dev.powerup.runtime.BooleanValue.TRUE,
                runtime.integer(-42), runtime.floating(-0.0), runtime.string("héllo\u0000")}) {
            StorageResult<byte[]> encoded = PersistentDataCodec.encode(value);
            assertTrue(encoded.isSuccess(), encoded.diagnostics().toString());
            StorageResult<Value> decoded = PersistentDataCodec.decode(encoded.valueOrThrow());
            assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
            assertEquals(value.kind(), decoded.valueOrThrow().kind());
            if (value instanceof IntValue integer) {
                assertEquals(integer.value(), ((IntValue) decoded.valueOrThrow()).value());
            }
            if (value instanceof StringValue string) {
                assertEquals(string.value(), ((StringValue) decoded.valueOrThrow()).value());
            }
        }
    }

    @Test
    void nestedSharedReferencesAndCyclesArePreserved() {
        ValueRuntime runtime = runtime();
        ListValue shared = runtime.list(runtime.integer(1));
        ListValue root = runtime.list(shared, shared);
        DictValue dictionary = runtime.dictionary();
        dictionary.put(runtime.string("root"), root);
        dictionary.put(runtime.string("self"), dictionary);
        root.add(root);

        byte[] bytes = PersistentDataCodec.encode(dictionary).valueOrThrow();
        assertArrayEquals(bytes, PersistentDataCodec.encode(dictionary).valueOrThrow());
        DictValue restored = (DictValue) PersistentDataCodec.decode(bytes).valueOrThrow();
        ListValue restoredRoot = (ListValue) restored.get(runtime.string("root"));
        assertSame(restoredRoot.get(0), restoredRoot.get(1));
        assertSame(restoredRoot, restoredRoot.get(2));
        assertSame(restored, restored.get(runtime.string("self")));
    }

    @Test
    void rangesRoundTripAndUnsupportedIteratorsAreRejected() {
        ValueRuntime runtime = runtime();
        Value range = runtime.range(1, 8, 2);
        StorageResult<Value> decoded = PersistentDataCodec.decode(PersistentDataCodec.encode(range).valueOrThrow());
        assertTrue(decoded.isSuccess(), decoded.diagnostics().toString());
        assertEquals(1, ((dev.powerup.runtime.RangeValue) decoded.valueOrThrow()).start());
        assertEquals(8, ((dev.powerup.runtime.RangeValue) decoded.valueOrThrow()).stop());

        Value iterator = runtime.iterator(runtime.list(runtime.integer(1)));
        StorageResult<byte[]> unsupported = PersistentDataCodec.encode(iterator);
        assertFalse(unsupported.isSuccess());
        assertEquals(StorageErrorCodes.VALUE_UNSUPPORTED, unsupported.diagnostics().get(0).code());
    }

    @Test
    void objectByteCollectionAndCrcLimitsAreEnforced() {
        ValueRuntime runtime = runtime();
        ListValue value = runtime.list(runtime.integer(1), runtime.integer(2));
        PersistentDataProfile oneObject = new PersistentDataProfile(1_000, 1, 10, 100, 1_000, 10, 100);
        assertFalse(PersistentDataCodec.encode(value, oneObject).isSuccess());
        PersistentDataProfile oneItem = new PersistentDataProfile(1_000, 10, 1, 100, 1_000, 10, 100);
        assertFalse(PersistentDataCodec.encode(value, oneItem).isSuccess());
        PersistentDataProfile tiny = new PersistentDataProfile(8, 10, 10, 100, 1_000, 10, 100);
        assertFalse(PersistentDataCodec.encode(value, tiny).isSuccess());

        byte[] bytes = PersistentDataCodec.encode(value).valueOrThrow();
        bytes[bytes.length - 1] ^= 1;
        StorageResult<Value> corrupted = PersistentDataCodec.decode(bytes);
        assertFalse(corrupted.isSuccess());
        assertEquals(StorageErrorCodes.CRC_MISMATCH, corrupted.diagnostics().get(0).code());
    }

    private static ValueRuntime runtime() {
        return new ValueRuntime(new ResourceAccounting(1_000_000, 1_000));
    }
}
