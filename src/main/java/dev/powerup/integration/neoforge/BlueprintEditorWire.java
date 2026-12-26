package dev.powerup.integration.neoforge;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.blueprint.editor.BlueprintEditorLimits;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;

final class BlueprintEditorWire {
    static final int MAX_GRAPH_BYTES = BlueprintEditorLimits.defaults().maxGraphBytes();
    static final int MAX_DIAGNOSTICS = 16;
    static final int MAX_CODE_CHARS = 128;
    static final int MAX_MESSAGE_CHARS = 256;
    static final int MAX_CONTEXT_CHARS = 256;

    private BlueprintEditorWire() {
    }

    static void writeGraph(FriendlyByteBuf output, byte[] graph) {
        if (graph == null || graph.length > MAX_GRAPH_BYTES) {
            throw new IllegalArgumentException("Blueprint graph payload exceeds its limit");
        }
        output.writeByteArray(graph);
    }

    static byte[] readGraph(FriendlyByteBuf input) {
        return input.readByteArray(MAX_GRAPH_BYTES);
    }

    static void writeDiagnostics(FriendlyByteBuf output, List<BlueprintDiagnostic> diagnostics) {
        if (diagnostics.size() > MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many Blueprint editor diagnostics");
        }
        output.writeByte(diagnostics.size());
        for (BlueprintDiagnostic diagnostic : diagnostics) {
            output.writeUtf(truncate(diagnostic.code(), MAX_CODE_CHARS), MAX_CODE_CHARS);
            output.writeUtf(truncate(diagnostic.message(), MAX_MESSAGE_CHARS), MAX_MESSAGE_CHARS);
            output.writeUtf(truncate(diagnostic.context(), MAX_CONTEXT_CHARS), MAX_CONTEXT_CHARS);
        }
    }

    static List<BlueprintDiagnostic> readDiagnostics(FriendlyByteBuf input) {
        int count = input.readUnsignedByte();
        if (count > MAX_DIAGNOSTICS) {
            throw new IllegalArgumentException("Too many Blueprint editor diagnostics");
        }
        List<BlueprintDiagnostic> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            result.add(new BlueprintDiagnostic(input.readUtf(MAX_CODE_CHARS), input.readUtf(MAX_MESSAGE_CHARS),
                    input.readUtf(MAX_CONTEXT_CHARS)));
        }
        return List.copyOf(result);
    }

    static String truncate(String value, int maximum) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return value.length() <= maximum ? value : value.substring(0, maximum);
    }
}
