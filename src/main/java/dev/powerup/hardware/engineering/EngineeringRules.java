package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareCompatibilityRequirement;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.HardwareTechnology;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

public final class EngineeringRules {
    private EngineeringRules() {
    }

    public static List<EngineeringValidationRule> standard() {
        return List.of(parameter(), physical(), electrical(), interfaceProtocol(), firmwarePlatform(), performance(),
                thermal(), resourceMaterial(), crossParameter());
    }

    public static EngineeringValidationRule parameter() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "parameter-schema";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.PARAMETER_SCHEMA;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                EngineeringDesign design = revision.design();
                if (design.technologyTier() != profile.technologyTier()) {
                    context.error("TECHNOLOGY_TIER_MISMATCH", "Design technology tier does not match the profile",
                            "technologyTier", Integer.toString(profile.technologyTier()), Integer.toString(design.technologyTier()));
                }
                if (!profile.supports(design.subtype())) {
                    context.error("UNSUPPORTED_COMPONENT", "Component subtype is not supported by the profile",
                            "subtype", profile.supportedSubtypes().toString(), design.subtype().name());
                }
                for (HardwareTechnology technology : design.requiredTechnologies()) {
                    if (!profile.supportedTechnologies().contains(technology)) {
                        context.error("UNSUPPORTED_TECHNOLOGY", "Required technology is not supported by the profile",
                                "requiredTechnologies", profile.supportedTechnologies().toString(), technology.name());
                    }
                }
                if (design.requiredCapabilities().size() > 1) {
                    context.error("AMBIGUOUS_MANUFACTURING_CAPABILITY",
                            "Stage 3 definitions require exactly one station capability", "requiredCapabilities",
                            "one capability", design.requiredCapabilities().toString());
                }
                for (var capability : design.requiredCapabilities()) {
                    if (!profile.supportedCapabilities().contains(capability)) {
                        context.error("UNSUPPORTED_CAPABILITY", "Required manufacturing capability is not supported",
                                "requiredCapabilities", profile.supportedCapabilities().toString(), capability.id());
                    }
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule physical() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "physical-feasibility";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.PHYSICAL;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                EngineeringDesign design = revision.design();
                HardwarePhysicalSpec physical = design.physical();
                if (!profile.supportedFormFactors().contains(physical.formFactor())) {
                    context.error("UNSUPPORTED_FORM_FACTOR", "Form factor is not supported by the profile",
                            "formFactor", profile.supportedFormFactors().toString(), physical.formFactor().name());
                }
                BigDecimal maximum = limit(profile, EngineeringLimitKey.MAX_DIMENSION_MM, context);
                if (maximum != null) {
                    checkDimension(context, maximum, "widthMillimeters", physical.widthMillimeters());
                    checkDimension(context, maximum, "heightMillimeters", physical.heightMillimeters());
                    checkDimension(context, maximum, "depthMillimeters", physical.depthMillimeters());
                }
                if (physical.socketRequirements().isEmpty()
                        && (design.subtype() == dev.powerup.hardware.HardwareSubtype.CPU
                        || design.subtype() == dev.powerup.hardware.HardwareSubtype.RAM)) {
                    context.insufficient("MISSING_SOCKET_INFORMATION", "Socket requirements are not specified",
                            "socketRequirements", "at least one socket", "empty");
                }
                for (HardwarePhysicalSpec.SocketType socket : physical.socketRequirements()) {
                    if (!profile.supportedSockets().contains(socket)) {
                        context.error("UNSUPPORTED_SOCKET", "Socket is not supported by the profile", "socketRequirements",
                                profile.supportedSockets().toString(), socket.name());
                    }
                }
                if (physical.mountingRequirements().isEmpty()) {
                    context.insufficient("MISSING_MOUNTING_INFORMATION", "Mounting requirements are not specified",
                            "mountingRequirements", "at least one mounting type", "empty");
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule electrical() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "electrical-feasibility";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.ELECTRICAL;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                HardwareElectricalSpec electrical = revision.design().electrical();
                BigDecimal maximumPower = limit(profile, EngineeringLimitKey.MAX_POWER_WATTS, context);
                if (maximumPower != null && decimal(electrical.powerConsumptionWatts()).compareTo(maximumPower) > 0) {
                    context.error("POWER_EXCEEDS_PROFILE", "Power consumption exceeds the profile limit", "powerConsumptionWatts",
                            maximumPower.toPlainString(), decimal(electrical.powerConsumptionWatts()).toPlainString());
                }
                if (electrical.voltageVolts().isEmpty()) {
                    context.insufficient("MISSING_VOLTAGE_INFORMATION", "Voltage requirement is not specified", "voltageVolts",
                            "positive voltage", "empty");
                } else {
                    BigDecimal maximumVoltage = limit(profile, EngineeringLimitKey.MAX_VOLTAGE_VOLTS, context);
                    if (maximumVoltage != null
                            && decimal(electrical.voltageVolts().getAsDouble()).compareTo(maximumVoltage) > 0) {
                        context.error("VOLTAGE_EXCEEDS_PROFILE", "Voltage exceeds the profile limit", "voltageVolts",
                                maximumVoltage.toPlainString(), decimal(electrical.voltageVolts().getAsDouble()).toPlainString());
                    }
                }
                if (electrical.powerConnectors().isEmpty()) {
                    context.insufficient("MISSING_POWER_CONNECTOR_INFORMATION", "Power connectors are not specified",
                            "powerConnectors", "at least one connector", "empty");
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule interfaceProtocol() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "interface-protocol";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.INTERFACE_PROTOCOL;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                EngineeringDesign design = revision.design();
                if (design.interfaces().isEmpty() && requiresInterface(design)) {
                    context.insufficient("MISSING_INTERFACE_INFORMATION", "No interface specification was provided",
                            "interfaces", "at least one interface", "empty");
                }
                BigDecimal maximumVersion = limit(profile, EngineeringLimitKey.MAX_INTERFACE_VERSION, context);
                for (HardwareInterfaceSpec interfaceSpec : design.interfaces()) {
                    if (!profile.supportedProtocols().contains(interfaceSpec.protocol())) {
                        context.error("UNSUPPORTED_PROTOCOL", "Interface protocol is not supported by the profile", "protocol",
                                profile.supportedProtocols().toString(), interfaceSpec.protocol().name());
                    }
                    if (maximumVersion != null && BigDecimal.valueOf(interfaceSpec.version()).compareTo(maximumVersion) > 0) {
                        context.error("INTERFACE_VERSION_EXCEEDS_PROFILE", "Interface generation exceeds the profile limit",
                                "interfaceVersion", maximumVersion.toPlainString(), Integer.toString(interfaceSpec.version()));
                    }
                    if (interfaceSpec.capabilities().isEmpty()) {
                        context.insufficient("MISSING_INTERFACE_CAPABILITIES", "Interface capabilities are not specified",
                                "capabilities", "at least one capability", "empty");
                    }
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule firmwarePlatform() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "firmware-platform";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.FIRMWARE_PLATFORM;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                EngineeringDesign design = revision.design();
                BigDecimal minimum = limit(profile, EngineeringLimitKey.MIN_FIRMWARE_VERSION, context);
                BigDecimal maximum = limit(profile, EngineeringLimitKey.MAX_FIRMWARE_VERSION, context);
                boolean hasFirmware = false;
                for (HardwareCompatibilityRequirement requirement : design.compatibilityRequirements()) {
                    if (requirement.type() != HardwareCompatibilityRequirement.Type.FIRMWARE) {
                        if (requirement.type() == HardwareCompatibilityRequirement.Type.PLATFORM) {
                            context.insufficient("MISSING_PLATFORM_INFORMATION", "Platform requirement cannot be resolved from the profile",
                                    "platform", requirement.target(), "unspecified");
                        }
                        continue;
                    }
                    hasFirmware = true;
                    BigDecimal requiredMinimum = BigDecimal.valueOf(requirement.minimumVersion());
                    BigDecimal requiredMaximum = requirement.maximumVersion() == 0 ? requiredMinimum
                            : BigDecimal.valueOf(requirement.maximumVersion());
                    if (minimum != null && maximum != null) {
                        if (requiredMinimum.compareTo(maximum) > 0) {
                            context.error("FIRMWARE_UNSUPPORTED", "Required firmware is above the profile maximum",
                                    "firmware", maximum.toPlainString(), requiredMinimum.toPlainString());
                        } else if (requiredMaximum.compareTo(minimum) < 0) {
                            context.requires("FIRMWARE_UPDATE_REQUIRED", "Firmware update or configuration is required",
                                    "firmware", minimum + ".." + maximum, requiredMinimum + ".." + requiredMaximum);
                        }
                    }
                }
                if (!hasFirmware && (design.subtype() == dev.powerup.hardware.HardwareSubtype.CPU
                        || design.subtype() == dev.powerup.hardware.HardwareSubtype.NVME_SSD
                        || design.subtype() == dev.powerup.hardware.HardwareSubtype.SATA_SSD)) {
                    context.insufficient("MISSING_FIRMWARE_INFORMATION", "Firmware compatibility metadata is not specified",
                            "firmware", "FIRMWARE compatibility requirement", "empty");
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule performance() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "performance-technology";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.PERFORMANCE_TECHNOLOGY;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                EngineeringDesign design = revision.design();
                switch (design.performance().kind()) {
                    case PROCESSING -> processing(design, profile, context);
                    case MEMORY -> memory(design, profile, context);
                    case STORAGE -> storage(design, profile, context);
                    default -> {
                        BigDecimal maximumPower = limit(profile, EngineeringLimitKey.MAX_POWER_WATTS, context);
                        if (maximumPower != null && decimal(design.electrical().powerConsumptionWatts()).compareTo(maximumPower) > 0) {
                            context.error("PERFORMANCE_POWER_EXCEEDS_PROFILE", "Performance power exceeds the profile limit",
                                    "powerConsumptionWatts", maximumPower.toPlainString(),
                                    decimal(design.electrical().powerConsumptionWatts()).toPlainString());
                        }
                    }
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule thermal() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "thermal-feasibility";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.THERMAL;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                BigDecimal maximum = limit(profile, EngineeringLimitKey.MAX_THERMAL_WATTS, context);
                BigDecimal power = decimal(revision.design().electrical().powerConsumptionWatts());
                if (maximum != null && power.compareTo(maximum) > 0) {
                    context.error("THERMAL_LIMIT_EXCEEDED", "Thermal design power exceeds the profile limit", "thermalWatts",
                            maximum.toPlainString(), power.toPlainString());
                }
                if (revision.design().requiredTechnologies().contains(HardwareTechnology.FLUID_COOLING)
                        && !profile.supportedTechnologies().contains(HardwareTechnology.FLUID_COOLING)) {
                    context.error("COOLING_TECHNOLOGY_UNSUPPORTED", "Fluid cooling is not supported by the profile",
                            "requiredTechnologies", profile.supportedTechnologies().toString(), "FLUID_COOLING");
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule resourceMaterial() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "resource-material";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.RESOURCE_MATERIAL;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                try {
                    EngineeringCostEstimate estimate = new EngineeringCostEstimator().estimate(revision, profile);
                    if (estimate.resources().materials().isEmpty() || estimate.energy().isEmpty()) {
                        context.insufficient("MISSING_COST_INFORMATION", "Cost estimate is incomplete", "resources", "materials and energy",
                                "incomplete");
                    }
                } catch (EngineeringException error) {
                    context.error("COST_ESTIMATE_FAILED", error.code() + ": " + error.getMessage(), "costEstimate", "bounded estimate",
                            error.code());
                }
                return context.result();
            }
        };
    }

    public static EngineeringValidationRule crossParameter() {
        return new EngineeringValidationRule() {
            @Override
            public String id() {
                return "cross-parameter-consistency";
            }

            @Override
            public EngineeringValidationDimension dimension() {
                return EngineeringValidationDimension.CROSS_PARAMETER;
            }

            @Override
            public EngineeringRuleResult evaluate(EngineeringDesignRevision revision,
                                                  EngineeringConstraintProfile profile) {
                EngineeringRuleContext context = new EngineeringRuleContext(dimension());
                EngineeringDesign design = revision.design();
                checkCategoryTechnology(design, context);
                checkInterfaces(design, context);
                for (HardwareCompatibilityRequirement requirement : design.compatibilityRequirements()) {
                    checkRequirement(design, requirement, profile, context);
                }
                return context.result();
            }
        };
    }

    private static void processing(EngineeringDesign design, EngineeringConstraintProfile profile,
                                   EngineeringRuleContext context) {
        HardwareProcessingPerformance performance = (HardwareProcessingPerformance) design.performance();
        checkMaximum(context, profile, EngineeringLimitKey.MAX_CORES, performance.cores(), "cores");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_THREADS, performance.threads(), "threads");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_BASE_CLOCK_MHZ, performance.baseClockMegahertz(), "baseClockMegahertz");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_CACHE_BYTES, performance.cacheBytes(), "cacheBytes");
        if (performance.boostClockMegahertz().isEmpty()) {
            context.insufficient("MISSING_BOOST_CLOCK_INFORMATION", "Boost clock is not specified", "boostClockMegahertz",
                    "positive boost clock", "empty");
        } else {
            checkMaximum(context, profile, EngineeringLimitKey.MAX_BOOST_CLOCK_MHZ,
                    performance.boostClockMegahertz().getAsDouble(), "boostClockMegahertz");
        }
    }

    private static void memory(EngineeringDesign design, EngineeringConstraintProfile profile,
                               EngineeringRuleContext context) {
        HardwareMemoryPerformance performance = (HardwareMemoryPerformance) design.performance();
        checkMaximum(context, profile, EngineeringLimitKey.MAX_MEMORY_CAPACITY_BYTES, performance.capacityBytes(), "capacityBytes");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_MEMORY_FREQUENCY_MTS,
                performance.frequencyMegaTransfersPerSecond(), "frequencyMegaTransfersPerSecond");
        if (!profile.supportedMemoryTechnologies().contains(performance.memoryTechnology())) {
            context.error("UNSUPPORTED_MEMORY_TECHNOLOGY", "Memory technology is not supported by the profile", "memoryTechnology",
                    profile.supportedMemoryTechnologies().toString(), performance.memoryTechnology().name());
        }
        if (performance.latencyNanoseconds().isEmpty()) {
            context.insufficient("MISSING_LATENCY_INFORMATION", "Memory latency is not specified", "latencyNanoseconds",
                    "positive latency", "empty");
        }
    }

