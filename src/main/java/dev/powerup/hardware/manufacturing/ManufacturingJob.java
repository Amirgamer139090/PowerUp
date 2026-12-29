package dev.powerup.hardware.manufacturing;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareDiagnostic;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

public final class ManufacturingJob {
    private final UUID id;
    private final ManufacturingDefinitionKey definitionKey;
    private final HardwareModelKey modelKey;
    private final String stationId;
    private final UUID ownerId;
    private final String requestedName;
    private final String instanceName;
    private final ManufacturingResourceRequest resources;
    private final long durationTicks;
    private final long progressTicks;
    private final ManufacturingJobStatus status;
    private final long createdTick;
    private final Long startedTick;
    private final Long completedTick;
    private final HardwareComponentInstance output;
    private final boolean outputClaimed;
    private final ManufacturingResourceState resourceState;
    private final List<HardwareDiagnostic> diagnostics;

    private ManufacturingJob(Builder builder) {
        this.id = Objects.requireNonNull(builder.id, "id");
        this.definitionKey = Objects.requireNonNull(builder.definitionKey, "definitionKey");
        this.modelKey = Objects.requireNonNull(builder.modelKey, "modelKey");
        this.stationId = ManufacturingSupport.identifier("stationId", builder.stationId);
        this.ownerId = builder.ownerId;
        this.requestedName = builder.requestedName == null ? null : ManufacturingNaming.validate(builder.requestedName);
        this.instanceName = ManufacturingNaming.validate(builder.instanceName);
        this.resources = Objects.requireNonNull(builder.resources, "resources");
        if (builder.durationTicks < 1 || builder.durationTicks > ManufacturingLimits.MAX_DURATION_TICKS) {
            throw new IllegalArgumentException("Invalid manufacturing duration");
        }
        this.durationTicks = builder.durationTicks;
        if (builder.progressTicks < 0 || builder.progressTicks > durationTicks) {
            throw new IllegalArgumentException("Invalid manufacturing progress");
        }
        this.progressTicks = builder.progressTicks;
        this.status = Objects.requireNonNull(builder.status, "status");
        if (builder.createdTick < 0 || builder.createdTick > ManufacturingLimits.MAX_TICK_VALUE) {
            throw new IllegalArgumentException("Invalid creation tick");
        }
        this.createdTick = builder.createdTick;
        this.startedTick = builder.startedTick;
        this.completedTick = builder.completedTick;
        validateTicks();
        this.output = builder.output;
        this.outputClaimed = builder.outputClaimed;
        this.resourceState = Objects.requireNonNull(builder.resourceState, "resourceState");
        if (status == ManufacturingJobStatus.COMPLETED && resourceState != ManufacturingResourceState.COMMITTED
                || (status == ManufacturingJobStatus.QUEUED || status == ManufacturingJobStatus.RUNNING)
                && resourceState != ManufacturingResourceState.RESERVED
                || (status == ManufacturingJobStatus.FAILED || status == ManufacturingJobStatus.CANCELLED)
                && resourceState != ManufacturingResourceState.RELEASED
                && resourceState != ManufacturingResourceState.RECOVERY_REQUIRED) {
            throw new IllegalArgumentException("Job status and resource state are inconsistent");
        }
        if (outputClaimed && output == null) {
            throw new IllegalArgumentException("Claimed output requires an output instance");
        }
        if (status != ManufacturingJobStatus.COMPLETED && outputClaimed) {
            throw new IllegalArgumentException("Only completed jobs can have claimed output");
        }
        if (output != null) {
            if (status != ManufacturingJobStatus.COMPLETED) {
                throw new IllegalArgumentException("Only completed jobs can have output");
            }
            if (!output.modelKey().equals(modelKey)) {
                throw new IllegalArgumentException("Output model does not match the job model");
            }
            if (output.customName().isEmpty() || !output.customName().orElseThrow().equals(instanceName)) {
                throw new IllegalArgumentException("Output name does not match the job name");
            }
            if (!Objects.equals(output.owner().orElse(null), ownerId)
                    || !Objects.equals(output.manufacturing().manufacturedBy().orElse(null), ownerId)) {
                throw new IllegalArgumentException("Output ownership does not match the job owner");
            }
        }
        if (status == ManufacturingJobStatus.COMPLETED && output == null) {
            throw new IllegalArgumentException("Completed jobs require an output instance");
        }
        if (status == ManufacturingJobStatus.QUEUED && (startedTick != null || completedTick != null || progressTicks != 0)) {
            throw new IllegalArgumentException("Queued jobs cannot have started progress");
        }
        if (status == ManufacturingJobStatus.RUNNING && (startedTick == null || completedTick != null)) {
            throw new IllegalArgumentException("Running jobs require a start tick and no completion tick");
        }
        if (status == ManufacturingJobStatus.COMPLETED && (startedTick == null || completedTick == null || progressTicks != durationTicks)) {
            throw new IllegalArgumentException("Completed jobs require start, completion, and full progress");
        }
        this.diagnostics = List.copyOf(builder.diagnostics);
        if (diagnostics.size() > ManufacturingLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many manufacturing diagnostics");
        }
    }

