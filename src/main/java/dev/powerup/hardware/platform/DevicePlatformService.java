package dev.powerup.hardware.platform;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceState;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareConfigurationConnection;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwarePowerConnection;
import dev.powerup.hardware.desktop.DesktopAssemblyService;
import dev.powerup.hardware.desktop.DesktopAssemblyState;
import dev.powerup.hardware.desktop.DesktopAssemblyValidator;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopInstalledComponent;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopPlatformReferenceStatus;
import dev.powerup.hardware.desktop.DesktopPostResult;
import dev.powerup.hardware.desktop.DesktopPostService;
import dev.powerup.hardware.desktop.DesktopSlotDefinition;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopValidationResult;
import dev.powerup.hardware.peripheral.HostPort;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class DevicePlatformService {
    private final DesktopAssemblyService desktopService;
    private final DevicePlatformValidator validator;
    private final DesktopPostService postService;

    public DevicePlatformService(DesktopAssemblyService desktopService) {
        this.desktopService = Objects.requireNonNull(desktopService, "desktopService");
        this.validator = new DevicePlatformValidator(desktopService.validator());
        this.postService = new DesktopPostService(validator::validate);
    }

    public DevicePlatformService(HardwareModelRegistry registry, DesktopPlatformCatalog platforms) {
        this(new DesktopAssemblyService(new DesktopAssemblyValidator(registry, platforms)));
    }

    public HardwareModelRegistry registry() {
        return validator.desktopValidator().registry();
    }

    public DesktopPlatformCatalog platforms() {
        return validator.desktopValidator().platforms();
    }

    public DevicePlatformValidator validator() {
        return validator;
    }

    public DesktopComputer create(DesktopPlatformKey platformKey, Optional<UUID> ownerId) {
        return create(UUID.randomUUID(), platformKey, ownerId);
    }

    public DesktopComputer create(UUID id, DesktopPlatformKey platformKey, Optional<UUID> ownerId) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(platformKey, "platformKey");
        Objects.requireNonNull(ownerId, "ownerId");
        DesktopPlatformResolutionAccess resolution = new DesktopPlatformResolutionAccess(platforms().resolve(platformKey));
        if (resolution.status != DesktopPlatformReferenceStatus.RESOLVED || resolution.definition.isEmpty()) {
            throw new DevicePlatformException("PLATFORM_UNAVAILABLE", "The requested device platform is not available");
        }
        DesktopComputer computer = desktopService.create(id, platformKey, ownerId);
        DesktopPlatformDefinition platform = computer.platform().orElseThrow();
        java.util.List<DesktopComponentAssignment> integrated = new java.util.ArrayList<>();
        for (IntegratedComponentDefinition definition : platform.integratedComponents()) {
            HardwareModel model = registry().find(definition.modelKey()).orElseThrow(() ->
                    new DevicePlatformException("INTEGRATED_MODEL_UNKNOWN", "An integrated component model is unknown"));
            if (model.obsolete()) {
                throw new DevicePlatformException("INTEGRATED_MODEL_OBSOLETE", "An integrated component model is obsolete");
            }
            HardwareComponentInstance instance = integratedInstance(id, platformKey, definition, model, ownerId);
            DesktopSlotDefinition slot = platform.slot(definition.slot()).orElseThrow();
            if (slot.role() != definition.role()) {
                throw new DevicePlatformException("INTEGRATED_SLOT_MISMATCH", "An integrated component does not match its slot");
            }
            integrated.add(new DesktopComponentAssignment(definition.slot(), definition.position(),
                    DesktopInstalledComponent.of(instance, slot.role())));
        }
        DesktopComputer created = computer.withComponents(integrated);
        dev.powerup.hardware.desktop.DesktopValidationStatus overall = validator.validate(created).overall();
        DesktopAssemblyState state = switch (overall) {
            case INCOMPLETE -> DesktopAssemblyState.DRAFT;
            case INSUFFICIENT_INFORMATION, REQUIRES_FIRMWARE_OR_CONFIGURATION -> DesktopAssemblyState.BLOCKED;
            case INCOMPATIBLE, OPERATIONALLY_BLOCKED -> DesktopAssemblyState.INVALID;
            case COMPATIBLE, COMPATIBLE_WITH_LIMITATIONS -> DesktopAssemblyState.ASSEMBLED;
        };
        return created.withState(state, created.readinessState());
    }

    public DesktopComputer install(DesktopComputer computer, DesktopSlotKey slot, int position,
                                   HardwareComponentInstance instance) {
        requireReplaceable(computer, slot);
        return requireCompatible(desktopService.install(computer, slot, position, instance));
    }

    public DesktopComputer install(DesktopComputer computer, DesktopComponentAssignment assignment) {
        requireReplaceable(computer, assignment.slot());
        return requireCompatible(desktopService.install(computer, assignment));
    }

    public DesktopComputer remove(DesktopComputer computer, UUID componentId) {
        return remove(computer, componentId, false);
    }

    public DesktopComputer removeForMaintenance(DesktopComputer computer, UUID componentId) {
        return remove(computer, componentId, true);
    }

    private DesktopComputer remove(DesktopComputer computer, UUID componentId, boolean maintenance) {
        DesktopComponentAssignment assignment = computer.findComponent(componentId)
                .orElseThrow(() -> new DevicePlatformException("COMPONENT_NOT_INSTALLED", "The component is not installed"));
        requireReplaceable(computer, assignment.slot());
        DesktopComputer updated = maintenance ? desktopService.removeForMaintenance(computer, componentId)
                : desktopService.remove(computer, componentId);
        return requireCompatible(updated);
    }

    public DesktopComputer replace(DesktopComputer computer, UUID componentId, DesktopComponentAssignment replacement) {
        return replace(computer, componentId, replacement, false);
    }

    public DesktopComputer replaceForMaintenance(DesktopComputer computer, UUID componentId,
                                                  DesktopComponentAssignment replacement) {
        return replace(computer, componentId, replacement, true);
    }

    private DesktopComputer replace(DesktopComputer computer, UUID componentId, DesktopComponentAssignment replacement,
                                    boolean maintenance) {
        DesktopComponentAssignment previous = computer.findComponent(componentId)
                .orElseThrow(() -> new DevicePlatformException("COMPONENT_NOT_INSTALLED", "The component is not installed"));
        requireReplaceable(computer, previous.slot());
        requireReplaceable(computer, replacement.slot());
        DesktopComputer updated = maintenance ? desktopService.replaceForMaintenance(computer, componentId, replacement)
                : desktopService.replace(computer, componentId, replacement);
        return requireCompatible(updated);
    }

    public DesktopComputer connectData(DesktopComputer computer, String connectionId,
                                       HardwareComponentPortRef from, HardwareComponentPortRef to) {
        return requireCompatible(desktopService.connectData(computer, connectionId, from, to));
    }

    public DesktopComputer disconnectData(DesktopComputer computer, String connectionId) {
        return requireCompatible(desktopService.disconnectData(computer, connectionId));
    }

    public DesktopComputer connectPower(DesktopComputer computer, String connectionId,
                                        HardwareComponentPortRef from, HardwareComponentPortRef to) {
        return requireCompatible(desktopService.connectPower(computer, connectionId, from, to));
    }

    public DesktopComputer disconnectPower(DesktopComputer computer, String connectionId) {
        return requireCompatible(desktopService.disconnectPower(computer, connectionId));
    }

    public DesktopValidationResult validate(DesktopComputer computer) {
        return validator.validate(computer);
    }

    public DesktopPostResult assess(DesktopComputer computer) {
        return postService.assess(computer);
    }

    public DesktopComputer assessAndUpdate(DesktopComputer computer) {
        DesktopPostResult result = postService.assess(computer);
        return computer.withState(computer.assemblyState(), result.state());
    }

    public java.util.List<HostPort> hostPorts(DesktopComputer computer) {
        return DevicePlatformHostPorts.fromPlatform(computer);
    }

    public java.util.List<HostPort> internalPorts(DesktopComputer computer) {
        return DevicePlatformHostPorts.internalPorts(computer);
    }

    public void requireOwner(DesktopComputer computer, UUID caller) {
        desktopService.requireOwner(computer, caller);
    }

    public boolean isIntegrated(DesktopComputer computer, DesktopSlotKey slot) {
        return computer.platform().map(platform -> platform.integratedComponents().stream()
                .anyMatch(definition -> definition.slot().equals(slot))).orElse(false);
    }

    private void requireReplaceable(DesktopComputer computer, DesktopSlotKey slot) {
        if (isIntegrated(computer, slot)) {
            throw new DevicePlatformException("INTEGRATED_COMPONENT_FIXED", "An integrated component cannot be replaced");
        }
        if (computer.platform().isPresent()) {
            DesktopPlatformDefinition platform = computer.platform().orElseThrow();
            boolean fixedInput = platform.family() == PlatformFamily.LAPTOP && switch (slot.type()) {
                case DISPLAY -> platform.capabilities().contains(PlatformCapability.INTEGRATED_DISPLAY);
                case INPUT -> platform.capabilities().contains(PlatformCapability.INTEGRATED_KEYBOARD)
                        || platform.capabilities().contains(PlatformCapability.INTEGRATED_TRACKPAD);
                default -> false;
            };
            if (fixedInput) {
                throw new DevicePlatformException("INTEGRATED_PERIPHERAL_FIXED", "An integrated peripheral cannot be replaced");
            }
        }
    }

    private DesktopComputer requireCompatible(DesktopComputer candidate) {
        dev.powerup.hardware.desktop.DesktopValidationResult result = validator.validate(candidate);
        if (result.overall() == dev.powerup.hardware.desktop.DesktopValidationStatus.INCOMPATIBLE
                || result.overall() == dev.powerup.hardware.desktop.DesktopValidationStatus.OPERATIONALLY_BLOCKED) {
            String code = result.diagnostics().isEmpty() ? "INCOMPATIBLE_PLATFORM_CONFIGURATION"
                    : result.diagnostics().getFirst().code();
            throw new DevicePlatformException(code, "The proposed platform configuration was rejected: " + code);
        }
        return candidate;
    }

    private static HardwareComponentInstance integratedInstance(UUID computerId, DesktopPlatformKey platformKey,
                                                                 IntegratedComponentDefinition definition, HardwareModel model,
                                                                 Optional<UUID> ownerId) {
        String seed = computerId + ":integrated:" + platformKey.platformId() + ":" + definition.slot().id() + ":"
                + definition.position() + ":" + model.key();
        UUID instanceId = UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
        return new HardwareComponentInstance(instanceId, model.key(), Optional.of(model), HardwareModelReferenceStatus.RESOLVED,
                Optional.of(model.modelName()), ownerId,
                new HardwareManufacturingMetadata(model.manufacturer(), "integrated:" + platformKey.platformId(), ownerId),
                new HardwareComponentInstanceState(model.physical().conditionLimit()));
    }

    private static final class DesktopPlatformResolutionAccess {
        private final DesktopPlatformReferenceStatus status;
        private final Optional<DesktopPlatformDefinition> definition;

        private DesktopPlatformResolutionAccess(dev.powerup.hardware.desktop.DesktopPlatformResolution resolution) {
            this.status = resolution.status();
            this.definition = resolution.definition();
        }
    }
}
