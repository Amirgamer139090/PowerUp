package dev.powerup.runtime.computer.kernel;

import java.io.ByteArrayOutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.CRC32;

/**
 * Strict, versioned, deterministic codec for OS-4 kernel persistence records.
 *
 * <p>Format (version 1, all integers big-endian unless noted):
 * <pre>
 *   magic "KPR1" | version u8 | flags u8 (must be 0) | recordCount u16 | generation u64
 *   records... (kernel identity record first when present, then process records)
 *   sha256: 32 bytes over every preceding byte
 *   crc32: 4 bytes little-endian over every preceding byte (including sha256)
 * </pre>
 *
 * <p>Record types: 1 = kernel identity, 2 = process metadata. Strings are u16
 * length-prefixed strict UTF-8; UUIDs are 16 raw bytes. Decoding rejects
 * unsupported versions, invalid flags, truncation, trailing data, invalid UTF-8,
 * unknown record/state tags, duplicate process ids, hash/CRC mismatches, and
 * records larger than {@link #MAX_RECORD_BYTES}. A corrupt record is never
 * decoded into an empty valid state. Only stable metadata is persisted — never
 * live frames, stacks, closures, VM objects, scheduler instances, or Java
 * references.
 */
public final class KernelRecordCodec {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_RECORD_BYTES = 65_536;
    public static final int MAX_PROCESS_RECORDS = 64;
    public static final int MAX_DIAGNOSTICS_PER_RECORD = 16;
    public static final int MAX_TEXT_BYTES = 1024;
    private static final byte[] MAGIC = {'K', 'P', 'R', '1'};
    private static final int SHA256_BYTES = 32;
    private static final int CRC_BYTES = 4;
    private static final int TYPE_KERNEL_IDENTITY = 1;
    private static final int TYPE_PROCESS = 2;

    private KernelRecordCodec() {
    }

    /** Stable kernel identity metadata persisted across restarts. */
    public record KernelIdentity(String kernelId, String version, String contentHash,
                                 int abiVersion, String entryPoint) {
        public KernelIdentity {
            if (kernelId.isEmpty() || kernelId.length() > 128 || version.isEmpty() || version.length() > 64
                    || contentHash.length() != 64 || abiVersion <= 0 || entryPoint.isEmpty()
                    || entryPoint.length() > 128) {
                throw new IllegalArgumentException("Invalid kernel identity metadata");
            }
        }
    }

    /** Immutable persistent kernel state snapshot. */
    public record KernelPersistentState(long generation, Optional<KernelIdentity> kernel,
                                        List<ProcessRecord> processes) {
        public KernelPersistentState {
            if (generation < 0) {
                throw new IllegalArgumentException("Generation must be non-negative");
            }
            processes = List.copyOf(processes);
            if (processes.size() > MAX_PROCESS_RECORDS) {
                throw new IllegalArgumentException("Too many process records");
            }
            java.util.Set<Long> ids = new java.util.HashSet<>();
            for (ProcessRecord process : processes) {
                if (!ids.add(process.processId().value())) {
                    throw new IllegalArgumentException("Duplicate process id in kernel state");
                }
            }
        }
    }

