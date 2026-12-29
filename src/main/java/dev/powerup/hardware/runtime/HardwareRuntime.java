package dev.powerup.hardware.runtime;

import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.platform.DevicePlatformService;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.computer.SourceProgramManager;
import dev.powerup.runtime.device.DeviceCheckpointResult;
import dev.powerup.runtime.device.DeviceError;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceRestoreResult;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.scheduler.Scheduler;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.LoadedProgram;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.PackageModuleLoader;
import dev.powerup.runtime.vm.StorageModuleLoader;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import dev.powerup.runtime.vm.VmModuleLoader;
import dev.powerup.runtime.vm.VmOutput;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;

public final class HardwareRuntime {
    private final DevicePlatformService platforms;
    private final DeviceId deviceId;
    private final List<StorageBackend> storageDelegates;
    private final VmModuleLoader suppliedModuleLoader;
    private final VmOutput output;
    private DesktopComputer computer;
    private HardwareExecutionProfile profile;
    private DesktopComputer pendingComputer;
    private HardwareExecutionProfile pendingProfile;
    private StorageDeviceRouter storage;
    private ComputerFileSystem files;
    private ProgramRepository programs;
    private SourceProgramManager sources;
    private PackageManager packages;
    private VmModuleLoader moduleLoader;
    private HardwareDeviceAdapter adapter;
    private ComputerRuntime runtime;
    private HardwareExecutionState state = HardwareExecutionState.READY;
    private String diagnostic = "READY";
    private final Map<String, ProgramModule> activePrograms = new LinkedHashMap<>();
    private Map<String, ProgramModule> suspendedPrograms = Map.of();
    private double batteryChargeWattHours;
    private boolean batteryPresent;
    private boolean storagePowerSuspended;
    private int currentThrottlePercent;
    private int storageBackpressurePercent;
    private long lastStorageIoNanoseconds;
    private long tickCount;
    private boolean removed;

    public HardwareRuntime(DesktopComputer computer, DevicePlatformService platforms, StorageBackend storage,
                           VmModuleLoader moduleLoader) {
        this(computer, platforms, List.of(Objects.requireNonNull(storage, "storage")), moduleLoader, null);
    }

    public HardwareRuntime(DesktopComputer computer, DevicePlatformService platforms, StorageBackend storage,
                           VmModuleLoader moduleLoader, VmOutput output) {
        this(computer, platforms, List.of(Objects.requireNonNull(storage, "storage")), moduleLoader, output);
    }

    public HardwareRuntime(DesktopComputer computer, DevicePlatformService platforms, List<StorageBackend> storage,
                           VmModuleLoader moduleLoader) {
        this(computer, platforms, storage, moduleLoader, null);
    }

    public HardwareRuntime(DesktopComputer computer, DevicePlatformService platforms, List<StorageBackend> storage,
                           VmModuleLoader moduleLoader, VmOutput output) {
        this.computer = Objects.requireNonNull(computer, "computer");
        this.platforms = Objects.requireNonNull(platforms, "platforms");
        this.storageDelegates = List.copyOf(Objects.requireNonNull(storage, "storage"));
        this.suppliedModuleLoader = moduleLoader;
        this.output = output;
        this.deviceId = DeviceId.of("hw-" + computer.id());
        DesktopComputer assessed = platforms.assessAndUpdate(computer);
        this.computer = assessed;
        this.profile = HardwareExecutionProfile.from(assessed, platforms.validate(assessed));
        this.profile.requireValid();
        initializeBattery();
        initializeStorage();
        initializeRuntime();
    }

    public DesktopComputer computer() {
        return computer;
    }

    public HardwareExecutionProfile profile() {
        return profile;
    }

