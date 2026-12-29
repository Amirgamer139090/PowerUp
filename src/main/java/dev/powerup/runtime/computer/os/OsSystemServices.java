package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerLifecycle;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageQuota;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

public final class OsSystemServices {
    private final ComputerFileSystem files;
    private final ComputerHardwareProfile hardware;
    private final ComputerRuntime runtime;
    private final ComputerLifecycle lifecycle;
    private final OsBootloader bootloader;
    private final Consumer<Boolean> osApplicationListener;
    private boolean initialized;

    public OsSystemServices(ComputerFileSystem files, ComputerHardwareProfile hardware, ComputerRuntime runtime,
                            ComputerLifecycle lifecycle, OsBootloader bootloader) {
        this(files, hardware, runtime, lifecycle, bootloader, ignored -> {
        });
    }

    public OsSystemServices(ComputerFileSystem files, ComputerHardwareProfile hardware, ComputerRuntime runtime,
                            ComputerLifecycle lifecycle, OsBootloader bootloader, Consumer<Boolean> osApplicationListener) {
        this.files = Objects.requireNonNull(files, "files");
        this.hardware = Objects.requireNonNull(hardware, "hardware");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle");
        this.bootloader = Objects.requireNonNull(bootloader, "bootloader");
        this.osApplicationListener = Objects.requireNonNull(osApplicationListener, "osApplicationListener");
    }

    public void initialize() {
        initialized = false;
        files.quota();
        initialized = true;
    }

    public void deactivate() {
        initialized = false;
    }

    public boolean initialized() {
        return initialized;
    }

    public List<String> systemInfo() {
        List<String> result = new ArrayList<>();
        result.add("state=" + bootloader.state());
        result.add("diagnostic=" + bootloader.diagnostic());
        result.add("services=" + (initialized ? "READY" : "OFFLINE"));
        try {
            Optional<OsPackage> installed = bootloader.installedPackage();
            if (installed.isEmpty()) {
                result.add("os=none");
            } else {
                OsManifest manifest = installed.orElseThrow().manifest();
                result.add("os=" + manifest.osId());
                result.add("name=" + manifest.displayName());
                result.add("version=" + manifest.version());
            }
        } catch (RuntimeException error) {
            result.add("os=unavailable");
        }
        return List.copyOf(result);
    }

    public List<String> version() {
        try {
            return bootloader.installedPackage().map(pkg -> List.of(pkg.manifest().version().toString()))
                    .orElseGet(() -> List.of("none"));
        } catch (RuntimeException error) {
            return List.of("invalid");
        }
    }

    public List<String> status() {
        List<String> result = new ArrayList<>(systemInfo());
        StorageQuota quota = files.quota();
        result.add("runtime=" + runtime.state());
        result.add("lifecycle=" + lifecycle.state());
        result.add("storage=" + quota.usedBytes() + "/" + quota.quotaBytes());
        return List.copyOf(result);
    }

    public List<String> fileInfo() {
        StorageQuota quota = files.quota();
        return List.of("used=" + quota.usedBytes(), "quota=" + quota.quotaBytes(),
                "records=" + quota.recordCount() + "/" + quota.maxRecords());
    }

    public List<String> programInfo() {
        List<String> result = new ArrayList<>();
        List<String> programs = files.programIds();
        result.add("program-count=" + programs.size());
        for (String program : programs) {
            if (result.size() == 32) {
                result.set(result.size() - 1, "... programs truncated ...");
                break;
            }
            result.add("program=" + program);
        }
        try {
            if (result.size() < 32) {
                bootloader.installedPackage().ifPresent(pkg -> result.add("os-entrypoint=" + pkg.manifest().osId()));
            }
        } catch (RuntimeException ignored) {
        }
        return List.copyOf(result);
    }

    public List<String> storageInfo() {
        StorageQuota quota = files.quota();
        return List.of("ram=" + hardware.ramCapacityBytes(), "storage=" + hardware.storageCapacityBytes(),
                "used=" + quota.usedBytes(), "quota=" + quota.quotaBytes());
    }

    public ComputerRuntimeResult launchApplication(boolean hasPower) {
        if (!bootloader.isReady() || !initialized) {
            return failure("OS_NOT_READY", "Operating system services are not ready");
        }
        if (lifecycle.isActive()) {
            return failure("EXECUTION_ACTIVE", "Stop the current program before launching an OS application");
        }
        final OsPackage pkg;
        try {
            pkg = bootloader.installedPackage().orElseThrow(() ->
                    new IllegalStateException("OS is not installed"));
        } catch (RuntimeException error) {
            return failure("OS_NOT_READY", "Operating system package is unavailable");
        }
        final PbcDecodingResult decoded;
        try {
            decoded = PbcCodec.decode(pkg.entrypointPbc(), OsPackageValidator.verificationProfile(hardware));
        } catch (RuntimeException error) {
            return failure("OS_LAUNCH_FAILED", "OS application could not be decoded");
        }
        if (!decoded.isSuccess()) {
            return failure("OS_LAUNCH_FAILED", "OS application failed PBC verification");
        }
        try {
            ProgramId id = ProgramId.of(pkg.manifest().osId());
            ComputerProgramReference reference = new ComputerProgramReference(id, pkg.manifest().entryPoint());
            runtime.installProgram(reference, decoded.moduleOrThrow());
            osApplicationListener.accept(true);
            lifecycle.programInstalled(hasPower);
            return lifecycle.requestRun(hasPower);
        } catch (RuntimeException error) {
            return failure("OS_LAUNCH_FAILED", "OS application could not be started");
        }
    }

    public ComputerRuntimeResult shutdown(boolean hasPower) {
        if (lifecycle.isActive()) {
            return lifecycle.requestStop(hasPower);
        }
        return ComputerRuntimeResult.success(ComputerRuntimeResult.Status.NO_OP, runtime.taskId());
    }

    public ComputerRuntimeResult restart(boolean hasPower) {
        return shutdown(hasPower);
    }

    private ComputerRuntimeResult failure(String code, String message) {
        return ComputerRuntimeResult.failure(ComputerRuntimeResult.Status.DENIED, code, message, runtime.taskId());
    }
}
