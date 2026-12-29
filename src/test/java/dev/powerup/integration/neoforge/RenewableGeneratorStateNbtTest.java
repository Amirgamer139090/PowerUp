package dev.powerup.integration.neoforge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.powerup.runtime.energy.RenewableGeneratorState;
import dev.powerup.runtime.energy.RenewableGeneratorStateCodec;
import java.util.stream.Stream;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.junit.jupiter.api.Test;

class RenewableGeneratorStateNbtTest {
    @Test
    void nbtIntArrayRepresentationRoundTripsThroughCodec() {
        RenewableGeneratorState expected = new RenewableGeneratorState(123, 456, 7);
        TagValueOutput output = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
        output.putIntArray("RenewableState", encodeBytes(RenewableGeneratorStateCodec.encode(expected)));
        CompoundTag tag = output.buildResult();

        int[] stored = TagValueInput.create(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()), tag).getIntArray("RenewableState").orElseThrow();
        RenewableGeneratorState actual = RenewableGeneratorStateCodec.decode(decodeBytes(stored));

        assertEquals(expected, actual);
    }

    @Test
    void malformedNbtBytesAreRejected() {
        TagValueOutput output = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
        output.putIntArray("RenewableState", new int[]{1, 2, 3});
        CompoundTag tag = output.buildResult();
        int[] stored = TagValueInput.create(ProblemReporter.DISCARDING,
                HolderLookup.Provider.create(Stream.empty()), tag).getIntArray("RenewableState").orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> RenewableGeneratorStateCodec.decode(decodeBytes(stored)));
    }

    private static int[] encodeBytes(byte[] bytes) {
        int[] result = new int[bytes.length];
        for (int index = 0; index < bytes.length; index++) {
            result[index] = bytes[index] & 0xFF;
        }
        return result;
    }

    private static byte[] decodeBytes(int[] values) {
        byte[] result = new byte[values.length];
        for (int index = 0; index < values.length; index++) {
            if (values[index] < 0 || values[index] > 255) {
                throw new IllegalArgumentException("Invalid renewable state byte");
            }
            result[index] = (byte) values[index];
        }
        return result;
    }
}
