package dev.powerup.hardware;

import java.util.Objects;
import java.util.Optional;

public record HardwareModelResolution(HardwareModelReferenceStatus status, Optional<HardwareModel> model,
                                      String diagnostic) {
    public HardwareModelResolution {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(model, "model");
        diagnostic = Objects.requireNonNull(diagnostic, "diagnostic");
        if (status == HardwareModelReferenceStatus.RESOLVED && (model.isEmpty() || model.get().obsolete())
                || status == HardwareModelReferenceStatus.OBSOLETE_REVISION && (model.isEmpty() || !model.get().obsolete())
                || status == HardwareModelReferenceStatus.UNKNOWN_MODEL && model.isPresent()
                || status == HardwareModelReferenceStatus.UNSUPPORTED_REVISION && model.isPresent()) {
            throw new IllegalArgumentException("Model resolution status does not match its model");
        }
    }

    public static HardwareModelResolution resolved(HardwareModel model) {
        return new HardwareModelResolution(HardwareModelReferenceStatus.RESOLVED, Optional.of(model), "");
    }

    public static HardwareModelResolution unresolved(HardwareModelReferenceStatus status, String diagnostic) {
        if (status == HardwareModelReferenceStatus.RESOLVED || status == HardwareModelReferenceStatus.OBSOLETE_REVISION) {
            throw new IllegalArgumentException("A model is required for this resolution status");
        }
        return new HardwareModelResolution(status, Optional.empty(), diagnostic);
    }

    public static HardwareModelResolution obsolete(HardwareModel model) {
        return new HardwareModelResolution(HardwareModelReferenceStatus.OBSOLETE_REVISION, Optional.of(model),
                "Model revision is obsolete");
    }

    public boolean isResolved() {
        return status == HardwareModelReferenceStatus.RESOLVED;
    }
}
