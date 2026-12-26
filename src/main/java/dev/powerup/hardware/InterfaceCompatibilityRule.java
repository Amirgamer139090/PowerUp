package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;

public final class InterfaceCompatibilityRule implements HardwareCompatibilityRule {
    private static final HardwareCompatibilityDimension DIMENSION = HardwareCompatibilityDimension.INTERFACE_PROTOCOL;

    @Override
    public String id() {
        return "interface-compatibility-v1";
    }

    @Override
    public HardwareCompatibilityDimension dimension() {
        return DIMENSION;
    }

    @Override
    public HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input) {
        HardwareCompatibilityAssessment assessment = new HardwareCompatibilityAssessment(DIMENSION);
        if (input.configuration().isPresent()) {
            evaluateConfiguration(input, assessment);
        } else {
            evaluatePair(input, assessment);
        }
        return assessment.outcome();
    }

    private void evaluatePair(HardwareCompatibilityRuleInput input, HardwareCompatibilityAssessment assessment) {
        Optional<HardwareModel> left = input.leftModel();
        Optional<HardwareModel> right = input.rightModel();
        if (left.isEmpty() || right.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_METADATA_MISSING",
                            "Interface model metadata is unavailable", input.left().stream().toList()));
            return;
        }
        HardwareModel first = left.orElseThrow();
        HardwareModel second = right.orElseThrow();
        if (first.interfaces().isEmpty() && second.interfaces().isEmpty()) {
            if (hasProtocolRequirements(first) || hasProtocolRequirements(second)) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_METADATA_MISSING",
                                "Protocol requirements exist but interface metadata is empty", List.of(input.left().orElseThrow(),
                                input.right().orElseThrow())));
            }
            return;
        }
        if (first.interfaces().isEmpty() || second.interfaces().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_METADATA_MISSING",
                            "One component does not define its interfaces", List.of(input.left().orElseThrow(),
                            input.right().orElseThrow())));
            return;
        }
        evaluateProtocolRequirements(first, second, input.left().orElseThrow(), input.right().orElseThrow(), assessment);
        evaluateProtocolRequirements(second, first, input.right().orElseThrow(), input.left().orElseThrow(), assessment);
        List<Candidate> candidates = new ArrayList<>();
        for (HardwareInterfaceSpec firstInterface : first.interfaces()) {
            for (HardwareInterfaceSpec secondInterface : second.interfaces()) {
                Set<HardwareInterfaceSpec.Capability> required = java.util.EnumSet.noneOf(HardwareInterfaceSpec.Capability.class);
                required.addAll(firstInterface.capabilities());
                required.addAll(secondInterface.capabilities());
                candidates.add(candidate("pair", firstInterface, secondInterface, required, OptionalInt.empty(),
                        OptionalInt.empty(), OptionalInt.empty(), OptionalInt.empty(),
                        List.of(input.left().orElseThrow(), input.right().orElseThrow()), true));
            }
        }
        applyBest(input.left().orElseThrow(), input.right().orElseThrow(), candidates, assessment);
    }

    private void evaluateConfiguration(HardwareCompatibilityRuleInput input,
                                       HardwareCompatibilityAssessment assessment) {
        HardwareConfiguration configuration = input.configuration().orElseThrow();
        for (HardwareConfigurationConnection connection : configuration.connections()) {
            Optional<HardwarePortProfile> from = input.port(connection.from());
            Optional<HardwarePortProfile> to = input.port(connection.to());
            Optional<HardwareConfigurationComponent> fromComponent = input.configurationComponent(connection.from().componentId());
            Optional<HardwareConfigurationComponent> toComponent = input.configurationComponent(connection.to().componentId());
            if (from.isEmpty() || to.isEmpty() || fromComponent.isEmpty() || toComponent.isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "CONNECTION_ENDPOINT_MISSING",
                                "An interface connection refers to a missing component or port", List.of()));
                continue;
            }
            HardwarePortProfile first = from.orElseThrow();
            HardwarePortProfile second = to.orElseThrow();
            List<HardwareComponentInstance> instances = List.of(fromComponent.orElseThrow().instance(),
                    toComponent.orElseThrow().instance());
            if (connection.kind() == HardwareConnectionKind.DATA
                    && (first.specification().type() == HardwareInterfaceSpec.Type.POWER
                    || second.specification().type() == HardwareInterfaceSpec.Type.POWER)) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "UNSUPPORTED_CONNECTION",
                                "A power interface cannot be used as a data connection", instances));
                continue;
            }
            HardwareModel firstModel = input.resolve(
                    fromComponent.orElseThrow().instance()).model().orElse(null);
            HardwareModel secondModel = input.resolve(
                    toComponent.orElseThrow().instance()).model().orElse(null);
            if (firstModel == null || secondModel == null) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_METADATA_MISSING",
                                "An interface endpoint has no resolved model", instances));
                continue;
            }
            if (firstModel.interfaces().isEmpty() || secondModel.interfaces().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_METADATA_MISSING",
                                "A component model does not define interface metadata", instances));
                continue;
            }
            if (!supportsPort(firstModel, first.specification()) || !supportsPort(secondModel, second.specification())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_NOT_SUPPORTED",
                                "A component model does not support its configured port", instances));
                continue;
            }
            evaluateProtocolRequirements(firstModel, secondModel, fromComponent.orElseThrow().instance(),
                    toComponent.orElseThrow().instance(), assessment);
            evaluateProtocolRequirements(secondModel, firstModel, toComponent.orElseThrow().instance(),
                    fromComponent.orElseThrow().instance(), assessment);
            if (!first.specification().capabilities().containsAll(first.requiredCapabilities())
                    || !second.specification().capabilities().containsAll(second.requiredCapabilities())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "PORT_CAPABILITY_MISSING",
                                "A configured port does not provide its required capabilities", instances));
                continue;
            }
            Set<HardwareInterfaceSpec.Capability> required = java.util.EnumSet.noneOf(HardwareInterfaceSpec.Capability.class);
            required.addAll(first.requiredCapabilities());
            required.addAll(second.requiredCapabilities());
            Candidate candidate = candidate(connection.id(), first.specification(), second.specification(), required,
                    first.lanes(), second.lanes(), first.requiredLanes(), second.requiredLanes(), instances, false);
            applyBest(fromComponent.orElseThrow().instance(), toComponent.orElseThrow().instance(),
                    new ArrayList<>(List.of(candidate)), assessment);
        }
    }

    private boolean hasProtocolRequirements(HardwareModel model) {
        return !HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.PROTOCOL).isEmpty();
    }

    private void evaluateProtocolRequirements(HardwareModel source, HardwareModel target,
                                               HardwareComponentInstance sourceInstance,
                                               HardwareComponentInstance targetInstance,
                                               HardwareCompatibilityAssessment assessment) {
        for (HardwareCompatibilityRequirement requirement
                : HardwareCompatibilitySupport.requirements(source, HardwareCompatibilityRequirement.Type.PROTOCOL)) {
            HardwareInterfaceSpec.Protocol requiredProtocol;
            try {
                requiredProtocol = HardwareInterfaceSpec.Protocol.valueOf(requirement.target());
            } catch (IllegalArgumentException exception) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "PROTOCOL_REQUIREMENT_INVALID",
                                "The protocol requirement is not a recognized typed protocol", List.of(sourceInstance, targetInstance),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
                continue;
            }
            if (target.interfaces().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_METADATA_MISSING",
                                "The target has no interface metadata for a protocol requirement", List.of(sourceInstance, targetInstance)));
                continue;
            }
            boolean matched = false;
            int minimum = Math.max(1, requirement.minimumVersion());
            for (HardwareInterfaceSpec candidate : target.interfaces()) {
                Optional<HardwareProtocolCompatibility.Mode> mode = HardwareProtocolCompatibility.negotiate(
                        candidate.protocol(), candidate.version(), requiredProtocol, minimum);
                if (mode.isEmpty()) {
                    continue;
                }
                if (mode.orElseThrow().version() < minimum
                        || requirement.maximumVersion() > 0 && mode.orElseThrow().version() > requirement.maximumVersion()) {
                    continue;
                }
                matched = true;
            }
            if (!matched) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "PROTOCOL_REQUIREMENT_MISSING",
                                "The target does not support the required protocol generation", List.of(sourceInstance, targetInstance),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
            }
        }
    }

    private boolean supportsPort(HardwareModel model, HardwareInterfaceSpec port) {
        if (model.interfaces().isEmpty()) {
            return true;
        }
        return model.interfaces().stream().anyMatch(interfaceSpec -> interfaceSpec.type() == port.type()
                && interfaceSpec.connectorType() == port.connectorType()
                && HardwareProtocolCompatibility.negotiate(interfaceSpec, port).isPresent());
    }

    private Candidate candidate(String connectionId, HardwareInterfaceSpec first, HardwareInterfaceSpec second,
                                Set<HardwareInterfaceSpec.Capability> requiredCapabilities, OptionalInt firstLanes,
                                OptionalInt secondLanes, OptionalInt firstRequiredLanes, OptionalInt secondRequiredLanes,
                                List<HardwareComponentInstance> instances, boolean directPair) {
        if (first.type() != second.type()) {
            return Candidate.failure("INTERFACE_TYPE_MISMATCH", "Interface types do not match", instances);
        }
        if (first.connectorType() != second.connectorType()) {
            return Candidate.failure("CONNECTOR_MISMATCH", "A connector may fit only with a matching interface type",
                    instances);
        }
        Optional<HardwareProtocolCompatibility.Mode> mode = HardwareProtocolCompatibility.negotiate(first, second);
        if (mode.isEmpty()) {
            return Candidate.failure("PROTOCOL_MISMATCH", "The interface protocols are not compatible", instances);
        }
        if (first.direction() != HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                && second.direction() != HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                && (first.direction() == second.direction()
                || first.direction() == HardwareInterfaceSpec.Direction.INPUT && second.direction() == HardwareInterfaceSpec.Direction.INPUT
                || first.direction() == HardwareInterfaceSpec.Direction.OUTPUT && second.direction() == HardwareInterfaceSpec.Direction.OUTPUT)) {
            return Candidate.failure("INTERFACE_DIRECTION_CONFLICT", "Both interface endpoints have the same direction",
                    instances);
        }
        Set<HardwareInterfaceSpec.Capability> negotiatedCapabilities = java.util.EnumSet.noneOf(HardwareInterfaceSpec.Capability.class);
        negotiatedCapabilities.addAll(first.capabilities());
        negotiatedCapabilities.retainAll(second.capabilities());
        if (!directPair && !negotiatedCapabilities.containsAll(requiredCapabilities)
                || directPair && !negotiatedCapabilities.containsAll(requiredCapabilities)) {
            return Candidate.failure("INTERFACE_CAPABILITY_MISSING", "The link cannot provide a required capability",
                    instances);
        }
        HardwareCompatibilityStatus status = HardwareCompatibilityStatus.COMPATIBLE;
        List<HardwareCompatibilityDiagnostic> diagnostics = new ArrayList<>();
        if (mode.orElseThrow().reduced()) {
            status = HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS;
            diagnostics.add(HardwareCompatibilitySupport.diagnostic(DIMENSION, "PROTOCOL_GENERATION_REDUCED",
                    "The link will operate at a reduced protocol generation", instances,
                    List.of(HardwareCompatibilityDiagnostic.Value.text("protocol", mode.orElseThrow().protocol().name()))));
        }
        OptionalDouble bandwidth = OptionalDouble.empty();
        if (first.bandwidthMegabitsPerSecond().isPresent() && second.bandwidthMegabitsPerSecond().isPresent()) {
            double firstBandwidth = first.bandwidthMegabitsPerSecond().getAsDouble();
            double secondBandwidth = second.bandwidthMegabitsPerSecond().getAsDouble();
            bandwidth = OptionalDouble.of(Math.min(firstBandwidth, secondBandwidth));
            if (bandwidth.getAsDouble() < Math.max(firstBandwidth, secondBandwidth)) {
                status = HardwareCompatibilityStatus.stronger(status, HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS);
                diagnostics.add(HardwareCompatibilitySupport.diagnostic(DIMENSION, "BANDWIDTH_REDUCED",
                        "The link bandwidth is limited by the slower endpoint", instances,
                        List.of(HardwareCompatibilityDiagnostic.Value.number("negotiated", bandwidth.getAsDouble(), "Mbps"))));
            }
        } else {
            status = HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION;
            diagnostics.add(HardwareCompatibilitySupport.diagnostic(DIMENSION, "BANDWIDTH_UNKNOWN",
                    "At least one endpoint does not report bandwidth", instances));
        }
        OptionalInt lanes = OptionalInt.empty();
        if (firstLanes.isPresent() && secondLanes.isPresent()) {
            lanes = OptionalInt.of(Math.min(firstLanes.getAsInt(), secondLanes.getAsInt()));
            int required = Math.max(firstRequiredLanes.orElse(1), secondRequiredLanes.orElse(1));
            if (lanes.getAsInt() < required) {
                return Candidate.failure("LANE_COUNT_INSUFFICIENT", "The link has insufficient lanes", instances);
            }
            if (lanes.getAsInt() < Math.max(firstLanes.getAsInt(), secondLanes.getAsInt())) {
                status = HardwareCompatibilityStatus.stronger(status, HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS);
            }
        } else if (firstLanes.isPresent() || secondLanes.isPresent() || firstRequiredLanes.isPresent()
                || secondRequiredLanes.isPresent()) {
            status = HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION;
            diagnostics.add(HardwareCompatibilitySupport.diagnostic(DIMENSION, "LANE_COUNT_UNKNOWN",
                    "At least one endpoint does not report its lane count", instances));
        }
        int requiredLanes = Math.max(firstRequiredLanes.orElse(1), secondRequiredLanes.orElse(1));
        if (lanes.isPresent() && lanes.getAsInt() < requiredLanes) {
            return Candidate.failure("LANE_COUNT_INSUFFICIENT", "The link has insufficient lanes", instances);
        }
        HardwareInterfaceSpec.Direction direction = first.direction() == HardwareInterfaceSpec.Direction.BIDIRECTIONAL
                ? second.direction() : first.direction();
        HardwareCompatibilityNegotiation negotiation = new HardwareCompatibilityNegotiation(connectionId,
                mode.orElseThrow().protocol(), mode.orElseThrow().version(), bandwidth, lanes, direction,
                negotiatedCapabilities, status);
        return new Candidate(status, diagnostics, List.of(negotiation));
    }

    private void applyBest(HardwareComponentInstance first, HardwareComponentInstance second, List<Candidate> candidates,
                           HardwareCompatibilityAssessment assessment) {
        if (candidates.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_TYPE_MISMATCH",
                            "No common interface type exists", List.of(first, second)));
            return;
        }
        candidates.sort(Comparator.comparingInt((Candidate candidate) -> candidate.status.severity())
                .thenComparing(candidate -> candidate.negotiation().map(value -> value.connectionId()).orElse("")));
        Candidate best = candidates.stream().filter(candidate -> candidate.status != HardwareCompatibilityStatus.INCOMPATIBLE)
                .min(Comparator.comparingInt(candidate -> candidate.status.severity())).orElse(candidates.get(0));
        assessment.add(best.status);
        best.diagnostics.forEach(diagnostic -> assessment.add(best.status, diagnostic));
        best.negotiation.ifPresent(negotiation -> assessment.add(best.status, negotiation));
        if (best.status == HardwareCompatibilityStatus.INCOMPATIBLE && best.diagnostics.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTERFACE_MISMATCH",
                            "The interfaces are incompatible", List.of(first, second)));
        }
    }

    private record Candidate(HardwareCompatibilityStatus status, List<HardwareCompatibilityDiagnostic> diagnostics,
                             Optional<HardwareCompatibilityNegotiation> negotiation) {
        private Candidate(HardwareCompatibilityStatus status, List<HardwareCompatibilityDiagnostic> diagnostics,
                          List<HardwareCompatibilityNegotiation> negotiations) {
            this(status, diagnostics, negotiations.stream().findFirst());
        }

        private static Candidate failure(String code, String message, List<HardwareComponentInstance> instances) {
            return new Candidate(HardwareCompatibilityStatus.INCOMPATIBLE,
                    List.of(HardwareCompatibilitySupport.diagnostic(DIMENSION, code, message, instances)), List.of());
        }
    }
}
