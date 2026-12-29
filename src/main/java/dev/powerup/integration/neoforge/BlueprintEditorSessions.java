package dev.powerup.integration.neoforge;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

final class BlueprintEditorSessions {
    private static final Map<MinecraftServer, Map<UUID, Session>> SESSIONS = new HashMap<>();

    private BlueprintEditorSessions() {
    }

    static synchronized Session open(ServerPlayer player, ComputerBlockEntity computer) {
        Session session = new Session(player.getUUID(), computer.deviceId().value(), computer.getBlockPos().asLong(),
                BlueprintEditorIds.graphId(computer.deviceId()), -1);
        sessions(player.level().getServer()).put(session.playerId(), session);
        return session;
    }

    static synchronized Session get(ServerPlayer player) {
        Map<UUID, Session> serverSessions = SESSIONS.get(player.level().getServer());
        return serverSessions == null ? null : serverSessions.get(player.getUUID());
    }

    static synchronized void revision(ServerPlayer player, long revision) {
        Session session = get(player);
        if (session != null) {
            sessions(player.level().getServer()).put(session.playerId(), session.withRevision(revision));
        }
    }

    static synchronized void close(ServerPlayer player) {
        Map<UUID, Session> serverSessions = SESSIONS.get(player.level().getServer());
        if (serverSessions != null) {
            serverSessions.remove(player.getUUID());
            if (serverSessions.isEmpty()) {
                SESSIONS.remove(player.level().getServer());
            }
        }
    }

    static synchronized void removeComputer(MinecraftServer server, String deviceId) {
        Map<UUID, Session> serverSessions = SESSIONS.get(server);
        if (serverSessions == null) {
            return;
        }
        serverSessions.values().removeIf(session -> session.deviceId().equals(deviceId));
        if (serverSessions.isEmpty()) {
            SESSIONS.remove(server);
        }
    }

    static synchronized void shutdown(MinecraftServer server) {
        SESSIONS.remove(server);
    }

    private static Map<UUID, Session> sessions(MinecraftServer server) {
        return SESSIONS.computeIfAbsent(server, ignored -> new HashMap<>());
    }

    record Session(UUID playerId, String deviceId, long pos, String graphId, long revision) {
        Session withRevision(long newRevision) {
            return new Session(playerId, deviceId, pos, graphId, newRevision);
        }
    }
}