    private static void storage(EngineeringDesign design, EngineeringConstraintProfile profile,
                                EngineeringRuleContext context) {
        HardwareStoragePerformance performance = (HardwareStoragePerformance) design.performance();
        checkMaximum(context, profile, EngineeringLimitKey.MAX_STORAGE_CAPACITY_BYTES, performance.capacityBytes(), "capacityBytes");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_STORAGE_READ_MBPS,
                performance.sequentialReadMegabytesPerSecond(), "sequentialReadMegabytesPerSecond");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_STORAGE_WRITE_MBPS,
                performance.sequentialWriteMegabytesPerSecond(), "sequentialWriteMegabytesPerSecond");
        checkMaximum(context, profile, EngineeringLimitKey.MAX_INTERFACE_VERSION, performance.interfaceGeneration(), "interfaceGeneration");
        if (performance.latencyNanoseconds().isEmpty()) {
            context.insufficient("MISSING_LATENCY_INFORMATION", "Storage latency is not specified", "latencyNanoseconds",
                    "positive latency", "empty");
        }
    }

    private static void checkCategoryTechnology(EngineeringDesign design, EngineeringRuleContext context) {
        for (HardwareTechnology technology : design.requiredTechnologies()) {
            boolean matches = switch (design.category()) {
                case PROCESSING -> technology.name().startsWith("SILICON") || technology == HardwareTechnology.PCB_MULTILAYER
                        || technology == HardwareTechnology.PRECISION_ASSEMBLY || technology == HardwareTechnology.SMT_SOLDER
                        || technology == HardwareTechnology.CUSTOM_FIRMWARE;
                case MEMORY -> technology.name().startsWith("MEMORY") || technology == HardwareTechnology.PCB_MULTILAYER
                        || technology == HardwareTechnology.PRECISION_ASSEMBLY || technology == HardwareTechnology.SMT_SOLDER;
                case STORAGE -> technology.name().startsWith("STORAGE") || technology == HardwareTechnology.PCB_MULTILAYER
                        || technology == HardwareTechnology.PRECISION_ASSEMBLY || technology == HardwareTechnology.SMT_SOLDER;
                default -> true;
            };
            if (!matches) {
                context.error("TECHNOLOGY_CATEGORY_MISMATCH", "Required technology does not match the component category",
                        "requiredTechnologies", design.category().name(), technology.name());
            }
        }
    }

    private static void checkInterfaces(EngineeringDesign design, EngineeringRuleContext context) {
        if (design.performance() instanceof HardwareMemoryPerformance memory) {
            HardwareInterfaceSpec.Protocol expected = memory.memoryTechnology() == dev.powerup.hardware.HardwareMemoryTechnology.DDR4
                    ? HardwareInterfaceSpec.Protocol.DDR4 : HardwareInterfaceSpec.Protocol.DDR5;
            if (design.interfaces().stream().noneMatch(value -> value.protocol() == expected)) {
                context.error("MEMORY_PROTOCOL_MISMATCH", "Memory technology does not match its interface protocol", "protocol",
                        expected.name(), design.interfaces().toString());
            }
        }
        if (design.performance() instanceof HardwareStoragePerformance storage) {
            String expected = design.subtype() == dev.powerup.hardware.HardwareSubtype.NVME_SSD ? "NVME" : "SATA";
            if (design.interfaces().stream().noneMatch(value -> value.protocol().name().startsWith(expected))) {
                context.error("STORAGE_PROTOCOL_MISMATCH", "Storage subtype does not match its interface protocol", "protocol",
                        expected, design.interfaces().toString());
            }
            if (design.interfaces().stream().anyMatch(value -> value.version() != storage.interfaceGeneration())) {
                context.error("INTERFACE_GENERATION_MISMATCH", "Storage generation does not match its interface version",
                        "interfaceGeneration", Integer.toString(storage.interfaceGeneration()), design.interfaces().toString());
            }
        }
        if (design.subtype() == dev.powerup.hardware.HardwareSubtype.CPU
                && design.interfaces().stream().noneMatch(value -> value.protocol() == HardwareInterfaceSpec.Protocol.CPU_BUS)) {
            context.error("CPU_BUS_MISSING", "CPU design does not declare a CPU bus interface", "protocol", "CPU_BUS", "missing");
        }
    }

    private static void checkRequirement(EngineeringDesign design, HardwareCompatibilityRequirement requirement,
                                         EngineeringConstraintProfile profile, EngineeringRuleContext context) {
        switch (requirement.type()) {
            case SOCKET -> {
                if (design.physical().socketRequirements().stream().noneMatch(value -> value.name().equals(requirement.target()))) {
                    context.error("SOCKET_REQUIREMENT_MISMATCH", "Socket requirement does not match the physical specification",
                            "socket", requirement.target(), design.physical().socketRequirements().toString());
                }
            }
            case FORM_FACTOR -> {
                if (!design.physical().formFactor().name().equals(requirement.target())) {
                    context.error("FORM_FACTOR_REQUIREMENT_MISMATCH", "Form factor requirement does not match the design",
                            "formFactor", requirement.target(), design.physical().formFactor().name());
                }
            }
            case PROTOCOL -> {
                if (design.interfaces().stream().noneMatch(value -> value.protocol().name().equals(requirement.target()))) {
                    context.error("PROTOCOL_REQUIREMENT_MISMATCH", "Protocol requirement does not match the design interfaces",
                            "protocol", requirement.target(), design.interfaces().toString());
                }
            }
            case POWER_CONNECTOR -> {
                if (design.electrical().powerConnectors().stream().noneMatch(value -> value.name().equals(requirement.target()))) {
                    context.error("POWER_CONNECTOR_REQUIREMENT_MISMATCH", "Power connector requirement does not match the design",
                            "powerConnector", requirement.target(), design.electrical().powerConnectors().toString());
                }
            }
            case VOLTAGE -> checkVoltageRequirement(design, requirement, profile, context);
            default -> {
            }
        }
    }

    private static void checkVoltageRequirement(EngineeringDesign design, HardwareCompatibilityRequirement requirement,
                                                EngineeringConstraintProfile profile, EngineeringRuleContext context) {
        if (design.electrical().voltageVolts().isEmpty()) {
            context.insufficient("MISSING_VOLTAGE_INFORMATION", "Voltage requirement cannot be checked without a design voltage",
                    "voltageVolts", requirement.target(), "empty");
            return;
        }
        BigDecimal required;
        try {
            required = new BigDecimal(requirement.target());
        } catch (NumberFormatException error) {
            context.error("INVALID_VOLTAGE_REQUIREMENT", "Voltage requirement is not a decimal value", "voltage", requirement.target(),
                    design.electrical().voltageVolts().toString());
            return;
        }
        BigDecimal actual = decimal(design.electrical().voltageVolts().getAsDouble());
        BigDecimal tolerance = limit(profile, EngineeringLimitKey.VOLTAGE_TOLERANCE_PERCENT, context);
        if (tolerance == null) {
            return;
        }
        BigDecimal allowed = required.multiply(tolerance).divide(BigDecimal.valueOf(100), 8, RoundingMode.HALF_UP);
        if (actual.subtract(required).abs().compareTo(allowed) > 0) {
            context.error("VOLTAGE_REQUIREMENT_MISMATCH", "Voltage is outside the allowed tolerance", "voltageVolts",
                    required + " +/- " + allowed.toPlainString(), actual.toPlainString());
        }
    }

    private static boolean requiresInterface(EngineeringDesign design) {
        return switch (design.category()) {
            case PROCESSING, MEMORY, STORAGE -> true;
            default -> false;
        };
    }

    private static void checkDimension(EngineeringRuleContext context, BigDecimal maximum, String parameter, double actual) {
        if (decimal(actual).compareTo(maximum) > 0) {
            context.error("DIMENSION_EXCEEDS_PROFILE", "Physical dimension exceeds the profile limit", parameter,
                    maximum.toPlainString(), decimal(actual).toPlainString());
        }
    }

    private static void checkMaximum(EngineeringRuleContext context, EngineeringConstraintProfile profile,
                                     EngineeringLimitKey key, double actual, String parameter) {
        BigDecimal maximum = limit(profile, key, context);
        if (maximum != null && decimal(actual).compareTo(maximum) > 0) {
            context.error("PERFORMANCE_LIMIT_EXCEEDED", "Performance value exceeds the profile limit", parameter,
                    maximum.toPlainString(), decimal(actual).toPlainString());
        }
    }

    private static void checkMaximum(EngineeringRuleContext context, EngineeringConstraintProfile profile,
                                     EngineeringLimitKey key, long actual, String parameter) {
        BigDecimal maximum = limit(profile, key, context);
        if (maximum != null && BigDecimal.valueOf(actual).compareTo(maximum) > 0) {
            context.error("PERFORMANCE_LIMIT_EXCEEDED", "Performance value exceeds the profile limit", parameter,
                    maximum.toPlainString(), BigDecimal.valueOf(actual).toPlainString());
        }
    }

    private static BigDecimal limit(EngineeringConstraintProfile profile, EngineeringLimitKey key,
                                    EngineeringRuleContext context) {
        EngineeringQuantity value = profile.limits().get(key);
        if (value == null) {
            context.insufficient("PROFILE_LIMIT_MISSING", "Profile does not define a required limit", "profileLimit", key.name(), "missing");
            return null;
        }
        return value.value();
    }

    private static BigDecimal decimal(double value) {
        return EngineeringSupport.decimal(value);
    }
}
