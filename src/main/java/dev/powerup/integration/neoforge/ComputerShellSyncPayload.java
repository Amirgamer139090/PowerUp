package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ComputerShellSyncPayload(long pos, String deviceId, String workingDirectory, long storageUsedBytes,
                                       long storageQuotaBytes, List<String> output, String code, boolean success,
                                       boolean clearScreen) implements CustomPacketPayload {
    public static final Type<ComputerShellSyncPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "computer_shell_sync"));
    public static final StreamCodec<FriendlyByteBuf, ComputerShellSyncPayload> STREAM_CODEC = StreamCodec.of(
            ComputerShellSyncPayload::write, ComputerShellSyncPayload::read);

    public ComputerShellSyncPayload {
        ComputerTerminalWire.requireText(deviceId, ComputerTerminalWire.MAX_ID_CHARS, "device id");
        ComputerTerminalWire.requireText(workingDirectory, 160, "working directory");
        ComputerTerminalWire.requireText(code, 128, "code");
        ComputerTerminalWire.requireList(output, ComputerTerminalWire.MAX_OUTPUT_LINES, "output");
        if (deviceId.isBlank() || workingDirectory.isBlank() || storageUsedBytes < 0 || storageQuotaBytes < 0
                || storageUsedBytes > storageQuotaBytes) {
            throw new IllegalArgumentException("Invalid computer shell sync payload");
        }
        output = List.copyOf(output);
    }

    private static void write(FriendlyByteBuf output, ComputerShellSyncPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeUtf(payload.workingDirectory, 160);
        output.writeLong(payload.storageUsedBytes);
        output.writeLong(payload.storageQuotaBytes);
        ComputerTerminalWire.writeStrings(output, payload.output);
        output.writeUtf(payload.code, 128);
        output.writeBoolean(payload.success);
        output.writeBoolean(payload.clearScreen);
    }

    private static ComputerShellSyncPayload read(FriendlyByteBuf input) {
        return new ComputerShellSyncPayload(input.readLong(), input.readUtf(ComputerTerminalWire.MAX_ID_CHARS),
                input.readUtf(160), input.readLong(), input.readLong(),
                ComputerTerminalWire.readStrings(input, ComputerTerminalWire.MAX_OUTPUT_LINES), input.readUtf(128),
                input.readBoolean(), input.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
