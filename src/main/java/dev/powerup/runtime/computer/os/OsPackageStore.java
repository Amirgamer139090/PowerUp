package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.VirtualPath;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class OsPackageStore {
    public static final String DIRECTORY = "/system/os";
    public static final String ACTIVE_PATH = DIRECTORY + "/active.bin";
    private static final int SLOT_MAGIC = 0x504f534c;
    private static final int ACTIVE_MAGIC = 0x504f5341;
    private static final int RECORD_VERSION = 1;
    private static final int MAX_HASH_CHARS = 64;

    private final ComputerFileSystem files;

    public OsPackageStore(ComputerFileSystem files) {
        this.files = Objects.requireNonNull(files, "files");
    }

    public ActiveDescriptor readActive() {
        final byte[] encoded;
        try {
            encoded = files.read(ACTIVE_PATH);
        } catch (StorageException error) {
            if (error.code().equals("NOT_FOUND")) {
                return ActiveDescriptor.missing();
            }
            throw error;
        }
        try {
            return decodeActive(encoded);
        } catch (RuntimeException error) {
            throw failure("OS_STATE_CORRUPT", "OS active metadata is corrupt");
        }
    }

    public OsPackage readActivePackage() {
        ActiveDescriptor active = readActive();
        if (!active.present() || !active.active()) {
            throw failure("OS_NOT_FOUND", "No operating system is installed");
        }
        SlotRecord slot = readSlot(active.slot());
        if (slot.sequence() != active.sequence() || !slot.hash().equals(active.hash())) {
            throw failure("OS_STATE_CORRUPT", "OS active metadata does not match its package slot");
        }
        return slot.pkg();
    }

    public void writeSlot(int slot, OsPackage pkg, long sequence) {
        if (slot < 0 || slot > 1 || sequence <= 0) {
            throw new IllegalArgumentException("Invalid OS package slot");
        }
        Objects.requireNonNull(pkg, "pkg");
        ensureDirectory();
        String path = slotPath(slot);
        files.writeRevised(path, encodeSlot(slot, sequence, pkg), revision(path));
    }

    public void writeActive(ActiveDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        if (!descriptor.present()) {
            throw new IllegalArgumentException("Cannot write a missing active descriptor");
        }
        ensureDirectory();
        files.writeRevised(ACTIVE_PATH, encodeActive(descriptor), revision(ACTIVE_PATH));
    }

    public long nextSequence() {
        long maximum = 0;
        Inspection inspection = inspect();
        if (inspection.active() != null && inspection.active().present() && inspection.active().active()) {
            maximum = inspection.active().sequence();
        }
        for (SlotInfo slot : inspection.slots()) {
            if (slot.present() && slot.sequence() != null) {
                maximum = Math.max(maximum, slot.sequence());
            }
        }
        if (maximum == Long.MAX_VALUE) {
            throw failure("OVERFLOW", "OS package sequence is exhausted");
        }
        return maximum + 1;
    }

    public Inspection inspect() {
        ActiveDescriptor active = null;
        String activeError = null;
        try {
            active = readActive();
        } catch (StorageException error) {
            activeError = safeCode(error.code());
        } catch (RuntimeException error) {
            activeError = "OS_STATE_CORRUPT";
        }
        List<SlotInfo> slots = new ArrayList<>(2);
        slots.add(inspectSlot(0));
        slots.add(inspectSlot(1));
        return new Inspection(active, activeError, slots);
    }

    public static String slotPath(int slot) {
        if (slot < 0 || slot > 1) {
            throw new IllegalArgumentException("Invalid OS package slot");
        }
        return DIRECTORY + "/slot" + slot + ".bin";
    }

    public static VirtualPath validatePackagePath(String path) {
        VirtualPath virtual = VirtualPath.parse(path);
        if (virtual.parent() == null || !DIRECTORY.equals(virtual.parent().value()) || !virtual.name().endsWith(".pkg")) {
            throw new IllegalArgumentException("OS packages must be direct /system/os/*.pkg files");
        }
        return virtual;
    }

    private SlotInfo inspectSlot(int slot) {
        try {
            SlotRecord record = readSlot(slot);
            return new SlotInfo(slot, true, true, record.sequence(), record.hash(), record.pkg(), null);
        } catch (StorageException error) {
            boolean present = !error.code().equals("NOT_FOUND");
            return new SlotInfo(slot, present, false, null, null, null, safeCode(error.code()));
        } catch (RuntimeException error) {
            return new SlotInfo(slot, true, false, null, null, null, "OS_PACKAGE_CORRUPT");
        }
    }

    private SlotRecord readSlot(int slot) {
        final byte[] encoded;
        try {
            encoded = files.read(slotPath(slot));
        } catch (StorageException error) {
            throw error;
        }
        try {
            return decodeSlot(slot, encoded);
        } catch (RuntimeException error) {
            throw failure("OS_PACKAGE_CORRUPT", "OS package slot is corrupt");
        }
    }

    private void ensureDirectory() {
        try {
            files.createDirectory(DIRECTORY);
        } catch (StorageException error) {
            if (!error.code().equals("ALREADY_EXISTS") || !files.stat(DIRECTORY).directory()) {
                throw error;
            }
        }
    }

    private long revision(String path) {
        try {
            return files.stat(path).generation();
        } catch (StorageException error) {
            if (error.code().equals("NOT_FOUND")) {
                return -1;
            }
            throw error;
        }
    }

    private static byte[] encodeSlot(int slot, long sequence, OsPackage pkg) {
        try {
            byte[] content = pkg.content();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(SLOT_MAGIC);
            output.writeInt(RECORD_VERSION);
            output.writeByte(slot);
            output.writeLong(sequence);
            output.writeInt(content.length);
            output.write(content);
            writeString(output, pkg.hash(), MAX_HASH_CHARS);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode OS package slot", error);
        }
    }

    private static SlotRecord decodeSlot(int expectedSlot, byte[] encoded) {
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(encoded));
            if (input.readInt() != SLOT_MAGIC || input.readInt() != RECORD_VERSION) {
                throw new IllegalArgumentException("Unsupported OS slot format");
            }
            int slot = input.readUnsignedByte();
            long sequence = input.readLong();
            int contentLength = input.readInt();
            if (slot != expectedSlot || sequence <= 0 || contentLength <= 0
                    || contentLength > OsPackageCodec.MAX_CONTENT_BYTES || contentLength > input.available()) {
                throw new IllegalArgumentException("Invalid OS slot header");
            }
            byte[] content = input.readNBytes(contentLength);
            String hash = readString(input, MAX_HASH_CHARS);
            if (content.length != contentLength || input.available() != 0 || !hash.equals(OsPackageCodec.hash(content))) {
                throw new IllegalArgumentException("OS slot integrity check failed");
            }
            return new SlotRecord(slot, sequence, OsPackageCodec.decode(content), hash);
        } catch (IOException | RuntimeException error) {
            throw new IllegalArgumentException("Invalid OS package slot", error);
        }
    }

    private static byte[] encodeActive(ActiveDescriptor descriptor) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(ACTIVE_MAGIC);
            output.writeInt(RECORD_VERSION);
            output.writeBoolean(descriptor.active());
            output.writeByte(descriptor.slot() < 0 ? 255 : descriptor.slot());
            output.writeLong(descriptor.sequence());
            writeString(output, descriptor.hash(), MAX_HASH_CHARS);
            output.flush();
            return bytes.toByteArray();
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot encode OS active metadata", error);
        }
    }

    private static ActiveDescriptor decodeActive(byte[] encoded) {
        try {
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(encoded));
            if (input.readInt() != ACTIVE_MAGIC || input.readInt() != RECORD_VERSION) {
                throw new IllegalArgumentException("Unsupported OS active metadata format");
            }
            boolean active = input.readBoolean();
            int encodedSlot = input.readUnsignedByte();
            int slot = encodedSlot == 255 ? -1 : encodedSlot;
            long sequence = input.readLong();
            String hash = readString(input, MAX_HASH_CHARS);
            if (input.available() != 0 || slot < -1 || slot > 1 || sequence < 0) {
                throw new IllegalArgumentException("Invalid OS active metadata");
            }
            if (active && (slot < 0 || sequence <= 0 || !validHash(hash))
                    || !active && slot >= 0 && (sequence < 0 || !validHash(hash) && !hash.isEmpty())
                    || !active && slot < 0 && (sequence != 0 || !hash.isEmpty())) {
                throw new IllegalArgumentException("Invalid OS active metadata values");
            }
            return new ActiveDescriptor(true, active, slot, sequence, hash);
        } catch (IOException | RuntimeException error) {
            throw new IllegalArgumentException("Invalid OS active metadata", error);
        }
    }

    private static void writeString(DataOutputStream output, String value, int maximumChars) throws IOException {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        if (encoded.length > maximumChars) {
            throw new IllegalArgumentException("OS record text is too long");
        }
        output.writeInt(encoded.length);
        output.write(encoded);
    }

    private static String readString(DataInputStream input, int maximumChars) throws IOException {
        int length = input.readInt();
        if (length < 0 || length > maximumChars || length > input.available()) {
            throw new IOException("Invalid OS record text length");
        }
        return new String(input.readNBytes(length), StandardCharsets.UTF_8);
    }

    private static boolean validHash(String hash) {
        if (hash.length() != MAX_HASH_CHARS) {
            return false;
        }
        for (int index = 0; index < hash.length(); index++) {
            char character = hash.charAt(index);
            if (!(character >= '0' && character <= '9') && !(character >= 'a' && character <= 'f')) {
                return false;
            }
        }
        return true;
    }

    private static String safeCode(String code) {
        if (code == null || code.isBlank() || code.length() > 64) {
            return "OS_STATE_CORRUPT";
        }
        for (int index = 0; index < code.length(); index++) {
            char character = code.charAt(index);
            if (!Character.isLetterOrDigit(character) && character != '_' && character != '-') {
                return "OS_STATE_CORRUPT";
            }
        }
        return code;
    }

    private static StorageException failure(String code, String message) {
        return new StorageException(code, message);
    }

    public record ActiveDescriptor(boolean present, boolean active, int slot, long sequence, String hash) {
        public ActiveDescriptor {
            Objects.requireNonNull(hash, "hash");
            if (!present && (active || slot != -1 || sequence != 0 || !hash.isEmpty())
                    || present && active && (slot < 0 || slot > 1 || sequence <= 0 || !validHash(hash))
                    || present && !active && (slot < -1 || slot > 1 || sequence < 0)
                    || present && !active && slot >= 0 && (!validHash(hash) && !hash.isEmpty())
                    || present && !active && slot < 0 && (sequence != 0 || !hash.isEmpty())) {
                throw new IllegalArgumentException("Invalid OS active descriptor");
            }
        }

        public static ActiveDescriptor missing() {
            return new ActiveDescriptor(false, false, -1, 0, "");
        }

        public static ActiveDescriptor active(int slot, long sequence, String hash) {
            return new ActiveDescriptor(true, true, slot, sequence, hash);
        }

        public static ActiveDescriptor inactive(ActiveDescriptor current) {
            Objects.requireNonNull(current, "current");
            return new ActiveDescriptor(true, false, current.slot(), current.sequence(), current.hash());
        }
    }

    public record SlotInfo(int slot, boolean present, boolean valid, Long sequence, String hash, OsPackage pkg,
                           String error) {
    }

    public record Inspection(ActiveDescriptor active, String activeError, List<SlotInfo> slots) {
        public Inspection {
            slots = List.copyOf(Objects.requireNonNull(slots, "slots"));
        }
    }

    private record SlotRecord(int slot, long sequence, OsPackage pkg, String hash) {
    }
}