    private void validateTicks() {
        if (startedTick != null && (startedTick < createdTick || startedTick > ManufacturingLimits.MAX_TICK_VALUE)) {
            throw new IllegalArgumentException("Invalid start tick");
        }
        if (completedTick != null && (completedTick < createdTick || completedTick > ManufacturingLimits.MAX_TICK_VALUE)) {
            throw new IllegalArgumentException("Invalid completion tick");
        }
        if (startedTick != null && completedTick != null && completedTick < startedTick) {
            throw new IllegalArgumentException("Completion cannot precede start");
        }
    }

    public UUID id() {
        return id;
    }

    public ManufacturingDefinitionKey definitionKey() {
        return definitionKey;
    }

    public HardwareModelKey modelKey() {
        return modelKey;
    }

    public String stationId() {
        return stationId;
    }

    public Optional<UUID> ownerId() {
        return Optional.ofNullable(ownerId);
    }

    public Optional<String> requestedName() {
        return Optional.ofNullable(requestedName);
    }

    public String instanceName() {
        return instanceName;
    }

    public ManufacturingResourceRequest resources() {
        return resources;
    }

    public long durationTicks() {
        return durationTicks;
    }

    public long progressTicks() {
        return progressTicks;
    }

    public ManufacturingJobStatus status() {
        return status;
    }

    public long createdTick() {
        return createdTick;
    }

    public OptionalLong startedTick() {
        return startedTick == null ? OptionalLong.empty() : OptionalLong.of(startedTick);
    }

    public OptionalLong completedTick() {
        return completedTick == null ? OptionalLong.empty() : OptionalLong.of(completedTick);
    }

    public Optional<HardwareComponentInstance> output() {
        return Optional.ofNullable(output);
    }

    public boolean outputClaimed() {
        return outputClaimed;
    }

    public ManufacturingResourceState resourceState() {
        return resourceState;
    }

    public List<HardwareDiagnostic> diagnostics() {
        return diagnostics;
    }

    public boolean recoveryRequired() {
        return resourceState == ManufacturingResourceState.RECOVERY_REQUIRED;
    }

