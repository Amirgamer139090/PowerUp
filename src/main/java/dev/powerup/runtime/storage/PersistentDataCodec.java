package dev.powerup.runtime.storage;

import dev.powerup.runtime.BooleanValue;
import dev.powerup.runtime.DictionaryEntry;
import dev.powerup.runtime.FloatValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.RangeValue;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;

public final class PersistentDataCodec {
    private static final int MAGIC = 0x50444731;
    private static final int FOOTER_MAGIC = 0x50444745;
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 16;
    private static final int FOOTER_SIZE = 8;

    private PersistentDataCodec() {
    }

    public static StorageResult<byte[]> encode(Value value) {
        return encode(value, PersistentDataProfile.defaults());
    }

    public static StorageResult<byte[]> encode(Value value, PersistentDataProfile profile) {
        Objects.requireNonNull(profile, "profile");
        try {
            return StorageResult.success(new Encoder(value, profile).encode());
        } catch (DataException exception) {
            return StorageResult.failure(List.of(exception.diagnostic()));
        } catch (RuntimeException exception) {
            return StorageResult.failure(List.of(new StorageDiagnostic(StorageErrorCodes.VALUE_ERROR,
                    "Persistent-data encoding failed: " + exception.getClass().getSimpleName(), -1)));
        }
    }

    public static StorageResult<Value> decode(byte[] bytes) {
        return decode(bytes, PersistentDataProfile.defaults());
    }

    public static StorageResult<Value> decode(byte[] bytes, PersistentDataProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return decode(bytes, new ValueRuntime(new ResourceAccounting(profile.maxMemoryBytes(),
                profile.maxCollectionElements())), profile);
    }

    public static StorageResult<Value> decode(byte[] bytes, ValueRuntime runtime, PersistentDataProfile profile) {
        Objects.requireNonNull(runtime, "runtime");
        Objects.requireNonNull(profile, "profile");
        if (runtime.accounting().limitBytes() > profile.maxMemoryBytes()
                || runtime.accounting().maxCollectionElements() > profile.maxCollectionElements()) {
            return StorageResult.failure(List.of(new StorageDiagnostic(StorageErrorCodes.MEMORY_LIMIT,
                    "Value runtime limits exceed the persistent-data profile", -1)));
        }
        try {
            return StorageResult.success(new Decoder(bytes, runtime, profile).decode());
        } catch (DataException exception) {
            return StorageResult.failure(List.of(exception.diagnostic()));
        } catch (RuntimeException exception) {
            String code = exception instanceof dev.powerup.runtime.MemoryError ? StorageErrorCodes.MEMORY_LIMIT
                    : StorageErrorCodes.VALUE_ERROR;
            return StorageResult.failure(List.of(new StorageDiagnostic(code,
                    "Persistent-data decoding failed: " + exception.getClass().getSimpleName(), -1)));
        }
    }

    private static final class Encoder {
        private final Value root;
        private final PersistentDataProfile profile;
        private final IdentityHashMap<Value, Integer> ids = new IdentityHashMap<>();
        private final ArrayList<Value> objects = new ArrayList<>();
        private final ArrayDeque<Value> pending = new ArrayDeque<>();
        private long work;

        private Encoder(Value root, PersistentDataProfile profile) {
            this.root = Objects.requireNonNull(root, "value");
            this.profile = profile;
        }

        private byte[] encode() throws DataException {
            int rootId = intern(root);
            while (!pending.isEmpty()) {
                Value value = pending.removeFirst();
                work = Math.addExact(work, 1);
                if (work > profile.maxGraphWork()) {
                    throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent-data graph work limit exceeded", -1);
                }
                for (Value child : children(value)) {
                    intern(child);
                    work = Math.addExact(work, 1);
                    if (work > profile.maxGraphWork()) {
                        throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent-data graph work limit exceeded", -1);
                    }
                }
            }
            DataWriter output = new DataWriter(profile.maxBytes());
            output.u32(MAGIC);
            output.u16(VERSION);
            output.u16(0);
            output.u32(objects.size());
            output.u32(rootId);
            for (Value value : objects) {
                output.u32(ids.get(value));
                output.u8(type(value));
                switch (type(value)) {
                    case 0 -> {
                    }
                    case 1 -> output.u8(((BooleanValue) value).value() ? 1 : 0);
                    case 2 -> output.i64(((IntValue) value).value());
                    case 3 -> output.i64(Double.doubleToRawLongBits(((FloatValue) value).value()));
                    case 4 -> {
                        byte[] text = ((StringValue) value).utf8Bytes();
                        if (text.length > profile.maxStringBytes()) {
                            throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent string is too large", -1);
                        }
                        output.u32(text.length);
                        output.bytes(text);
                    }
                    case 5 -> {
                        List<Value> elements = ((ListValue) value).elements();
                        output.u32(elements.size());
                        for (Value element : elements) {
                            output.u32(ids.get(element));
                        }
                    }
                    case 6 -> {
                        List<DictionaryEntry> entries = ((dev.powerup.runtime.DictValue) value).entries();
                        output.u32(entries.size());
                        for (DictionaryEntry entry : entries) {
                            output.u32(ids.get(entry.key()));
                            output.u32(ids.get(entry.value()));
                        }
                    }
                    case 7 -> {
                        RangeValue range = (RangeValue) value;
                        output.i64(range.start());
                        output.i64(range.stop());
                        output.i64(range.step());
                    }
                    default -> throw new DataException(StorageErrorCodes.VALUE_UNSUPPORTED,
                            "Unsupported persistent value", -1);
                }
            }
            output.u32(FOOTER_MAGIC);
            byte[] prefix = output.toByteArray();
            output.u32(crc32(prefix, 0, prefix.length));
            return output.toByteArray();
        }

