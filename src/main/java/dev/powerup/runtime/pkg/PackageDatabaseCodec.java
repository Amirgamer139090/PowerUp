package dev.powerup.runtime.pkg;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public final class PackageDatabaseCodec {
    private static final int MAGIC = 0x50555044;
    private static final int VERSION = 1;
    private static final int HASH_BYTES = 32;

    private PackageDatabaseCodec() {
    }

    public static byte[] encode(PackageDatabase database) {
        return encode(database, PackageLimits.defaults());
    }

    public static byte[] encode(PackageDatabase database, PackageLimits limits) {
        try {
            database.lockfile().validateGraph();
            byte[] lockfile = PackageLockfileCodec.encode(database.lockfile(), limits);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeShort(0);
            output.writeInt(lockfile.length);
            output.writeInt(database.archives().size());
            output.write(lockfile);
            for (PackageArchive archive : database.archives()) {
                byte[] content = PackageArchiveCodec.encode(archive, limits);
                output.writeInt(content.length);
                output.write(content);
            }
            output.flush();
            byte[] withoutFooter = bytes.toByteArray();
            if (withoutFooter.length + HASH_BYTES > limits.maxInstalledBytes()) {
                throw new PackageException("PACKAGE_STORAGE_LIMIT", "Installed package database exceeds its storage limit");
            }
            bytes.write(PackageArchiveCodec.sha256(withoutFooter));
            return bytes.toByteArray();
        } catch (PackageException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new PackageException("PACKAGE_DATABASE_INVALID", "Package database cannot be encoded");
        }
    }

    public static PackageDatabase decode(byte[] encoded) {
        return decode(encoded, PackageLimits.defaults());
    }

    public static PackageDatabase decode(byte[] encoded, PackageLimits limits) {
        if (encoded == null || encoded.length < 20 || encoded.length > limits.maxInstalledBytes()) {
            throw new PackageException("PACKAGE_DATABASE_INVALID", "Package database size is invalid");
        }
        try {
            Cursor cursor = new Cursor(encoded);
            if (cursor.integer() != MAGIC || cursor.unsignedShort() != VERSION || cursor.unsignedShort() != 0) {
                throw new IllegalArgumentException("Unsupported package database header");
            }
            long lockfileLength = cursor.unsignedInteger();
            long archiveCount = cursor.unsignedInteger();
            if (lockfileLength == 0 || lockfileLength > limits.maxLockfileBytes() || archiveCount > limits.maxPackages()
                    || lockfileLength > cursor.remaining() - HASH_BYTES) {
                throw new IllegalArgumentException("Invalid package database lengths");
            }
            PackageLockfile lockfile = PackageLockfileCodec.decode(cursor.bytes((int) lockfileLength), limits);
            List<PackageArchive> archives = new ArrayList<>();
            for (long index = 0; index < archiveCount; index++) {
                long length = cursor.unsignedInteger();
                if (length == 0 || length > limits.maxArchiveBytes() || length > cursor.remaining() - HASH_BYTES) {
                    throw new IllegalArgumentException("Invalid archived package length");
                }
                archives.add(PackageArchiveCodec.decode(cursor.bytes((int) length), limits));
            }
            if (cursor.remaining() != HASH_BYTES) {
                throw new IllegalArgumentException("Trailing package database data");
            }
            byte[] footer = cursor.bytes(HASH_BYTES);
            byte[] withoutFooter = new byte[encoded.length - HASH_BYTES];
            System.arraycopy(encoded, 0, withoutFooter, 0, withoutFooter.length);
            if (!MessageDigest.isEqual(footer, PackageArchiveCodec.sha256(withoutFooter))) {
                throw new IllegalArgumentException("Package database hash mismatch");
            }
            return new PackageDatabase(lockfile, archives);
        } catch (PackageException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new PackageException("PACKAGE_DATABASE_INVALID", "Package database is malformed or corrupt");
        }
    }

    private static final class Cursor {
        private final byte[] bytes;
        private int position;

        private Cursor(byte[] bytes) {
            this.bytes = bytes;
        }

        private int integer() {
            require(4);
            return (bytes[position++] & 0xFF) << 24 | (bytes[position++] & 0xFF) << 16
                    | (bytes[position++] & 0xFF) << 8 | bytes[position++] & 0xFF;
        }

        private long unsignedInteger() {
            return integer() & 0xFFFFFFFFL;
        }

        private int unsignedShort() {
            require(2);
            return (bytes[position++] & 0xFF) << 8 | bytes[position++] & 0xFF;
        }

        private byte[] bytes(int length) {
            require(length);
            byte[] result = new byte[length];
            System.arraycopy(bytes, position, result, 0, length);
            position += length;
            return result;
        }

        private int remaining() {
            return bytes.length - position;
        }

        private void require(int length) {
            if (length < 0 || length > remaining()) {
                throw new IllegalArgumentException("Truncated package database");
            }
        }
    }
}
