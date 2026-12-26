package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.hardware.runtime.HardwareRuntimeState;
import dev.powerup.hardware.runtime.HardwareRuntimeStateCodec;
import dev.powerup.hardware.runtime.HardwareRuntimeStateStore;
import dev.powerup.runtime.storage.StorageProfile;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class HardwareSavedData extends SavedData {
    private static final String STATE_PREFIX = "state:";
    private static final String STORAGE_PREFIX = "storage:";
    private static final int MAX_RECORDS = 256;
    private static final int MAX_ENCODED_CHARS = 2_000_000;
    private static final Codec<HardwareSavedData> CODEC = Codec.STRING.listOf()
            .xmap(HardwareSavedData::fromEncoded, HardwareSavedData::encoded);
    private static final SavedDataType<HardwareSavedData> TYPE = new SavedDataType<>("powerup_hardware_runtime",
            HardwareSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> records;
    private boolean valid;

    private HardwareSavedData() {
        this(List.of(), true);
    }

    private HardwareSavedData(List<String> records, boolean valid) {
        this.records = List.copyOf(records);
        this.valid = valid;
    }

    public static SavedDataType<HardwareSavedData> type() {
        return TYPE;
    }

    public static HardwareSavedData invalid() {
        return new HardwareSavedData(List.of(), false);
    }

    public boolean applyTo(HardwareRuntimeStateStore states, Map<UUID, Map<UUID, ComputerStorageBackend>> storage,
                           StorageProfile profile) {
        if (!valid) {
            return false;
        }
        try {
            HardwareRuntimeStateStore decodedStates = new HardwareRuntimeStateStore();
            Map<UUID, Map<UUID, ComputerStorageBackend>> decodedStorage = new HashMap<>();
            for (String record : records) {
                if (record.startsWith(STATE_PREFIX)) {
                    decodedStates.save(HardwareRuntimeStateCodec.decodeBase64(record.substring(STATE_PREFIX.length())));
                } else if (record.startsWith(STORAGE_PREFIX)) {
                    String[] parts = record.split(":", 4);
                    if (parts.length != 4) {
                        throw new IllegalArgumentException("Invalid storage record");
                    }
                    UUID computer = UUID.fromString(parts[1]);
                    UUID device = UUID.fromString(parts[2]);
                    ComputerStorageBackend backend = ComputerStorageBackend.deserialize(
                            Base64.getDecoder().decode(parts[3]), profile);
                    Map<UUID, ComputerStorageBackend> devices = decodedStorage.computeIfAbsent(computer,
                            ignored -> new HashMap<>());
                    if (devices.putIfAbsent(device, backend) != null) {
                        throw new IllegalArgumentException("Duplicate storage device record");
                    }
                } else {
                    throw new IllegalArgumentException("Unknown hardware runtime record");
                }
            }
            states.restore(decodedStates.states());
            storage.clear();
            storage.putAll(decodedStorage);
            return true;
        } catch (RuntimeException error) {
            valid = false;
            return false;
        }
    }

    public void updateFrom(HardwareRuntimeStateStore states, Map<UUID, Map<UUID, ComputerStorageBackend>> storage) {
        if (!valid) {
            return;
        }
        try {
            List<String> updated = new ArrayList<>();
            for (HardwareRuntimeState state : states.states()) {
                updated.add(STATE_PREFIX + HardwareRuntimeStateCodec.encodeBase64(state));
            }
            List<UUID> computers = storage.keySet().stream().sorted().toList();
            for (UUID computer : computers) {
                Map<UUID, ComputerStorageBackend> devices = storage.get(computer);
                List<UUID> deviceIds = devices.keySet().stream().sorted().toList();
                for (UUID device : deviceIds) {
                    String encoded = Base64.getEncoder().encodeToString(devices.get(device).serialize());
                    updated.add(STORAGE_PREFIX + computer + ":" + device + ":" + encoded);
                }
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

    private static HardwareSavedData fromEncoded(List<String> encoded) {
        if (encoded == null || encoded.size() > MAX_RECORDS) {
            return invalid();
        }
        for (String record : encoded) {
            if (record == null || record.isEmpty() || record.length() > MAX_ENCODED_CHARS) {
                return invalid();
            }
        }
        return new HardwareSavedData(encoded, true);
    }
}
