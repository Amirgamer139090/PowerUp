package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceState;
import dev.powerup.hardware.HardwareDiagnostic;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelResolution;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class ManufacturingService {
    private static final Comparator<ManufacturingJob> JOB_ORDER = Comparator
            .comparingLong(ManufacturingJob::createdTick)
            .thenComparing(ManufacturingJob::id);

    private final ManufacturingCatalog catalog;
    private final ManufacturingStationRegistry stations;
    private final LongSupplier tickSource;
    private final Supplier<UUID> instanceIdSource;
    private final ManufacturingResourceProvider resourceProvider;
    private final TreeMap<UUID, ManufacturingJob> jobs = new TreeMap<>();
    private final HashMap<UUID, ManufacturingResourceReservation> reservations = new HashMap<>();

    public ManufacturingService(ManufacturingCatalog catalog, ManufacturingStationRegistry stations,
                                LongSupplier tickSource) {
        this(catalog, stations, tickSource, UUID::randomUUID);
    }

    public ManufacturingService(ManufacturingCatalog catalog, ManufacturingStationRegistry stations,
                                LongSupplier tickSource, Supplier<UUID> instanceIdSource) {
        this(catalog, stations, tickSource, instanceIdSource,
                (ownerId, stationId) -> stations.find(stationId).orElseThrow().resources());
    }

    public ManufacturingService(ManufacturingCatalog catalog, ManufacturingStationRegistry stations,
                                LongSupplier tickSource, Supplier<UUID> instanceIdSource,
                                ManufacturingResourceProvider resourceProvider) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.tickSource = Objects.requireNonNull(tickSource, "tickSource");
        this.instanceIdSource = Objects.requireNonNull(instanceIdSource, "instanceIdSource");
        this.resourceProvider = Objects.requireNonNull(resourceProvider, "resourceProvider");
    }

    public static ManufacturingService withBuiltins(LongSupplier tickSource) {
        ManufacturingResourceLedger ledger = ManufacturingResourceLedger.withDefaults();
        ManufacturingStationRegistry stations = new ManufacturingStationRegistry();
        stations.register(ManufacturingStations.inMemory("precision-assembly",
                Set.of(ManufacturingModels.PRECISION_ASSEMBLY), 1, 8, ledger));
        return new ManufacturingService(ManufacturingCatalog.withBuiltins(), stations, tickSource);
    }

    public synchronized ManufacturingJob submit(UUID jobId, String definitionId, int revision, String stationId,
                                                 Optional<UUID> ownerId, Optional<String> requestedName) {
        return submit(jobId, new ManufacturingDefinitionKey(definitionId, revision), stationId, ownerId, requestedName);
    }

    public synchronized ManufacturingJob submit(ManufacturingDefinitionKey definitionKey, String stationId,
                                                 Optional<UUID> ownerId, Optional<String> requestedName) {
        return submit(UUID.randomUUID(), definitionKey, stationId, ownerId, requestedName);
    }

    public synchronized ManufacturingJob submit(UUID jobId, ManufacturingDefinitionKey definitionKey, String stationId,
                                                 Optional<UUID> ownerId, Optional<String> requestedName) {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(definitionKey, "definitionKey");
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(requestedName, "requestedName");
        String normalizedRequestedName = normalizeRequestedName(requestedName);
        ManufacturingJob existing = jobs.get(jobId);
        if (existing != null) {
            if (existing.definitionKey().equals(definitionKey)
                    && existing.stationId().equals(stationId)
                    && existing.ownerId().equals(ownerId)
                    && Objects.equals(existing.requestedName().orElse(null), normalizedRequestedName)) {
                return existing;
            }
            throw new ManufacturingServiceException("DUPLICATE_JOB_CONFLICT",
                    "Job ID was already used for a different manufacturing request");
        }
        if (jobs.size() >= ManufacturingLimits.MAX_JOBS) {
            throw new ManufacturingServiceException("JOB_LIMIT_EXCEEDED", "Manufacturing job limit exceeded");
        }
        ManufacturingDefinition definition = catalog.find(definitionKey)
                .orElseThrow(() -> new ManufacturingServiceException("DEFINITION_NOT_FOUND",
                        "Unknown manufacturing definition: " + definitionKey));
        if (definition.validationState() != ManufacturingDefinitionValidationState.VALID) {
            throw new ManufacturingServiceException("INVALID_DEFINITION", "Manufacturing definition is not valid");
        }
        HardwareModel model = resolveModel(definition.targetModel());
        ManufacturingStation station = requireStation(stationId);
        validateStation(station, definition, true);
        String instanceName = resolveInstanceName(definition, model, normalizedRequestedName);
        long createdTick = now();
        ManufacturingJob job = ManufacturingJob.builder()
                .id(jobId)
                .definitionKey(definition.key())
                .modelKey(model.key())
                .stationId(station.id())
                .ownerId(ownerId.orElse(null))
                .requestedName(normalizedRequestedName)
                .instanceName(instanceName)
                .resources(definition.resources())
                .durationTicks(definition.durationTicks())
                .progressTicks(0)
                .status(ManufacturingJobStatus.QUEUED)
                .createdTick(createdTick)
                .resourceState(ManufacturingResourceState.RESERVED)
                .build();
        ManufacturingResourceTransaction resourceTransaction = resourceProvider.resources(ownerId.orElse(null), station.id());
        if (resourceTransaction == null) {
            throw new ManufacturingServiceException("RESOURCE_PROVIDER_FAILED", "Resource provider returned no transaction");
        }
        if (definition.resources().energy().isPresent()
                && !resourceTransaction.supportedEnergyUnits().contains(
                        definition.resources().energy().orElseThrow().unit())) {
            throw new ManufacturingServiceException("UNSUPPORTED_ENERGY_UNIT",
                    "Resource provider does not support the required energy unit");
        }
        ManufacturingResourceReservation reservation = resourceTransaction.reserve(definition.resources());
        if (reservation == null) {
            throw new ManufacturingServiceException("RESOURCE_PROVIDER_FAILED",
                    "Resource provider returned no reservation");
        }
        jobs.put(jobId, job);
        reservations.put(jobId, reservation);
        job = notify(station, job, ManufacturingStation::onJobQueued);
        jobs.put(jobId, job);
        return job;
    }

    public synchronized ManufacturingJob start(UUID jobId) {
        ManufacturingJob job = requireJob(jobId);
        if (job.status() != ManufacturingJobStatus.QUEUED) {
            throw new ManufacturingServiceException("INVALID_JOB_TRANSITION", "Only queued jobs can be started");
        }
        ManufacturingDefinition definition = definition(job.definitionKey());
        ManufacturingStation station = stations.find(job.stationId()).orElse(null);
        if (station == null) {
            return fail(jobId, "STATION_UNAVAILABLE", "Manufacturing station is unavailable");
        }
        try {
            validateStation(station, definition, false);
        } catch (ManufacturingServiceException exception) {
            return fail(jobId, exception.code(), safeThrowableMessage(exception));
        }
        long startedTick = terminalTick(job, now());
        ManufacturingJob running = job.toBuilder()
                .status(ManufacturingJobStatus.RUNNING)
                .startedTick(startedTick)
                .resourceState(ManufacturingResourceState.RESERVED)
                .build();
        jobs.put(jobId, running);
        ManufacturingJob notified = notify(station, running, ManufacturingStation::onJobStarted);
        jobs.put(jobId, notified);
        return notified;
    }

    public synchronized List<ManufacturingJob> startQueued() {
        List<ManufacturingJob> started = new ArrayList<>();
        for (ManufacturingJob job : jobs()) {
            if (job.status() == ManufacturingJobStatus.QUEUED) {
                started.add(start(job.id()));
            }
        }
        return List.copyOf(started);
    }

    public synchronized ManufacturingJob advance(UUID jobId, long ticks) {
        validateTickAdvance(ticks);
        ManufacturingJob job = requireJob(jobId);
        if (job.status() != ManufacturingJobStatus.RUNNING) {
            throw new ManufacturingServiceException("INVALID_JOB_TRANSITION", "Only running jobs can advance");
        }
        long progress = job.progressTicks() + ticks;
        if (progress < job.progressTicks()) {
            throw new ManufacturingServiceException("JOB_PROGRESS_OVERFLOW", "Manufacturing progress overflow");
        }
        progress = Math.min(progress, job.durationTicks());
        ManufacturingJob advanced = job.toBuilder().progressTicks(progress).build();
        jobs.put(jobId, advanced);
        return progress >= job.durationTicks() ? complete(jobId) : advanced;
    }

    public synchronized List<ManufacturingJob> advance(long ticks) {
        validateTickAdvance(ticks);
        List<ManufacturingJob> advanced = new ArrayList<>();
        for (ManufacturingJob job : jobs()) {
            if (job.status() == ManufacturingJobStatus.RUNNING) {
                advanced.add(advance(job.id(), ticks));
            }
        }
        return List.copyOf(advanced);
    }

    public synchronized ManufacturingJob complete(UUID jobId) {
        ManufacturingJob job = requireJob(jobId);
        if (job.status() == ManufacturingJobStatus.COMPLETED) {
            return job;
        }
        if (job.status() != ManufacturingJobStatus.RUNNING) {
            throw new ManufacturingServiceException("INVALID_JOB_TRANSITION", "Only running jobs can complete");
        }
        if (job.progressTicks() < job.durationTicks()) {
            throw new ManufacturingServiceException("JOB_INCOMPLETE", "Manufacturing job has not finished");
        }
        ManufacturingDefinition definition = definition(job.definitionKey());
        HardwareModel model;
        try {
            model = resolveModel(definition.targetModel());
        } catch (ManufacturingServiceException exception) {
            return fail(jobId, exception.code(), safeThrowableMessage(exception));
        }
        ManufacturingStation station = stations.find(job.stationId()).orElse(null);
        if (station == null) {
            return fail(jobId, "STATION_UNAVAILABLE", "Manufacturing station is unavailable");
        }
        ManufacturingResourceReservation reservation = reservations.get(jobId);
        if (reservation == null) {
            return fail(jobId, "RESERVATION_MISSING", "Manufacturing resource reservation is missing");
        }
        long completedTick = terminalTick(job, now());
        HardwareComponentInstance output;
        try {
            output = createOutput(job, model);
            if (!reservation.commit()) {
                throw new ManufacturingServiceException("RESERVATION_COMMIT_FAILED",
                        "Manufacturing resources could not be committed");
            }
        } catch (RuntimeException exception) {
            return fail(jobId, codeOf(exception), safeThrowableMessage(exception));
        }
        ManufacturingJob completed = job.toBuilder()
                .status(ManufacturingJobStatus.COMPLETED)
                .progressTicks(job.durationTicks())
                .completedTick(completedTick)
                .output(output)
                .outputClaimed(false)
                .resourceState(ManufacturingResourceState.COMMITTED)
                .build();
        reservations.remove(jobId);
        jobs.put(jobId, completed);
        ManufacturingJob notified = notify(station, completed, ManufacturingStation::onJobCompleted);
        jobs.put(jobId, notified);
        return notified;
    }

    public synchronized HardwareComponentInstance claimOutput(UUID jobId) {
        ManufacturingJob job = requireJob(jobId);
        if (job.status() != ManufacturingJobStatus.COMPLETED || job.output().isEmpty()) {
            throw new ManufacturingServiceException("OUTPUT_NOT_READY", "Manufacturing output is not available");
        }
        if (!job.outputClaimed()) {
            ManufacturingJob claimed = job.toBuilder().outputClaimed(true).build();
            jobs.put(jobId, claimed);
        }
        return job.output().orElseThrow();
    }

    public synchronized ManufacturingJob cancel(UUID jobId) {
        ManufacturingJob job = requireJob(jobId);
        if (job.status() == ManufacturingJobStatus.CANCELLED) {
            return job;
        }
        if (job.isTerminal()) {
            throw new ManufacturingServiceException("INVALID_JOB_TRANSITION", "Terminal job cannot be cancelled");
        }
        return terminateInactive(job, ManufacturingJobStatus.CANCELLED, "JOB_CANCELLED", "Manufacturing job was cancelled");
    }

    public synchronized ManufacturingJob fail(UUID jobId, String code, String message) {
        new HardwareDiagnostic(Objects.requireNonNull(code, "code"), Objects.requireNonNull(message, "message"));
        ManufacturingJob job = requireJob(jobId);
        if (job.status() == ManufacturingJobStatus.FAILED) {
            return job;
        }
        if (job.isTerminal()) {
            throw new ManufacturingServiceException("INVALID_JOB_TRANSITION", "Terminal job cannot be failed");
        }
        return terminateInactive(job, ManufacturingJobStatus.FAILED, code, message);
    }

    public synchronized Optional<ManufacturingJob> find(UUID jobId) {
        return Optional.ofNullable(jobs.get(Objects.requireNonNull(jobId, "jobId")));
    }

    public synchronized ManufacturingJob requireJob(UUID jobId) {
        ManufacturingJob job = jobs.get(Objects.requireNonNull(jobId, "jobId"));
        if (job == null) {
            throw new ManufacturingServiceException("JOB_NOT_FOUND", "Unknown manufacturing job: " + jobId);
        }
        return job;
    }

    public synchronized List<ManufacturingJob> jobs() {
        return jobs.values().stream().sorted(JOB_ORDER).toList();
    }

    public synchronized int size() {
        return jobs.size();
    }

    public ManufacturingCatalog catalog() {
        return catalog;
    }

    public ManufacturingStationRegistry stations() {
        return stations;
    }

    public synchronized ManufacturingResourceLedgerSnapshot resourceSnapshot() {
        return resourceLedger().snapshot();
    }

    public synchronized void restoreResources(ManufacturingResourceLedgerSnapshot snapshot) {
        resourceLedger().restore(Objects.requireNonNull(snapshot, "snapshot"));
    }

    public synchronized void restore(List<ManufacturingJob> restoredJobs) {
        Objects.requireNonNull(restoredJobs, "restoredJobs");
        if (restoredJobs.size() > ManufacturingLimits.MAX_JOBS) {
            throw new ManufacturingServiceException("JOB_LIMIT_EXCEEDED", "Too many persisted manufacturing jobs");
        }
        TreeMap<UUID, ManufacturingJob> restored = new TreeMap<>();
        for (ManufacturingJob job : restoredJobs) {
            Objects.requireNonNull(job, "job");
            if (restored.putIfAbsent(job.id(), job) != null) {
                throw new ManufacturingServiceException("DUPLICATE_JOB", "Duplicate persisted manufacturing job");
            }
        }
        HashSet<UUID> outputIds = new HashSet<>();
        for (ManufacturingJob job : restored.values()) {
            if (job.output().isPresent() && !outputIds.add(job.output().orElseThrow().id())) {
                throw new ManufacturingServiceException("DUPLICATE_OUTPUT_INSTANCE",
                        "Persisted jobs contain the same output instance ID");
            }
        }
        TreeMap<UUID, ManufacturingJob> recovered = new TreeMap<>();
        for (ManufacturingJob job : restored.values()) {
            if (job.status() == ManufacturingJobStatus.QUEUED || job.status() == ManufacturingJobStatus.RUNNING) {
                recovered.put(job.id(), interrupt(job));
            } else {
                recovered.put(job.id(), job);
            }
        }
        jobs.clear();
        reservations.clear();
        jobs.putAll(recovered);
    }

    public synchronized ManufacturingJob reconcileInterrupted(UUID jobId) {
        ManufacturingJob job = requireJob(jobId);
        ManufacturingResourceTransaction transaction = resourceProvider.resources(job.ownerId().orElse(null),
                job.stationId());
        return reconcileInterrupted(jobId, transaction);
    }

    public synchronized ManufacturingJob reconcileInterrupted(UUID jobId,
                                                               ManufacturingResourceTransaction transaction) {
        ManufacturingJob job = requireJob(jobId);
        if (job.status() != ManufacturingJobStatus.FAILED || !job.recoveryRequired()) {
            throw new ManufacturingServiceException("INVALID_RECOVERY_STATE",
                    "Job does not require interrupted-resource reconciliation");
        }
        Objects.requireNonNull(transaction, "transaction");
        transaction.refund(job.resources());
        List<HardwareDiagnostic> diagnostics = appendDiagnostic(job.diagnostics(), new HardwareDiagnostic(
                "INTERRUPTED_JOB_RECONCILED", "Interrupted job resources were explicitly refunded by the host"));
        ManufacturingJob reconciled = job.toBuilder()
                .resourceState(ManufacturingResourceState.RELEASED)
                .diagnostics(diagnostics)
                .build();
        jobs.put(jobId, reconciled);
        return reconciled;
    }

    private ManufacturingJob interrupt(ManufacturingJob job) {
        List<HardwareDiagnostic> diagnostics = appendDiagnostic(job.diagnostics(), new HardwareDiagnostic(
                "INTERRUPTED_JOB_RECOVERY_REQUIRED",
                "Active job was interrupted by a reload and requires explicit resource reconciliation"));
        return job.toBuilder()
                .status(ManufacturingJobStatus.FAILED)
                .completedTick(terminalTick(job, now()))
                .output(null)
                .outputClaimed(false)
                .resourceState(ManufacturingResourceState.RECOVERY_REQUIRED)
                .diagnostics(diagnostics)
                .build();
    }

    private ManufacturingJob terminateInactive(ManufacturingJob job, ManufacturingJobStatus terminalStatus,
                                                String code, String message) {
        long terminatedTick = terminalTick(job, now());
        ManufacturingResourceReservation reservation = reservations.remove(job.id());
        boolean released = false;
        List<HardwareDiagnostic> diagnostics = new ArrayList<>(job.diagnostics());
        if (reservation == null) {
            diagnostics = appendDiagnostic(diagnostics, new HardwareDiagnostic("RESERVATION_MISSING",
                    "No live resource reservation was available for terminal job cleanup"));
        } else {
            try {
                released = reservation.rollback();
            } catch (RuntimeException exception) {
                diagnostics = appendDiagnostic(diagnostics, new HardwareDiagnostic("RESOURCE_ROLLBACK_FAILED",
                        safeThrowableMessage(exception)));
            }
            if (!released) {
                diagnostics = appendDiagnostic(diagnostics, new HardwareDiagnostic("RESOURCE_RECONCILIATION_REQUIRED",
                        "Resource reservation could not be released automatically"));
            }
        }
        diagnostics = appendDiagnostic(diagnostics, new HardwareDiagnostic(code, message));
        ManufacturingJob terminated = job.toBuilder()
                .status(terminalStatus)
                .completedTick(terminatedTick)
                .output(null)
                .outputClaimed(false)
                .resourceState(released ? ManufacturingResourceState.RELEASED
                        : ManufacturingResourceState.RECOVERY_REQUIRED)
                .diagnostics(diagnostics)
                .build();
        ManufacturingJob notified = terminated;
        ManufacturingStation station = stations.find(job.stationId()).orElse(null);
        if (station != null) {
            notified = notify(station, terminated, terminalStatus == ManufacturingJobStatus.CANCELLED
                    ? ManufacturingStation::onJobCancelled : ManufacturingStation::onJobFailed);
        }
        jobs.put(job.id(), notified);
        return notified;
    }

    private HardwareComponentInstance createOutput(ManufacturingJob job, HardwareModel model) {
        UUID outputId = Objects.requireNonNull(instanceIdSource.get(), "instanceIdSource returned null");
        for (ManufacturingJob existing : jobs.values()) {
            if (existing.output().isPresent() && existing.output().orElseThrow().id().equals(outputId)) {
                throw new ManufacturingServiceException("DUPLICATE_INSTANCE_ID",
                        "Manufacturing output instance ID is not unique");
            }
        }
        String batchId = batchId(job.definitionKey(), job.id());
        HardwareManufacturingMetadata metadata = new HardwareManufacturingMetadata(model.manufacturer(), batchId,
                job.ownerId());
        return new HardwareComponentInstance(outputId, model.key(), Optional.of(model),
                HardwareModelReferenceStatus.RESOLVED, Optional.of(job.instanceName()), job.ownerId(), metadata,
                new HardwareComponentInstanceState(model.physical().conditionLimit()));
    }

    private String batchId(ManufacturingDefinitionKey definitionKey, UUID jobId) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(definitionKey.definitionId().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) ':');
            digest.update(Integer.toString(definitionKey.revision()).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) ':');
            digest.update(jobId.toString().getBytes(StandardCharsets.UTF_8));
            return "mfg-" + HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private ManufacturingStation requireStation(String stationId) {
        Objects.requireNonNull(stationId, "stationId");
        return stations.find(stationId).orElseThrow(() -> new ManufacturingServiceException("STATION_NOT_FOUND",
                "Unknown manufacturing station: " + stationId));
    }

    private void validateStation(ManufacturingStation station, ManufacturingDefinition definition,
                                 boolean checkCapacity) {
        try {
            ManufacturingStations.validate(station);
        } catch (RuntimeException exception) {
            throw new ManufacturingServiceException("INVALID_STATION", messageOf(exception));
        }
        if (!station.capabilities().contains(definition.requiredCapability())) {
            throw new ManufacturingServiceException("UNSUPPORTED_CAPABILITY",
                    "Station does not support capability: " + definition.requiredCapability().id());
        }
        if (station.technologyLevel() < definition.technologyLevel()) {
            throw new ManufacturingServiceException("INSUFFICIENT_TECHNOLOGY",
                    "Station technology level is below the definition requirement");
        }
        if (definition.resources().energy().isPresent()
                && !station.supportedEnergyUnits().contains(definition.resources().energy().orElseThrow().unit())) {
            throw new ManufacturingServiceException("UNSUPPORTED_ENERGY_UNIT",
                    "Station does not support the required energy unit");
        }
        if (checkCapacity && activeCount(station.id()) >= station.maxConcurrentJobs()) {
            throw new ManufacturingServiceException("STATION_CAPACITY_REACHED",
                    "Manufacturing station has no available job capacity");
        }
    }

    private int activeCount(String stationId) {
        int count = 0;
        for (ManufacturingJob job : jobs.values()) {
            if (job.stationId().equals(stationId)
                    && (job.status() == ManufacturingJobStatus.QUEUED || job.status() == ManufacturingJobStatus.RUNNING)) {
                count++;
            }
        }
        return count;
    }

    private HardwareModel resolveModel(dev.powerup.hardware.HardwareModelKey key) {
        HardwareModelResolution resolution = catalog.modelRegistry().resolve(key);
        if (resolution.status() != HardwareModelReferenceStatus.RESOLVED || resolution.model().isEmpty()) {
            String code = switch (resolution.status()) {
                case OBSOLETE_REVISION -> "OBSOLETE_MODEL";
                case UNSUPPORTED_REVISION -> "UNSUPPORTED_MODEL_REVISION";
                default -> "UNKNOWN_MODEL";
            };
            throw new ManufacturingServiceException(code, resolution.diagnostic());
        }
        return resolution.model().orElseThrow();
    }

    private ManufacturingDefinition definition(ManufacturingDefinitionKey key) {
        return catalog.find(key).orElseThrow(() -> new ManufacturingServiceException("DEFINITION_NOT_FOUND",
                "Unknown manufacturing definition: " + key));
    }

    private String resolveInstanceName(ManufacturingDefinition definition, HardwareModel model, String requestedName) {
        try {
            return switch (definition.outputMetadataPolicy()) {
                case DEFAULT_NAME -> {
                    if (requestedName != null) {
                        throw new ManufacturingServiceException("CUSTOM_NAME_NOT_ALLOWED",
                                "Definition requires the default instance name");
                    }
                    yield ManufacturingNaming.defaultName(model);
                }
                case OPTIONAL_CUSTOM_NAME -> requestedName != null ? requestedName : ManufacturingNaming.defaultName(model);
                case REQUIRED_CUSTOM_NAME -> {
                    if (requestedName == null) {
                        throw new ManufacturingServiceException("CUSTOM_NAME_REQUIRED",
                                "Definition requires a custom instance name");
                    }
                    yield requestedName;
                }
            };
        } catch (IllegalArgumentException exception) {
            throw new ManufacturingServiceException("INVALID_CUSTOM_NAME", messageOf(exception));
        }
    }

    private String normalizeRequestedName(Optional<String> requestedName) {
        if (requestedName.isEmpty()) {
            return null;
        }
        try {
            return ManufacturingNaming.normalize(requestedName.orElseThrow());
        } catch (IllegalArgumentException exception) {
            throw new ManufacturingServiceException("INVALID_CUSTOM_NAME", messageOf(exception));
        }
    }

    private ManufacturingJob notify(ManufacturingStation station, ManufacturingJob job, StationCallback callback) {
        try {
            callback.accept(station, job);
            return job;
        } catch (RuntimeException exception) {
            return job.toBuilder().diagnostics(appendDiagnostic(job.diagnostics(), new HardwareDiagnostic(
                    "STATION_CALLBACK_FAILED", safeThrowableMessage(exception)))).build();
        }
    }

    private List<HardwareDiagnostic> appendDiagnostic(List<HardwareDiagnostic> diagnostics,
                                                       HardwareDiagnostic diagnostic) {
        if (diagnostics.size() >= ManufacturingLimits.MAX_DIAGNOSTICS) {
            return diagnostics;
        }
        List<HardwareDiagnostic> updated = new ArrayList<>(diagnostics);
        updated.add(diagnostic);
        return List.copyOf(updated);
    }

    private ManufacturingResourceLedger resourceLedger() {
        ManufacturingResourceLedger result = null;
        for (ManufacturingStation station : stations.stations()) {
            if (station.resources() instanceof ManufacturingResourceLedger ledger) {
                if (result != null && result != ledger) {
                    throw new ManufacturingServiceException("AMBIGUOUS_RESOURCE_LEDGER",
                            "Resource persistence requires exactly one shared ledger");
                }
                result = ledger;
            }
        }
        if (result == null) {
            throw new ManufacturingServiceException("UNSUPPORTED_RESOURCE_PERSISTENCE",
                    "No persistent manufacturing resource ledger is registered");
        }
        return result;
    }

    private long now() {
        long value = tickSource.getAsLong();
        if (value < 0 || value > ManufacturingLimits.MAX_TICK_VALUE) {
            throw new ManufacturingServiceException("INVALID_TICK", "Tick source returned an invalid value");
        }
        return value;
    }

    private long terminalTick(ManufacturingJob job, long candidate) {
        long tick = candidate;
        if (job.startedTick().isPresent()) {
            tick = Math.max(tick, job.startedTick().orElseThrow());
        }
        return Math.max(tick, job.createdTick());
    }

    private static void validateTickAdvance(long ticks) {
        if (ticks < 0 || ticks > ManufacturingLimits.MAX_TICK_ADVANCE) {
            throw new ManufacturingServiceException("INVALID_TICK_ADVANCE", "Invalid manufacturing tick advance");
        }
    }

    private static String codeOf(Throwable throwable) {
        if (throwable instanceof ManufacturingServiceException serviceException
                && !serviceException.code().isEmpty() && serviceException.code().length() <= 64
                && serviceException.code().chars().allMatch(character ->
                character == '_' || character >= 'A' && character <= 'Z' || character >= '0' && character <= '9')) {
            return serviceException.code();
        }
        return "MANUFACTURING_FAILED";
    }

    private static String messageOf(Throwable throwable) {
        return throwable.getMessage() == null ? throwable.getClass().getSimpleName() : throwable.getMessage();
    }

    private static String safeThrowableMessage(Throwable throwable) {
        return throwable.getClass().getSimpleName();
    }

    @FunctionalInterface
    private interface StationCallback {
        void accept(ManufacturingStation station, ManufacturingJob job);
    }
}