    public HardwareExecutionState state() {
        return state;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public DeviceId deviceId() {
        return deviceId;
    }

    public ComputerFileSystem fileSystem() {
        return files;
    }

    public SourceProgramManager sourcePrograms() {
        return sources;
    }

    public PackageManager packages() {
        return packages;
    }

    public StorageDeviceRouter storage() {
        return storage;
    }

    public ComputerRuntime runtime() {
        return runtime;
    }

    public Optional<ComputerProgramReference> programReference() {
        return runtime.programReference();
    }

    public long memoryUsageBytes() {
        return runtime.memoryUsageBytes();
    }

    public int activeTaskCount() {
        return runtime.activeTaskCount();
    }

    public long tickCount() {
        return tickCount;
    }

    public boolean powerAvailable() {
        if (removed || pendingProfile != null || !profile.power().metadataKnown() || profile.power().capacityWatts() <= 0) {
            return false;
        }
        if (!profile.power().available()) {
            return false;
        }
        if (batteryPresent) {
            if (batteryChargeWattHours > 0) {
                return true;
            }
            return hasConnectedCharger()
                    && profile.power().maximumChargeWatts().orElse(0) >= profile.power().demandWatts();
        }
        return true;
    }

    public OptionalDouble batteryChargeWattHours() {
        return batteryPresent ? OptionalDouble.of(batteryChargeWattHours) : OptionalDouble.empty();
    }

    public int throttlePercent() {
        return currentThrottlePercent;
    }

    public long storageIoNanoseconds() {
        return lastStorageIoNanoseconds;
    }

    public int storageBackpressurePercent() {
        return storageBackpressurePercent;
    }

    public void setBatteryChargeWattHours(double value) {
        if (!batteryPresent) {
            throw new IllegalStateException("Computer has no battery");
        }
        if (!Double.isFinite(value) || value < 0 || value > profile.power().batteryCapacityWattHours().orElse(0)) {
            throw new IllegalArgumentException("Battery charge is outside its capacity");
        }
        batteryChargeWattHours = value;
    }

    public void setStorageUnavailable(String componentId, boolean unavailable) {
        storage.setUnavailable(componentId, unavailable);
    }

    public void updateComputer(DesktopComputer updated) {
        Objects.requireNonNull(updated, "updated");
        if (removed) {
            throw new IllegalStateException("Computer has been removed");
        }
        if (!computer.id().equals(updated.id()) || !computer.ownerId().equals(updated.ownerId())) {
            throw new IllegalArgumentException("Computer identity or owner cannot be changed");
        }
        computer = updated;
        revalidate();
    }

    public HardwareExecutionResult createSource(String programId, String source) {
        try {
            String path = "/programs/" + ProgramId.of(programId).value() + ".pys";
            long revision = sources.create(path, source);
            return HardwareExecutionResult.success(HardwareExecutionResult.Status.NO_OP, revision);
        } catch (RuntimeException error) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "SOURCE_CREATE_FAILED",
                    "Source program could not be created", List.of());
        }
    }

    public HardwareExecutionResult startSource(String path, long expectedSourceRevision, long expectedProgramRevision) {
        if (pendingProfile != null) {
            return hardwareChanged();
        }
        try {
            SourceCompilationResult compiled = sources.compile(path, expectedSourceRevision, expectedProgramRevision);
            if (!compiled.success()) {
                return HardwareExecutionResult.failure(HardwareExecutionResult.Status.COMPILATION_FAILED,
                        "SOURCE_COMPILATION_FAILED", "Source program did not pass compilation and verification",
                        diagnostics(compiled.diagnostics()));
            }
            LoadedProgram loaded = files.loadProgram(compiled.programId());
            ComputerProgramReference reference = ComputerProgramReference.forModule(ProgramId.of(compiled.programId()),
                    loaded.module());
            return startProgram(reference, loaded.module());
        } catch (RuntimeException error) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "SOURCE_PROGRAM_FAILED",
                    "Source program could not be loaded", List.of());
        }
    }

    public HardwareExecutionResult startCompiled(ComputerProgramReference reference, PbcModule module) {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(module, "module");
        if (pendingProfile != null) {
            return hardwareChanged();
        }
        try {
            StorageIdentifier id = StorageIdentifier.of("program", reference.programId().value());
            if (!files.storage().exists(id)) {
                programs.store(id, module);
            }
            LoadedProgram loaded = files.loadProgram(reference.programId().value());
            return startProgram(reference, loaded.module());
        } catch (RuntimeException error) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "PROGRAM_LOAD_FAILED",
                    "Compiled program could not be loaded", List.of());
        }
    }

    public HardwareExecutionResult start() {
        if (pendingProfile != null) {
            return hardwareChanged();
        }
        if (state == HardwareExecutionState.RUNNING || state == HardwareExecutionState.PAUSED) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "ALREADY_RUNNING",
                    "Computer already has active programs", List.of());
        }
        if (!profile.valid()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "INVALID_HARDWARE_PROFILE",
                    "Hardware execution profile is invalid", List.of());
        }
        if (!powerAvailable()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "INSUFFICIENT_ENERGY",
                    "Computer has no operational power", List.of());
        }
        releasePowerStorage();
        if (!suspendedPrograms.isEmpty()) {
            return resumeSuspended();
        }
        activePrograms.clear();
        ComputerRuntimeResult result = runtime.start(true);
        syncState(result);
        return HardwareExecutionResult.from(result);
    }

    public HardwareExecutionResult stop() {
        if (removed) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "COMPUTER_REMOVED",
                    "Computer has been removed", List.of());
        }
        if (pendingProfile != null) {
            return hardwareChanged();
        }
        ComputerRuntimeResult result = runtime.stop();
        activePrograms.clear();
        suspendedPrograms = Map.of();
        pendingProfile = null;
        pendingComputer = null;
        state = HardwareExecutionState.STOPPED;
        diagnostic = "STOPPED";
        currentThrottlePercent = 0;
        return HardwareExecutionResult.from(result);
    }

    public HardwareExecutionResult suspend() {
        if (state != HardwareExecutionState.RUNNING && state != HardwareExecutionState.PAUSED) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "NOT_RUNNING",
                    "Computer program is not running", List.of());
        }
        suspendedPrograms = copyPrograms(activePrograms);
        runtime.stop();
        activePrograms.clear();
        state = HardwareExecutionState.SUSPENDED;
        diagnostic = "SUSPENDED";
        currentThrottlePercent = 0;
        return HardwareExecutionResult.success(HardwareExecutionResult.Status.STOPPED, -1);
    }

    public HardwareExecutionResult pause() {
        ComputerRuntimeResult result = runtime.pause();
        if (result.isSuccess() && state == HardwareExecutionState.RUNNING) {
            state = HardwareExecutionState.PAUSED;
            diagnostic = "PAUSED";
        }
        return HardwareExecutionResult.from(result);
    }

    public HardwareExecutionResult resume() {
        if (state == HardwareExecutionState.PAUSED) {
            ComputerRuntimeResult result = runtime.resume();
            if (result.isSuccess()) {
                state = HardwareExecutionState.RUNNING;
                diagnostic = "RUNNING";
            }
            return HardwareExecutionResult.from(result);
        }
        if (state == HardwareExecutionState.SUSPENDED) {
            return resumeSuspended();
        }
        return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "NOT_SUSPENDED",
                "Computer program is not suspended", List.of());
    }

    public HardwareExecutionResult tick() {
        if (removed || state == HardwareExecutionState.READY || state == HardwareExecutionState.STOPPED
                || state == HardwareExecutionState.FAULTED || state == HardwareExecutionState.UNAVAILABLE) {
            return HardwareExecutionResult.success(HardwareExecutionResult.Status.NO_OP, runtime.taskId());
        }
        HardwareExecutionResult revalidated = revalidate();
        if (!revalidated.isSuccess()) {
            return revalidated;
        }
        if (state == HardwareExecutionState.PAUSED) {
            return HardwareExecutionResult.success(HardwareExecutionResult.Status.NO_OP, runtime.taskId());
        }
        if (state != HardwareExecutionState.RUNNING) {
            return HardwareExecutionResult.success(HardwareExecutionResult.Status.NO_OP, runtime.taskId());
        }
        if (!powerAvailable()) {
            return powerLoss();
        }
        releasePowerStorage();
        currentThrottlePercent = computeThrottlePercent();
        storageBackpressurePercent = computeStorageBackpressurePercent();
        int reduction = Math.min(99, currentThrottlePercent + storageBackpressurePercent);
        long budget = Math.max(1L, profile.cpu().instructionsPerTick() * (100L - reduction) / 100L);
        storage.resetModeledIo();
        ComputerRuntimeResult result;
        try {
            result = runtime.tick(true, budget);
        } catch (RuntimeException error) {
            state = HardwareExecutionState.FAULTED;
            diagnostic = "SCHEDULER_FAILURE";
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.FAULTED, diagnostic,
                    "Hardware-backed scheduler cycle failed", List.of());
        }
        lastStorageIoNanoseconds = storage.modeledIoNanoseconds();
        tickCount++;
        updateBattery();
        if (batteryPresent && batteryChargeWattHours <= 0 && !powerAvailable()) {
            return powerLoss();
        }
        syncActivePrograms();
        syncState(result);
        return HardwareExecutionResult.from(result);
    }

    public HardwareRuntimeInspection inspect() {
        return new HardwareRuntimeInspection(computer.id(), state, diagnostic, profile, memoryUsageBytes(),
                activeTaskCount(), powerAvailable(), currentThrottlePercent, lastStorageIoNanoseconds,
                storageBackpressurePercent);
    }

    public boolean restoreSnapshot(HardwareRuntimeState snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (!computer.id().equals(snapshot.computerId())) {
            throw new IllegalArgumentException("Runtime snapshot computer identity does not match");
        }
        if (!profile.fingerprint().equals(snapshot.profileFingerprint())) {
            state = HardwareExecutionState.SUSPENDED;
            diagnostic = "STALE_HARDWARE_PROFILE";
            return false;
        }
        if (snapshot.batteryChargeWattHours().isPresent() && batteryPresent) {
            setBatteryChargeWattHours(snapshot.batteryChargeWattHours().getAsDouble());
        }
        tickCount = snapshot.tickCount();
        if (snapshot.state() != HardwareExecutionState.RUNNING && snapshot.state() != HardwareExecutionState.PAUSED
                && snapshot.state() != HardwareExecutionState.SUSPENDED) {
            return true;
        }
        Map<String, ProgramModule> restored = new LinkedHashMap<>();
        try {
            for (String programId : snapshot.programIds()) {
                LoadedProgram loaded = files.loadProgram(programId);
                ComputerProgramReference reference = ComputerProgramReference.forModule(ProgramId.of(programId),
                        loaded.module());
                restored.put(programId, new ProgramModule(reference, loaded.module()));
            }
        } catch (RuntimeException error) {
            state = HardwareExecutionState.SUSPENDED;
            diagnostic = "RESTORE_PROGRAM_FAILED";
            return false;
        }
        suspendedPrograms = copyPrograms(restored);
        state = HardwareExecutionState.SUSPENDED;
        diagnostic = "RESTORED_SUSPENDED";
        return true;
    }

    public HardwareRuntimeState snapshot() {
        java.util.Set<String> identifiers = new java.util.TreeSet<>();
        identifiers.addAll(activePrograms.keySet());
        identifiers.addAll(suspendedPrograms.keySet());
        if (runtime.programReference().isPresent()) {
            identifiers.add(runtime.programReference().orElseThrow().programId().value());
        }
        return new HardwareRuntimeState(computer.id(), profile.fingerprint(), state, batteryChargeWattHours(),
                tickCount, List.copyOf(identifiers));
    }

    public void collectGarbage() {
        runtime.scheduler().ifPresent(Scheduler::collectGarbage);
    }

    public DeviceCheckpointResult checkpoint() {
        return runtime.checkpoint(checkpointProfile());
    }

    public DeviceRestoreResult restore(byte[] record, PbcModule module, String expectedFingerprint) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(module, "module");
        if (!profile.fingerprint().equals(expectedFingerprint)) {
            return DeviceRestoreResult.failure(List.of(new DeviceError("STALE_HARDWARE_PROFILE",
                    "Checkpoint hardware profile does not match the current computer", false)));
        }
        return runtime.restore(record, module, profile.toVmExecutionProfile(), checkpointProfile());
    }

    public void deactivate() {
        if (removed) {
            return;
        }
        suspendedPrograms = copyPrograms(activePrograms);
        activePrograms.clear();
        runtime.deactivate();
        state = HardwareExecutionState.UNAVAILABLE;
        diagnostic = "CHUNK_UNLOADED";
    }

    public void activate() {
        if (removed) {
            return;
        }
        if (runtime.activate()) {
            state = HardwareExecutionState.READY;
            diagnostic = "READY";
        }
    }

    public void remove() {
        if (removed) {
            return;
        }
        runtime.remove();
        removed = true;
        state = HardwareExecutionState.REMOVED;
        diagnostic = "REMOVED";
        storage.setAllUnavailable(true);
    }

    private void initializeBattery() {
        batteryPresent = profile.power().batteryCapacityWattHours().isPresent();
        batteryChargeWattHours = batteryPresent
                ? profile.power().batteryChargeWattHours().orElse(profile.power().batteryCapacityWattHours().orElse(0))
                : 0;
    }

    private void initializeStorage() {
        if (storageDelegates.size() != profile.storage().size()) {
            throw new HardwareRuntimeException("STORAGE_DEVICE_MISMATCH",
                    "Storage backend count does not match the installed storage devices");
        }
        List<StorageDeviceRouter.Device> devices = new ArrayList<>();
        String defaultKey = profile.storage().stream().filter(HardwareExecutionProfile.StorageSnapshot::bootDevice)
                .findFirst().orElse(profile.storage().get(0)).componentId();
        for (int index = 0; index < profile.storage().size(); index++) {
            HardwareExecutionProfile.StorageSnapshot device = profile.storage().get(index);
            StorageProfile deviceProfile = deviceStorageProfile(device);
            devices.add(new StorageDeviceRouter.Device(device.componentId(),
                    new BoundedStorageBackend(storageDelegates.get(index), deviceProfile),
                    device.sequentialReadMegabytesPerSecond(), device.sequentialWriteMegabytesPerSecond(),
                    device.latencyNanoseconds()));
        }
        storage = new StorageDeviceRouter(devices, defaultKey);
        programs = new ProgramRepository(storage, profile.toVmExecutionProfile().verificationProfile());
        files = new ComputerFileSystem(storage, profile.toStorageProfile(), programs);
        files.recover();
        sources = new SourceProgramManager(files, profile);
        packages = new PackageManager(files);
        moduleLoader = suppliedModuleLoader != null ? suppliedModuleLoader
                : new PackageModuleLoader(new StorageModuleLoader(storage), packages);
    }

    private StorageProfile deviceStorageProfile(HardwareExecutionProfile.StorageSnapshot device) {
        StorageProfile base = profile.toStorageProfile();
        return new StorageProfile(base.maxRecordBytes(), base.maxCheckpointBytes(), base.maxMetadataBytes(),
                base.maxReadBytes(), base.maxWriteBytes(), Math.max(1L, device.logicalCapacityBytes()),
                base.maxListRecords(), base.maxRecords());
    }

    private void initializeRuntime() {
        adapter = new HardwareDeviceAdapter(deviceId, profile, files);
        runtime = new ComputerRuntime(deviceId, profile, adapter, output, moduleLoader);
        adapter.attach(this);
        if (!runtime.activate()) {
            throw new HardwareRuntimeException("RUNTIME_ACTIVATION_FAILED", "Computer runtime could not be activated");
        }
        state = HardwareExecutionState.READY;
        diagnostic = "READY";
    }

    private HardwareExecutionResult startProgram(ComputerProgramReference reference, PbcModule module) {
        if (!profile.valid()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "INVALID_HARDWARE_PROFILE",
                    "Hardware execution profile is invalid", List.of());
        }
        if (!powerAvailable()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "INSUFFICIENT_ENERGY",
                    "Computer has no operational power", List.of());
        }
        releasePowerStorage();
        ComputerRuntimeResult result = runtime.startProgram(reference, module, true);
        if (result.isSuccess()) {
            activePrograms.put(reference.programId().value(), new ProgramModule(reference, module));
            syncState(result);
        }
        return HardwareExecutionResult.from(result);
    }

    private HardwareExecutionResult resumeSuspended() {
        if (pendingProfile != null) {
            if (!rebuildPending()) {
                return HardwareExecutionResult.failure(HardwareExecutionResult.Status.HARDWARE_CHANGED,
                        "HARDWARE_CHANGE_PENDING", "Hardware change must be resolved before resume", List.of());
            }
        }
        if (!profile.valid()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "INVALID_HARDWARE_PROFILE",
                    "Hardware execution profile is invalid", List.of());
        }
        if (!powerAvailable()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "INSUFFICIENT_ENERGY",
                    "Computer has no operational power", List.of());
        }
        if (suspendedPrograms.isEmpty()) {
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.DENIED, "NO_PROGRAM",
                    "No suspended program is available", List.of());
        }
        releasePowerStorage();
        Map<String, ProgramModule> restart = new LinkedHashMap<>(suspendedPrograms);
        suspendedPrograms = Map.of();
        for (ProgramModule program : restart.values()) {
            HardwareExecutionResult result = startProgram(program.reference(), program.module());
            if (!result.isSuccess()) {
                runtime.stop();
                activePrograms.clear();
                suspendedPrograms = copyPrograms(restart);
                state = HardwareExecutionState.SUSPENDED;
                diagnostic = result.code();
                return result;
            }
        }
        state = HardwareExecutionState.RUNNING;
        diagnostic = "RUNNING";
        return HardwareExecutionResult.success(HardwareExecutionResult.Status.STARTED, runtime.taskId());
    }

    private HardwareExecutionResult revalidate() {
        try {
            DesktopComputer assessed = platforms.assessAndUpdate(computer);
            HardwareExecutionProfile current = HardwareExecutionProfile.from(assessed, platforms.validate(assessed));
            if (!current.fingerprint().equals(profile.fingerprint()) || current.valid() != profile.valid() || !current.valid()) {
                pendingComputer = assessed;
                pendingProfile = current;
                suspendedPrograms = copyPrograms(activePrograms);
                activePrograms.clear();
                runtime.stop();
                state = HardwareExecutionState.SUSPENDED;
                diagnostic = "HARDWARE_CHANGED";
                currentThrottlePercent = 0;
                return hardwareChanged();
            }
            computer = assessed;
            return HardwareExecutionResult.success(HardwareExecutionResult.Status.NO_OP, runtime.taskId());
        } catch (RuntimeException error) {
            state = HardwareExecutionState.FAULTED;
            diagnostic = "HARDWARE_REVALIDATION_FAILED";
            return HardwareExecutionResult.failure(HardwareExecutionResult.Status.FAULTED, diagnostic,
                    "Hardware configuration could not be revalidated", List.of());
        }
    }

    private boolean rebuildPending() {
        try {
            DesktopComputer nextComputer = pendingComputer;
            HardwareExecutionProfile nextProfile = pendingProfile;
            runtime.remove();
            computer = nextComputer;
            profile = nextProfile;
            pendingComputer = null;
            pendingProfile = null;
            initializeBattery();
            initializeStorage();
            initializeRuntime();
            return true;
        } catch (RuntimeException error) {
            state = HardwareExecutionState.FAULTED;
            diagnostic = "HARDWARE_REBUILD_FAILED";
            return false;
        }
    }

    private HardwareExecutionResult hardwareChanged() {
        return HardwareExecutionResult.failure(HardwareExecutionResult.Status.HARDWARE_CHANGED, "HARDWARE_CHANGED",
                "Hardware changed; execution is suspended pending revalidation", List.of());
    }

    private void syncActivePrograms() {
        activePrograms.clear();
        for (Map.Entry<ComputerProgramReference, PbcModule> entry : runtime.activePrograms().entrySet()) {
            activePrograms.put(entry.getKey().programId().value(), new ProgramModule(entry.getKey(), entry.getValue()));
        }
    }

    private void syncState(ComputerRuntimeResult result) {
        ComputerRuntimeState runtimeState = runtime.state();
        if (runtimeState == ComputerRuntimeState.RUNNING) {
            state = runtime.isPaused() ? HardwareExecutionState.PAUSED : HardwareExecutionState.RUNNING;
            diagnostic = runtime.isPaused() ? "PAUSED" : "RUNNING";
        } else if (runtimeState == ComputerRuntimeState.FAULTED) {
            state = HardwareExecutionState.FAULTED;
            diagnostic = runtime.diagnostic();
        } else if (runtimeState == ComputerRuntimeState.UNAVAILABLE) {
            state = HardwareExecutionState.UNAVAILABLE;
            diagnostic = runtime.diagnostic();
        } else if (runtimeState == ComputerRuntimeState.REMOVED) {
            state = HardwareExecutionState.REMOVED;
            diagnostic = runtime.diagnostic();
        } else {
            state = HardwareExecutionState.STOPPED;
            diagnostic = result.code() == null ? runtime.diagnostic() : result.code();
        }
        if (!result.isSuccess() && result.code() != null) {
            diagnostic = result.code();
        }
    }

    private HardwareExecutionResult powerLoss() {
        suspendedPrograms = copyPrograms(activePrograms);
        activePrograms.clear();
        runtime.stop();
        state = HardwareExecutionState.STOPPED;
        diagnostic = "INSUFFICIENT_ENERGY";
        currentThrottlePercent = 0;
        storageBackpressurePercent = 0;
        storage.setAllUnavailable(true);
        storagePowerSuspended = true;
        return HardwareExecutionResult.failure(HardwareExecutionResult.Status.STOPPED, "INSUFFICIENT_ENERGY",
                "Computer stopped safely because power is unavailable", List.of());
    }

    private int computeStorageBackpressurePercent() {
        if (lastStorageIoNanoseconds <= 0) {
            return 0;
        }
        return (int) Math.min(90L, Math.max(1L, lastStorageIoNanoseconds / 10_000_000L));
    }

    private int computeThrottlePercent() {
        if (!profile.thermal().metadataKnown() || profile.thermal().coolingCapacityWatts() <= 0) {
            return 0;
        }
        BigDecimal utilization = BigDecimal.ZERO;
        if (runtime.lastCycle().isPresent() && profile.cpu().instructionsPerTick() > 0) {
            utilization = BigDecimal.valueOf(runtime.lastCycle().orElseThrow().instructionsExecuted())
                    .divide(BigDecimal.valueOf(profile.cpu().instructionsPerTick()), 10, RoundingMode.DOWN)
                    .min(BigDecimal.ONE);
        }
        BigDecimal workload = BigDecimal.valueOf(profile.thermal().baseHeatWatts())
                .add(BigDecimal.valueOf(profile.power().demandWatts()).multiply(utilization));
        return HardwareExecutionProfile.throttlePercent(workload,
                BigDecimal.valueOf(profile.thermal().coolingCapacityWatts()));
    }

    private void updateBattery() {
        if (!batteryPresent) {
            return;
        }
        BigDecimal capacity = BigDecimal.valueOf(profile.power().batteryCapacityWattHours().orElse(0));
        BigDecimal demand = BigDecimal.valueOf(profile.power().demandWatts());
        BigDecimal chargeWatts = hasConnectedCharger()
                ? BigDecimal.valueOf(profile.power().maximumChargeWatts().orElse(0)) : BigDecimal.ZERO;
        BigDecimal next = BigDecimal.valueOf(batteryChargeWattHours)
                .add(chargeWatts.subtract(demand).divide(BigDecimal.valueOf(20L), 10, RoundingMode.DOWN));
        batteryChargeWattHours = next.max(BigDecimal.ZERO).min(capacity).doubleValue();
    }

    private void releasePowerStorage() {
        if (storagePowerSuspended) {
            storage.setAllUnavailable(false);
            storagePowerSuspended = false;
        }
    }

    private boolean hasConnectedCharger() {
        for (var connection : computer.powerConnections()) {
            for (var assignment : computer.components()) {
                if (assignment.instance().id().equals(connection.from().componentId())
                        || assignment.instance().id().equals(connection.to().componentId())) {
                    if (assignment.component().role() == dev.powerup.hardware.HardwareComponentRole.POWER_CONTROLLER) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private VmCheckpointProfile checkpointProfile() {
        VmCheckpointProfile base = VmCheckpointProfile.defaults();
        return new VmCheckpointProfile(Math.max(1L, Math.min(base.maxBytes(), profile.logicalStorageCapacityBytes())),
                base.maxObjects(), base.maxGraphWork());
    }

    private static List<String> diagnostics(List<SourceDiagnostic> diagnostics) {
        List<String> result = new ArrayList<>();
        for (SourceDiagnostic diagnostic : diagnostics) {
            result.add(diagnostic.stage() + ":" + diagnostic.code() + ":" + diagnostic.message());
        }
        return List.copyOf(result);
    }

    private static Map<String, ProgramModule> copyPrograms(Map<String, ProgramModule> source) {
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private record ProgramModule(ComputerProgramReference reference, PbcModule module) {
    }
}
