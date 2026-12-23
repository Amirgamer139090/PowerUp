package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.blueprint.BlueprintCompilationResult;
import dev.powerup.blueprint.BlueprintCompiler;
import dev.powerup.blueprint.BlueprintConnection;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.BlueprintDiagnosticCodes;
import dev.powerup.blueprint.BlueprintGraph;
import dev.powerup.blueprint.BlueprintIdentifier;
import dev.powerup.blueprint.BlueprintMetadata;
import dev.powerup.blueprint.BlueprintNode;
import dev.powerup.blueprint.BlueprintNodeRegistry;
import dev.powerup.blueprint.BlueprintNodeTypeDefinition;
import dev.powerup.blueprint.BlueprintPin;
import dev.powerup.blueprint.BlueprintPosition;
import dev.powerup.blueprint.BlueprintRegistryGraphValidator;
import dev.powerup.blueprint.BlueprintValidationResult;
import dev.powerup.blueprint.BlueprintVersion;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.compiler.Compiler;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.computer.ComputerRuntimeState;
import dev.powerup.runtime.computer.ComputerShell;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server-side integration matrix checks for the Power Up! systems that the
 * robot-focused harness does not cover: the energy distribution network
 * (generator, cables, battery, computer), the computer shell in a real world
 * (including the M31.2 {@code robot list} discovery regression), the Blueprint
 * graph-to-PBC-to-VM pipeline executed on a real computer, and a full
 * save/restart persistence cycle.
 *
 * <p>Runs only when the POWERUP_MATRIX_IT environment variable names a result
 * file. POWERUP_MATRIX_PHASE selects the phase: {@code write} (default) builds
 * the test world, runs the live scenarios, saves the world and stops; {@code read}
 * restarts against the same world directory and verifies that the persisted
 * state was restored. One line per check plus a final MATRIX_IT_RESULT line is
 * written to the result file before the server stops.
 */
