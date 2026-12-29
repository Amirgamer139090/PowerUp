package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ComputerTerminalProtocolTest {
    @Test
    void requestAndSyncCodecsRoundTripBoundedValues() {
        ComputerTerminalRequestPayload request = new ComputerTerminalRequestPayload(42L, "computer-test",
                ComputerTerminalRequestPayload.SELECT, "program-a", 7L);
        FriendlyByteBuf requestBuffer = new FriendlyByteBuf(Unpooled.buffer());
        ComputerTerminalRequestPayload.STREAM_CODEC.encode(requestBuffer, request);
        ComputerTerminalRequestPayload decodedRequest = ComputerTerminalRequestPayload.STREAM_CODEC.decode(requestBuffer);
        assertEquals(request, decodedRequest);
        assertEquals(0, requestBuffer.readableBytes());

        ComputerTerminalSyncPayload sync = new ComputerTerminalSyncPayload(42L, "computer-test", "RUNNING",
                "RUNNING", 10, 100, 1_000, 4_096, 8_192, "program-a", 3, true,
                List.of("program-a", "program-b"), List.of("BOOTING", "return=" + "x".repeat(500)), "OK", true);
        FriendlyByteBuf syncBuffer = new FriendlyByteBuf(Unpooled.buffer());
        ComputerTerminalSyncPayload.STREAM_CODEC.encode(syncBuffer, sync);
        ComputerTerminalSyncPayload decodedSync = ComputerTerminalSyncPayload.STREAM_CODEC.decode(syncBuffer);
        assertEquals(sync, decodedSync);
        assertTrue(decodedSync.success());
        assertEquals(0, syncBuffer.readableBytes());
    }

    @Test
    void shellCodecsRoundTripAndRejectUnboundedValues() {
        ComputerShellRequestPayload request = new ComputerShellRequestPayload(42L, "computer-test",
                "write /data/a 'hello world'");
        FriendlyByteBuf requestBuffer = new FriendlyByteBuf(Unpooled.buffer());
        ComputerShellRequestPayload.STREAM_CODEC.encode(requestBuffer, request);
        assertEquals(request, ComputerShellRequestPayload.STREAM_CODEC.decode(requestBuffer));
        assertEquals(0, requestBuffer.readableBytes());

        ComputerShellSyncPayload sync = new ComputerShellSyncPayload(42L, "computer-test", "/data", 123, 8_192,
                List.of("hello", "world"), "OK", true, false);
        FriendlyByteBuf syncBuffer = new FriendlyByteBuf(Unpooled.buffer());
        ComputerShellSyncPayload.STREAM_CODEC.encode(syncBuffer, sync);
        assertEquals(sync, ComputerShellSyncPayload.STREAM_CODEC.decode(syncBuffer));
        assertEquals(0, syncBuffer.readableBytes());
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerShellRequestPayload(0, "computer-test", "x".repeat(1_025)));
        assertThrows(IllegalArgumentException.class, () -> new ComputerShellSyncPayload(0, "computer-test", "/", 2, 1,
                List.of(), "OK", true, false));
        assertThrows(IllegalArgumentException.class, () -> new ComputerShellSyncPayload(0, "computer-test", "/", 0, 1,
                java.util.Collections.nCopies(33, "output"), "OK", true, false));
    }

    @Test
    void builtinInstallRequestContainsOnlyBoundedCommandText() {
        ComputerShellRequestPayload request = new ComputerShellRequestPayload(42L, "computer-test",
                "os install builtin:powerup-basic");
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        ComputerShellRequestPayload.STREAM_CODEC.encode(buffer, request);
        ComputerShellRequestPayload decoded = ComputerShellRequestPayload.STREAM_CODEC.decode(buffer);
        assertEquals(request, decoded);
        assertEquals("os install builtin:powerup-basic", decoded.command());
        assertEquals(0, buffer.readableBytes());
        assertThrows(IllegalArgumentException.class, () -> new ComputerShellRequestPayload(42L, "computer-test",
                "os install builtin:powerup-basic " + "x".repeat(1_024)));
    }

    @Test
    void terminalPayloadsRejectInvalidActionsAndUnboundedLists() {
        assertThrows(IllegalArgumentException.class, () -> new ComputerTerminalRequestPayload(0, "computer-test",
                (byte) 99, "", 0));
        assertThrows(IllegalArgumentException.class, () -> new ComputerTerminalRequestPayload(0, "computer-test",
                ComputerTerminalRequestPayload.SELECT, "x".repeat(65), 0));
        assertThrows(IllegalArgumentException.class, () -> new ComputerTerminalSyncPayload(0, "computer-test", "OFF",
                "", -1, 0, 0, 0, 0, "", -1, false, List.of(), List.of(), "", false));
        assertThrows(IllegalArgumentException.class, () -> new ComputerTerminalSyncPayload(0, "computer-test", "OFF",
                "", 0, 0, 0, 0, 0, "", -1, false,
                java.util.Collections.nCopies(33, "program"), List.of(), "", false));
        assertThrows(IllegalArgumentException.class, () -> new ComputerTerminalSyncPayload(0, "computer-test", "OFF",
                "", 0, 0, 0, 0, 0, "", -1, false, List.of(),
                java.util.Collections.nCopies(33, "output"), "", false));
    }
}
