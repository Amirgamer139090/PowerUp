package dev.powerup.standalone;

import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.pkg.RuntimeCompatibility;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.FileStorageBackend;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.vm.VmOutput;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class HostServices implements AutoCloseable {
    private static final int MAX_INPUT_LINE_BYTES = 4096;
    private static final int MAX_ENVIRONMENT_ENTRIES = 256;
    private static final int MAX_ENVIRONMENT_TEXT_BYTES = 4096;
    private final InputStream input;
    private final PrintStream output;
    private final PrintStream error;
    private final StorageBackend storage;
    private final RuntimeLimits limits;
    private final Map<String, String> environment;
    private final Path moduleRoot;
    private final boolean hostFilesystem;
    private final boolean closeStorage;
    private ComputerFileSystem files;
    private PackageManager packages;
    private boolean closed;

    public HostServices(InputStream input, PrintStream output, PrintStream error, StorageBackend storage,
                        RuntimeLimits limits, Map<String, String> environment, Path moduleRoot,
                        boolean hostFilesystem, boolean closeStorage) {
        this.input = input;
        this.output = output;
        this.error = error;
        this.storage = Objects.requireNonNull(storage, "storage");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.environment = immutableEnvironment(environment);
        this.moduleRoot = moduleRoot == null ? null : validateExistingDirectory(moduleRoot, "module root");
        this.hostFilesystem = hostFilesystem;
        this.closeStorage = closeStorage;
        if (hostFilesystem && moduleRoot != null && !this.moduleRoot.equals(moduleRoot.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("Invalid module root");
        }
    }

    public static HostServices inMemory() {
        return inMemory(RuntimeLimits.defaults());
    }

    public static HostServices inMemory(RuntimeLimits limits) {
        return inMemory(limits, null);
    }

    public static HostServices inMemory(RuntimeLimits limits, Path moduleRoot) {
        Objects.requireNonNull(limits, "limits");
        return new HostServices(System.in, System.out, System.err, new InMemoryStorageBackend(limits.toStorageProfile()),
                limits, Map.of(), moduleRoot, false, true);
    }

    public static HostServices stdio() {
        return inMemory();
    }

    public static HostServices stdio(RuntimeLimits limits) {
        return inMemory(limits);
    }

    public static HostServices of(InputStream input, PrintStream output, PrintStream error,
                                  StorageBackend storage, RuntimeLimits limits) {
        return new HostServices(input, output, error, storage, limits, Map.of(), null, false, false);
    }

    public static HostServices fileBacked(Path root, RuntimeLimits limits) {
        return fileBacked(root, null, limits, System.in, System.out, System.err);
    }

    public static HostServices fileBacked(Path root, Path moduleRoot, RuntimeLimits limits,
                                          InputStream input, PrintStream output, PrintStream error) {
        return fileBacked(root, moduleRoot, limits, input, output, error, Map.of());
    }

    public static HostServices fileBacked(Path root, Path moduleRoot, RuntimeLimits limits,
                                          InputStream input, PrintStream output, PrintStream error,
                                          Map<String, String> environment) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(limits, "limits");
        Path normalized = root.toAbsolutePath().normalize();
        try {
            Files.createDirectories(normalized);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Cannot create host storage root", exception);
        }
        Path real = validateExistingDirectory(normalized, "host storage root");
        if (!real.equals(normalized)) {
            throw new IllegalArgumentException("Host storage root must not contain symbolic links");
        }
        FileStorageBackend backend = new FileStorageBackend(real, limits.toStorageProfile());
        return new HostServices(input, output, error, backend, limits, environment, moduleRoot, true, false);
    }

    public StorageBackend storage() {
        ensureOpen();
        return storage;
    }

    public synchronized ComputerFileSystem files() {
        ensureOpen();
        if (files == null) {
            files = new ComputerFileSystem(storage, limits.toStorageProfile(),
                    new ProgramRepository(storage, PbcVerificationProfile.defaults()));
        }
        return files;
    }

    public synchronized PackageManager packages() {
        ensureOpen();
        if (packages == null) {
            packages = new PackageManager(files(), limits.toPackageLimits(), RuntimeCompatibility.current(), java.util.List.of());
        }
        return packages;
    }

    public VmOutput output() {
        return line -> writeOutput(line, true);
    }

    public VmOutput errorOutput() {
        return line -> writeError(line, true);
    }

    public boolean writeOutput(String text, boolean newline) {
        ensureOpen();
        if (output == null || text == null) {
            return false;
        }
        output.print(text);
        if (newline) {
            output.print('\n');
        }
        output.flush();
        return !output.checkError();
    }

    public boolean writeError(String text, boolean newline) {
        ensureOpen();
        if (error == null || text == null) {
            return false;
        }
        error.print(text);
        if (newline) {
            error.print('\n');
        }
        error.flush();
        return !error.checkError();
    }

    public String readLine() throws IOException {
        ensureOpen();
        if (input == null) {
            return null;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean readAny = false;
        while (bytes.size() <= MAX_INPUT_LINE_BYTES) {
            if (input.available() == 0) {
                break;
            }
            int next = input.read();
            readAny = true;
            if (next < 0) {
                if (bytes.size() == 0) {
                    return null;
                }
                break;
            }
            if (next == '\n') {
                break;
            }
            bytes.write(next);
            if (bytes.size() > MAX_INPUT_LINE_BYTES) {
                throw new IOException("Input line exceeds the host input limit");
            }
        }
        if (!readAny) {
            return null;
        }
        byte[] raw = bytes.toByteArray();
        int length = raw.length;
        if (length > 0 && raw[length - 1] == '\r') {
            length--;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw, 0, length)).toString();
        } catch (CharacterCodingException exception) {
            throw new IOException("Input line is not valid UTF-8", exception);
        }
    }

    public Map<String, String> environment() {
        ensureOpen();
        return environment;
    }

    public Optional<String> environmentValue(String name) {
        ensureOpen();
        return Optional.ofNullable(environment.get(Objects.requireNonNull(name, "name")));
    }

    public Optional<Path> moduleRoot() {
        ensureOpen();
        return Optional.ofNullable(moduleRoot);
    }

    public boolean usesHostFilesystem() {
        return hostFilesystem;
    }

    public RuntimeLimits limits() {
        return limits;
    }

    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        files = null;
        packages = null;
        if (closeStorage && storage instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception exception) {
                throw new IllegalStateException("Cannot close host storage", exception);
            }
        }
    }

    synchronized byte[] readModule(String moduleName, String extension) {
        ensureOpen();
        if (moduleRoot == null || !extension.equals(".pu") && !extension.equals(".pbc")) {
            return null;
        }
        if (moduleName.isEmpty() || moduleName.contains("..") || moduleName.startsWith(".") || moduleName.endsWith(".")) {
            throw new IllegalArgumentException("Invalid module name");
        }
        String relative = moduleName.replace('.', '/') + extension;
        Path candidate = moduleRoot.resolve(relative).normalize();
        if (!candidate.startsWith(moduleRoot)) {
            throw new IllegalArgumentException("Module path escapes its root");
        }
        Path current = moduleRoot;
        for (Path segment : moduleRoot.relativize(candidate)) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException("Module path contains a symbolic link");
            }
        }
        if (!Files.isRegularFile(candidate)) {
            return null;
        }
        try {
            if (!candidate.toRealPath().startsWith(moduleRoot.toRealPath())) {
                throw new IllegalArgumentException("Module path escapes its root");
            }
            long maximum = extension.equals(".pu") ? limits.maxSourceBytes() : limits.maxPbcBytes();
            if (Files.size(candidate) > maximum) {
                throw new IllegalArgumentException("Module exceeds the configured size limit");
            }
            return Files.readAllBytes(candidate);
        } catch (IOException exception) {
            throw new IllegalArgumentException("Cannot read module", exception);
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Host services are closed");
        }
    }

    private static Map<String, String> immutableEnvironment(Map<String, String> environment) {
        Objects.requireNonNull(environment, "environment");
        if (environment.size() > MAX_ENVIRONMENT_ENTRIES) {
            throw new IllegalArgumentException("Too many environment entries");
        }
        TreeMap<String, String> copy = new TreeMap<>();
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "environment key");
            String value = Objects.requireNonNull(entry.getValue(), "environment value");
            if (key.isEmpty() || key.getBytes(StandardCharsets.UTF_8).length > MAX_ENVIRONMENT_TEXT_BYTES
                    || value.getBytes(StandardCharsets.UTF_8).length > MAX_ENVIRONMENT_TEXT_BYTES) {
                throw new IllegalArgumentException("Environment entry exceeds its limit");
            }
            copy.put(key, value);
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Path validateExistingDirectory(Path path, String description) {
        Objects.requireNonNull(path, description);
        Path normalized = path.toAbsolutePath().normalize();
        try {
            if (!Files.isDirectory(normalized) || Files.isSymbolicLink(normalized)
                    || !Files.exists(normalized, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("Invalid " + description);
            }
            Path real = normalized.toRealPath();
            if (!real.equals(normalized)) {
                throw new IllegalArgumentException(description + " must not contain symbolic links");
            }
            return real;
        } catch (IOException exception) {
            throw new IllegalArgumentException("Cannot resolve " + description, exception);
        }
    }
}
