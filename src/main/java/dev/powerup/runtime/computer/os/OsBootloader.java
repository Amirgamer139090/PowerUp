package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.storage.StorageException;
import java.util.Objects;
import java.util.Optional;

public final class OsBootloader {
    private final OsInstallationManager installations;
    private OsState state = OsState.NO_OS;
    private String diagnostic = "NO_OS";
    private int bootAttempts;

    public OsBootloader(OsInstallationManager installations) {
        this.installations = Objects.requireNonNull(installations, "installations");
    }

    public OsState state() {
        return state;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public boolean isReady() {
        return state == OsState.READY;
    }

    public void activate(boolean hasPower) {
        bootAttempts = 0;
        state = hasPower ? OsState.BOOTLOADER : OsState.NO_OS;
        diagnostic = hasPower ? "BOOTLOADER" : "OFF";
    }

    public void deactivate() {
        bootAttempts = 0;
        state = OsState.NO_OS;
        diagnostic = "OFF";
    }

    public void tick(boolean hasPower) {
        if (!hasPower) {
            if (state != OsState.NO_OS) {
                state = OsState.NO_OS;
                diagnostic = "OFF";
            }
            return;
        }
        switch (state) {
            case NO_OS -> {
                state = OsState.BOOTLOADER;
                diagnostic = "BOOTLOADER";
            }
            case BOOTLOADER -> {
                state = OsState.BOOTING;
                diagnostic = "BOOTING";
            }
            case BOOTING -> boot();
            case READY, RECOVERY, BOOT_ERROR -> {
            }
        }
    }

    public void reboot() {
        bootAttempts = 0;
        state = OsState.BOOTLOADER;
        diagnostic = "REBOOT_REQUESTED";
    }

    public void afterInstallation() {
        reboot();
        diagnostic = "OS_INSTALLED";
    }

    public void afterUninstall() {
        bootAttempts = 0;
        state = OsState.RECOVERY;
        diagnostic = "NO_OS";
    }

    public void fail(String code) {
        bootAttempts = 0;
        state = OsState.BOOT_ERROR;
        diagnostic = safeCode(code);
    }

    public Optional<OsPackage> installedPackage() {
        return installations.installed();
    }

    public OsPackageStore.Inspection inspect() {
        return installations.inspect();
    }

    private void boot() {
        bootAttempts++;
        if (bootAttempts > 1) {
            state = OsState.RECOVERY;
            diagnostic = "BOOT_LOOP_PREVENTED";
            return;
        }
        try {
            installations.installed().orElseThrow(() ->
                    new StorageException("OS_NOT_FOUND", "No operating system is installed"));
            state = OsState.READY;
            diagnostic = "READY";
        } catch (StorageException error) {
            if (error.code().equals("OS_NOT_FOUND") || error.code().equals("NOT_FOUND")) {
                state = OsState.RECOVERY;
                diagnostic = "NO_OS";
            } else {
                state = OsState.BOOT_ERROR;
                diagnostic = safeCode(error.code());
            }
        } catch (RuntimeException error) {
            state = OsState.BOOT_ERROR;
            diagnostic = "OS_BOOT_FAILED";
        }
    }

    private static String safeCode(String code) {
        if (code == null || code.isBlank() || code.length() > 64) {
            return "OS_BOOT_FAILED";
        }
        for (int index = 0; index < code.length(); index++) {
            char character = code.charAt(index);
            if (!Character.isLetterOrDigit(character) && character != '_' && character != '-' && character != '.') {
                return "OS_BOOT_FAILED";
            }
        }
        return code;
    }
}
