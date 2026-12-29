package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.compiler.Compiler;
import dev.powerup.compiler.CompilationResult;
import dev.powerup.language.Lexer;
import dev.powerup.language.LexerResult;
import dev.powerup.language.ParseResult;
import dev.powerup.language.Parser;
import dev.powerup.language.ast.Ast.Program;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.machine.MachineKind;
import dev.powerup.runtime.machine.ProgrammableMachine;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Server-side stress benchmark for device scaling. Runs only when the
 * POWERUP_STRESS_IT environment variable names a result file and the optional
 * POWERUP_STRESS_DEVICES variable selects the computer count (default 10).
 * Places that many computers running compiled programs plus half as many
 * programmable fabricators processing items, lets the real server tick them
 * through the normal lifecycle (no manual block entity ticks), measures server
 * tick durations in a steady-state window, writes the measurements, and stops
 * the server. These are real NeoForge server measurements, not simulations.
 */
@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class StressServerIntegrationTest {
    private static final String PROGRAM = """
            def compute(n):
                total = 0
                i = 0
                while i < n:
                    total = total + i * i
                    i = i + 1
                return total

            def main():
                total = 0
                i = 0
                while i < 20:
                    total = total + compute(8)
                    i = i + 1
                return total
            """;
    private static final int PLACE_TICK = 10;
    private static final int CONFIGURE_TICK = 14;
    private static final int MEASURE_FROM_TICK = 40;
    private static final int MIN_FINISH_TICK = 130;

    private static String resultPath;
    private static int deviceCount = 10;
    private static int ticks;
    private static MinecraftServer server;
    private static ServerLevel level;
    private static BlockPos base;
    private static final List<ComputerBlockEntity> computers = new ArrayList<>();
    private static final List<ProgrammableMachineBlockEntity> machines = new ArrayList<>();
    private static final List<ComputerBlockEntity> pendingRuns = new ArrayList<>();
    private static final java.util.Map<String, Integer> requestFailures = new java.util.TreeMap<>();
    private static final List<Long> tickDurations = new ArrayList<>();
    private static long preTickNanos = -1;

    private StressServerIntegrationTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        resultPath = System.getenv("POWERUP_STRESS_IT");
        if (resultPath == null || resultPath.isBlank()) {
            return;
        }
        String count = System.getenv("POWERUP_STRESS_DEVICES");
        if (count != null && !count.isBlank()) {
            deviceCount = Integer.parseInt(count.trim());
        }
        server = event.getServer();
        level = server.overworld();
        base = new BlockPos(8, level.getMaxY() - 20, 8);
        int columns = (int) Math.ceil(Math.sqrt(deviceCount));
        forceChunks(columns);
        clearArea(level, base, columns);
    }

    private static void forceChunks(int columns) {
        int reach = 4 + columns * 2 + 12;
        for (int chunkX = (base.getX() - 4) >> 4; chunkX <= (base.getX() + reach) >> 4; chunkX++) {
            for (int chunkZ = (base.getZ() - 4) >> 4; chunkZ <= (base.getZ() + reach) >> 4; chunkZ++) {
                level.setChunkForced(chunkX, chunkZ, true);
            }
        }
    }

    @SubscribeEvent
    public static void onServerTickPre(net.neoforged.neoforge.event.tick.ServerTickEvent.Pre event) {
        if (resultPath == null) {
            return;
        }
        preTickNanos = System.nanoTime();
    }

    @SubscribeEvent
    public static void onServerTick(net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) {
        if (resultPath == null) {
            return;
        }
        ticks++;
        if (preTickNanos > 0) {
            tickDurations.add(System.nanoTime() - preTickNanos);
        }
        preTickNanos = -1;
        if (ticks == PLACE_TICK) {
            placeDevices();
        } else if (ticks == CONFIGURE_TICK) {
            configureDevices();
        } else if (ticks > CONFIGURE_TICK) {
            retryPendingRuns();
        }
        if (ticks >= MEASURE_FROM_TICK && pendingRuns.isEmpty() && allComputersTerminal() && ticks >= 60) {
            finish();
        } else if (ticks >= finishTick()) {
            finish();
        }
    }

    private static int finishTick() {
        return Math.max(MIN_FINISH_TICK, Math.max(MEASURE_FROM_TICK + deviceCount * 3, deviceCount * 8));
    }

    private static boolean allComputersTerminal() {
        for (ComputerBlockEntity computer : computers) {
            String state = computer.runtimeState().name();
            if (!state.equals("STOPPED") && !state.equals("IDLE") && !state.equals("FAULTED")) {
                return false;
            }
        }
        return !computers.isEmpty();
    }

    private static void placeDevices() {
        int columns = (int) Math.ceil(Math.sqrt(deviceCount));
        BlockPos computerOrigin = base.offset(4, 0, 4);
        for (int index = 0; index < deviceCount; index++) {
            BlockPos pos = computerOrigin.offset((index % columns) * 2, 0, (index / columns) * 2);
            level.setBlock(pos, ComputerBlocks.computerBlock().defaultBlockState(), 3);
            if (level.getBlockEntity(pos) instanceof ComputerBlockEntity computer) {
                computers.add(computer);
            }
        }
        int machineCount = deviceCount / 2;
        BlockPos machineOrigin = base.offset(4, 0, 4 + columns * 2 + 4);
        for (int index = 0; index < machineCount; index++) {
            BlockPos pos = machineOrigin.offset((index % columns) * 2, 0, (index / columns) * 2);
            level.setBlock(pos, MachineBlocks.block(MachineKind.FABRICATOR).defaultBlockState(), 3);
            if (level.getBlockEntity(pos) instanceof ProgrammableMachineBlockEntity machine) {
                machines.add(machine);
            }
        }
    }

    private static void configureDevices() {
        final PbcModule module;
        try {
            module = compile(PROGRAM);
        } catch (RuntimeException error) {
            writeResult("STRESS_RESULT=FAIL", "STRESS_ERROR=program compilation: " + error);
            server.halt(false);
            return;
        }
        for (int index = 0; index < computers.size(); index++) {
            ComputerBlockEntity computer = computers.get(index);
            chargeComputer(computer);
            computer.installProgram(
                    ComputerProgramReference.forModule(ProgramId.of("stress-" + index), module), module);
            pendingRuns.add(computer);
        }
        for (ProgrammableMachineBlockEntity machineBlock : machines) {
            ProgrammableMachine machine = machineBlock.machine();
            machine.configure("recipe", "fabricate_torch");
            machine.insertInput("minecraft:coal", 64);
            machine.insertInput("minecraft:stick", 64);
            machine.energy().insert(100_000);
            machine.start();
        }
    }

    private static void retryPendingRuns() {
        if (pendingRuns.isEmpty()) {
            return;
        }
        List<ComputerBlockEntity> stillPending = new ArrayList<>();
        for (ComputerBlockEntity computer : pendingRuns) {
            var result = computer.requestRun();
            if (!result.status().name().equals("STARTED")) {
                requestFailures.merge(result.status() + ":" + result.code(), 1, Integer::sum);
                stillPending.add(computer);
            }
        }
        pendingRuns.clear();
        pendingRuns.addAll(stillPending);
    }

    private static void finish() {
        int measureTo = Math.min(ticks - 1, finishTick() - 10);
        List<Long> window = new ArrayList<>();
        for (int tick = MEASURE_FROM_TICK; tick <= measureTo && tick - 1 < tickDurations.size(); tick++) {
            window.add(tickDurations.get(tick - 1));
        }
        window.sort(null);
        long total = 0;
        for (long duration : window) {
            total += duration;
        }
        double averageMs = window.isEmpty() ? 0 : total / 1_000_000.0 / window.size();
        double p95Ms = window.isEmpty() ? 0
                : window.get((int) Math.min(window.size() - 1, (long) (window.size() * 0.95))) / 1_000_000.0;
        double maxMs = window.isEmpty() ? 0 : window.get(window.size() - 1) / 1_000_000.0;
        int completed = 0;
        java.util.Map<String, Integer> states = new java.util.TreeMap<>();
        java.util.Map<String, Integer> diagnostics = new java.util.TreeMap<>();
        java.util.Map<String, Integer> lifecycleStates = new java.util.TreeMap<>();
        for (ComputerBlockEntity computer : computers) {
            String state = computer.runtimeState().name();
            states.merge(state, 1, Integer::sum);
            lifecycleStates.merge(computer.lifecycleState().name(), 1, Integer::sum);
            if (state.equals("UNAVAILABLE")) {
                String diagnostic = computer.lifecycleState() + "/" + computer.diagnostic()
                        + "/be:" + computer.deviceState();
                diagnostics.merge(diagnostic, 1, Integer::sum);
            }
            if (state.equals("STOPPED") || state.equals("IDLE")) {
                completed++;
            }
        }
        writeResult(
                "STRESS_DEVICES=" + deviceCount,
                "STRESS_COMPUTERS=" + computers.size(),
                "STRESS_MACHINES=" + machines.size(),
                "STRESS_TICKS_MEASURED=" + window.size(),
                String.format("STRESS_TICK_AVG_MS=%.3f", averageMs),
                String.format("STRESS_TICK_P95_MS=%.3f", p95Ms),
                String.format("STRESS_TICK_MAX_MS=%.3f", maxMs),
                "STRESS_COMPUTERS_COMPLETED=" + completed,
                "STRESS_STATES=" + states,
                "STRESS_UNAVAILABLE_DIAGNOSTICS=" + diagnostics,
                "STRESS_LIFECYCLE_STATES=" + lifecycleStates,
                "STRESS_REQUEST_FAILURES=" + requestFailures,
                "STRESS_RESULT=PASS");
        int columns = (int) Math.ceil(Math.sqrt(deviceCount));
        int reach = 4 + columns * 2 + 12;
        for (int chunkX = (base.getX() - 4) >> 4; chunkX <= (base.getX() + reach) >> 4; chunkX++) {
            for (int chunkZ = (base.getZ() - 4) >> 4; chunkZ <= (base.getZ() + reach) >> 4; chunkZ++) {
                level.setChunkForced(chunkX, chunkZ, false);
            }
        }
        server.halt(false);
    }

    private static void writeResult(String... lines) {
        try {
            Files.writeString(Path.of(resultPath), String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
        } catch (IOException error) {
            PowerUpMod.LOGGER.error("Stress result could not be written", error);
        }
    }

    private static void chargeComputer(ComputerBlockEntity computer) {
        long remaining = 5_000;
        while (remaining > 0) {
            long inserted = computer.insertEnergy(Math.min(remaining, computer.maxEnergyTransfer()));
            if (inserted <= 0) {
                return;
            }
            remaining -= inserted;
        }
    }

    private static void clearArea(ServerLevel level, BlockPos base, int columns) {
        int reach = 4 + columns * 2 + 12;
        for (int dx = -4; dx <= reach; dx++) {
            for (int dy = -2; dy <= 8; dy++) {
                for (int dz = -4; dz <= reach; dz++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static PbcModule compile(String source) {
        LexerResult lexed = Lexer.lex(source);
        if (!lexed.diagnostics().isEmpty()) {
            throw new IllegalStateException("lex: " + lexed.diagnostics());
        }
        ParseResult parsed = Parser.parse(lexed.tokens());
        if (parsed.hasErrors()) {
            throw new IllegalStateException("parse: " + parsed.diagnostics());
        }
        Program program = parsed.program();
        CompilationResult compiled = Compiler.compile(program);
        if (!compiled.isSuccess()) {
            throw new IllegalStateException("compile: " + compiled.diagnostics());
        }
        PbcModule module = compiled.moduleOrThrow();
        if (!PbcVerifier.verify(module).isValid()) {
            throw new IllegalStateException("verify: " + PbcVerifier.verify(module).diagnostics());
        }
        return module;
    }
}
