package dev.powerup.hardware;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class FirmwareCompatibilityRule implements HardwareCompatibilityRule {
    private static final HardwareCompatibilityDimension DIMENSION = HardwareCompatibilityDimension.FIRMWARE_PLATFORM;

    @Override
    public String id() {
        return "firmware-compatibility-v1";
    }

    @Override
    public HardwareCompatibilityDimension dimension() {
        return DIMENSION;
    }

    @Override
    public HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input) {
        HardwareCompatibilityAssessment assessment = new HardwareCompatibilityAssessment(DIMENSION);
        List<ComponentModel> components = new ArrayList<>();
        if (input.configuration().isPresent()) {
            for (HardwareConfigurationComponent component : input.configuration().orElseThrow().components()) {
                input.resolve(component.instance()).model()
                        .ifPresent(model -> components.add(new ComponentModel(component.instance(), model)));
            }
        } else {
            if (input.left().isPresent() && input.leftModel().isPresent()) {
                components.add(new ComponentModel(input.left().orElseThrow(), input.leftModel().orElseThrow()));
            }
            if (input.right().isPresent() && input.rightModel().isPresent()) {
                components.add(new ComponentModel(input.right().orElseThrow(), input.rightModel().orElseThrow()));
            }
        }
        evaluate(components, input.platformContext(), assessment);
        return assessment.outcome();
    }

    private void evaluate(List<ComponentModel> components, Optional<HardwarePlatformContext> platform,
                          HardwareCompatibilityAssessment assessment) {
        for (ComponentModel component : components) {
            boolean needsPlatform = requiresPlatform(component.model());
            if (platform.isEmpty()) {
                if (needsPlatform) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "FIRMWARE_METADATA_MISSING",
                                    "No platform firmware metadata is available", component.instance()));
                }
                continue;
            }
            evaluateComponent(component, platform.orElseThrow(), assessment);
        }
    }

    private boolean requiresPlatform(HardwareModel model) {
        return !HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.FIRMWARE).isEmpty()
                || !HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.PLATFORM).isEmpty()
                || HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.PROTOCOL).stream()
                .anyMatch(requirement -> isBootProtocol(requirement.target()))
                || model.performance() instanceof HardwareMemoryPerformance;
    }

    private void evaluateComponent(ComponentModel component, HardwarePlatformContext platform,
                                   HardwareCompatibilityAssessment assessment) {
        HardwareModel model = component.model();
        for (HardwareCompatibilityRequirement requirement
                : HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.FIRMWARE)) {
            evaluateFirmwareRequirement(component.instance(), requirement, platform, assessment);
        }
        for (HardwareCompatibilityRequirement requirement
                : HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.PLATFORM)) {
            evaluatePlatformRequirement(component.instance(), requirement, platform, assessment);
        }
        for (HardwareCompatibilityRequirement requirement
                : HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.PROTOCOL)) {
            if (isBootProtocol(requirement.target())) {
                evaluateBootRequirement(component.instance(), requirement, platform, assessment);
            }
        }
        if (model.performance() instanceof HardwareMemoryPerformance memory) {
            if (platform.memoryTechnologies().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "MEMORY_PLATFORM_METADATA_MISSING",
                                "The platform does not report supported memory technologies", component.instance()));
            } else if (!platform.memoryTechnologies().orElseThrow().contains(memory.memoryTechnology())) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "MEMORY_TECHNOLOGY_UNSUPPORTED",
                                "The platform does not support this memory technology", component.instance(),
                                List.of(HardwareCompatibilityDiagnostic.Value.text("memoryTechnology",
                                        memory.memoryTechnology().name()))));
            }
        }
        boolean secureBootRequired = platform.secureBootRequired().orElse(false)
                || HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.FIRMWARE).stream()
                .anyMatch(requirement -> HardwareFirmwareCapability.SECURE_BOOT.equals(requirement.target()))
                || HardwareCompatibilitySupport.requirements(model, HardwareCompatibilityRequirement.Type.PLATFORM).stream()
                .anyMatch(requirement -> HardwareFirmwareCapability.SECURE_BOOT.equals(requirement.target()));
        if (secureBootRequired) {
            if (platform.secureBootSupported().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "SECURE_BOOT_METADATA_MISSING",
                                "Secure-boot support is not reported by the platform", component.instance()));
            } else if (!platform.secureBootSupported().orElseThrow()) {
                assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "SECURE_BOOT_UNSUPPORTED",
                                "The platform does not support a required secure-boot configuration", component.instance()));
            }
        }
    }

    private void evaluateFirmwareRequirement(HardwareComponentInstance instance,
                                              HardwareCompatibilityRequirement requirement,
                                              HardwarePlatformContext platform,
                                              HardwareCompatibilityAssessment assessment) {
        if (HardwareFirmwareCapability.SECURE_BOOT.equals(requirement.target())) {
            return;
        }
        if (HardwareFirmwareCapability.PLATFORM_FIRMWARE.equals(requirement.target())) {
            if (platform.firmwareVersion().isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "FIRMWARE_VERSION_UNKNOWN",
                                "The platform firmware version is unknown", instance));
                return;
            }
            evaluateVersion(instance, requirement, platform.firmwareVersion().getAsInt(), platform, assessment);
            return;
        }
        if (platform.capabilities().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "FIRMWARE_CAPABILITY_METADATA_MISSING",
                            "The platform does not report firmware capabilities", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.text("capability", requirement.target()))));
            return;
        }
        Optional<HardwareFirmwareCapability> capability = platform.capabilities().orElseThrow().stream()
                .filter(value -> value.identifier().equals(requirement.target())).findFirst();
        if (capability.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "FIRMWARE_CAPABILITY_MISSING",
                            "The platform does not provide a required firmware capability", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.text("capability", requirement.target()))));
            return;
        }
        evaluateVersion(instance, requirement, capability.orElseThrow().version(), platform, assessment);
    }

    private void evaluateVersion(HardwareComponentInstance instance, HardwareCompatibilityRequirement requirement,
                                 int actualVersion, HardwarePlatformContext platform,
                                 HardwareCompatibilityAssessment assessment) {
        if (requirement.minimumVersion() > 0 && actualVersion < requirement.minimumVersion()) {
            assessment.add(HardwareCompatibilityStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "FIRMWARE_UPDATE_REQUIRED",
                            "A firmware or platform update is required", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.number("requiredVersion",
                                    requirement.minimumVersion(), ""),
                                    HardwareCompatibilityDiagnostic.Value.number("actualVersion", actualVersion, ""))));
        } else if (requirement.maximumVersion() > 0 && actualVersion > requirement.maximumVersion()) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "FIRMWARE_VERSION_UNSUPPORTED",
                            "The platform firmware version is newer than the supported range", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.number("actualVersion", actualVersion, ""),
                                    HardwareCompatibilityDiagnostic.Value.number("maximumVersion",
                                            requirement.maximumVersion(), ""))));
        }
    }

    private void evaluatePlatformRequirement(HardwareComponentInstance instance,
                                              HardwareCompatibilityRequirement requirement,
                                              HardwarePlatformContext platform,
                                              HardwareCompatibilityAssessment assessment) {
        if (HardwareFirmwareCapability.SECURE_BOOT.equals(requirement.target())) {
            return;
        }
        if (requirement.target().equals(platform.platformId())) {
            return;
        }
        if (platform.architecture().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "PLATFORM_ARCHITECTURE_UNKNOWN",
                            "The platform architecture is unknown", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
        } else if (!requirement.target().equals(platform.architecture().orElseThrow())) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "PLATFORM_MISMATCH",
                            "The component requires a different platform architecture", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()),
                                    HardwareCompatibilityDiagnostic.Value.text("actual",
                                            platform.architecture().orElseThrow()))));
        }
    }

    private void evaluateBootRequirement(HardwareComponentInstance instance,
                                          HardwareCompatibilityRequirement requirement,
                                          HardwarePlatformContext platform,
                                          HardwareCompatibilityAssessment assessment) {
        HardwareInterfaceSpec.Protocol protocol;
        try {
            protocol = HardwareInterfaceSpec.Protocol.valueOf(requirement.target());
        } catch (IllegalArgumentException exception) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "BOOT_PROTOCOL_UNKNOWN",
                            "The boot protocol requirement is not a recognized typed protocol", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
            return;
        }
        if (platform.bootProtocols().isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "BOOT_METADATA_MISSING",
                            "The platform does not report boot-device support", instance));
        } else if (!platform.bootProtocols().orElseThrow().contains(protocol)) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "BOOT_DEVICE_UNSUPPORTED",
                            "The platform does not support the required boot device", instance,
                            List.of(HardwareCompatibilityDiagnostic.Value.text("protocol", protocol.name()))));
        }
    }

    private boolean isBootProtocol(String target) {
        try {
            return switch (HardwareInterfaceSpec.Protocol.valueOf(target)) {
                case NVME_1_4, NVME_2_0, SATA_3_0, PCIE_4_0, PCIE_5_0, PCIE_6_0 -> true;
                default -> false;
            };
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private record ComponentModel(HardwareComponentInstance instance, HardwareModel model) {
    }
}
