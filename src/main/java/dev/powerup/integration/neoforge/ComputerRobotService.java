package dev.powerup.integration.neoforge;

import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.robot.RobotComputerService;
import dev.powerup.runtime.robot.RobotProgramAssignment;
import dev.powerup.runtime.robot.RobotProgramResult;
import dev.powerup.runtime.storage.LoadedProgram;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Direction;

public final class ComputerRobotService implements RobotComputerService {
    private final ComputerBlockEntity computer;

    public ComputerRobotService(ComputerBlockEntity computer) {
        this.computer = computer;
    }

    @Override
    public List<String> list(UUID owner) {
        if (owner == null || computer.getLevel() == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Direction direction : Direction.values()) {
            if (computer.getLevel().getBlockEntity(computer.getBlockPos().relative(direction))
                    instanceof RobotBlockEntity robot && robot.isDeviceLoaded()
                    && (robot.isOwnedBy(owner) || robot.isUnowned())) {
                result.add(robot.hardware().id());
            }
        }
        result.sort(String::compareTo);
        return List.copyOf(result);
    }

    @Override
    public RobotProgramResult assign(UUID owner, String robotId, String programId) {
        RobotBlockEntity robot = robot(robotId);
        if (robot == null) {
            return RobotProgramResult.fail("ROBOT_NOT_FOUND");
        }
        final LoadedProgram loaded;
        try {
            loaded = computer.loadProgram(programId);
        } catch (RuntimeException error) {
            return RobotProgramResult.fail("PROGRAM_LOAD_FAILED");
        }
        try {
            RobotProgramAssignment assignment = RobotProgramAssignment.create(
                    ComputerProgramReference.forModule(ProgramId.of(programId), loaded.module()), loaded.module(),
                    robot.deviceAdapter().metadata().supportedCapabilities());
            return robot.assignProgram(assignment, owner);
        } catch (RuntimeException error) {
            return RobotProgramResult.fail("PROGRAM_INCOMPATIBLE");
        }
    }

    @Override
    public RobotProgramResult start(UUID owner, String robotId) {
        return control(robotId, owner, "start");
    }

    @Override
    public RobotProgramResult stop(UUID owner, String robotId) {
        return control(robotId, owner, "stop");
    }

    @Override
    public RobotProgramResult pause(UUID owner, String robotId) {
        return control(robotId, owner, "pause");
    }

    @Override
    public RobotProgramResult resume(UUID owner, String robotId) {
        return control(robotId, owner, "resume");
    }

    @Override
    public RobotProgramResult status(UUID owner, String robotId) {
        RobotBlockEntity robot = robot(robotId);
        return robot == null ? RobotProgramResult.fail("ROBOT_NOT_FOUND") : robot.programStatus(owner);
    }

    private RobotProgramResult control(String robotId, UUID owner, String action) {
        RobotBlockEntity robot = robot(robotId);
        if (robot == null) {
            return RobotProgramResult.fail("ROBOT_NOT_FOUND");
        }
        return switch (action) {
            case "start" -> robot.startProgram(owner);
            case "stop" -> robot.stopProgram(owner);
            case "pause" -> robot.pauseProgram(owner);
            case "resume" -> robot.resumeProgram(owner);
            default -> RobotProgramResult.fail("ROBOT_COMMAND_INVALID");
        };
    }

    private RobotBlockEntity robot(String robotId) {
        if (robotId == null || computer.getLevel() == null) {
            return null;
        }
        for (Direction direction : Direction.values()) {
            if (computer.getLevel().getBlockEntity(computer.getBlockPos().relative(direction))
                    instanceof RobotBlockEntity robot && robot.isDeviceLoaded() && robot.hardware().id().equals(robotId)) {
                return robot;
            }
        }
        return null;
    }
}
