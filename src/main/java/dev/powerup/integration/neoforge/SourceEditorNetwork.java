package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.computer.ComputerRuntimeResult;
import dev.powerup.runtime.computer.SourceCompilationResult;
import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.computer.SourceFileInfo;
import dev.powerup.runtime.storage.StorageException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
public final class SourceEditorNetwork {
    private static final int MAX_SESSIONS = 64;
    private static final Map<SessionKey, String> SESSIONS = new ConcurrentHashMap<>();

    private SourceEditorNetwork() {
    }

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(SourceEditorRequestPayload.TYPE, SourceEditorRequestPayload.STREAM_CODEC,
                SourceEditorNetwork::handleRequest);
        registrar.playToClient(SourceEditorSyncPayload.TYPE, SourceEditorSyncPayload.STREAM_CODEC);
    }

    public static void close(UUID playerId, String deviceId) {
        SESSIONS.remove(new SessionKey(playerId, deviceId));
    }

    public static void removeComputer(String deviceId) {
        SESSIONS.keySet().removeIf(key -> key.deviceId().equals(deviceId));
    }

    @SubscribeEvent
    public static void playerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            SESSIONS.keySet().removeIf(key -> key.playerId().equals(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void serverStopping(ServerStoppingEvent event) {
        SESSIONS.clear();
    }

    private static void handleRequest(SourceEditorRequestPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        SessionKey key = new SessionKey(player.getUUID(), payload.deviceId());
        if (payload.action() == SourceEditorRequestPayload.CLOSE) {
            SESSIONS.remove(key);
            return;
        }
        ComputerBlockEntity computer = ComputerTerminalNetwork.computer(player, payload.pos(), payload.deviceId());
        if (computer == null) {
            error(player, payload.pos(), payload.deviceId(), "SOURCE_COMPUTER_UNAVAILABLE",
                    "Computer is unavailable or out of range");
            return;
        }
        if (!ComputerTerminalNetwork.isTerminalOpen(player, computer) || !computer.canEditEditor(player)) {
            error(player, computer, "SOURCE_UNAUTHORIZED", "Open the terminal as the editor owner first");
            return;
        }
        if (payload.action() == SourceEditorRequestPayload.OPEN) {
            try {
                String selected = payload.path();
                if (selected.isEmpty()) {
                    List<SourceFileInfo> files = computer.sourcePrograms().list();
                    selected = files.isEmpty() ? "" : files.getFirst().path();
                }
                enter(key, selected);
                send(player, computer, selected, true, List.of(), "OK", true);
            } catch (StorageException error) {
                error(player, computer, error.code(), "The source request was rejected");
            } catch (RuntimeException error) {
                error(player, computer, "SOURCE_REQUEST_FAILED", "The source request was rejected");
            }
            return;
        }
        if (!SESSIONS.containsKey(key)) {
            error(player, computer, "SOURCE_SESSION_CLOSED", "Open the source editor first");
            return;
        }
        String selected = payload.path().isEmpty() ? SESSIONS.get(key) : payload.path();
        try {
            switch (payload.action()) {
                case SourceEditorRequestPayload.SAVE -> {
                    computer.sourcePrograms().save(selected, payload.source(), payload.sourceRevision());
                    computer.setChanged();
                    enter(key, selected);
                    send(player, computer, selected, false, List.of(), "OK", true);
                }
                case SourceEditorRequestPayload.CREATE -> {
                    computer.sourcePrograms().create(selected, payload.source());
                    computer.setChanged();
                    enter(key, selected);
                    send(player, computer, selected, true, List.of(), "OK", true);
                }
                case SourceEditorRequestPayload.RENAME -> {
                    SourceFileInfo renamed = computer.sourcePrograms().rename(selected, payload.newPath(),
                            payload.sourceRevision());
                    computer.setChanged();
                    enter(key, renamed.path());
                    send(player, computer, renamed.path(), true, List.of(), "OK", true);
                }
                case SourceEditorRequestPayload.DELETE -> {
                    computer.sourcePrograms().delete(selected, payload.sourceRevision());
                    computer.setChanged();
                    List<SourceFileInfo> remaining = computer.sourcePrograms().list();
                    String next = remaining.isEmpty() ? "" : remaining.getFirst().path();
                    enter(key, next);
                    send(player, computer, next, true, List.of(), "OK", true);
                }
                case SourceEditorRequestPayload.RELOAD -> {
                    enter(key, selected);
                    send(player, computer, selected, true, List.of(), "OK", true);
                }
                case SourceEditorRequestPayload.COMPILE -> {
                    SourceCompilationResult result = computer.compileSource(selected, payload.sourceRevision(),
                            payload.programRevision());
                    enter(key, selected);
                    send(player, computer, selected, false, result.diagnostics(),
                            result.success() ? "OK" : "COMPILATION_FAILED", result.success());
                }
                case SourceEditorRequestPayload.RUN -> {
                    ComputerRuntimeResult result = computer.runSource(selected, payload.programRevision());
                    enter(key, selected);
                    send(player, computer, selected, false, List.of(),
                            result.code() == null ? "OK" : result.code(), result.isSuccess());
                }
                case SourceEditorRequestPayload.STOP -> {
                    ComputerRuntimeResult result = computer.requestStop();
                    send(player, computer, selected, false, List.of(),
                            result.code() == null ? "OK" : result.code(), result.isSuccess());
                }
                case SourceEditorRequestPayload.REFRESH -> send(player, computer, selected, false, List.of(), "OK", true);
                default -> error(player, computer, "SOURCE_ACTION_INVALID", "Unsupported source editor action");
            }
        } catch (StorageException error) {
            error(player, computer, error.code(), "The source request was rejected");
        } catch (IllegalStateException error) {
            String code = "EXECUTION_ACTIVE".equals(error.getMessage()) ? "EXECUTION_ACTIVE" : "SOURCE_REQUEST_FAILED";
            error(player, computer, code, "The source request was rejected");
        } catch (RuntimeException error) {
            error(player, computer, "SOURCE_REQUEST_FAILED", "The source request was rejected");
        }
    }

    private static void enter(SessionKey key, String selected) {
        synchronized (SESSIONS) {
            if (SESSIONS.size() >= MAX_SESSIONS && !SESSIONS.containsKey(key)) {
                SessionKey eldest = SESSIONS.keySet().iterator().next();
                SESSIONS.remove(eldest);
            }
        }
        SESSIONS.put(key, selected);
    }

    private static void send(ServerPlayer player, ComputerBlockEntity computer, String selected,
                             boolean includeSource, List<SourceDiagnostic> diagnostics, String code, boolean success) {
        try {
            List<SourceFileInfo> infos = computer.sourcePrograms().list();
            SourceFileInfo selectedInfo = null;
            for (SourceFileInfo info : infos) {
                if (info.path().equals(selected)) {
                    selectedInfo = info;
                    break;
                }
            }
            if (!selected.isEmpty() && selectedInfo == null) {
                throw new StorageException("NOT_FOUND", "Source file does not exist");
            }
            List<String> files = new ArrayList<>();
            for (SourceFileInfo info : infos) {
                files.add(info.path());
            }
            String source = includeSource && selectedInfo != null ? computer.sourcePrograms().read(selected) : "";
            List<SourceDiagnostic> boundedDiagnostics = new ArrayList<>();
            for (SourceDiagnostic diagnostic : diagnostics) {
                boundedDiagnostics.add(new SourceDiagnostic(diagnostic.stage(), safe(diagnostic.code(), 128),
                        safe(diagnostic.message(), 512), diagnostic.line(), diagnostic.column(), diagnostic.offset()));
            }
            SourceEditorSyncPayload payload = new SourceEditorSyncPayload(computer.getBlockPos().asLong(),
                    computer.deviceId().value(), selected, files, includeSource && selectedInfo != null, source,
                    selectedInfo == null ? -1 : selectedInfo.revision(),
                    selectedInfo == null ? -1 : selectedInfo.compiledRevision(), computer.lifecycleState().name(),
                    safe(computer.diagnostic(), 512), boundedDiagnostics, computer.lifecycle().output().recent(32),
                    safe(code, 128), success, computer.energyStored(), computer.energyCapacity(),
                    computer.canEditEditor(player));
            PacketDistributor.sendToPlayer(player, payload);
        } catch (StorageException error) {
            error(player, computer, error.code(), "The source request was rejected");
        } catch (RuntimeException error) {
            error(player, computer, "SOURCE_SYNC_FAILED", "The source editor state could not be read");
        }
    }

    private static void error(ServerPlayer player, ComputerBlockEntity computer, String code, String message) {
        error(player, computer.getBlockPos().asLong(), computer.deviceId().value(), code, message);
    }

    private static void error(ServerPlayer player, long pos, String deviceId, String code, String message) {
        String safeMessage = safe(message, 512);
        SourceEditorSyncPayload payload = new SourceEditorSyncPayload(pos, deviceId, "", List.of(), false, "", -1, -1,
                "ERROR", safeMessage, List.of(), List.of(safeMessage), safe(code, 128), false, 0, 0, false);
        PacketDistributor.sendToPlayer(player, payload);
    }

    private static String safe(String value, int maximum) {
        if (value == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(Math.min(value.length(), maximum));
        for (int index = 0; index < value.length() && result.length() < maximum; index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character) && index + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(index + 1))) {
                if (result.length() + 2 > maximum) {
                    break;
                }
                result.append(character).append(value.charAt(++index));
            } else if (Character.isSurrogate(character)) {
                result.append('?');
            } else {
                result.append(Character.isISOControl(character) ? ' ' : character);
            }
        }
        return result.toString();
    }

    private record SessionKey(UUID playerId, String deviceId) {
    }
}