    public boolean isTerminal() {
        return status == ManufacturingJobStatus.COMPLETED
                || status == ManufacturingJobStatus.FAILED
                || status == ManufacturingJobStatus.CANCELLED;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ManufacturingJob that && id.equals(that.id)
                && definitionKey.equals(that.definitionKey) && modelKey.equals(that.modelKey)
                && stationId.equals(that.stationId) && Objects.equals(ownerId, that.ownerId)
                && Objects.equals(requestedName, that.requestedName) && instanceName.equals(that.instanceName)
                && resources.equals(that.resources) && durationTicks == that.durationTicks
                && progressTicks == that.progressTicks && status == that.status && createdTick == that.createdTick
                && Objects.equals(startedTick, that.startedTick) && Objects.equals(completedTick, that.completedTick)
                && Objects.equals(output, that.output) && outputClaimed == that.outputClaimed
                && resourceState == that.resourceState && diagnostics.equals(that.diagnostics);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, definitionKey, modelKey, stationId, ownerId, requestedName, instanceName, resources,
                durationTicks, progressTicks, status, createdTick, startedTick, completedTick, output, outputClaimed,
                resourceState, diagnostics);
    }

    public Builder toBuilder() {
        return builder()
                .id(id)
                .definitionKey(definitionKey)
                .modelKey(modelKey)
                .stationId(stationId)
                .ownerId(ownerId)
                .requestedName(requestedName)
                .instanceName(instanceName)
                .resources(resources)
                .durationTicks(durationTicks)
                .progressTicks(progressTicks)
                .status(status)
                .createdTick(createdTick)
                .startedTick(startedTick)
                .completedTick(completedTick)
                .output(output)
                .outputClaimed(outputClaimed)
                .resourceState(resourceState)
                .diagnostics(diagnostics);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private UUID id;
        private ManufacturingDefinitionKey definitionKey;
        private HardwareModelKey modelKey;
        private String stationId;
        private UUID ownerId;
        private String requestedName;
        private String instanceName;
        private ManufacturingResourceRequest resources;
        private long durationTicks;
        private long progressTicks;
        private ManufacturingJobStatus status = ManufacturingJobStatus.QUEUED;
        private long createdTick;
        private Long startedTick;
        private Long completedTick;
        private HardwareComponentInstance output;
        private boolean outputClaimed;
        private ManufacturingResourceState resourceState = ManufacturingResourceState.RESERVED;
        private final List<HardwareDiagnostic> diagnostics = new ArrayList<>();

        public Builder id(UUID value) {
            this.id = value;
            return this;
        }

        public Builder definitionKey(ManufacturingDefinitionKey value) {
            this.definitionKey = value;
            return this;
        }

        public Builder modelKey(HardwareModelKey value) {
            this.modelKey = value;
            return this;
        }

        public Builder stationId(String value) {
            this.stationId = value;
            return this;
        }

        public Builder ownerId(UUID value) {
            this.ownerId = value;
            return this;
        }

        public Builder requestedName(String value) {
            this.requestedName = value;
            return this;
        }

        public Builder instanceName(String value) {
            this.instanceName = value;
            return this;
        }

        public Builder resources(ManufacturingResourceRequest value) {
            this.resources = value;
            return this;
        }

        public Builder durationTicks(long value) {
            this.durationTicks = value;
            return this;
        }

        public Builder progressTicks(long value) {
            this.progressTicks = value;
            return this;
        }

        public Builder status(ManufacturingJobStatus value) {
            this.status = value;
            return this;
        }

        public Builder createdTick(long value) {
            this.createdTick = value;
            return this;
        }

        public Builder startedTick(Long value) {
            this.startedTick = value;
            return this;
        }

        public Builder completedTick(Long value) {
            this.completedTick = value;
            return this;
        }

        public Builder output(HardwareComponentInstance value) {
            this.output = value;
            return this;
        }

        public Builder outputClaimed(boolean value) {
            this.outputClaimed = value;
            return this;
        }

        public Builder resourceState(ManufacturingResourceState value) {
            this.resourceState = value;
            return this;
        }

        public Builder diagnostics(List<HardwareDiagnostic> value) {
            this.diagnostics.clear();
            if (value != null) {
                this.diagnostics.addAll(value);
            }
            return this;
        }

        public ManufacturingJob build() {
            return new ManufacturingJob(this);
        }
    }
}
