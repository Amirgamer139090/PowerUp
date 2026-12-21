package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record BlueprintEditorRequestPayload(long pos, String deviceId, long expectedRevision, String programName,
                                            byte action, byte[] graphBytes) implements CustomPacketPayload {
    public static final byte SAVE = 0;
    public static final byte COMPILE = 1;
    public static final byte RESET = 2;
    public static final byte RELOAD = 3;
    public static final byte CLOSE = 4;
    public static final Type<BlueprintEditorRequestPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "blueprint_editor_request"));
    public static final StreamCodec<FriendlyByteBuf, BlueprintEditorRequestPayload> STREAM_CODEC = StreamCodec.of(
            BlueprintEditorRequestPayload::write, BlueprintEditorRequestPayload::read);

    public BlueprintEditorRequestPayload {
        if (deviceId == null || deviceId.isBlank() || deviceId.length() > 64 || expectedRevision < 0
                || programName == null || programName.length() > 128 || action < SAVE || action > CLOSE
                || graphBytes == null || graphBytes.length > BlueprintEditorWire.MAX_GRAPH_BYTES) {
            throw new IllegalArgumentException("Invalid Blueprint editor request payload");
        }
        graphBytes = graphBytes.clone();
    }

    private static void write(FriendlyByteBuf output, BlueprintEditorRequestPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, 64);
        output.writeLong(payload.expectedRevision);
        output.writeUtf(payload.programName, 128);
        output.writeByte(payload.action);
        BlueprintEditorWire.writeGraph(output, payload.graphBytes);
    }

    private static BlueprintEditorRequestPayload read(FriendlyByteBuf input) {
        return new BlueprintEditorRequestPayload(input.readLong(), input.readUtf(64), input.readLong(),
                input.readUtf(128), input.readByte(), BlueprintEditorWire.readGraph(input));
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
