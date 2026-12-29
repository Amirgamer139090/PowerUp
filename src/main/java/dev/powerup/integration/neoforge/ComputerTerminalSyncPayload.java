package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record ComputerTerminalSyncPayload(long pos, String deviceId, String state, String diagnostic, long energy,
                                          long energyCapacity, long cpuInstructionBudget, long ramCapacityBytes,
                                          long storageCapacityBytes, String selectedProgram, long programRevision,
                                          boolean writable, List<String> programs, List<String> output, String code,
                                          boolean success) implements CustomPacketPayload {
    public static final Type<ComputerTerminalSyncPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "computer_terminal_sync"));
    public static final StreamCodec<FriendlyByteBuf, ComputerTerminalSyncPayload> STREAM_CODEC = StreamCodec.of(
            ComputerTerminalSyncPayload::write, ComputerTerminalSyncPayload::read);

    public ComputerTerminalSyncPayload {
        ComputerTerminalWire.requireText(deviceId, ComputerTerminalWire.MAX_ID_CHARS, "device id");
        ComputerTerminalWire.requireText(state, 32, "state");
        ComputerTerminalWire.requireText(diagnostic, ComputerTerminalWire.MAX_TEXT_CHARS, "diagnostic");
        ComputerTerminalWire.requireText(selectedProgram, ComputerTerminalWire.MAX_ID_CHARS, "selected program");
        ComputerTerminalWire.requireText(code, 128, "code");
        ComputerTerminalWire.requireList(programs, ComputerTerminalWire.MAX_PROGRAMS, "programs");
        ComputerTerminalWire.requireList(output, ComputerTerminalWire.MAX_OUTPUT_LINES, "output");
        if (deviceId.isBlank() || state.isBlank() || energy < 0 || energyCapacity < 0 || cpuInstructionBudget < 0
                || ramCapacityBytes < 0 || storageCapacityBytes < 0 || programRevision < -1) {
            throw new IllegalArgumentException("Invalid computer terminal sync payload");
        }
        programs = List.copyOf(programs);
        output = List.copyOf(output);
    }

    private static void write(FriendlyByteBuf output, ComputerTerminalSyncPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeUtf(payload.state, 32);
        output.writeUtf(payload.diagnostic, ComputerTerminalWire.MAX_TEXT_CHARS);
        output.writeLong(payload.energy);
        output.writeLong(payload.energyCapacity);
        output.writeLong(payload.cpuInstructionBudget);
        output.writeLong(payload.ramCapacityBytes);
        output.writeLong(payload.storageCapacityBytes);
        output.writeUtf(payload.selectedProgram, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeLong(payload.programRevision);
        output.writeBoolean(payload.writable);
        ComputerTerminalWire.writeStrings(output, payload.programs);
        ComputerTerminalWire.writeStrings(output, payload.output);
        output.writeUtf(payload.code, 128);
        output.writeBoolean(payload.success);
    }

    private static ComputerTerminalSyncPayload read(FriendlyByteBuf input) {
        return new ComputerTerminalSyncPayload(input.readLong(), input.readUtf(ComputerTerminalWire.MAX_ID_CHARS),
                input.readUtf(32), input.readUtf(ComputerTerminalWire.MAX_TEXT_CHARS), input.readLong(), input.readLong(),
                input.readLong(), input.readLong(), input.readLong(),
                input.readUtf(ComputerTerminalWire.MAX_ID_CHARS), input.readLong(), input.readBoolean(),
                ComputerTerminalWire.readStrings(input, ComputerTerminalWire.MAX_PROGRAMS),
                ComputerTerminalWire.readStrings(input, ComputerTerminalWire.MAX_OUTPUT_LINES), input.readUtf(128),
                input.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
