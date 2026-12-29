package dev.powerup.integration.neoforge;

import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.editor.BlueprintEditorService;
import dev.powerup.blueprint.editor.BlueprintGraphRepository;
import dev.powerup.runtime.device.DeviceId;
import dev.powerup.runtime.device.DeviceMetadata;
import dev.powerup.runtime.device.DeviceState;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.network.WirelessLimits;
import dev.powerup.runtime.network.WirelessNetworkService;
import dev.powerup.runtime.device.DeviceCheckpointResult;
import dev.powerup.runtime.device.DeviceError;
import dev.powerup.runtime.device.DeviceRestoreResult;
import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerHardwareProfileCodec;
import dev.powerup.runtime.computer.ComputerLifecycle;
import dev.powerup.runtime.computer.ComputerLifecycleState;
import dev.powerup.runtime.computer.ComputerNetworkService;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntime;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.computer.ComputerShell;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceProgramManager;
import dev.powerup.runtime.computer.os.ComputerOperatingSystem;
import dev.powerup.runtime.computer.os.OsState;
import dev.powerup.runtime.machine.ProgrammableMachineDeviceAdapter;
import dev.powerup.runtime.robot.RobotComputerService;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pkg.PackageManager;
import dev.powerup.runtime.storage.CheckpointStore;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.LoadedProgram;
import dev.powerup.runtime.storage.ProgramRepository;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.vm.PackageModuleLoader;
import dev.powerup.runtime.vm.StorageModuleLoader;
import dev.powerup.runtime.vm.VmCheckpointProfile;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.transaction.Transaction;

public final class ComputerBlockEntity extends BlockEntity {
    private static final String ID_KEY = "PowerUpDeviceId";
    private static final String HARDWARE_KEY = "PowerUpHardware";
    private static final String STATE_KEY = "PowerUpDeviceState";
    private static final String PROGRAM_KEY = "PowerUpProgram";
    private static final String ENTRYPOINT_KEY = "PowerUpEntrypoint";
    private static final String ENERGY_KEY = "PowerUpEnergy";
    private static final String STORAGE_KEY = "PowerUpStorage";
    private static final String EDITOR_OWNER_KEY = "PowerUpEditorOwner";
    private static final String LIFECYCLE_KEY = "PowerUpLifecycleState";
    private static final String INTERRUPTED_KEY = "PowerUpExecutionInterrupted";
    private static final String OS_APPLICATION_KEY = "PowerUpOsApplication";
    private static final String CHANNEL_KEY = "PowerUpComputerChannel";
    private static final int MAX_ENCODED_STORAGE_CHARS = 32_000_000;

    private DeviceId deviceId;
    private ComputerHardwareProfile hardware;
    private String wirelessChannel = WirelessLimits.DEFAULT_CHANNEL;
    private ComputerStorageBackend storage;
    private ProgramRepository programs;
    private ComputerFileSystem fileSystem;
    private PackageManager packages;
    private PackageModuleLoader packageModuleLoader;
    private ComputerShell shell;
    private SourceProgramManager sourcePrograms;
    private CheckpointStore checkpoints;
    private ComputerEnergyHandler energy;
    private ComputerDeviceAdapter adapter;
    private final Map<String, MachineAttachment> attachedMachines = new TreeMap<>();
    private ComputerRuntime runtime;
    private ComputerLifecycle lifecycle;
    private ComputerOperatingSystem operatingSystem;
    private BlueprintEditorService blueprintEditor;
    private UUID editorOwner;
    private boolean loaded;
    private boolean persistenceValid = true;
    private String persistenceDiagnostic = "";
    private String savedLifecycleState = "";
    private boolean executionInterrupted;
    private boolean osApplication;

    public ComputerBlockEntity(BlockPos pos, BlockState state) {
        super(ComputerBlocks.computerBlockEntityType(), pos, state);
        this.deviceId = DeviceId.of("computer-" + UUID.randomUUID());
        initialize(ComputerHardwareProfile.defaults(), new ComputerStorageBackend(
                ComputerHardwareProfile.defaults().toStorageProfile()), null);
    }

