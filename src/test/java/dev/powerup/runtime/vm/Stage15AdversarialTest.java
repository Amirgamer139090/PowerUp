package dev.powerup.runtime.vm;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.powerup.blueprint.editor.BlueprintGraphCodec;
import dev.powerup.blueprint.editor.BlueprintGraphDecodeResult;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.SourceMapCodec;
import dev.powerup.runtime.pbc.SourceMapException;
import java.util.Random;
import org.junit.jupiter.api.Test;

class Stage15AdversarialTest {
    @Test
    void sourceMapRandomInputsUseDocumentedFailureChannel() {
        Random random = new Random(0x51A7E123L);
        for (int iteration = 0; iteration < 500; iteration++) {
            byte[] input = new byte[random.nextInt(160)];
            random.nextBytes(input);
            try {
                SourceMapCodec.decode(input);
            } catch (SourceMapException expected) {
            } catch (RuntimeException error) {
                fail("Unexpected source-map decoder exception at iteration " + iteration, error);
            }
        }
    }

    @Test
    void pbcRandomInputsReturnDecodingResults() {
        Random random = new Random(0xBCD00D5L);
        for (int iteration = 0; iteration < 500; iteration++) {
            byte[] input = new byte[random.nextInt(256)];
            random.nextBytes(input);
            PbcDecodingResult result = PbcCodec.decode(input);
            assertNotNull(result);
        }
    }

    @Test
    void checkpointRandomInputsUseDocumentedFailureChannel() {
        Random random = new Random(0xC0FFEE11L);
        for (int iteration = 0; iteration < 500; iteration++) {
            byte[] input = new byte[random.nextInt(160)];
            random.nextBytes(input);
            try {
                VmCheckpointBinary.decode(input, input.length, 1_000);
            } catch (VmCheckpointBinary.CheckpointException expected) {
            } catch (RuntimeException error) {
                fail("Unexpected checkpoint decoder exception at iteration " + iteration, error);
            }
        }
    }

    @Test
    void blueprintRandomInputsReturnDecodeResults() {
        Random random = new Random(0xB1AE01L);
        for (int iteration = 0; iteration < 500; iteration++) {
            byte[] input = new byte[random.nextInt(256)];
            random.nextBytes(input);
            BlueprintGraphDecodeResult result = BlueprintGraphCodec.tryDecode(input);
            assertNotNull(result);
            assertTrue(result.graph().isEmpty() || result.isSuccess());
        }
    }
}
