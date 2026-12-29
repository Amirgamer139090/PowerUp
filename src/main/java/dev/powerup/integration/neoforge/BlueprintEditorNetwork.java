package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.editor.BlueprintEditorServiceResult;
import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.blueprint.editor.BlueprintGraphSnapshot;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcModule;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = PowerUpMod.MOD_ID)
public final class BlueprintEditorNetwork {
    private static final double MAX_INTERACTION_DISTANCE_SQR = 36.0;

    private BlueprintEditorNetwork() {
    }

    @SubscribeEvent
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(BlueprintEditorRequestPayload.TYPE, BlueprintEditorRequestPayload.STREAM_CODEC,
                BlueprintEditorNetwork::handleRequest);
        registrar.playToClient(BlueprintEditorSyncPayload.TYPE, BlueprintEditorSyncPayload.STREAM_CODEC);
    }

    public static void open(ServerPlayer player, ComputerBlockEntity computer) {
        BlueprintEditorSessions.Session session = BlueprintEditorSessions.open(player, computer);
        computer.claimEditorOwner(player);
        final BlueprintEditorServiceResult result;
        try {
            result = computer.blueprintEditorService().open(session.graphId());
        } catch (RuntimeException error) {
            BlueprintEditorSyncPayload response = new BlueprintEditorSyncPayload(computer.getBlockPos().asLong(),
                    computer.deviceId().value(), session.graphId(), 0, "", new byte[0], false, false, "OPEN_FAILED",
                    List.of(new BlueprintDiagnostic("OPEN_FAILED", "Blueprint editor could not be opened",
                            error.getClass().getSimpleName())));
            BlueprintEditorSessions.close(player);
            sendRaw(player, response);
            return;
        }
        if (!result.isSuccess()) {
            BlueprintEditorSessions.close(player);
            send(player, computer, session.graphId(), result);
            return;
        }
        BlueprintEditorSessions.revision(player, result.snapshot().revision());
        send(player, computer, session.graphId(), result);
    }

    private static void handleRequest(BlueprintEditorRequestPayload payload, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer player)) {
            return;
        }
        if (payload.action() == BlueprintEditorRequestPayload.CLOSE) {
            BlueprintEditorSessions.close(player);
            return;
        }
        BlueprintEditorSessions.Session session = BlueprintEditorSessions.get(player);
        if (session == null || session.pos() != payload.pos() || !session.deviceId().equals(payload.deviceId())) {
            reject(player, session, payload, "EDITOR_SESSION_INVALID", "Blueprint editor session is not active");
            return;
        }
        if (player.level() == null || !(player.level().getBlockEntity(BlockPos.of(payload.pos()))
                instanceof ComputerBlockEntity computer)
                || !computer.isDeviceLoaded() || !computer.deviceId().value().equals(payload.deviceId())
                || computer.getBlockPos().asLong() != payload.pos()
                || !withinInteractionDistance(player, computer.getBlockPos())) {
            reject(player, session, payload, "EDITOR_COMPUTER_UNAVAILABLE", "Computer is unavailable or out of range");
            return;
        }
        if ((payload.action() == BlueprintEditorRequestPayload.SAVE
                || payload.action() == BlueprintEditorRequestPayload.COMPILE
                || payload.action() == BlueprintEditorRequestPayload.RESET) && !computer.canEditEditor(player)) {
            reject(player, session, payload, "EDITOR_UNAUTHORIZED", "Only the computer editor owner can modify it");
            return;
        }
        if (payload.action() == BlueprintEditorRequestPayload.RELOAD) {
            try {
                BlueprintEditorServiceResult result = computer.blueprintEditorService().open(session.graphId());
                BlueprintEditorSessions.revision(player, result.snapshot().revision());
                send(player, computer, session.graphId(), result);
            } catch (RuntimeException error) {
                reject(player, session, payload, "OPEN_FAILED", "Blueprint graph could not be reloaded");
            }
            return;
        }
        if (payload.expectedRevision() != session.revision()) {
            BlueprintEditorServiceResult current = computer.blueprintEditorService().open(session.graphId());
            BlueprintEditorSessions.revision(player, current.snapshot().revision());
            send(player, computer, session.graphId(),
                    BlueprintEditorServiceResult.failure(
                    BlueprintEditorNetworkCodes.STALE_REVISION, current.snapshot(), List.of(new BlueprintDiagnostic(
                            BlueprintEditorNetworkCodes.STALE_REVISION, "Blueprint graph revision is stale",
                            "reload the editor before saving"))));
            return;
        }
        try {
            BlueprintEditorServiceResult result;
            if (payload.action() == BlueprintEditorRequestPayload.RESET) {
                result = computer.blueprintEditorService().reset(session.graphId(), payload.expectedRevision());
            } else {
                result = computer.blueprintEditorService().update(session.graphId(), payload.expectedRevision(),
                        payload.graphBytes(), payload.programName(),
                        payload.action() == BlueprintEditorRequestPayload.COMPILE);
                if (result.isSuccess() && result.moduleOrEmpty().isPresent()) {
                    installCompiledProgram(computer, result);
                }
            }
            if (result.isSuccess() && (payload.action() == BlueprintEditorRequestPayload.SAVE
                    || payload.action() == BlueprintEditorRequestPayload.COMPILE
                    || payload.action() == BlueprintEditorRequestPayload.RESET)) {
                computer.setChanged();
            }
            BlueprintEditorSessions.revision(player, result.snapshot().revision());
            send(player, computer, session.graphId(), result);
        } catch (RuntimeException error) {
            BlueprintEditorServiceResult current = computer.blueprintEditorService().open(session.graphId());
            BlueprintEditorSessions.revision(player, current.snapshot().revision());
            send(player, computer, session.graphId(),
                    BlueprintEditorServiceResult.failure(
                    BlueprintEditorNetworkCodes.REQUEST_FAILED, current.snapshot(), List.of(new BlueprintDiagnostic(
                            BlueprintEditorNetworkCodes.REQUEST_FAILED, "Blueprint editor request failed",
                            error.getClass().getSimpleName()))));
        }
    }

    private static void installCompiledProgram(ComputerBlockEntity computer, BlueprintEditorServiceResult result) {
        PbcModule module = result.moduleOrEmpty().orElseThrow();
        long revision = result.snapshot().revision();
        ProgramId programId = BlueprintEditorIds.programId(computer.deviceId(), revision);
        computer.installProgram(ComputerProgramReference.forModule(programId, module), module);
    }

    private static boolean withinInteractionDistance(ServerPlayer player, BlockPos pos) {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
                <= MAX_INTERACTION_DISTANCE_SQR;
    }

    private static void reject(ServerPlayer player, BlueprintEditorSessions.Session session,
                               BlueprintEditorRequestPayload payload, String code, String message) {
        String graphId = session == null ? payload.deviceId() : session.graphId();
        BlueprintDiagnostic diagnostic = new BlueprintDiagnostic(code, message, "blueprint-editor");
        BlueprintEditorSyncPayload response = new BlueprintEditorSyncPayload(payload.pos(), payload.deviceId(), graphId,
                payload.expectedRevision(), "", new byte[0], false, false, code, List.of(diagnostic));
        sendRaw(player, response);
    }

    private static void send(ServerPlayer player, ComputerBlockEntity computer, String graphId,
                             BlueprintEditorServiceResult result) {
        BlueprintGraphSnapshot snapshot = result.snapshot();
        byte[] graph;
        List<BlueprintDiagnostic> diagnostics = boundedDiagnostics(result.diagnostics());
        try {
            graph = BlueprintGraphCodec.encode(snapshot.graph());
        } catch (RuntimeException error) {
            graph = new byte[0];
            diagnostics = List.of(new BlueprintDiagnostic(BlueprintEditorNetworkCodes.SYNC_FAILED,
                    "Blueprint graph could not be synchronized", error.getClass().getSimpleName()));
        }
        boolean success = result.isSuccess() && graph.length > 0;
        BlueprintEditorSyncPayload payload = new BlueprintEditorSyncPayload(computer.getBlockPos().asLong(),
                computer.deviceId().value(), graphId, snapshot.revision(),
                BlueprintEditorWire.truncate(snapshot.programName(), 128), graph, success,
                computer.canEditEditor(player), BlueprintEditorWire.truncate(result.code(), 128), diagnostics);
        sendRaw(player, payload);
    }

    private static void sendRaw(ServerPlayer player, BlueprintEditorSyncPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }

    private static List<BlueprintDiagnostic> boundedDiagnostics(List<BlueprintDiagnostic> diagnostics) {
        if (diagnostics.size() <= BlueprintEditorWire.MAX_DIAGNOSTICS) {
            return diagnostics;
        }
        return new ArrayList<>(diagnostics.subList(0, BlueprintEditorWire.MAX_DIAGNOSTICS));
    }
}

final class BlueprintEditorNetworkCodes {
    static final String STALE_REVISION = "BLUEPRINT_EDITOR_STALE_REVISION";
    static final String REQUEST_FAILED = "BLUEPRINT_EDITOR_REQUEST_FAILED";
    static final String SYNC_FAILED = "BLUEPRINT_EDITOR_SYNC_FAILED";

    private BlueprintEditorNetworkCodes() {
    }
}