        private int intern(Value value) throws DataException {
            Objects.requireNonNull(value, "value");
            Integer existing = ids.get(value);
            if (existing != null) {
                return existing;
            }
            type(value);
            if (objects.size() >= profile.maxObjects()) {
                throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent-data object limit exceeded", -1);
            }
            int id = objects.size() + 1;
            ids.put(value, id);
            objects.add(value);
            pending.addLast(value);
            return id;
        }

        private List<Value> children(Value value) throws DataException {
            if (value instanceof ListValue list) {
                if (list.size() > profile.maxCollectionItems()) {
                    throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent list exceeds the collection limit", -1);
                }
                return list.elements();
            }
            if (value instanceof dev.powerup.runtime.DictValue dictionary) {
                if (dictionary.size() > profile.maxCollectionItems()) {
                    throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent dictionary exceeds the collection limit", -1);
                }
                List<Value> result = new ArrayList<>(dictionary.size() * 2);
                for (DictionaryEntry entry : dictionary.entries()) {
                    result.add(entry.key());
                    result.add(entry.value());
                }
                return result;
            }
            type(value);
            return List.of();
        }

        private int type(Value value) throws DataException {
            if (value instanceof NoneValue) {
                return 0;
            }
            if (value instanceof BooleanValue) {
                return 1;
            }
            if (value instanceof IntValue) {
                return 2;
            }
            if (value instanceof FloatValue) {
                return 3;
            }
            if (value instanceof StringValue) {
                return 4;
            }
            if (value instanceof ListValue) {
                return 5;
            }
            if (value instanceof dev.powerup.runtime.DictValue) {
                return 6;
            }
            if (value instanceof RangeValue) {
                return 7;
            }
            throw new DataException(StorageErrorCodes.VALUE_UNSUPPORTED,
                    "Unsupported persistent value type: " + value.getClass().getSimpleName(), -1);
        }
    }

    private static final class Decoder {
        private final byte[] bytes;
        private final ValueRuntime runtime;
        private final PersistentDataProfile profile;
        private final DataReader reader;
        private int objectCount;
        private int rootId;
        private final ArrayList<Record> records = new ArrayList<>();

        private Decoder(byte[] bytes, ValueRuntime runtime, PersistentDataProfile profile) throws DataException {
            this.bytes = Objects.requireNonNull(bytes, "bytes");
            this.runtime = runtime;
            this.profile = profile;
            if (bytes.length < HEADER_SIZE + FOOTER_SIZE || bytes.length > profile.maxBytes()) {
                throw new DataException(StorageErrorCodes.DATA_INVALID, "Invalid persistent-data length", -1);
            }
            int footer = bytes.length - FOOTER_SIZE;
            if (u32(bytes, footer) != FOOTER_MAGIC || crc32(bytes, 0, footer + 4) != u32(bytes, footer + 4)) {
                throw new DataException(StorageErrorCodes.CRC_MISMATCH, "Persistent-data CRC mismatch", footer + 4);
            }
            this.reader = new DataReader(bytes, 0, footer, profile.maxBytes());
        }

