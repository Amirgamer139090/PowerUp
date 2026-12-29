package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.SourceDiagnostic;
import dev.powerup.runtime.computer.SourceEditorLimits;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class SourceEditorProtocolTest {
    @Test
    void sourcePayloadsRoundTripUnicodeMultilineTextAndDiagnostics() {
        String source = "def main():\n    return \"😀\"\n";
        SourceEditorRequestPayload request = new SourceEditorRequestPayload(42L, "computer-test",
                SourceEditorRequestPayload.SAVE, "/programs/demo.pys", "", source, 2, 3);
        FriendlyByteBuf requestBuffer = new FriendlyByteBuf(Unpooled.buffer());
        SourceEditorRequestPayload.STREAM_CODEC.encode(requestBuffer, request);
        assertEquals(request, SourceEditorRequestPayload.STREAM_CODEC.decode(requestBuffer));
        assertEquals(0, requestBuffer.readableBytes());

        SourceDiagnostic diagnostic = new SourceDiagnostic(SourceDiagnostic.Stage.PARSER, "EXPECTED_EXPRESSION",
                "Expected an expression", 2, 5, 20);
        SourceEditorSyncPayload sync = new SourceEditorSyncPayload(42L, "computer-test", "/programs/demo.pys",
                List.of("/programs/demo.pys"), true, source, 2, 3, "READY", "", List.of(diagnostic),
                List.of("return=42"), "OK", true, 10, 100, true);
        FriendlyByteBuf syncBuffer = new FriendlyByteBuf(Unpooled.buffer());
        SourceEditorSyncPayload.STREAM_CODEC.encode(syncBuffer, sync);
        assertEquals(sync, SourceEditorSyncPayload.STREAM_CODEC.decode(syncBuffer));
        assertEquals(0, syncBuffer.readableBytes());
    }

    @Test
    void sourcePayloadsRejectInvalidActionsRevisionsAndUnboundedValues() {
        assertThrows(IllegalArgumentException.class, () -> new SourceEditorRequestPayload(0, "computer-test",
                (byte) 99, "", "", "", -1, -1));
        assertThrows(IllegalArgumentException.class, () -> new SourceEditorRequestPayload(0, "computer-test",
                SourceEditorRequestPayload.SAVE, "/programs/demo.pys", "", "x", -2, -1));
        assertThrows(IllegalArgumentException.class, () -> new SourceEditorRequestPayload(0, "computer-test",
                SourceEditorRequestPayload.SAVE, "/programs/demo.pys", "", "x".repeat(
                        SourceEditorLimits.MAX_SOURCE_CHARS + 1), 0, -1));
        assertThrows(IllegalArgumentException.class, () -> new SourceEditorSyncPayload(0, "computer-test", "",
                List.of(), false, "not empty", -1, -1, "OFF", "", List.of(), List.of(), "", false, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new SourceEditorSyncPayload(0, "computer-test", "",
                List.of(), false, "", -1, -1, "OFF", "", java.util.Collections.nCopies(33,
                        new SourceDiagnostic(SourceDiagnostic.Stage.LEXER, "X", "x", 1, 1, 0)), List.of(), "", false,
                0, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new SourceEditorSyncPayload(0, "computer-test", "",
                List.of(), false, "", -1, -1, "OFF", "", List.of(), List.of(), "", false, 2, 1, false));
    }
}
