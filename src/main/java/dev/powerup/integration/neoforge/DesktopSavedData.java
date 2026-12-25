package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopComputerCodec;
import dev.powerup.hardware.desktop.DesktopComputerStore;
import dev.powerup.hardware.desktop.DesktopLimits;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class DesktopSavedData extends SavedData {
    private static final int MAX_RECORDS = DesktopLimits.MAX_COMPUTERS;
    private static final int MAX_ENCODED_CHARS = DesktopLimits.MAX_BASE64_CHARS + 16;
    private static final String PREFIX = "desktop:";
    private static final Codec<DesktopSavedData> CODEC = Codec.STRING.listOf()
            .xmap(DesktopSavedData::fromEncoded, DesktopSavedData::encoded);
    private static final SavedDataType<DesktopSavedData> TYPE = new SavedDataType<>("powerup_desktops",
            DesktopSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> records;
    private boolean valid;

    private DesktopSavedData() {
        this(List.of(), true);
    }

    private DesktopSavedData(List<String> records, boolean valid) {
        this.records = List.copyOf(records);
        this.valid = valid;
    }

    public static SavedDataType<DesktopSavedData> type() {
        return TYPE;
    }

    public static DesktopSavedData invalid() {
        return new DesktopSavedData(List.of(), false);
    }

    public boolean applyTo(DesktopComputerStore store, HardwareModelRegistry registry, DesktopPlatformCatalog platforms) {
        if (!valid) {
            return false;
        }
        try {
            List<DesktopComputer> computers = new ArrayList<>();
            for (String record : records) {
                if (!record.startsWith(PREFIX)) {
                    valid = false;
                    return false;
                }
                computers.add(DesktopComputerCodec.decodeBase64(record.substring(PREFIX.length()), registry, platforms));
            }
            store.restore(computers);
            return true;
        } catch (RuntimeException error) {
            valid = false;
            return false;
        }
    }

    public void updateFrom(DesktopComputerStore store) {
        if (!valid) {
            return;
        }
        try {
            List<String> updated = new ArrayList<>();
            for (DesktopComputer computer : store.computers()) {
                updated.add(PREFIX + DesktopComputerCodec.encodeBase64(computer));
            }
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

    private static DesktopSavedData fromEncoded(List<String> encoded) {
        if (encoded == null || encoded.size() > MAX_RECORDS) {
            return invalid();
        }
        for (String record : encoded) {
            if (record == null || record.isEmpty() || record.length() > MAX_ENCODED_CHARS) {
                return invalid();
            }
        }
        return new DesktopSavedData(encoded, true);
    }
}