        private Value decode() throws DataException {
            if (reader.u32() != MAGIC || reader.u16() != VERSION || reader.u16() != 0) {
                throw new DataException(StorageErrorCodes.DATA_INVALID, "Invalid persistent-data header", 0);
            }
            long count = reader.u32();
            long root = reader.u32();
            if (count <= 0 || count > profile.maxObjects() || root <= 0 || root > count) {
                throw new DataException(StorageErrorCodes.DATA_INVALID, "Invalid persistent-data object table", 8);
            }
            objectCount = (int) count;
            rootId = (int) root;
            records.ensureCapacity(objectCount);
            for (int index = 0; index < objectCount; index++) {
                long id = reader.u32();
                if (id != index + 1L) {
                    throw new DataException(StorageErrorCodes.DATA_INVALID, "Non-dense persistent-data reference ID", reader.position() - 4);
                }
                int type = reader.u8();
                records.add(readRecord(type));
            }
            if (reader.remaining() != 0) {
                throw new DataException(StorageErrorCodes.DATA_INVALID, "Trailing persistent-data records", reader.position());
            }
            for (Record record : records) {
                record.validateReferences(objectCount);
            }
            Value[] values = new Value[objectCount + 1];
            for (int index = 0; index < objectCount; index++) {
                values[index + 1] = allocate(records.get(index));
            }
            for (int index = 0; index < objectCount; index++) {
                Record record = records.get(index);
                if (record.type == 5) {
                    ListValue list = (ListValue) values[index + 1];
                    for (int reference : record.references) {
                        list.add(values[reference]);
                    }
                } else if (record.type == 6) {
                    dev.powerup.runtime.DictValue dictionary = (dev.powerup.runtime.DictValue) values[index + 1];
                    for (int entry = 0; entry < record.references.size(); entry += 2) {
                        dictionary.put(values[record.references.get(entry)], values[record.references.get(entry + 1)]);
                    }
                }
            }
            return values[rootId];
        }

        private Record readRecord(int type) throws DataException {
            return switch (type) {
                case 0 -> new Record(type, List.of(), List.of());
                case 1 -> {
                    int value = reader.u8();
                    if (value > 1) {
                        throw new DataException(StorageErrorCodes.DATA_INVALID, "Invalid persistent boolean", reader.position() - 1);
                    }
                    yield new Record(type, List.of(value == 1), List.of());
                }
                case 2, 3 -> new Record(type, List.of(reader.i64()), List.of());
                case 4 -> {
                    long length = reader.u32();
                    if (length > profile.maxStringBytes() || length > reader.remaining()) {
                        throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Invalid persistent string length", reader.position() - 4);
                    }
                    byte[] text = reader.bytes((int) length);
                    strictUtf8(text);
                    yield new Record(type, List.of(text), List.of());
                }
                case 5 -> {
                    long count = reader.u32();
                    if (count > profile.maxCollectionItems() || count > reader.remaining() / 4) {
                        throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Invalid persistent list length", reader.position() - 4);
                    }
                    List<Integer> references = new ArrayList<>((int) count);
                    for (int index = 0; index < count; index++) {
                        references.add((int) reader.u32());
                    }
                    yield new Record(type, List.of(), references);
                }
                case 6 -> {
                    long count = reader.u32();
                    if (count > profile.maxCollectionItems() || count > reader.remaining() / 8) {
                        throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Invalid persistent dictionary length", reader.position() - 4);
                    }
                    List<Integer> references = new ArrayList<>((int) count * 2);
                    for (int index = 0; index < count; index++) {
                        references.add((int) reader.u32());
                        references.add((int) reader.u32());
                    }
                    yield new Record(type, List.of(), references);
                }
                case 7 -> new Record(type, List.of(reader.i64(), reader.i64(), reader.i64()), List.of());
                default -> throw new DataException(StorageErrorCodes.DATA_INVALID, "Unknown persistent-value type", reader.position() - 1);
            };
        }

        private Value allocate(Record record) throws DataException {
            try {
                return switch (record.type) {
                    case 0 -> NoneValue.INSTANCE;
                    case 1 -> BooleanValue.of((Boolean) record.scalar.get(0));
                    case 2 -> runtime.integer((Long) record.scalar.get(0));
                    case 3 -> runtime.floating(Double.longBitsToDouble((Long) record.scalar.get(0)));
                    case 4 -> runtime.string(new String((byte[]) record.scalar.get(0), StandardCharsets.UTF_8));
                    case 5 -> runtime.list();
                    case 6 -> runtime.dictionary();
                    case 7 -> {
                        long start = (Long) record.scalar.get(0);
                        long stop = (Long) record.scalar.get(1);
                        long step = (Long) record.scalar.get(2);
                        yield runtime.range(start, stop, step);
                    }
                    default -> throw new DataException(StorageErrorCodes.DATA_INVALID, "Invalid persistent value", -1);
                };
            } catch (DataException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                String code = exception instanceof dev.powerup.runtime.MemoryError ? StorageErrorCodes.MEMORY_LIMIT
                        : StorageErrorCodes.VALUE_ERROR;
                throw new DataException(code, "Cannot restore persistent value: " + exception.getMessage(), -1);
            }
        }
    }

