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

public final class PackageManifestCodec {
    private static final Set<String> FIELDS = Set.of("format", "id", "name", "version", "description", "maintainer",
            "entry", "runtime", "dependencies", "exports", "files");
    private static final Set<String> RUNTIME_FIELDS = Set.of("apiMajor", "apiMinor", "minimum", "maximum");
    private static final Set<String> DEPENDENCY_FIELDS = Set.of("id", "constraint");

    private PackageManifestCodec() {
    }

    public static byte[] encode(PackageManifest manifest) {
        return encode(manifest, PackageLimits.defaults());
    }

    public static byte[] encode(PackageManifest manifest, PackageLimits limits) {
        try {
            validateTextLimits(manifest, limits);
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("format", (long) manifest.formatVersion());
            root.put("id", manifest.id().value());
            root.put("name", manifest.name());
            root.put("version", manifest.version().toString());
            root.put("description", manifest.description());
            root.put("maintainer", manifest.maintainer());
            root.put("entry", manifest.entryModule());
            Map<String, Object> runtime = new LinkedHashMap<>();
            runtime.put("apiMajor", (long) manifest.runtime().apiMajor());
            runtime.put("apiMinor", (long) manifest.runtime().apiMinor());
            runtime.put("minimum", manifest.runtime().minimum().toString());
            runtime.put("maximum", manifest.runtime().maximum().toString());
            root.put("runtime", runtime);
            List<Object> dependencies = new ArrayList<>();
            for (PackageDependency dependency : manifest.dependencies()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", dependency.id().value());
                item.put("constraint", dependency.constraint().toString());
                dependencies.add(item);
            }
            root.put("dependencies", dependencies);
            root.put("exports", new ArrayList<>(manifest.exports()));
            root.put("files", new LinkedHashMap<>(manifest.integrity()));
            byte[] encoded = PackageJson.stringify(root).getBytes(StandardCharsets.UTF_8);
            if (encoded.length > limits.maxManifestBytes()) {
                throw new PackageException("PACKAGE_MANIFEST_TOO_LARGE", "Package manifest exceeds its size limit");
            }
            return encoded;
        } catch (PackageException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new PackageException("PACKAGE_INVALID_MANIFEST", "Package manifest cannot be encoded");
        }
    }

    public static PackageManifest decode(byte[] encoded) {
        return decode(encoded, PackageLimits.defaults());
    }

    public static PackageManifest decode(byte[] encoded, PackageLimits limits) {
        if (encoded == null || encoded.length == 0 || encoded.length > limits.maxManifestBytes()) {
            throw new PackageException("PACKAGE_MANIFEST_INVALID", "Package manifest size is invalid");
        }
        try {
            String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encoded)).toString();
            Map<String, Object> root = PackageJson.object(PackageJson.parse(text));
            requireFields(root, FIELDS);
            if (PackageJson.integer(root.get("format")) != PackageManifest.FORMAT_VERSION) {
                throw new IllegalArgumentException("Unsupported package format");
            }
            RuntimeCompatibility runtime = decodeRuntime(root.get("runtime"));
            List<Object> dependencyValues = PackageJson.array(root.get("dependencies"));
            if (dependencyValues.size() > limits.maxDependencies()) {
                throw new IllegalArgumentException("Too many package dependencies");
            }
            List<PackageDependency> dependencies = new ArrayList<>();
            for (Object value : dependencyValues) {
                Map<String, Object> dependency = PackageJson.object(value);
                requireFields(dependency, DEPENDENCY_FIELDS);
                dependencies.add(new PackageDependency(PackageId.of(PackageJson.string(dependency.get("id"))),
                        VersionConstraint.parse(PackageJson.string(dependency.get("constraint")))));
            }
            List<Object> exportValues = PackageJson.array(root.get("exports"));
            if (exportValues.size() > limits.maxExports()) {
                throw new IllegalArgumentException("Too many package exports");
            }
            List<String> exports = new ArrayList<>();
            for (Object value : exportValues) {
                exports.add(PackageJson.string(value));
            }
            Map<String, Object> files = PackageJson.object(root.get("files"));
            if (files.size() > limits.maxFiles()) {
                throw new IllegalArgumentException("Too many package integrity entries");
            }
            Map<String, String> hashes = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : files.entrySet()) {
                hashes.put(entry.getKey(), PackageJson.string(entry.getValue()));
            }
            PackageManifest result = new PackageManifest(PackageId.of(PackageJson.string(root.get("id"))),
                    PackageJson.string(root.get("name")), SemanticVersion.parse(PackageJson.string(root.get("version"))),
                    PackageJson.string(root.get("description")), PackageJson.string(root.get("maintainer")),
                    PackageJson.string(root.get("entry")), PackageManifest.FORMAT_VERSION, runtime, dependencies,
                    exports, hashes);
            validateTextLimits(result, limits);
            return result;
        } catch (CharacterCodingException | RuntimeException error) {
            if (error instanceof PackageException packageError) {
                throw packageError;
            }
            throw new PackageException("PACKAGE_INVALID_MANIFEST", "Package manifest is malformed or inconsistent");
        }
    }

    private static void validateTextLimits(PackageManifest manifest, PackageLimits limits) {
        if (textBytes(manifest.name()) > limits.maxTextBytes()
                || textBytes(manifest.description()) > limits.maxTextBytes()
                || textBytes(manifest.maintainer()) > limits.maxTextBytes()
                || textBytes(manifest.entryModule()) > limits.maxTextBytes()
                || textBytes(manifest.id().value()) > limits.maxTextBytes()
                || textBytes(manifest.version().toString()) > limits.maxTextBytes()) {
            throw new PackageException("PACKAGE_MANIFEST_TOO_LARGE", "Package manifest text exceeds its limit");
        }
    }

    private static int textBytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static RuntimeCompatibility decodeRuntime(Object value) {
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
            throw new IllegalArgumentException("Package manifest has missing or unknown fields");
        }
    }
}
