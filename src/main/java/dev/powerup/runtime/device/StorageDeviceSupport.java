package dev.powerup.runtime.device;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.NoneValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.VirtualEntry;
import dev.powerup.runtime.storage.VirtualPath;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

public final class StorageDeviceSupport {
    private StorageDeviceSupport() {
    }

    public static DeviceOperationResult read(ComputerFileSystem files, DeviceCall call) {
        synchronized (files.storage()) {
            try {
                VirtualPath path = resolve(files, call, 0, false);
                byte[] bytes = files.read(path.value());
                String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
                return DeviceOperationResult.success(call.values().string(text));
            } catch (StorageException | IllegalArgumentException | CharacterCodingException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult write(ComputerFileSystem files, DeviceCall call, long maxProgramBytes) {
        synchronized (files.storage()) {
            try {
                checkProgramRootCapacity(files, call, maxProgramBytes);
                VirtualPath path = resolve(files, call, 0, true);
                StringValue text = (StringValue) call.arguments().get(1);
                checkWriteQuota(files, call, path, text.utf8Bytes().length, maxProgramBytes);
                files.write(path.value(), text.utf8Bytes());
                return DeviceOperationResult.success(call.values().bool(true));
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult writeRevised(ComputerFileSystem files, DeviceCall call, long maxProgramBytes) {
        synchronized (files.storage()) {
            try {
                checkProgramRootCapacity(files, call, maxProgramBytes);
                VirtualPath path = resolve(files, call, 0, true);
                StringValue text = (StringValue) call.arguments().get(1);
                long expected = ((dev.powerup.runtime.IntValue) call.arguments().get(2)).value();
                checkWriteQuota(files, call, path, text.utf8Bytes().length, maxProgramBytes);
                files.writeRevised(path.value(), text.utf8Bytes(), expected);
                return DeviceOperationResult.success(call.values().bool(true));
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult exists(ComputerFileSystem files, DeviceCall call) {
        synchronized (files.storage()) {
            try {
                path(call, 0);
                if (!files.exists(programRoot(call))) {
                    return DeviceOperationResult.success(call.values().bool(false));
                }
                VirtualPath path = resolve(files, call, 0, false);
                return DeviceOperationResult.success(call.values().bool(files.exists(path.value())));
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult list(ComputerFileSystem files, DeviceCall call) {
        synchronized (files.storage()) {
            try {
                VirtualPath guest = path(call, 0);
                ListValue result = call.values().list();
                if (!files.exists(programRoot(call))) {
                    if (guest.value().equals("/data")) {
                        return DeviceOperationResult.success(result);
                    }
                    return failure(new StorageException("NOT_FOUND", "Virtual directory does not exist"));
                }
                VirtualPath path = resolve(files, call, 0, false);
                for (VirtualEntry entry : files.list(path.value())) {
                    result.add(call.values().string(entry.name()));
                }
                return DeviceOperationResult.success(result);
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult mkdir(ComputerFileSystem files, DeviceCall call, long maxProgramBytes) {
        synchronized (files.storage()) {
            try {
                checkProgramRootCapacity(files, call, maxProgramBytes);
                VirtualPath path = resolve(files, call, 0, true);
                checkDirectoryQuota(files, call, path, maxProgramBytes);
                files.createDirectory(path.value());
                return DeviceOperationResult.success(NoneValue.INSTANCE);
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult remove(ComputerFileSystem files, DeviceCall call) {
        synchronized (files.storage()) {
            try {
                requireRemovable(path(call, 0));
                VirtualPath path = resolve(files, call, 0, false);
                files.deleteFile(path.value());
                return DeviceOperationResult.success(NoneValue.INSTANCE);
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult removeDirectory(ComputerFileSystem files, DeviceCall call) {
        synchronized (files.storage()) {
            try {
                requireRemovable(path(call, 0));
                VirtualPath path = resolve(files, call, 0, false);
                files.deleteDirectory(path.value());
                return DeviceOperationResult.success(NoneValue.INSTANCE);
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult rename(ComputerFileSystem files, DeviceCall call, long maxProgramBytes) {
        synchronized (files.storage()) {
            try {
                checkProgramRootCapacity(files, call, maxProgramBytes);
                VirtualPath sourceGuest = path(call, 0);
                VirtualPath destinationGuest = path(call, 1);
                requireRemovable(sourceGuest);
                requireRemovable(destinationGuest);
                VirtualPath source = resolve(files, call, 0, false);
                if (!files.exists(source.value())) {
                    return failure(new StorageException("NOT_FOUND", "Virtual source does not exist"));
                }
                VirtualPath destination = resolve(files, call, 1, true);
                files.rename(source.value(), destination.value());
                return DeviceOperationResult.success(NoneValue.INSTANCE);
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    public static DeviceOperationResult stat(ComputerFileSystem files, DeviceCall call) {
        synchronized (files.storage()) {
            try {
                VirtualPath path = resolve(files, call, 0, false);
                VirtualEntry entry = files.stat(path.value());
                DictValue result = call.values().dictionary();
                result.put(call.values().string("path"), call.values().string(path(call, 0).value()));
                result.put(call.values().string("directory"), call.values().bool(entry.directory()));
                result.put(call.values().string("size"), call.values().integer(entry.size()));
                result.put(call.values().string("generation"), call.values().integer(entry.generation()));
                return DeviceOperationResult.success(result);
            } catch (StorageException | IllegalArgumentException error) {
                return failure(error);
            }
        }
    }

    private static void checkProgramRootCapacity(ComputerFileSystem files, DeviceCall call, long maxProgramBytes) {
        String root = programRoot(call);
        if (files.exists(root)) {
            return;
        }
        if (maxProgramBytes < 32) {
            throw new StorageException("QUOTA_EXCEEDED", "Program storage quota exceeded");
        }
        ensureDirectory(files, "/data/programs");
        ensureDirectory(files, root);
        if (files.usage(root) > maxProgramBytes) {
            throw new StorageException("QUOTA_EXCEEDED", "Program storage quota exceeded");
        }
    }

    private static void checkWriteQuota(ComputerFileSystem files, DeviceCall call, VirtualPath path,
                                        int newBytes, long maxProgramBytes) {
        long before = files.usage(programRoot(call));
        long oldRecord = 0;
        if (files.exists(path.value())) {
            VirtualEntry existing = files.stat(path.value());
            if (existing.directory()) {
                throw new StorageException("IS_A_DIRECTORY", "Virtual path is a directory");
            }
            try {
                oldRecord = Math.addExact(existing.size(), 32L);
            } catch (ArithmeticException error) {
                throw new StorageException("OVERFLOW", "Virtual storage usage overflow");
            }
        }
        long projected;
        try {
            projected = Math.addExact(Math.subtractExact(before, oldRecord), newBytes + 32L);
        } catch (ArithmeticException error) {
            throw new StorageException("OVERFLOW", "Virtual storage usage overflow");
        }
        if (projected > maxProgramBytes) {
            throw new StorageException("QUOTA_EXCEEDED", "Program storage quota exceeded");
        }
    }

    private static void checkDirectoryQuota(ComputerFileSystem files, DeviceCall call, VirtualPath path,
                                            long maxProgramBytes) {
        if (files.exists(path.value())) {
            throw new StorageException("ALREADY_EXISTS", "Virtual path already exists");
        }
        long projected;
        try {
            projected = Math.addExact(files.usage(programRoot(call)), 32L);
        } catch (ArithmeticException error) {
            throw new StorageException("OVERFLOW", "Virtual storage usage overflow");
        }
        if (projected > maxProgramBytes) {
            throw new StorageException("QUOTA_EXCEEDED", "Program storage quota exceeded");
        }
    }

    public static VirtualPath path(DeviceCall call, int index) {
        VirtualPath path = VirtualPath.parseGuest(((StringValue) call.arguments().get(index)).value());
        if (!path.value().equals("/data") && !path.value().startsWith("/data/")) {
            throw new IllegalArgumentException("Guest file paths are confined to /data");
        }
        return path;
    }

    private static VirtualPath resolve(ComputerFileSystem files, DeviceCall call, int index, boolean createRoot) {
        VirtualPath guest = path(call, index);
        String root = programRoot(call);
        if (createRoot) {
            ensureDirectory(files, "/data/programs");
            ensureDirectory(files, root);
        } else if (!files.exists(root)) {
            throw new StorageException("NOT_FOUND", "Virtual program directory does not exist");
        }
        String suffix = guest.value().equals("/data") ? "" : guest.value().substring("/data".length());
        return VirtualPath.parse(root + suffix);
    }

    private static String programRoot(DeviceCall call) {
        return "/data/programs/" + call.programId().value();
    }

    private static void ensureDirectory(ComputerFileSystem files, String path) {
        if (!files.exists(path)) {
            try {
                files.createDirectory(path);
            } catch (StorageException error) {
                if (!error.code().equals("ALREADY_EXISTS") || !files.exists(path)) {
                    throw error;
                }
            }
        }
    }

    private static void requireRemovable(VirtualPath path) {
        if (path.value().equals("/data")) {
            throw new IllegalArgumentException("The guest storage root cannot be removed or renamed");
        }
    }

    private static DeviceOperationResult failure(Exception error) {
        if (error instanceof CharacterCodingException) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "FILE_INVALID_UTF8", "Virtual file is not valid UTF-8 text", true);
        }
        if (error instanceof IllegalArgumentException) {
            return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "FILE_INVALID_PATH", "Invalid or non-canonical guest file path", true);
        }
        StorageException storage = (StorageException) error;
        return switch (storage.code()) {
            case "NOT_FOUND" -> failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_NOT_FOUND",
                    "Virtual file or directory does not exist", true);
            case "ALREADY_EXISTS" -> failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_ALREADY_EXISTS",
                    "Virtual file or directory already exists", true);
            case "NOT_A_DIRECTORY" -> failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_NOT_DIRECTORY",
                    "Virtual path is not a directory", true);
            case "IS_A_DIRECTORY" -> failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_IS_DIRECTORY",
                    "Virtual path is a directory", true);
            case "DIRECTORY_NOT_EMPTY" -> failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                    "FILE_DIRECTORY_NOT_EMPTY", "Virtual directory is not empty", true);
            case "CONFLICT" -> failure(DeviceOperationResult.Status.INVALID_ARGUMENT, "FILE_CONFLICT",
                    "Virtual file changed while it was being written", true);
            case "PERMISSION_DENIED" -> DeviceOperationResult.failure(DeviceOperationResult.Status.PERMISSION_DENIED,
                    "FILE_PERMISSION_DENIED", "Virtual path is not writable", false);
            case "QUOTA_EXCEEDED", "LIMIT_EXCEEDED" -> DeviceOperationResult.failure(
                    DeviceOperationResult.Status.RESOURCE_EXHAUSTED, "FILE_QUOTA_EXCEEDED",
                    "Virtual storage quota or operation limit is exhausted", false);
            default -> DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "FILE_STORAGE_FAILURE", "Virtual storage operation failed", false);
        };
    }

    private static DeviceOperationResult failure(DeviceOperationResult.Status status, String code, String message,
                                                  boolean catchable) {
        return DeviceOperationResult.failure(status, code, message, catchable);
    }
}
