package dev.powerup.hardware;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public record HardwareCompatibilityRuleInput(HardwareModelRegistry registry,
                                              Optional<HardwareConfiguration> configuration,
                                              Optional<HardwareComponentInstance> left,
                                              Optional<HardwareComponentInstance> right,
                                              Optional<HardwarePlatformContext> platform,
                                              Map<HardwareComponentInstance, HardwareModelResolution> resolutions) {
    public HardwareCompatibilityRuleInput {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
        Objects.requireNonNull(platform, "platform");
        resolutions = Map.copyOf(Objects.requireNonNull(resolutions, "resolutions"));
    }

    public static HardwareCompatibilityRuleInput pair(HardwareModelRegistry registry, HardwareComponentInstance left,
                                                       HardwareComponentInstance right) {
        return pair(registry, left, right, Optional.empty());
    }

    public static HardwareCompatibilityRuleInput pair(HardwareModelRegistry registry, HardwareComponentInstance left,
                                                       HardwareComponentInstance right,
                                                       HardwarePlatformContext platform) {
        return pair(registry, left, right, Optional.of(platform));
    }

    public static HardwareCompatibilityRuleInput pair(HardwareModelRegistry registry, HardwareComponentInstance left,
                                                       HardwareComponentInstance right,
                                                       Optional<HardwarePlatformContext> platform) {
        return new HardwareCompatibilityRuleInput(registry, Optional.empty(), Optional.of(left), Optional.of(right), platform,
                resolutions(registry, List.of(left, right)));
    }

    public static HardwareCompatibilityRuleInput configuration(HardwareModelRegistry registry,
                                                                HardwareConfiguration configuration) {
        return new HardwareCompatibilityRuleInput(registry, Optional.of(configuration), Optional.empty(), Optional.empty(),
                configuration.platform(), resolutions(registry, configuration.components().stream()
                .map(HardwareConfigurationComponent::instance).toList()));
    }

    public Optional<HardwareModel> leftModel() {
        return left.flatMap(value -> resolve(value).model());
    }

    public Optional<HardwareModel> rightModel() {
        return right.flatMap(value -> resolve(value).model());
    }

    public HardwareModelReferenceStatus leftStatus() {
        return left.map(value -> resolve(value).status())
                .orElse(HardwareModelReferenceStatus.UNKNOWN_MODEL);
    }

    public HardwareModelReferenceStatus rightStatus() {
        return right.map(value -> resolve(value).status())
                .orElse(HardwareModelReferenceStatus.UNKNOWN_MODEL);
    }

    public Optional<HardwarePlatformContext> platformContext() {
        return platform.isPresent() ? platform : configuration.flatMap(HardwareConfiguration::platform);
    }

    public Optional<HardwareConfigurationComponent> configurationComponent(UUID id) {
        return configuration.flatMap(value -> value.components().stream()
                .filter(component -> component.instance().id().equals(id)).findFirst());
    }

    public Optional<HardwarePortProfile> port(HardwareComponentPortRef ref) {
        return HardwareCompatibilitySupport.port(this, ref);
    }

    public Optional<HardwarePowerPortProfile> powerPort(HardwareComponentPortRef ref) {
        return HardwareCompatibilitySupport.powerPort(this, ref);
    }

    public HardwareModelResolution resolve(HardwareComponentInstance instance) {
        HardwareModelResolution resolved = resolutions.get(instance);
        return resolved != null ? resolved : HardwareCompatibilitySupport.resolution(registry, instance);
    }

    private static Map<HardwareComponentInstance, HardwareModelResolution> resolutions(
            HardwareModelRegistry registry, List<HardwareComponentInstance> instances) {
        Map<HardwareComponentInstance, HardwareModelResolution> result = new LinkedHashMap<>();
        for (HardwareComponentInstance instance : instances) {
            result.put(instance, HardwareCompatibilitySupport.resolution(registry, instance));
        }
        return Collections.unmodifiableMap(result);
    }
}
