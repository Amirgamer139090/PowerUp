package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.computer.SourceEditorLimits;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SourceEditorRequestPayload(long pos, String deviceId, byte action, String path, String newPath,
                                         String source, long sourceRevision, long programRevision)
        implements CustomPacketPayload {
    public static final byte OPEN = 0;
    public static final byte SAVE = 1;
    public static final byte COMPILE = 2;
    public static final byte RUN = 3;
    public static final byte STOP = 4;
    public static final byte RELOAD = 5;
    public static final byte CREATE = 6;
    public static final byte RENAME = 7;
    public static final byte DELETE = 8;
    public static final byte REFRESH = 9;
    public static final byte CLOSE = 10;
    public static final Type<SourceEditorRequestPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "computer_source_request"));
    public static final StreamCodec<FriendlyByteBuf, SourceEditorRequestPayload> STREAM_CODEC = StreamCodec.of(
            SourceEditorRequestPayload::write, SourceEditorRequestPayload::read);

    public SourceEditorRequestPayload {
        ComputerTerminalWire.requireText(deviceId, ComputerTerminalWire.MAX_ID_CHARS, "device id");
        ComputerTerminalWire.requireText(path, 160, "source path");
        ComputerTerminalWire.requireText(newPath, 160, "destination path");
        ComputerTerminalWire.requireText(source, SourceEditorLimits.MAX_SOURCE_CHARS, "source");
        if (deviceId.isBlank() || action < OPEN || action > CLOSE || sourceRevision < -1 || programRevision < -1) {
            throw new IllegalArgumentException("Invalid source editor request");
        }
        if (action != SAVE && action != CREATE && !source.isEmpty() || action != RENAME && !newPath.isEmpty()) {
            throw new IllegalArgumentException("Unexpected source editor field");
        }
        if (action == SAVE || action == CREATE) {
            SourceEditorLimits.validateSource(source);
        }
        if (action != OPEN && action != REFRESH && action != STOP && action != CLOSE && path.isBlank()) {
            throw new IllegalArgumentException("Source path is required");
        }
    }

    private static void write(FriendlyByteBuf output, SourceEditorRequestPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeByte(payload.action);
        output.writeUtf(payload.path, 160);
        output.writeUtf(payload.newPath, 160);
        output.writeUtf(payload.source, SourceEditorLimits.MAX_SOURCE_CHARS);
        output.writeLong(payload.sourceRevision);
        output.writeLong(payload.programRevision);
    }

    private static SourceEditorRequestPayload read(FriendlyByteBuf input) {
        return new SourceEditorRequestPayload(input.readLong(), input.readUtf(ComputerTerminalWire.MAX_ID_CHARS),
                input.readByte(), input.readUtf(160), input.readUtf(160),
                input.readUtf(SourceEditorLimits.MAX_SOURCE_CHARS), input.readLong(), input.readLong());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
