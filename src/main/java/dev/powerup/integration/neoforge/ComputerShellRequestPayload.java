package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.computer.ComputerShell;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ComputerShellRequestPayload(long pos, String deviceId, String command) implements CustomPacketPayload {
    public static final Type<ComputerShellRequestPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "computer_shell_request"));
    public static final StreamCodec<FriendlyByteBuf, ComputerShellRequestPayload> STREAM_CODEC = StreamCodec.of(
            ComputerShellRequestPayload::write, ComputerShellRequestPayload::read);

    public ComputerShellRequestPayload {
        ComputerTerminalWire.requireText(deviceId, ComputerTerminalWire.MAX_ID_CHARS, "device id");
        ComputerTerminalWire.requireText(command, ComputerShell.MAX_COMMAND_CHARS, "shell command");
        if (deviceId.isBlank()) {
            throw new IllegalArgumentException("Invalid computer shell request");
        }
    }

    private static void write(FriendlyByteBuf output, ComputerShellRequestPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeUtf(payload.command, ComputerShell.MAX_COMMAND_CHARS);
    }

    private static ComputerShellRequestPayload read(FriendlyByteBuf input) {
        return new ComputerShellRequestPayload(input.readLong(), input.readUtf(ComputerTerminalWire.MAX_ID_CHARS),
                input.readUtf(ComputerShell.MAX_COMMAND_CHARS));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
