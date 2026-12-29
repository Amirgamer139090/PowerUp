package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareCategory;
import dev.powerup.hardware.HardwareCompatibilityRequirement;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwarePerformanceSpec;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwareSubtype;
import dev.powerup.hardware.HardwareTechnology;
import dev.powerup.hardware.manufacturing.ManufacturingCapability;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class EngineeringDesign {
    private static final Comparator<HardwareInterfaceSpec> INTERFACE_ORDER = Comparator
            .comparing((HardwareInterfaceSpec value) -> value.type().name())
            .thenComparing(HardwareInterfaceSpec::connectorType)
            .thenComparing(HardwareInterfaceSpec::protocol)
            .thenComparingInt(HardwareInterfaceSpec::version);
    private static final Comparator<HardwareCompatibilityRequirement> REQUIREMENT_ORDER = Comparator
            .comparing((HardwareCompatibilityRequirement value) -> value.type().name())
            .thenComparing(HardwareCompatibilityRequirement::target)
            .thenComparingInt(HardwareCompatibilityRequirement::minimumVersion)
            .thenComparingInt(HardwareCompatibilityRequirement::maximumVersion);

    private final EngineeringDesignKey key;
    private final UUID ownerId;
    private final String displayName;
    private final String description;
    private final String manufacturer;
    private final HardwareCategory category;
    private final HardwareSubtype subtype;
    private final int technologyTier;
    private final Set<ManufacturingCapability> requiredCapabilities;
    private final HardwarePhysicalSpec physical;
    private final HardwareElectricalSpec electrical;
    private final List<HardwareInterfaceSpec> interfaces;
    private final HardwarePerformanceSpec performance;
    private final Set<HardwareCompatibilityRequirement> compatibilityRequirements;
    private final Set<HardwareTechnology> requiredTechnologies;
    private final EngineeringDesignState state;

    private EngineeringDesign(Builder builder) {
        this.key = Objects.requireNonNull(builder.key, "key");
        this.ownerId = builder.ownerId;
        this.displayName = EngineeringSupport.text("displayName", builder.displayName,
                EngineeringLimits.MAX_NAME_LENGTH, false);
        this.description = EngineeringSupport.text("description", builder.description,
                EngineeringLimits.MAX_DESCRIPTION_LENGTH, true);
        this.manufacturer = EngineeringSupport.text("manufacturer", builder.manufacturer,
                EngineeringLimits.MAX_NAME_LENGTH, false);
        EngineeringSupport.utf8Bound("displayName", this.displayName, EngineeringLimits.MAX_NAME_LENGTH);
        EngineeringSupport.utf8Bound("manufacturer", this.manufacturer, EngineeringLimits.MAX_NAME_LENGTH);
        EngineeringSupport.utf8Bound("description", this.description, 4_096);
        this.category = Objects.requireNonNull(builder.category, "category");
        this.subtype = Objects.requireNonNull(builder.subtype, "subtype");
        if (category != subtype.category()) {
            throw new IllegalArgumentException("Engineering design category does not match its subtype");
        }
        if (builder.technologyTier < 1 || builder.technologyTier > EngineeringLimits.MAX_TECHNOLOGY_TIER) {
            throw new IllegalArgumentException("Invalid engineering technology tier");
        }
        this.technologyTier = builder.technologyTier;
        this.requiredCapabilities = EngineeringSupport.orderedSet(builder.requiredCapabilities,
                Comparator.comparing(ManufacturingCapability::id));
        if (requiredCapabilities.size() > EngineeringLimits.MAX_CAPABILITIES) {
            throw new IllegalArgumentException("Too many engineering capabilities");
        }
        this.physical = Objects.requireNonNull(builder.physical, "physical");
        this.electrical = Objects.requireNonNull(builder.electrical, "electrical");
        this.interfaces = EngineeringSupport.sortedList(builder.interfaces, INTERFACE_ORDER);
        if (interfaces.size() > EngineeringLimits.MAX_INTERFACES
                || new java.util.HashSet<>(interfaces).size() != interfaces.size()) {
            throw new IllegalArgumentException("Invalid engineering interfaces");
        }
        this.performance = Objects.requireNonNull(builder.performance, "performance");
        if (performance.kind() != EngineeringSupport.expectedPerformance(category)
                && !(category == HardwareCategory.PERIPHERAL
                && performance.kind() == dev.powerup.hardware.HardwarePerformanceKind.PERIPHERAL_TYPED)) {
            throw new IllegalArgumentException("Engineering performance does not match its category");
        }
        this.compatibilityRequirements = EngineeringSupport.orderedSet(builder.compatibilityRequirements,
                REQUIREMENT_ORDER);
        if (compatibilityRequirements.size() > EngineeringLimits.MAX_REQUIREMENTS) {
            throw new IllegalArgumentException("Too many engineering compatibility requirements");
        }
        this.requiredTechnologies = EngineeringSupport.enumSet(builder.requiredTechnologies);
        if (requiredTechnologies.size() > EngineeringLimits.MAX_TECHNOLOGIES) {
            throw new IllegalArgumentException("Too many engineering technologies");
        }
        this.state = Objects.requireNonNull(builder.state, "state");
        for (HardwareCompatibilityRequirement requirement : compatibilityRequirements) {
            EngineeringSupport.text("compatibilityTarget", requirement.target(), EngineeringLimits.MAX_NAME_LENGTH, false);
            EngineeringSupport.utf8Bound("compatibilityTarget", requirement.target(), EngineeringLimits.MAX_NAME_LENGTH);
        }
        EngineeringModelConverter.toModel(this);
    }

    public EngineeringDesignKey key() {
        return key;
    }

    public Optional<UUID> ownerId() {
        return Optional.ofNullable(ownerId);
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public String manufacturer() {
        return manufacturer;
    }

    public HardwareCategory category() {
        return category;
    }

    public HardwareSubtype subtype() {
        return subtype;
    }

    public int technologyTier() {
        return technologyTier;
    }

    public Set<ManufacturingCapability> requiredCapabilities() {
        return requiredCapabilities;
    }

    public HardwarePhysicalSpec physical() {
        return physical;
    }

    public HardwareElectricalSpec electrical() {
        return electrical;
    }

    public List<HardwareInterfaceSpec> interfaces() {
        return interfaces;
    }

    public HardwarePerformanceSpec performance() {
        return performance;
    }

    public Set<HardwareCompatibilityRequirement> compatibilityRequirements() {
        return compatibilityRequirements;
    }

    public Set<HardwareTechnology> requiredTechnologies() {
        return requiredTechnologies;
    }

    public EngineeringDesignState state() {
        return state;
    }

    public Builder toBuilder() {
        return new Builder()
                .key(key)
                .ownerId(ownerId)
                .displayName(displayName)
                .description(description)
                .manufacturer(manufacturer)
                .category(category)
                .subtype(subtype)
                .technologyTier(technologyTier)
                .requiredCapabilities(requiredCapabilities)
                .physical(physical)
                .electrical(electrical)
                .interfaces(interfaces)
                .performance(performance)
                .compatibilityRequirements(compatibilityRequirements)
                .requiredTechnologies(requiredTechnologies)
                .state(state);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof EngineeringDesign that && key.equals(that.key) && Objects.equals(ownerId, that.ownerId)
                && displayName.equals(that.displayName) && description.equals(that.description)
                && manufacturer.equals(that.manufacturer) && category == that.category && subtype == that.subtype
                && technologyTier == that.technologyTier && requiredCapabilities.equals(that.requiredCapabilities)
                && physical.equals(that.physical) && electrical.equals(that.electrical)
                && interfaces.equals(that.interfaces) && performance.equals(that.performance)
                && compatibilityRequirements.equals(that.compatibilityRequirements)
                && requiredTechnologies.equals(that.requiredTechnologies) && state == that.state;
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, ownerId, displayName, description, manufacturer, category, subtype, technologyTier,
                requiredCapabilities, physical, electrical, interfaces, performance, compatibilityRequirements,
                requiredTechnologies, state);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private EngineeringDesignKey key;
        private UUID ownerId;
        private String displayName;
        private String description = "";
        private String manufacturer;
        private HardwareCategory category;
        private HardwareSubtype subtype;
        private int technologyTier = 1;
        private Set<ManufacturingCapability> requiredCapabilities = Set.of();
        private HardwarePhysicalSpec physical;
        private HardwareElectricalSpec electrical;
        private List<HardwareInterfaceSpec> interfaces = List.of();
        private HardwarePerformanceSpec performance;
        private Set<HardwareCompatibilityRequirement> compatibilityRequirements = Set.of();
        private Set<HardwareTechnology> requiredTechnologies = Set.of();
        private EngineeringDesignState state = EngineeringDesignState.DRAFT;

        public Builder key(EngineeringDesignKey value) {
            this.key = value;
            return this;
        }

        public Builder ownerId(UUID value) {
            this.ownerId = value;
            return this;
        }

        public Builder displayName(String value) {
            this.displayName = value;
            return this;
        }

        public Builder description(String value) {
            this.description = value;
            return this;
        }

        public Builder manufacturer(String value) {
            this.manufacturer = value;
            return this;
        }

        public Builder category(HardwareCategory value) {
            this.category = value;
            return this;
        }

        public Builder subtype(HardwareSubtype value) {
            this.subtype = value;
            return this;
        }

        public Builder technologyTier(int value) {
            this.technologyTier = value;
            return this;
        }

        public Builder requiredCapabilities(Set<ManufacturingCapability> value) {
            this.requiredCapabilities = value == null ? null : new java.util.LinkedHashSet<>(value);
            return this;
        }

        public Builder physical(HardwarePhysicalSpec value) {
            this.physical = value;
            return this;
        }

        public Builder electrical(HardwareElectricalSpec value) {
            this.electrical = value;
            return this;
        }

        public Builder interfaces(List<HardwareInterfaceSpec> value) {
            this.interfaces = value == null ? null : new ArrayList<>(value);
            return this;
        }

        public Builder performance(HardwarePerformanceSpec value) {
            this.performance = value;
            return this;
        }

        public Builder compatibilityRequirements(Set<HardwareCompatibilityRequirement> value) {
            this.compatibilityRequirements = value == null ? null : new java.util.LinkedHashSet<>(value);
            return this;
        }

        public Builder requiredTechnologies(Set<HardwareTechnology> value) {
            this.requiredTechnologies = value == null ? null : new java.util.LinkedHashSet<>(value);
            return this;
        }

        public Builder state(EngineeringDesignState value) {
            this.state = value;
            return this;
        }

        public EngineeringDesign build() {
            return new EngineeringDesign(this);
        }
    }
}
