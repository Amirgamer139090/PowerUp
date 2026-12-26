package dev.powerup.standalone;

import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pkg.PackageLimits;
import dev.powerup.runtime.scheduler.SchedulerProfile;
import dev.powerup.runtime.storage.StorageProfile;
import dev.powerup.runtime.vm.VmExecutionProfile;
import java.time.Duration;
import java.util.Objects;

public record RuntimeLimits(long maxSourceBytes, long maxPbcBytes, long maxInstructions, long maxMemoryBytes,
                            long maxExecutionMillis, long maxOutputBytes, long maxStorageBytes, int maxTasks,
                            int maxSuspendedTasks, int maxRunnableTasks, int maxOpenFileHandles, int maxModules, int maxSessions,
                            int maxPackageDependencyDepth, int maxPackages, int maxCallDepth, int maxOperandStack,
                            int maxCollectionElements, int maxCallArguments, int instructionsPerSlice) {
    public RuntimeLimits {
        if (maxSourceBytes <= 0 || maxPbcBytes <= 0 || maxInstructions <= 0 || maxMemoryBytes <= 0
                || maxExecutionMillis <= 0 || maxOutputBytes <= 0 || maxStorageBytes <= 0 || maxTasks <= 0
                || maxSuspendedTasks <= 0 || maxRunnableTasks <= 0 || maxOpenFileHandles <= 0 || maxModules <= 0
                || maxSessions <= 0 || maxPackageDependencyDepth <= 0 || maxPackages <= 0 || maxCallDepth <= 0 || maxOperandStack <= 0
                || maxCollectionElements <= 0 || maxCallArguments <= 0 || instructionsPerSlice <= 0) {
            throw new IllegalArgumentException("Runtime limits must be positive");
        }
    }

    public static RuntimeLimits defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public VmExecutionProfile toVmExecutionProfile() {
        return new VmExecutionProfile(PbcVerificationProfile.defaults(), maxInstructions, maxCallDepth,
                maxOperandStack, maxMemoryBytes, maxCollectionElements, maxCallArguments, maxTasks,
                maxSuspendedTasks, maxRunnableTasks, maxRunnableTasks, maxInstructions, instructionsPerSlice);
    }

    public SchedulerProfile toSchedulerProfile() {
        long taskRecords = Math.min(1_000_000, Math.max(1024, (long) maxTasks * 16));
        long workPerCycle = maxInstructions == Long.MAX_VALUE ? Long.MAX_VALUE : maxInstructions + 1;
        return new SchedulerProfile(maxTasks, maxRunnableTasks, maxSuspendedTasks, (int) taskRecords,
                instructionsPerSlice, maxInstructions, workPerCycle, maxMemoryBytes, Long.MAX_VALUE - 1);
    }

    public StorageProfile toStorageProfile() {
        long recordBytes = Math.min(maxStorageBytes, Math.max(maxSourceBytes, maxPbcBytes));
        int records = (int) Math.min(4096, Math.max(256, (long) maxPackages * 16));
        return new StorageProfile(recordBytes, recordBytes, 4096, maxStorageBytes, maxStorageBytes,
                maxStorageBytes, 256, records);
    }

    public PackageLimits toPackageLimits() {
        PackageLimits base = PackageLimits.defaults();
        return new PackageLimits(Math.min(base.maxArchiveBytes(), maxPbcBytes),
                Math.min(base.maxFileBytes(), maxSourceBytes), base.maxManifestBytes(), base.maxFiles(),
                base.maxDependencies(), maxPackageDependencyDepth, base.maxResolverWork(), base.maxCandidates(),
                base.maxLockfileBytes(), base.maxStagingBytes(), maxStorageBytes, maxPackages, base.maxExports(),
                base.maxTextBytes());
    }

    public static final class Builder {
        private long maxSourceBytes = 1_000_000;
        private long maxPbcBytes = 1_000_000;
        private long maxInstructions = 100_000;
        private long maxMemoryBytes = 4_194_304;
        private long maxExecutionMillis = 30_000;
        private long maxOutputBytes = 1_048_576;
        private long maxStorageBytes = 16_777_216;
        private int maxTasks = 64;
        private int maxSuspendedTasks = 64;
        private int maxRunnableTasks = 65;
        private int maxOpenFileHandles = 16;
        private int maxModules = 128;
        private int maxSessions = 64;
        private int maxPackageDependencyDepth = 16;
        private int maxPackages = 128;
        private int maxCallDepth = 64;
        private int maxOperandStack = 256;
        private int maxCollectionElements = 1_000_000;
        private int maxCallArguments = 64;
        private int instructionsPerSlice = 100;

        public Builder maxSourceBytes(long value) {
            maxSourceBytes = value;
            return this;
        }

        public Builder maxPbcBytes(long value) {
            maxPbcBytes = value;
            return this;
        }

        public Builder maxInstructions(long value) {
            maxInstructions = value;
            return this;
        }

        public Builder maxMemoryBytes(long value) {
            maxMemoryBytes = value;
            return this;
        }

        public Builder maxExecutionMillis(long value) {
            maxExecutionMillis = value;
            return this;
        }

        public Builder maxExecutionDuration(Duration value) {
            Objects.requireNonNull(value, "value");
            if (value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException("Execution duration must be positive");
            }
            long millis = value.toMillis();
            maxExecutionMillis = value.getNano() % 1_000_000 == 0 ? millis : Math.addExact(millis, 1);
            return this;
        }

        public Builder maxOutputBytes(long value) {
            maxOutputBytes = value;
            return this;
        }

        public Builder maxStorageBytes(long value) {
            maxStorageBytes = value;
            return this;
        }

        public Builder maxTasks(int value) {
            maxTasks = value;
            return this;
        }

        public Builder maxSuspendedTasks(int value) {
            maxSuspendedTasks = value;
            return this;
        }

        public Builder maxRunnableTasks(int value) {
            maxRunnableTasks = value;
            return this;
        }

        public Builder maxOpenFileHandles(int value) {
            maxOpenFileHandles = value;
            return this;
        }

        public Builder maxModules(int value) {
            maxModules = value;
            return this;
        }

        public Builder maxSessions(int value) {
            maxSessions = value;
            return this;
        }

        public Builder maxPackageDependencyDepth(int value) {
            maxPackageDependencyDepth = value;
            return this;
        }

        public Builder maxPackages(int value) {
            maxPackages = value;
            return this;
        }

        public Builder maxCallDepth(int value) {
            maxCallDepth = value;
            return this;
        }

        public Builder maxOperandStack(int value) {
            maxOperandStack = value;
            return this;
        }

        public Builder maxCollectionElements(int value) {
            maxCollectionElements = value;
            return this;
        }

        public Builder maxCallArguments(int value) {
            maxCallArguments = value;
            return this;
        }

        public Builder instructionsPerSlice(int value) {
            instructionsPerSlice = value;
            return this;
        }

        public RuntimeLimits build() {
            return new RuntimeLimits(maxSourceBytes, maxPbcBytes, maxInstructions, maxMemoryBytes,
                    maxExecutionMillis, maxOutputBytes, maxStorageBytes, maxTasks, maxSuspendedTasks,
                    maxRunnableTasks, maxOpenFileHandles, maxModules, maxSessions, maxPackageDependencyDepth, maxPackages,
                    maxCallDepth, maxOperandStack, maxCollectionElements, maxCallArguments, instructionsPerSlice);
        }
    }
}
