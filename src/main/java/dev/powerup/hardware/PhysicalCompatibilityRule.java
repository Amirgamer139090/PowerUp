package dev.powerup.hardware;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class PhysicalCompatibilityRule implements HardwareCompatibilityRule {
    private static final HardwareCompatibilityDimension DIMENSION = HardwareCompatibilityDimension.PHYSICAL;

    @Override
    public String id() {
        return "physical-compatibility-v1";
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
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "PHYSICAL_METADATA_MISSING",
                            "Physical model metadata is unavailable", input.left().stream().toList()));
            return;
        }
        HardwareModel first = left.orElseThrow();
        HardwareModel second = right.orElseThrow();
        if (!HardwareCompatibilitySupport.physicalRelationship(first, second)) {
            return;
        }
        evaluateDirection(input.left().orElseThrow(), input.right().orElseThrow(), first, second, assessment);
        evaluateDirection(input.right().orElseThrow(), input.left().orElseThrow(), second, first, assessment);
        evaluateImplicitPair(first, second, input.left().orElseThrow(), input.right().orElseThrow(), assessment);
        if (HardwareCompatibilitySupport.isCase(first) && requiresClearance(second)
                || HardwareCompatibilitySupport.isCase(second) && requiresClearance(first)) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "CLEARANCE_UNKNOWN",
                            "Case clearance is not available for this pairwise evaluation",
                            List.of(input.left().orElseThrow(), input.right().orElseThrow())));
        }
        evaluateIntegratedRestriction(first, second, input.left().orElseThrow(), input.right().orElseThrow(), assessment);
    }

    private void evaluateConfiguration(HardwareCompatibilityRuleInput input,
                                       HardwareCompatibilityAssessment assessment) {
        HardwareConfiguration configuration = input.configuration().orElseThrow();
        List<HardwareConfigurationComponent> components = configuration.components();
        for (int firstIndex = 0; firstIndex < components.size(); firstIndex++) {
            HardwareConfigurationComponent firstComponent = components.get(firstIndex);
            Optional<HardwareModel> firstModel = model(input, firstComponent.instance());
            if (firstModel.isEmpty()) {
                continue;
            }
            for (int secondIndex = firstIndex + 1; secondIndex < components.size(); secondIndex++) {
                HardwareConfigurationComponent secondComponent = components.get(secondIndex);
                Optional<HardwareModel> secondModel = model(input, secondComponent.instance());
                if (secondModel.isEmpty()
                        || !HardwareCompatibilitySupport.physicalRelationship(firstModel.orElseThrow(),
                        secondModel.orElseThrow())) {
                    continue;
                }
                evaluateDirection(firstComponent.instance(), secondComponent.instance(), firstModel.orElseThrow(),
                        secondModel.orElseThrow(), assessment);
                evaluateDirection(secondComponent.instance(), firstComponent.instance(), secondModel.orElseThrow(),
                        firstModel.orElseThrow(), assessment);
                evaluateImplicitPair(firstModel.orElseThrow(), secondModel.orElseThrow(), firstComponent.instance(),
                        secondComponent.instance(), assessment);
                evaluateIntegratedRestriction(firstModel.orElseThrow(), secondModel.orElseThrow(),
                        firstComponent.instance(), secondComponent.instance(), assessment);
                if (HardwareCompatibilitySupport.isCase(firstModel.orElseThrow()) && requiresClearance(secondModel.orElseThrow())
                        && !hasClearance(secondComponent)) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "CLEARANCE_UNKNOWN",
                                    "The case configuration has no clearance for the component", secondComponent.instance()));
                }
                if (HardwareCompatibilitySupport.isCase(secondModel.orElseThrow()) && requiresClearance(firstModel.orElseThrow())
                        && !hasClearance(firstComponent)) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "CLEARANCE_UNKNOWN",
                                    "The case configuration has no clearance for the component", firstComponent.instance()));
                }
            }
            firstModel.ifPresent(model -> evaluateAssignments(input, firstComponent, model, assessment));
        }
    }

    private Optional<HardwareModel> model(HardwareCompatibilityRuleInput input, HardwareComponentInstance instance) {
        return input.resolve(instance).model();
    }

    private void evaluateDirection(HardwareComponentInstance sourceInstance, HardwareComponentInstance targetInstance,
                                   HardwareModel source, HardwareModel target,
                                   HardwareCompatibilityAssessment assessment) {
        for (HardwareCompatibilityRequirement.Type type : List.of(HardwareCompatibilityRequirement.Type.SOCKET,
                HardwareCompatibilityRequirement.Type.SLOT, HardwareCompatibilityRequirement.Type.FORM_FACTOR)) {
            for (HardwareCompatibilityRequirement requirement
                    : HardwareCompatibilitySupport.requirements(source, type)) {
                if (!requirementApplies(type, source, target)) {
                    continue;
                }
                Set<String> provided = HardwareCompatibilitySupport.provided(target, type);
                if (provided.isEmpty()) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "PHYSICAL_METADATA_MISSING",
                                    "The target does not provide physical metadata for " + requirement.target(),
                                    List.of(sourceInstance, targetInstance),
                                    List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()))));
                } else if (!provided.contains(requirement.target())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, mismatchCode(type),
                                    "Physical requirement " + requirement.target() + " is not provided by the target",
                                    List.of(sourceInstance, targetInstance),
                                    List.of(HardwareCompatibilityDiagnostic.Value.text("required", requirement.target()),
                                            HardwareCompatibilityDiagnostic.Value.text("provided", provided.toString()))));
                }
            }
        }
    }

    private boolean requirementApplies(HardwareCompatibilityRequirement.Type type, HardwareModel source,
                                       HardwareModel target) {
        return switch (type) {
            case SOCKET -> HardwareCompatibilitySupport.isMotherboard(source)
                    && (HardwareCompatibilitySupport.isProcessor(target) || HardwareCompatibilitySupport.isCooling(target))
                    || HardwareCompatibilitySupport.isMotherboard(target)
                    && (HardwareCompatibilitySupport.isProcessor(source) || HardwareCompatibilitySupport.isMemory(source)
                    || HardwareCompatibilitySupport.isCooling(source));
            case SLOT -> (HardwareCompatibilitySupport.isMotherboard(target) || HardwareCompatibilitySupport.isCase(target)
                    || target.subtype() == HardwareSubtype.SERVER_CHASSIS_BACKPLANE)
                    && (HardwareCompatibilitySupport.isMemory(source) || HardwareCompatibilitySupport.isStorage(source)
                    || HardwareCompatibilitySupport.isCooling(source) || HardwareCompatibilitySupport.isExpansion(source))
                    || (HardwareCompatibilitySupport.isMotherboard(source) || HardwareCompatibilitySupport.isCase(source))
                    && (HardwareCompatibilitySupport.isMemory(target) || HardwareCompatibilitySupport.isStorage(target)
                    || HardwareCompatibilitySupport.isCooling(target) || HardwareCompatibilitySupport.isExpansion(target));
            case FORM_FACTOR -> HardwareCompatibilitySupport.isMotherboard(source) && HardwareCompatibilitySupport.isCase(target)
                    || HardwareCompatibilitySupport.isCase(source) && HardwareCompatibilitySupport.isMotherboard(target);
            default -> false;
        };
    }

    private void evaluateImplicitPair(HardwareModel first, HardwareModel second,
                                      HardwareComponentInstance firstInstance, HardwareComponentInstance secondInstance,
                                      HardwareCompatibilityAssessment assessment) {
        if (HardwareCompatibilitySupport.isMotherboard(first)
                && (HardwareCompatibilitySupport.isProcessor(second) || HardwareCompatibilitySupport.isCooling(second))
                || HardwareCompatibilitySupport.isMotherboard(second)
                && (HardwareCompatibilitySupport.isProcessor(first) || HardwareCompatibilitySupport.isCooling(first))) {
            compareProvided(first, second, HardwareCompatibilityRequirement.Type.SOCKET, firstInstance, secondInstance,
                    assessment, "SOCKET_MISMATCH", "SOCKET_METADATA_MISSING");
        }
        if (HardwareCompatibilitySupport.isMotherboard(first) && HardwareCompatibilitySupport.isMemory(second)
                || HardwareCompatibilitySupport.isMotherboard(second) && HardwareCompatibilitySupport.isMemory(first)
                || HardwareCompatibilitySupport.isMotherboard(first) && HardwareCompatibilitySupport.isStorage(second)
                || HardwareCompatibilitySupport.isMotherboard(second) && HardwareCompatibilitySupport.isStorage(first)
                || HardwareCompatibilitySupport.isMotherboard(first) && HardwareCompatibilitySupport.isCooling(second)
                || HardwareCompatibilitySupport.isMotherboard(second) && HardwareCompatibilitySupport.isCooling(first)
                || HardwareCompatibilitySupport.isMotherboard(first) && HardwareCompatibilitySupport.isExpansion(second)
                || HardwareCompatibilitySupport.isMotherboard(second) && HardwareCompatibilitySupport.isExpansion(first)
                || first.subtype() == HardwareSubtype.SERVER_CHASSIS_BACKPLANE && HardwareCompatibilitySupport.isStorage(second)
                || second.subtype() == HardwareSubtype.SERVER_CHASSIS_BACKPLANE && HardwareCompatibilitySupport.isStorage(first)) {
            compareProvided(first, second, HardwareCompatibilityRequirement.Type.SLOT, firstInstance, secondInstance,
                    assessment, "SLOT_MISMATCH", "SLOT_METADATA_MISSING");
        }
        if (HardwareCompatibilitySupport.isMotherboard(first) && HardwareCompatibilitySupport.isCase(second)
                || HardwareCompatibilitySupport.isCase(first) && HardwareCompatibilitySupport.isMotherboard(second)) {
            if (HardwareCompatibilitySupport.requirements(first, HardwareCompatibilityRequirement.Type.FORM_FACTOR).isEmpty()
                    && HardwareCompatibilitySupport.requirements(second,
                    HardwareCompatibilityRequirement.Type.FORM_FACTOR).isEmpty()) {
                assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                        HardwareCompatibilitySupport.diagnostic(DIMENSION, "FORM_FACTOR_COMPATIBILITY_UNKNOWN",
                                "Motherboard and case form-factor requirements are not defined",
                                List.of(firstInstance, secondInstance)));
            }
        }
    }

    private void compareProvided(HardwareModel first, HardwareModel second,
                                 HardwareCompatibilityRequirement.Type type,
                                 HardwareComponentInstance firstInstance, HardwareComponentInstance secondInstance,
                                 HardwareCompatibilityAssessment assessment, String mismatchCode, String missingCode) {
        Set<String> firstProvided = HardwareCompatibilitySupport.provided(first, type);
        Set<String> secondProvided = HardwareCompatibilitySupport.provided(second, type);
        if (firstProvided.isEmpty() || secondProvided.isEmpty()) {
            assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, missingCode,
                            "Physical compatibility metadata is incomplete", List.of(firstInstance, secondInstance)));
        } else if (firstProvided.stream().noneMatch(secondProvided::contains)) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, mismatchCode,
                            "The components provide no common physical interface", List.of(firstInstance, secondInstance),
                            List.of(HardwareCompatibilityDiagnostic.Value.text("first", firstProvided.toString()),
                                    HardwareCompatibilityDiagnostic.Value.text("second", secondProvided.toString()))));
        }
    }

    private void evaluateAssignments(HardwareCompatibilityRuleInput input, HardwareConfigurationComponent component,
                                     HardwareModel model, HardwareCompatibilityAssessment assessment) {
        for (HardwareSlotAssignment slot : component.slots()) {
            if (slot.socket().isPresent()) {
                Set<String> sockets = HardwareCompatibilitySupport.provided(model,
                        HardwareCompatibilityRequirement.Type.SOCKET);
                if (sockets.isEmpty()) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "SOCKET_METADATA_MISSING",
                                    "The component socket metadata is missing", component.instance()));
                } else if (!sockets.contains(slot.socket().orElseThrow().name())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "SOCKET_MISMATCH",
                                    "The assigned socket does not support the component", component.instance(),
                                    List.of(HardwareCompatibilityDiagnostic.Value.text("required",
                                            slot.socket().orElseThrow().name()))));
                }
            }
            if (!slot.mounts().isEmpty()) {
                Set<String> mounts = HardwareCompatibilitySupport.provided(model, HardwareCompatibilityRequirement.Type.SLOT);
                if (mounts.isEmpty()) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "SLOT_METADATA_MISSING",
                                    "The component mounting metadata is missing", component.instance()));
                } else if (mounts.stream().noneMatch(slot.mounts().stream().map(Enum::name).toList()::contains)) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "SLOT_MISMATCH",
                                    "The assigned mounting location does not support the component", component.instance()));
                }
            }
            if (requiresClearance(model) && clearsWithSlot(slot)) {
                if (slot.clearance().isEmpty()) {
                    assessment.add(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "CLEARANCE_UNKNOWN",
                                    "The assigned location has no clearance metadata", component.instance()));
                } else if (!slot.clearance().orElseThrow().contains(model.physical())) {
                    assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                            HardwareCompatibilitySupport.diagnostic(DIMENSION, "INSUFFICIENT_CLEARANCE",
                                    "The component dimensions exceed the assigned clearance", component.instance(),
                                    List.of(HardwareCompatibilityDiagnostic.Value.number("componentWidth",
                                            model.physical().widthMillimeters(), "mm"),
                                            HardwareCompatibilityDiagnostic.Value.number("availableWidth",
                                                    slot.clearance().orElseThrow().widthMillimeters(), "mm"))));
                }
            }
        }
    }

    private boolean hasClearance(HardwareConfigurationComponent component) {
        return component.slots().stream().anyMatch(slot -> slot.clearance().isPresent());
    }

    private boolean clearsWithSlot(HardwareSlotAssignment slot) {
        return slot.kind() == HardwareSlotKind.CASE_BAY || slot.kind() == HardwareSlotKind.COOLING_MOUNT
                || slot.kind() == HardwareSlotKind.EXPANSION_SLOT || slot.kind() == HardwareSlotKind.STORAGE_SLOT
                || slot.kind() == HardwareSlotKind.BACKPLANE;
    }

    private boolean requiresClearance(HardwareModel model) {
        return model.subtype() == HardwareSubtype.GPU || HardwareCompatibilitySupport.isCooling(model)
                || HardwareCompatibilitySupport.isStorage(model) || HardwareCompatibilitySupport.isExpansion(model);
    }

    private void evaluateIntegratedRestriction(HardwareModel first, HardwareModel second,
                                                HardwareComponentInstance firstInstance,
                                                HardwareComponentInstance secondInstance,
                                                HardwareCompatibilityAssessment assessment) {
        if (first.subtype() == HardwareSubtype.LAPTOP_INTEGRATED && second.subtype() != HardwareSubtype.LAPTOP_INTEGRATED
                && !HardwareCompatibilitySupport.isCase(second)
                || second.subtype() == HardwareSubtype.LAPTOP_INTEGRATED && first.subtype() != HardwareSubtype.LAPTOP_INTEGRATED
                && !HardwareCompatibilitySupport.isCase(first)) {
            assessment.add(HardwareCompatibilityStatus.INCOMPATIBLE,
                    HardwareCompatibilitySupport.diagnostic(DIMENSION, "INTEGRATED_COMPONENT_RESTRICTION",
                            "Laptop-integrated components require their integrated platform", List.of(firstInstance, secondInstance)));
        }
    }

    private String mismatchCode(HardwareCompatibilityRequirement.Type type) {
        return switch (type) {
            case SOCKET -> "SOCKET_MISMATCH";
            case SLOT -> "SLOT_MISMATCH";
            case FORM_FACTOR -> "FORM_FACTOR_MISMATCH";
            default -> "PHYSICAL_MISMATCH";
        };
    }
}