    public static byte[] encode(KernelPersistentState state) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(MAGIC);
        out.write(FORMAT_VERSION);
        out.write(0);
        writeU16(out, state.processes().size() + (state.kernel().isPresent() ? 1 : 0));
        writeU64(out, state.generation());
        if (state.kernel().isPresent()) {
            KernelIdentity kernel = state.kernel().orElseThrow();
            out.write(TYPE_KERNEL_IDENTITY);
            writeString(out, kernel.kernelId());
            writeString(out, kernel.version());
            writeString(out, kernel.contentHash());
            writeU16(out, kernel.abiVersion());
            writeString(out, kernel.entryPoint());
        }
        for (ProcessRecord process : state.processes()) {
            writeProcess(out, process);
        }
        byte[] body = out.toByteArray();
        byte[] hash = sha256(body);
        out.writeBytes(hash);
        CRC32 crc = new CRC32();
        crc.update(body);
        crc.update(hash);
        writeU32LE(out, crc.getValue());
        byte[] encoded = out.toByteArray();
        if (encoded.length > MAX_RECORD_BYTES) {
            throw new IllegalArgumentException("Encoded kernel record exceeds maximum size");
        }
        return encoded;
    }

    public static KernelPersistentState decode(byte[] record) {
        if (record == null || record.length > MAX_RECORD_BYTES || record.length < 4 + 2 + 2 + 8 + SHA256_BYTES + CRC_BYTES) {
            throw new IllegalArgumentException("Kernel record is null, oversized, or truncated");
        }
        int bodyLength = record.length - SHA256_BYTES - CRC_BYTES;
        byte[] body = new byte[bodyLength];
        System.arraycopy(record, 0, body, 0, bodyLength);
        byte[] expectedHash = new byte[SHA256_BYTES];
        System.arraycopy(record, bodyLength, expectedHash, 0, SHA256_BYTES);
        if (!MessageDigest.isEqual(expectedHash, sha256(body))) {
            throw new IllegalArgumentException("Kernel record SHA-256 mismatch");
        }
        long expectedCrc = readU32LE(record, record.length - CRC_BYTES);
        CRC32 crc = new CRC32();
        crc.update(record, 0, record.length - CRC_BYTES);
        if (crc.getValue() != expectedCrc) {
            throw new IllegalArgumentException("Kernel record CRC mismatch");
        }
        Cursor cursor = new Cursor(body);
        expectMagic(cursor);
        int version = cursor.u8();
        if (version != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported kernel record version: " + version);
        }
        if (cursor.u8() != 0) {
            throw new IllegalArgumentException("Invalid kernel record flags");
        }
        int recordCount = cursor.u16();
        if (recordCount > MAX_PROCESS_RECORDS + 1) {
            throw new IllegalArgumentException("Too many kernel records");
        }
        long generation = cursor.u64();
        Optional<KernelIdentity> kernel = Optional.empty();
        List<ProcessRecord> processes = new ArrayList<>();
        java.util.Set<Long> seenProcessIds = new java.util.HashSet<>();
        for (int i = 0; i < recordCount; i++) {
            int type = cursor.u8();
            if (type == TYPE_KERNEL_IDENTITY) {
                if (kernel.isPresent() || i != 0) {
                    throw new IllegalArgumentException("Duplicate or misplaced kernel identity record");
                }
                kernel = Optional.of(new KernelIdentity(cursor.string(), cursor.string(),
                        cursor.string(), cursor.u16(), cursor.string()));
            } else if (type == TYPE_PROCESS) {
                ProcessRecord process = readProcess(cursor);
                if (!seenProcessIds.add(process.processId().value())) {
                    throw new IllegalArgumentException("Duplicate process id in kernel record");
                }
                processes.add(process);
            } else {
                throw new IllegalArgumentException("Unknown kernel record type: " + type);
            }
        }
        cursor.expectEnd();
        return new KernelPersistentState(generation, kernel, processes);
    }

    private static void writeProcess(ByteArrayOutputStream out, ProcessRecord process) {
        out.write(TYPE_PROCESS);
        writeU64(out, process.processId().value());
        writeString(out, process.programRef());
        writeString(out, process.entryPoint());
        writeUuid(out, process.computerId());
        writeUuid(out, process.ownerId());
        out.write(stateTag(process.state()));
        writeU64(out, process.schedulerTaskId());
        writeU16(out, process.diagnostics().size());
        for (String diagnostic : process.diagnostics()) {
            writeString(out, diagnostic);
        }
    }

    private static ProcessRecord readProcess(Cursor cursor) {
        long processId = cursor.u64();
        String programRef = cursor.string();
        String entryPoint = cursor.string();
        UUID computerId = cursor.uuid();
        UUID ownerId = cursor.uuid();
        ProcessState state = stateFromTag(cursor.u8());
        long schedulerTaskId = cursor.u64();
        int diagnosticCount = cursor.u16();
        if (diagnosticCount > MAX_DIAGNOSTICS_PER_RECORD) {
            throw new IllegalArgumentException("Too many process diagnostics");
        }
        List<String> diagnostics = new ArrayList<>();
        for (int i = 0; i < diagnosticCount; i++) {
            diagnostics.add(cursor.string());
        }
        return new ProcessRecord(ProcessId.of(processId), programRef, entryPoint, computerId, ownerId,
                state, schedulerTaskId, diagnostics);
    }

    private static int stateTag(ProcessState state) {
        return switch (state) {
            case CREATED -> 1;
            case STARTING -> 2;
            case RUNNABLE -> 3;
            case SUSPENDED -> 4;
            case TERMINATING -> 5;
            case TERMINATED -> 6;
            case FAILED -> 7;
        };
    }

    private static ProcessState stateFromTag(int tag) {
        return switch (tag) {
            case 1 -> ProcessState.CREATED;
            case 2 -> ProcessState.STARTING;
            case 3 -> ProcessState.RUNNABLE;
            case 4 -> ProcessState.SUSPENDED;
            case 5 -> ProcessState.TERMINATING;
            case 6 -> ProcessState.TERMINATED;
            case 7 -> ProcessState.FAILED;
            default -> throw new IllegalArgumentException("Unknown process state tag: " + tag);
        };
    }

    private static void expectMagic(Cursor cursor) {
        for (byte expected : MAGIC) {
            if (cursor.u8() != (expected & 0xFF)) {
                throw new IllegalArgumentException("Invalid kernel record magic");
            }
        }
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = strictUtf8(value);
        if (bytes.length > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("Kernel record string too long");
        }
        writeU16(out, bytes.length);
        out.writeBytes(bytes);
    }

    private static byte[] strictUtf8(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) {
                    throw new IllegalArgumentException("Kernel record string has an unpaired surrogate");
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException("Kernel record string has an unpaired surrogate");
            }
        }
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void writeUuid(ByteArrayOutputStream out, UUID uuid) {
        writeU64(out, uuid.getMostSignificantBits());
        writeU64(out, uuid.getLeastSignificantBits());
    }

    private static void writeU16(ByteArrayOutputStream out, int value) {
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeU64(ByteArrayOutputStream out, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (value >>> shift) & 0xFF);
        }
    }

    private static void writeU32LE(ByteArrayOutputStream out, long value) {
        out.write((int) value & 0xFF);
        out.write((int) (value >>> 8) & 0xFF);
        out.write((int) (value >>> 16) & 0xFF);
        out.write((int) (value >>> 24) & 0xFF);
    }

    private static long readU32LE(byte[] data, int offset) {
        return ((long) data[offset] & 0xFF)
                | (((long) data[offset + 1] & 0xFF) << 8)
                | (((long) data[offset + 2] & 0xFF) << 16)
                | (((long) data[offset + 3] & 0xFF) << 24);
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    /** Bounds-checked cursor over the record body. */
    private static final class Cursor {
        private final byte[] data;
        private int offset;

        Cursor(byte[] data) {
            this.data = data;
        }

        int u8() {
            require(1);
            return data[offset++] & 0xFF;
        }

        int u16() {
            require(2);
            int value = ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
            offset += 2;
            return value;
        }

        long u64() {
            require(8);
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (data[offset + i] & 0xFF);
            }
            offset += 8;
            return value;
        }

        String string() {
            int length = u16();
            require(length);
            try {
                String value = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(data, offset, length)).toString();
                offset += length;
                return value;
            } catch (CharacterCodingException error) {
                throw new IllegalArgumentException("Kernel record contains invalid UTF-8", error);
            }
        }

        UUID uuid() {
            long most = u64();
            long least = u64();
            return new UUID(most, least);
        }

        void expectEnd() {
            if (offset != data.length) {
                throw new IllegalArgumentException("Kernel record has trailing data");
            }
        }

        private void require(int bytes) {
            if (offset + bytes > data.length) {
                throw new IllegalArgumentException("Kernel record is truncated");
            }
        }
    }
}
