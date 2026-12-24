package dev.powerup.runtime.device;

import dev.powerup.runtime.IntValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.Value;
import dev.powerup.runtime.storage.VirtualPath;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class DeviceFileSession {
    private static final int MAX_OPEN_HANDLES = 16;
    private static final long MAX_FILE_CODE_POINTS = 1_000_000;

    private final DeviceQuota quota;
    private final Map<Long, Handle> handles = new HashMap<>();
    private long nextHandle = 1;
    private boolean closed;

    DeviceFileSession(DeviceQuota quota) {
        this.quota = quota;
    }

    synchronized DeviceOperationResult invoke(DeviceCall call, StorageDeviceAdapter adapter) {
        if (closed) {
            return failure(DeviceOperationResult.Status.DEVICE_UNAVAILABLE, "DEVICE_TASK_TERMINATED",
                    "File session is closed", false);
        }
        return switch (call.function()) {
            case "open" -> open(call, adapter);
            case "read" -> read(call, adapter);
            case "write" -> write(call, adapter);
            case "close" -> close(call);
            case "flush" -> flush(call);
            case "seek" -> seek(call, adapter);
            case "tell" -> tell(call);
            default -> DeviceOperationResult.unsupported();
        };
    }

    synchronized int handleCount() {
        return handles.size();
    }

    synchronized boolean isCheckpointAllowed() {
        return !closed && handles.isEmpty();
    }

    synchronized void close() {
        handles.clear();
        closed = true;
    }

    private DeviceOperationResult open(DeviceCall call, StorageDeviceAdapter adapter) {
        if (handles.size() >= MAX_OPEN_HANDLES || nextHandle <= 0 || nextHandle == Long.MAX_VALUE) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "FILE_HANDLE_LIMIT",
                    "Maximum open file handle count is exhausted", false);
        }
        final VirtualPath path;
        try {
            path = StorageDeviceSupport.path(call, 0);
        } catch (IllegalArgumentException error) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_INVALID_PATH",
                    "Invalid guest file path", true);
        }
        final Mode mode;
        try {
            mode = Mode.parse(((StringValue) call.arguments().get(1)).value());
        } catch (IllegalArgumentException error) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_INVALID_MODE",
                    "Unsupported file mode", true);
        }
        DeviceOperationResult prepared = prepare(call, adapter, mode);
        if (!prepared.isSuccess()) {
            return prepared;
        }
        long id = nextHandle++;
        handles.put(id, new Handle(path.value(), mode, 0));
        return DeviceOperationResult.success(call.values().integer(id));
    }

    private DeviceOperationResult prepare(DeviceCall call, StorageDeviceAdapter adapter, Mode mode) {
        if (mode.mustExist) {
            DeviceOperationResult stat = adapter.fileStat(call(call, List.of(call.arguments().get(0))));
            if (!stat.isSuccess()) {
                return stat;
            }
            dev.powerup.runtime.DictValue metadata = (dev.powerup.runtime.DictValue) stat.valueOrThrow();
            Value directory = metadata.get(call.values().string("directory"));
            if (directory instanceof dev.powerup.runtime.BooleanValue bool && bool.value()) {
                return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_IS_DIRECTORY",
                        "Virtual path is a directory", true);
            }
            return DeviceOperationResult.success(NoneValue.INSTANCE);
        }
        if (mode.truncate) {
            return adapter.fileWrite(call(call, List.of(call.arguments().get(0), call.values().string(""))));
        }
        DeviceOperationResult exists = adapter.fileExists(call(call, List.of(call.arguments().get(0))));
        if (!exists.isSuccess()) {
            return exists;
        }
        if (!((dev.powerup.runtime.BooleanValue) exists.valueOrThrow()).value()) {
            return adapter.fileWrite(call(call, List.of(call.arguments().get(0), call.values().string(""))));
        }
        DeviceOperationResult stat = adapter.fileStat(call(call, List.of(call.arguments().get(0))));
        if (!stat.isSuccess()) {
            return stat;
        }
        dev.powerup.runtime.DictValue metadata = (dev.powerup.runtime.DictValue) stat.valueOrThrow();
        Value directory = metadata.get(call.values().string("directory"));
        if (directory instanceof dev.powerup.runtime.BooleanValue bool && bool.value()) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_IS_DIRECTORY",
                    "Virtual path is a directory", true);
        }
        return DeviceOperationResult.success(NoneValue.INSTANCE);
    }

    private DeviceOperationResult read(DeviceCall call, StorageDeviceAdapter adapter) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        if (!handle.mode().readable) {
            return modeFailure();
        }
        long requested = ((IntValue) call.arguments().get(1)).value();
        if (requested < -1) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_INVALID_READ_SIZE",
                    "Read size must be -1 or a non-negative integer", true);
        }
        if (requested > quota.maxPayloadBytes() || requested > MAX_FILE_CODE_POINTS) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "FILE_OPERATION_LIMIT",
                    "Requested read exceeds the operation limit", false);
        }
        DeviceOperationResult result = adapter.fileRead(call(call, List.of(call.values().string(handle.path()))));
        if (!result.isSuccess()) {
            return result;
        }
        StringValue content = (StringValue) result.valueOrThrow();
        if (handle.position() > content.length()) {
            return positionFailure();
        }
        int start = (int) handle.position();
        int count = requested < 0 ? content.length() - start
                : (int) Math.min(requested, content.length() - start);
        Value text = content.slice(call.values(), start, start + count);
        handle.position(handle.position() + count);
        return DeviceOperationResult.success(text);
    }

    private DeviceOperationResult write(DeviceCall call, StorageDeviceAdapter adapter) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        if (!handle.mode().writable) {
            return modeFailure();
        }
        StringValue addition = (StringValue) call.arguments().get(1);
        if (addition.length() > quota.maxPayloadBytes()) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "FILE_OPERATION_LIMIT",
                    "Write exceeds the operation limit", false);
        }
        DeviceOperationResult stat = adapter.fileStat(call(call, List.of(call.values().string(handle.path()))));
        final long expectedGeneration;
        if (stat.isSuccess()) {
            dev.powerup.runtime.DictValue metadata = (dev.powerup.runtime.DictValue) stat.valueOrThrow();
            expectedGeneration = ((IntValue) metadata.get(call.values().string("generation"))).value();
        } else if (handle.mode().recreate && isNotFound(stat)) {
            expectedGeneration = -1;
        } else {
            return stat;
        }
        DeviceOperationResult currentResult = adapter.fileRead(call(call, List.of(call.values().string(handle.path()))));
        final StringValue current;
        boolean recreated = false;
        if (!currentResult.isSuccess()) {
            if (expectedGeneration == -1 && handle.mode().recreate && isNotFound(currentResult)) {
                current = call.values().string("");
                recreated = true;
            } else {
                return currentResult;
            }
        } else {
            current = (StringValue) currentResult.valueOrThrow();
        }
        long position = handle.mode().append() || recreated ? current.length() : handle.position();
        if (position > current.length()) {
            return positionFailure();
        }
        final long end;
        final long newLength;
        try {
            end = Math.addExact(position, addition.length());
            newLength = Math.max(current.length(), end);
        } catch (ArithmeticException error) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "FILE_SIZE_LIMIT",
                    "Virtual file size overflow", false);
        }
        if (newLength > MAX_FILE_CODE_POINTS || newLength > quota.maxPayloadBytes()) {
            return failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "FILE_SIZE_LIMIT",
                    "Virtual file exceeds the text size limit", false);
        }
        int prefixEnd = current.value().offsetByCodePoints(0, (int) position);
        int suffixStart = current.value().offsetByCodePoints(0, (int) Math.min(end, current.length()));
        StringBuilder updated = new StringBuilder();
        updated.append(current.value(), 0, prefixEnd);
        updated.append(addition.value());
        if (end < current.length()) {
            updated.append(current.value(), suffixStart, current.value().length());
        }
        StringValue updatedValue = call.values().string(updated.toString());
        DeviceOperationResult written = adapter.fileWriteRevised(call(call,
                List.of(call.values().string(handle.path()), updatedValue, call.values().integer(expectedGeneration))));
        if (!written.isSuccess()) {
            return written;
        }
        handle.position(end);
        return DeviceOperationResult.success(call.values().integer(addition.length()));
    }

    private DeviceOperationResult close(DeviceCall call) {
        long id = ((IntValue) call.arguments().get(0)).value();
        if (handles.remove(id) == null) {
            return invalidHandle();
        }
        return DeviceOperationResult.success(NoneValue.INSTANCE);
    }

    private DeviceOperationResult flush(DeviceCall call) {
        if (handle(call) == null) {
            return invalidHandle();
        }
        return DeviceOperationResult.success(NoneValue.INSTANCE);
    }

    private DeviceOperationResult seek(DeviceCall call, StorageDeviceAdapter adapter) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        long position = ((IntValue) call.arguments().get(1)).value();
        if (position < 0 || position > quota.maxPayloadBytes() || position > MAX_FILE_CODE_POINTS) {
            return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_INVALID_POSITION",
                    "Seek position is outside the supported range", true);
        }
        DeviceOperationResult result = adapter.fileRead(call(call, List.of(call.values().string(handle.path()))));
        if (!result.isSuccess()) {
            return result;
        }
        if (position > ((StringValue) result.valueOrThrow()).length()) {
            return positionFailure();
        }
        handle.position(position);
        return DeviceOperationResult.success(call.values().integer(position));
    }

    private DeviceOperationResult tell(DeviceCall call) {
        Handle handle = handle(call);
        if (handle == null) {
            return invalidHandle();
        }
        return DeviceOperationResult.success(call.values().integer(handle.position()));
    }

    private Handle handle(DeviceCall call) {
        return handles.get(((IntValue) call.arguments().get(0)).value());
    }

    private static DeviceCall call(DeviceCall source, List<Value> arguments) {
        return new DeviceCall(source.deviceId(), source.programId(), source.module(), source.function(), arguments,
                source.logicalTime(), source.values());
    }

    private static boolean isNotFound(DeviceOperationResult result) {
        return result.error().map(error -> error.code().equals("FILE_NOT_FOUND")).orElse(false);
    }

    private static DeviceOperationResult invalidHandle() {
        return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_INVALID_HANDLE",
                "Invalid or closed file handle", true);
    }

    private static DeviceOperationResult modeFailure() {
        return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_MODE",
                "File handle does not permit this operation", true);
    }

    private static DeviceOperationResult positionFailure() {
        return failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_INVALID_POSITION",
                "File position is outside the current content", true);
    }

    private static DeviceOperationResult failure(DeviceOperationResult.Status status, String code, String message,
                                                  boolean catchable) {
        return DeviceOperationResult.failure(status, code, message, catchable);
    }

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

        private boolean append() {
            return this == APPEND || this == APPEND_READ;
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

        private Handle(String path, Mode mode, long position) {
            this.path = path;
            this.mode = mode;
            this.position = Math.max(0, position);
        }

        private String path() {
            return path;
        }

        private Mode mode() {
            return mode;
        }

        private long position() {
            return position;
        }

        private void position(long value) {
            position = value;
        }
    }
}
