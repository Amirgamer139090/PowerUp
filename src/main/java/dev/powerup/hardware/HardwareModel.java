package dev.powerup.hardware;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record HardwareModel(HardwareModelKey key, HardwareCategory category, HardwareSubtype subtype, String modelName,
                            String manufacturer, HardwarePhysicalSpec physical, HardwareElectricalSpec electrical,
                            List<HardwareInterfaceSpec> interfaces, HardwarePerformanceSpec performance,
                            Set<HardwareCompatibilityRequirement> compatibilityRequirements,
                            Set<HardwareTechnology> requiredTechnologies, HardwareModelProvenance provenance,
                            HardwareModelOrigin origin, boolean obsolete) {
    private static final Comparator<HardwareInterfaceSpec> INTERFACE_ORDER = Comparator
            .comparing((HardwareInterfaceSpec value) -> value.type().name())
            .thenComparing(value -> value.connectorType().name())
            .thenComparing(value -> value.protocol().name())
            .thenComparingInt(HardwareInterfaceSpec::version);
    private static final Comparator<HardwareCompatibilityRequirement> COMPATIBILITY_ORDER = Comparator
            .comparing((HardwareCompatibilityRequirement value) -> value.type().name())
            .thenComparing(HardwareCompatibilityRequirement::target)
            .thenComparingInt(HardwareCompatibilityRequirement::minimumVersion)
            .thenComparingInt(HardwareCompatibilityRequirement::maximumVersion);
    private static final Comparator<HardwareTechnology> TECHNOLOGY_ORDER = Comparator.comparing(Enum::name);

    public HardwareModel(HardwareModelKey key, HardwareCategory category, HardwareSubtype subtype, String modelName,
                         String manufacturer, HardwarePhysicalSpec physical, HardwareElectricalSpec electrical,
                         List<HardwareInterfaceSpec> interfaces, HardwarePerformanceSpec performance,
                         Set<HardwareCompatibilityRequirement> compatibilityRequirements,
                         Set<HardwareTechnology> requiredTechnologies, HardwareModelProvenance provenance,
                         HardwareModelOrigin origin, boolean obsolete) {
        this.key = Objects.requireNonNull(key, "key");
        this.category = Objects.requireNonNull(category, "category");
        this.subtype = Objects.requireNonNull(subtype, "subtype");
        this.modelName = HardwareSpecSupport.text("modelName", modelName, 128);
        this.manufacturer = HardwareSpecSupport.text("manufacturer", manufacturer, 128);
        this.physical = Objects.requireNonNull(physical, "physical");
        this.electrical = Objects.requireNonNull(electrical, "electrical");
        this.interfaces = HardwareSpecSupport.sortedList(Objects.requireNonNull(interfaces, "interfaces"), INTERFACE_ORDER);
        this.performance = Objects.requireNonNull(performance, "performance");
        this.compatibilityRequirements = HardwareSpecSupport.orderedSet(
                Objects.requireNonNull(compatibilityRequirements, "compatibilityRequirements"), COMPATIBILITY_ORDER);
        this.requiredTechnologies = HardwareSpecSupport.orderedSet(
                Objects.requireNonNull(requiredTechnologies, "requiredTechnologies"), TECHNOLOGY_ORDER);
        this.provenance = Objects.requireNonNull(provenance, "provenance");
        this.origin = Objects.requireNonNull(origin, "origin");
        this.obsolete = obsolete;
        HardwareValidationResult validation = HardwareModelValidator.validate(this);
        if (!validation.valid()) {
            throw new HardwareModelDefinitionException(validation.diagnostics());
        }
    }

    public String modelId() {
        return key.modelId();
    }

    public int revision() {
        return key.revision();
    }
}
