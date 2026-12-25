package dev.powerup.hardware.engineering;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class EngineeringProfileRegistry {
    private final TreeMap<String, EngineeringConstraintProfile> profiles = new TreeMap<>();

    public static EngineeringProfileRegistry withBuiltins() {
        EngineeringProfileRegistry registry = new EngineeringProfileRegistry();
        registry.register(EngineeringProfiles.tier1());
        registry.register(EngineeringProfiles.tier2());
        return registry;
    }

    public void register(EngineeringConstraintProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (profiles.size() >= EngineeringLimits.MAX_PROFILES && !profiles.containsKey(profile.profileId())) {
            throw new EngineeringException("PROFILE_REGISTRY_FULL", "Engineering profile registry is full");
        }
        if (profiles.putIfAbsent(profile.profileId(), profile) != null) {
            throw new EngineeringException("DUPLICATE_PROFILE", "Duplicate engineering profile: " + profile.profileId());
        }
    }

    public Optional<EngineeringConstraintProfile> find(String profileId) {
        return Optional.ofNullable(profiles.get(Objects.requireNonNull(profileId, "profileId")));
    }

    public EngineeringConstraintProfile require(String profileId) {
        return find(profileId).orElseThrow(() -> new EngineeringException("PROFILE_NOT_FOUND",
                "Unknown engineering profile: " + profileId));
    }

    public List<EngineeringConstraintProfile> profiles() {
        return List.copyOf(new ArrayList<>(profiles.values()));
    }

    public int size() {
        return profiles.size();
    }
}
