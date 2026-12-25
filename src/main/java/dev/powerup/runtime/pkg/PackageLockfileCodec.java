package dev.powerup.runtime.pkg;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PackageLockfileCodec {
    private static final Set<String> ROOT_FIELDS = Set.of("format", "source", "runtime", "packages");
    private static final Set<String> RUNTIME_FIELDS = Set.of("apiMajor", "apiMinor", "minimum", "maximum");
    private static final Set<String> ENTRY_FIELDS = Set.of("id", "version", "hash", "source", "format", "runtime",
            "dependencies", "exports");
    private static final Set<String> DEPENDENCY_FIELDS = Set.of("id", "version");

    private PackageLockfileCodec() {
    }

    public static byte[] encode(PackageLockfile lockfile) {
        return encode(lockfile, PackageLimits.defaults());
    }

    public static byte[] encode(PackageLockfile lockfile, PackageLimits limits) {
        try {
            lockfile.validateGraph();
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("format", (long) lockfile.formatVersion());
            root.put("source", lockfile.source());
            root.put("runtime", runtime(lockfile.runtime()));
            List<Object> packages = new ArrayList<>();
            for (PackageLockfile.Entry entry : lockfile.packages()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", entry.id().value());
                item.put("version", entry.version().toString());
                item.put("hash", entry.archiveHash());
                item.put("source", entry.source());
                item.put("format", (long) entry.packageFormatVersion());
                item.put("runtime", runtime(entry.runtime()));
                List<Object> dependencies = new ArrayList<>();
                for (PackageLockfile.Dependency dependency : entry.dependencies()) {
                    Map<String, Object> value = new LinkedHashMap<>();
                    value.put("id", dependency.id().value());
                    value.put("version", dependency.version().toString());
                    dependencies.add(value);
                }
                item.put("dependencies", dependencies);
                item.put("exports", new ArrayList<>(entry.exports()));
                packages.add(item);
            }
            root.put("packages", packages);
            byte[] encoded = PackageJson.stringify(root).getBytes(StandardCharsets.UTF_8);
            if (encoded.length > limits.maxLockfileBytes()) {
                throw new PackageException("PACKAGE_LOCK_TOO_LARGE", "Package lockfile exceeds its size limit");
            }
            return encoded;
        } catch (PackageException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new PackageException("PACKAGE_LOCK_INVALID", "Package lockfile cannot be encoded");
        }
    }

    public static PackageLockfile decode(byte[] encoded) {
        return decode(encoded, PackageLimits.defaults());
    }

    public static PackageLockfile decode(byte[] encoded, PackageLimits limits) {
        if (encoded == null || encoded.length == 0 || encoded.length > limits.maxLockfileBytes()) {
            throw new PackageException("PACKAGE_LOCK_INVALID", "Package lockfile size is invalid");
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            Map<String, Object> root = PackageJson.object(PackageJson.parse(text));
            requireFields(root, ROOT_FIELDS);
            if (PackageJson.integer(root.get("format")) != PackageLockfile.FORMAT_VERSION) {
                throw new IllegalArgumentException("Unsupported lockfile format");
            }
            RuntimeCompatibility runtime = runtime(root.get("runtime"));
            List<Object> packageValues = PackageJson.array(root.get("packages"));
            if (packageValues.size() > limits.maxPackages()) {
                throw new IllegalArgumentException("Too many locked packages");
            }
            List<PackageLockfile.Entry> packages = new ArrayList<>();
            for (Object value : packageValues) {
                packages.add(entry(value));
            }
            PackageLockfile result = new PackageLockfile(PackageLockfile.FORMAT_VERSION,
                    PackageJson.string(root.get("source")), runtime, packages);
            result.validateGraph();
            return result;
        } catch (CharacterCodingException | RuntimeException error) {
            if (error instanceof PackageException packageError) {
                throw packageError;
            }
            throw new PackageException("PACKAGE_LOCK_INVALID", "Package lockfile is malformed or inconsistent");
        }
    }

    private static PackageLockfile.Entry entry(Object value) {
        Map<String, Object> item = PackageJson.object(value);
        requireFields(item, ENTRY_FIELDS);
        long format = PackageJson.integer(item.get("format"));
        if (format != PackageManifest.FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported locked package format");
        }
        List<Object> dependencyValues = PackageJson.array(item.get("dependencies"));
        List<PackageLockfile.Dependency> dependencies = new ArrayList<>();
        for (Object dependencyValue : dependencyValues) {
            Map<String, Object> dependency = PackageJson.object(dependencyValue);
            requireFields(dependency, DEPENDENCY_FIELDS);
            dependencies.add(new PackageLockfile.Dependency(PackageId.of(PackageJson.string(dependency.get("id"))),
                    SemanticVersion.parse(PackageJson.string(dependency.get("version")))));
        }
        List<Object> exportValues = PackageJson.array(item.get("exports"));
        List<String> exports = new ArrayList<>();
        for (Object export : exportValues) {
            exports.add(PackageJson.string(export));
        }
        return new PackageLockfile.Entry(PackageId.of(PackageJson.string(item.get("id"))),
                SemanticVersion.parse(PackageJson.string(item.get("version"))),
                PackageJson.string(item.get("hash")), PackageJson.string(item.get("source")),
                PackageManifest.FORMAT_VERSION, runtime(item.get("runtime")), dependencies, exports);
    }

    private static Map<String, Object> runtime(RuntimeCompatibility runtime) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("apiMajor", (long) runtime.apiMajor());
        result.put("apiMinor", (long) runtime.apiMinor());
        result.put("minimum", runtime.minimum().toString());
        result.put("maximum", runtime.maximum().toString());
        return result;
    }

    private static RuntimeCompatibility runtime(Object value) {
        Map<String, Object> runtime = PackageJson.object(value);
        requireFields(runtime, RUNTIME_FIELDS);
        long major = PackageJson.integer(runtime.get("apiMajor"));
        long minor = PackageJson.integer(runtime.get("apiMinor"));
        if (major < 0 || minor < 0 || major > Integer.MAX_VALUE || minor > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid runtime API version");
        }
        return new RuntimeCompatibility((int) major, (int) minor,
                SemanticVersion.parse(PackageJson.string(runtime.get("minimum"))),
                SemanticVersion.parse(PackageJson.string(runtime.get("maximum"))));
    }

    private static void requireFields(Map<String, Object> value, Set<String> expected) {
        if (!value.keySet().equals(expected)) {
            throw new IllegalArgumentException("Lockfile has missing or unknown fields");
        }
    }
}
