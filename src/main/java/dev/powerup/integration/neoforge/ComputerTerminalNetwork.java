package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.computer.ComputerLifecycleState;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.computer.ComputerShell;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class ComputerTerminalNetwork {
    private static final double MAX_INTERACTION_DISTANCE_SQR = 36.0;
    private static final int MAX_SESSIONS = 64;
    private static final Map<SessionKey, String> WORKING_DIRECTORIES = new ConcurrentHashMap<>();

    private ComputerTerminalNetwork() {
    }

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(ComputerTerminalRequestPayload.TYPE, ComputerTerminalRequestPayload.STREAM_CODEC,
                ComputerTerminalNetwork::handleRequest);
        registrar.playToClient(ComputerTerminalSyncPayload.TYPE, ComputerTerminalSyncPayload.STREAM_CODEC);
        registrar.playToServer(ComputerShellRequestPayload.TYPE, ComputerShellRequestPayload.STREAM_CODEC,
                ComputerTerminalNetwork::handleShellRequest);
        registrar.playToClient(ComputerShellSyncPayload.TYPE, ComputerShellSyncPayload.STREAM_CODEC);
    }

    public static void open(ServerPlayer player, ComputerBlockEntity computer) {
        computer.claimEditorOwner(player);
        SourceEditorNetwork.close(player.getUUID(), computer.deviceId().value());
        SessionKey key = new SessionKey(player.getUUID(), computer.deviceId().value());
        synchronized (WORKING_DIRECTORIES) {
            if (WORKING_DIRECTORIES.size() >= MAX_SESSIONS && !WORKING_DIRECTORIES.containsKey(key)) {
                SessionKey eldest = WORKING_DIRECTORIES.keySet().iterator().next();
                WORKING_DIRECTORIES.remove(eldest);
            }
        }
        WORKING_DIRECTORIES.put(key, "/");
        send(player, computer, "OK", true);
    }

    private static void handleRequest(ComputerTerminalRequestPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        if (payload.action() == ComputerTerminalRequestPayload.CLOSE) {
            WORKING_DIRECTORIES.remove(new SessionKey(player.getUUID(), payload.deviceId()));
            SourceEditorNetwork.close(player.getUUID(), payload.deviceId());
            return;
        }
        ComputerBlockEntity computer = computer(player, payload.pos(), payload.deviceId());
        if (computer == null) {
            reject(player, payload, "TERMINAL_COMPUTER_UNAVAILABLE", "Computer is unavailable or out of range");
            return;
        }
        try {
            if (payload.action() == ComputerTerminalRequestPayload.REFRESH) {
                send(player, computer, "OK", true);
                return;
            }
            if (payload.action() == ComputerTerminalRequestPayload.BLUEPRINT) {
                BlueprintEditorNetwork.open(player, computer);
                return;
            }
            if (payload.action() == ComputerTerminalRequestPayload.SELECT && !computer.canEditEditor(player)) {
                reject(player, payload, "TERMINAL_UNAUTHORIZED", "Only the computer editor owner can select a program");
                return;
            }
            if ((payload.action() == ComputerTerminalRequestPayload.SELECT
                    || payload.action() == ComputerTerminalRequestPayload.RUN
                    || payload.action() == ComputerTerminalRequestPayload.RESTART)
                    && payload.expectedRevision() != computer.programRevision()) {
                reject(player, payload, "TERMINAL_STALE_REVISION", "Refresh the terminal before using this program revision");
                return;
            }
            final ComputerRuntimeResult result;
            switch (payload.action()) {
                case ComputerTerminalRequestPayload.SELECT -> {
                    computer.selectProgram(payload.programId(), payload.expectedRevision());
                    send(player, computer, "OK", true);
                    return;
                }
                case ComputerTerminalRequestPayload.RUN -> result = computer.requestRun();
                case ComputerTerminalRequestPayload.STOP -> result = computer.requestStop();
                case ComputerTerminalRequestPayload.RESTART -> result = computer.requestRestart();
                default -> {
                    reject(player, payload, "TERMINAL_ACTION_INVALID", "Unsupported terminal action");
                    return;
                }
            }
            send(player, computer, result.code() == null ? "OK" : result.code(), result.isSuccess());
        } catch (RuntimeException error) {
            reject(player, payload, "TERMINAL_REQUEST_FAILED", "The terminal request was rejected");
        }
    }

    private static void handleShellRequest(ComputerShellRequestPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        ComputerBlockEntity computer = computer(player, payload.pos(), payload.deviceId());
        if (computer == null) {
            sendShell(player, payload.pos(), payload.deviceId(), "/", 0, 0,
                    List.of("ERROR TERMINAL_COMPUTER_UNAVAILABLE: Computer is unavailable or out of range"),
                    "TERMINAL_COMPUTER_UNAVAILABLE", false, false);
            return;
        }
        SessionKey key = new SessionKey(player.getUUID(), computer.deviceId().value());
        String workingDirectory = WORKING_DIRECTORIES.get(key);
        if (workingDirectory == null) {
            sendShell(player, computer, "/", 0, 0, List.of("ERROR TERMINAL_SESSION_CLOSED: Open the terminal first"),
                    "TERMINAL_SESSION_CLOSED", false, false);
            return;
        }
        if (!computer.canEditEditor(player)) {
            sendShell(player, computer, workingDirectory, 0, 0,
                    List.of("ERROR TERMINAL_UNAUTHORIZED: Only the editor owner can use the shell"),
                    "TERMINAL_UNAUTHORIZED", false, false);
            return;
        }
        try {
            ComputerShell.Result result = computer.executeShell(payload.command(), workingDirectory, player.getUUID());
            WORKING_DIRECTORIES.put(key, result.workingDirectory());
            sendShell(player, computer, result.workingDirectory(), computer.storageUsed(), computer.storageQuota(),
                    result.output(), result.code(), result.success(), result.clearScreen());
        } catch (RuntimeException error) {
            sendShell(player, computer, workingDirectory, 0, 0,
                    List.of("ERROR TERMINAL_REQUEST_FAILED: The shell request was rejected"),
                    "TERMINAL_REQUEST_FAILED", false, false);
        }
    }

    static boolean isTerminalOpen(ServerPlayer player, ComputerBlockEntity computer) {
        return WORKING_DIRECTORIES.containsKey(new SessionKey(player.getUUID(), computer.deviceId().value()));
    }

    public static void removeComputer(String deviceId) {
        WORKING_DIRECTORIES.keySet().removeIf(key -> key.deviceId().equals(deviceId));
    }

    @SubscribeEvent
    public static void playerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            WORKING_DIRECTORIES.keySet().removeIf(key -> key.playerId().equals(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        WORKING_DIRECTORIES.clear();
    }

    static ComputerBlockEntity computer(ServerPlayer player, long pos, String deviceId) {
        if (player.level() == null || !(player.level().getBlockEntity(BlockPos.of(pos))
                instanceof ComputerBlockEntity computer)
                || !computer.isDeviceLoaded() || !computer.deviceId().value().equals(deviceId)
                || computer.getBlockPos().asLong() != pos || !withinInteractionDistance(player, computer.getBlockPos())) {
            return null;
        }
        return computer;
    }

    private static boolean withinInteractionDistance(ServerPlayer player, BlockPos pos) {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                <= MAX_INTERACTION_DISTANCE_SQR;
    }

    private static void send(ServerPlayer player, ComputerBlockEntity computer, String code, boolean success) {
        String diagnostic = computer.diagnostic();
        List<String> programs = List.of();
        long revision = -1;
        boolean readable = true;
        try {
            programs = computer.programIds();
            revision = computer.programRevision();
        } catch (RuntimeException error) {
            readable = false;
            diagnostic = "PROGRAM_STORAGE_FAILURE";
            success = false;
        }
        String selected = computer.programReference().map(reference -> reference.programId().value()).orElse("");
        ComputerTerminalSyncPayload payload = new ComputerTerminalSyncPayload(computer.getBlockPos().asLong(),
                computer.deviceId().value(), computer.lifecycleState().name(), truncate(diagnostic, 256),
                computer.energyStored(), computer.energyCapacity(), computer.hardware().cpuInstructionBudget(),
                computer.hardware().ramCapacityBytes(), computer.hardware().storageCapacityBytes(), selected, revision,
                readable && computer.canEditEditor(player), programs, computer.lifecycle().output().recent(32),
                truncate(code, 128), success);
        PacketDistributor.sendToPlayer(player, payload);
    }

    private static void sendShell(ServerPlayer player, ComputerBlockEntity computer, String workingDirectory,
                                  long storageUsed, long storageQuota, List<String> output, String code,
                                  boolean success, boolean clearScreen) {
        sendShell(player, computer.getBlockPos().asLong(), computer.deviceId().value(), workingDirectory, storageUsed,
                storageQuota, output, code, success, clearScreen);
    }

    private static void sendShell(ServerPlayer player, long pos, String deviceId, String workingDirectory,
                                  long storageUsed, long storageQuota, List<String> output, String code,
                                  boolean success, boolean clearScreen) {
        ComputerShellSyncPayload payload = new ComputerShellSyncPayload(pos, deviceId, workingDirectory, storageUsed,
                storageQuota, output, truncate(code, 128), success, clearScreen);
        PacketDistributor.sendToPlayer(player, payload);
    }

    private static void reject(ServerPlayer player, ComputerTerminalRequestPayload request, String code, String message) {
        ComputerTerminalSyncPayload payload = new ComputerTerminalSyncPayload(request.pos(), request.deviceId(),
                ComputerLifecycleState.ERROR.name(), message, 0, 0, 0, 0, 0, "", request.expectedRevision(), false,
                List.of(), List.of(message), code, false);
        PacketDistributor.sendToPlayer(player, payload);
    }

    private static String truncate(String value, int maximum) {
        if (value == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(Math.min(value.length(), maximum));
        for (int index = 0; index < value.length() && result.length() < maximum; index++) {
            char character = value.charAt(index);
            result.append(Character.isISOControl(character) ? ' ' : character);
        }
        return result.toString();
    }

    private record SessionKey(UUID playerId, String deviceId) {
    }
}
