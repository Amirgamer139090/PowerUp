package dev.powerup.hardware.runtime;

import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareConnectivityPerformance;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryPerformance;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwarePerformanceSpec;
import dev.powerup.hardware.HardwarePlatformPerformance;
import dev.powerup.hardware.HardwarePowerPerformance;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.HardwareSubtype;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopDiagnostic;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopReadinessState;
import dev.powerup.hardware.desktop.DesktopSlotType;
import dev.powerup.hardware.desktop.DesktopValidationResult;
import dev.powerup.hardware.desktop.DesktopValidationStatus;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.hardware.platform.PlatformFamily;
import dev.powerup.hardware.platform.PlatformPowerSpec;
import dev.powerup.hardware.platform.PlatformThermalSpec;
import dev.powerup.runtime.computer.RuntimeHardwareProfile;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.DeviceQuota;
import dev.powerup.runtime.device.DeviceResourceProfile;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.storage.PersistentDataProfile;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

public record HardwareExecutionProfile(UUID computerId, DesktopPlatformKey platformKey, PlatformFamily family,
                                       Optional<String> architecture, DesktopValidationStatus validationStatus,
                                       DesktopReadinessState readinessState, CpuSnapshot cpu, MemorySnapshot memory,
                                       List<StorageSnapshot> storage, GpuSnapshot gpu, NetworkSnapshot network,
                                       PowerSnapshot power, ThermalSnapshot thermal, Set<Capability> supportedCapabilities,
                                       List<HardwareProfileIssue> issues, String fingerprint, boolean valid)
        implements RuntimeHardwareProfile {
    public static final long MAX_LOGICAL_RAM_BYTES = 268_435_456L;
    public static final long MAX_LOGICAL_STORAGE_BYTES = 16_777_216L;
    public static final long MAX_INSTRUCTIONS_PER_TICK = 100_000L;
    public static final int MAX_TASKS = 64;
    private static final long DEFAULT_RUNTIME_OVERHEAD_BYTES = 262_144L;

    public HardwareExecutionProfile {
        Objects.requireNonNull(computerId, "computerId");
        Objects.requireNonNull(platformKey, "platformKey");
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(architecture, "architecture");
        Objects.requireNonNull(validationStatus, "validationStatus");
        Objects.requireNonNull(readinessState, "readinessState");
        Objects.requireNonNull(cpu, "cpu");
        Objects.requireNonNull(memory, "memory");
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(gpu, "gpu");
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(supportedCapabilities, "supportedCapabilities");
        Objects.requireNonNull(issues, "issues");
        Objects.requireNonNull(fingerprint, "fingerprint");
        if (storage.size() > 64 || issues.size() > 128) {
            throw new IllegalArgumentException("Hardware execution profile exceeds its bounds");
        }
        storage = List.copyOf(storage.stream().sorted(Comparator.comparing(StorageSnapshot::componentId)).toList());
        issues = List.copyOf(issues.stream().sorted(Comparator.comparing(HardwareProfileIssue::code)
                .thenComparing(issue -> issue.componentId().map(Object::toString).orElse(""))
                .thenComparing(HardwareProfileIssue::message)).toList());
        EnumSet<Capability> capabilities = EnumSet.noneOf(Capability.class);
        capabilities.addAll(supportedCapabilities);
        supportedCapabilities = Collections.unmodifiableSet(capabilities);
    }

    public static HardwareExecutionProfile from(DesktopComputer computer, DevicePlatformService platforms) {
        Objects.requireNonNull(platforms, "platforms");
        DesktopComputer assessed = platforms.assessAndUpdate(computer);
        return from(assessed, platforms.validate(assessed));
    }

    public static HardwareExecutionProfile from(DesktopComputer computer, DesktopValidationResult validation) {
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(validation, "validation");
        return new Derivation(computer, validation).derive();
    }

    public void requireValid() {
        if (!valid) {
            throw new HardwareRuntimeException("INVALID_HARDWARE_PROFILE", "Hardware execution profile is not valid", issues);
        }
    }

    public long logicalStorageCapacityBytes() {
        long total = 0L;
        for (StorageSnapshot device : storage) {
            total = Math.addExact(total, device.logicalCapacityBytes());
        }
        return Math.min(MAX_LOGICAL_STORAGE_BYTES, total);
    }

    public long availableRamBytes() {
        return this.memory.availableBytes();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return supportedCapabilities;
    }

    @Override
    public VmExecutionProfile toVmExecutionProfile() {
        VmExecutionProfile base = VmExecutionProfile.defaults();
        long memory = Math.max(1L, this.memory.availableBytes());
        long instructions = Math.max(1L, cpu.instructionBudget());
        return new VmExecutionProfile(base.verificationProfile(), instructions, base.maxCallDepth(),
                base.maxOperandStack(), memory, base.maxCollectionElements(), base.maxCallArguments(), MAX_TASKS,
                Math.min(base.maxSuspendedTasks(), MAX_TASKS), Math.min(base.maxRunnableTasks(), MAX_TASKS),
                base.maxTaskWaiters(), instructions, cpu.quantumInstructions());
    }

    @Override
    public SchedulerProfile toSchedulerProfile() {
        long tick = Math.max(1L, cpu.instructionsPerTick());
        long memory = Math.max(1L, this.memory.availableBytes());
        return new SchedulerProfile(MAX_TASKS, MAX_TASKS, MAX_TASKS, 1_024, (int) cpu.quantumInstructions(), tick,
                Math.max(tick, 100_000L), memory, Long.MAX_VALUE - 1);
    }

    @Override
    public DeviceQuota toDeviceQuota() {
        DeviceQuota base = DeviceQuota.defaults();
        return new DeviceQuota(Math.max(base.maxOperations(), cpu.instructionsPerTick()),
                Math.max(base.maxWork(), cpu.instructionBudget()),
                Math.min(base.maxPayloadBytes(), Math.max(1L, this.memory.availableBytes())), base.maxMessages(),
                logicalStorageCapacityBytes());
    }

    public StorageProfile toStorageProfile() {
        StorageProfile base = StorageProfile.defaults();
        long quota = Math.max(1L, logicalStorageCapacityBytes());
        return new StorageProfile(base.maxRecordBytes(), base.maxCheckpointBytes(), base.maxMetadataBytes(),
                base.maxReadBytes(), base.maxWriteBytes(), quota, base.maxListRecords(), base.maxRecords());
    }

    public PersistentDataProfile toPersistentDataProfile() {
        PersistentDataProfile base = PersistentDataProfile.defaults();
        long bytes = Math.max(1L, Math.min(base.maxBytes(), logicalStorageCapacityBytes()));
        long memoryBytes = Math.max(1L, Math.min(base.maxMemoryBytes(), this.memory.availableBytes()));
        return new PersistentDataProfile(bytes, base.maxObjects(), base.maxCollectionItems(), base.maxStringBytes(),
                memoryBytes, base.maxCollectionElements(), base.maxGraphWork());
    }

    public DeviceResourceProfile toDeviceResourceProfile() {
        DeviceResourceProfile base = DeviceResourceProfile.defaults();
        return new DeviceResourceProfile(Math.min(base.maxPayloadBytes(), Math.max(1L, this.memory.availableBytes())),
                base.maxMessages(), logicalStorageCapacityBytes());
    }

    public record CpuSnapshot(Optional<String> architecture, int cores, int threads, double baseClockMegahertz,
                              OptionalDouble boostClockMegahertz, OptionalDouble throughputMegainstructionsPerSecond,
                              long instructionBudget, long instructionsPerTick, long quantumInstructions) {
        public CpuSnapshot {
            Objects.requireNonNull(architecture, "architecture");
            Objects.requireNonNull(boostClockMegahertz, "boostClockMegahertz");
            Objects.requireNonNull(throughputMegainstructionsPerSecond, "throughputMegainstructionsPerSecond");
        }
    }

    public record MemorySnapshot(long physicalCapacityBytes, long logicalCapacityBytes, long runtimeOverheadBytes,
                                 long availableBytes, OptionalDouble bandwidthMegaTransfersPerSecond,
                                 OptionalDouble latencyNanoseconds) {
        public MemorySnapshot {
            Objects.requireNonNull(bandwidthMegaTransfersPerSecond, "bandwidthMegaTransfersPerSecond");
            Objects.requireNonNull(latencyNanoseconds, "latencyNanoseconds");
        }
    }

    public record StorageSnapshot(String componentId, String modelId, int modelRevision, long physicalCapacityBytes,
                                  long logicalCapacityBytes, double sequentialReadMegabytesPerSecond,
                                  double sequentialWriteMegabytesPerSecond, OptionalDouble latencyNanoseconds,
                                  int interfaceGeneration, boolean bootDevice) {
        public StorageSnapshot {
            Objects.requireNonNull(componentId, "componentId");
            Objects.requireNonNull(modelId, "modelId");
            Objects.requireNonNull(latencyNanoseconds, "latencyNanoseconds");
        }
    }

    public record GpuSnapshot(boolean present, boolean metadataKnown, OptionalLong vramBytes,
                              Set<String> capabilities) {
        public GpuSnapshot {
            Objects.requireNonNull(vramBytes, "vramBytes");
            Objects.requireNonNull(capabilities, "capabilities");
            capabilities = java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(capabilities));
        }
    }

    public record NetworkSnapshot(boolean present, boolean metadataKnown, OptionalDouble bandwidthMegabitsPerSecond,
                                  OptionalDouble wirelessRangeMeters, int maxConcurrentConnections) {
        public NetworkSnapshot {
            Objects.requireNonNull(bandwidthMegabitsPerSecond, "bandwidthMegabitsPerSecond");
            Objects.requireNonNull(wirelessRangeMeters, "wirelessRangeMeters");
        }
    }

    public record PowerSnapshot(boolean metadataKnown, boolean available, double capacityWatts, double demandWatts,
                                OptionalDouble batteryCapacityWattHours, OptionalDouble batteryChargeWattHours,
                                OptionalDouble maximumChargeWatts) {
        public PowerSnapshot {
            Objects.requireNonNull(batteryCapacityWattHours, "batteryCapacityWattHours");
            Objects.requireNonNull(batteryChargeWattHours, "batteryChargeWattHours");
            Objects.requireNonNull(maximumChargeWatts, "maximumChargeWatts");
        }
    }

    public record ThermalSnapshot(boolean metadataKnown, double baseHeatWatts, double workloadWatts,
                                  double coolingCapacityWatts, int throttlePercent) {
    }

    private static final class Derivation {
        private final DesktopComputer computer;
        private final DesktopValidationResult validation;
        private final List<HardwareProfileIssue> issues = new ArrayList<>();
        private final DesktopPlatformDefinition platform;

        private Derivation(DesktopComputer computer, DesktopValidationResult validation) {
            this.computer = computer;
            this.validation = validation;
            this.platform = computer.platform().orElseThrow(() -> new HardwareRuntimeException("PLATFORM_UNAVAILABLE",
                    "The desktop platform reference is unresolved"));
        }

        private HardwareExecutionProfile derive() {
            PlatformFamily family = platform.family();
            addValidationIssues();
            if (computer.readinessState() != DesktopReadinessState.READY) {
                error("PLATFORM_NOT_READY", "The platform has not passed its readiness assessment");
            }
            if (validation.overall() != DesktopValidationStatus.COMPATIBLE
                    && validation.overall() != DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS) {
                error("PLATFORM_VALIDATION_FAILED", "The platform configuration is not validated for execution");
            }

            List<DesktopComponentAssignment> assignments = computer.components();
            Map<UUID, DesktopComponentAssignment> byInstance = new HashMap<>();
            for (DesktopComponentAssignment assignment : assignments) {
                byInstance.put(assignment.instance().id(), assignment);
                if (assignment.instance().model().isEmpty()) {
                    error("MODEL_UNRESOLVED", "An installed component model is unresolved", assignment.instance().id());
                } else if (!assignment.instance().isOperational()) {
                    error("COMPONENT_NOT_OPERATIONAL", "An installed component is not operational", assignment.instance().id());
                }
            }

            CpuSnapshot cpu = cpu(assignments);
            MemorySnapshot memory = memory(assignments);
            List<StorageSnapshot> storage = storage(assignments);
            GpuSnapshot gpu = gpu(assignments);
            NetworkSnapshot network = network(assignments);
            PowerSnapshot power = power(family, assignments, byInstance);
            ThermalSnapshot thermal = thermal(family, power, platform.thermal());

            Set<Capability> capabilities = EnumSet.of(Capability.SYSTEM, Capability.TIME);
            if (!storage.isEmpty() && storage.stream().allMatch(item -> item.physicalCapacityBytes() > 0)) {
                capabilities.add(Capability.STORAGE);
            }
            if (power.metadataKnown() && power.capacityWatts() > 0) {
                capabilities.add(Capability.ENERGY);
            }
            if (network.present() && network.metadataKnown()
                    && (network.bandwidthMegabitsPerSecond().orElse(0) > 0
                    || network.wirelessRangeMeters().orElse(0) > 0)) {
                capabilities.add(Capability.NETWORK);
            }
            boolean valid = issues.stream().noneMatch(issue -> issue.severity() == HardwareProfileIssue.Severity.ERROR)
                    && computer.readinessState() == DesktopReadinessState.READY
                    && (validation.overall() == DesktopValidationStatus.COMPATIBLE
                    || validation.overall() == DesktopValidationStatus.COMPATIBLE_WITH_LIMITATIONS)
                    && cpu.cores() > 0 && memory.logicalCapacityBytes() > 0 && !storage.isEmpty()
                    && power.metadataKnown() && power.available();
            return new HardwareExecutionProfile(computer.id(), computer.platformKey(), family,
                    platform.context().architecture(), validation.overall(), computer.readinessState(), cpu, memory,
                    storage, gpu, network, power, thermal, capabilities, issues, fingerprint(computer), valid);
        }

        private void addValidationIssues() {
            for (DesktopDiagnostic diagnostic : validation.diagnostics()) {
                HardwareProfileIssue.Severity severity = switch (diagnostic.severity()) {
                    case INFO -> HardwareProfileIssue.Severity.INFO;
                    case WARNING -> HardwareProfileIssue.Severity.WARNING;
                    case ERROR -> HardwareProfileIssue.Severity.ERROR;
                };
                issues.add(diagnostic.componentId().map(id -> new HardwareProfileIssue(severity, diagnostic.code(),
                                diagnostic.message(), Optional.of(id)))
                        .orElseGet(() -> HardwareProfileIssue.of(severity, diagnostic.code(), diagnostic.message())));
            }
        }

        private CpuSnapshot cpu(List<DesktopComponentAssignment> assignments) {
            int cores = 0;
            int threads = 0;
            double baseClock = 0;
            double boostClock = 0;
            double throughput = 0;
            boolean throughputKnown = true;
            boolean found = false;
            for (DesktopComponentAssignment assignment : assignments) {
                HardwareModel model = assignment.instance().model().orElse(null);
                if (model == null || !isProcessor(assignment, model)) {
                    continue;
                }
                found = true;
                if (!(model.performance() instanceof HardwareProcessingPerformance processing)) {
                    error("CPU_METADATA_UNKNOWN", "A processor has no processing performance metadata",
                            assignment.instance().id());
                    throughputKnown = false;
                    continue;
                }
                cores = saturatedAdd(cores, processing.cores());
                threads = saturatedAdd(threads, processing.threads());
                baseClock = Math.max(baseClock, processing.baseClockMegahertz());
                if (processing.boostClockMegahertz().isPresent()) {
                    boostClock = Math.max(boostClock, processing.boostClockMegahertz().getAsDouble());
                }
                if (processing.throughputMegainstructionsPerSecond().isPresent()) {
                    throughput = saturatedAdd(throughput, processing.throughputMegainstructionsPerSecond().getAsDouble());
                } else {
                    throughput = saturatedAdd(throughput, processing.baseClockMegahertz() * processing.cores() / 1_000.0);
                }
            }
            if (!found) {
                error("CPU_MISSING", "No processor is installed");
            }
            if (platform.context().architecture().isEmpty()) {
                error("CPU_ARCHITECTURE_UNKNOWN", "The platform CPU architecture is unknown");
            }
            if (cores <= 0 || threads <= 0 || !Double.isFinite(throughput) || throughput <= 0) {
                error("CPU_PERFORMANCE_UNKNOWN", "Processor performance cannot be determined");
                throughputKnown = false;
            }
            if (!throughputKnown) {
                throughput = 0;
            }
            long instructionsPerTick = budget(throughput);
            long quantum = Math.max(1L, Math.min(100L, instructionsPerTick));
            long instructionBudget = Math.max(100_000L, saturatedMultiply(instructionsPerTick, 1_000L));
            OptionalDouble boost = boostClock > 0 ? OptionalDouble.of(boostClock) : OptionalDouble.empty();
            OptionalDouble throughputValue = throughput > 0 ? OptionalDouble.of(throughput) : OptionalDouble.empty();
            return new CpuSnapshot(platform.context().architecture(), cores, threads, baseClock, boost, throughputValue,
                    instructionBudget, instructionsPerTick, quantum);
        }

        private MemorySnapshot memory(List<DesktopComponentAssignment> assignments) {
            long physical = 0L;
            double bandwidth = 0;
            double latency = Double.POSITIVE_INFINITY;
            boolean found = false;
            boolean known = true;
            for (DesktopComponentAssignment assignment : assignments) {
                HardwareModel model = assignment.instance().model().orElse(null);
                if (model == null || model.subtype() == HardwareSubtype.VRAM
                        || assignment.component().role() != HardwareComponentRole.MEMORY) {
                    continue;
                }
                found = true;
                if (!(model.performance() instanceof HardwareMemoryPerformance performance)) {
                    error("RAM_METADATA_UNKNOWN", "A memory module has no capacity metadata", assignment.instance().id());
                    known = false;
                    continue;
                }
                physical = saturatedAdd(physical, performance.capacityBytes());
                bandwidth = saturatedAdd(bandwidth, performance.frequencyMegaTransfersPerSecond());
                if (performance.latencyNanoseconds().isPresent()) {
                    latency = Math.min(latency, performance.latencyNanoseconds().getAsDouble());
                }
            }
            if (!found) {
                error("RAM_MISSING", "No memory is installed");
                known = false;
            }
            if (!known || physical <= 0) {
                error("RAM_CAPACITY_UNKNOWN", "Memory capacity cannot be determined");
                physical = 0;
            }
            long logical = Math.min(MAX_LOGICAL_RAM_BYTES, physical);
            long overhead = Math.min(DEFAULT_RUNTIME_OVERHEAD_BYTES, Math.max(4_096L, logical / 16L));
            long available = Math.max(1L, logical - overhead);
            OptionalDouble bandwidthValue = bandwidth > 0 && Double.isFinite(bandwidth)
                    ? OptionalDouble.of(bandwidth) : OptionalDouble.empty();
            OptionalDouble latencyValue = Double.isFinite(latency) ? OptionalDouble.of(latency) : OptionalDouble.empty();
            return new MemorySnapshot(physical, logical, overhead, available, bandwidthValue, latencyValue);
        }

        private List<StorageSnapshot> storage(List<DesktopComponentAssignment> assignments) {
            List<StorageSnapshot> result = new ArrayList<>();
            boolean found = false;
            for (DesktopComponentAssignment assignment : assignments) {
                HardwareModel model = assignment.instance().model().orElse(null);
                if (model == null || assignment.component().role() != HardwareComponentRole.STORAGE) {
                    continue;
                }
                found = true;
                if (!(model.performance() instanceof HardwareStoragePerformance performance)) {
                    error("STORAGE_METADATA_UNKNOWN", "A storage device has no capacity metadata", assignment.instance().id());
                    continue;
                }
                boolean boot = assignment.slot().type() == DesktopSlotType.STORAGE
                        && platform.slot(assignment.slot()).map(slot -> slot.bootDevice()).orElse(false);
                result.add(new StorageSnapshot(assignment.instance().id().toString(), model.key().modelId(), model.revision(),
                        performance.capacityBytes(), Math.min(MAX_LOGICAL_STORAGE_BYTES, performance.capacityBytes()),
                        performance.sequentialReadMegabytesPerSecond(), performance.sequentialWriteMegabytesPerSecond(),
                        performance.latencyNanoseconds(), performance.interfaceGeneration(), boot));
            }
            if (!found) {
                error("STORAGE_MISSING", "No boot storage is installed");
            }
            if (result.isEmpty() && found) {
                error("STORAGE_CAPACITY_UNKNOWN", "Storage capacity cannot be determined");
            }
            if (!result.isEmpty() && result.stream().noneMatch(StorageSnapshot::bootDevice)) {
                StorageSnapshot first = result.get(0);
                result.set(0, new StorageSnapshot(first.componentId(), first.modelId(), first.modelRevision(),
                        first.physicalCapacityBytes(), first.logicalCapacityBytes(), first.sequentialReadMegabytesPerSecond(),
                        first.sequentialWriteMegabytesPerSecond(), first.latencyNanoseconds(), first.interfaceGeneration(), true));
            }
            result.sort(Comparator.comparing(StorageSnapshot::componentId));
            return List.copyOf(result);
        }

        private GpuSnapshot gpu(List<DesktopComponentAssignment> assignments) {
            boolean present = false;
            boolean vramKnown = true;
            long vram = 0L;
            Set<String> capabilities = new HashSet<>();
            for (DesktopComponentAssignment assignment : assignments) {
                HardwareModel model = assignment.instance().model().orElse(null);
                if (model == null) {
                    continue;
                }
                boolean gpu = assignment.component().role() == HardwareComponentRole.GPU || model.subtype() == HardwareSubtype.GPU;
                if (gpu) {
                    present = true;
                    if (model.performance() instanceof HardwareProcessingPerformance) {
                        capabilities.add("COMPUTE");
                    }
                    if (model.performance() instanceof HardwareMemoryPerformance memory) {
                        vram = saturatedAdd(vram, memory.capacityBytes());
                    }
                }
                if (model.subtype() == HardwareSubtype.VRAM && model.performance() instanceof HardwareMemoryPerformance memory) {
                    vram = saturatedAdd(vram, memory.capacityBytes());
                }
            }
            if (present && vram <= 0) {
                vramKnown = false;
                issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "GPU_VRAM_UNKNOWN",
                        "GPU VRAM capacity is unknown"));
            }
            return new GpuSnapshot(present, !present || vramKnown, vram > 0 ? OptionalLong.of(vram) : OptionalLong.empty(),
                    capabilities);
        }

        private NetworkSnapshot network(List<DesktopComponentAssignment> assignments) {
            boolean present = false;
            boolean known = true;
            double bandwidth = 0;
            double wireless = 0;
            int connections = 0;
            for (DesktopComponentAssignment assignment : assignments) {
                HardwareModel model = assignment.instance().model().orElse(null);
                if (model == null) {
                    continue;
                }
                boolean networkInterface = model.interfaces().stream().anyMatch(spec ->
                        spec.type() == HardwareInterfaceSpec.Type.ETHERNET || spec.type() == HardwareInterfaceSpec.Type.WIRELESS);
                boolean adapter = model.subtype() == HardwareSubtype.NETWORK_CARD
                        || model.subtype() == HardwareSubtype.NETWORK_ADAPTER;
                if (model.performance() instanceof HardwareConnectivityPerformance performance) {
                    if (performance.networkMegabitsPerSecond().isPresent() || performance.wirelessRangeMeters().isPresent()
                            || networkInterface || adapter) {
                        present = true;
                        if (performance.networkMegabitsPerSecond().isPresent()) {
                            bandwidth = saturatedAdd(bandwidth, performance.networkMegabitsPerSecond().getAsDouble());
                        }
                        if (performance.wirelessRangeMeters().isPresent()) {
                            wireless = Math.max(wireless, performance.wirelessRangeMeters().getAsDouble());
                        }
                        connections = Math.max(connections, performance.maxConcurrentConnections());
                        if (!performance.networkMegabitsPerSecond().isPresent() && !performance.wirelessRangeMeters().isPresent()) {
                            known = false;
                        }
                    }
                } else if (networkInterface || adapter) {
                    present = true;
                    known = false;
                    issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "NETWORK_METADATA_UNKNOWN",
                            "A network interface has no connectivity performance metadata", assignment.instance().id()));
                }
            }
            if (present && !known) {
                issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "NETWORK_CAPABILITY_UNKNOWN",
                        "Network capability is only partially known"));
            }
            return new NetworkSnapshot(present, known,
                    bandwidth > 0 ? OptionalDouble.of(bandwidth) : OptionalDouble.empty(),
                    wireless > 0 ? OptionalDouble.of(wireless) : OptionalDouble.empty(), connections);
        }

        private PowerSnapshot power(PlatformFamily family, List<DesktopComponentAssignment> assignments,
                                    Map<UUID, DesktopComponentAssignment> byInstance) {
            Set<UUID> connected = new HashSet<>();
            for (var connection : computer.powerConnections()) {
                connected.add(connection.from().componentId());
                connected.add(connection.to().componentId());
            }
            BigDecimal installedCapacity = BigDecimal.ZERO;
            BigDecimal connectedCapacity = BigDecimal.ZERO;
            BigDecimal demand = BigDecimal.ZERO;
            boolean demandKnown = true;
            boolean sourceFound = false;
            boolean sourceConnected = false;
            OptionalDouble batteryCapacity = OptionalDouble.empty();
            OptionalDouble batteryCharge = OptionalDouble.empty();
            OptionalDouble maximumCharge = platform.power().maximumChargeWatts();
            for (DesktopComponentAssignment assignment : assignments) {
                HardwareModel model = assignment.instance().model().orElse(null);
                if (model == null) {
                    continue;
                }
                HardwareComponentRole role = assignment.component().role();
                if (role == HardwareComponentRole.PSU || role == HardwareComponentRole.BATTERY
                        || role == HardwareComponentRole.POWER_CONTROLLER) {
                    sourceFound = true;
                    BigDecimal output = BigDecimal.ZERO;
                    if (model.performance() instanceof HardwarePowerPerformance performance) {
                        output = BigDecimal.valueOf(performance.maximumOutputWatts());
                        if (role == HardwareComponentRole.BATTERY && performance.capacityWattHours().isPresent()) {
                            batteryCapacity = performance.capacityWattHours();
                            batteryCharge = performance.capacityWattHours();
                        }
                    } else {
                        demandKnown = false;
                        issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "POWER_METADATA_UNKNOWN",
                                "A power device has no output metadata", assignment.instance().id()));
                    }
                    installedCapacity = installedCapacity.add(output);
                    if (connected.contains(assignment.instance().id()) && output.signum() > 0) {
                        sourceConnected = true;
                        connectedCapacity = connectedCapacity.add(output);
                    }
                } else {
                    OptionalDouble peak = assignment.component().peakPowerDemandWatts();
                    if (peak.isPresent()) {
                        demand = demand.add(BigDecimal.valueOf(peak.getAsDouble()));
                    } else if (model.electrical().maximumPowerWatts().isPresent()) {
                        demand = demand.add(BigDecimal.valueOf(model.electrical().maximumPowerWatts().getAsDouble()));
                    } else if (model.electrical().powerConsumptionWatts() > 0) {
                        demand = demand.add(BigDecimal.valueOf(model.electrical().powerConsumptionWatts()));
                    } else if (role != HardwareComponentRole.CASE || model.electrical().powerConsumptionWatts() != 0) {
                        demandKnown = false;
                        issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "POWER_DEMAND_UNKNOWN",
                                "A component has no power demand metadata", assignment.instance().id()));
                    }
                }
            }
            PlatformPowerSpec powerSpec = platform.power();
            if (family != PlatformFamily.DESKTOP && !sourceFound && powerSpec.maximumInputWatts().isPresent()) {
                sourceFound = true;
                sourceConnected = true;
                installedCapacity = BigDecimal.valueOf(powerSpec.maximumInputWatts().getAsDouble());
                connectedCapacity = installedCapacity;
            }
            if (powerSpec.maximumInputWatts().isPresent()) {
                BigDecimal maximum = BigDecimal.valueOf(powerSpec.maximumInputWatts().getAsDouble());
                installedCapacity = installedCapacity.min(maximum);
                connectedCapacity = connectedCapacity.min(maximum);
                if (family == PlatformFamily.LAPTOP && sourceConnected) {
                    connectedCapacity = maximum;
                }
            }
            boolean available = sourceConnected && connectedCapacity.signum() > 0;
            if (!sourceFound) {
                error("POWER_SOURCE_MISSING", "No power source is installed");
            } else if (!sourceConnected) {
                error("POWER_NOT_CONNECTED", "No installed power source is connected to the platform");
            }
            if (!demandKnown) {
                issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "POWER_DEMAND_INCOMPLETE",
                        "Aggregate power demand is only partially known"));
            }
            if (demand.compareTo(connectedCapacity) > 0 && connectedCapacity.signum() > 0) {
                error("POWER_CAPACITY_EXCEEDED", "Component power demand exceeds the connected power capacity");
            }
            boolean known = demandKnown && (sourceFound || powerSpec.maximumInputWatts().isPresent());
            return new PowerSnapshot(known, available, connectedCapacity.doubleValue(), demand.doubleValue(),
                    batteryCapacity, batteryCharge, maximumCharge);
        }

        private ThermalSnapshot thermal(PlatformFamily family, PowerSnapshot power, PlatformThermalSpec spec) {
            if (spec.baseHeatWatts().isEmpty() || spec.coolingCapacityWatts().isEmpty()) {
                if (family != PlatformFamily.DESKTOP) {
                    error("THERMAL_METADATA_UNKNOWN", "The platform has no thermal metadata");
                } else {
                    issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "THERMAL_METADATA_UNKNOWN",
                            "Legacy desktop thermal metadata is unknown; no thermal throttling is claimed"));
                }
                return new ThermalSnapshot(false, 0, power.demandWatts(), 0, 0);
            }
            BigDecimal base = BigDecimal.valueOf(spec.baseHeatWatts().orElse(0));
            BigDecimal cooling = BigDecimal.valueOf(spec.coolingCapacityWatts().orElse(0));
            BigDecimal workload = base.add(BigDecimal.valueOf(power.demandWatts()));
            if (spec.maximumHeatWatts().isPresent()
                    && workload.compareTo(BigDecimal.valueOf(spec.maximumHeatWatts().getAsDouble())) > 0) {
                error("THERMAL_CAPACITY_EXCEEDED", "Workload heat exceeds the platform maximum heat rating");
            }
            int throttle = throttlePercent(workload, cooling);
            if (throttle > 0) {
                issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.WARNING, "THERMAL_THROTTLING",
                        "The deterministic workload model requests CPU throttling"));
            }
            return new ThermalSnapshot(true, base.doubleValue(), workload.doubleValue(), cooling.doubleValue(), throttle);
        }

        private void error(String code, String message) {
            issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.ERROR, code, message));
        }

        private void error(String code, String message, UUID component) {
            issues.add(HardwareProfileIssue.of(HardwareProfileIssue.Severity.ERROR, code, message, component));
        }
    }

    private static boolean isProcessor(DesktopComponentAssignment assignment, HardwareModel model) {
        return assignment.component().role() == HardwareComponentRole.CPU
                || model.subtype() == HardwareSubtype.MICROCONTROLLER
                || assignment.component().role() == HardwareComponentRole.CONTROLLER
                && model.subtype() == HardwareSubtype.MICROCONTROLLER;
    }

    private static long budget(double megainstructionsPerSecond) {
        if (!Double.isFinite(megainstructionsPerSecond) || megainstructionsPerSecond <= 0) {
            return 1L;
        }
        BigDecimal instructions = BigDecimal.valueOf(megainstructionsPerSecond).multiply(BigDecimal.valueOf(1_000L))
                .divide(BigDecimal.valueOf(20L), 0, RoundingMode.FLOOR);
        if (instructions.compareTo(BigDecimal.valueOf(MAX_INSTRUCTIONS_PER_TICK)) >= 0) {
            return MAX_INSTRUCTIONS_PER_TICK;
        }
        return Math.max(1L, instructions.longValueExact());
    }

    static int throttlePercent(BigDecimal workload, BigDecimal cooling) {
        if (workload.signum() <= 0 || workload.compareTo(cooling) <= 0) {
            return 0;
        }
        int percent = workload.subtract(cooling).multiply(BigDecimal.valueOf(100L))
                .divide(workload, 0, RoundingMode.CEILING).intValue();
        return Math.max(1, Math.min(100, percent));
    }

    private static int saturatedAdd(int first, int second) {
        long result = (long) first + second;
        return (int) Math.min(Integer.MAX_VALUE, result);
    }

    private static long saturatedAdd(long first, long second) {
        if (second > 0 && first > Long.MAX_VALUE - second) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }

    private static double saturatedAdd(double first, double second) {
        double result = first + second;
        return Double.isFinite(result) ? result : Double.MAX_VALUE;
    }

    private static long saturatedMultiply(long first, long second) {
        if (first > 0 && second > 0 && first > Long.MAX_VALUE / second) {
            return Long.MAX_VALUE;
        }
        return first * second;
    }

    private static String fingerprint(DesktopComputer computer) {
        StringBuilder text = new StringBuilder();
        text.append(computer.id()).append('|').append(computer.platformKey()).append('|')
                .append(computer.readinessState()).append('|').append(computer.assemblyState()).append('\n');
        for (DesktopComponentAssignment assignment : computer.components()) {
            text.append(assignment.slot()).append(':').append(assignment.position()).append(':')
                    .append(assignment.instance().id()).append(':').append(assignment.instance().modelKey())
                    .append(':').append(assignment.instance().condition()).append('\n');
        }
        for (var connection : computer.connections()) {
            text.append(connection.id()).append(':').append(connection.from().componentId()).append(':')
                    .append(connection.from().portId()).append(':').append(connection.to().componentId()).append(':')
                    .append(connection.to().portId()).append('\n');
        }
        for (var connection : computer.powerConnections()) {
            text.append(connection.id()).append(':').append(connection.from().componentId()).append(':')
                    .append(connection.from().portId()).append(':').append(connection.to().componentId()).append(':')
                    .append(connection.to().portId()).append('\n');
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }
}
