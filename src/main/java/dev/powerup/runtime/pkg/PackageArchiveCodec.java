package dev.powerup.runtime.pkg;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

public final class PackageArchiveCodec {
    private static final int MAGIC = 0x5055504B;
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 16;
    private static final int HASH_BYTES = 32;

    private PackageArchiveCodec() {
    }

    public static byte[] encode(PackageArchive archive) {
        return encode(archive, PackageLimits.defaults());
    }

    public static byte[] encode(PackageArchive archive, PackageLimits limits) {
        if (archive == null || limits == null) {
            throw new IllegalArgumentException("Archive and limits are required");
        }
        try {
            byte[] manifest = PackageManifestCodec.encode(archive.manifest(), limits);
            if (archive.entries().size() > limits.maxFiles()) {
                throw new PackageException("PACKAGE_TOO_MANY_FILES", "Package archive exceeds its file limit");
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeInt(MAGIC);
            output.writeShort(VERSION);
            output.writeShort(0);
            output.writeInt(manifest.length);
            output.writeInt(archive.entries().size());
            output.write(manifest);
            long staging = manifest.length;
            for (PackageArchive.Entry entry : archive.entries()) {
                byte[] path = entry.path().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                byte[] content = entry.content();
                if (content.length > limits.maxFileBytes() || path.length > 512) {
                    throw new PackageException("PACKAGE_FILE_TOO_LARGE", "Package archive entry exceeds its limit");
                }
                staging = Math.addExact(staging, (long) path.length + content.length + 8 + HASH_BYTES);
                if (staging > limits.maxStagingBytes()) {
                    throw new PackageException("PACKAGE_STAGING_LIMIT", "Package staging budget exceeded");
                }
                output.writeInt(path.length);
                output.writeInt(content.length);
                output.write(path);
                output.write(content);
                output.write(sha256(content));
            }
            output.flush();
            byte[] withoutFooter = bytes.toByteArray();
            if (withoutFooter.length + HASH_BYTES > limits.maxArchiveBytes()) {
                throw new PackageException("PACKAGE_ARCHIVE_TOO_LARGE", "Package archive exceeds its size limit");
            }
            bytes.write(sha256(withoutFooter));
            return bytes.toByteArray();
        } catch (PackageException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw new PackageException("PACKAGE_ARCHIVE_INVALID", "Package archive cannot be encoded");
        }
    }

    public static PackageArchive decode(byte[] encoded) {
        return decode(encoded, PackageLimits.defaults());
    }

    public static PackageArchive decode(byte[] encoded, PackageLimits limits) {
        if (encoded == null || encoded.length < HEADER_SIZE + HASH_BYTES || encoded.length > limits.maxArchiveBytes()) {
            throw new PackageException("PACKAGE_ARCHIVE_INVALID", "Package archive size is invalid");
        }
        try {
            Cursor cursor = new Cursor(encoded);
            if (cursor.integer() != MAGIC || cursor.unsignedShort() != VERSION || cursor.unsignedShort() != 0) {
                throw new IllegalArgumentException("Unsupported package archive header");
            }
            long manifestLength = cursor.unsignedInteger();
            long entryCount = cursor.unsignedInteger();
            if (manifestLength == 0 || manifestLength > limits.maxManifestBytes() || entryCount > limits.maxFiles()
                    || manifestLength > cursor.remaining() - HASH_BYTES) {
                throw new IllegalArgumentException("Invalid package archive header lengths");
            }
            byte[] manifestBytes = cursor.bytes((int) manifestLength);
            PackageManifest manifest = PackageManifestCodec.decode(manifestBytes, limits);
            List<PackageArchive.Entry> entries = new ArrayList<>();
            long staging = manifestLength;
            for (long index = 0; index < entryCount; index++) {
                long pathLength = cursor.unsignedInteger();
                long contentLength = cursor.unsignedInteger();
                if (pathLength == 0 || pathLength > 512 || contentLength > limits.maxFileBytes()
                        || pathLength + contentLength + HASH_BYTES > cursor.remaining() - HASH_BYTES) {
                    throw new IllegalArgumentException("Invalid package archive entry lengths");
                }
                staging = Math.addExact(staging, pathLength + contentLength + 8 + HASH_BYTES);
                if (staging > limits.maxStagingBytes()) {
                    throw new PackageException("PACKAGE_STAGING_LIMIT", "Package staging budget exceeded");
                }
                byte[] pathBytes = cursor.bytes((int) pathLength);
                byte[] content = cursor.bytes((int) contentLength);
                byte[] expectedHash = cursor.bytes(HASH_BYTES);
                String path = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(pathBytes)).toString();
                PackageArchive.validateEntryPath(path);
                if (!MessageDigest.isEqual(expectedHash, sha256(content))) {
                    throw new IllegalArgumentException("Package entry hash mismatch");
                }
                entries.add(new PackageArchive.Entry(path, content));
            }
            java.util.Map<String, String> actualHashes = new java.util.HashMap<>();
            for (PackageArchive.Entry entry : entries) {
                actualHashes.put(entry.path(), PackageArchive.sha256Hex(entry.content()));
            }
            if (!manifest.integrity().equals(actualHashes)) {
                throw new IllegalArgumentException("Package manifest integrity metadata is incomplete");
            }
            if (cursor.remaining() != HASH_BYTES) {
                throw new IllegalArgumentException("Trailing package archive data");
            }
            byte[] expectedFooter = cursor.bytes(HASH_BYTES);
            byte[] withoutFooter = new byte[encoded.length - HASH_BYTES];
            System.arraycopy(encoded, 0, withoutFooter, 0, withoutFooter.length);
            if (!MessageDigest.isEqual(expectedFooter, sha256(withoutFooter))) {
                throw new IllegalArgumentException("Package archive hash mismatch");
            }
            return new PackageArchive(manifest, entries);
        } catch (PackageException error) {
            throw error;
        } catch (RuntimeException | java.io.IOException error) {
            throw new PackageException("PACKAGE_ARCHIVE_INVALID", "Package archive is malformed or corrupt");
        }
    }

    public static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    private static final class Cursor {
        private final byte[] bytes;
        private int position;

        private Cursor(byte[] bytes) {
            this.bytes = bytes;
        }

        private int shortValue() {
            require(2);
            return (bytes[position++] & 0xFF) << 8 | bytes[position++] & 0xFF;
        }

        private int unsignedShort() {
            return shortValue();
        }

        private int integer() {
            require(4);
            return (bytes[position++] & 0xFF) << 24 | (bytes[position++] & 0xFF) << 16
                    | (bytes[position++] & 0xFF) << 8 | bytes[position++] & 0xFF;
        }

        private long unsignedInteger() {
            return integer() & 0xFFFFFFFFL;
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
                throw new IllegalArgumentException("Truncated package archive");
            }
        }
    }
}
