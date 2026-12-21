package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ComputerTerminalRequestPayload(long pos, String deviceId, byte action, String programId,
                                             long expectedRevision) implements CustomPacketPayload {
    public static final byte RUN = 0;
    public static final byte STOP = 1;
    public static final byte RESTART = 2;
    public static final byte SELECT = 3;
    public static final byte REFRESH = 4;
    public static final byte CLOSE = 5;
    public static final byte BLUEPRINT = 6;
    public static final Type<ComputerTerminalRequestPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "computer_terminal_request"));
    public static final StreamCodec<FriendlyByteBuf, ComputerTerminalRequestPayload> STREAM_CODEC = StreamCodec.of(
            ComputerTerminalRequestPayload::write, ComputerTerminalRequestPayload::read);

    public ComputerTerminalRequestPayload {
        ComputerTerminalWire.requireText(deviceId, ComputerTerminalWire.MAX_ID_CHARS, "device id");
        if (deviceId.isBlank() || action < RUN || action > BLUEPRINT || expectedRevision < -1) {
            throw new IllegalArgumentException("Invalid computer terminal request");
        }
        ComputerTerminalWire.requireText(programId, ComputerTerminalWire.MAX_ID_CHARS, "program id");
    }

    private static void write(FriendlyByteBuf output, ComputerTerminalRequestPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeByte(payload.action);
        output.writeUtf(payload.programId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeLong(payload.expectedRevision);
    }

    private static ComputerTerminalRequestPayload read(FriendlyByteBuf input) {
        return new ComputerTerminalRequestPayload(input.readLong(), input.readUtf(ComputerTerminalWire.MAX_ID_CHARS),
                input.readByte(), input.readUtf(ComputerTerminalWire.MAX_ID_CHARS), input.readLong());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
