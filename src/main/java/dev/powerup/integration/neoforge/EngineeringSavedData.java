package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.hardware.engineering.EngineeringDesignRevision;
import dev.powerup.hardware.engineering.EngineeringDesignRevisionCodec;
import dev.powerup.hardware.engineering.EngineeringDesignService;
import dev.powerup.hardware.engineering.EngineeringLimits;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class EngineeringSavedData extends SavedData {
    private static final int MAX_RECORDS = EngineeringLimits.MAX_STORED_REVISIONS;
    private static final int MAX_ENCODED_CHARS = EngineeringLimits.MAX_BASE64_CHARS + 16;
    private static final String PREFIX = "revision:";
    private static final Codec<EngineeringSavedData> CODEC = Codec.STRING.listOf()
            .xmap(EngineeringSavedData::fromEncoded, EngineeringSavedData::encoded);
    private static final SavedDataType<EngineeringSavedData> TYPE = new SavedDataType<>("powerup_engineering",
            EngineeringSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> records;
    private boolean valid;

    private EngineeringSavedData() {
        this(List.of(), true);
    }

    private EngineeringSavedData(List<String> records, boolean valid) {
        this.records = List.copyOf(records);
        this.valid = valid;
    }

    public static SavedDataType<EngineeringSavedData> type() {
        return TYPE;
    }

    public static EngineeringSavedData invalid() {
        return new EngineeringSavedData(List.of(), false);
    }

    public boolean applyTo(EngineeringDesignService service) {
        if (!valid) {
            return false;
        }
        try {
            List<EngineeringDesignRevision> revisions = new ArrayList<>();
            for (String record : records) {
                if (!record.startsWith(PREFIX)) {
                    valid = false;
                    return false;
                }
                revisions.add(EngineeringDesignRevisionCodec.decodeBase64(record.substring(PREFIX.length())));
            }
            service.restore(revisions);
            return true;
        } catch (RuntimeException error) {
            valid = false;
            return false;
        }
    }

    public void updateFrom(EngineeringDesignService service) {
        if (!valid) {
            return;
        }
        try {
            List<String> updated = new ArrayList<>();
            for (EngineeringDesignRevision revision : service.revisions()) {
                updated.add(PREFIX + EngineeringDesignRevisionCodec.encodeBase64(revision));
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

    private static EngineeringSavedData fromEncoded(List<String> encoded) {
        if (encoded == null || encoded.size() > MAX_RECORDS) {
            return invalid();
        }
        for (String record : encoded) {
            if (record == null || record.isEmpty() || record.length() > MAX_ENCODED_CHARS) {
                return invalid();
            }
        }
        return new EngineeringSavedData(encoded, true);
    }
}
