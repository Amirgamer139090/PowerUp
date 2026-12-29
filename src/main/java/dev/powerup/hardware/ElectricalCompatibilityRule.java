package dev.powerup.hardware;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

public final class ElectricalCompatibilityRule implements HardwareCompatibilityRule {
    private static final HardwareCompatibilityDimension DIMENSION = HardwareCompatibilityDimension.ELECTRICAL;
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    @Override
    public String id() {
        return "electrical-compatibility-v1";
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
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "ELECTRICAL_METADATA_MISSING",
                            "Electrical model metadata is unavailable", input.left().stream().toList()));
            return;
        }
        HardwareModel first = left.orElseThrow();
        HardwareModel second = right.orElseThrow();
        if (!electricalRelationship(first, second)) {
            return;
        }
        HardwareComponentInstance firstInstance = input.left().orElseThrow();
        HardwareComponentInstance secondInstance = input.right().orElseThrow();
        evaluateRequirements(firstInstance, secondInstance, first, second, assessment);
        evaluateRequirements(secondInstance, firstInstance, second, first, assessment);
        if (HardwareCompatibilitySupport.isPowerSource(first) || HardwareCompatibilitySupport.isPowerSource(second)) {
            compareVoltage(first, second, firstInstance, secondInstance, assessment);
            compareConnectors(first, second, firstInstance, secondInstance, assessment);
        }
    }

    private boolean electricalRelationship(HardwareModel first, HardwareModel second) {
        if (HardwareCompatibilitySupport.isPowerSource(first) || HardwareCompatibilitySupport.isPowerSource(second)) {
            return true;
        }
        boolean firstNeedsPlatform = hasElectricalRequirement(first)
                && (HardwareCompatibilitySupport.isMotherboard(second) || HardwareCompatibilitySupport.isCase(second));
        boolean secondNeedsPlatform = hasElectricalRequirement(second)
                && (HardwareCompatibilitySupport.isMotherboard(first) || HardwareCompatibilitySupport.isCase(first));
        return firstNeedsPlatform || secondNeedsPlatform;
    }

    private boolean hasElectricalRequirement(HardwareModel model) {
        return !HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.VOLTAGE).isEmpty()
                || !HardwareCompatibilitySupport.requirements(model,
                HardwareCompatibilityRequirement.Type.POWER_CONNECTOR).isEmpty();
    }

    private void evaluateRequirements(HardwareComponentInstance sourceInstance,
                                      HardwareComponentInstance targetInstance, HardwareModel source,
                                      HardwareModel target, HardwareCompatibilityAssessment assessment) {
        for (HardwareCompatibilityRequirement requirement
                : HardwareCompatibilitySupport.requirements(source, HardwareCompatibilityRequirement.Type.VOLTAGE)) {
            OptionalDouble targetVoltage = target.electrical().voltageVolts();
            if (targetVoltage.isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_METADATA_MISSING",
                                "The target voltage is not defined", List.of(sourceInstance, targetInstance),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
                continue;
            }
            BigDecimal required;
            try {
                required = new BigDecimal(requirement.target());
            } catch (NumberFormatException exception) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_REQUIREMENT_INVALID",
                                "The voltage requirement is not a numeric typed quantity", List.of(sourceInstance, targetInstance),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
                continue;
            }
            BigDecimal actual = HardwareCompatibilitySupport.decimal(targetVoltage.getAsDouble());
            BigDecimal maximum = target.electrical().maximumVoltageVolts().isPresent()
                    ? HardwareCompatibilitySupport.decimal(target.electrical().maximumVoltageVolts().getAsDouble()) : actual;
            if (required.compareTo(actual) < 0 || required.compareTo(maximum) > 0) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_MISMATCH",
                                "The target voltage does not satisfy the requirement", List.of(sourceInstance, targetInstance),
                                List.of(HardwareCompatibilitySupport.numberValue("required", required, "V"),
                                        HardwareCompatibilitySupport.numberValue("actual", actual, "V"))));
            }
        }
        for (HardwareCompatibilityRequirement requirement
                : HardwareCompatibilitySupport.requirements(source, HardwareCompatibilityRequirement.Type.POWER_CONNECTOR)) {
            Set<String> provided = HardwareCompatibilitySupport.provided(target,
                    HardwareCompatibilityRequirement.Type.POWER_CONNECTOR);
            if (provided.isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTOR_METADATA_MISSING",
                                "The target power connector metadata is missing", List.of(sourceInstance, targetInstance)));
            } else if (!provided.contains(requirement.target())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTOR_MISMATCH",
                                "The target does not provide the required power connector", List.of(sourceInstance, targetInstance),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
            }
        }
    }

    private void compareVoltage(HardwareModel first, HardwareModel second,
                                HardwareComponentInstance firstInstance, HardwareComponentInstance secondInstance,
                                HardwareCompatibilityAssessment assessment) {
        HardwareModel source = HardwareCompatibilitySupport.isPowerSource(first) ? first : second;
        HardwareModel target = source == first ? second : first;
        HardwareComponentInstance sourceInstance = source == first ? firstInstance : secondInstance;
        HardwareComponentInstance targetInstance = source == first ? secondInstance : firstInstance;
        if (source.electrical().voltageVolts().isEmpty() || target.electrical().voltageVolts().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_METADATA_MISSING",
                            "A power-source or load voltage is missing", List.of(firstInstance, secondInstance)));
            return;
        }
        BigDecimal supplied = HardwareCompatibilitySupport.decimal(source.electrical().voltageVolts().getAsDouble());
        BigDecimal required = HardwareCompatibilitySupport.decimal(target.electrical().voltageVolts().getAsDouble());
        if (supplied.compareTo(required) == 0) {
            return;
        }
        if (target.electrical().maximumVoltageVolts().isPresent()) {
            BigDecimal maximum = HardwareCompatibilitySupport.decimal(target.electrical().maximumVoltageVolts().getAsDouble());
            if (supplied.compareTo(required) >= 0 && supplied.compareTo(maximum) <= 0) {
                return;
            }
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_MISMATCH",
                            "The supplied voltage is outside the load's supported range", List.of(sourceInstance, targetInstance),
                            List.of(HardwareCompatibilitySupport.numberValue("supplied", supplied, "V"),
                                    HardwareCompatibilitySupport.numberValue("required", required, "V"))));
        } else {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_TOLERANCE_UNKNOWN",
                            "The load does not define a voltage tolerance", List.of(sourceInstance, targetInstance),
                            List.of(HardwareCompatibilitySupport.numberValue("supplied", supplied, "V"),
                                    HardwareCompatibilitySupport.numberValue("required", required, "V"))));
        }
    }

    private void compareConnectors(HardwareModel first, HardwareModel second,
                                   HardwareComponentInstance firstInstance, HardwareComponentInstance secondInstance,
                                   HardwareCompatibilityAssessment assessment) {
        Set<String> firstConnectors = HardwareCompatibilitySupport.provided(first,
                HardwareCompatibilityRequirement.Type.POWER_CONNECTOR);
        Set<String> secondConnectors = HardwareCompatibilitySupport.provided(second,
                HardwareCompatibilityRequirement.Type.POWER_CONNECTOR);
        if (firstConnectors.isEmpty() || secondConnectors.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTOR_METADATA_MISSING",
                            "Power connector metadata is incomplete", List.of(firstInstance, secondInstance)));
        } else if (firstConnectors.stream().noneMatch(secondConnectors::contains)) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTOR_MISMATCH",
                            "The power connectors are not compatible", List.of(firstInstance, secondInstance)));
        }
    }

    private void evaluateConfiguration(HardwareCompatibilityRuleInput input,
                                       HardwareCompatibilityAssessment assessment) {
        HardwareConfiguration configuration = input.configuration().orElseThrow();
        evaluatePowerConnections(input, assessment);
        evaluateAggregatePower(input, assessment);
        evaluateRails(input, assessment);
    }

    private void evaluatePowerConnections(HardwareCompatibilityRuleInput input,
                                          HardwareCompatibilityAssessment assessment) {
        HardwareConfiguration configuration = input.configuration().orElseThrow();
        for (HardwarePowerConnection connection : configuration.powerConnections()) {
            Optional<HardwareConfigurationComponent> sourceComponent = input.configurationComponent(connection.from().componentId());
            Optional<HardwareConfigurationComponent> targetComponent = input.configurationComponent(connection.to().componentId());
            Optional<HardwarePowerPortProfile> sourcePort = input.powerPort(connection.from());
            Optional<HardwarePowerPortProfile> targetPort = input.powerPort(connection.to());
            if (sourceComponent.isEmpty() || targetComponent.isEmpty() || sourcePort.isEmpty() || targetPort.isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTION_ENDPOINT_MISSING",
                                "A power connection refers to a missing component or port", List.of()));
                continue;
            }
            HardwareModel sourceModel = input.resolve(
                    sourceComponent.orElseThrow().instance()).model().orElse(null);
            HardwareModel targetModel = input.resolve(
                    targetComponent.orElseThrow().instance()).model().orElse(null);
            if (sourceModel == null || targetModel == null) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "ELECTRICAL_METADATA_MISSING",
                                "A power connection endpoint has no resolved model", List.of()));
                continue;
            }
            List<HardwareComponentInstance> instances = List.of(sourceComponent.orElseThrow().instance(),
                    targetComponent.orElseThrow().instance());
            if (connection.railId().isPresent() && sourcePort.orElseThrow().railId().isPresent()
                    && !connection.railId().equals(sourcePort.orElseThrow().railId())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_RAIL_MISMATCH",
                                "The connection and source port name different power rails", instances));
            }
            HardwarePowerPortProfile source = sourcePort.orElseThrow();
            if (!source.capabilities().containsAll(targetPort.orElseThrow().capabilities())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CAPABILITY_MISSING",
                                "The source power port does not provide a required load capability", instances));
            }
            if (!source.connectors().isEmpty() && !targetModel.electrical().powerConnectors().isEmpty()
                    && source.connectors().stream().noneMatch(targetModel.electrical().powerConnectors()::contains)) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTOR_MISMATCH",
                                "The source port connector does not fit the load", instances));
            } else if (source.connectors().isEmpty() && !targetModel.electrical().powerConnectors().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTOR_METADATA_MISSING",
                                "The source port does not define its connectors", instances));
            }
            if (source.voltageVolts().isPresent() && targetModel.electrical().voltageVolts().isPresent()) {
                evaluateConnectionVoltage(source, targetModel, instances, assessment);
            } else if (!targetModel.electrical().voltageVolts().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_METADATA_MISSING",
                                "The power source port does not define voltage", instances));
            }
            Demand demand = demand(targetComponent.orElseThrow(), targetModel);
            Optional<BigDecimal> capacity = portCapacity(source);
            if (demand.normal == null) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_DEMAND_UNKNOWN",
                                "The load power demand is unknown", List.of(targetComponent.orElseThrow().instance())));
            } else if (capacity.isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTION_CAPACITY_UNKNOWN",
                                "The power connection capacity is unknown", instances));
            } else if (demand.peak != null && demand.peak.compareTo(capacity.orElseThrow()) > 0
                    || demand.peak == null && demand.normal.compareTo(capacity.orElseThrow()) > 0) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTION_OVERLOAD",
                                "The load exceeds the power connection capacity", instances,
                                List.of(HardwareCompatibilitySupport.powerValue("required", demand.peak != null ? demand.peak : demand.normal),
                                        HardwareCompatibilitySupport.powerValue("available", capacity.orElseThrow()))));
            }
        }
    }

    private void evaluateConnectionVoltage(HardwarePowerPortProfile source, HardwareModel target,
                                           List<HardwareComponentInstance> instances,
                                           HardwareCompatibilityAssessment assessment) {
        BigDecimal supplied = HardwareCompatibilitySupport.decimal(source.voltageVolts().getAsDouble());
        BigDecimal required = HardwareCompatibilitySupport.decimal(target.electrical().voltageVolts().getAsDouble());
        if (supplied.compareTo(required) == 0) {
            return;
        }
        if (source.voltageTolerancePercent().isPresent()) {
            BigDecimal tolerance = HardwareCompatibilitySupport.decimal(source.voltageTolerancePercent().getAsDouble());
            BigDecimal allowed = required.multiply(tolerance).divide(ONE_HUNDRED, MathContext.DECIMAL64);
            if (supplied.subtract(required).abs().compareTo(allowed) <= 0) {
                return;
            }
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_OUT_OF_TOLERANCE",
                            "The supplied voltage is outside the allowed tolerance", instances,
                            List.of(HardwareCompatibilitySupport.numberValue("supplied", supplied, "V"),
                                    HardwareCompatibilitySupport.numberValue("required", required, "V"),
                                    HardwareCompatibilitySupport.numberValue("tolerancePercent", tolerance, "%"))));
            return;
        }
        if (target.electrical().maximumVoltageVolts().isPresent()) {
            BigDecimal maximum = HardwareCompatibilitySupport.decimal(target.electrical().maximumVoltageVolts().getAsDouble());
            if (supplied.compareTo(required) >= 0 && supplied.compareTo(maximum) <= 0) {
                return;
            }
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_MISMATCH",
                            "The supplied voltage is outside the load's supported range", instances));
            return;
        }
        assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                HardwareCompatibilitySupport.diagnostic(DIMENSION, "VOLTAGE_TOLERANCE_UNKNOWN",
                        "The load does not define a voltage tolerance", instances));
    }

    private void evaluateAggregatePower(HardwareCompatibilityRuleInput input,
                                        HardwareCompatibilityAssessment assessment) {
        HardwareConfiguration configuration = input.configuration().orElseThrow();
        List<BigDecimal> normalDemands = new ArrayList<>();
        List<BigDecimal> peakDemands = new ArrayList<>();
        List<HardwareComponentInstance> unknownDemand = new ArrayList<>();
        List<HardwareComponentInstance> unknownPeak = new ArrayList<>();
        boolean active = false;
        for (HardwareConfigurationComponent component : configuration.components()) {
            HardwareModel model = input.resolve(component.instance()).model()
                    .orElse(null);
            if (model == null) {
                continue;
            }
            Demand demand = demand(component, model);
            active |= HardwareCompatibilitySupport.isActiveRole(component.role());
            if (demand.normal == null) {
                unknownDemand.add(component.instance());
            } else {
                normalDemands.add(demand.normal);
                if (demand.peak == null) {
                    unknownPeak.add(component.instance());
                } else {
                    peakDemands.add(demand.peak);
                }
            }
        }
        if (!unknownDemand.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_DEMAND_UNKNOWN",
                            "One or more components have unknown power demand", unknownDemand));
        }
        if (!unknownPeak.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "PEAK_DEMAND_UNKNOWN",
                            "One or more components have unknown peak power demand", unknownPeak));
        }
        if (!active) {
            return;
        }
        if (configuration.powerConnections().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_CONNECTION_MISSING",
                            "Active components have no proposed power connections", List.of()));
        }
        List<BigDecimal> capacities = new ArrayList<>();
        List<HardwareComponentInstance> unknownSources = new ArrayList<>();
        for (HardwareConfigurationComponent component : configuration.components()) {
            if (!HardwareCompatibilitySupport.isPowerSourceRole(component.role())) {
                continue;
            }
            HardwareModel model = input.resolve(component.instance()).model()
                    .orElse(null);
            if (model != null && model.performance() instanceof HardwarePowerPerformance power
                    && power.maximumOutputWatts() > 0) {
                capacities.add(HardwareCompatibilitySupport.decimal(power.maximumOutputWatts()));
            } else {
                unknownSources.add(component.instance());
            }
        }
        if (capacities.isEmpty() && !configuration.powerConnections().isEmpty()) {
            Set<String> seen = new java.util.HashSet<>();
            for (HardwarePowerConnection connection : configuration.powerConnections()) {
                HardwarePowerPortProfile port = input.powerPort(connection.from()).orElse(null);
                if (port != null && port.powerWatts().isPresent() && seen.add(connection.from().toString())) {
                    capacities.add(HardwareCompatibilitySupport.decimal(port.powerWatts().getAsDouble()));
                }
            }
        }
        if (capacities.isEmpty()) {
            unknownSources.addAll(configuration.components().stream().filter(component ->
                    HardwareCompatibilitySupport.isPowerSourceRole(component.role())).map(HardwareConfigurationComponent::instance).toList());
        }
        if (!unknownSources.isEmpty() || capacities.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_SOURCE_CAPACITY_UNKNOWN",
                            "The available power-source capacity is unknown", unknownSources));
            return;
        }
        BigDecimal capacity = HardwareCompatibilitySupport.sum(capacities);
        Optional<BigDecimal> platformLimit = platformPowerLimit(input);
        if (platformLimit.isPresent() && platformLimit.orElseThrow().compareTo(capacity) < 0) {
            capacity = platformLimit.orElseThrow();
        }
        if (capacity.compareTo(HardwareCompatibilitySupport.MAX_POWER_WATTS) > 0
                || HardwareCompatibilitySupport.sum(normalDemands).compareTo(HardwareCompatibilitySupport.MAX_POWER_WATTS) > 0) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "NUMERIC_LIMIT_EXCEEDED",
                            "Power arithmetic exceeds the supported safety bound", List.of()));
            return;
        }
        BigDecimal normal = HardwareCompatibilitySupport.sum(normalDemands);
        if (normal.compareTo(capacity) > 0) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "INSUFFICIENT_POWER_CAPACITY",
                            "The estimated system demand exceeds the available power capacity", List.of(),
                            List.of(HardwareCompatibilitySupport.powerValue("required", normal),
                                    HardwareCompatibilitySupport.powerValue("available", capacity))));
            return;
        }
        if (unknownPeak.isEmpty() && unknownDemand.isEmpty()) {
            BigDecimal peak = HardwareCompatibilitySupport.sum(peakDemands);
            if (peak.compareTo(capacity) > 0) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "INSUFFICIENT_POWER_CAPACITY",
                                "The peak system demand exceeds the available power capacity", List.of(),
                                List.of(HardwareCompatibilitySupport.powerValue("required", peak),
                                        HardwareCompatibilitySupport.powerValue("available", capacity))));
            }
        }
    }

    private Optional<BigDecimal> platformPowerLimit(HardwareCompatibilityRuleInput input) {
        BigDecimal result = null;
        for (HardwareConfigurationComponent component : input.configuration().orElseThrow().components()) {
            HardwareModel model = input.resolve(component.instance()).model()
                    .orElse(null);
            if (model != null && model.performance() instanceof HardwarePlatformPerformance platform
                    && platform.maximumPowerWatts() > 0) {
                BigDecimal value = HardwareCompatibilitySupport.decimal(platform.maximumPowerWatts());
                result = result == null || value.compareTo(result) < 0 ? value : result;
            }
        }
        return Optional.ofNullable(result);
    }

    private void evaluateRails(HardwareCompatibilityRuleInput input, HardwareCompatibilityAssessment assessment) {
        Map<String, RailAssessment> rails = new LinkedHashMap<>();
        for (HardwarePowerConnection connection : input.configuration().orElseThrow().powerConnections()) {
            Optional<HardwarePowerPortProfile> source = input.powerPort(connection.from());
            String rail = connection.railId().isPresent() ? connection.railId().orElseThrow()
                    : source.flatMap(HardwarePowerPortProfile::railId).orElse(null);
            if (rail == null) {
                continue;
            }
            RailAssessment railAssessment = rails.computeIfAbsent(rail, ignored -> new RailAssessment());
            HardwareConfigurationComponent target = input.configurationComponent(connection.to().componentId()).orElse(null);
            if (target != null) {
                HardwareModel model = input.resolve(target.instance()).model()
                        .orElse(null);
                if (model != null) {
                    Demand demand = demand(target, model);
                    if (demand.peak != null) {
                        railAssessment.demand = railAssessment.demand.add(demand.peak);
                    } else if (demand.normal != null) {
                        railAssessment.demand = railAssessment.demand.add(demand.normal);
                    } else {
                        railAssessment.unknownDemand = true;
                    }
                }
            }
            if (source.isPresent()) {
                Optional<BigDecimal> capacity = portCapacity(source.orElseThrow());
                if (capacity.isPresent() && railAssessment.sourcePorts.add(connection.from())) {
                    railAssessment.capacity = railAssessment.capacity.add(capacity.orElseThrow());
                } else if (capacity.isEmpty()) {
                    railAssessment.unknownCapacity = true;
                }
            } else {
                railAssessment.unknownCapacity = true;
            }
        }
        for (Map.Entry<String, RailAssessment> entry : rails.entrySet()) {
            RailAssessment rail = entry.getValue();
            List<HardwareComponentInstance> refs = input.configuration().orElseThrow().components().stream()
                    .map(HardwareConfigurationComponent::instance).toList();
            if (rail.unknownDemand) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "POWER_DEMAND_UNKNOWN",
                                "A power rail has unknown demand", refs,
                                List.of(HardwareCompatibilityDiagnostic.Value.text("rail", entry.getKey()))));
            }
            if (rail.unknownCapacity) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "RAIL_CAPACITY_UNKNOWN",
                                "A power rail has unknown capacity", refs,
                                List.of(HardwareCompatibilityDiagnostic.Value.text("rail", entry.getKey()))));
            } else if (!rail.unknownDemand && rail.demand.compareTo(rail.capacity) > 0) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "RAIL_OVERLOAD",
                                "A power rail is overloaded", refs,
                                List.of(HardwareCompatibilityDiagnostic.Value.text("rail", entry.getKey()),
                                        HardwareCompatibilitySupport.powerValue("required", rail.demand),
                                        HardwareCompatibilitySupport.powerValue("available", rail.capacity))));
            }
        }
    }

    private Demand demand(HardwareConfigurationComponent component, HardwareModel model) {
        boolean active = HardwareCompatibilitySupport.isActiveRole(component.role());
        if (component.powerDemandWatts().isPresent()) {
            BigDecimal normal = HardwareCompatibilitySupport.decimal(component.powerDemandWatts().getAsDouble());
            BigDecimal peak = component.peakPowerDemandWatts().isPresent()
                    ? HardwareCompatibilitySupport.decimal(component.peakPowerDemandWatts().getAsDouble()) : normal;
            return new Demand(normal, peak);
        }
        if (!active && HardwareCompatibilitySupport.isExplicitZeroDemandRole(component.role())) {
            BigDecimal normal = HardwareCompatibilitySupport.decimal(model.electrical().powerConsumptionWatts());
            return new Demand(normal, normal);
        }
        if (model.electrical().powerConsumptionWatts() <= 0) {
            return new Demand(null, null);
        }
        if (!active && model.electrical().powerConsumptionWatts() > 0) {
            BigDecimal normal = HardwareCompatibilitySupport.decimal(model.electrical().powerConsumptionWatts());
            return new Demand(normal, normal);
        }
        BigDecimal normal = HardwareCompatibilitySupport.decimal(model.electrical().powerConsumptionWatts());
        if (component.peakPowerDemandWatts().isPresent()) {
            return new Demand(normal, HardwareCompatibilitySupport.decimal(component.peakPowerDemandWatts().getAsDouble()));
        }
        if (model.electrical().maximumPowerWatts().isPresent()) {
            return new Demand(normal, HardwareCompatibilitySupport.decimal(model.electrical().maximumPowerWatts().getAsDouble()));
        }
        if (model.performance() instanceof HardwareProcessingPerformance processing && processing.boostClockMegahertz().isPresent()) {
            return new Demand(normal, null);
        }
        return new Demand(normal, normal);
    }

    private Optional<BigDecimal> portCapacity(HardwarePowerPortProfile port) {
        if (port.powerWatts().isPresent()) {
            return Optional.of(HardwareCompatibilitySupport.decimal(port.powerWatts().getAsDouble()));
        }
        if (port.voltageVolts().isPresent() && port.currentAmps().isPresent()) {
            return Optional.of(HardwareCompatibilitySupport.multiply(
                    HardwareCompatibilitySupport.decimal(port.voltageVolts().getAsDouble()),
                    HardwareCompatibilitySupport.decimal(port.currentAmps().getAsDouble())));
        }
        return Optional.empty();
    }

    private static final class Demand {
        private final BigDecimal normal;
        private final BigDecimal peak;

        private Demand(BigDecimal normal, BigDecimal peak) {
            this.normal = normal;
            this.peak = peak;
        }
    }

    private static final class RailAssessment {
        private BigDecimal demand = BigDecimal.ZERO;
        private BigDecimal capacity = BigDecimal.ZERO;
        private boolean unknownDemand;
        private boolean unknownCapacity;
        private final Set<HardwareComponentPortRef> sourcePorts = new java.util.HashSet<>();
    }
}
