package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ConfigurationCompatibilityRule implements HardwareCompatibilityRule {
    private static final HardwareCompatibilityDimension DIMENSION = HardwareCompatibilityDimension.CONFIGURATION;

    @Override
    public String id() {
        return "configuration-compatibility-v1";
    }

    @Override
    public HardwareCompatibilityDimension dimension() {
        return DIMENSION;
    }

    @Override
    public HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input) {
        HardwareCompatibilityAssessment assessment = new HardwareCompatibilityAssessment(DIMENSION);
        if (input.configuration().isPresent()) {
            evaluateConfiguration(input.configuration().orElseThrow(), assessment);
        }
        return assessment.outcome();
    }

    private void evaluateConfiguration(HardwareConfiguration configuration,
                                       HardwareCompatibilityAssessment assessment) {
        if (configuration.components().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "CONFIGURATION_EMPTY",
                            "The proposed configuration contains no components", List.of()));
        }
        evaluateComponents(configuration, assessment);
        evaluateSlots(configuration, assessment);
        evaluateConnections(configuration, assessment);
        evaluateRequiredRoles(configuration, assessment);
    }

    private void evaluateComponents(HardwareConfiguration configuration,
                                    HardwareCompatibilityAssessment assessment) {
        Map<UUID, List<HardwareConfigurationComponent>> byId = new HashMap<>();
        for (HardwareConfigurationComponent component : configuration.components()) {
            byId.computeIfAbsent(component.instance().id(), ignored -> new ArrayList<>()).add(component);
            if (component.instance().referenceStatus() == HardwareModelReferenceStatus.RESOLVED
                    && component.instance().condition() <= 0) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "NON_OPERATIONAL_COMPONENT",
                                "A configured component has no remaining condition", component.instance()));
            }
            Set<String> ports = new HashSet<>();
            for (HardwarePortProfile port : component.ports()) {
                if (!ports.add(port.id())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_PORT_IDENTIFIER",
                                    "A component declares the same interface port more than once", component.instance(),
                                    List.of(HardwareCompatibilityDiagnostic.Value.text("port", port.id()))));
                }
                if (!port.specification().capabilities().containsAll(port.requiredCapabilities())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "PORT_CAPABILITY_MISSING",
                                    "A port requires capabilities that its specification does not provide", component.instance()));
                }
                if (port.lanes().isPresent() && port.requiredLanes().isPresent()
                        && port.requiredLanes().getAsInt() > port.lanes().getAsInt()) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "LANE_COUNT_INSUFFICIENT",
                                    "A port requires more lanes than it provides", component.instance()));
                }
            }
            Set<String> powerPorts = new HashSet<>();
            for (HardwarePowerPortProfile port : component.powerPorts()) {
                if (!powerPorts.add(port.id())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_PORT_IDENTIFIER",
                                    "A component declares the same power port more than once", component.instance()));
                }
            }
            if (component.powerDemandWatts().isPresent() && component.peakPowerDemandWatts().isPresent()
                    && component.peakPowerDemandWatts().getAsDouble() < component.powerDemandWatts().getAsDouble()) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INVALID_POWER_DEMAND",
                                "Peak power demand is lower than normal demand", component.instance()));
            }
        }
        for (List<HardwareConfigurationComponent> duplicates : byId.values()) {
            if (duplicates.size() > 1) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_COMPONENT_INSTANCE",
                                "The same component instance appears more than once", duplicates.get(0).instance()));
            }
        }
    }

    private void evaluateSlots(HardwareConfiguration configuration,
                               HardwareCompatibilityAssessment assessment) {
        Map<String, List<SlotUse>> slots = new HashMap<>();
        for (HardwareConfigurationComponent component : configuration.components()) {
            Set<String> ownSlots = new HashSet<>();
            for (HardwareSlotAssignment slot : component.slots()) {
                if (!ownSlots.add(slot.id())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_SLOT_ASSIGNMENT",
                                    "A component is assigned to the same slot more than once", component.instance()));
                }
                slots.computeIfAbsent(slot.id(), ignored -> new ArrayList<>()).add(new SlotUse(component, slot));
            }
        }
        for (List<SlotUse> uses : slots.values()) {
            if (uses.size() < 2 && uses.get(0).slot.capacity() > 0) {
                continue;
            }
            SlotUse first = uses.get(0);
            boolean exclusive = uses.stream().anyMatch(use -> use.slot.exclusive());
            if (exclusive && uses.size() > 1) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "EXCLUSIVE_SLOT_CONFLICT",
                                "Multiple components occupy one exclusive slot", uses.stream().map(use -> use.component.instance()).toList(),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("slot", first.slot.id()))));
            }
            int capacity = first.slot.capacity();
            if (uses.stream().anyMatch(use -> use.slot.capacity() != capacity)) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INCONSISTENT_SLOT_CAPACITY",
                                "The same slot has conflicting capacity metadata", uses.stream().map(use -> use.component.instance()).toList()));
            }
            if (uses.size() > capacity) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "SLOT_OVERCOMMITMENT",
                                "The slot assignment count exceeds its capacity", uses.stream().map(use -> use.component.instance()).toList(),
                                List.of(HardwareCompatibilityDiagnostic.Value.number("capacity", capacity, "slots"),
                                        HardwareCompatibilityDiagnostic.Value.number("assigned", uses.size(), "components"))));
            }
        }
    }

    private void evaluateConnections(HardwareConfiguration configuration,
                                     HardwareCompatibilityAssessment assessment) {
        Set<String> connectionIds = new HashSet<>();
        for (HardwareConfigurationConnection connection : configuration.connections()) {
            if (!connectionIds.add(connection.id())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_CONNECTION_IDENTIFIER",
                                "A connection identifier is used more than once", List.of()));
            }
            if (connection.from().equals(connection.to())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "SELF_CONNECTION",
                                "A connection cannot reference the same endpoint twice", List.of()));
            }
            if (!endpointExists(configuration, connection.from()) || !endpointExists(configuration, connection.to())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "CONNECTION_ENDPOINT_MISSING",
                                "An interface connection refers to a missing component or port", List.of()));
            }
        }
        Map<HardwareComponentPortRef, String> dataEndpoints = new HashMap<>();
        for (HardwareConfigurationConnection connection : configuration.connections()) {
            for (HardwareComponentPortRef endpoint : List.of(connection.from(), connection.to())) {
                String previous = dataEndpoints.putIfAbsent(endpoint, connection.id());
                if (previous != null) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_CONNECTION_ENDPOINT",
                                    "An interface port is assigned to multiple connections", List.of(),
                                    List.of(HardwareCompatibilityDiagnostic.Value.text("port", endpoint.portId()))));
                }
            }
        }
        Set<HardwareComponentPortRef> powerTargets = new HashSet<>();
        for (HardwarePowerConnection connection : configuration.powerConnections()) {
            if (!connectionIds.add(connection.id())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_CONNECTION_IDENTIFIER",
                                "A connection identifier is used more than once", List.of()));
            }
            if (!endpointExists(configuration, connection.from()) || !endpointExists(configuration, connection.to())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTION_ENDPOINT_MISSING",
                                "A power connection refers to a missing component or port", List.of()));
            }
            if (!powerTargets.add(connection.to())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "DUPLICATE_POWER_CONNECTION",
                                "A load power port has multiple power connections", List.of()));
            }
        }
    }

    private boolean endpointExists(HardwareConfiguration configuration, HardwareComponentPortRef ref) {
        return configuration.components().stream().anyMatch(component -> component.instance().id().equals(ref.componentId())
                && (component.ports().stream().anyMatch(port -> port.id().equals(ref.portId()))
                || component.powerPorts().stream().anyMatch(port -> port.id().equals(ref.portId()))));
    }

    private void evaluateRequiredRoles(HardwareConfiguration configuration,
                                       HardwareCompatibilityAssessment assessment) {
        Set<HardwareComponentRole> missing = configuration.requiredRoles().isEmpty()
                ? EnumSet.noneOf(HardwareComponentRole.class) : EnumSet.copyOf(configuration.requiredRoles());
        configuration.components().forEach(component -> missing.remove(component.role()));
        for (HardwareComponentRole role : missing) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "MISSING_REQUIRED_COMPONENT",
                            "The configuration does not contain a required component role", List.of(),
                            List.of(HardwareCompatibilityDiagnostic.Value.text("role", role.name()))));
        }
    }

    private record SlotUse(HardwareConfigurationComponent component, HardwareSlotAssignment slot) {
    }
}
