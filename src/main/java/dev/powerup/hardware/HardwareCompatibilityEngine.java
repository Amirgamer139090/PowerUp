package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class HardwareCompatibilityEngine {
    private static final Comparator<HardwareCompatibilityDiagnostic> DIAGNOSTIC_ORDER = Comparator
            .comparing((HardwareCompatibilityDiagnostic value) -> value.dimension().ordinal())
            .thenComparing(HardwareCompatibilityDiagnostic::code)
            .thenComparing(HardwareCompatibilityDiagnostic::message)
            .thenComparing(value -> value.components().toString())
            .thenComparing(value -> value.values().toString());
    private static final Comparator<HardwareCompatibilityNegotiation> NEGOTIATION_ORDER = Comparator
            .comparing(HardwareCompatibilityNegotiation::connectionId)
            .thenComparing(value -> value.protocol().name())
            .thenComparingInt(HardwareCompatibilityNegotiation::version);

    private final HardwareModelRegistry registry;
    private final List<HardwareCompatibilityRule> rules;
    private final HardwareCompatibilityLimits limits;

    public HardwareCompatibilityEngine(HardwareModelRegistry registry) {
        this(registry, HardwareCompatibilityRules.defaults(), HardwareCompatibilityLimits.defaults());
    }

    public HardwareCompatibilityEngine(HardwareModelRegistry registry, List<HardwareCompatibilityRule> rules,
                                       HardwareCompatibilityLimits limits) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.limits = Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(rules, "rules");
        if (rules.size() > limits.maxRules()) {
            throw new IllegalArgumentException("Compatibility rule count exceeds the configured bound");
        }
        Set<String> identifiers = new HashSet<>();
        for (HardwareCompatibilityRule rule : rules) {
            Objects.requireNonNull(rule, "rule");
            if (rule.id() == null || rule.id().isBlank() || !identifiers.add(rule.id())) {
                throw new IllegalArgumentException("Compatibility rule identifiers must be non-blank and unique");
            }
            Objects.requireNonNull(rule.dimension(), "rule dimension");
        }
        this.rules = rules.stream().sorted(Comparator.comparing(HardwareCompatibilityRule::id)).toList();
    }

    public static HardwareCompatibilityEngine withBuiltins() {
        return new HardwareCompatibilityEngine(HardwareModelRegistry.withBuiltins());
    }

    public List<HardwareCompatibilityRule> rules() {
        return rules;
    }

    public HardwareCompatibilityResult evaluatePair(HardwareComponentInstance left, HardwareComponentInstance right) {
        return evaluate(HardwareCompatibilityRuleInput.pair(registry, left, right), false);
    }

    public HardwareCompatibilityResult evaluatePair(HardwareComponentInstance left, HardwareComponentInstance right,
                                                     HardwarePlatformContext platform) {
        return evaluate(HardwareCompatibilityRuleInput.pair(registry, left, right, platform), false);
    }

    public HardwareCompatibilityResult evaluateConfiguration(HardwareConfiguration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        int connections = configuration.connections().size() + configuration.powerConnections().size();
        if (configuration.components().size() > limits.maxComponents() || connections > limits.maxConnections()) {
            HardwareCompatibilityAssessment assessment = new HardwareCompatibilityAssessment(
                    HardwareCompatibilityDimension.CONFIGURATION);
            if (configuration.components().size() > limits.maxComponents()) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(HardwareCompatibilityDimension.CONFIGURATION,
                                "TOO_MANY_COMPONENTS", "The configuration exceeds the component evaluation bound", List.of(),
                                List.of(HardwareCompatibilityDiagnostic.Value.number("limit", limits.maxComponents(), "components"))));
            }
            if (connections > limits.maxConnections()) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(HardwareCompatibilityDimension.CONFIGURATION,
                                "TOO_MANY_CONNECTIONS", "The configuration exceeds the connection evaluation bound", List.of(),
                                List.of(HardwareCompatibilityDiagnostic.Value.number("limit", limits.maxConnections(), "connections"))));
            }
            return ruleLimitResult(assessment.outcome(), true);
        }
        return evaluate(HardwareCompatibilityRuleInput.configuration(registry, configuration), true);
    }

    private HardwareCompatibilityResult evaluate(HardwareCompatibilityRuleInput input, boolean configuration) {
        List<HardwareComponentInstance> instances = HardwareCompatibilitySupport.pairOrConfigurationInstances(input);
        List<HardwareCompatibilityDiagnostic> resolutionDiagnostics = new ArrayList<>();
        HardwareCompatibilityStatus resolutionStatus = HardwareCompatibilityStatus.COMPATIBLE;
        boolean unresolved = false;
        for (HardwareComponentInstance instance : instances) {
            HardwareModelResolution resolved = input.resolve(instance);
            if (resolved.status() == HardwareModelReferenceStatus.RESOLVED) {
                continue;
            }
            unresolved = true;
            HardwareCompatibilityStatus status = resolved.status() == HardwareModelReferenceStatus.OBSOLETE_REVISION
                    ? HardwareCompatibilityStatus.INCOMPATIBLE : HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION;
            resolutionStatus = HardwareCompatibilityStatus.stronger(resolutionStatus, status);
            String code = switch (resolved.status()) {
                case OBSOLETE_REVISION -> "MODEL_OBSOLETE";
                case UNSUPPORTED_REVISION -> "MODEL_UNSUPPORTED_REVISION";
                default -> "MODEL_UNKNOWN";
            };
            resolutionDiagnostics.add(HardwareCompatibilitySupport.diagnostic(
                    configuration ? HardwareCompatibilityDimension.CONFIGURATION : HardwareCompatibilityDimension.PHYSICAL,
                    code, resolved.diagnostic().isBlank() ? "The hardware model reference cannot be resolved" : resolved.diagnostic(),
                    instance));
        }
        if (unresolved) {
            EnumMap<HardwareCompatibilityDimension, HardwareCompatibilityStatus> dimensions = new EnumMap<>(
                    HardwareCompatibilityDimension.class);
            for (HardwareCompatibilityDimension dimension : expectedDimensions(configuration)) {
                dimensions.put(dimension, resolutionStatus);
            }
            return new HardwareCompatibilityResult(resolutionStatus, dimensions, resolutionDiagnostics, List.of());
        }

        HardwareCompatibilityAssessment assessment = new HardwareCompatibilityAssessment();
        for (HardwareCompatibilityRule rule : rules) {
            if (!configuration && rule.dimension() == HardwareCompatibilityDimension.CONFIGURATION) {
                continue;
            }
            try {
                HardwareCompatibilityRuleOutcome outcome = Objects.requireNonNull(rule.evaluate(input),
                        "Compatibility rule returned null");
                assessment.addDimension(rule.dimension(), outcome.status());
                outcome.diagnostics().forEach(assessment::addDiagnosticOnly);
                outcome.negotiations().forEach(assessment::addNegotiationOnly);
            } catch (RuntimeException exception) {
                assessment.addDimension(rule.dimension(), HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION);
                assessment.addDiagnosticOnly(HardwareCompatibilitySupport.diagnostic(rule.dimension(),
                        "RULE_EVALUATION_FAILED", "A compatibility rule could not evaluate this input", List.of(),
                        List.of(HardwareCompatibilityDiagnostic.Value.text("rule", rule.id()))));
            }
        }
        return boundedResult(assessment, configuration);
    }

    private HardwareCompatibilityResult ruleLimitResult(HardwareCompatibilityRuleOutcome outcome, boolean configuration) {
        EnumMap<HardwareCompatibilityDimension, HardwareCompatibilityStatus> dimensions = new EnumMap<>(
                HardwareCompatibilityDimension.class);
        for (HardwareCompatibilityDimension dimension : expectedDimensions(configuration)) {
            dimensions.put(dimension, dimension == HardwareCompatibilityDimension.CONFIGURATION
                    ? outcome.status() : HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION);
        }
        return new HardwareCompatibilityResult(HardwareCompatibilityResult.overall(dimensions.values()), dimensions,
                outcome.diagnostics(), outcome.negotiations());
    }

    private HardwareCompatibilityResult boundedResult(HardwareCompatibilityAssessment assessment, boolean configuration) {
        EnumMap<HardwareCompatibilityDimension, HardwareCompatibilityStatus> dimensions = new EnumMap<>(
                HardwareCompatibilityDimension.class);
        dimensions.putAll(assessment.dimensionStatuses());
        HardwareCompatibilityRuleOutcome outcome = assessment.outcome();
        List<HardwareCompatibilityDiagnostic> diagnostics = new ArrayList<>(outcome.diagnostics());
        for (HardwareCompatibilityDimension dimension : expectedDimensions(configuration)) {
            if (!dimensions.containsKey(dimension)) {
                dimensions.put(dimension, HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION);
                diagnostics.add(HardwareCompatibilitySupport.diagnostic(dimension, "NO_COMPATIBILITY_RULE",
                        "No compatibility rule produced a result for this dimension", List.of()));
            }
        }
        List<HardwareCompatibilityNegotiation> negotiations = new ArrayList<>(outcome.negotiations());
        negotiations.sort(NEGOTIATION_ORDER);
        if (negotiations.size() > limits.maxNegotiations()) {
            negotiations = new ArrayList<>(negotiations.subList(0, limits.maxNegotiations()));
            diagnostics.add(HardwareCompatibilitySupport.diagnostic(HardwareCompatibilityDimension.CONFIGURATION,
                    "NEGOTIATION_LIMIT_EXCEEDED", "Compatibility negotiations were truncated at the configured bound", List.of()));
            dimensions.merge(HardwareCompatibilityDimension.CONFIGURATION,
                    HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS, HardwareCompatibilityStatus::stronger);
        }
        diagnostics.sort(DIAGNOSTIC_ORDER);
        if (diagnostics.size() > limits.maxDiagnostics()) {
            int keep = Math.max(0, limits.maxDiagnostics() - 1);
            diagnostics = new ArrayList<>(diagnostics.subList(0, keep));
            diagnostics.add(HardwareCompatibilitySupport.diagnostic(HardwareCompatibilityDimension.CONFIGURATION,
                    "DIAGNOSTIC_LIMIT_EXCEEDED", "Compatibility diagnostics were truncated at the configured bound", List.of(),
                    List.of(HardwareCompatibilityDiagnostic.Value.number("limit", limits.maxDiagnostics(), "diagnostics"))));
            dimensions.merge(HardwareCompatibilityDimension.CONFIGURATION,
                    HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS, HardwareCompatibilityStatus::stronger);
        }
        HardwareCompatibilityStatus overall = HardwareCompatibilityResult.overall(dimensions.values());
        return new HardwareCompatibilityResult(overall, dimensions, diagnostics, negotiations);
    }

    private List<HardwareCompatibilityDimension> expectedDimensions(boolean configuration) {
        if (configuration) {
            return List.of(HardwareCompatibilityDimension.PHYSICAL, HardwareCompatibilityDimension.ELECTRICAL,
                    HardwareCompatibilityDimension.INTERFACE_PROTOCOL, HardwareCompatibilityDimension.FIRMWARE_PLATFORM,
                    HardwareCompatibilityDimension.CONFIGURATION);
        }
        return List.of(HardwareCompatibilityDimension.PHYSICAL, HardwareCompatibilityDimension.ELECTRICAL,
                HardwareCompatibilityDimension.INTERFACE_PROTOCOL, HardwareCompatibilityDimension.FIRMWARE_PLATFORM);
    }
}
