package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.storage.StorageException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

public final class OsBuiltinPackageProvider {
    public static final String BUILTIN_PREFIX = "builtin:";
    public static final String POWERUP_BASIC = BUILTIN_PREFIX + "powerup-basic";
    private static final String POWERUP_BASIC_RESOURCE = "/data/powerup/os/powerup-basic.pkg";
    private static final String POWERUP_BASIC_SHA256 = "54dfdcdaa2b725132b4a16150235f40cc0e8e70ea0b4823d2abd514aa92e71cc";
    private static final Map<String, BuiltinResource> RESOURCES = Map.of(POWERUP_BASIC,
            new BuiltinResource("powerup-basic", POWERUP_BASIC_RESOURCE, POWERUP_BASIC_SHA256));

    private final Function<String, InputStream> resourceLoader;

    public OsBuiltinPackageProvider() {
        this(path -> OsBuiltinPackageProvider.class.getResourceAsStream(path));
    }

    OsBuiltinPackageProvider(Function<String, InputStream> resourceLoader) {
        this.resourceLoader = Objects.requireNonNull(resourceLoader, "resourceLoader");
    }

    public OsPackage load(String identifier) {
        if (identifier == null) {
            throw failure("OS_BUILTIN_NOT_FOUND", "Unknown built-in OS package");
        }
        BuiltinResource resource = RESOURCES.get(identifier);
        if (resource == null) {
            throw failure("OS_BUILTIN_NOT_FOUND", "Unknown built-in OS package");
        }
        byte[] content = read(resource);
        if (!resource.sha256().equals(OsPackageCodec.hash(content))) {
            throw failure("OS_BUILTIN_CORRUPT", "Built-in OS package integrity check failed");
        }
        final OsPackage pkg;
        try {
            pkg = OsPackageCodec.decode(content);
        } catch (RuntimeException error) {
            throw failure("OS_BUILTIN_INVALID", "Built-in OS package decoding failed");
        }
        if (!resource.osId().equals(pkg.manifest().osId())) {
            throw failure("OS_BUILTIN_INVALID", "Built-in OS package identity mismatch");
        }
        return pkg;
    }

    public static boolean isBuiltinReference(String value) {
        return value != null && value.startsWith(BUILTIN_PREFIX);
    }

    public static Set<String> identifiers() {
        return Set.copyOf(RESOURCES.keySet());
    }

    private byte[] read(BuiltinResource resource) {
        try (InputStream input = resourceLoader.apply(resource.resourcePath())) {
            if (input == null) {
                throw failure("OS_BUILTIN_UNAVAILABLE", "Built-in OS package resource is unavailable");
            }
            byte[] content = input.readNBytes(OsPackageCodec.MAX_CONTENT_BYTES + 1);
            if (content.length > OsPackageCodec.MAX_CONTENT_BYTES) {
                throw failure("OS_BUILTIN_TOO_LARGE", "Built-in OS package exceeds its size limit");
            }
            return content;
        } catch (StorageException error) {
            throw error;
        } catch (IOException | RuntimeException error) {
            throw failure("OS_BUILTIN_UNAVAILABLE", "Built-in OS package resource could not be read");
        }
    }

    private static StorageException failure(String code, String message) {
        return new StorageException(code, message);
    }

    private record BuiltinResource(String osId, String resourcePath, String sha256) {
    }
}
