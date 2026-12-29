package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public final class HardwareModelValidator {
    private HardwareModelValidator() {
    }

    public static HardwareValidationResult validate(HardwareModel model) {
        Objects.requireNonNull(model, "model");
        List<HardwareDiagnostic> diagnostics = new ArrayList<>();
        if (model.category() != model.subtype().category()) {
            diagnostics.add(new HardwareDiagnostic("CATEGORY_SUBTYPE_MISMATCH",
                    "Hardware category does not match the component subtype"));
        }
        HardwarePerformanceKind expected = switch (model.category()) {
            case PROCESSING -> HardwarePerformanceKind.PROCESSING;
            case MEMORY -> HardwarePerformanceKind.MEMORY;
            case STORAGE -> HardwarePerformanceKind.STORAGE;
            case POWER -> HardwarePerformanceKind.POWER;
            case COOLING -> HardwarePerformanceKind.COOLING;
            case CONNECTIVITY_EXPANSION -> HardwarePerformanceKind.CONNECTIVITY;
            case PLATFORM -> HardwarePerformanceKind.PLATFORM;
            case PERIPHERAL -> HardwarePerformanceKind.PERIPHERAL;
        };
        if (model.performance().kind() != expected && !(model.category() == HardwareCategory.PERIPHERAL
                && model.performance().kind() == HardwarePerformanceKind.PERIPHERAL_TYPED)) {
            diagnostics.add(new HardwareDiagnostic("PERFORMANCE_TYPE_MISMATCH",
                    "Performance specification does not match the hardware category"));
        }
        if (model.performance().kind() == HardwarePerformanceKind.PERIPHERAL_TYPED
                && !(model.performance() instanceof dev.powerup.hardware.peripheral.PeripheralPerformance)) {
            diagnostics.add(new HardwareDiagnostic("PERIPHERAL_PERFORMANCE_TYPE_MISMATCH",
                    "Typed peripheral performance must use the peripheral implementation"));
        }
        if (model.performance() instanceof dev.powerup.hardware.peripheral.PeripheralPerformance peripheral
                && peripheral.category().subtype() != model.subtype()) {
            diagnostics.add(new HardwareDiagnostic("PERIPHERAL_CATEGORY_MISMATCH",
                    "Peripheral specification does not match the hardware subtype"));
        }
        if (model.interfaces().size() > 64) {
            diagnostics.add(new HardwareDiagnostic("TOO_MANY_INTERFACES", "A model may declare at most 64 interfaces"));
        }
        if (new HashSet<>(model.interfaces()).size() != model.interfaces().size()) {
            diagnostics.add(new HardwareDiagnostic("DUPLICATE_INTERFACE", "A model may not declare duplicate interfaces"));
        }
        if (model.compatibilityRequirements().size() > 64) {
            diagnostics.add(new HardwareDiagnostic("TOO_MANY_REQUIREMENTS",
                    "A model may declare at most 64 compatibility requirements"));
        }
        if (model.requiredTechnologies().size() > 64) {
            diagnostics.add(new HardwareDiagnostic("TOO_MANY_TECHNOLOGIES",
                    "A model may declare at most 64 required technologies"));
        }
        return new HardwareValidationResult(diagnostics);
    }
}
