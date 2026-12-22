package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerLifecycle;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

public final class ComputerOperatingSystem {
    private final OsInstallationManager installations;
    private final OsBootloader bootloader;
    private final OsSystemServices services;
    private final ComputerLifecycle lifecycle;
    private final ComputerHardwareProfile hardware;
    private final OsBuiltinPackageProvider builtinPackages = new OsBuiltinPackageProvider();
    private boolean powered;
    private boolean shutdownRequested;

    public ComputerOperatingSystem(ComputerFileSystem files, ComputerHardwareProfile hardware, ComputerRuntime runtime,
                                   ComputerLifecycle lifecycle) {
        this(files, hardware, runtime, lifecycle, ignored -> {
        });
    }

    public ComputerOperatingSystem(ComputerFileSystem files, ComputerHardwareProfile hardware, ComputerRuntime runtime,
                                   ComputerLifecycle lifecycle, Consumer<Boolean> osApplicationListener) {
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle");
        this.hardware = Objects.requireNonNull(hardware, "hardware");
        this.installations = new OsInstallationManager(Objects.requireNonNull(files, "files"), hardware);
        this.bootloader = new OsBootloader(installations);
        this.services = new OsSystemServices(files, hardware, Objects.requireNonNull(runtime, "runtime"), lifecycle,
                bootloader, osApplicationListener);
    }

    public void activate(boolean hasPower) {
        powered = hasPower;
        shutdownRequested = false;
        services.deactivate();
        bootloader.activate(hasPower);
    }

    public void deactivate() {
        powered = false;
        shutdownRequested = false;
        services.deactivate();
        bootloader.deactivate();
    }

    public void tick(boolean hasPower) {
        powered = hasPower;
        if (!hasPower) {
            services.deactivate();
        }
        if (shutdownRequested) {
            bootloader.deactivate();
            return;
        }
        OsState previous = bootloader.state();
        bootloader.tick(hasPower);
        if (previous != OsState.READY && bootloader.state() == OsState.READY) {
            try {
                services.initialize();
            } catch (RuntimeException error) {
                bootloader.fail("SERVICES_INITIALIZATION_FAILED");
            }
        }
    }

    public OsState state() {
        return bootloader.state();
    }

    public String diagnostic() {
        return shutdownRequested ? "SHUTDOWN" : bootloader.diagnostic();
    }

    public boolean isReady() {
        return !shutdownRequested && bootloader.isReady() && services.initialized();
    }

    public OsInstallationManager installations() {
        return installations;
    }

    public OsSystemServices services() {
        return services;
    }

    public Optional<OsPackage> installed() {
        return installations.installed();
    }

    public Optional<PbcModule> applicationModule(String programId) {
        Objects.requireNonNull(programId, "programId");
        Optional<OsPackage> installed = Optional.empty();
        try {
            installed = installations.installed();
        } catch (RuntimeException ignored) {
            installed = Optional.empty();
        }
        if (installed.isPresent() && installed.orElseThrow().manifest().osId().equals(programId)) {
            return Optional.of(decode(installed.orElseThrow()));
        }
        for (OsPackageStore.SlotInfo slot : installations.inspect().slots()) {
            if (slot.valid() && slot.pkg() != null && slot.pkg().manifest().osId().equals(programId)) {
                installations.validate(slot.pkg());
                return Optional.of(decode(slot.pkg()));
            }
        }
        return Optional.empty();
    }

    public long applicationRevision(String programId) {
        Objects.requireNonNull(programId, "programId");
        for (OsPackageStore.SlotInfo slot : installations.inspect().slots()) {
            if (slot.valid() && slot.pkg() != null && slot.pkg().manifest().osId().equals(programId)) {
                installations.validate(slot.pkg());
                return slot.sequence();
            }
        }
        throw new StorageException("OS_APPLICATION_NOT_FOUND", "OS application is not available");
    }

    public OsPackageStore.Inspection inspect() {
        return installations.inspect();
    }

    public OsPackage validate(OsPackage pkg) {
        return installations.validate(pkg);
    }

    public OsPackage loadBuiltin(String identifier) {
        return builtinPackages.load(identifier);
    }

    public OsPackage installBuiltin(String identifier) {
        return install(loadBuiltin(identifier));
    }

    public OsPackage upgradeBuiltin(String identifier) {
        return upgrade(loadBuiltin(identifier));
    }

    public OsPackage install(OsPackage pkg) {
        requireIdle();
        OsPackage installed = installations.install(pkg);
        shutdownRequested = false;
        services.deactivate();
        bootloader.afterInstallation();
        return installed;
    }

    public OsPackage upgrade(OsPackage pkg) {
        requireIdle();
        OsPackage upgraded = installations.upgrade(pkg);
        shutdownRequested = false;
        services.deactivate();
        bootloader.afterInstallation();
        return upgraded;
    }

    public void uninstall() {
        requireIdle();
        installations.uninstall();
        services.deactivate();
        bootloader.afterUninstall();
    }

    public OsPackage recover() {
        requireIdle();
        OsPackage recovered = installations.recover();
        shutdownRequested = false;
        services.deactivate();
        bootloader.reboot();
        return recovered;
    }

    public void reboot() {
        ComputerRuntimeResult stopped = stopIfActive();
        if (!stopped.isSuccess()) {
            throw new StorageException(stopped.code(), "The computer could not be stopped for reboot");
        }
        shutdownRequested = false;
        services.deactivate();
        bootloader.reboot();
    }

    public ComputerRuntimeResult shutdown() {
        ComputerRuntimeResult result = services.shutdown(powered);
        if (result.isSuccess()) {
            shutdownRequested = true;
            services.deactivate();
            bootloader.deactivate();
        }
        return result;
    }

    public ComputerRuntimeResult restart() {
        ComputerRuntimeResult result = services.restart(powered);
        if (result.isSuccess()) {
            shutdownRequested = false;
            services.deactivate();
            bootloader.reboot();
        }
        return result;
    }

    public ComputerRuntimeResult launchApplication() {
        return services.launchApplication(powered);
    }

    private ComputerRuntimeResult stopIfActive() {
        return lifecycle.isActive() ? services.shutdown(powered)
                : ComputerRuntimeResult.success(ComputerRuntimeResult.Status.NO_OP, lifecycle.runtime().taskId());
    }

    private PbcModule decode(OsPackage pkg) {
        try {
            PbcDecodingResult decoded = PbcCodec.decode(pkg.entrypointPbc(), OsPackageValidator.verificationProfile(hardware));
            if (!decoded.isSuccess()) {
                throw new StorageException("OS_PACKAGE_INVALID", "OS application PBC is invalid");
            }
            return decoded.moduleOrThrow();
        } catch (StorageException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new StorageException("OS_PACKAGE_INVALID", "OS application PBC could not be decoded");
        }
    }

    private void requireIdle() {
        if (lifecycle.isActive()) {
            throw new StorageException("EXECUTION_ACTIVE", "Stop the current program before changing the OS");
        }
    }
}
