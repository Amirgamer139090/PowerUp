package dev.powerup.runtime.robot;

import java.util.List;
import java.util.UUID;

public interface RobotComputerService {
    List<String> list(UUID owner);

    RobotProgramResult assign(UUID owner, String robotId, String programId);

    RobotProgramResult start(UUID owner, String robotId);

    RobotProgramResult stop(UUID owner, String robotId);

    RobotProgramResult pause(UUID owner, String robotId);

    RobotProgramResult resume(UUID owner, String robotId);

    RobotProgramResult status(UUID owner, String robotId);
}
