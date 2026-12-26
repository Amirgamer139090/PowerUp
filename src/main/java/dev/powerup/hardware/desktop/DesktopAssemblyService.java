package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareConfigurationConnection;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareConnectionKind;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwarePowerConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class DesktopAssemblyService {
    private final DesktopAssemblyValidator validator;
    private final DesktopPostService postService;

    public DesktopAssemblyService(DesktopAssemblyValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator");
        this.postService = new DesktopPostService(validator);
    }

    public DesktopAssemblyValidator validator() {
        return validator;
    }

    public DesktopComputer create(DesktopPlatformKey platformKey, Optional<UUID> ownerId) {
        return create(UUID.randomUUID(), platformKey, ownerId);
    }

    public DesktopComputer create(UUID id, DesktopPlatformKey platformKey, Optional<UUID> ownerId) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(platformKey, "platformKey");
        Objects.requireNonNull(ownerId, "ownerId");
        DesktopPlatformResolution resolution = validator.platforms().resolve(platformKey);
        if (resolution.status() != DesktopPlatformReferenceStatus.RESOLVED || resolution.definition().isEmpty()) {
            throw new DesktopException("PLATFORM_UNAVAILABLE", "The requested desktop platform is not available");
        }
        return DesktopComputer.create(id, platformKey, resolution.definition().orElseThrow(), ownerId);
    }

    public DesktopComputer install(DesktopComputer computer, DesktopSlotKey slot, int position,
                                   HardwareComponentInstance instance) {
        Objects.requireNonNull(computer, "computer");
        DesktopSlotDefinition definition = requireSlot(computer, slot);
        DesktopInstalledComponent component = DesktopInstalledComponent.of(instance, definition.role());
        return install(computer, new DesktopComponentAssignment(slot, position, component));
    }

    public DesktopComputer install(DesktopComputer computer, DesktopComponentAssignment assignment) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(assignment, "assignment");
        DesktopSlotDefinition definition = requireSlot(computer, assignment.slot());
        requireResolvable(computer, assignment.instance());
        if (definition.role() != assignment.component().role()) {
            throw new DesktopException("SLOT_ROLE_MISMATCH", "The component role does not match the desktop slot");
        }
        if (computer.findComponent(assignment.instance().id()).isPresent()) {
            throw new DesktopException("DUPLICATE_COMPONENT_INSTANCE", "The component is already installed");
        }
        for (DesktopComponentAssignment existing : computer.components()) {
            if (existing.slot().equals(assignment.slot()) && (definition.exclusive()
                    || existing.position() == assignment.position())) {
                throw new DesktopException("SLOT_OCCUPIED", "The requested desktop slot or position is occupied");
            }
            if (existing.position() == assignment.position() && existing.slot().equals(assignment.slot())) {
                throw new DesktopException("POSITION_OCCUPIED", "The requested desktop position is occupied");
            }
        }
        List<DesktopComponentAssignment> components = new ArrayList<>(computer.components());
        components.add(assignment);
        return accept(computer.withComponents(components));
    }

    public DesktopComputer remove(DesktopComputer computer, UUID componentId) {
        return remove(computer, componentId, false);
    }

    public DesktopComputer removeForMaintenance(DesktopComputer computer, UUID componentId) {
        return remove(computer, componentId, true);
    }

    private DesktopComputer remove(DesktopComputer computer, UUID componentId, boolean safeTransition) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(componentId, "componentId");
        if (!safeTransition && computer.readinessState() == DesktopReadinessState.READY) {
            throw new DesktopException("UNSAFE_REMOVAL_REQUIRED", "A ready computer requires an explicit maintenance transition");
        }
        if (computer.findComponent(componentId).isEmpty()) {
            throw new DesktopException("COMPONENT_NOT_INSTALLED", "The component is not installed");
        }
        List<DesktopComponentAssignment> components = computer.components().stream()
                .filter(value -> !value.instance().id().equals(componentId)).toList();
        List<HardwareConfigurationConnection> connections = computer.connections().stream()
                .filter(value -> !touches(value.from(), componentId) && !touches(value.to(), componentId)).toList();
        List<HardwarePowerConnection> powerConnections = computer.powerConnections().stream()
                .filter(value -> !touches(value.from(), componentId) && !touches(value.to(), componentId)).toList();
        return accept(computer.withComponents(components).withConnections(connections, powerConnections));
    }

    public DesktopComputer replace(DesktopComputer computer, UUID componentId, DesktopComponentAssignment replacement) {
        return replace(computer, componentId, replacement, false);
    }

    public DesktopComputer replaceForMaintenance(DesktopComputer computer, UUID componentId,
                                                 DesktopComponentAssignment replacement) {
        return replace(computer, componentId, replacement, true);
    }

    private DesktopComputer replace(DesktopComputer computer, UUID componentId, DesktopComponentAssignment replacement,
                                    boolean safeTransition) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(replacement, "replacement");
        if (!safeTransition && computer.readinessState() == DesktopReadinessState.READY) {
            throw new DesktopException("UNSAFE_REPLACEMENT_REQUIRED", "A ready computer requires an explicit maintenance transition");
        }
        DesktopComponentAssignment previous = computer.findComponent(componentId)
                .orElseThrow(() -> new DesktopException("COMPONENT_NOT_INSTALLED", "The component is not installed"));
        if (!previous.slot().equals(replacement.slot()) || previous.position() != replacement.position()) {
            throw new DesktopException("REPLACEMENT_POSITION_CHANGED", "A replacement must use the original slot and position");
        }
        if (computer.findComponent(replacement.instance().id()).isPresent()
                && !replacement.instance().id().equals(componentId)) {
            throw new DesktopException("DUPLICATE_COMPONENT_INSTANCE", "The replacement is already installed");
        }
        DesktopSlotDefinition definition = requireSlot(computer, replacement.slot());
        if (definition.role() != replacement.component().role()) {
            throw new DesktopException("SLOT_ROLE_MISMATCH", "The replacement role does not match the desktop slot");
        }
        requireResolvable(computer, replacement.instance());
        List<DesktopComponentAssignment> components = new ArrayList<>();
        for (DesktopComponentAssignment current : computer.components()) {
            if (!current.instance().id().equals(componentId)) {
                components.add(current);
            }
        }
        components.add(replacement);
        List<HardwareConfigurationConnection> connections = computer.connections().stream()
                .filter(value -> !touches(value.from(), componentId) && !touches(value.to(), componentId)).toList();
        List<HardwarePowerConnection> powerConnections = computer.powerConnections().stream()
                .filter(value -> !touches(value.from(), componentId) && !touches(value.to(), componentId)).toList();
        return accept(computer.withComponents(components).withConnections(connections, powerConnections));
    }

    public DesktopComputer connectData(DesktopComputer computer, String connectionId,
                                       HardwareComponentPortRef from, HardwareComponentPortRef to) {
        Objects.requireNonNull(computer, "computer");
        HardwareConfigurationConnection connection = new HardwareConfigurationConnection(connectionId, from, to,
                HardwareConnectionKind.DATA);
        requireNewConnectionId(computer, connectionId);
        requireDataEndpoint(computer, from);
        requireDataEndpoint(computer, to);
        if (from.equals(to)) {
            throw new DesktopException("SELF_CONNECTION", "A data connection cannot reference the same endpoint");
        }
        for (HardwareConfigurationConnection existing : computer.connections()) {
            if (existing.from().equals(from) || existing.from().equals(to) || existing.to().equals(from)
                    || existing.to().equals(to)) {
                throw new DesktopException("DUPLICATE_CONNECTION_ENDPOINT", "A data port is already connected");
            }
        }
        List<HardwareConfigurationConnection> connections = new ArrayList<>(computer.connections());
        connections.add(connection);
        return accept(computer.withConnections(connections, computer.powerConnections()));
    }

    public DesktopComputer disconnectData(DesktopComputer computer, String connectionId) {
        Objects.requireNonNull(computer, "computer");
        List<HardwareConfigurationConnection> connections = computer.connections().stream()
                .filter(value -> !value.id().equals(connectionId)).toList();
        if (connections.size() == computer.connections().size()) {
            throw new DesktopException("CONNECTION_NOT_FOUND", "The data connection does not exist");
        }
        return accept(computer.withConnections(connections, computer.powerConnections()));
    }

    public DesktopComputer connectPower(DesktopComputer computer, String connectionId,
                                        HardwareComponentPortRef from, HardwareComponentPortRef to) {
        Objects.requireNonNull(computer, "computer");
        HardwarePowerConnection connection = new HardwarePowerConnection(connectionId, from, to, Optional.empty());
        requireNewConnectionId(computer, connectionId);
        requirePowerEndpoint(computer, from);
        requirePowerEndpoint(computer, to);
        if (from.equals(to)) {
            throw new DesktopException("SELF_CONNECTION", "A power connection cannot reference the same endpoint");
        }
        DesktopComponentAssignment source = computer.findComponent(from.componentId()).orElseThrow();
        if (!isPowerSource(source.component().role())) {
            throw new DesktopException("POWER_SOURCE_REQUIRED", "Power must originate at a power-source component");
        }
        for (HardwarePowerConnection existing : computer.powerConnections()) {
            if (existing.to().equals(to)) {
                throw new DesktopException("DUPLICATE_POWER_CONNECTION", "The load power port is already connected");
            }
        }
        List<HardwarePowerConnection> powerConnections = new ArrayList<>(computer.powerConnections());
        powerConnections.add(connection);
        return accept(computer.withConnections(computer.connections(), powerConnections));
    }

    public DesktopComputer disconnectPower(DesktopComputer computer, String connectionId) {
        Objects.requireNonNull(computer, "computer");
        List<HardwarePowerConnection> powerConnections = computer.powerConnections().stream()
                .filter(value -> !value.id().equals(connectionId)).toList();
        if (powerConnections.size() == computer.powerConnections().size()) {
            throw new DesktopException("CONNECTION_NOT_FOUND", "The power connection does not exist");
        }
        return accept(computer.withConnections(computer.connections(), powerConnections));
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

    public void requireOwner(DesktopComputer computer, UUID caller) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(caller, "caller");
        if (computer.ownerId().isEmpty() || !computer.ownerId().orElseThrow().equals(caller)) {
            throw new DesktopException("OWNERSHIP_REQUIRED", "The caller does not own this desktop computer");
        }
    }

    private DesktopComputer accept(DesktopComputer candidate) {
        DesktopValidationResult result = validator.validate(candidate);
        if (result.overall() == DesktopValidationStatus.INCOMPATIBLE
                || result.overall() == DesktopValidationStatus.OPERATIONALLY_BLOCKED) {
            throw new DesktopException("INCOMPATIBLE_CONFIGURATION", "The proposed desktop configuration is incompatible");
        }
        DesktopAssemblyState state = switch (result.overall()) {
            case INCOMPLETE -> DesktopAssemblyState.DRAFT;
            case INSUFFICIENT_INFORMATION, REQUIRES_FIRMWARE_OR_CONFIGURATION -> DesktopAssemblyState.BLOCKED;
            case INCOMPATIBLE, OPERATIONALLY_BLOCKED -> DesktopAssemblyState.INVALID;
            case COMPATIBLE, COMPATIBLE_WITH_LIMITATIONS -> DesktopAssemblyState.ASSEMBLED;
        };
        return candidate.withState(state, DesktopReadinessState.NOT_ASSESSED);
    }

    private DesktopSlotDefinition requireSlot(DesktopComputer computer, DesktopSlotKey slot) {
        if (computer.platform().isEmpty()) {
            throw new DesktopException("PLATFORM_UNAVAILABLE", "The desktop platform is unavailable");
        }
        return computer.platform().orElseThrow().slot(slot)
                .orElseThrow(() -> new DesktopException("UNKNOWN_SLOT", "The desktop slot does not exist"));
    }

    private void requireResolvable(DesktopComputer computer, HardwareComponentInstance instance) {
        Objects.requireNonNull(instance, "instance");
        if (instance.referenceStatus() != HardwareModelReferenceStatus.RESOLVED || instance.model().isEmpty()) {
            throw new DesktopException("MODEL_UNRESOLVED", "The component model must be resolved before installation");
        }
        HardwareModel registered = validator.registry().find(instance.modelKey()).orElse(null);
        if (registered == null || registered.obsolete() || !registered.equals(instance.model().orElseThrow())) {
            throw new DesktopException("MODEL_UNRESOLVED", "The component model is not registered or is obsolete");
        }
        if (!instance.isOperational()) {
            throw new DesktopException("NON_OPERATIONAL_COMPONENT", "The component has no remaining condition");
        }
    }

    private void requireNewConnectionId(DesktopComputer computer, String id) {
        if (id == null || id.isBlank() || id.length() > DesktopLimits.MAX_ID_LENGTH) {
            throw new DesktopException("INVALID_CONNECTION_ID", "The connection identifier is invalid");
        }
        if (computer.connections().stream().anyMatch(value -> value.id().equals(id))
                || computer.powerConnections().stream().anyMatch(value -> value.id().equals(id))) {
            throw new DesktopException("DUPLICATE_CONNECTION_IDENTIFIER", "The connection identifier is already used");
        }
    }

    private void requireDataEndpoint(DesktopComputer computer, HardwareComponentPortRef ref) {
        DesktopComponentAssignment assignment = computer.findComponent(ref.componentId())
                .orElseThrow(() -> new DesktopException("CONNECTION_ENDPOINT_MISSING", "A data endpoint is missing"));
        if (assignment.component().ports().stream().noneMatch(port -> port.id().equals(ref.portId()))) {
            throw new DesktopException("CONNECTION_ENDPOINT_MISSING", "A data port is missing");
        }
    }

    private void requirePowerEndpoint(DesktopComputer computer, HardwareComponentPortRef ref) {
        DesktopComponentAssignment assignment = computer.findComponent(ref.componentId())
                .orElseThrow(() -> new DesktopException("POWER_CONNECTION_ENDPOINT_MISSING", "A power endpoint is missing"));
        if (assignment.component().powerPorts().stream().noneMatch(port -> port.id().equals(ref.portId()))) {
            throw new DesktopException("POWER_CONNECTION_ENDPOINT_MISSING", "A power port is missing");
        }
    }

    private boolean isPowerSource(HardwareComponentRole role) {
        return role == HardwareComponentRole.PSU || role == HardwareComponentRole.BATTERY
                || role == HardwareComponentRole.POWER_CONTROLLER;
    }

    private boolean touches(HardwareComponentPortRef ref, UUID componentId) {
        return ref.componentId().equals(componentId);
    }
}
