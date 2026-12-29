package dev.powerup.runtime.pbc;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public record PbcVerificationProfile(PbcLimits limits, Set<String> builtinNames, Set<String> exceptionNames,
                                     Set<String> grantedCapabilities,
                                     Map<String, PbcModuleRegistration> moduleRegistry) {
    private static final Set<String> DEFAULT_BUILTINS = Set.of("int", "iter", "len", "next", "close", "range", "print", "Exception",
            "RuntimeError", "TypeError", "ValueError", "NameError", "UnboundLocalError", "ZeroDivisionError",
            "OverflowError", "IndexError", "KeyError", "ImportError", "PermissionError", "MemoryError",
            "RecursionError", "StopIteration", "powerup", "spawn", "cancel");
    private static final Set<String> DEFAULT_EXCEPTIONS = Set.of("Exception", "RuntimeError", "TypeError",
            "ValueError", "NameError", "UnboundLocalError", "ZeroDivisionError", "OverflowError", "IndexError",
            "KeyError", "ImportError", "PermissionError", "MemoryError", "RecursionError", "StopIteration");

    public PbcVerificationProfile {
        limits = Objects.requireNonNull(limits, "limits");
        if (!limits.isWithinFormatCeilings()) {
            throw new IllegalArgumentException("verification limits exceed PBC v1.0 ceilings");
        }
        builtinNames = immutableSet(builtinNames, "builtinNames");
        exceptionNames = immutableSet(exceptionNames, "exceptionNames");
        grantedCapabilities = immutableSet(grantedCapabilities, "grantedCapabilities");
        moduleRegistry = immutableRegistry(moduleRegistry);
    }

    public static PbcVerificationProfile defaults() {
        Map<String, PbcModuleRegistration> modules = new TreeMap<>();
        modules.put("powerup.system", new PbcModuleRegistration(1, 0, Set.of("system")));
        modules.put("powerup.time", new PbcModuleRegistration(1, 0, Set.of("time")));
        modules.put("powerup.storage", new PbcModuleRegistration(1, 0, Set.of("storage")));
        modules.put("powerup.robot", new PbcModuleRegistration(1, 0, Set.of("robot")));
        modules.put("powerup.energy", new PbcModuleRegistration(1, 0, Set.of("energy")));
        modules.put("powerup.machine", new PbcModuleRegistration(1, 0, Set.of("machine")));
        modules.put("powerup.sensor", new PbcModuleRegistration(1, 0, Set.of("sensor")));
        modules.put("powerup.network", new PbcModuleRegistration(1, 0, Set.of("network")));
        return new PbcVerificationProfile(PbcLimits.defaults(), DEFAULT_BUILTINS, DEFAULT_EXCEPTIONS, Set.of(),
                modules);
    }

    public PbcVerificationProfile withLimits(PbcLimits newLimits) {
        return new PbcVerificationProfile(newLimits, builtinNames, exceptionNames, grantedCapabilities,
                moduleRegistry);
    }

    public PbcVerificationProfile withGrantedCapabilities(Set<String> capabilities) {
        return new PbcVerificationProfile(limits, builtinNames, exceptionNames, capabilities, moduleRegistry);
    }

    private static Set<String> immutableSet(Set<String> values, String name) {
        Objects.requireNonNull(values, name);
        TreeSet<String> sorted = new TreeSet<>();
        for (String value : values) {
            sorted.add(Objects.requireNonNull(value, name));
        }
        return Collections.unmodifiableSet(sorted);
    }

    private static Map<String, PbcModuleRegistration> immutableRegistry(
            Map<String, PbcModuleRegistration> values) {
        Objects.requireNonNull(values, "moduleRegistry");
        TreeMap<String, PbcModuleRegistration> sorted = new TreeMap<>();
        for (Map.Entry<String, PbcModuleRegistration> entry : values.entrySet()) {
            sorted.put(Objects.requireNonNull(entry.getKey(), "moduleRegistry"),
                    Objects.requireNonNull(entry.getValue(), "moduleRegistry"));
        }
        return Collections.unmodifiableMap(sorted);
    }
}