    @Override
    public void onLoad() {
        if (getLevel() == null || getLevel().isClientSide()) {
            return;
        }
        if (!persistenceValid || deviceState() == DeviceState.REMOVED) {
            loaded = false;
            return;
        }
        loaded = true;
        String previousState = executionInterrupted ? "RUNNING" : savedLifecycleState;
        if (!lifecycle.activate(hasPower(), previousState)) {
            loaded = false;
            operatingSystem.deactivate();
            invalidateCapabilities();
            return;
        }
        operatingSystem.activate(hasPower());
        savedLifecycleState = "";
        executionInterrupted = false;
        if (!ComputerServerRuntime.register(this)) {
            loaded = false;
            lifecycle.deactivate();
            operatingSystem.deactivate();
            persistenceDiagnostic = "DUPLICATE_DEVICE_ID";
            invalidateCapabilities();
        }
        refreshMachineAttachments();
        invalidateCapabilities();
    }

    @Override
    public void onChunkUnloaded() {
        executionInterrupted |= lifecycle.isActive();
        loaded = false;
        if (getLevel() != null && !getLevel().isClientSide()) {
            BlueprintEditorSessions.removeComputer(getLevel().getServer(), deviceId.value());
            ComputerServerRuntime.unregister(this);
            clearMachineAttachments();
            lifecycle.deactivate();
            operatingSystem.deactivate();
            invalidateCapabilities();
        }
    }

