package dev.powerup.blueprint;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class BlueprintPinTypeSystem {
    public static final String EXECUTION_FLOW_TYPE = "powerup:execution";
    private final Map<String, Set<String>> conversions;

    private BlueprintPinTypeSystem(Map<String, Set<String>> conversions) {
        Map<String, Set<String>> copy = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : conversions.entrySet()) {
            copy.put(entry.getKey(), Collections.unmodifiableSet(new TreeSet<>(entry.getValue())));
        }
        this.conversions = Collections.unmodifiableMap(copy);
    }

    public static BlueprintPinTypeSystem exact() {
        return new BlueprintPinTypeSystem(Map.of());
    }

    public BlueprintPinTypeSystem withConversion(String sourceType, String targetType) {
        return withConversion(new BlueprintTypeConversion(sourceType, targetType, false));
    }

    public BlueprintPinTypeSystem withConversion(BlueprintTypeConversion conversion) {
        Objects.requireNonNull(conversion, "conversion");
        if (conversion.lossy()) {
            throw new IllegalArgumentException("Lossy conversions are not supported");
        }
        if (EXECUTION_FLOW_TYPE.equals(conversion.sourceType()) || EXECUTION_FLOW_TYPE.equals(conversion.targetType())) {
            throw new IllegalArgumentException("Execution-flow types cannot use data conversions");
        }
        Map<String, Set<String>> copy = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : conversions.entrySet()) {
            copy.put(entry.getKey(), new TreeSet<>(entry.getValue()));
        }
        copy.computeIfAbsent(conversion.sourceType(), ignored -> new TreeSet<>()).add(conversion.targetType());
        return new BlueprintPinTypeSystem(copy);
    }

    public BlueprintTypeCompatibility compatibility(String sourceType, String targetType) {
        if (sourceType == null || targetType == null) {
            return BlueprintTypeCompatibility.INCOMPATIBLE;
        }
        if (sourceType.equals(targetType)) {
            return BlueprintTypeCompatibility.EXACT;
        }
        Set<String> targets = conversions.get(sourceType);
        return targets != null && targets.contains(targetType) ? BlueprintTypeCompatibility.CONVERSION
                : BlueprintTypeCompatibility.INCOMPATIBLE;
    }

    public BlueprintTypeCompatibility compatibility(BlueprintPinDefinition source, BlueprintPinDefinition target) {
        if (source == null || target == null) {
            return BlueprintTypeCompatibility.INCOMPATIBLE;
        }
        if (source.kind() != target.kind()) {
            return BlueprintTypeCompatibility.EXECUTION_FLOW_MISMATCH;
        }
        if (source.kind() == BlueprintPinKind.EXECUTION_FLOW) {
            return source.dataType().equals(target.dataType()) ? BlueprintTypeCompatibility.EXACT
                    : BlueprintTypeCompatibility.INCOMPATIBLE;
        }
        return compatibility(source.dataType(), target.dataType());
    }

    public boolean areCompatible(BlueprintPinDefinition source, BlueprintPinDefinition target) {
        BlueprintTypeCompatibility compatibility = compatibility(source, target);
        return compatibility == BlueprintTypeCompatibility.EXACT
                || compatibility == BlueprintTypeCompatibility.CONVERSION;
    }

    public Map<String, Set<String>> conversions() {
        return conversions;
    }
}
