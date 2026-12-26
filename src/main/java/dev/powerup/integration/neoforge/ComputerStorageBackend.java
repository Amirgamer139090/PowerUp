package dev.powerup.integration.neoforge;

import dev.powerup.hardware.firmware.FirmwareStorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.storage.StorageQuota;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.CRC32;

public final class ComputerStorageBackend implements FirmwareStorageBackend {
    private static final int RECORD_OVERHEAD = 32;
    private static final int SERIAL_MAGIC = 0x50434453;
    private static final int SERIAL_VERSION = 1;
    private static final int SERIAL_FOOTER_BYTES = 4;

    private final StorageProfile profile;
    private final Map<StorageIdentifier, Record> records = new TreeMap<>(
            Comparator.comparing(StorageIdentifier::value));

    public ComputerStorageBackend(StorageProfile profile) {
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    @Override
    public synchronized byte[] read(StorageIdentifier id) {
        Record record = requireRecord(id);
        if (record.payload().length > profile.maxReadBytes() || record.payload().length > profile.maxRecordBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Record exceeds the read budget", id);
        }
        return record.payload().clone();
    }

    @Override
    public synchronized void write(StorageIdentifier id, byte[] payload) {
        put(id, payload, false, 0);
    }

    @Override
    public synchronized void atomicReplace(StorageIdentifier id, byte[] payload, long expectedGeneration) {
        if (expectedGeneration < 0) {
            throw new StorageException("INVALID_ID", "Expected generation must be non-negative", id);
        }
        put(id, payload, true, expectedGeneration);
    }

    @Override
    public synchronized boolean delete(StorageIdentifier id) {
        Objects.requireNonNull(id, "id");
        return records.remove(id) != null;
    }

    @Override
    public synchronized boolean exists(StorageIdentifier id) {
        Objects.requireNonNull(id, "id");
        return records.containsKey(id);
    }

    @Override
    public synchronized StorageMetadata metadata(StorageIdentifier id) {
        Record record = requireRecord(id);
        return new StorageMetadata(id, record.payload().length, record.payload().length + RECORD_OVERHEAD,
                record.crc32(), record.generation());
    }

    @Override
    public synchronized StorageQuota quota() {
        long used = 0;
        int count = 0;
        for (Record record : records.values()) {
            try {
                used = Math.addExact(used, record.payload().length + RECORD_OVERHEAD);
            } catch (ArithmeticException error) {
                throw new StorageException("OVERFLOW", "Storage quota arithmetic overflow");
            }
            count++;
            if (count > profile.maxRecords()) {
                throw new StorageException("LIMIT_EXCEEDED", "Too many storage records");
            }
        }
        if (used > profile.quotaBytes()) {
            throw new StorageException("QUOTA_EXCEEDED", "Stored records exceed the storage quota");
        }
        return new StorageQuota(used, profile.quotaBytes(), count, profile.maxRecords());
    }

    @Override
    public synchronized List<StorageMetadata> list(String namespace, String prefix, StorageIdentifier after, int limit) {
        if (!namespace.equals("program") && !namespace.equals("data") && !namespace.equals("checkpoint")) {
            throw new StorageException("INVALID_ID", "Invalid storage namespace");
        }
        validatePrefix(prefix);
        if (limit <= 0 || limit > profile.maxListRecords()) {
            throw new StorageException("LIMIT_EXCEEDED", "Invalid storage listing limit");
        }
        if (after != null && !after.namespace().equals(namespace)) {
            throw new StorageException("INVALID_ID", "Pagination identifier has another namespace");
        }
        List<StorageMetadata> result = new ArrayList<>();
        for (Map.Entry<StorageIdentifier, Record> entry : records.entrySet()) {
            StorageIdentifier id = entry.getKey();
            boolean prefixMatches = prefix.isEmpty() || id.path().equals(prefix) || id.path().startsWith(prefix + "/");
            if (!id.namespace().equals(namespace) || !prefixMatches
                    || after != null && id.value().compareTo(after.value()) <= 0) {
                continue;
            }
            Record record = entry.getValue();
            result.add(new StorageMetadata(id, record.payload().length, record.payload().length + RECORD_OVERHEAD,
                    record.crc32(), record.generation()));
            if (result.size() == limit) {
                break;
            }
        }
        return List.copyOf(result);
    }

    @Override
    public synchronized void recover() {
        quota();
    }

    public synchronized byte[] serialize() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(SERIAL_MAGIC);
            output.writeShort(SERIAL_VERSION);
            output.writeInt(records.size());
            for (Map.Entry<StorageIdentifier, Record> entry : records.entrySet()) {
                StorageIdentifier id = entry.getKey();
                Record record = entry.getValue();
                writeString(output, id.namespace(), 64);
                writeString(output, id.path(), 200);
                output.writeLong(record.generation());
                output.writeInt(record.payload().length);
                output.writeInt((int) record.crc32());
                output.write(record.payload());
                if (bytes.size() > maximumSerializedBytes() - SERIAL_FOOTER_BYTES) {
                    throw new StorageException("LIMIT_EXCEEDED", "Serialized storage exceeds its byte limit");
                }
            }
            output.flush();
            byte[] payload = bytes.toByteArray();
            if (payload.length > maximumSerializedBytes() - SERIAL_FOOTER_BYTES) {
                throw new StorageException("LIMIT_EXCEEDED", "Serialized storage exceeds its byte limit");
            }
            byte[] result = new byte[payload.length + SERIAL_FOOTER_BYTES];
            System.arraycopy(payload, 0, result, 0, payload.length);
            putInt(result, payload.length, (int) crc(result, 0, payload.length));
            return result;
        } catch (IOException error) {
            throw new StorageException("IO_ERROR", "Cannot serialize computer storage");
        }
    }

    public static ComputerStorageBackend deserialize(byte[] data, StorageProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (data == null || data.length < SERIAL_FOOTER_BYTES || data.length > maximumSerializedBytes(profile)) {
            throw new StorageException("CORRUPT_RECORD", "Invalid serialized computer storage");
        }
        int expected = readInt(data, data.length - SERIAL_FOOTER_BYTES);
        if (expected != (int) crc(data, 0, data.length - SERIAL_FOOTER_BYTES)) {
            throw new StorageException("CORRUPT_RECORD", "Computer storage CRC mismatch");
        }
        ComputerStorageBackend backend = new ComputerStorageBackend(profile);
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(data, 0,
                    data.length - SERIAL_FOOTER_BYTES));
            if (input.readInt() != SERIAL_MAGIC || input.readUnsignedShort() != SERIAL_VERSION) {
                throw new StorageException("CORRUPT_RECORD", "Unsupported computer storage version");
            }
            int count = input.readInt();
            if (count < 0 || count > profile.maxRecords()) {
                throw new StorageException("CORRUPT_RECORD", "Invalid computer storage record count");
            }
            for (int index = 0; index < count; index++) {
                String namespace = readString(input, 64);
                String path = readString(input, 200);
                StorageIdentifier id;
                try {
                    id = StorageIdentifier.of(namespace, path);
                } catch (IllegalArgumentException error) {
                    throw new StorageException("CORRUPT_RECORD", "Invalid serialized storage identifier");
                }
                long generation = input.readLong();
                int payloadLength = input.readInt();
                long expectedPayloadCrc = Integer.toUnsignedLong(input.readInt());
                if (generation <= 0 || payloadLength < 0 || payloadLength > profile.maxRecordBytes()
                        || payloadLength > input.available() || backend.records.containsKey(id)) {
                    throw new StorageException("CORRUPT_RECORD", "Invalid serialized storage record");
                }
                byte[] payload = input.readNBytes(payloadLength);
                if (payload.length != payloadLength || crc(payload, 0, payload.length) != expectedPayloadCrc) {
                    throw new StorageException("CORRUPT_RECORD", "Serialized storage payload CRC mismatch");
                }
                backend.records.put(id, new Record(payload, generation, expectedPayloadCrc));
            }
            if (input.available() != 0) {
                throw new StorageException("CORRUPT_RECORD", "Trailing computer storage data");
            }
            backend.quota();
            return backend;
        } catch (StorageException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new StorageException("CORRUPT_RECORD", "Cannot deserialize computer storage");
        }
    }

    private void put(StorageIdentifier id, byte[] payload, boolean replace, long expectedGeneration) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(payload, "payload");
        if (payload.length > profile.maxRecordBytes() || payload.length > profile.maxWriteBytes()
                || (long) payload.length + RECORD_OVERHEAD > profile.maxWriteBytes()) {
            throw new StorageException("LIMIT_EXCEEDED", "Storage write exceeds the configured limit", id);
        }
        Record current = records.get(id);
        if (replace) {
            if (current == null) {
                throw new StorageException("NOT_FOUND", "Storage record does not exist", id);
            }
            if (current.generation() != expectedGeneration) {
                throw new StorageException("CONFLICT", "Storage generation does not match", id);
            }
        } else if (current != null) {
            throw new StorageException("ALREADY_EXISTS", "Storage record already exists", id);
        }
        final long generation;
        try {
            generation = current == null ? 1 : Math.addExact(current.generation(), 1);
        } catch (ArithmeticException error) {
            throw new StorageException("OVERFLOW", "Storage generation overflow", id);
        }
        if (generation <= 0) {
            throw new StorageException("OVERFLOW", "Storage generation overflow", id);
        }
        long oldSize = current == null ? 0 : current.payload().length + RECORD_OVERHEAD;
        final long projected;
        try {
            projected = Math.addExact(Math.subtractExact(quota().usedBytes(), oldSize),
                    payload.length + RECORD_OVERHEAD);
        } catch (ArithmeticException error) {
            throw new StorageException("OVERFLOW", "Storage quota arithmetic overflow", id);
        }
        if (projected > profile.quotaBytes()) {
            throw new StorageException("QUOTA_EXCEEDED", "Storage quota exceeded", id);
        }
        records.put(id, new Record(payload.clone(), generation, crc32(payload)));
    }

    private Record requireRecord(StorageIdentifier id) {
        Objects.requireNonNull(id, "id");
        Record record = records.get(id);
        if (record == null) {
            throw new StorageException("NOT_FOUND", "Storage record does not exist", id);
        }
        return record;
    }

    private long maximumSerializedBytes() {
        return maximumSerializedBytes(profile);
    }

    private static long maximumSerializedBytes(StorageProfile profile) {
        return Math.min(Integer.MAX_VALUE, profile.quotaBytes() + (long) profile.maxRecords() * 512 + 1_024);
    }

    private static void validatePrefix(String prefix) {
        if (prefix == null || prefix.length() > 200 || prefix.startsWith("/") || prefix.endsWith("/")
                || prefix.contains("..") || prefix.contains("\\")) {
            throw new StorageException("INVALID_ID", "Invalid storage listing prefix");
        }
        if (!prefix.isEmpty()) {
            for (String segment : prefix.split("/", -1)) {
                if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                    throw new StorageException("INVALID_ID", "Invalid storage listing prefix");
                }
            }
        }
    }

    private static void writeString(DataOutputStream output, String value, int maximum) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > maximum || encoded.length > 0xFFFF) {
            throw new IOException("Storage identifier is too long");
        }
        output.writeShort(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input, int maximum) throws IOException {
        int length = input.readUnsignedShort();
        if (length > maximum || length > input.available()) {
            throw new IOException("Invalid storage identifier length");
        }
        byte[] encoded = input.readNBytes(length);
        try {
            String value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(encoded)).toString();
            if (!java.util.Arrays.equals(encoded, value.getBytes(StandardCharsets.UTF_8))) {
                throw new IOException("Non-canonical storage identifier");
            }
            return value;
        } catch (CharacterCodingException error) {
            throw new IOException("Invalid storage identifier", error);
        }
    }

    private static long crc32(byte[] bytes) {
        return crc(bytes, 0, bytes.length);
    }

    private static long crc(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return crc.getValue();
    }

    private static void putInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    private static int readInt(byte[] source, int offset) {
        return (source[offset] & 0xFF) << 24 | (source[offset + 1] & 0xFF) << 16
                | (source[offset + 2] & 0xFF) << 8 | source[offset + 3] & 0xFF;
    }

    private record Record(byte[] payload, long generation, long crc32) {
        private Record {
            payload = payload.clone();
        }

        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }
}
