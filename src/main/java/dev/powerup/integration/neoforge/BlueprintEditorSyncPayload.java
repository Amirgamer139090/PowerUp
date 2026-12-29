package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.blueprint.BlueprintDiagnostic;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record BlueprintEditorSyncPayload(long pos, String deviceId, String graphId, long revision,
                                         String programName, byte[] graphBytes, boolean success, boolean writable,
                                         String code, List<BlueprintDiagnostic> diagnostics) implements CustomPacketPayload {
    public static final Type<BlueprintEditorSyncPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "blueprint_editor_sync"));
    public static final StreamCodec<FriendlyByteBuf, BlueprintEditorSyncPayload> STREAM_CODEC = StreamCodec.of(
            BlueprintEditorSyncPayload::write, BlueprintEditorSyncPayload::read);

    public BlueprintEditorSyncPayload {
        if (revision < 0 || deviceId == null || deviceId.isBlank() || deviceId.length() > 64
                || graphId == null || graphId.isBlank() || graphId.length() > 64 || programName == null
                || programName.length() > 128 || code == null || code.length() > 128 || graphBytes == null
                || graphBytes.length > BlueprintEditorWire.MAX_GRAPH_BYTES || diagnostics == null
                || diagnostics.size() > BlueprintEditorWire.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Invalid Blueprint editor sync payload");
        }
        graphBytes = graphBytes.clone();
        diagnostics = List.copyOf(diagnostics);
    }

    private static void write(FriendlyByteBuf output, BlueprintEditorSyncPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, 64);
        output.writeUtf(payload.graphId, 64);
        output.writeLong(payload.revision);
        output.writeUtf(payload.programName, 128);
        BlueprintEditorWire.writeGraph(output, payload.graphBytes);
        output.writeBoolean(payload.success);
        output.writeBoolean(payload.writable);
        output.writeUtf(payload.code, 128);
        BlueprintEditorWire.writeDiagnostics(output, payload.diagnostics);
    }

    private static BlueprintEditorSyncPayload read(FriendlyByteBuf input) {
        long pos = input.readLong();
        String deviceId = input.readUtf(64);
        String graphId = input.readUtf(64);
        long revision = input.readLong();
        String programName = input.readUtf(128);
        byte[] graph = BlueprintEditorWire.readGraph(input);
        boolean success = input.readBoolean();
        boolean writable = input.readBoolean();
        String code = input.readUtf(128);
        List<BlueprintDiagnostic> diagnostics = BlueprintEditorWire.readDiagnostics(input);
        return new BlueprintEditorSyncPayload(pos, deviceId, graphId, revision, programName, graph, success, writable,
                code, diagnostics);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    @Override
    public byte[] graphBytes() {
        return graphBytes.clone();
    }
}
