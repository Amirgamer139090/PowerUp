package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.hardware.firmware.FirmwareLimits;
import dev.powerup.hardware.firmware.FirmwareStorageBinding;
import dev.powerup.hardware.firmware.FirmwareStorageManager;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class FirmwareSavedData extends SavedData {
    private static final String PREFIX = "firmware:";
    private static final int MAX_RECORDS = 128;
    private static final int MAX_ENCODED_CHARS = 16_000_000;
    private static final int MAX_TOTAL_ENCODED_CHARS = 64_000_000;
    private static final Codec<FirmwareSavedData> CODEC = Codec.STRING.listOf()
            .xmap(FirmwareSavedData::fromEncoded, FirmwareSavedData::encoded);
    private static final SavedDataType<FirmwareSavedData> TYPE = new SavedDataType<>("powerup_firmware_storage",
            FirmwareSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> records;
    private boolean valid;

    private FirmwareSavedData() {
        this(List.of(), true);
    }

    private FirmwareSavedData(List<String> records, boolean valid) {
        this.records = List.copyOf(records);
        this.valid = valid;
    }

    public static SavedDataType<FirmwareSavedData> type() {
        return TYPE;
    }

    public static FirmwareSavedData invalid() {
        return new FirmwareSavedData(List.of(), false);
    }

    public boolean applyTo(FirmwareStorageManager manager, FirmwareLimits limits) {
        if (!valid) {
            return false;
        }
        try {
            List<Restored> restored = new ArrayList<>();
            Set<UUID> motherboards = new HashSet<>();
            for (String record : records) {
                String[] parts = record.split(":", 5);
                if (parts.length != 5 || !parts[0].equals("firmware")) {
                    throw new IllegalArgumentException("Invalid firmware storage record");
                }
                UUID computer = UUID.fromString(parts[1]);
                UUID motherboard = UUID.fromString(parts[2]);
                UUID owner = UUID.fromString(parts[3]);
                if (!motherboards.add(motherboard)) {
                    throw new IllegalArgumentException("Duplicate firmware motherboard identity");
                }
                ComputerStorageBackend backend = ComputerStorageBackend.deserialize(
                        Base64.getDecoder().decode(parts[4]), limits.storageProfile());
                restored.add(new Restored(new FirmwareStorageBinding(computer, motherboard), backend, owner));
            }
            for (Restored value : restored) {
                manager.restore(value.binding, value.backend, value.owner);
            }
            return true;
        } catch (RuntimeException error) {
            valid = false;
            return false;
        }
    }

    public void updateFrom(FirmwareStorageManager manager) {
        if (!valid) {
            return;
        }
        try {
            List<String> updated = new ArrayList<>();
            long totalChars = 0;
            for (var storage : manager.storages()) {
                String record = PREFIX + storage.binding().computerId() + ":" + storage.binding().motherboardId()
                        + ":" + storage.ownerId() + ":" + Base64.getEncoder().encodeToString(storage.serialize());
                if (record.length() > MAX_ENCODED_CHARS) {
                    throw new IllegalArgumentException("Firmware storage record is too large");
                }
                totalChars += record.length();
                if (totalChars > MAX_TOTAL_ENCODED_CHARS) {
                    throw new IllegalArgumentException("Firmware storage SavedData is too large");
                }
                updated.add(record);
            }
            if (updated.size() > MAX_RECORDS) {
                throw new IllegalArgumentException("Too many firmware storage records");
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

    static FirmwareSavedData fromEncoded(List<String> encoded) {
        if (encoded == null || encoded.size() > MAX_RECORDS) {
            return invalid();
        }
        long total = 0;
        for (String record : encoded) {
            if (record == null || record.isEmpty() || record.length() > MAX_ENCODED_CHARS) {
                return invalid();
            }
            total += record.length();
            if (total > MAX_TOTAL_ENCODED_CHARS) {
                return invalid();
            }
        }
        return new FirmwareSavedData(encoded, true);
    }

    private record Restored(FirmwareStorageBinding binding, ComputerStorageBackend backend, UUID owner) {
    }
}
