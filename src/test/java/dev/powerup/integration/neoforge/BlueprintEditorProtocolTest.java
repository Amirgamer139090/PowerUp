package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.blueprint.BlueprintDiagnostic;
import dev.powerup.runtime.device.DeviceId;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class BlueprintEditorProtocolTest {
    @Test
    void requestAndSyncCodecsRoundTripBoundedValues() {
        BlueprintEditorRequestPayload request = new BlueprintEditorRequestPayload(42L, "computer-test", 7L,
                "Program", BlueprintEditorRequestPayload.COMPILE, new byte[]{1, 2, 3});
        FriendlyByteBuf requestBuffer = new FriendlyByteBuf(Unpooled.buffer());
        BlueprintEditorRequestPayload.STREAM_CODEC.encode(requestBuffer, request);
        BlueprintEditorRequestPayload decodedRequest = BlueprintEditorRequestPayload.STREAM_CODEC.decode(requestBuffer);
        assertEquals(request.pos(), decodedRequest.pos());
        assertEquals(request.deviceId(), decodedRequest.deviceId());
        assertEquals(request.expectedRevision(), decodedRequest.expectedRevision());
        assertEquals(request.programName(), decodedRequest.programName());
        assertEquals(request.action(), decodedRequest.action());
        assertArrayEquals(request.graphBytes(), decodedRequest.graphBytes());
        assertEquals(0, requestBuffer.readableBytes());

        BlueprintEditorSyncPayload sync = new BlueprintEditorSyncPayload(42L, "computer-test", "blueprint-test", 8L,
                "Program", new byte[]{4, 5}, true, true, "OK",
                List.of(new BlueprintDiagnostic("TEST_DIAGNOSTIC", "message", "node=entry")));
        FriendlyByteBuf syncBuffer = new FriendlyByteBuf(Unpooled.buffer());
        BlueprintEditorSyncPayload.STREAM_CODEC.encode(syncBuffer, sync);
        BlueprintEditorSyncPayload decodedSync = BlueprintEditorSyncPayload.STREAM_CODEC.decode(syncBuffer);
        assertEquals(sync.pos(), decodedSync.pos());
        assertEquals(sync.deviceId(), decodedSync.deviceId());
        assertEquals(sync.graphId(), decodedSync.graphId());
        assertEquals(sync.revision(), decodedSync.revision());
        assertEquals(sync.programName(), decodedSync.programName());
        assertArrayEquals(sync.graphBytes(), decodedSync.graphBytes());
        assertTrue(decodedSync.success());
        assertTrue(decodedSync.writable());
        assertEquals(sync.diagnostics(), decodedSync.diagnostics());
        assertEquals(0, syncBuffer.readableBytes());
    }

    @Test
    void payloadsRejectOversizedGraphsAndDiagnostics() {
        assertThrows(IllegalArgumentException.class, () -> new BlueprintEditorRequestPayload(0L, "computer-test", 0L,
                "Program", BlueprintEditorRequestPayload.SAVE, new byte[16_001]));
        assertThrows(IllegalArgumentException.class, () -> new BlueprintEditorSyncPayload(0L, "computer-test",
                "blueprint-test", 0L, "Program", new byte[0], false, false, "ERROR",
                java.util.Collections.nCopies(17, new BlueprintDiagnostic("TEST", "message", ""))));
    }

    @Test
    void computerIdentifiersAreStableNamespacedAndRevisioned() {
        DeviceId device = DeviceId.of("computer-stable");
        assertEquals(BlueprintEditorIds.graphId(device), BlueprintEditorIds.graphId(device));
        assertTrue(BlueprintEditorIds.graphId(device).startsWith("blueprint-"));
        assertFalse(BlueprintEditorIds.programId(device, 1).equals(BlueprintEditorIds.programId(device, 2)));
        assertEquals(42, BlueprintEditorIds.programId(device, 1).value().length());
    }
}