    private static final class Record {
        private final int type;
        private final List<Object> scalar;
        private final List<Integer> references;

        private Record(int type, List<?> scalar, List<Integer> references) {
            this.type = type;
            this.scalar = List.copyOf(scalar);
            this.references = List.copyOf(references);
        }

        private void validateReferences(int objectCount) throws DataException {
            for (int reference : references) {
                if (reference <= 0 || reference > objectCount) {
                    throw new DataException(StorageErrorCodes.DATA_INVALID, "Invalid persistent-data reference", -1);
                }
            }
        }
    }

    private static final class DataWriter {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private final long maximum;

        private DataWriter(long maximum) {
            this.maximum = maximum;
        }

        private void require(long amount) throws DataException {
            if (amount < 0 || output.size() > maximum - amount) {
                throw new DataException(StorageErrorCodes.LIMIT_EXCEEDED, "Persistent-data byte limit exceeded", -1);
            }
        }

        private void u8(int value) throws DataException {
            require(1);
            output.write(value & 0xFF);
        }

        private void u16(int value) throws DataException {
            u8(value >>> 8);
            u8(value);
        }

        private void u32(long value) throws DataException {
            u8((int) (value >>> 24));
            u8((int) (value >>> 16));
            u8((int) (value >>> 8));
            u8((int) value);
        }

        private void i64(long value) throws DataException {
            for (int shift = 56; shift >= 0; shift -= 8) {
                u8((int) (value >>> shift));
            }
        }

        private void bytes(byte[] value) throws DataException {
            require(value.length);
            output.writeBytes(value);
        }

        private byte[] toByteArray() {
            return output.toByteArray();
        }
    }

    private static final class DataReader {
        private final byte[] bytes;
        private final int end;
        private final long maximum;
        private int position;

        private DataReader(byte[] bytes, int offset, int end, long maximum) {
            this.bytes = bytes;
            this.position = offset;
            this.end = end;
            this.maximum = maximum;
        }

        private int position() {
            return position;
        }

        private int remaining() {
            return end - position;
        }

        private void require(int amount) throws DataException {
            if (amount < 0 || amount > remaining() || position > maximum - amount) {
                throw new DataException(StorageErrorCodes.DATA_INVALID, "Truncated persistent-data record", position);
            }
        }

        private int u8() throws DataException {
            require(1);
            return bytes[position++] & 0xFF;
        }

        private int u16() throws DataException {
            require(2);
            int value = (bytes[position] & 0xFF) << 8 | bytes[position + 1] & 0xFF;
            position += 2;
            return value;
        }

        private long u32() throws DataException {
            require(4);
            long value = (long) (bytes[position] & 0xFF) << 24 | (long) (bytes[position + 1] & 0xFF) << 16
                    | (long) (bytes[position + 2] & 0xFF) << 8 | (long) (bytes[position + 3] & 0xFF);
            position += 4;
            return value;
        }

        private long i64() throws DataException {
            require(8);
            long value = 0;
            for (int index = 0; index < 8; index++) {
                value = value << 8 | bytes[position + index] & 0xFFL;
            }
            position += 8;
            return value;
        }

        private byte[] bytes(int length) throws DataException {
            require(length);
            byte[] result = new byte[length];
            System.arraycopy(bytes, position, result, 0, length);
            position += length;
            return result;
        }
    }

    private static final class DataException extends Exception {
        private final String code;
        private final long offset;

        private DataException(String code, String message, long offset) {
            super(message);
            this.code = code;
            this.offset = offset;
        }

        private StorageDiagnostic diagnostic() {
            return new StorageDiagnostic(code, getMessage(), offset);
        }
    }

    private static void strictUtf8(byte[] bytes) throws DataException {
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            if (!java.util.Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8))) {
                throw new DataException(StorageErrorCodes.UTF8_INVALID, "Non-canonical persistent UTF-8", -1);
            }
        } catch (CharacterCodingException exception) {
            throw new DataException(StorageErrorCodes.UTF8_INVALID, "Invalid persistent UTF-8", -1);
        }
    }

    private static long u32(byte[] bytes, int offset) {
        return (long) (bytes[offset] & 0xFF) << 24 | (long) (bytes[offset + 1] & 0xFF) << 16
                | (long) (bytes[offset + 2] & 0xFF) << 8 | (long) (bytes[offset + 3] & 0xFF);
    }

    private static long crc32(byte[] bytes, int offset, int length) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }
}
