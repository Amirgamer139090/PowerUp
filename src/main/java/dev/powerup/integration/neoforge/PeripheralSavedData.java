package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.peripheral.PeripheralConnectionCodec;
import dev.powerup.hardware.peripheral.PeripheralConnectionState;
import dev.powerup.hardware.peripheral.PeripheralConnectionStore;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class PeripheralSavedData extends SavedData {
    private static final int MAX_RECORDS = 1;
    private static final int MAX_ENCODED_CHARS = 87_500 + 16;
    private static final String PREFIX = "peripheral:";
    private static final Codec<PeripheralSavedData> CODEC = Codec.STRING.listOf()
            .xmap(PeripheralSavedData::fromEncoded, PeripheralSavedData::encoded);
    private static final SavedDataType<PeripheralSavedData> TYPE = new SavedDataType<>("powerup_peripherals",
            PeripheralSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> records;
    private boolean valid;

    private PeripheralSavedData() {
        this(List.of(), true);
    }

    private PeripheralSavedData(List<String> records, boolean valid) {
        this.records = List.copyOf(records);
        this.valid = valid;
    }

    public static SavedDataType<PeripheralSavedData> type() {
        return TYPE;
    }

    public static PeripheralSavedData invalid() {
        return new PeripheralSavedData(List.of(), false);
    }

    public boolean applyTo(PeripheralConnectionStore store, HardwareModelRegistry registry) {
        if (!valid) {
            return false;
        }
        try {
            if (records.isEmpty()) {
                store.restore(PeripheralConnectionState.empty());
                return true;
            }
            if (records.size() != 1) {
                valid = false;
                return false;
            }
            String record = records.getFirst();
            if (!record.startsWith(PREFIX)) {
                valid = false;
                return false;
            }
            store.restore(PeripheralConnectionCodec.decodeBase64(record.substring(PREFIX.length()), registry));
            return true;
        } catch (RuntimeException error) {
            valid = false;
            return false;
        }
    }

    public void updateFrom(PeripheralConnectionStore store) {
        if (!valid) {
            return;
        }
        try {
            List<String> updated = new ArrayList<>();
            updated.add(PREFIX + PeripheralConnectionCodec.encodeBase64(store.state()));
            if (updated.size() > MAX_RECORDS) {
                valid = false;
                return;
            }
            records = List.copyOf(updated);
            setDirty();
        } catch (RuntimeException error) {
            valid = false;
        }
    }

    public boolean isValid() {
        return valid;
    }

    private List<String> encoded() {
        return records;
    }

    private static PeripheralSavedData fromEncoded(List<String> encoded) {
        if (encoded == null || encoded.size() > MAX_RECORDS) {
            return invalid();
        }
        for (String record : encoded) {
            if (record == null || record.isEmpty() || record.length() > MAX_ENCODED_CHARS) {
                return invalid();
            }
        }
        return new PeripheralSavedData(encoded, true);
    }
}
