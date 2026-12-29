package dev.powerup.standalone;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.MemoryError;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.ValueRuntime;
import dev.powerup.runtime.ResourceAccounting;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceApis;
import dev.powerup.runtime.device.DeviceCall;
import dev.powerup.runtime.device.DeviceError;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceOperationDefinition;
import dev.powerup.runtime.device.DeviceOperationResult;
import dev.powerup.runtime.device.DeviceValues;
import dev.powerup.runtime.device.PackageDeviceSupport;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.StorageDeviceSupport;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.PersistentDataCodec;
import dev.powerup.runtime.storage.PersistentDataProfile;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import dev.powerup.runtime.storage.VirtualPath;
import dev.powerup.runtime.vm.VmDeviceBridge;
import dev.powerup.runtime.vm.VmDeviceResult;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class StandaloneDeviceBridge implements VmDeviceBridge {
    private static final Set<String> ROOT_MODULES = Set.of("powerup.system", "powerup.time", "powerup.storage",
            "powerup.file", "powerup.package", "powerup.io");
    private static final Set<String> IO_FUNCTIONS = Set.of("readLine", "read_line", "write", "writeError",
            "write_error", "getenv");
    private static final long MAX_FILE_CODE_POINTS = 1_000_000;
    private final HostServices services;
    private final CapabilityPolicy capabilities;
    private final RuntimeLimits limits;
    private final String moduleName;
    private final ProgramId programId;
    private final DeviceId deviceId = DeviceId.of("standalone");
    private final ValueRuntime values;
    private final PersistentDataProfile dataProfile;
    private final BoundedOutput stdout;
    private final BoundedOutput stderr;
    private final Map<Long, Handle> handles = new HashMap<>();
    private long nextHandle = 1;
    private long logicalTime;
    private boolean closed;

    private enum Mode {
        READ(false, true, false, false, true),
        WRITE(true, false, true, true, false),
        APPEND(true, false, false, true, false),
        READ_WRITE(false, true, false, false, true),
        WRITE_READ(true, true, true, true, false),
        APPEND_READ(true, true, false, true, false);

        private final boolean writable;
        private final boolean readable;
        private final boolean truncate;
        private final boolean recreate;
        private final boolean mustExist;

        Mode(boolean writable, boolean readable, boolean truncate, boolean recreate, boolean mustExist) {
            this.writable = writable;
            this.readable = readable;
            this.truncate = truncate;
            this.recreate = recreate;
            this.mustExist = mustExist;
        }

        static Mode parse(String value) {
            return switch (value) {
                case "r" -> READ;
                case "w" -> WRITE;
                case "a" -> APPEND;
                case "r+" -> READ_WRITE;
                case "w+" -> WRITE_READ;
                case "a+" -> APPEND_READ;
                default -> throw new IllegalArgumentException("Invalid file mode");
            };
        }
    }

    private static final class Handle {
        private final String path;
        private final Mode mode;
        private long position;

        private Handle(String path, Mode mode) {
            this.path = path;
            this.mode = mode;
        }
    }

    public StandaloneDeviceBridge(HostServices services, CapabilityPolicy capabilities, RuntimeLimits limits,
                                  String moduleName, BoundedOutput stdout, BoundedOutput stderr) {
        this.services = Objects.requireNonNull(services, "services");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.moduleName = Objects.requireNonNull(moduleName, "moduleName");
        this.programId = ProgramId.of("p" + UUID.nameUUIDFromBytes(moduleName.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 32));
        this.values = new ValueRuntime(new ResourceAccounting(limits.maxMemoryBytes(), limits.maxCollectionElements()));
        PersistentDataProfile base = PersistentDataProfile.defaults();
        this.dataProfile = new PersistentDataProfile(Math.min(base.maxBytes(), limits.maxStorageBytes()), base.maxObjects(),
                base.maxCollectionItems(), Math.min(base.maxStringBytes(), limits.maxSourceBytes()), limits.maxMemoryBytes(),
                limits.maxCollectionElements(), base.maxGraphWork());
        this.stdout = Objects.requireNonNull(stdout, "stdout");
        this.stderr = Objects.requireNonNull(stderr, "stderr");
    }

    @Override
    public boolean isKnownModule(String modulePath) {
        return modulePath != null && (modulePath.equals("powerup") || ROOT_MODULES.contains(modulePath));
    }

    @Override
    public boolean isKnownFunction(String module, String function) {
        if (module == null || function == null) {
            return false;
        }
        if (module.equals("powerup.io")) {
            return IO_FUNCTIONS.contains(function);
        }
        if (!ROOT_MODULES.contains(module)) {
            return false;
        }
        for (DeviceOperationDefinition definition : DeviceApis.operations()) {
            if (definition.module().equals(module) && definition.function().equals(function)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public VmDeviceResult invoke(String module, String function, List<Value> arguments) {
        if (closed) {
            return VmDeviceResult.failure("DEVICE_TASK_TERMINATED", "Host device session is closed", false);
        }
        if (module == null || function == null || arguments == null || !isKnownFunction(module, function)) {
            return VmDeviceResult.failure("DEVICE_OPERATION_UNSUPPORTED", "Host operation is not supported", false);
        }
        CapabilityPolicy.Capability required = requiredCapability(module, function);
        if (required != null && !capabilities.allows(required)) {
            return VmDeviceResult.failure(permissionCode(module), "Capability is not granted for this operation", true);
        }
        DeviceOperationDefinition definition = definition(module, function);
        if (definition != null) {
            DeviceOperationResult invalid = validate(definition, arguments);
            if (invalid != null) {
                return convert(invalid);
            }
        } else {
            DeviceOperationResult invalid = validateIo(function, arguments);
            if (invalid != null) {
                return convert(invalid);
            }
        }
        DeviceCall call = new DeviceCall(deviceId, programId, module, function, arguments, logicalTime, values);
        try {
            return convert(dispatch(call));
        } catch (MemoryError error) {
            return VmDeviceResult.failure("DEVICE_MEMORY_LIMIT", "Host operation exceeded its memory budget", false);
        } catch (RuntimeException error) {
            return VmDeviceResult.failure("DEVICE_ADAPTER_FAILURE", "Host operation failed", false);
        }
    }

    @Override
    public boolean isWaitPending() {
        return false;
    }

    @Override
    public void clearWaitPending() {
    }

    @Override
    public boolean isCheckpointAllowed() {
        return !closed && handles.isEmpty();
    }

    @Override
    public void close() {
        handles.clear();
        closed = true;
    }

    public int openHandleCount() {
        return handles.size();
    }

    void advanceLogicalTime() {
        if (logicalTime < Long.MAX_VALUE) {
            logicalTime++;
        }
    }

    private DeviceOperationResult dispatch(DeviceCall call) {
        return switch (call.module()) {
            case "powerup.io" -> dispatchIo(call);
            case "powerup.system" -> dispatchSystem(call);
            case "powerup.time" -> dispatchTime(call);
            case "powerup.storage" -> dispatchStorage(call);
            case "powerup.file" -> dispatchFile(call);
            case "powerup.package" -> dispatchPackage(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private DeviceOperationResult dispatchIo(DeviceCall call) {
        return switch (call.function()) {
            case "readLine", "read_line" -> {
                try {
                    String line = services.readLine();
                    yield DeviceOperationResult.success(line == null ? values.none() : values.string(line));
                } catch (IOException error) {
                    yield DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                            "DEVICE_INPUT_FAILURE", "Host input could not be read", false);
                }
            }
            case "write" -> {
                String text = ((StringValue) call.arguments().get(0)).value();
                yield stdout.writeRaw(text) ? DeviceOperationResult.success(values.bool(true))
                        : outputFailure(stdout);
            }
            case "writeError", "write_error" -> {
                String text = ((StringValue) call.arguments().get(0)).value();
                yield stderr.writeRaw(text) ? DeviceOperationResult.success(values.bool(true))
                        : outputFailure(stderr);
            }
            case "getenv" -> {
                String name = ((StringValue) call.arguments().get(0)).value();
                java.util.Optional<String> value = services.environmentValue(name);
                yield DeviceOperationResult.success(value.isPresent() ? values.string(value.get()) : values.none());
            }
            default -> DeviceOperationResult.unsupported();
        };
    }

    private DeviceOperationResult dispatchSystem(DeviceCall call) {
        return switch (call.function()) {
            case "info" -> {
                DictValue result = values.dictionary();
                put(call, result, "id", values.string(deviceId.value()));
                put(call, result, "type", values.string("standalone.host"));
                put(call, result, "name", values.string("Power Up! standalone"));
                put(call, result, "state", values.string("AVAILABLE"));
                put(call, result, "apiMajor", values.integer(ApiVersion.V1_0.major()));
                put(call, result, "apiMinor", values.integer(ApiVersion.V1_0.minor()));
                put(call, result, "capabilities", capabilities(call));
                yield DeviceOperationResult.success(result);
            }
            case "capabilities" -> DeviceOperationResult.success(capabilities(call));
            case "program" -> DeviceOperationResult.success(values.string(moduleName));
            case "diagnostics" -> DeviceOperationResult.success(values.string("host=standalone,state=running"));
            default -> DeviceOperationResult.unsupported();
        };
    }

    private ListValue capabilities(DeviceCall call) {
        ListValue result = values.list();
        if (capabilities.allows(CapabilityPolicy.Capability.STDIN)) {
            result.add(values.string("stdin"));
        }
        if (capabilities.allows(CapabilityPolicy.Capability.STDOUT)) {
            result.add(values.string("stdout"));
        }
        if (capabilities.allows(CapabilityPolicy.Capability.STDERR)) {
            result.add(values.string("stderr"));
        }
        if (capabilities.allows(CapabilityPolicy.Capability.VIRTUAL_STORAGE)) {
            result.add(values.string(Capability.STORAGE.id()));
        }
        if (capabilities.allows(CapabilityPolicy.Capability.ENVIRONMENT)) {
            result.add(values.string("environment"));
        }
        return result;
    }

    private DeviceOperationResult dispatchTime(DeviceCall call) {
        return switch (call.function()) {
            case "logicalTime" -> DeviceOperationResult.success(values.integer(logicalTime));
            case "ticksToMillis" -> {
                long ticks = ((IntValue) call.arguments().get(0)).value();
                if (ticks < 0) {
                    yield invalid("DEVICE_NEGATIVE_TIME", "Ticks must be non-negative");
                }
                try {
                    yield DeviceOperationResult.success(values.integer(Math.multiplyExact(ticks, 50)));
                } catch (ArithmeticException error) {
                    yield invalid("DEVICE_TIME_OVERFLOW", "Tick conversion overflow");
                }
            }
            case "wait" -> invalid("DEVICE_WAIT_INVALID", "Standalone time waits are not supported");
            default -> DeviceOperationResult.unsupported();
        };
    }

    private DeviceOperationResult dispatchStorage(DeviceCall call) {
        try {
            return switch (call.function()) {
                case "read" -> {
                    StorageIdentifier id = storageId(call, stringArgument(call, 0));
                    yield DeviceOperationResult.success(PersistentDataCodec.decode(services.storage().read(id),
                            new ValueRuntime(new ResourceAccounting(dataProfile.maxMemoryBytes(),
                                    dataProfile.maxCollectionElements())), dataProfile).valueOrThrow());
                }
                case "write" -> {
                    StorageIdentifier id = storageId(call, stringArgument(call, 0));
                    var encoded = PersistentDataCodec.encode(call.arguments().get(1), dataProfile);
                    if (!encoded.isSuccess()) {
                        yield invalid("DEVICE_STORAGE_VALUE", "Value cannot be persisted");
                    }
                    byte[] bytes = encoded.valueOrThrow();
                    if (bytes.length > dataProfile.maxBytes()) {
                        yield resource("DEVICE_STORAGE_LIMIT", "Persistent value exceeds its storage limit");
                    }
                    if (services.storage().exists(id)) {
                        services.storage().atomicReplace(id, bytes, services.storage().metadata(id).generation());
                    } else {
                        services.storage().write(id, bytes);
                    }
                    yield DeviceOperationResult.success(values.bool(true));
                }
                case "delete" -> DeviceOperationResult.success(values.bool(
                        services.storage().delete(storageId(call, stringArgument(call, 0)))));
                case "list" -> {
                    String prefix = stringArgument(call, 0);
                    String base = call.programId().value();
                    StorageIdentifier baseId = StorageIdentifier.of("data", base + (prefix.isEmpty() ? "" : "/" + prefix));
                    List<StorageMetadata> records = services.storage().list("data", baseId.path(), null, 64);
                    ListValue result = values.list();
                    for (StorageMetadata record : records) {
                        String path = record.id().path();
                        if (path.startsWith(base + "/")) {
                            result.add(values.string(path.substring(base.length() + 1)));
                        }
                    }
                    yield DeviceOperationResult.success(result);
                }
                default -> DeviceOperationResult.unsupported();
            };
        } catch (StorageException error) {
            return storageFailure(error);
        } catch (IllegalArgumentException error) {
            return invalid("DEVICE_STORAGE_KEY", "Invalid storage key");
        }
    }

    private DeviceOperationResult dispatchFile(DeviceCall call) {
        return switch (call.function()) {
            case "open" -> open(call);
            case "read" -> read(call);
            case "write" -> write(call);
            case "close" -> closeHandle(call);
            case "flush" -> flush(call);
            case "seek" -> seek(call);
            case "tell" -> tell(call);
            case "exists" -> StorageDeviceSupport.exists(services.files(), call);
            case "list" -> StorageDeviceSupport.list(services.files(), call);
            case "mkdir" -> StorageDeviceSupport.mkdir(services.files(), call, limits.maxStorageBytes());
            case "remove" -> StorageDeviceSupport.remove(services.files(), call);
            case "removeDirectory" -> StorageDeviceSupport.removeDirectory(services.files(), call);
            case "rename" -> StorageDeviceSupport.rename(services.files(), call, limits.maxStorageBytes());
            case "stat" -> StorageDeviceSupport.stat(services.files(), call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private DeviceOperationResult dispatchPackage(DeviceCall call) {
        return switch (call.function()) {
            case "list" -> PackageDeviceSupport.list(services.packages(), call);
            case "inspect" -> PackageDeviceSupport.inspect(services.packages(), call);
            case "verify" -> PackageDeviceSupport.verify(services.packages(), call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    private DeviceOperationResult open(DeviceCall call) {
        if (handles.size() >= limits.maxOpenFileHandles() || nextHandle <= 0 || nextHandle == Long.MAX_VALUE) {
            return resource("FILE_HANDLE_LIMIT", "Maximum open file handle count is exhausted");
        }
        final Mode mode;
        final String path;
        try {
            mode = Mode.parse(stringArgument(call, 1));
            path = actualPath(call, 0);
        } catch (IllegalArgumentException error) {
            return invalid("FILE_INVALID_PATH", "Invalid guest file path or mode");
        }
        try {
            ComputerFileSystem files = services.files();
            boolean exists = files.exists(path);
            if (exists && files.stat(path).directory()) {
                return invalid("FILE_IS_DIRECTORY", "Virtual path is a directory");
            }
            if (mode.mustExist && !exists) {
                return invalid("FILE_NOT_FOUND", "Virtual file does not exist");
            }
            if (mode.truncate || mode.recreate && !exists) {
                ensureRoot(call);
                if (exists) {
                    files.writeRevised(path, new byte[0], files.stat(path).generation());
                } else {
                    files.write(path, new byte[0]);
                }
            }
            long id = nextHandle++;
            handles.put(id, new Handle(path, mode));
            return DeviceOperationResult.success(values.integer(id));
        } catch (StorageException | IllegalArgumentException error) {
            return fileFailure(error);
        }
    }

    private DeviceOperationResult read(DeviceCall call) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        if (!handle.mode.readable) {
            return invalid("FILE_MODE", "File handle does not permit this operation");
        }
        long requested = ((IntValue) call.arguments().get(1)).value();
        if (requested < -1 || requested > limits.maxSourceBytes() || requested > MAX_FILE_CODE_POINTS) {
            return resource("FILE_OPERATION_LIMIT", "Requested read exceeds the operation limit");
        }
        try {
            String content = readText(handle.path);
            long length = content.codePointCount(0, content.length());
            if (handle.position > length) {
                return invalid("FILE_INVALID_POSITION", "File position is outside the current content");
            }
            int count = (int) (requested < 0 ? length - handle.position
                    : Math.min(requested, length - handle.position));
            StringValue text = values.string(content);
            Value result = text.slice(values, handle.position, handle.position + count);
            handle.position += count;
            return DeviceOperationResult.success(result);
        } catch (CharacterCodingException error) {
            return invalid("FILE_INVALID_UTF8", "Virtual file is not valid UTF-8 text");
        } catch (StorageException | IllegalArgumentException error) {
            return fileFailure(error);
        }
    }

    private DeviceOperationResult write(DeviceCall call) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        if (!handle.mode.writable) {
            return invalid("FILE_MODE", "File handle does not permit this operation");
        }
        String addition = ((StringValue) call.arguments().get(1)).value();
        if (addition.codePointCount(0, addition.length()) > limits.maxSourceBytes()) {
            return resource("FILE_OPERATION_LIMIT", "Write exceeds the operation limit");
        }
        try {
            ComputerFileSystem files = services.files();
            boolean exists = files.exists(handle.path);
            String current = exists ? readText(handle.path) : "";
            if (!exists && !handle.mode.recreate) {
                return invalid("FILE_NOT_FOUND", "Virtual file does not exist");
            }
            long position = handle.mode == Mode.APPEND || handle.mode == Mode.APPEND_READ ? current.codePointCount(0, current.length())
                    : handle.position;
            long currentLength = current.codePointCount(0, current.length());
            if (position > currentLength) {
                return invalid("FILE_INVALID_POSITION", "File position is outside the current content");
            }
            long end = Math.addExact(position, addition.codePointCount(0, addition.length()));
            long newLength = Math.max(currentLength, end);
            if (newLength > MAX_FILE_CODE_POINTS || newLength > limits.maxSourceBytes()) {
                return resource("FILE_SIZE_LIMIT", "Virtual file exceeds the text size limit");
            }
            int prefixEnd = current.offsetByCodePoints(0, (int) position);
            int suffixStart = current.offsetByCodePoints(0, (int) Math.min(end, currentLength));
            StringBuilder updated = new StringBuilder();
            updated.append(current, 0, prefixEnd).append(addition);
            if (end < currentLength) {
                updated.append(current, suffixStart, current.length());
            }
            long expected = exists ? files.stat(handle.path).generation() : -1;
            files.writeRevised(handle.path, updated.toString().getBytes(StandardCharsets.UTF_8), expected);
            handle.position = end;
            return DeviceOperationResult.success(values.integer(addition.codePointCount(0, addition.length())));
        } catch (StorageException | IllegalArgumentException error) {
            return fileFailure(error);
        } catch (CharacterCodingException error) {
            return invalid("FILE_INVALID_UTF8", "Virtual file is not valid UTF-8 text");
        } catch (ArithmeticException error) {
            return resource("FILE_SIZE_LIMIT", "Virtual file size overflow");
        }
    }

    private DeviceOperationResult closeHandle(DeviceCall call) {
        long id = ((IntValue) call.arguments().get(0)).value();
        return handles.remove(id) == null ? invalidHandle() : DeviceOperationResult.success(values.none());
    }

    private DeviceOperationResult flush(DeviceCall call) {
        return handle(call) == null ? invalidHandle() : DeviceOperationResult.success(values.none());
    }

    private DeviceOperationResult seek(DeviceCall call) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        long position = ((IntValue) call.arguments().get(1)).value();
        if (position < 0 || position > limits.maxSourceBytes() || position > MAX_FILE_CODE_POINTS) {
            return invalid("FILE_INVALID_POSITION", "Seek position is outside the supported range");
        }
        try {
            String content = readText(handle.path);
            long length = content.codePointCount(0, content.length());
            if (position > length) {
                return invalid("FILE_INVALID_POSITION", "File position is outside the current content");
            }
            handle.position = position;
            return DeviceOperationResult.success(values.integer(position));
        } catch (CharacterCodingException error) {
            return invalid("FILE_INVALID_UTF8", "Virtual file is not valid UTF-8 text");
        } catch (StorageException | IllegalArgumentException error) {
            return fileFailure(error);
        }
    }

    private DeviceOperationResult tell(DeviceCall call) {
        Handle handle = handle(call);
        return handle == null ? invalidHandle() : DeviceOperationResult.success(values.integer(handle.position));
    }

    private Handle handle(DeviceCall call) {
        return handles.get(((IntValue) call.arguments().get(0)).value());
    }

    private String actualPath(DeviceCall call, int index) {
        VirtualPath guest = StorageDeviceSupport.path(call, index);
        String root = "/data/programs/" + call.programId().value();
        return VirtualPath.parse(root + (guest.value().equals("/data") ? "" : guest.value().substring("/data".length()))).value();
    }

    private void ensureRoot(DeviceCall call) {
        ComputerFileSystem files = services.files();
        ensureDirectory(files, "/data/programs");
        ensureDirectory(files, "/data/programs/" + call.programId().value());
    }

    private static void ensureDirectory(ComputerFileSystem files, String path) {
        if (files.exists(path)) {
            return;
        }
        try {
            files.createDirectory(path);
        } catch (StorageException error) {
            if (!error.code().equals("ALREADY_EXISTS") || !files.exists(path)) {
                throw error;
            }
        }
    }

    private String readText(String path) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(services.files().read(path))).toString();
    }

    private StorageIdentifier storageId(DeviceCall call, String key) {
        if (key.isEmpty() || key.startsWith("/") || key.endsWith("/") || key.contains("//")) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return StorageIdentifier.of("data", call.programId().value() + "/" + key);
    }

    private DeviceOperationResult validate(DeviceOperationDefinition definition, List<Value> arguments) {
        if (arguments.size() != definition.parameters().size()) {
            return invalid("DEVICE_ARGUMENT_COUNT", "Device operation argument count is invalid");
        }
        for (int index = 0; index < arguments.size(); index++) {
            if (!DeviceValues.matches(definition.parameters().get(index), arguments.get(index))) {
                return invalid("DEVICE_ARGUMENT_TYPE", "Device operation argument type is invalid");
            }
        }
        long payload = 0;
        for (Value argument : arguments) {
            long size = DeviceValues.payloadSize(argument, limits.maxMemoryBytes());
            if (size < 0 || payload > limits.maxMemoryBytes() - size) {
                return resource("DEVICE_PAYLOAD_LIMIT", "Device operation payload exceeds its quota");
            }
            payload += size;
        }
        return null;
    }

    private DeviceOperationResult validateIo(String function, List<Value> arguments) {
        if (function.equals("readLine") || function.equals("read_line")) {
            return arguments.isEmpty() ? null : invalid("DEVICE_ARGUMENT_COUNT", "readLine expects no arguments");
        }
        if (arguments.size() != 1 || !(arguments.get(0) instanceof StringValue)) {
            return invalid("DEVICE_ARGUMENT_TYPE", "Host I/O function expects one string argument");
        }
        return null;
    }

    private static DeviceOperationDefinition definition(String module, String function) {
        for (DeviceOperationDefinition definition : DeviceApis.operations()) {
            if (definition.module().equals(module) && definition.function().equals(function)) {
                return definition;
            }
        }
        return null;
    }

    private static CapabilityPolicy.Capability requiredCapability(String module, String function) {
        if (module.equals("powerup.io")) {
            return switch (function) {
                case "readLine", "read_line" -> CapabilityPolicy.Capability.STDIN;
                case "write" -> CapabilityPolicy.Capability.STDOUT;
                case "writeError", "write_error" -> CapabilityPolicy.Capability.STDERR;
                case "getenv" -> CapabilityPolicy.Capability.ENVIRONMENT;
                default -> null;
            };
        }
        return switch (module) {
            case "powerup.system" -> CapabilityPolicy.Capability.SYSTEM;
            case "powerup.time" -> CapabilityPolicy.Capability.TIME;
            case "powerup.storage", "powerup.file", "powerup.package" -> CapabilityPolicy.Capability.VIRTUAL_STORAGE;
            default -> null;
        };
    }

    private static String permissionCode(String module) {
        return module.equals("powerup.io") || module.equals("powerup.storage") || module.equals("powerup.file")
                || module.equals("powerup.package") ? "FILE_PERMISSION_DENIED" : "DEVICE_PERMISSION_DENIED";
    }

    private VmDeviceResult convert(DeviceOperationResult result) {
        if (result.isSuccess()) {
            return VmDeviceResult.success(result.valueOrThrow());
        }
        DeviceError error = result.error().orElseThrow();
        return VmDeviceResult.failure(error.code(), error.message(), error.catchable());
    }

    private DeviceOperationResult outputFailure(BoundedOutput output) {
        return output.limitExceeded() ? resource("OUTPUT_LIMIT_EXCEEDED", "Guest output limit exceeded")
                : DeviceOperationResult.failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE,
                        "OUTPUT_UNAVAILABLE", "Host output is unavailable", false);
    }

    private static DeviceOperationResult invalid(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT, code, message, true);
    }

    private static DeviceOperationResult resource(String code, String message) {
        return DeviceOperationResult.failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, code, message, false);
    }

    private static DeviceOperationResult invalidHandle() {
        return invalid("FILE_INVALID_HANDLE", "Invalid or closed file handle");
    }

    private static DeviceOperationResult storageFailure(StorageException error) {
        if (error.code().equals("QUOTA_EXCEEDED") || error.code().equals("LIMIT_EXCEEDED")) {
            return resource("DEVICE_STORAGE_QUOTA", "Storage quota is exhausted");
        }
        if (error.code().equals("CORRUPT_RECORD")) {
            return invalid("DEVICE_STORAGE_CORRUPT", "Stored guest data is corrupt");
        }
        return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                "DEVICE_STORAGE_FAILURE", "Storage operation failed", false);
    }

    private static DeviceOperationResult fileFailure(Exception error) {
        if (error instanceof IllegalArgumentException) {
            return invalid("FILE_INVALID_PATH", "Invalid or non-canonical guest file path");
        }
        StorageException storage = (StorageException) error;
        return switch (storage.code()) {
            case "NOT_FOUND" -> invalid("FILE_NOT_FOUND", "Virtual file or directory does not exist");
            case "ALREADY_EXISTS" -> invalid("FILE_ALREADY_EXISTS", "Virtual file or directory already exists");
            case "NOT_A_DIRECTORY" -> invalid("FILE_NOT_DIRECTORY", "Virtual path is not a directory");
            case "IS_A_DIRECTORY" -> invalid("FILE_IS_DIRECTORY", "Virtual path is a directory");
            case "DIRECTORY_NOT_EMPTY" -> invalid("FILE_DIRECTORY_NOT_EMPTY", "Virtual directory is not empty");
            case "QUOTA_EXCEEDED", "LIMIT_EXCEEDED" -> resource("FILE_STORAGE_LIMIT", "Virtual storage quota exceeded");
            default -> DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "FILE_STORAGE_FAILURE", "Virtual file operation failed", false);
        };
    }

    private static String stringArgument(DeviceCall call, int index) {
        return ((StringValue) call.arguments().get(index)).value();
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, Value value) {
        dictionary.put(call.values().string(key), value);
    }
}