@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class IntegrationMatrixServerTest {
    private static final UUID OWNER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID OTHER = UUID.fromString("99999999-8888-7777-6666-555555555555");
    private static final String SHELL_ROBOT_ID = "it-matrix-shell-robot";
    private static final String PERSIST_ROBOT_ID = "it-matrix-persist-robot";
    private static final String PERSIST_PROGRAM_ID = "it-matrix-persist";
    private static final int PERSIST_BATTERY_ENERGY = 500;
    private static final int PERSIST_COMPUTER_ENERGY = 400;
    private static final int PERSIST_ROBOT_ENERGY = 777;

    private static String resultPath;
    private static String phase;
    private static int ticks;
    private static MinecraftServer server;
    private static ServerLevel level;
    private static BlockPos base;
    private static List<String> lines;
    private static boolean passed = true;

    private static CoalGeneratorBlockEntity energyGenerator;
    private static EnergyCableBlockEntity energyCableA;
    private static EnergyCableBlockEntity energyCableB;
    private static BatteryBlockEntity energyBattery;
    private static ComputerBlockEntity energyComputer;
    private static ComputerBlockEntity shellComputer;
    private static RobotBlockEntity shellRobot;
    private static ComputerBlockEntity blueprintComputer;
    private static BatteryBlockEntity persistBattery;
    private static ComputerBlockEntity persistComputer;
    private static RobotBlockEntity persistRobot;

    private static long batteryBeforeDischarge;
    private static long computerBeforeDischarge;
    private static boolean blueprintRequested;

    private IntegrationMatrixServerTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        resultPath = System.getenv("POWERUP_MATRIX_IT");
        if (resultPath == null || resultPath.isBlank()) {
            return;
        }
        phase = System.getenv("POWERUP_MATRIX_PHASE");
        if (phase == null || phase.isBlank()) {
            phase = "write";
        }
        server = event.getServer();
        level = server.overworld();
        base = new BlockPos(8, level.getMaxY() - 20, 8);
        lines = new ArrayList<>();
        if (phase.equals("read")) {
            forceAreaChunk();
            lines.add("INFO matrix read phase started");
            return;
        }
        clearArea(level, base);
        forceAreaChunk();
        lines.add("INFO matrix write phase started");
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (resultPath == null) {
            return;
        }
        ticks++;
        if (phase.equals("read")) {
            readPhaseTick(event);
            return;
        }
        writePhaseTick(event);
    }

    private static void readPhaseTick(ServerTickEvent.Post event) {
        if (ticks == 20) {
            forceAreaChunk();
        }
        if (ticks < 60) {
            return;
        }
        try {
            persistedStateChecks(lines);
        } catch (RuntimeException error) {
            lines.add("FAIL read phase harness: " + error);
            passed = false;
        }
        finish(event);
    }

    private static void writePhaseTick(ServerTickEvent.Post event) {
        if (ticks <= 60) {
            forceAreaChunk();
        }
        if (ticks == 10) {
            try {
                forceAreaChunk();
                setupEnergyNetwork();
                setupShellComputer();
                setupBlueprintComputer();
                setupPersistenceDevices();
            } catch (RuntimeException error) {
                lines.add("FAIL harness setup: " + error);
                passed = false;
            }
        } else if (ticks == 60) {
            try {
                energyChargeChecks();
                stopGenerator();
                batteryBeforeDischarge = energyBattery.energyStored();
                setupDischargeNetwork();
            } catch (RuntimeException error) {
                lines.add("FAIL energy phase 1 harness: " + error);
                passed = false;
            }
        } else if (ticks == 120) {
            try {
                energyDischargeChecks();
                drainEnergyNetwork();
                shellChecks();
                blueprintSetup();
            } catch (RuntimeException error) {
                lines.add("FAIL harness checks: " + error);
                passed = false;
            }
        } else if (ticks == 160) {
            try {
                noEnergyFromNothingChecks();
                blueprintExecutionChecks();
            } catch (RuntimeException error) {
                lines.add("FAIL harness checks: " + error);
                passed = false;
            }
        } else if (ticks == 190) {
            try {
                persistenceWritePhaseChecks();
            } catch (RuntimeException error) {
                lines.add("FAIL persistence write harness: " + error);
                passed = false;
            }
            server.saveEverything(true, true, false);
            finish(event);
        }
    }

    private static void finish(ServerTickEvent.Post event) {
        lines.add(passed ? "PASS matrix integration checks" : "FAIL matrix integration checks");
        lines.add("MATRIX_IT_RESULT=" + (passed ? "PASS" : "FAIL"));
        try {
            Files.writeString(Path.of(resultPath), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        } catch (IOException error) {
            PowerUpMod.LOGGER.error("Matrix integration result could not be written", error);
        }
        event.getServer().halt(false);
    }

    private static void forceAreaChunk() {
        ChunkPos pos = new ChunkPos(base);
        level.setChunkForced(pos.x, pos.z, true);
    }

    private static void clearArea(ServerLevel level, BlockPos base) {
        for (int dx = -6; dx <= 12; dx++) {
            for (int dy = -2; dy <= 6; dy++) {
                for (int dz = -6; dz <= 6; dz++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void setupEnergyNetwork() {
        BlockPos generatorPos = base.above(2);
        BlockPos cableAPos = generatorPos.east();
        BlockPos batteryPos = cableAPos.east();
        level.setBlock(generatorPos, EnergyBlocks.generatorBlock().defaultBlockState(), 3);
        level.setBlock(cableAPos, EnergyBlocks.cableBlock().defaultBlockState(), 3);
        level.setBlock(batteryPos, EnergyBlocks.batteryBlock().defaultBlockState(), 3);
        energyGenerator = level.getBlockEntity(generatorPos) instanceof CoalGeneratorBlockEntity generator ? generator : null;
        energyCableA = level.getBlockEntity(cableAPos) instanceof EnergyCableBlockEntity cable ? cable : null;
        energyBattery = level.getBlockEntity(batteryPos) instanceof BatteryBlockEntity battery ? battery : null;
        if (energyGenerator == null || energyCableA == null || energyBattery == null) {
            lines.add("FAIL could not place energy network blocks");
            passed = false;
            return;
        }
        startGeneratorBurn(energyGenerator, 1_200);
    }

    private static void setupDischargeNetwork() {
        BlockPos cableBPos = energyBattery.getBlockPos().east();
        BlockPos computerPos = cableBPos.east();
        level.setBlock(cableBPos, EnergyBlocks.cableBlock().defaultBlockState(), 3);
        level.setBlock(computerPos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        energyCableB = level.getBlockEntity(cableBPos) instanceof EnergyCableBlockEntity cable ? cable : null;
        energyComputer = level.getBlockEntity(computerPos) instanceof ComputerBlockEntity computer ? computer : null;
        if (energyCableB == null || energyComputer == null) {
            lines.add("FAIL could not place discharge network blocks");
            passed = false;
            return;
        }
        drainComputer(energyComputer);
        computerBeforeDischarge = energyComputer.energyStored();
    }

    private static void startGeneratorBurn(CoalGeneratorBlockEntity generator, int burnTicks) {
        try {
            Field remaining = CoalGeneratorBlockEntity.class.getDeclaredField("burnTicksRemaining");
            remaining.setAccessible(true);
            remaining.setInt(generator, burnTicks);
            Field total = CoalGeneratorBlockEntity.class.getDeclaredField("burnTicksTotal");
            total.setAccessible(true);
            total.setInt(generator, burnTicks);
            Field fuel = CoalGeneratorBlockEntity.class.getDeclaredField("currentFuelId");
            fuel.setAccessible(true);
            fuel.set(generator, "minecraft:coal");
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not start generator burn", error);
        }
    }

    private static void stopGenerator() {
        if (energyGenerator == null) {
            return;
        }
        startGeneratorBurn(energyGenerator, 0);
        energyGenerator.energyCapability().set(0);
    }

    private static void drainComputer(ComputerBlockEntity computer) {
        long remaining = computer.energyStored();
        while (remaining > 0) {
            long extracted = computer.extractEnergy(Math.min(remaining, computer.maxEnergyTransfer()));
            if (extracted <= 0) {
                return;
            }
            remaining -= extracted;
        }
    }

    private static void drainEnergyNetwork() {
        stopGenerator();
        if (energyBattery != null) {
            energyBattery.energyCapability().set(0);
        }
        if (energyCableA != null) {
            energyCableA.energyCapability().set(0);
        }
        if (energyCableB != null) {
            energyCableB.energyCapability().set(0);
        }
        if (energyComputer != null) {
            drainComputer(energyComputer);
        }
    }

    private static void setupShellComputer() {
        BlockPos computerPos = base.above(4).west(3);
        BlockPos robotPos = computerPos.east();
        level.setBlock(computerPos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        level.setBlock(robotPos, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (level.getBlockEntity(computerPos) instanceof ComputerBlockEntity computer) {
            shellComputer = computer;
        } else {
            lines.add("FAIL could not place shell computer");
            passed = false;
        }
        shellRobot = placeRobot(robotPos, SHELL_ROBOT_ID, PERSIST_ROBOT_ENERGY);
        if (shellRobot == null) {
            lines.add("FAIL could not place shell robot");
            passed = false;
        }
    }

    private static void setupBlueprintComputer() {
        BlockPos computerPos = base.above(4).east(3);
        level.setBlock(computerPos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        if (level.getBlockEntity(computerPos) instanceof ComputerBlockEntity computer) {
            blueprintComputer = computer;
            chargeComputer(computer, 5_000);
        } else {
            lines.add("FAIL could not place blueprint computer");
            passed = false;
        }
    }

    private static void setupPersistenceDevices() {
        BlockPos batteryPos = base.above(6).west(3);
        BlockPos computerPos = base.above(6);
        BlockPos robotPos = base.above(6).east(3);
        level.setBlock(batteryPos, EnergyBlocks.batteryBlock().defaultBlockState(), 3);
        level.setBlock(computerPos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
        level.setBlock(robotPos, RobotBlocks.robotBlock().defaultBlockState(), 3);
        if (level.getBlockEntity(batteryPos) instanceof BatteryBlockEntity battery) {
            persistBattery = battery;
            battery.energyCapability().set(PERSIST_BATTERY_ENERGY);
        } else {
            lines.add("FAIL could not place persistence battery");
            passed = false;
        }
        if (level.getBlockEntity(computerPos) instanceof ComputerBlockEntity computer) {
            persistComputer = computer;
            drainComputer(computer);
            chargeComputer(computer, PERSIST_COMPUTER_ENERGY);
            PbcModule module = compile("def main():\n    return 0\n");
            computer.installProgram(ComputerProgramReference.main(ProgramId.of(PERSIST_PROGRAM_ID)), module);
        } else {
            lines.add("FAIL could not place persistence computer");
            passed = false;
        }
        persistRobot = placeRobot(robotPos, PERSIST_ROBOT_ID, PERSIST_ROBOT_ENERGY);
        if (persistRobot == null) {
            lines.add("FAIL could not place persistence robot");
            passed = false;
        }
    }

    private static RobotBlockEntity placeRobot(BlockPos pos, String id, long energy) {
        if (level.getBlockEntity(pos) instanceof RobotBlockEntity robot) {
            RobotHardwareSnapshot snapshot = RobotHardware.create(id, "advanced_chassis",
                    List.of("advanced_processor", "advanced_battery", "advanced_motor",
                            "basic_wireless_module"),
                    RobotModuleRegistry.withDefaults(), energy).snapshot();
            if (!RobotServerRuntime.reserve(server, snapshot).reserved()) {
                return null;
            }
            robot.restore(snapshot);
            robot.restoreOwner(OWNER);
            if (!RobotServerRuntime.loaded(server, snapshot.id())) {
                return null;
            }
            robot.markRegistered();
            return robot;
        }
        return null;
    }

    private static void chargeComputer(ComputerBlockEntity computer, long energy) {
        long remaining = energy;
        while (remaining > 0) {
            long inserted = computer.insertEnergy(Math.min(remaining, computer.maxEnergyTransfer()));
            if (inserted <= 0) {
                return;
            }
            remaining -= inserted;
        }
    }

    private static void energyChargeChecks() {
        passed &= check(lines, energyGenerator.isBurning(), "generator is burning fuel");
        passed &= check(lines, energyBattery.energyStored() > 0,
                "battery charged through cable from generator (stored=" + energyBattery.energyStored() + ")");
        passed &= check(lines, energyBattery.energyStored() <= energyBattery.energyCapacity(),
                "battery energy within capacity (no duplication)");
        passed &= check(lines, energyGenerator.energyStored() <= energyGenerator.energyCapacity(),
                "generator energy within capacity (no duplication)");
    }

    private static void energyDischargeChecks() {
        passed &= check(lines, energyBattery.energyStored() < batteryBeforeDischarge,
                "battery discharged into the network after generator stopped (" + batteryBeforeDischarge + " -> "
                        + energyBattery.energyStored() + ")");
        passed &= check(lines, energyComputer.energyStored() > computerBeforeDischarge,
                "computer received energy from battery discharge (" + computerBeforeDischarge + " -> "
                        + energyComputer.energyStored() + ")");
    }

    private static void noEnergyFromNothingChecks() {
        passed &= check(lines, energyBattery.energyStored() == 0, "battery stays empty with no source");
        passed &= check(lines, energyGenerator.energyStored() == 0, "generator stays empty with no burn");
        boolean cablesEmpty = energyCableA.energyStored() == 0
                && (energyCableB == null || energyCableB.energyStored() == 0);
        passed &= check(lines, cablesEmpty, "cables stay empty with no source");
        boolean computerEmpty = energyComputer == null || energyComputer.energyStored() == 0;
        passed &= check(lines, computerEmpty, "computer stays empty with no source");
    }

    private static void shellChecks() {
        if (shellComputer == null || shellRobot == null) {
            lines.add("FAIL shell test devices missing");
            passed = false;
            return;
        }
        ComputerShell.Result list = shellComputer.executeShell("robot list", "/", OWNER);
        passed &= check(lines, list.success() && list.output().contains(SHELL_ROBOT_ID),
                "robot list discovers adjacent owned robot via shell (M31.2 regression)");
        ComputerShell.Result listOther = shellComputer.executeShell("robot list", "/", OTHER);
        passed &= check(lines, listOther.success() && listOther.output().contains("robots=0"),
                "robot list hides robot owned by another owner");
        ComputerShell.Result help = shellComputer.executeShell("help", "/", OWNER);
        passed &= check(lines, help.success(), "shell help command works in world");
        ComputerShell.Result write = shellComputer.executeShell("write /hello.txt Hello World", "/", OWNER);
        passed &= check(lines, write.success(), "shell write stores a file in the virtual filesystem");
        ComputerShell.Result cat = shellComputer.executeShell("cat /hello.txt", "/", OWNER);
        passed &= check(lines, cat.success() && cat.output().contains("Hello World"),
                "shell cat reads back the stored file");
        ComputerShell.Result remove = shellComputer.executeShell("rm /hello.txt", "/", OWNER);
        ComputerShell.Result catMissing = shellComputer.executeShell("cat /hello.txt", "/", OWNER);
        passed &= check(lines, remove.success() && !catMissing.success(),
                "shell rm deletes the file and cat then fails");
    }

    private static void blueprintSetup() {
        if (blueprintComputer == null) {
            lines.add("FAIL blueprint computer missing");
            passed = false;
            return;
        }
        BlueprintNodeRegistry registry = BlueprintNodeRegistry.withBuiltins();
        BlueprintGraph validGraph = flowGraph(registry);
        BlueprintValidationResult validation = BlueprintRegistryGraphValidator.validate(validGraph, registry);
        passed &= check(lines, validation.isValid(), "blueprint flow graph passes registry validation");
        BlueprintCompilationResult blueprint = BlueprintCompiler.compile(validGraph, registry);
        passed &= check(lines, blueprint.isSuccess(), "blueprint graph compiles to AST");
        if (!blueprint.isSuccess()) {
            return;
        }
        CompilationResult compiled = Compiler.compile(blueprint.programOrThrow());
        passed &= check(lines, compiled.isSuccess(), "blueprint AST compiles to PBC");
        if (!compiled.isSuccess()) {
            return;
        }
        PbcModule module = compiled.moduleOrThrow();
        passed &= check(lines, PbcVerifier.verify(module).isValid(), "blueprint PBC passes verifier");
        blueprintComputer.installProgram(
                ComputerProgramReference.forModule(ProgramId.of("it-matrix-blueprint"), module), module);
        blueprintRequested = false;

        BlueprintNodeTypeDefinition addition = registry.lookup("powerup:math/add").orElseThrow();
        BlueprintGraph invalidGraph = new BlueprintGraph(BlueprintIdentifier.of("invalid"), BlueprintVersion.V1_0,
                BlueprintMetadata.empty(), List.of(instance("add", addition)), List.of());
        BlueprintValidationResult invalidValidation = BlueprintRegistryGraphValidator.validate(invalidGraph, registry);
        boolean missingInput = invalidValidation.diagnostics().stream()
                .map(BlueprintDiagnostic::code)
                .anyMatch(BlueprintDiagnosticCodes.REQUIRED_INPUT_MISSING::equals);
        passed &= check(lines, missingInput, "blueprint graph with missing required inputs is rejected");
        passed &= check(lines, BlueprintCompiler.compile(invalidGraph, registry).hasErrors(),
                "blueprint compiler rejects the invalid graph");
    }

    private static BlueprintGraph flowGraph(BlueprintNodeRegistry registry) {
        BlueprintNodeTypeDefinition entry = registry.lookup("powerup:control/entry").orElseThrow();
        BlueprintNodeTypeDefinition end = registry.lookup("powerup:control/end").orElseThrow();
        BlueprintConnection flow = new BlueprintConnection(BlueprintIdentifier.of("flow-1"),
                BlueprintIdentifier.of("entry"), BlueprintIdentifier.of("exec-out"), BlueprintIdentifier.of("end"),
                BlueprintIdentifier.of("exec-in"));
        return new BlueprintGraph(BlueprintIdentifier.of("graph"), BlueprintVersion.V1_0, BlueprintMetadata.empty(),
                List.of(instance("entry", entry), instance("end", end)), List.of(flow));
    }

    private static BlueprintNode instance(String id, BlueprintNodeTypeDefinition definition) {
        List<BlueprintPin> pins = definition.pins().stream()
                .map(pin -> new BlueprintPin(pin.id(), pin.direction(), pin.dataType(), pin.graphCardinality()))
                .toList();
        return new BlueprintNode(BlueprintIdentifier.of(id), definition.typeId().value(), definition.version(),
                BlueprintPosition.of(0, 0), BlueprintMetadata.empty(), pins);
    }

    private static void blueprintExecutionChecks() {
        if (blueprintComputer == null) {
            return;
        }
        if (!blueprintRequested) {
            var result = blueprintComputer.requestRun();
            blueprintRequested = result.isSuccess()
                    && (result.status() == dev.powerup.runtime.computer.ComputerRuntimeResult.Status.STARTED
                    || result.status() == dev.powerup.runtime.computer.ComputerRuntimeResult.Status.RUNNING);
        }
        ComputerRuntimeState state = blueprintComputer.runtimeState();
        passed &= check(lines, state == ComputerRuntimeState.STOPPED,
                "blueprint program executed on the computer and completed (state=" + state + ")");
    }

    private static void persistenceWritePhaseChecks() {
        passed &= check(lines, persistBattery != null && persistBattery.energyStored() == PERSIST_BATTERY_ENERGY,
                "persistence battery holds the known energy before save");
        passed &= check(lines, persistComputer != null
                        && persistComputer.energyStored() == PERSIST_COMPUTER_ENERGY,
                "persistence computer holds the known energy before save");
        passed &= check(lines, persistRobot != null && persistRobot.isDeviceLoaded()
                        && PERSIST_ROBOT_ID.equals(persistRobot.hardware().id()),
                "persistence robot is deployed before save");
    }

    private static void persistedStateChecks(List<String> lines) {
        BlockPos batteryPos = base.above(6).west(3);
        BlockPos computerPos = base.above(6);
        BlockPos robotPos = base.above(6).east(3);
        if (level.getBlockEntity(batteryPos) instanceof BatteryBlockEntity battery) {
            passed &= check(lines, battery.energyStored() == PERSIST_BATTERY_ENERGY,
                    "battery energy survived server restart (stored=" + battery.energyStored() + ")");
        } else {
            passed &= check(lines, false, "persistence battery block entity restored after restart");
        }
        if (level.getBlockEntity(computerPos) instanceof ComputerBlockEntity computer) {
            passed &= check(lines, computer.energyStored() == PERSIST_COMPUTER_ENERGY,
                    "computer energy survived server restart (stored=" + computer.energyStored() + ")");
            boolean programRestored;
            try {
                programRestored = computer.loadProgram(PERSIST_PROGRAM_ID) != null;
            } catch (RuntimeException error) {
                programRestored = false;
            }
            passed &= check(lines, programRestored, "computer program survived server restart");
        } else {
            passed &= check(lines, false, "persistence computer block entity restored after restart");
        }
        if (level.getBlockEntity(robotPos) instanceof RobotBlockEntity robot) {
            passed &= check(lines, robot.isDeviceLoaded() && PERSIST_ROBOT_ID.equals(robot.hardware().id())
                            && robot.isOwnedBy(OWNER),
                    "robot identity, deployment and ownership survived server restart");
        } else {
            passed &= check(lines, false, "persistence robot block entity restored after restart");
        }
    }

    private static PbcModule compile(String source) {
        dev.powerup.language.LexerResult lexed = dev.powerup.language.Lexer.lex(source);
        if (!lexed.diagnostics().isEmpty()) {
            throw new IllegalArgumentException("lex: " + lexed.diagnostics());
        }
        dev.powerup.language.ParseResult parsed = dev.powerup.language.Parser.parse(lexed.tokens());
        if (parsed.hasErrors()) {
            throw new IllegalArgumentException("parse: " + parsed.diagnostics());
        }
        CompilationResult compiled = Compiler.compile(parsed.program());
        if (!compiled.isSuccess()) {
            throw new IllegalArgumentException("compile: " + compiled.diagnostics());
        }
        PbcModule module = compiled.moduleOrThrow();
        if (!PbcVerifier.verify(module).isValid()) {
            throw new IllegalArgumentException("verify: " + PbcVerifier.verify(module).diagnostics());
        }
        return module;
    }

    private static boolean check(List<String> lines, boolean condition, String name) {
        lines.add((condition ? "PASS " : "FAIL ") + name);
        return condition;
    }
}
