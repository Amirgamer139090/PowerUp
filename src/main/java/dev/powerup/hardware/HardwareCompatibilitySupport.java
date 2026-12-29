package dev.powerup.hardware;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

final class HardwareCompatibilitySupport {
    static final BigDecimal MAX_POWER_WATTS = BigDecimal.valueOf(1_000_000_000L);

    private HardwareCompatibilitySupport() {
    }

    record ResolvedComponent(Optional<HardwareModel> model, HardwareModelReferenceStatus status, String diagnostic) {
    }

    static ResolvedComponent resolve(HardwareModelRegistry registry, HardwareComponentInstance instance) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(instance, "instance");
        HardwareModelResolution resolution = registry.resolve(instance.modelKey());
        if (resolution.model().isPresent()) {
            return new ResolvedComponent(resolution.model(), resolution.status(), resolution.diagnostic());
        }
        if (instance.model().isPresent()) {
            HardwareModel model = instance.model().orElseThrow();
            return new ResolvedComponent(Optional.of(model),
                    model.obsolete() ? HardwareModelReferenceStatus.OBSOLETE_REVISION : HardwareModelReferenceStatus.RESOLVED,
                    model.obsolete() ? "Model revision is obsolete" : "");
        }
        return new ResolvedComponent(Optional.empty(), resolution.status(), resolution.diagnostic());
    }

    static HardwareModelResolution resolution(HardwareModelRegistry registry, HardwareComponentInstance instance) {
        ResolvedComponent resolved = resolve(registry, instance);
        return new HardwareModelResolution(resolved.status(), resolved.model(), resolved.diagnostic());
    }

    static List<HardwareComponentInstance> pairOrConfigurationInstances(HardwareCompatibilityRuleInput input) {
        if (input.configuration().isPresent()) {
            return input.configuration().orElseThrow().components().stream()
                    .map(HardwareConfigurationComponent::instance).toList();
        }
        List<HardwareComponentInstance> result = new ArrayList<>();
        input.left().ifPresent(result::add);
        input.right().ifPresent(result::add);
        return List.copyOf(result);
    }

    static Optional<HardwarePortProfile> port(HardwareCompatibilityRuleInput input, HardwareComponentPortRef ref) {
        return input.configuration().flatMap(configuration -> configuration.components().stream()
                .filter(value -> value.instance().id().equals(ref.componentId())).findFirst()
                .flatMap(value -> value.ports().stream().filter(port -> port.id().equals(ref.portId())).findFirst()));
    }

    static Optional<HardwarePowerPortProfile> powerPort(HardwareCompatibilityRuleInput input,
                                                         HardwareComponentPortRef ref) {
        return input.configuration().flatMap(configuration -> configuration.components().stream()
                .filter(value -> value.instance().id().equals(ref.componentId())).findFirst()
                .flatMap(value -> value.powerPorts().stream().filter(port -> port.id().equals(ref.portId())).findFirst()));
    }

    static HardwareCompatibilityDiagnostic diagnostic(HardwareCompatibilityDimension dimension, String code,
                                                       String message, List<HardwareComponentInstance> instances,
                                                       List<HardwareCompatibilityDiagnostic.Value> values) {
        return HardwareCompatibilityDiagnostic.of(dimension, code, message, instances, values);
    }

    static HardwareCompatibilityDiagnostic diagnostic(HardwareCompatibilityDimension dimension, String code,
                                                       String message, HardwareComponentInstance instance) {
        return HardwareCompatibilityDiagnostic.of(dimension, code, message, instance);
    }

    static HardwareCompatibilityDiagnostic diagnostic(HardwareCompatibilityDimension dimension, String code,
                                                       String message, List<HardwareComponentInstance> instances) {
        return HardwareCompatibilityDiagnostic.of(dimension, code, message, instances, List.of());
    }

    static HardwareCompatibilityDiagnostic diagnostic(HardwareCompatibilityDimension dimension, String code,
                                                       String message, HardwareComponentInstance instance,
                                                       List<HardwareCompatibilityDiagnostic.Value> values) {
        return HardwareCompatibilityDiagnostic.of(dimension, code, message, List.of(instance), values);
    }

    static Set<String> provided(HardwareModel model, HardwareCompatibilityRequirement.Type type) {
        Set<String> result = new TreeSet<>();
        switch (type) {
            case SOCKET -> model.physical().socketRequirements().stream().filter(value -> value != HardwarePhysicalSpec.SocketType.NONE)
                    .map(Enum::name).forEach(result::add);
            case SLOT -> model.physical().mountingRequirements().stream().filter(value -> value != HardwarePhysicalSpec.MountType.NONE)
                    .map(Enum::name).forEach(result::add);
            case FORM_FACTOR -> result.add(model.physical().formFactor().name());
            case POWER_CONNECTOR -> model.electrical().powerConnectors().stream()
                    .filter(value -> value != HardwareElectricalSpec.PowerConnectorType.NONE).map(Enum::name)
                    .forEach(result::add);
            case PROTOCOL -> model.interfaces().stream().map(value -> value.protocol().name()).forEach(result::add);
            default -> {
            }
        }
        model.compatibilityRequirements().stream().filter(value -> value.type() == type)
                .map(HardwareCompatibilityRequirement::target).forEach(result::add);
        return Collections.unmodifiableSet(new LinkedHashSet<>(result));
    }

    static List<HardwareCompatibilityRequirement> requirements(HardwareModel model,
                                                                HardwareCompatibilityRequirement.Type type) {
        return model.compatibilityRequirements().stream().filter(value -> value.type() == type).toList();
    }

    static boolean isMotherboard(HardwareModel model) {
        return model.subtype() == HardwareSubtype.MOTHERBOARD;
    }

    static boolean isCase(HardwareModel model) {
        return model.subtype() == HardwareSubtype.CASE_CHASSIS || model.subtype() == HardwareSubtype.LAPTOP_CHASSIS
                || model.subtype() == HardwareSubtype.SERVER_CHASSIS_BACKPLANE;
    }

    static boolean isGpu(HardwareModel model) {
        return model.subtype() == HardwareSubtype.GPU;
    }

    static boolean isProcessor(HardwareModel model) {
        return model.subtype() == HardwareSubtype.CPU || model.subtype() == HardwareSubtype.GPU
                || model.subtype() == HardwareSubtype.MICROCONTROLLER;
    }

    static boolean isMemory(HardwareModel model) {
        return model.category() == HardwareCategory.MEMORY;
    }

    static boolean isStorage(HardwareModel model) {
        return model.category() == HardwareCategory.STORAGE;
    }

    static boolean isCooling(HardwareModel model) {
        return model.category() == HardwareCategory.COOLING;
    }

    static boolean isExpansion(HardwareModel model) {
        return model.category() == HardwareCategory.CONNECTIVITY_EXPANSION;
    }

    static boolean isPowerSource(HardwareModel model) {
        return model.subtype() == HardwareSubtype.PSU || model.subtype() == HardwareSubtype.BATTERY
                || model.subtype() == HardwareSubtype.POWER_CONTROLLER;
    }

    static boolean isActiveRole(HardwareComponentRole role) {
        return role == HardwareComponentRole.CPU || role == HardwareComponentRole.GPU || role == HardwareComponentRole.MEMORY
                || role == HardwareComponentRole.STORAGE || role == HardwareComponentRole.COOLING
                || role == HardwareComponentRole.EXPANSION || role == HardwareComponentRole.CONTROLLER
                || role == HardwareComponentRole.PERIPHERAL;
    }

    static boolean isPowerSourceRole(HardwareComponentRole role) {
        return role == HardwareComponentRole.PSU || role == HardwareComponentRole.BATTERY
                || role == HardwareComponentRole.POWER_CONTROLLER;
    }

    static boolean isExplicitZeroDemandRole(HardwareComponentRole role) {
        return role == HardwareComponentRole.CASE || isPowerSourceRole(role);
    }

    static HardwareComponentRole roleOf(HardwareModel model) {
        return switch (model.category()) {
            case PROCESSING -> model.subtype() == HardwareSubtype.GPU ? HardwareComponentRole.GPU : HardwareComponentRole.CPU;
            case MEMORY -> HardwareComponentRole.MEMORY;
            case STORAGE -> HardwareComponentRole.STORAGE;
            case POWER -> switch (model.subtype()) {
                case PSU -> HardwareComponentRole.PSU;
                case BATTERY -> HardwareComponentRole.BATTERY;
                case POWER_CONTROLLER -> HardwareComponentRole.POWER_CONTROLLER;
                default -> HardwareComponentRole.OTHER;
            };
            case COOLING -> HardwareComponentRole.COOLING;
            case CONNECTIVITY_EXPANSION -> HardwareComponentRole.EXPANSION;
            case PLATFORM -> isCase(model) ? HardwareComponentRole.CASE : HardwareComponentRole.MOTHERBOARD;
            case PERIPHERAL -> HardwareComponentRole.PERIPHERAL;
        };
    }

    static boolean physicalRelationship(HardwareModel first, HardwareModel second) {
        if (isMotherboard(first) && (isProcessor(second) || isMemory(second) || isStorage(second) || isCooling(second)
                || isExpansion(second)) || isMotherboard(second) && (isProcessor(first) || isMemory(first)
                || isStorage(first) || isCooling(first) || isExpansion(first))) {
            return true;
        }
        if (isCase(first) && (isMotherboard(second) || isStorage(second) || isCooling(second) || isExpansion(second) || isGpu(second))
                || isCase(second) && (isMotherboard(first) || isStorage(first) || isCooling(first) || isExpansion(first) || isGpu(first))) {
            return true;
        }
        if (first.subtype() == HardwareSubtype.SERVER_CHASSIS_BACKPLANE && isStorage(second)
                || second.subtype() == HardwareSubtype.SERVER_CHASSIS_BACKPLANE && isStorage(first)) {
            return true;
        }
        for (HardwareCompatibilityRequirement.Type type : List.of(HardwareCompatibilityRequirement.Type.SOCKET,
                HardwareCompatibilityRequirement.Type.SLOT, HardwareCompatibilityRequirement.Type.FORM_FACTOR)) {
            Set<String> firstProvided = provided(first, type);
            Set<String> secondProvided = provided(second, type);
            if (!firstProvided.isEmpty() && !secondProvided.isEmpty()
                    && firstProvided.stream().anyMatch(secondProvided::contains)) {
                return true;
            }
        }
        return false;
    }

    static BigDecimal decimal(double value) {
        return BigDecimal.valueOf(value);
    }

    static BigDecimal sum(Collection<BigDecimal> values) {
        BigDecimal result = BigDecimal.ZERO;
        for (BigDecimal value : values) {
            result = result.add(value);
        }
        return result;
    }

    static BigDecimal multiply(BigDecimal first, BigDecimal second) {
        return first.multiply(second);
    }

    static HardwareCompatibilityDiagnostic.Value powerValue(String name, BigDecimal value) {
        return new HardwareCompatibilityDiagnostic.Value(name, value.stripTrailingZeros().toPlainString(), "W");
    }

    static HardwareCompatibilityDiagnostic.Value numberValue(String name, BigDecimal value, String unit) {
        return new HardwareCompatibilityDiagnostic.Value(name, value.stripTrailingZeros().toPlainString(), unit);
    }

    static HardwareCompatibilityStatus stronger(HardwareCompatibilityStatus current, HardwareCompatibilityStatus candidate) {
        return candidate.severity() > current.severity() ? candidate : current;
    }
}
