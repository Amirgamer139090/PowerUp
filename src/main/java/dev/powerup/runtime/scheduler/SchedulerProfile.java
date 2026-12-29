package dev.powerup.runtime.scheduler;

public record SchedulerProfile(int maxTasks, int maxReadyTasks, int maxWaitingTasks, int maxTaskRecords,
                               int instructionsPerQuantum, long maxInstructionsPerCycle,
                               long maxSchedulerWorkPerCycle, long maxSchedulerMemoryBytes,
                               long maxLogicalTime) {
    public SchedulerProfile {
        if (maxTasks <= 0 || maxReadyTasks <= 0 || maxWaitingTasks <= 0 || maxTaskRecords < maxTasks
                || instructionsPerQuantum <= 0 || maxInstructionsPerCycle <= 0 || maxSchedulerWorkPerCycle <= 0
                || maxSchedulerMemoryBytes < 0 || maxLogicalTime <= 0) {
            throw new IllegalArgumentException("Invalid scheduler limits");
        }
    }

    public static SchedulerProfile defaults() {
        return new SchedulerProfile(64, 64, 64, 1024, 100, 10_000, 100_000,
                1_048_576, Long.MAX_VALUE - 1);
    }
}
