package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareCompatibilityDiagnostic;
import dev.powerup.hardware.HardwareCompatibilityDimension;
import dev.powerup.hardware.HardwareCompatibilityEngine;
import dev.powerup.hardware.HardwareCompatibilityNegotiation;
import dev.powerup.hardware.HardwareCompatibilityResult;
import dev.powerup.hardware.HardwareCompatibilityStatus;
import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareConfiguration;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelResolution;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.HardwarePowerPerformance;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

public final class DesktopAssemblyValidator {
    private final HardwareModelRegistry registry;
    private final DesktopPlatformCatalog platforms;
    private final HardwareCompatibilityEngine compatibilityEngine;

    public DesktopAssemblyValidator(HardwareModelRegistry registry, DesktopPlatformCatalog platforms) {
        this(registry, platforms, new HardwareCompatibilityEngine(registry));
    }

    public DesktopAssemblyValidator(HardwareModelRegistry registry, DesktopPlatformCatalog platforms,
                                    HardwareCompatibilityEngine compatibilityEngine) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.platforms = Objects.requireNonNull(platforms, "platforms");
        this.compatibilityEngine = Objects.requireNonNull(compatibilityEngine, "compatibilityEngine");
    }

    public HardwareModelRegistry registry() {
        return registry;
    }

    public DesktopPlatformCatalog platforms() {
        return platforms;
    }

    public DesktopValidationResult validate(DesktopComputer computer) {
        DesktopValidationResult result = validateDesktop(computer);
        if (computer.platform().isEmpty()) {
            return result;
        }
        dev.powerup.hardware.platform.PlatformFamily family = computer.platform().orElseThrow().family();
        if (family != dev.powerup.hardware.platform.PlatformFamily.MICROCONTROLLER
                && family != dev.powerup.hardware.platform.PlatformFamily.EMBEDDED) {
            return result;
        }
        List<DesktopDiagnostic> diagnostics = result.diagnostics().stream()
                .filter(diagnostic -> diagnostic.dimension() != DesktopValidationDimension.ELECTRICAL
                        && !isNonSocketedIntegratedSocketDiagnostic(computer, diagnostic)).toList();
        java.util.EnumMap<DesktopValidationDimension, DesktopValidationStatus> dimensions =
                new java.util.EnumMap<>(result.dimensions());
        dimensions.remove(DesktopValidationDimension.ELECTRICAL);
        if (diagnostics.stream().noneMatch(diagnostic -> diagnostic.dimension() == DesktopValidationDimension.PHYSICAL)) {
            dimensions.put(DesktopValidationDimension.PHYSICAL, DesktopValidationStatus.COMPATIBLE);
        }
        return DesktopValidationResult.of(diagnostics, result.negotiations(), dimensions);
    }

    private static boolean isNonSocketedIntegratedSocketDiagnostic(DesktopComputer computer, DesktopDiagnostic diagnostic) {
        if (!diagnostic.code().equals("SOCKET_METADATA_MISSING")) {
            return false;
        }
        if (diagnostic.componentId().isPresent()) {
            return computer.findComponent(diagnostic.componentId().orElseThrow()).map(assignment ->
                    assignment.component().role() == HardwareComponentRole.CONTROLLER
                            || assignment.component().role() == HardwareComponentRole.MOTHERBOARD).orElse(false);
        }
        return diagnostic.slot().map(slot -> slot.type() == DesktopSlotType.INTEGRATED
                || slot.type() == DesktopSlotType.MOTHERBOARD).orElse(false);
    }

    private DesktopValidationResult validateDesktop(DesktopComputer computer) {
        Objects.requireNonNull(computer, "computer");
        List<DesktopDiagnostic> diagnostics = new ArrayList<>();
        EnumMap<DesktopValidationDimension, DesktopValidationStatus> base = new EnumMap<>(DesktopValidationDimension.class);
        if (computer.platform().isEmpty()) {
            DesktopValidationStatus status = computer.platformStatus() == DesktopPlatformReferenceStatus.OBSOLETE_PLATFORM
                    ? DesktopValidationStatus.INCOMPATIBLE : DesktopValidationStatus.INSUFFICIENT_INFORMATION;
            String code = switch (computer.platformStatus()) {
                case UNKNOWN_PLATFORM -> "PLATFORM_UNKNOWN";
                case UNSUPPORTED_REVISION -> "PLATFORM_UNSUPPORTED_REVISION";
                case OBSOLETE_PLATFORM -> "PLATFORM_OBSOLETE";
                case RESOLVED -> "PLATFORM_METADATA_MISSING";
            };
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION, status, code,
                    "The desktop platform reference cannot be resolved"));
            for (DesktopValidationDimension dimension : List.of(DesktopValidationDimension.PHYSICAL,
                    DesktopValidationDimension.ELECTRICAL, DesktopValidationDimension.INTERFACE_PROTOCOL,
                    DesktopValidationDimension.FIRMWARE_PLATFORM)) {
                base.put(dimension, DesktopValidationStatus.INSUFFICIENT_INFORMATION);
            }
            return bounded(desktopResult(diagnostics, List.of(), base));
        }
        DesktopPlatformDefinition platform = computer.platform().orElseThrow();
        if (computer.platformStatus() == DesktopPlatformReferenceStatus.OBSOLETE_PLATFORM) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION,
                    DesktopValidationStatus.INCOMPATIBLE, "PLATFORM_OBSOLETE",
                    "The desktop platform revision is obsolete"));
        }
        base.put(DesktopValidationDimension.STRUCTURE, DesktopValidationStatus.COMPATIBLE);
        Map<UUID, HardwareModel> resolvedModels = new HashMap<>();
        boolean unresolved = false;
        for (DesktopComponentAssignment assignment : computer.components()) {
            HardwareComponentInstance instance = assignment.instance();
            HardwareModelResolution resolution = registry.resolve(instance.modelKey());
            boolean resolved = resolution.status() == HardwareModelReferenceStatus.RESOLVED && resolution.model().isPresent()
                    && instance.referenceStatus() == HardwareModelReferenceStatus.RESOLVED && instance.model().isPresent()
                    && instance.model().orElseThrow().equals(resolution.model().orElseThrow());
            if (resolved) {
                resolvedModels.put(instance.id(), resolution.model().orElseThrow());
                continue;
            }
            unresolved = true;
            HardwareModelReferenceStatus referenceStatus = resolution.status() == HardwareModelReferenceStatus.RESOLVED
                    ? instance.referenceStatus() : resolution.status();
            DesktopValidationStatus status = referenceStatus == HardwareModelReferenceStatus.OBSOLETE_REVISION
                    ? DesktopValidationStatus.INCOMPATIBLE : DesktopValidationStatus.INSUFFICIENT_INFORMATION;
            String code = referenceStatus == HardwareModelReferenceStatus.RESOLVED ? "MODEL_REFERENCE_CHANGED" : switch (referenceStatus) {
                case UNKNOWN_MODEL -> "MODEL_UNKNOWN";
                case UNSUPPORTED_REVISION -> "MODEL_UNSUPPORTED_REVISION";
                case OBSOLETE_REVISION -> "MODEL_OBSOLETE";
                case RESOLVED -> "MODEL_REFERENCE_CHANGED";
            };
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION, status, code,
                    "A desktop component model reference cannot be resolved consistently", Optional.of(assignment.slot()),
                    Optional.of(instance.id()), List.of()));
        }
        validateStructure(computer, platform, diagnostics, resolvedModels);
        if (unresolved) {
            for (DesktopValidationDimension dimension : List.of(DesktopValidationDimension.PHYSICAL,
                    DesktopValidationDimension.ELECTRICAL, DesktopValidationDimension.INTERFACE_PROTOCOL,
                    DesktopValidationDimension.FIRMWARE_PLATFORM)) {
                base.put(dimension, DesktopValidationStatus.INSUFFICIENT_INFORMATION);
            }
            return bounded(desktopResult(diagnostics, List.of(), base));
        }
        Optional<HardwareConfiguration> configuration = DesktopConfigurations.create(computer);
        if (configuration.isEmpty()) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION,
                    DesktopValidationStatus.INSUFFICIENT_INFORMATION, "DESKTOP_CONFIGURATION_UNKNOWN",
                    "The desktop configuration cannot be represented for compatibility evaluation"));
            return bounded(desktopResult(diagnostics, List.of(), base));
        }
        HardwareCompatibilityResult existing = compatibilityEngine.evaluateConfiguration(configuration.orElseThrow());
        for (HardwareCompatibilityDimension dimension : HardwareCompatibilityDimension.values()) {
            HardwareCompatibilityStatus status = existing.status(dimension);
            if (status != HardwareCompatibilityStatus.INCOMPATIBLE) {
                base.put(DesktopValidationDimension.from(dimension), mapStatus(status));
            } else if (existing.diagnostics().stream().noneMatch(value -> value.dimension() == dimension)) {
                base.put(DesktopValidationDimension.from(dimension), DesktopValidationStatus.INCOMPATIBLE);
            }
        }
        for (HardwareCompatibilityDiagnostic diagnostic : existing.diagnostics()) {
            diagnostics.add(convert(diagnostic, existing, computer, platform));
        }
        return bounded(desktopResult(diagnostics, existing.negotiations(), base));
    }

    private void validateStructure(DesktopComputer computer, DesktopPlatformDefinition platform,
                                   List<DesktopDiagnostic> diagnostics, Map<UUID, HardwareModel> resolvedModels) {
        Map<DesktopSlotKey, List<DesktopComponentAssignment>> bySlot = new HashMap<>();
        for (DesktopComponentAssignment assignment : computer.components()) {
            bySlot.computeIfAbsent(assignment.slot(), ignored -> new ArrayList<>()).add(assignment);
        }
        for (DesktopSlotDefinition slot : platform.slots()) {
            List<DesktopComponentAssignment> assigned = bySlot.getOrDefault(slot.key(), List.of());
            if (slot.required() && assigned.isEmpty()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.STRUCTURE, DesktopValidationStatus.INCOMPLETE,
                        "REQUIRED_SLOT_EMPTY", "A required desktop slot is empty", Optional.of(slot.key()), Optional.empty(),
                        List.of(DesktopDiagnosticValue.text("role", slot.role().name()))));
            }
            if (assigned.size() > slot.capacity()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.STRUCTURE,
                        DesktopValidationStatus.INCOMPATIBLE, "SLOT_OVERCOMMITMENT", "A desktop slot exceeds its capacity",
                        Optional.of(slot.key()), Optional.empty(), List.of(
                                DesktopDiagnosticValue.number("capacity", slot.capacity(), "components"),
                                DesktopDiagnosticValue.number("assigned", assigned.size(), "components"))));
            }
            if (slot.exclusive() && assigned.size() > 1) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.STRUCTURE,
                        DesktopValidationStatus.INCOMPATIBLE, "EXCLUSIVE_SLOT_CONFLICT",
                        "Multiple components occupy one exclusive desktop slot", Optional.of(slot.key()), Optional.empty(),
                        List.of()));
            }
        }
        for (DesktopComponentAssignment assignment : computer.components()) {
            Optional<DesktopSlotDefinition> slot = platform.slot(assignment.slot());
            if (slot.isEmpty()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.STRUCTURE,
                        DesktopValidationStatus.INCOMPATIBLE, "UNKNOWN_SLOT", "A component uses an unknown desktop slot",
                        Optional.of(assignment.slot()), Optional.of(assignment.instance().id()), List.of()));
                continue;
            }
            DesktopSlotDefinition definition = slot.orElseThrow();
            if (definition.role() != assignment.component().role()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.STRUCTURE,
                        DesktopValidationStatus.INCOMPATIBLE, "SLOT_ROLE_MISMATCH", "The component role does not match the slot",
                        Optional.of(definition.key()), Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.text("required", definition.role().name()),
                                DesktopDiagnosticValue.text("actual", assignment.component().role().name()))));
            }
            if ((definition.role() == HardwareComponentRole.MOTHERBOARD && platform.motherboardModel().isPresent()
                    && !platform.motherboardModel().orElseThrow().equals(assignment.instance().modelKey()))
                    || (definition.role() == HardwareComponentRole.CASE && platform.caseModel().isPresent()
                    && !platform.caseModel().orElseThrow().equals(assignment.instance().modelKey()))) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.PHYSICAL,
                        DesktopValidationStatus.INCOMPATIBLE, "PLATFORM_COMPONENT_MODEL_MISMATCH",
                        "The installed platform component does not match the platform definition", Optional.of(definition.key()),
                        Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.text("required", definition.role() == HardwareComponentRole.MOTHERBOARD
                                        ? platform.motherboardModel().orElseThrow().toString()
                                        : platform.caseModel().orElseThrow().toString()),
                                DesktopDiagnosticValue.text("actual", assignment.instance().modelKey().toString()))));
            }
            HardwareModel resolved = resolvedModels.get(assignment.instance().id());
            if (resolved == null) {
                continue;
            }
            if (!definition.supportedFormFactors().isEmpty()
                    && !definition.supportedFormFactors().contains(resolved.physical().formFactor())) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.PHYSICAL,
                        DesktopValidationStatus.INCOMPATIBLE, "FORM_FACTOR_MISMATCH", "The component form factor is not supported by the slot",
                        Optional.of(definition.key()), Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.text("required", definition.supportedFormFactors().toString()),
                                DesktopDiagnosticValue.text("actual", resolved.physical().formFactor().name()))));
            }
            if (definition.clearance().isPresent() && !definition.clearance().orElseThrow().contains(resolved.physical())) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.PHYSICAL,
                        DesktopValidationStatus.INCOMPATIBLE, "INSUFFICIENT_CLEARANCE", "The component exceeds the slot clearance",
                        Optional.of(definition.key()), Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.number("componentWidth", resolved.physical().widthMillimeters(), "mm"),
                                DesktopDiagnosticValue.number("availableWidth", definition.clearance().orElseThrow().widthMillimeters(), "mm"))));
            }
            validateMemorySlot(definition, assignment, resolved, diagnostics);
            validateInterfaceSlot(definition, assignment, resolved, diagnostics);
            validateElectricalSlot(definition, assignment, resolved, diagnostics);
        }
    }

    private void validateMemorySlot(DesktopSlotDefinition definition, DesktopComponentAssignment assignment,
                                    HardwareModel model, List<DesktopDiagnostic> diagnostics) {
        if (definition.memoryTechnologies().isEmpty()) {
            return;
        }
        if (!(model.performance() instanceof HardwareMemoryPerformance memory)) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.FIRMWARE_PLATFORM,
                    DesktopValidationStatus.INSUFFICIENT_INFORMATION, "MEMORY_METADATA_MISSING",
                    "The memory slot component has no memory technology metadata", Optional.of(definition.key()),
                    Optional.of(assignment.instance().id()), List.of()));
            return;
        }
        if (!definition.memoryTechnologies().orElseThrow().contains(memory.memoryTechnology())) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.FIRMWARE_PLATFORM,
                    DesktopValidationStatus.INCOMPATIBLE, "MEMORY_TYPE_MISMATCH", "The memory technology is not supported by the slot",
                    Optional.of(definition.key()), Optional.of(assignment.instance().id()), List.of(
                            DesktopDiagnosticValue.text("required", definition.memoryTechnologies().orElseThrow().toString()),
                            DesktopDiagnosticValue.text("actual", memory.memoryTechnology().name()))));
        }
    }

    private void validateInterfaceSlot(DesktopSlotDefinition definition, DesktopComponentAssignment assignment,
                                       HardwareModel model, List<DesktopDiagnostic> diagnostics) {
        if (definition.protocols().isEmpty() && definition.requiredCapabilities().isEmpty() && definition.requiredLanes().isEmpty()) {
            return;
        }
        if (model.interfaces().isEmpty()) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.INTERFACE_PROTOCOL,
                    DesktopValidationStatus.INSUFFICIENT_INFORMATION, "INTERFACE_METADATA_MISSING",
                    "The slot component has no interface metadata", Optional.of(definition.key()),
                    Optional.of(assignment.instance().id()), List.of()));
            return;
        }
        if (definition.protocols().isPresent() && definition.protocols().orElseThrow().stream().noneMatch(protocol ->
                model.interfaces().stream().anyMatch(value -> value.protocol() == protocol))) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.INTERFACE_PROTOCOL,
                    DesktopValidationStatus.INCOMPATIBLE, "PROTOCOL_MISMATCH", "The component protocol is not supported by the slot",
                    Optional.of(definition.key()), Optional.of(assignment.instance().id()), List.of(
                            DesktopDiagnosticValue.text("required", definition.protocols().orElseThrow().toString()),
                            DesktopDiagnosticValue.text("actual", model.interfaces().stream().map(value -> value.protocol().name()).toList().toString()))));
        }
        if (!definition.requiredCapabilities().isEmpty() && model.interfaces().stream().noneMatch(value ->
                value.capabilities().containsAll(definition.requiredCapabilities()))) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.INTERFACE_PROTOCOL,
                    DesktopValidationStatus.INCOMPATIBLE, "INTERFACE_CAPABILITY_MISSING",
                    "The component does not provide the slot's required capabilities", Optional.of(definition.key()),
                    Optional.of(assignment.instance().id()), List.of(
                            DesktopDiagnosticValue.text("required", definition.requiredCapabilities().toString()))));
        }
        if (definition.requiredLanes().isPresent()) {
            List<HardwarePortProfile> ports = assignment.component().ports();
            boolean anyLanes = ports.stream().anyMatch(port -> port.lanes().isPresent());
            if (!anyLanes) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.INTERFACE_PROTOCOL,
                        DesktopValidationStatus.INSUFFICIENT_INFORMATION, "LANE_COUNT_UNKNOWN",
                        "The slot lane requirement cannot be evaluated", Optional.of(definition.key()),
                        Optional.of(assignment.instance().id()), List.of()));
            } else if (ports.stream().map(HardwarePortProfile::lanes).filter(OptionalInt::isPresent)
                    .mapToInt(OptionalInt::getAsInt).noneMatch(lanes -> lanes >= definition.requiredLanes().getAsInt())) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.INTERFACE_PROTOCOL,
                        DesktopValidationStatus.INCOMPATIBLE, "LANE_COUNT_INSUFFICIENT", "The component has insufficient lanes",
                        Optional.of(definition.key()), Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.number("required", definition.requiredLanes().getAsInt(), "lanes"))));
            }
        }
    }

    private void validateElectricalSlot(DesktopSlotDefinition definition, DesktopComponentAssignment assignment,
                                        HardwareModel model, List<DesktopDiagnostic> diagnostics) {
        if (definition.electrical().isEmpty()) {
            return;
        }
        DesktopElectricalRequirements requirements = definition.electrical().orElseThrow();
        if (requirements.voltage().isPresent()) {
            if (model.electrical().voltageVolts().isEmpty()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                        DesktopValidationStatus.INSUFFICIENT_INFORMATION, "VOLTAGE_METADATA_MISSING",
                        "The power component does not define its voltage", Optional.of(definition.key()),
                        Optional.of(assignment.instance().id()), List.of()));
            } else if (java.math.BigDecimal.valueOf(model.electrical().voltageVolts().getAsDouble()).compareTo(
                    requirements.voltage().orElseThrow().value()) != 0) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                        DesktopValidationStatus.INCOMPATIBLE, "VOLTAGE_MISMATCH",
                        "The power component voltage does not match the slot", Optional.of(definition.key()),
                        Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.number("required", requirements.voltage().orElseThrow().value().doubleValue(), "V"),
                                DesktopDiagnosticValue.number("actual", model.electrical().voltageVolts().getAsDouble(), "V"))));
            }
        }
        if (!requirements.connectors().isEmpty()) {
            if (model.electrical().powerConnectors().isEmpty()) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                        DesktopValidationStatus.INSUFFICIENT_INFORMATION, "POWER_CONNECTOR_METADATA_MISSING",
                        "The power component does not define its connectors", Optional.of(definition.key()),
                        Optional.of(assignment.instance().id()), List.of()));
            } else if (requirements.connectors().stream().noneMatch(model.electrical().powerConnectors()::contains)) {
                diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                        DesktopValidationStatus.INCOMPATIBLE, "POWER_CONNECTOR_MISMATCH",
                        "The power component connector is not supported by the slot", Optional.of(definition.key()),
                        Optional.of(assignment.instance().id()), List.of(
                                DesktopDiagnosticValue.text("required", requirements.connectors().toString()),
                                DesktopDiagnosticValue.text("actual", model.electrical().powerConnectors().toString()))));
            }
        }
        OptionalDouble capacity = OptionalDouble.empty();
        if (model.performance() instanceof HardwarePowerPerformance power && power.maximumOutputWatts() > 0) {
            capacity = OptionalDouble.of(power.maximumOutputWatts());
        } else if (model.electrical().maximumPowerWatts().isPresent()) {
            capacity = model.electrical().maximumPowerWatts();
        }
        if ((requirements.minimumCapacity().isPresent() || requirements.maximumCapacity().isPresent()) && capacity.isEmpty()) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                    DesktopValidationStatus.INSUFFICIENT_INFORMATION, "POWER_CAPACITY_UNKNOWN",
                    "The power component capacity is unknown", Optional.of(definition.key()),
                    Optional.of(assignment.instance().id()), List.of()));
            return;
        }
        if (requirements.minimumCapacity().isPresent() && capacity.isPresent()
                && java.math.BigDecimal.valueOf(capacity.getAsDouble()).compareTo(
                requirements.minimumCapacity().orElseThrow().value()) < 0) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                    DesktopValidationStatus.INCOMPATIBLE, "INSUFFICIENT_POWER_CAPACITY",
                    "The power component is below the slot's minimum capacity", Optional.of(definition.key()),
                    Optional.of(assignment.instance().id()), List.of(
                            DesktopDiagnosticValue.number("required", requirements.minimumCapacity().orElseThrow().value().doubleValue(), "W"),
                            DesktopDiagnosticValue.number("actual", capacity.getAsDouble(), "W"))));
        }
        if (requirements.maximumCapacity().isPresent() && capacity.isPresent()
                && java.math.BigDecimal.valueOf(capacity.getAsDouble()).compareTo(
                requirements.maximumCapacity().orElseThrow().value()) > 0) {
            diagnostics.add(DesktopDiagnostic.of(DesktopValidationDimension.ELECTRICAL,
                    DesktopValidationStatus.INCOMPATIBLE, "POWER_CAPACITY_EXCEEDS_LIMIT",
                    "The power component exceeds the slot's capacity limit", Optional.of(definition.key()),
                    Optional.of(assignment.instance().id()), List.of(
                            DesktopDiagnosticValue.number("maximum", requirements.maximumCapacity().orElseThrow().value().doubleValue(), "W"),
                            DesktopDiagnosticValue.number("actual", capacity.getAsDouble(), "W"))));
        }
    }

    private DesktopDiagnostic convert(HardwareCompatibilityDiagnostic diagnostic, HardwareCompatibilityResult existing,
                                      DesktopComputer computer, DesktopPlatformDefinition platform) {
        DesktopValidationDimension dimension = DesktopValidationDimension.from(diagnostic.dimension());
        DesktopValidationStatus status = mapDiagnosticStatus(diagnostic, existing.status(diagnostic.dimension()));
        Optional<UUID> componentId = diagnostic.components().stream().map(HardwareCompatibilityDiagnostic.ComponentRef::instanceId)
                .flatMap(Optional::stream).findFirst();
        Optional<DesktopSlotKey> slot = componentId.flatMap(computer::findComponent).map(DesktopComponentAssignment::slot);
        if (slot.isEmpty()) {
            slot = diagnostic.values().stream().filter(value -> value.name().equals("slot")).findFirst()
                    .flatMap(value -> platform.slots().stream().filter(candidate -> candidate.assignment().id().equals(value.value()))
                            .map(DesktopSlotDefinition::key).findFirst());
        }
        List<DesktopDiagnosticValue> values = diagnostic.values().stream()
                .map(value -> new DesktopDiagnosticValue(value.name(), value.value(), value.unit())).toList();
        return DesktopDiagnostic.of(dimension, status, diagnostic.code(), diagnostic.message(), slot, componentId, values);
    }

    private DesktopValidationStatus mapDiagnosticStatus(HardwareCompatibilityDiagnostic diagnostic,
                                                         HardwareCompatibilityStatus dimensionStatus) {
        String code = diagnostic.code();
        if (code.equals("CONFIGURATION_EMPTY") || code.equals("MISSING_REQUIRED_COMPONENT")
                || code.equals("POWER_CONNECTION_MISSING")) {
            return DesktopValidationStatus.INCOMPLETE;
        }
        if (code.equals("FIRMWARE_UPDATE_REQUIRED")) {
            return DesktopValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION;
        }
        if (code.equals("BOOT_PROTOCOL_UNKNOWN")) {
            return DesktopValidationStatus.INCOMPATIBLE;
        }
        if (code.contains("UNKNOWN") || code.endsWith("METADATA_MISSING")
                || code.equals("NO_COMPATIBILITY_RULE") || code.equals("RULE_EVALUATION_FAILED")) {
            return DesktopValidationStatus.INSUFFICIENT_INFORMATION;
        }
        return switch (dimensionStatus) {
            case COMPATIBLE -> DesktopValidationStatus.COMPATIBLE;
            case COMPATIBLE_WITH_LIMITATIONS -> DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS;
            case INSUFFICIENT_INFORMATION -> DesktopValidationStatus.INSUFFICIENT_INFORMATION;
            case REQUIRES_FIRMWARE_OR_CONFIGURATION -> DesktopValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION;
            case INCOMPATIBLE -> DesktopValidationStatus.INCOMPATIBLE;
        };
    }

    private DesktopValidationStatus mapStatus(HardwareCompatibilityStatus status) {
        return switch (status) {
            case COMPATIBLE -> DesktopValidationStatus.COMPATIBLE;
            case COMPATIBLE_WITH_LIMITATIONS -> DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS;
            case INSUFFICIENT_INFORMATION -> DesktopValidationStatus.INSUFFICIENT_INFORMATION;
            case REQUIRES_FIRMWARE_OR_CONFIGURATION -> DesktopValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION;
            case INCOMPATIBLE -> DesktopValidationStatus.INCOMPATIBLE;
        };
    }

    private DesktopValidationResult desktopResult(List<DesktopDiagnostic> diagnostics,
                                                   List<HardwareCompatibilityNegotiation> negotiations,
                                                   Map<DesktopValidationDimension, DesktopValidationStatus> base) {
        return DesktopValidationResult.of(diagnostics, negotiations, base);
    }

    private DesktopValidationResult bounded(DesktopValidationResult result) {
        if (result.diagnostics().size() <= DesktopLimits.MAX_DIAGNOSTICS) {
            return result;
        }
        List<DesktopDiagnostic> sorted = new ArrayList<>(result.diagnostics());
        sorted.sort(Comparator.comparing((DesktopDiagnostic value) -> value.dimension().ordinal())
                .thenComparing(DesktopDiagnostic::code).thenComparing(DesktopDiagnostic::message));
        List<DesktopDiagnostic> kept = new ArrayList<>(sorted.subList(0, DesktopLimits.MAX_DIAGNOSTICS - 1));
        kept.add(DesktopDiagnostic.of(DesktopValidationDimension.CONFIGURATION,
                DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS, "DIAGNOSTIC_LIMIT_EXCEEDED",
                "Desktop diagnostics were truncated at the configured bound"));
        return DesktopValidationResult.of(kept, result.negotiations(), result.dimensions());
    }
}
