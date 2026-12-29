package dev.powerup.hardware.firmware;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareFirmwareCapability;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatformReferenceStatus;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class FirmwareCompatibility {
    private FirmwareCompatibility() {
    }

    public static FirmwareCompatibilityResult evaluate(FirmwareImage image, DesktopComputer computer) {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(computer, "computer");
        List<FirmwareDiagnostic> diagnostics = new ArrayList<>();
        boolean incompatible = false;
        boolean insufficient = false;
        HardwareComponentInstance motherboard;
        try {
            motherboard = FirmwareMotherboards.motherboard(computer);
        } catch (FirmwareException error) {
            diagnostics.add(FirmwareDiagnostic.of("MOTHERBOARD_IDENTITY_MISSING", error.getMessage()));
            return new FirmwareCompatibilityResult(FirmwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    List.copyOf(diagnostics));
        }
        FirmwareCompatibilityRequirements requirements = image.metadata().compatibility();
        if (requirements.motherboardModel().isPresent()) {
            if (motherboard.model().isEmpty() || motherboard.referenceStatus() != HardwareModelReferenceStatus.RESOLVED) {
                diagnostics.add(FirmwareDiagnostic.of("MOTHERBOARD_MODEL_UNKNOWN",
                        "The installed motherboard model is not resolved"));
                insufficient = true;
            } else if (!motherboard.modelKey().equals(requirements.motherboardModel().orElseThrow())) {
                diagnostics.add(FirmwareDiagnostic.of("MOTHERBOARD_MODEL_MISMATCH",
                        "The firmware requires a different motherboard model"));
                incompatible = true;
            }
        }
        boolean platformRequired = requirements.platform().isPresent() || requirements.platformFamily().isPresent()
                || requirements.minimumFirmwareVersion().isPresent() || !requirements.requiredCapabilities().isEmpty();
        if (platformRequired) {
            if (computer.platformStatus() != DesktopPlatformReferenceStatus.RESOLVED || computer.platform().isEmpty()) {
                diagnostics.add(FirmwareDiagnostic.of("PLATFORM_METADATA_UNKNOWN",
                        "The computer platform metadata is not resolved"));
                insufficient = true;
            } else {
                DesktopPlatformDefinition platform = computer.platform().orElseThrow();
                if (requirements.platform().isPresent()
                        && !computer.platformKey().equals(requirements.platform().orElseThrow())) {
                    diagnostics.add(FirmwareDiagnostic.of("PLATFORM_MISMATCH",
                            "The firmware requires a different platform"));
                    incompatible = true;
                }
                if (requirements.platformFamily().isPresent()
                        && platform.family() != requirements.platformFamily().orElseThrow()) {
                    diagnostics.add(FirmwareDiagnostic.of("PLATFORM_FAMILY_MISMATCH",
                            "The firmware requires a different platform family"));
                    incompatible = true;
                }
                if (requirements.minimumFirmwareVersion().isPresent()) {
                    if (platform.context().firmwareVersion().isEmpty()) {
                        diagnostics.add(FirmwareDiagnostic.of("FIRMWARE_VERSION_UNKNOWN",
                                "The platform firmware version is unknown"));
                        insufficient = true;
                    } else if (platform.context().firmwareVersion().getAsInt()
                            < requirements.minimumFirmwareVersion().getAsInt()) {
                        diagnostics.add(FirmwareDiagnostic.of("FIRMWARE_VERSION_INCOMPATIBLE",
                                "The platform firmware version is too old"));
                        incompatible = true;
                    }
                }
                if (!requirements.requiredCapabilities().isEmpty()) {
                    if (platform.context().capabilities().isEmpty()) {
                        diagnostics.add(FirmwareDiagnostic.of("FIRMWARE_CAPABILITIES_UNKNOWN",
                                "The platform firmware capabilities are unknown"));
                        insufficient = true;
                    } else {
                        for (HardwareFirmwareCapability required : requirements.requiredCapabilities()) {
                            if (!platform.context().capabilities().orElseThrow().contains(required)) {
                                diagnostics.add(FirmwareDiagnostic.of("FIRMWARE_CAPABILITY_MISSING",
                                        "The platform lacks a required firmware capability"));
                                incompatible = true;
                            }
                        }
                    }
                }
            }
        }
        diagnostics.sort(Comparator.comparing(FirmwareDiagnostic::code).thenComparing(FirmwareDiagnostic::message));
        FirmwareCompatibilityStatus status = incompatible ? FirmwareCompatibilityStatus.INCOMPATIBLE
                : insufficient ? FirmwareCompatibilityStatus.INSUFFICIENT_INFORMATION
                : FirmwareCompatibilityStatus.COMPATIBLE;
        return new FirmwareCompatibilityResult(status, List.copyOf(diagnostics));
    }
}
