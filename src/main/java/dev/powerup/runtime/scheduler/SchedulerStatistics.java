package dev.powerup.runtime.scheduler;

public record SchedulerStatistics(long logicalTime, long cycleCount, int registeredTasks, int activeTasks,
                                  int readyTasks, int waitingTasks, long totalInstructions,
                                  long totalSchedulerWork, long schedulerUsedBytes, long peakSchedulerBytes) {
}
