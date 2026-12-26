package dev.powerup.hardware.firmware;

import java.util.Objects;

public record FirmwarePendingUpdate(FirmwareImageInstallation installation, boolean selectPrimary) {
    public FirmwarePendingUpdate {
        Objects.requireNonNull(installation, "installation");
    }
}
