package dev.powerup.integration.neoforge;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;

final class ComputerTerminalWire {
    static final int MAX_PROGRAMS = 32;
    static final int MAX_OUTPUT_LINES = 32;
    static final int MAX_TEXT_CHARS = 512;
    static final int MAX_ID_CHARS = 64;

    private ComputerTerminalWire() {
    }

    static void writeStrings(FriendlyByteBuf output, List<String> values) {
        output.writeByte(values.size());
        for (String value : values) {
            output.writeUtf(value, MAX_TEXT_CHARS);
        }
    }

    static List<String> readStrings(FriendlyByteBuf input, int maximum) {
        int count = input.readUnsignedByte();
        if (count > maximum) {
            throw new IllegalArgumentException("Too many terminal strings");
        }
        List<String> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            result.add(input.readUtf(MAX_TEXT_CHARS));
        }
        return List.copyOf(result);
    }

    static void requireText(String value, int maximum, String name) {
        if (value == null || value.length() > maximum) {
            throw new IllegalArgumentException("Invalid terminal " + name);
        }
    }

    static void requireList(List<String> values, int maximum, String name) {
        if (values == null || values.size() > maximum) {
            throw new IllegalArgumentException("Invalid terminal " + name);
        }
        for (String value : values) {
            requireText(value, MAX_TEXT_CHARS, name);
        }
    }
}
