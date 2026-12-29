package dev.powerup.runtime.device;

import dev.powerup.runtime.DictValue;
import dev.powerup.runtime.ListValue;
import dev.powerup.runtime.StringValue;
import dev.powerup.runtime.pkg.PackageArchive;
import dev.powerup.runtime.pkg.PackageDependency;
import dev.powerup.runtime.pkg.PackageException;
import dev.powerup.runtime.pkg.PackageLockfile;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.pkg.PackageDiagnostic;
import dev.powerup.runtime.storage.StorageException;

public final class PackageDeviceSupport {
    private PackageDeviceSupport() {
    }

    public static DeviceOperationResult list(PackageManager packages, DeviceCall call) {
        try {
            ListValue result = call.values().list();
            for (PackageArchive archive : packages.list()) {
                result.add(call.values().string(archive.manifest().id().value()));
            }
            return DeviceOperationResult.success(result);
        } catch (RuntimeException error) {
            return failure(error);
        }
    }

    public static DeviceOperationResult inspect(PackageManager packages, DeviceCall call) {
        try {
            String id = ((StringValue) call.arguments().get(0)).value();
            PackageArchive archive = packages.inspect(id);
            if (archive == null) {
                return DeviceOperationResult.failure(DeviceOperationResult.Status.INVALID_ARGUMENT,
                        "PACKAGE_NOT_FOUND", "Package is not installed", true);
            }
            return DeviceOperationResult.success(dictionary(packages, call, archive));
        } catch (RuntimeException error) {
            return failure(error);
        }
    }

    public static DeviceOperationResult verify(PackageManager packages, DeviceCall call) {
        String id = ((StringValue) call.arguments().get(0)).value();
        DictValue result = call.values().dictionary();
        try {
            PackageArchive archive = packages.verifyOrThrow(dev.powerup.runtime.pkg.PackageId.of(id));
            result.put(call.values().string("valid"), call.values().bool(true));
            result.put(call.values().string("id"), call.values().string(archive.manifest().id().value()));
            result.put(call.values().string("hash"), call.values().string(archive.hash()));
        } catch (PackageException error) {
            result.put(call.values().string("valid"), call.values().bool(false));
            result.put(call.values().string("id"), call.values().string(id));
            result.put(call.values().string("error"), call.values().string(error.code()));
        } catch (RuntimeException error) {
            result.put(call.values().string("valid"), call.values().bool(false));
            result.put(call.values().string("id"), call.values().string(id));
            result.put(call.values().string("error"), call.values().string("PACKAGE_VERIFY_FAILED"));
        }
        return DeviceOperationResult.success(result);
    }

    private static DictValue dictionary(PackageManager packages, DeviceCall call, PackageArchive archive) {
        DictValue result = call.values().dictionary();
        put(call, result, "id", call.values().string(archive.manifest().id().value()));
        put(call, result, "name", call.values().string(archive.manifest().name()));
        put(call, result, "version", call.values().string(archive.manifest().version().toString()));
        put(call, result, "description", call.values().string(archive.manifest().description()));
        put(call, result, "maintainer", call.values().string(archive.manifest().maintainer()));
        put(call, result, "entry", call.values().string(archive.manifest().entryModule()));
        put(call, result, "format", call.values().integer(archive.manifest().formatVersion()));
        put(call, result, "apiMajor", call.values().integer(archive.manifest().runtime().apiMajor()));
        put(call, result, "apiMinor", call.values().integer(archive.manifest().runtime().apiMinor()));
        put(call, result, "hash", call.values().string(archive.hash()));
        ListValue dependencies = call.values().list();
        for (PackageDependency dependency : archive.manifest().dependencies()) {
            dependencies.add(call.values().string(dependency.id().value() + " " + dependency.constraint()));
        }
        put(call, result, "dependencies", dependencies);
        ListValue exports = call.values().list();
        for (String exported : archive.manifest().exports()) {
            exports.add(call.values().string(exported));
        }
        put(call, result, "exports", exports);
        PackageLockfile.Entry locked = packages.lockfile().entry(archive.manifest().id());
        put(call, result, "source", call.values().string(locked == null ? "local" : locked.source()));
        return result;
    }

    private static void put(DeviceCall call, DictValue dictionary, String key, dev.powerup.runtime.Value value) {
        dictionary.put(call.values().string(key), value);
    }

    private static DeviceOperationResult failure(RuntimeException error) {
        if (error instanceof PackageException packageError) {
            PackageDiagnostic diagnostic = packageError.diagnostics().getFirst();
            DeviceOperationResult.Status status = diagnostic.code().contains("LIMIT")
                    || diagnostic.code().contains("QUOTA") ? DeviceOperationResult.Status.RESOURCE_EXHAUSTED
                    : DeviceOperationResult.Status.INVALID_ARGUMENT;
            return DeviceOperationResult.failure(status, diagnostic.code(), diagnostic.message(),
                    status == DeviceOperationResult.Status.INVALID_ARGUMENT);
        }
        if (error instanceof StorageException storage) {
            if (storage.code().equals("QUOTA_EXCEEDED") || storage.code().equals("LIMIT_EXCEEDED")) {
                return DeviceOperationResult.failure(DeviceOperationResult.Status.RESOURCE_EXHAUSTED,
                        "PACKAGE_STORAGE_LIMIT", "Package storage limit exceeded", false);
            }
            return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                    "PACKAGE_STORAGE_FAILURE", "Package storage operation failed", false);
        }
        return DeviceOperationResult.failure(DeviceOperationResult.Status.ADAPTER_FAILURE,
                "PACKAGE_ADAPTER_FAILURE", "Package operation failed", false);
    }
}
