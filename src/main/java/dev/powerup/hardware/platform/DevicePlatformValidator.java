package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareConfigurationConnection;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.HardwarePowerPerformance;
import dev.powerup.hardware.HardwareProtocolCompatibility;
import dev.powerup.hardware.desktop.DesktopAssemblyValidator;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopDiagnostic;
import dev.powerup.hardware.desktop.DesktopDiagnosticValue;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPorts;
import dev.powerup.hardware.desktop.DesktopValidationDimension;
import dev.powerup.hardware.desktop.DesktopValidationResult;
import dev.powerup.hardware.desktop.DesktopValidationStatus;
import dev.powerup.hardware.desktop.DesktopLimits;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;

public final class DevicePlatformValidator {
    private static final BigDecimal VOLTAGE_TOLERANCE = new BigDecimal("0.01");
    private final DesktopAssemblyValidator delegate;

    public DevicePlatformValidator(DesktopAssemblyValidator delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    public DevicePlatformValidator(HardwareModelRegistry registry, DesktopPlatformCatalog platforms) {
        this(new DesktopAssemblyValidator(registry, platforms));
    }

    public DesktopAssemblyValidator desktopValidator() {
        return delegate;
    }

    public DesktopValidationResult validate(DesktopComputer computer) {
        Objects.requireNonNull(computer, "computer");
        DesktopValidationResult base = delegate.validate(computer);
        if (computer.platform().isEmpty() || computer.platform().orElseThrow().family() == PlatformFamily.DESKTOP) {
            return base;
        }
        DesktopPlatformDefinition platform = computer.platform().orElseThrow();
        List<DesktopDiagnostic> diagnostics = new ArrayList<>(base.diagnostics());
        EnumMap<DesktopValidationDimension, DesktopValidationStatus> dimensions =
                new EnumMap<>(base.dimensions());
        dimensions.putIfAbsent(DesktopValidationDimension.THERMAL, DesktopValidationStatus.COMPATIBLE);
        dimensions.putIfAbsent(DesktopValidationDimension.BATTERY, DesktopValidationStatus.COMPATIBLE);
        dimensions.putIfAbsent(DesktopValidationDimension.GPIO, DesktopValidationStatus.COMPATIBLE);
        validateIntegratedComponents(computer, platform, diagnostics);
        validatePower(computer, platform, diagnostics);
        validateBattery(computer, platform, diagnostics);
        validateThermal(computer, platform, diagnostics);
        validatePinsAndConnections(computer, platform, diagnostics);
        if (diagnostics.size() > DesktopLimits.MAX_DIAGNOSTICS) {
            diagnostics = new ArrayList<>(diagnostics.subList(0, DesktopLimits.MAX_DIAGNOSTICS - 1));
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION,
                    DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS, "DIAGNOSTIC_LIMIT_EXCEEDED",
                    "Platform diagnostics were truncated at the configured bound"));
        }
        return DesktopValidationResult.of(diagnostics, base.negotiations(), dimensions);
    }

    public List<DesktopDiagnostic> validatePeripheralConnection(DesktopComputer computer, DevicePinKey pin,
                                                                 HardwareComponentInstance device, String devicePortId) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(pin, "pin");
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(devicePortId, "devicePortId");
        if (computer.platform().isEmpty()) {
            throw new DevicePlatformException("PLATFORM_UNAVAILABLE", "The device platform is not available");
        }
        DesktopPlatformDefinition platform = computer.platform().orElseThrow();
        PlatformPortDefinition port = platform.devicePorts().stream()
                .filter(candidate -> candidate.pin().equals(Optional.of(pin))).findFirst()
                .orElseThrow(() -> new DevicePlatformException("PIN_NOT_DEFINED", "The requested pin is not defined"));
        if (port.scope() != PlatformPortDefinition.PortScope.EXTERNAL) {
            throw new DevicePlatformException("PIN_NOT_EXTERNAL", "The requested pin is not an external connection");
        }
        List<DesktopDiagnostic> diagnostics = new ArrayList<>();
        validatePinDefinition(port, platform.pins().stream().filter(candidate -> candidate.key().equals(pin)).findFirst()
                .orElseThrow(), computer, diagnostics);
        if (device.model().isEmpty()) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION,
                    DesktopValidationStatus.INSUFFICIENT_INFORMATION, "DEVICE_MODEL_UNKNOWN",
                    "The peripheral model cannot be resolved", Optional.of(port.slot()), Optional.of(device.id()), List.of()));
            return List.copyOf(diagnostics);
        }
        HardwareModel model = device.model().orElseThrow();
        HardwarePortProfile devicePort = DesktopPorts.dataPorts(model).stream()
                .filter(candidate -> candidate.id().equals(devicePortId)).findFirst()
                .orElseThrow(() -> new DevicePlatformException("DEVICE_PORT_UNKNOWN", "The device port is not declared"));
        validateConnection(port, devicePort, model, computer, diagnostics);
        if (diagnostics.size() > DesktopLimits.MAX_DIAGNOSTICS) {
            diagnostics = new ArrayList<>(diagnostics.subList(0, DesktopLimits.MAX_DIAGNOSTICS - 1));
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION,
                    DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS, "DIAGNOSTIC_LIMIT_EXCEEDED",
                    "Pin diagnostics were truncated at the configured bound"));
        }
        return List.copyOf(diagnostics);
    }

    private void validateIntegratedComponents(DesktopComputer computer, DesktopPlatformDefinition platform,
                                               List<DesktopDiagnostic> diagnostics) {
        for (IntegratedComponentDefinition definition : platform.integratedComponents()) {
            List<DesktopComponentAssignment> assigned = computer.components().stream()
                    .filter(value -> value.slot().equals(definition.slot()) && value.position() == definition.position())
                    .toList();
            if (assigned.isEmpty()) {
                if (definition.required()) {
                    diagnostic(diagnostics, DesktopValidationDimension.STRUCTURE, DesktopValidationStatus.INCOMPLETE,
                            "INTEGRATED_COMPONENT_MISSING", "A required integrated component is missing",
                            Optional.of(definition.slot()), Optional.empty(), List.of());
                }
                continue;
            }
            for (DesktopComponentAssignment assignment : assigned) {
                if (!assignment.instance().modelKey().equals(definition.modelKey())) {
                    diagnostic(diagnostics, DesktopValidationDimension.STRUCTURE, DesktopValidationStatus.INCOMPATIBLE,
                            "INTEGRATED_COMPONENT_MISMATCH", "The integrated component model does not match the definition",
                            Optional.of(definition.slot()), Optional.of(assignment.instance().id()), List.of());
                }
            }
        }
        for (DesktopComponentAssignment assignment : computer.components()) {
            boolean integratedSlot = platform.integratedComponents().stream()
                    .anyMatch(definition -> definition.slot().equals(assignment.slot()));
            boolean declared = platform.integratedComponents().stream().anyMatch(definition ->
                    definition.slot().equals(assignment.slot()) && definition.position() == assignment.position());
            if (integratedSlot && !declared) {
                diagnostic(diagnostics, DesktopValidationDimension.STRUCTURE, DesktopValidationStatus.INCOMPATIBLE,
                        "UNEXPECTED_INTEGRATED_COMPONENT", "An integrated slot contains an undeclared component",
                        Optional.of(assignment.slot()), Optional.of(assignment.instance().id()), List.of());
            }
        }
    }

    private void validatePower(DesktopComputer computer, DesktopPlatformDefinition platform,
                               List<DesktopDiagnostic> diagnostics) {
        PlatformPowerSpec power = platform.power();
        int psuCount = (int) computer.components().stream()
                .filter(value -> value.component().role() == HardwareComponentRole.PSU).count();
        if (psuCount < power.minimumPsuCount()) {
            diagnostic(diagnostics, DesktopValidationDimension.ELECTRICAL, DesktopValidationStatus.INCOMPLETE,
                    "INSUFFICIENT_PSU_COUNT", "The platform requires more power supplies",
                    Optional.empty(), Optional.empty(), List.of(DesktopDiagnosticValue.number("required",
                            power.minimumPsuCount(), "PSUs"), DesktopDiagnosticValue.number("actual", psuCount, "PSUs")));
        }
        if (psuCount > power.maximumPsuCount()) {
            diagnostic(diagnostics, DesktopValidationDimension.ELECTRICAL, DesktopValidationStatus.INCOMPATIBLE,
                    "TOO_MANY_PSU", "The platform has too many power supplies", Optional.empty(), Optional.empty(),
                    List.of(DesktopDiagnosticValue.number("maximum", power.maximumPsuCount(), "PSUs"),
                            DesktopDiagnosticValue.number("actual", psuCount, "PSUs")));
        }
        BigDecimal normal = BigDecimal.ZERO;
        BigDecimal peak = BigDecimal.ZERO;
        boolean normalKnown = true;
        boolean peakKnown = true;
        for (DesktopComponentAssignment assignment : computer.components()) {
            if (isPowerSource(assignment.component().role())) {
                continue;
            }
            OptionalDouble normalDemand = knownDemand(assignment, false);
            if (normalDemand.isPresent()) {
                normal = normal.add(BigDecimal.valueOf(normalDemand.getAsDouble()));
            } else {
                normalKnown = false;
            }
            OptionalDouble peakDemand = knownDemand(assignment, true);
            if (peakDemand.isPresent()) {
                peak = peak.add(BigDecimal.valueOf(peakDemand.getAsDouble()));
            } else {
                peakKnown = false;
            }
        }
        if (power.maximumInputWatts().isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.ELECTRICAL, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                    "POWER_LIMIT_UNKNOWN", "The platform input power limit is not declared", Optional.empty(),
                    Optional.empty(), List.of());
        } else if (!peakKnown) {
            diagnostic(diagnostics, DesktopValidationDimension.ELECTRICAL, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                    "POWER_LOAD_UNKNOWN", "A component power demand is not declared", Optional.empty(), Optional.empty(),
                    List.of());
        } else if (peak.compareTo(BigDecimal.valueOf(power.maximumInputWatts().getAsDouble())) > 0) {
            diagnostic(diagnostics, DesktopValidationDimension.ELECTRICAL, DesktopValidationStatus.INCOMPATIBLE,
                    "INSUFFICIENT_POWER_CAPACITY", "The platform peak power demand exceeds its input limit",
                    Optional.empty(), Optional.empty(), List.of(DesktopDiagnosticValue.number("required", peak.doubleValue(), "W"),
                            DesktopDiagnosticValue.number("available", power.maximumInputWatts().getAsDouble(), "W")));
        }
        if (normalKnown && power.maximumInputWatts().isPresent()
                && normal.compareTo(BigDecimal.valueOf(power.maximumInputWatts().getAsDouble())) > 0) {
            diagnostic(diagnostics, DesktopValidationDimension.ELECTRICAL, DesktopValidationStatus.INCOMPATIBLE,
                    "INSUFFICIENT_POWER_CAPACITY", "The platform normal power demand exceeds its input limit",
                    Optional.empty(), Optional.empty(), List.of());
        }
    }

    private static boolean isPowerSource(HardwareComponentRole role) {
        return role == HardwareComponentRole.PSU || role == HardwareComponentRole.BATTERY
                || role == HardwareComponentRole.POWER_CONTROLLER;
    }

    private static OptionalDouble knownDemand(DesktopComponentAssignment assignment, boolean peak) {
        OptionalDouble demand = peak && assignment.component().peakPowerDemandWatts().isPresent()
                ? assignment.component().peakPowerDemandWatts() : assignment.component().powerDemandWatts();
        if (demand.isPresent()) {
            return demand;
        }
        HardwareModel model = assignment.instance().model().orElse(null);
        boolean zeroDemandRole = switch (assignment.component().role()) {
            case CASE, PSU, BATTERY, POWER_CONTROLLER -> true;
            default -> false;
        };
        if (model != null && zeroDemandRole && model.electrical().powerConsumptionWatts() == 0) {
            return OptionalDouble.of(0);
        }
        return OptionalDouble.empty();
    }

    private void validateBattery(DesktopComputer computer, DesktopPlatformDefinition platform,
                                 List<DesktopDiagnostic> diagnostics) {
        if (platform.family() != PlatformFamily.LAPTOP || !platform.capabilities().contains(PlatformCapability.BATTERY)) {
            return;
        }
        List<DesktopComponentAssignment> batteries = computer.components().stream()
                .filter(value -> value.component().role() == HardwareComponentRole.BATTERY).toList();
        if (batteries.isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.BATTERY, DesktopValidationStatus.INCOMPLETE,
                    "BATTERY_MISSING", "The laptop requires a battery", Optional.empty(), Optional.empty(), List.of());
            return;
        }
        for (DesktopComponentAssignment battery : batteries) {
            HardwareModel model = battery.instance().model().orElse(null);
            if (model == null) {
                diagnostic(diagnostics, DesktopValidationDimension.BATTERY, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                        "BATTERY_MODEL_UNKNOWN", "The battery model cannot be resolved", Optional.of(battery.slot()),
                        Optional.of(battery.instance().id()), List.of());
                continue;
            }
            if (platform.power().batteryCapacityWattHours().isPresent()) {
                OptionalDouble capacity = model.performance() instanceof HardwarePowerPerformance performance
                        ? performance.capacityWattHours() : OptionalDouble.empty();
                if (capacity.isEmpty()) {
                    unknown(diagnostics, DesktopValidationDimension.BATTERY, "BATTERY_CAPACITY_UNKNOWN",
                            "The battery capacity is not declared", battery);
                } else if (BigDecimal.valueOf(capacity.getAsDouble()).compareTo(
                        BigDecimal.valueOf(platform.power().batteryCapacityWattHours().getAsDouble())) < 0) {
                    diagnostic(diagnostics, DesktopValidationDimension.BATTERY, DesktopValidationStatus.INCOMPATIBLE,
                            "BATTERY_CAPACITY_MISMATCH", "The battery capacity is below the platform requirement",
                            Optional.of(battery.slot()), Optional.of(battery.instance().id()), List.of());
                }
            }
            if (platform.power().maximumChargeWatts().isPresent()) {
                OptionalDouble maximum = model.electrical().maximumPowerWatts();
                if (maximum.isEmpty()) {
                    unknown(diagnostics, DesktopValidationDimension.BATTERY, "BATTERY_CHARGE_LIMIT_UNKNOWN",
                            "The battery charging limit is not declared", battery);
                } else if (BigDecimal.valueOf(platform.power().maximumChargeWatts().getAsDouble()).compareTo(
                        BigDecimal.valueOf(maximum.getAsDouble())) > 0) {
                    diagnostic(diagnostics, DesktopValidationDimension.BATTERY, DesktopValidationStatus.INCOMPATIBLE,
                            "BATTERY_CHARGING_INCOMPATIBLE", "The platform charging limit exceeds the battery limit",
                            Optional.of(battery.slot()), Optional.of(battery.instance().id()), List.of());
                }
            }
            if (platform.power().inputVoltageVolts().isPresent()) {
                OptionalDouble voltage = model.electrical().voltageVolts();
                if (voltage.isEmpty()) {
                    unknown(diagnostics, DesktopValidationDimension.BATTERY, "BATTERY_VOLTAGE_UNKNOWN",
                            "The battery voltage is not declared", battery);
                } else if (BigDecimal.valueOf(platform.power().inputVoltageVolts().getAsDouble()).subtract(
                        BigDecimal.valueOf(voltage.getAsDouble())).abs().compareTo(VOLTAGE_TOLERANCE) > 0) {
                    diagnostic(diagnostics, DesktopValidationDimension.BATTERY, DesktopValidationStatus.INCOMPATIBLE,
                            "BATTERY_VOLTAGE_MISMATCH", "The battery voltage does not match the charging input",
                            Optional.of(battery.slot()), Optional.of(battery.instance().id()), List.of());
                }
            }
            boolean connected = computer.powerConnections().stream().anyMatch(connection ->
                    connection.from().componentId().equals(battery.instance().id())
                            || connection.to().componentId().equals(battery.instance().id()));
            if (!connected) {
                diagnostic(diagnostics, DesktopValidationDimension.BATTERY, DesktopValidationStatus.INCOMPLETE,
                        "BATTERY_NOT_CONNECTED", "The battery has no power connection", Optional.of(battery.slot()),
                        Optional.of(battery.instance().id()), List.of());
            }
        }
    }

    private void validateThermal(DesktopComputer computer, DesktopPlatformDefinition platform,
                                 List<DesktopDiagnostic> diagnostics) {
        PlatformThermalSpec thermal = platform.thermal();
        if (thermal.baseHeatWatts().isEmpty() || thermal.maximumHeatWatts().isEmpty()
                || thermal.coolingCapacityWatts().isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.THERMAL, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                    "THERMAL_METADATA_MISSING", "Platform thermal limits are not fully declared", Optional.empty(),
                    Optional.empty(), List.of());
            return;
        }
        BigDecimal heat = BigDecimal.valueOf(thermal.baseHeatWatts().getAsDouble());
        for (DesktopComponentAssignment assignment : computer.components()) {
            if (isPowerSource(assignment.component().role())) {
                continue;
            }
            OptionalDouble demand = knownDemand(assignment, true);
            if (demand.isEmpty()) {
                diagnostic(diagnostics, DesktopValidationDimension.THERMAL, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                        "THERMAL_LOAD_UNKNOWN", "A component thermal load is not declared", Optional.of(assignment.slot()),
                        Optional.of(assignment.instance().id()), List.of());
                return;
            }
            heat = heat.add(BigDecimal.valueOf(demand.getAsDouble()));
        }
        if (heat.compareTo(BigDecimal.valueOf(thermal.coolingCapacityWatts().getAsDouble())) > 0) {
            diagnostic(diagnostics, DesktopValidationDimension.THERMAL, DesktopValidationStatus.INCOMPATIBLE,
                    "THERMAL_OVERLOAD", "The platform heat load exceeds its cooling capacity", Optional.empty(),
                    Optional.empty(), List.of(DesktopDiagnosticValue.number("required", heat.doubleValue(), "W"),
                            DesktopDiagnosticValue.number("available", thermal.coolingCapacityWatts().getAsDouble(), "W")));
        }
        if (heat.compareTo(BigDecimal.valueOf(thermal.maximumHeatWatts().getAsDouble())) > 0) {
            diagnostic(diagnostics, DesktopValidationDimension.THERMAL, DesktopValidationStatus.INCOMPATIBLE,
                    "THERMAL_LIMIT_EXCEEDED", "The platform heat load exceeds its thermal limit", Optional.empty(),
                    Optional.empty(), List.of());
        }
    }

    private void validatePinsAndConnections(DesktopComputer computer, DesktopPlatformDefinition platform,
                                            List<DesktopDiagnostic> diagnostics) {
        Map<DevicePinKey, DevicePinDefinition> pins = new HashMap<>();
        for (DevicePinDefinition pin : platform.pins()) {
            pins.put(pin.key(), pin);
        }
        Map<PlatformPortDefinition, Integer> portUse = new HashMap<>();
        Map<DevicePinKey, Integer> pinUse = new HashMap<>();
        for (PlatformPortDefinition port : platform.devicePorts()) {
            if (port.pin().isPresent()) {
                DevicePinDefinition pin = pins.get(port.pin().orElseThrow());
                validatePinDefinition(port, pin, computer, diagnostics);
            }
        }
        for (HardwareConfigurationConnection connection : computer.connections()) {
            PlatformPortDefinition port = matchingPort(computer, platform, connection.from());
            HardwareComponentPortRef other = connection.to();
            if (port == null) {
                port = matchingPort(computer, platform, connection.to());
                other = connection.from();
            }
            if (port == null) {
                continue;
            }
            int uses = portUse.merge(port, 1, Integer::sum);
            if (uses > port.capacity() || port.exclusive() && uses > 1) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PORT_OVERCOMMITTED", "A platform port exceeds its connection limit", Optional.of(port.slot()),
                        Optional.empty(), List.of());
            }
            if (port.pin().isPresent()) {
                pinUse.merge(port.pin().orElseThrow(), 1, Integer::sum);
            }
            HardwareComponentPortRef otherEndpoint = other;
            DesktopComponentAssignment otherAssignment = computer.findComponent(otherEndpoint.componentId()).orElse(null);
            if (otherAssignment == null || otherAssignment.instance().model().isEmpty()) {
                diagnostic(diagnostics, DesktopValidationDimension.INTERFACE_PROTOCOL,
                        DesktopValidationStatus.INSUFFICIENT_INFORMATION, "CONNECTION_ENDPOINT_UNKNOWN",
                        "A connection endpoint or model cannot be resolved", Optional.of(port.slot()), Optional.of(otherEndpoint.componentId()),
                        List.of());
                continue;
            }
            HardwareModel otherModel = otherAssignment.instance().model().orElseThrow();
            HardwarePortProfile otherPort = DesktopPorts.dataPorts(otherModel).stream()
                    .filter(candidate -> candidate.id().equals(otherEndpoint.portId())).findFirst().orElse(null);
            if (otherPort == null) {
                diagnostic(diagnostics, DesktopValidationDimension.INTERFACE_PROTOCOL,
                        DesktopValidationStatus.INSUFFICIENT_INFORMATION, "CONNECTION_PORT_UNKNOWN",
                        "A connected device port is not declared", Optional.of(port.slot()), Optional.of(otherEndpoint.componentId()),
                        List.of());
                continue;
            }
            validateConnection(port, otherPort, otherModel, computer, diagnostics);
        }
        for (Map.Entry<DevicePinKey, Integer> entry : pinUse.entrySet()) {
            DevicePinDefinition pin = pins.get(entry.getKey());
            if (entry.getValue() > 1 && (pin.exclusive() || platform.devicePorts().stream()
                    .anyMatch(port -> port.pin().equals(Optional.of(entry.getKey())) && port.exclusive()))) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PIN_ENDPOINT_CONFLICT", "An exclusive pin has multiple connections", Optional.empty(),
                        Optional.empty(), List.of(DesktopDiagnosticValue.text("pin", entry.getKey().id())));
            }
        }
        if (platform.family() == PlatformFamily.MICROCONTROLLER || platform.family() == PlatformFamily.EMBEDDED) {
            boolean declaresPins = platform.capabilities().stream().anyMatch(capability -> switch (capability) {
                case GPIO, UART, I2C, SPI, CAN, ADC, PWM -> true;
                default -> false;
            });
            if (declaresPins && platform.pins().isEmpty()) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                        "GPIO_METADATA_MISSING", "The platform declares pin capabilities without pin definitions",
                        Optional.empty(), Optional.empty(), List.of());
            }
        }
    }

    private void validatePinDefinition(PlatformPortDefinition port, DevicePinDefinition pin, DesktopComputer computer,
                                       List<DesktopDiagnostic> diagnostics) {
        HardwareInterfaceSpec host = port.profile().specification();
        if (host.type() != expectedType(pin.type())) {
            diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                    "PIN_TYPE_MISMATCH", "The pin type does not match the host interface", Optional.of(port.slot()),
                    Optional.empty(), List.of(DesktopDiagnosticValue.text("pin", pin.key().id())));
        }
        if (pin.protocols().isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                    "PIN_PROTOCOL_METADATA_UNKNOWN", "The pin protocol metadata is not declared", Optional.of(port.slot()),
                    Optional.empty(), List.of());
        } else if (!pin.protocols().contains(host.protocol())) {
            diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                    "PIN_PROTOCOL_MISMATCH", "The pin does not support the port protocol", Optional.of(port.slot()),
                    Optional.empty(), List.of(DesktopDiagnosticValue.text("pin", pin.key().id())));
        }
        if (!pin.matchesHost(host.direction())) {
            diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                    "PIN_DIRECTION_MISMATCH", "The pin and host port directions are incompatible", Optional.of(port.slot()),
                    Optional.empty(), List.of());
        }
        validateHostPinCapabilities(pin, host, port, diagnostics);
        DesktopComponentAssignment assignment = assignmentForSlot(computer, port.slot(), port.position());
        if (assignment != null && assignment.instance().model().isPresent() && pin.voltageVolts().isPresent()) {
            OptionalDouble voltage = assignment.instance().model().orElseThrow().electrical().voltageVolts();
            if (voltage.isEmpty()) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                        "PIN_VOLTAGE_UNKNOWN", "The controller voltage is not declared", Optional.of(port.slot()),
                        Optional.of(assignment.instance().id()), List.of());
            } else if (BigDecimal.valueOf(pin.voltageVolts().getAsDouble()).subtract(BigDecimal.valueOf(voltage.getAsDouble()))
                    .abs().compareTo(VOLTAGE_TOLERANCE) > 0) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PIN_VOLTAGE_MISMATCH", "The pin voltage does not match its controller", Optional.of(port.slot()),
                        Optional.of(assignment.instance().id()), List.of());
            }
        }
    }

    private void validateHostPinCapabilities(DevicePinDefinition pin, HardwareInterfaceSpec host,
                                             PlatformPortDefinition port, List<DesktopDiagnostic> diagnostics) {
        if (pin.capabilities().isEmpty() || host.capabilities().isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                    "PIN_CAPABILITY_METADATA_UNKNOWN", "The pin or host capability metadata is not declared",
                    Optional.of(port.slot()), Optional.empty(), List.of());
            return;
        }
        for (PinCapability capability : pin.capabilities()) {
            if (!host.capabilities().contains(requiredCapability(capability))) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PIN_CAPABILITY_UNSUPPORTED", "The host does not provide a required pin capability",
                        Optional.of(port.slot()), Optional.empty(), List.of(DesktopDiagnosticValue.text("capability",
                                capability.name())));
            }
        }
    }

    private void validateConnection(PlatformPortDefinition port, HardwarePortProfile otherPort, HardwareModel otherModel,
                                    DesktopComputer computer, List<DesktopDiagnostic> diagnostics) {
        HardwareInterfaceSpec host = port.profile().specification();
        HardwareInterfaceSpec device = otherPort.specification();
        if (host.connectorType() != device.connectorType() && host.connectorType() != HardwareInterfaceSpec.ConnectorType.WIRELESS
                && device.connectorType() != HardwareInterfaceSpec.ConnectorType.WIRELESS) {
            diagnostic(diagnostics, DesktopValidationDimension.PHYSICAL, DesktopValidationStatus.INCOMPATIBLE,
                    "CONNECTOR_MISMATCH", "The connected connectors do not match", Optional.of(port.slot()),
                    Optional.empty(), List.of());
        }
        if (host.type() != device.type()) {
            diagnostic(diagnostics, DesktopValidationDimension.INTERFACE_PROTOCOL, DesktopValidationStatus.INCOMPATIBLE,
                    "INTERFACE_TYPE_MISMATCH", "The connected interface types do not match", Optional.of(port.slot()),
                    Optional.empty(), List.of());
        }
        if (host.protocol() == HardwareInterfaceSpec.Protocol.NONE || device.protocol() == HardwareInterfaceSpec.Protocol.NONE) {
            diagnostic(diagnostics, DesktopValidationDimension.INTERFACE_PROTOCOL,
                    DesktopValidationStatus.INSUFFICIENT_INFORMATION, "PROTOCOL_METADATA_UNKNOWN",
                    "A connection protocol is not declared", Optional.of(port.slot()), Optional.empty(), List.of());
        } else if (HardwareProtocolCompatibility.negotiate(host, device).isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.INTERFACE_PROTOCOL, DesktopValidationStatus.INCOMPATIBLE,
                    "PROTOCOL_MISMATCH", "The connected protocols cannot negotiate", Optional.of(port.slot()),
                    Optional.empty(), List.of());
        }
        if (!directionsCompatible(host.direction(), device.direction(), host.type())) {
            diagnostic(diagnostics, DesktopValidationDimension.INTERFACE_PROTOCOL, DesktopValidationStatus.INCOMPATIBLE,
                    "DIRECTION_MISMATCH", "The connected interface directions are incompatible", Optional.of(port.slot()),
                    Optional.empty(), List.of());
        }
        if (port.pin().isPresent()) {
            DevicePinDefinition pin = computer.platform().orElseThrow().pins().stream()
                    .filter(candidate -> candidate.key().equals(port.pin().orElseThrow())).findFirst().orElseThrow();
            if (!pin.accepts(device.direction())) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PIN_DIRECTION_MISMATCH", "The pin and device directions are incompatible", Optional.of(port.slot()),
                        Optional.empty(), List.of());
            }
            if (!pin.protocols().isEmpty() && !pin.protocols().contains(device.protocol())) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PIN_PROTOCOL_MISMATCH", "The pin does not support the device protocol", Optional.of(port.slot()),
                        Optional.empty(), List.of());
            }
            if (pin.voltageVolts().isPresent()) {
                OptionalDouble voltage = otherModel.electrical().voltageVolts();
                if (voltage.isEmpty()) {
                    diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                            "PIN_VOLTAGE_UNKNOWN", "The device voltage is not declared", Optional.of(port.slot()),
                            Optional.empty(), List.of());
                } else if (BigDecimal.valueOf(pin.voltageVolts().getAsDouble()).subtract(BigDecimal.valueOf(voltage.getAsDouble()))
                        .abs().compareTo(VOLTAGE_TOLERANCE) > 0) {
                    diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                            "PIN_VOLTAGE_MISMATCH", "The pin and device voltages are incompatible", Optional.of(port.slot()),
                            Optional.empty(), List.of());
                }
            }
            validatePinCapabilities(pin, device, port, diagnostics);
        }
    }

    private void validatePinCapabilities(DevicePinDefinition pin, HardwareInterfaceSpec device,
                                         PlatformPortDefinition port, List<DesktopDiagnostic> diagnostics) {
        if (pin.capabilities().isEmpty()) {
            return;
        }
        if (device.capabilities().isEmpty()) {
            diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INSUFFICIENT_INFORMATION,
                    "PIN_CAPABILITY_METADATA_UNKNOWN", "The device capability metadata is not declared",
                    Optional.of(port.slot()), Optional.empty(), List.of());
            return;
        }
        for (PinCapability capability : pin.capabilities()) {
            HardwareInterfaceSpec.Capability required = requiredCapability(capability);
            if (!device.capabilities().contains(required)) {
                diagnostic(diagnostics, DesktopValidationDimension.GPIO, DesktopValidationStatus.INCOMPATIBLE,
                        "PIN_CAPABILITY_UNSUPPORTED", "The device does not provide a required pin capability",
                        Optional.of(port.slot()), Optional.empty(), List.of(DesktopDiagnosticValue.text("capability",
                                capability.name())));
            }
        }
    }

    private static HardwareInterfaceSpec.Capability requiredCapability(PinCapability capability) {
        return switch (capability) {
            case DIGITAL_INPUT, DIGITAL_OUTPUT, ANALOG_INPUT -> HardwareInterfaceSpec.Capability.DATA;
            case PWM_OUTPUT, INTERRUPT -> HardwareInterfaceSpec.Capability.CONTROL;
            case POWER, GROUND -> HardwareInterfaceSpec.Capability.POWER;
        };
    }

    private static DesktopComponentAssignment assignmentForSlot(DesktopComputer computer,
                                                                 dev.powerup.hardware.desktop.DesktopSlotKey slot,
                                                                 int position) {
        return computer.components().stream().filter(assignment -> assignment.slot().equals(slot)
                && assignment.position() == position).findFirst().orElse(null);
    }

    private static PlatformPortDefinition matchingPort(DesktopComputer computer, DesktopPlatformDefinition platform,
                                                        HardwareComponentPortRef ref) {
        for (DesktopComponentAssignment assignment : computer.components()) {
            if (!assignment.instance().id().equals(ref.componentId())) {
                continue;
            }
            for (PlatformPortDefinition port : platform.devicePorts()) {
                if (port.slot().equals(assignment.slot()) && port.position() == assignment.position()
                        && port.profile().id().equals(ref.portId())) {
                    return port;
                }
            }
        }
        return null;
    }

    private static HardwareInterfaceSpec.Type expectedType(PinType type) {
        return switch (type) {
            case GPIO -> HardwareInterfaceSpec.Type.GPIO;
            case UART_TX, UART_RX -> HardwareInterfaceSpec.Type.UART;
            case I2C_SDA, I2C_SCL -> HardwareInterfaceSpec.Type.I2C;
            case SPI_MOSI, SPI_MISO, SPI_SCLK, SPI_CS -> HardwareInterfaceSpec.Type.SPI;
            case CAN_TX, CAN_RX -> HardwareInterfaceSpec.Type.CAN;
            case ADC -> HardwareInterfaceSpec.Type.ADC;
            case PWM -> HardwareInterfaceSpec.Type.PWM;
        };
    }

    private static boolean directionsCompatible(HardwareInterfaceSpec.Direction host,
                                                 HardwareInterfaceSpec.Direction device,
                                                 HardwareInterfaceSpec.Type type) {
        if (host == HardwareInterfaceSpec.Direction.BIDIRECTIONAL || device == HardwareInterfaceSpec.Direction.BIDIRECTIONAL) {
            return true;
        }
        if (switch (type) {
            case DISPLAY, AUDIO, GPIO, UART, I2C, SPI, CAN, ADC, PWM -> true;
            default -> false;
        }) {
            return host != device;
        }
        return host == device;
    }

    private static void unknown(List<DesktopDiagnostic> diagnostics, DesktopValidationDimension dimension, String code,
                                String message, DesktopComponentAssignment assignment) {
        diagnostic(diagnostics, dimension, DesktopValidationStatus.INSUFFICIENT_INFORMATION, code, message,
                Optional.of(assignment.slot()), Optional.of(assignment.instance().id()), List.of());
    }

    private static void diagnostic(List<DesktopDiagnostic> diagnostics, DesktopValidationDimension dimension,
                                   DesktopValidationStatus status, String code, String message,
                                   Optional<dev.powerup.hardware.desktop.DesktopSlotKey> slot, Optional<UUID> componentId,
                                   List<DesktopDiagnosticValue> values) {
        diagnostics.add(DesktopDiagnostic.of(dimension, status, code, message, slot, componentId, values));
    }
}
