package dev.powerup.runtime.pbc;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public record PbcModuleRegistration(int apiMajor, int apiMinor, Set<String> capabilities) {
    public PbcModuleRegistration {
        if (apiMajor <= 0 || apiMajor >= 0xFFFF || apiMinor < 0 || apiMinor >= 0xFFFF) {
            throw new IllegalArgumentException("invalid module API version");
        }
        capabilities = immutableSet(capabilities);
    }

    private static Set<String> immutableSet(Set<String> values) {
        Objects.requireNonNull(values, "capabilities");
        TreeSet<String> sorted = new TreeSet<>();
        for (String value : values) {
            sorted.add(Objects.requireNonNull(value, "capability"));
        }
        return Collections.unmodifiableSet(sorted);
    }
}