    @Override
    public void setRemoved() {
        loaded = false;
        if (getLevel() != null && !getLevel().isClientSide()) {
            BlueprintEditorSessions.removeComputer(getLevel().getServer(), deviceId.value());
        }
        ComputerServerRuntime.unregister(this);
        clearMachineAttachments();
        lifecycle.remove();
        operatingSystem.deactivate();
        super.setRemoved();
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        persistenceValid = true;
        persistenceDiagnostic = "";
        savedLifecycleState = "";
        executionInterrupted = false;
        final DeviceId loadedId;
        final ComputerHardwareProfile loadedHardware;
        final ComputerStorageBackend loadedStorage;
        final ComputerEnergyHandler loadedEnergy;
        final UUID loadedEditorOwner;
        final String loadedLifecycleState;
        final boolean loadedInterrupted;
        final boolean loadedOsApplication;
        try {
            loadedId = input.getString(ID_KEY).map(DeviceId::of).orElse(deviceId);
            loadedHardware = readHardware(input);
            loadedStorage = readStorage(input, loadedHardware);
            loadedEnergy = readEnergy(input, loadedHardware);
            loadedEditorOwner = input.getString(EDITOR_OWNER_KEY).map(UUID::fromString).orElse(null);
            loadedLifecycleState = input.getStringOr(LIFECYCLE_KEY, "");
            loadedInterrupted = input.getBooleanOr(INTERRUPTED_KEY, false);
            loadedOsApplication = input.getBooleanOr(OS_APPLICATION_KEY, false);
            String loadedChannel = input.getStringOr(CHANNEL_KEY, "");
            if (WirelessLimits.validChannel(loadedChannel)) {
                wirelessChannel = loadedChannel;
            }
        } catch (RuntimeException error) {
            persistenceValid = false;
            persistenceDiagnostic = "PERSISTENCE_INVALID";
            return;
        }
        this.deviceId = loadedId;
        this.hardware = loadedHardware;
        this.editorOwner = loadedEditorOwner;
        this.savedLifecycleState = loadedLifecycleState;
        this.executionInterrupted = loadedInterrupted;
        this.osApplication = loadedOsApplication;
        initialize(loadedHardware, loadedStorage, loadedEnergy);
        loaded = false;
        try {
            DeviceState savedState = DeviceState.valueOf(input.getStringOr(STATE_KEY, DeviceState.AVAILABLE.name()));
            if (savedState == DeviceState.REMOVED) {
                persistenceValid = false;
                persistenceDiagnostic = "DEVICE_REMOVED";
                runtime.remove();
            }
        } catch (IllegalArgumentException error) {
            persistenceValid = false;
            persistenceDiagnostic = "PERSISTENCE_INVALID";
        }
        try {
            readProgram(input);
        } catch (RuntimeException error) {
            persistenceDiagnostic = "PROGRAM_LOAD_FAILED";
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putString(ID_KEY, deviceId.value());
        String encodedHardware = Base64.getEncoder().encodeToString(ComputerHardwareProfileCodec.encode(hardware));
        if (encodedHardware.length() > 4_096) {
            throw new IllegalArgumentException("Computer hardware profile exceeds its NBT budget");
        }
        output.putString(HARDWARE_KEY, encodedHardware);
        output.putString(STATE_KEY, deviceState().name());
        output.putString(LIFECYCLE_KEY, lifecycle.state().name());
        output.putBoolean(INTERRUPTED_KEY, executionInterrupted);
        output.putBoolean(OS_APPLICATION_KEY, osApplication && runtime.programReference().isPresent());
        output.putString(CHANNEL_KEY, wirelessChannel);
        runtime.programReference().ifPresent(reference -> {
            output.putString(PROGRAM_KEY, reference.programId().value());
            output.putString(ENTRYPOINT_KEY, reference.entrypoint());
        });
        energy.serialize(output.child(ENERGY_KEY));
        String encoded = Base64.getEncoder().encodeToString(storage.serialize());
        if (encoded.length() > MAX_ENCODED_STORAGE_CHARS) {
            throw new StorageException("LIMIT_EXCEEDED", "Computer storage exceeds its NBT budget");
        }
        output.putString(STORAGE_KEY, encoded);
        if (editorOwner != null) {
            output.putString(EDITOR_OWNER_KEY, editorOwner.toString());
        }
    }

    public InteractionResult interact(Player player) {
        if (getLevel() == null || getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (player == null) {
            return InteractionResult.FAIL;
        }
        if (!isDeviceLoaded()) {
            player.displayClientMessage(Component.literal("Power Up! Computer is unavailable: "
                    + persistenceDiagnostic), false);
            return InteractionResult.FAIL;
        }
        if (player.isSecondaryUseActive()) {
            sendStatus(player);
            if (player instanceof ServerPlayer serverPlayer) {
                BlueprintEditorNetwork.open(serverPlayer, this);
            }
            return InteractionResult.SUCCESS_SERVER;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            ComputerTerminalNetwork.open(serverPlayer, this);
        }
        return InteractionResult.SUCCESS_SERVER;
    }

    public void serverShutdown() {
        executionInterrupted |= lifecycle.isActive();
        loaded = false;
        if (getLevel() != null && !getLevel().isClientSide()) {
            BlueprintEditorSessions.removeComputer(getLevel().getServer(), deviceId.value());
        }
        clearMachineAttachments();
        lifecycle.shutdown();
        operatingSystem.deactivate();
        if (getLevel() != null) {
            invalidateCapabilities();
        }
    }

    public void serverFailure() {
        persistenceDiagnostic = "SERVER_FAILURE";
        lifecycle.fail("SERVER_FAILURE");
        setChanged();
    }

    public void serverTick() {
        if (!isDeviceLoaded()) {
            return;
        }
        operatingSystem.tick(hasPower());
        ComputerLifecycleState state = lifecycle.state();
        if (state == ComputerLifecycleState.BOOTING) {
            lifecycle.tick(hasPower());
            setChanged();
            return;
        }
        if (state == ComputerLifecycleState.WAITING && !lifecycle.isExecuting()) {
            lifecycle.tick(hasPower());
            setChanged();
            return;
        }
        if (!lifecycle.isExecuting()) {
            lifecycle.tick(hasPower());
            setChanged();
            return;
        }
        if (!hasPower()) {
            lifecycle.tick(false);
            setChanged();
            return;
        }
        try {
            if (extractEnergy(1) != 1) {
                lifecycle.tick(false);
                setChanged();
                return;
            }
        } catch (RuntimeException error) {
            persistenceDiagnostic = "ENERGY_FAILURE";
            lifecycle.tick(false);
            setChanged();
            return;
        }
        lifecycle.tick(true);
        if (!hasPower()) {
            lifecycle.tick(false);
        }
        setChanged();
    }

    public void installProgram(ComputerProgramReference reference, PbcModule module) {
        if (!persistenceValid || runtime.isRemoved()) {
            throw new IllegalStateException("Computer cannot accept a program");
        }
        StorageIdentifier id = StorageIdentifier.of("program", reference.programId().value());
        if (storage.exists(id)) {
            programs.replace(id, module, storage.metadata(id).generation());
        } else {
            programs.store(id, module);
        }
        runtime.installProgram(reference, module);
        osApplication = false;
        lifecycle.programInstalled(hasPower());
        persistenceDiagnostic = "";
        setChanged();
    }

    public DeviceCheckpointResult saveCheckpoint() {
        DeviceCheckpointResult result = runtime.checkpoint(checkpointProfile());
        if (!result.isSuccess()) {
            return result;
        }
        try {
            checkpoints.write(StorageIdentifier.of("checkpoint", deviceId.value()), result.bytesOrThrow());
            setChanged();
            return result;
        } catch (StorageException error) {
            return DeviceCheckpointResult.failure(List.of(new DeviceError("CHECKPOINT_STORAGE_FAILURE",
                    "Computer checkpoint could not be persisted", false)));
        }
    }

    public DeviceRestoreResult restoreCheckpoint() {
        if (runtime.programReference().isEmpty() || runtime.installedModule().isEmpty()) {
            return DeviceRestoreResult.failure(List.of(new DeviceError("CHECKPOINT_RESTORE_REJECTED",
                    "No installed program is available for restore", false)));
        }
        try {
            byte[] record = checkpoints.read(StorageIdentifier.of("checkpoint", deviceId.value()));
            refreshMachineAttachments();
            DeviceRestoreResult result = runtime.restore(record, runtime.installedModule().orElseThrow(),
                    hardware.toVmExecutionProfile(), checkpointProfile());
            if (result.isSuccess()) {
                lifecycle.restored(hasPower());
                if (!hasPower()) {
                    return DeviceRestoreResult.failure(List.of(new DeviceError("CHECKPOINT_POWER_REQUIRED",
                            "Checkpoint restored only in a suspended state because power is unavailable", false)));
                }
            }
            return result;
        } catch (StorageException error) {
            return DeviceRestoreResult.failure(List.of(new DeviceError("CHECKPOINT_STORAGE_FAILURE",
                    "Computer checkpoint could not be read", false)));
        }
    }

    public DeviceId deviceId() {
        return deviceId;
    }

    public ComputerHardwareProfile hardware() {
        return hardware;
    }

    public ComputerRuntimeState runtimeState() {
        return runtime.state();
    }

    public ComputerLifecycleState lifecycleState() {
        return lifecycle.state();
    }

    public ComputerLifecycle lifecycle() {
        return lifecycle;
    }

    public ComputerOperatingSystem operatingSystem() {
        return operatingSystem;
    }

    public OsState osState() {
        return operatingSystem.state();
    }

    public String osDiagnostic() {
        return operatingSystem.diagnostic();
    }

    public ComputerRuntimeResult requestRun() {
        return lifecycle.requestRun(hasPower());
    }

    public ComputerRuntimeResult requestStop() {
        return lifecycle.requestStop(hasPower());
    }

    public ComputerRuntimeResult requestRestart() {
        return lifecycle.requestRestart(hasPower());
    }

    public ComputerShell.Result executeShell(String command, String workingDirectory) {
        return executeShell(command, workingDirectory, null);
    }

    public ComputerShell.Result executeShell(String command, String workingDirectory, UUID owner) {
        if (!persistenceValid || runtime.isRemoved()) {
            throw new IllegalStateException("Computer filesystem is unavailable");
        }
        ComputerShell.Result result = shell.execute(command, workingDirectory, owner);
        setChanged();
        return result;
    }

    public RobotComputerService robotService() {
        return new ComputerRobotService(this);
    }

    public LoadedProgram loadProgram(String programId) {
        return programs.load(StorageIdentifier.of("program", programId));
    }

    public SourceCompilationResult compileSource(String path, long expectedSourceRevision,
                                                  long expectedProgramRevision) {
        if (!persistenceValid || runtime.isRemoved()) {
            throw new IllegalStateException("Computer source editor is unavailable");
        }
        if (lifecycle.isActive()) {
            throw new IllegalStateException("EXECUTION_ACTIVE");
        }
        SourceCompilationResult result = sourcePrograms.compile(path, expectedSourceRevision, expectedProgramRevision);
        if (result.success()) {
            LoadedProgram loaded = fileSystem.loadProgram(result.programId());
            ComputerProgramReference reference = ComputerProgramReference.forModule(ProgramId.of(result.programId()),
                    loaded.module());
            runtime.installProgram(reference, loaded.module());
            osApplication = false;
            lifecycle.programInstalled(hasPower());
            persistenceDiagnostic = "";
            setChanged();
        }
        return result;
    }

    public ComputerRuntimeResult runSource(String path, long expectedProgramRevision) {
        if (!persistenceValid || runtime.isRemoved()) {
            throw new IllegalStateException("Computer source editor is unavailable");
        }
        if (lifecycle.isActive()) {
            return ComputerRuntimeResult.failure(ComputerRuntimeResult.Status.DENIED, "ALREADY_RUNNING",
                    "Program is already active", -1);
        }
        LoadedProgram loaded = sourcePrograms.loadCompiled(path);
        if (loaded.metadata().generation() != expectedProgramRevision) {
            throw new StorageException("CONFLICT", "Compiled program revision does not match");
        }
        ComputerProgramReference reference = ComputerProgramReference.forModule(ProgramId.of(loaded.id().path()),
                loaded.module());
        runtime.installProgram(reference, loaded.module());
        osApplication = false;
        lifecycle.programInstalled(hasPower());
        setChanged();
        return lifecycle.requestRun(hasPower());
    }

    public SourceProgramManager sourcePrograms() {
        return sourcePrograms;
    }

    public long storageUsed() {
        return storage.quota().usedBytes();
    }

    public long storageQuota() {
        return storage.quota().quotaBytes();
    }

    public ComputerFileSystem fileSystem() {
        return fileSystem;
    }

    public PackageManager packages() {
        return packages;
    }

    public PackageModuleLoader packageModuleLoader() {
        return packageModuleLoader;
    }

    public List<String> programIds() {
        return programs.list("", null, 32).stream().map(metadata -> metadata.id().path()).toList();
    }

    public long programRevision() {
        if (runtime.programReference().isEmpty()) {
            return -1;
        }
        if (osApplication) {
            return operatingSystem.applicationRevision(runtime.programReference().orElseThrow().programId().value());
        }
        return programs.metadata(StorageIdentifier.of("program", runtime.programReference().orElseThrow().programId().value()))
                .generation();
    }

    public void selectProgram(String programId, long expectedRevision) {
        if (!persistenceValid || runtime.isRemoved()) {
            throw new IllegalStateException("Computer cannot select a program");
        }
        if (expectedRevision != programRevision()) {
            throw new IllegalArgumentException("STALE_PROGRAM_REVISION");
        }
        ProgramId selected = ProgramId.of(programId);
        LoadedProgram loadedProgram = programs.load(StorageIdentifier.of("program", selected.value()));
        runtime.installProgram(ComputerProgramReference.forModule(selected, loadedProgram.module()), loadedProgram.module());
        osApplication = false;
        lifecycle.programInstalled(hasPower());
        persistenceDiagnostic = "";
        setChanged();
    }

    public DeviceState deviceState() {
        if (runtime.isRemoved()) {
            return DeviceState.REMOVED;
        }
        if (!persistenceValid) {
            return DeviceState.UNAVAILABLE;
        }
        return runtime.deviceRegistry().metadata(deviceId).map(DeviceMetadata::state).orElse(DeviceState.UNAVAILABLE);
    }

    public String diagnostic() {
        if (!persistenceDiagnostic.isEmpty()) {
            return persistenceDiagnostic;
        }
        return lifecycle.diagnostic().isEmpty() ? runtime.diagnostic() : lifecycle.diagnostic();
    }

    public Optional<ComputerProgramReference> programReference() {
        return runtime.programReference();
    }

    public ComputerStorageBackend storageBackend() {
        return storage;
    }

    public BlueprintEditorService blueprintEditorService() {
        if (blueprintEditor == null) {
            BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
            blueprintEditor = new BlueprintEditorService(new BlueprintGraphRepository(storage, registry), registry);
        }
        return blueprintEditor;
    }

    public boolean claimEditorOwner(Player player) {
        if (editorOwner == null) {
            editorOwner = player.getUUID();
            setChanged();
        }
        return editorOwner.equals(player.getUUID());
    }

    public boolean canEditEditor(Player player) {
        return editorOwner != null && editorOwner.equals(player.getUUID());
    }

    public long energyStored() {
        return energy.getAmountAsLong();
    }

    public long energyCapacity() {
        return energy.getCapacityAsLong();
    }

    public long maxEnergyTransfer() {
        return hardware.maxEnergyTransfer();
    }

    public long insertEnergy(long amount) {
        requireEnergyAmount(amount);
        try (Transaction transaction = Transaction.openRoot()) {
            int inserted = energy.insert((int) amount, transaction);
            transaction.commit();
            setChanged();
            return inserted;
        }
    }

    public long extractEnergy(long amount) {
        requireEnergyAmount(amount);
        try (Transaction transaction = Transaction.openRoot()) {
            int extracted = energy.extract((int) amount, transaction);
            transaction.commit();
            setChanged();
            return extracted;
        }
    }

    public ComputerEnergyHandler energyCapability() {
        return isDeviceLoaded() && hardware.supportedCapabilities().contains(Capability.ENERGY) ? energy : null;
    }

    private boolean hasPower() {
        return hardware.supportedCapabilities().contains(Capability.ENERGY) && energy.getAmountAsLong() > 0;
    }

    public boolean isDeviceLoaded() {
        return loaded && persistenceValid && !runtime.isRemoved() && getLevel() != null && !getLevel().isClientSide();
    }

    public boolean networkAvailable() {
        return isDeviceLoaded() && hardware.supportedCapabilities().contains(Capability.NETWORK) && hasPower()
                && runtime.deviceRegistry().metadata(deviceId)
                .map(metadata -> metadata.state() == DeviceState.AVAILABLE
                        && metadata.supportedCapabilities().contains(Capability.NETWORK))
                .orElse(false);
    }

    public ComputerNetworkService networkService() {
        return ComputerServerRuntime.networkService(this);
    }

    public ComputerDeviceAdapter deviceAdapter() {
        return adapter;
    }

    public String wirelessChannel() {
        return wirelessChannel;
    }

    public void setWirelessChannel(String channel) {
        if (!WirelessLimits.validChannel(channel)) {
            return;
        }
        this.wirelessChannel = channel;
        setChanged();
    }

    public WirelessNetworkService wirelessService() {
        if (getLevel() == null || getLevel().isClientSide() || getLevel().getServer() == null
                || !hardware.supportedCapabilities().contains(Capability.NETWORK)) {
            return null;
        }
        return WirelessServerRuntime.service(getLevel(), deviceId, this::chargeWireless);
    }

    private boolean chargeWireless(long amount) {
        return energyStored() >= amount && extractEnergy(amount) == amount;
    }

    public void refreshMachineAttachments() {
        if (runtime == null || !isDeviceLoaded() || getLevel() == null || getLevel().isClientSide()
                || !hardware.supportedCapabilities().contains(Capability.MACHINE)) {
            clearMachineAttachments();
            return;
        }
        Map<String, ProgrammableMachineBlockEntity> adjacent = new TreeMap<>();
        for (Direction direction : Direction.values()) {
            if (level.getBlockEntity(worldPosition.relative(direction))
                    instanceof ProgrammableMachineBlockEntity machine && machine.isDeviceLoaded()) {
                adjacent.put(machine.machineId().value(), machine);
            }
        }
        for (String id : new ArrayList<>(attachedMachines.keySet())) {
            if (!adjacent.containsKey(id)) {
                runtime.unregisterAttachedDevice(DeviceId.of(id));
                attachedMachines.remove(id);
            }
        }
        for (Map.Entry<String, ProgrammableMachineBlockEntity> entry : adjacent.entrySet()) {
            String id = entry.getKey();
            ProgrammableMachineBlockEntity machine = entry.getValue();
            ProgrammableMachineDeviceAdapter machineAdapter = machine.deviceAdapter();
            MachineAttachment current = attachedMachines.get(id);
            if (current != null && current.machine() == machine && current.adapter() == machineAdapter
                    && runtime.deviceRegistry().isAssigned(deviceId, DeviceId.of(id))
                    && runtime.deviceRegistry().metadata(DeviceId.of(id)).isPresent()) {
                continue;
            }
            if (current != null) {
                runtime.unregisterAttachedDevice(DeviceId.of(id));
            }
            if (runtime.registerAttachedDevice(machineAdapter)) {
                attachedMachines.put(id, new MachineAttachment(machine, machineAdapter));
            }
        }
    }

    public ProgrammableMachineBlockEntity defaultMachine() {
        if (attachedMachines.size() != 1) {
            return null;
        }
        return attachedMachines.values().iterator().next().machine();
    }

    public void clearMachineAttachments() {
        if (runtime != null) {
            for (String id : attachedMachines.keySet()) {
                runtime.unregisterAttachedDevice(DeviceId.of(id));
            }
        }
        attachedMachines.clear();
    }

    private void initialize(ComputerHardwareProfile profile, ComputerStorageBackend backend,
                            ComputerEnergyHandler existingEnergy) {
        if (runtime != null) {
            runtime.remove();
        }
        this.hardware = profile;
        this.storage = backend;
        this.blueprintEditor = null;
        this.programs = new ProgramRepository(storage, PbcVerificationProfile.defaults());
        this.fileSystem = new ComputerFileSystem(storage, profile.toStorageProfile(), this.programs);
        this.packages = new PackageManager(this.fileSystem);
        this.packageModuleLoader = new PackageModuleLoader(new StorageModuleLoader(storage), this.packages);
        this.sourcePrograms = new SourceProgramManager(this.fileSystem, profile);
        this.checkpoints = new CheckpointStore(storage, profile.toStorageProfile());
        this.energy = existingEnergy == null ? newEnergyHandler(profile, 0) : existingEnergy;
        this.adapter = new ComputerDeviceAdapter(this);
        this.attachedMachines.clear();
        this.runtime = new ComputerRuntime(deviceId, profile, adapter, null, this.packageModuleLoader);
        this.lifecycle = new ComputerLifecycle(runtime);
        this.operatingSystem = new ComputerOperatingSystem(this.fileSystem, profile, this.runtime, this.lifecycle,
                value -> this.osApplication = value);
        this.shell = new ComputerShell(this.fileSystem, this.operatingSystem, this::networkService, this::robotService);
        this.loaded = false;
    }

    private ComputerEnergyHandler newEnergyHandler(ComputerHardwareProfile profile, long initialEnergy) {
        return new ComputerEnergyHandler(profile, initialEnergy, () -> {
            if (!isRemoved()) {
                ComputerBlockEntity.this.setChanged();
            }
        });
    }

    private void requireEnergyAmount(long amount) {
        if (amount < 0 || amount > Integer.MAX_VALUE || amount > hardware.maxEnergyTransfer()) {
            throw new IllegalArgumentException("Energy amount is outside the transfer limit");
        }
    }

    private void sendStatus(Player player) {
        String program = runtime.programReference().map(reference -> reference.programId().value()).orElse("none");
        player.displayClientMessage(Component.literal("Power Up! Computer " + deviceId.value()
                + " | state=" + lifecycle.state() + " | energy=" + energy.getAmountAsLong() + "/" + energy.getCapacityAsLong()
                + " | cpu=" + hardware.cpuInstructionBudget() + " | ram=" + hardware.ramCapacityBytes()
                + " | storage=" + hardware.storageCapacityBytes() + " | program=" + program
                + " | os=" + operatingSystem.state() + " (" + operatingSystem.diagnostic() + ")"
                + " | diagnostic=" + diagnostic()), false);
    }

    private ComputerHardwareProfile readHardware(ValueInput input) {
        Optional<String> encoded = input.getString(HARDWARE_KEY);
        if (encoded.isEmpty()) {
            return ComputerHardwareProfile.defaults();
        }
        if (encoded.orElseThrow().length() > 4_096) {
            throw new IllegalArgumentException("Computer hardware profile is too large");
        }
        return ComputerHardwareProfileCodec.decode(Base64.getDecoder().decode(encoded.orElseThrow()));
    }

    private ComputerStorageBackend readStorage(ValueInput input, ComputerHardwareProfile profile) {
        Optional<String> encoded = input.getString(STORAGE_KEY);
        if (encoded.isEmpty()) {
            return new ComputerStorageBackend(profile.toStorageProfile());
        }
        if (encoded.orElseThrow().length() > MAX_ENCODED_STORAGE_CHARS) {
            throw new IllegalArgumentException("Computer storage is too large");
        }
        return ComputerStorageBackend.deserialize(Base64.getDecoder().decode(encoded.orElseThrow()),
                profile.toStorageProfile());
    }

    private ComputerEnergyHandler readEnergy(ValueInput input, ComputerHardwareProfile profile) {
        ValueInput data = input.childOrEmpty(ENERGY_KEY);
        int stored = data.getInt("energy").orElse(0);
        if (stored < 0 || stored > profile.energyCapacity()) {
            throw new IllegalArgumentException("Invalid persisted energy");
        }
        return newEnergyHandler(profile, stored);
    }

    private void readProgram(ValueInput input) {
        Optional<String> program = input.getString(PROGRAM_KEY);
        Optional<String> entrypoint = input.getString(ENTRYPOINT_KEY);
        if (program.isEmpty() && entrypoint.isEmpty()) {
            return;
        }
        if (program.isEmpty() || entrypoint.isEmpty()) {
            throw new IllegalArgumentException("Incomplete program reference");
        }
        ComputerProgramReference reference = new ComputerProgramReference(ProgramId.of(program.orElseThrow()),
                entrypoint.orElseThrow());
        if (osApplication) {
            PbcModule module = operatingSystem.applicationModule(reference.programId().value()).orElseThrow(() ->
                    new StorageException("OS_APPLICATION_NOT_FOUND", "OS application is not available"));
            runtime.installProgram(reference, module);
            return;
        }
        LoadedProgram loadedProgram = programs.load(StorageIdentifier.of("program", reference.programId().value()));
        runtime.installProgram(reference, loadedProgram.module());
    }

    private VmCheckpointProfile checkpointProfile() {
        VmCheckpointProfile base = VmCheckpointProfile.defaults();
        return new VmCheckpointProfile(Math.min(base.maxBytes(), hardware.storageCapacityBytes()), base.maxObjects(),
                base.maxGraphWork());
    }

    private record MachineAttachment(ProgrammableMachineBlockEntity machine,
                                     ProgrammableMachineDeviceAdapter adapter) {
    }
}
