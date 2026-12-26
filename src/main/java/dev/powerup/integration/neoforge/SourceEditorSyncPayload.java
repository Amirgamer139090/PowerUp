package dev.powerup.integration.neoforge;

import dev.powerup.PowerUpMod;
import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.computer.SourceEditorLimits;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SourceEditorSyncPayload(long pos, String deviceId, String selectedPath, List<String> files,
                                      boolean sourceIncluded, String source, long sourceRevision, long programRevision,
                                      String state, String diagnostic, List<SourceDiagnostic> diagnostics,
                                      List<String> output, String code, boolean success, long energy,
                                      long energyCapacity, boolean writable) implements CustomPacketPayload {
    public static final Type<SourceEditorSyncPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID, "computer_source_sync"));
    public static final StreamCodec<FriendlyByteBuf, SourceEditorSyncPayload> STREAM_CODEC = StreamCodec.of(
            SourceEditorSyncPayload::write, SourceEditorSyncPayload::read);

    public SourceEditorSyncPayload {
        ComputerTerminalWire.requireText(deviceId, ComputerTerminalWire.MAX_ID_CHARS, "device id");
        ComputerTerminalWire.requireText(selectedPath, 160, "selected source");
        ComputerTerminalWire.requireText(source, SourceEditorLimits.MAX_SOURCE_CHARS, "source");
        ComputerTerminalWire.requireText(state, 32, "state");
        ComputerTerminalWire.requireText(diagnostic, 512, "diagnostic");
        ComputerTerminalWire.requireText(code, 128, "code");
        ComputerTerminalWire.requireList(files, SourceEditorLimits.MAX_FILES, "source files");
        ComputerTerminalWire.requireList(output, SourceEditorLimits.MAX_OUTPUT_LINES, "output");
        if (diagnostics == null || diagnostics.size() > SourceEditorLimits.MAX_DIAGNOSTICS || deviceId.isBlank()
                || state.isBlank() || sourceRevision < -1 || programRevision < -1 || energy < 0
                || energyCapacity < energy || !sourceIncluded && !source.isEmpty()) {
            throw new IllegalArgumentException("Invalid source editor sync payload");
        }
        if (sourceIncluded) {
            SourceEditorLimits.validateSource(source);
        }
        for (String file : files) {
            ComputerTerminalWire.requireText(file, 160, "source file");
        }
        for (String line : output) {
            ComputerTerminalWire.requireText(line, SourceEditorLimits.MAX_LINE_CHARS, "output");
        }
        for (SourceDiagnostic item : diagnostics) {
            if (item == null) {
                throw new IllegalArgumentException("Invalid source diagnostic");
            }
            ComputerTerminalWire.requireText(item.stage().name(), 32, "diagnostic stage");
            ComputerTerminalWire.requireText(item.code(), 128, "diagnostic code");
            ComputerTerminalWire.requireText(item.message(), 512, "diagnostic message");
        }
        files = List.copyOf(files);
        diagnostics = List.copyOf(diagnostics);
        output = List.copyOf(output);
    }

    private static void write(FriendlyByteBuf output, SourceEditorSyncPayload payload) {
        output.writeLong(payload.pos);
        output.writeUtf(payload.deviceId, ComputerTerminalWire.MAX_ID_CHARS);
        output.writeUtf(payload.selectedPath, 160);
        ComputerTerminalWire.writeStrings(output, payload.files);
        output.writeBoolean(payload.sourceIncluded);
        output.writeUtf(payload.source, SourceEditorLimits.MAX_SOURCE_CHARS);
        output.writeLong(payload.sourceRevision);
        output.writeLong(payload.programRevision);
        output.writeUtf(payload.state, 32);
        output.writeUtf(payload.diagnostic, 512);
        output.writeByte(payload.diagnostics.size());
        for (SourceDiagnostic diagnostic : payload.diagnostics) {
            output.writeUtf(diagnostic.stage().name(), 32);
            output.writeUtf(diagnostic.code(), 128);
            output.writeUtf(diagnostic.message(), 512);
            output.writeInt(diagnostic.line());
            output.writeInt(diagnostic.column());
            output.writeInt(diagnostic.offset());
        }
        ComputerTerminalWire.writeStrings(output, payload.output);
        output.writeUtf(payload.code, 128);
        output.writeBoolean(payload.success);
        output.writeLong(payload.energy);
        output.writeLong(payload.energyCapacity);
        output.writeBoolean(payload.writable);
    }

    private static SourceEditorSyncPayload read(FriendlyByteBuf input) {
        long pos = input.readLong();
        String deviceId = input.readUtf(ComputerTerminalWire.MAX_ID_CHARS);
        String selectedPath = input.readUtf(160);
        List<String> files = ComputerTerminalWire.readStrings(input, SourceEditorLimits.MAX_FILES);
        boolean sourceIncluded = input.readBoolean();
        String source = input.readUtf(SourceEditorLimits.MAX_SOURCE_CHARS);
        long sourceRevision = input.readLong();
        long programRevision = input.readLong();
        String state = input.readUtf(32);
        String diagnostic = input.readUtf(512);
        int diagnosticCount = input.readUnsignedByte();
        if (diagnosticCount > SourceEditorLimits.MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many source diagnostics");
        }
        List<SourceDiagnostic> diagnostics = new ArrayList<>(diagnosticCount);
        for (int index = 0; index < diagnosticCount; index++) {
            SourceDiagnostic.Stage stage = SourceDiagnostic.Stage.valueOf(input.readUtf(32));
            String code = input.readUtf(128);
            String message = input.readUtf(512);
            diagnostics.add(new SourceDiagnostic(stage, code, message, input.readInt(), input.readInt(), input.readInt()));
        }
        List<String> output = ComputerTerminalWire.readStrings(input, SourceEditorLimits.MAX_OUTPUT_LINES);
        return new SourceEditorSyncPayload(pos, deviceId, selectedPath, files, sourceIncluded, source, sourceRevision,
                programRevision, state, diagnostic, diagnostics, output, input.readUtf(128), input.readBoolean(),
                input.readLong(), input.readLong(), input.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
