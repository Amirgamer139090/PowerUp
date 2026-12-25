package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.hardware.manufacturing.ManufacturingJob;
import dev.powerup.hardware.manufacturing.ManufacturingJobCodec;
import dev.powerup.hardware.manufacturing.ManufacturingLimits;
import dev.powerup.hardware.manufacturing.ManufacturingResourceLedgerCodec;
import dev.powerup.hardware.manufacturing.ManufacturingResourceLedgerSnapshot;
import dev.powerup.hardware.manufacturing.ManufacturingService;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class ManufacturingSavedData extends SavedData {
    private static final int MAX_RECORDS = ManufacturingLimits.MAX_JOBS + 1;
    private static final int MAX_ENCODED_CHARS = ManufacturingLimits.MAX_BASE64_CHARS + 16;
    private static final String RESOURCES_PREFIX = "resources:";
    private static final String JOB_PREFIX = "job:";
    private static final Codec<ManufacturingSavedData> CODEC = Codec.STRING.listOf()
            .xmap(ManufacturingSavedData::fromEncoded, ManufacturingSavedData::encoded);
    private static final SavedDataType<ManufacturingSavedData> TYPE = new SavedDataType<>("powerup_manufacturing",
            ManufacturingSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> records;
    private boolean valid;

    private ManufacturingSavedData() {
        this(List.of(), true);
    }

    private ManufacturingSavedData(List<String> records, boolean valid) {
        this.records = List.copyOf(records);
        this.valid = valid;
    }

    public static SavedDataType<ManufacturingSavedData> type() {
        return TYPE;
    }

    public static ManufacturingSavedData invalid() {
        return new ManufacturingSavedData(List.of(), false);
    }

    public boolean applyTo(ManufacturingService service) {
        if (!valid) {
            return false;
        }
        try {
            if (records.isEmpty()) {
                service.restore(List.of());
                return true;
            }
            String resourceRecord = records.get(0);
            if (!resourceRecord.startsWith(RESOURCES_PREFIX)) {
                valid = false;
                return false;
            }
            ManufacturingResourceLedgerSnapshot resources = ManufacturingResourceLedgerCodec.decodeBase64(
                    resourceRecord.substring(RESOURCES_PREFIX.length()));
            List<ManufacturingJob> jobs = new ArrayList<>();
            for (int index = 1; index < records.size(); index++) {
                String record = records.get(index);
                if (!record.startsWith(JOB_PREFIX)) {
                    valid = false;
                    return false;
                }
                jobs.add(ManufacturingJobCodec.decodeBase64(record.substring(JOB_PREFIX.length()),
                        service.catalog().modelRegistry()));
            }
            service.restoreResources(resources);
            service.restore(jobs);
            return true;
        } catch (RuntimeException error) {
            valid = false;
            return false;
        }
    }

    public void updateFrom(ManufacturingService service) {
        if (!valid) {
            return;
        }
        try {
            List<String> updated = new ArrayList<>();
            updated.add(RESOURCES_PREFIX + ManufacturingResourceLedgerCodec.encodeBase64(service.resourceSnapshot()));
            for (ManufacturingJob job : service.jobs()) {
                updated.add(JOB_PREFIX + ManufacturingJobCodec.encodeBase64(job));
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

    private static ManufacturingSavedData fromEncoded(List<String> encoded) {
        if (encoded == null || encoded.size() > MAX_RECORDS) {
            return invalid();
        }
        for (String record : encoded) {
            if (record == null || record.isEmpty() || record.length() > MAX_ENCODED_CHARS) {
                return invalid();
            }
        }
        return new ManufacturingSavedData(encoded, true);
    }
}
