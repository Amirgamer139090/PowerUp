package dev.powerup.hardware.desktop;

import java.util.Objects;
import java.util.Optional;

public record DesktopPlatformResolution(DesktopPlatformReferenceStatus status,
                                        Optional<DesktopPlatformDefinition> definition, String diagnostic) {
    public DesktopPlatformResolution {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(definition, "definition");
        diagnostic = Objects.requireNonNull(diagnostic, "diagnostic");
        if (status == DesktopPlatformReferenceStatus.RESOLVED && definition.isEmpty()
                || status == DesktopPlatformReferenceStatus.OBSOLETE_PLATFORM && definition.isEmpty()
                || (status == DesktopPlatformReferenceStatus.UNKNOWN_PLATFORM
                || status == DesktopPlatformReferenceStatus.UNSUPPORTED_REVISION) && definition.isPresent()) {
            throw new IllegalArgumentException("Desktop platform resolution state is inconsistent");
        }
    }

    public static DesktopPlatformResolution resolved(DesktopPlatformDefinition definition) {
        return new DesktopPlatformResolution(DesktopPlatformReferenceStatus.RESOLVED, Optional.of(definition), "");
    }

    public static DesktopPlatformResolution unresolved(DesktopPlatformReferenceStatus status, String diagnostic) {
        if (status == DesktopPlatformReferenceStatus.RESOLVED || status == DesktopPlatformReferenceStatus.OBSOLETE_PLATFORM) {
            throw new IllegalArgumentException("A platform definition is required for this status");
        }
        return new DesktopPlatformResolution(status, Optional.empty(), diagnostic);
    }
}
