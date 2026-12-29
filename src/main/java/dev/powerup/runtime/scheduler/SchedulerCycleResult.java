package dev.powerup.runtime.scheduler;

public record SchedulerCycleResult(long logicalTime, long instructionsExecuted, long schedulerWork,
                                   boolean instructionBudgetExhausted, boolean workBudgetExhausted) {
}
