package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareComponentPortRef;
import java.util.ArrayList;
import java.util.function.Function;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class DesktopPostService {
    private final Function<DesktopComputer, DesktopValidationResult> validator;

    public DesktopPostService(DesktopAssemblyValidator validator) {
        this(Objects.requireNonNull(validator, "validator")::validate);
    }

    public DesktopPostService(Function<DesktopComputer, DesktopValidationResult> validator) {
        this.validator = Objects.requireNonNull(validator, "validator");
    }

    public DesktopPostResult assess(DesktopComputer computer) {
        Objects.requireNonNull(computer, "computer");
        DesktopValidationResult validation = validator.apply(computer);
        List<DesktopDiagnostic> diagnostics = new ArrayList<>(validation.diagnostics());
        DesktopReadinessState state = state(validation);
        if (computer.platform().isPresent()) {
            assessBootDevices(computer, diagnostics);
            assessPower(computer, diagnostics);
            assessCondition(computer, diagnostics);
        }
        if (has(diagnostics, DesktopValidationStatus.INCOMPATIBLE)) {
            state = DesktopReadinessState.BLOCKED;
        } else if (has(diagnostics, DesktopValidationStatus.INCOMPLETE)) {
            state = DesktopReadinessState.INCOMPLETE;
        } else if (has(diagnostics, DesktopValidationStatus.INSUFFICIENT_INFORMATION)) {
            state = DesktopReadinessState.INSUFFICIENT_INFORMATION;
        } else if (has(diagnostics, DesktopValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION)) {
            state = DesktopReadinessState.FIRMWARE_REQUIRED;
        } else if (state == DesktopReadinessState.NOT_ASSESSED) {
            state = DesktopReadinessState.READY;
        }
        diagnostics.sort((left, right) -> {
            int byDimension = Integer.compare(left.dimension().ordinal(), right.dimension().ordinal());
            if (byDimension != 0) {
                return byDimension;
            }
            int byCode = left.code().compareTo(right.code());
            return byCode != 0 ? byCode : left.message().compareTo(right.message());
        });
        return new DesktopPostResult(state, validation, List.copyOf(diagnostics));
    }

    private DesktopReadinessState state(DesktopValidationResult validation) {
        return switch (validation.overall()) {
            case COMPATIBLE, COMPATIBLE_WITH_LIMITATIONS -> DesktopReadinessState.READY;
            case INCOMPLETE -> DesktopReadinessState.INCOMPLETE;
            case INSUFFICIENT_INFORMATION -> DesktopReadinessState.INSUFFICIENT_INFORMATION;
            case REQUIRES_FIRMWARE_OR_CONFIGURATION -> DesktopReadinessState.FIRMWARE_REQUIRED;
            case OPERATIONALLY_BLOCKED, INCOMPATIBLE -> DesktopReadinessState.BLOCKED;
        };
    }

    private void assessBootDevices(DesktopComputer computer, List<DesktopDiagnostic> diagnostics) {
        for (DesktopSlotDefinition slot : computer.platform().orElseThrow().bootSlots()) {
            List<DesktopComponentAssignment> assigned = computer.components().stream()
                    .filter(value -> value.slot().equals(slot.key())).toList();
            if (assigned.isEmpty()) {
                if (slot.required()) {
                    diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.POST,
                            DesktopValidationStatus.INCOMPLETE, "BOOT_DEVICE_MISSING", "No boot device is installed",
                            Optional.of(slot.key()), Optional.empty(), List.of()));
                }
                continue;
            }
            for (DesktopComponentAssignment assignment : assigned) {
                UUID id = assignment.instance().id();
                boolean connected = computer.connections().stream().anyMatch(connection ->
                        connection.from().componentId().equals(id) || connection.to().componentId().equals(id));
                if (!connected) {
                    diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.POST,
                            DesktopValidationStatus.INCOMPLETE, "BOOT_DEVICE_NOT_CONNECTED",
                            "The boot device has no data connection", Optional.of(slot.key()), Optional.of(id), List.of()));
                }
            }
        }
    }

    private void assessPower(DesktopComputer computer, List<DesktopDiagnostic> diagnostics) {
        if (computer.platform().isPresent() && (computer.platform().orElseThrow().family()
                == dev.powerup.hardware.platform.PlatformFamily.MICROCONTROLLER
                || computer.platform().orElseThrow().family() == dev.powerup.hardware.platform.PlatformFamily.EMBEDDED)) {
            return;
        }
        boolean powered = computer.powerConnections().stream().anyMatch(connection -> {
            Optional<DesktopComponentAssignment> source = computer.findComponent(connection.from().componentId());
            return source.isPresent() && (source.orElseThrow().component().role() == dev.powerup.hardware.HardwareComponentRole.PSU
                    || source.orElseThrow().component().role() == dev.powerup.hardware.HardwareComponentRole.BATTERY
                    || source.orElseThrow().component().role() == dev.powerup.hardware.HardwareComponentRole.POWER_CONTROLLER);
        });
        if (!powered && !computer.components().isEmpty()) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.POST,
                    DesktopValidationStatus.INCOMPLETE, "POWER_CONNECTION_MISSING", "No power-source connection is present",
                    Optional.empty(), Optional.empty(), List.of()));
        }
    }

    private void assessCondition(DesktopComputer computer, List<DesktopDiagnostic> diagnostics) {
        for (DesktopComponentAssignment assignment : computer.components()) {
            if (!assignment.instance().isOperational()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.POST,
                        DesktopValidationStatus.INCOMPATIBLE, "NON_OPERATIONAL_COMPONENT",
                        "An installed component is not operational", Optional.of(assignment.slot()),
                        Optional.of(assignment.instance().id()), List.of()));
            }
        }
    }

    private boolean has(List<DesktopDiagnostic> diagnostics, DesktopValidationStatus status) {
        return diagnostics.stream().anyMatch(value -> value.status() == status);
    }
}
