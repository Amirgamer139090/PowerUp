package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.runtime.robot.RobotDeploymentRegistry;
import dev.powerup.runtime.robot.RobotHardware;
import dev.powerup.runtime.robot.RobotHardwareSnapshot;
import dev.powerup.runtime.robot.RobotHardwareSnapshotCodec;
import dev.powerup.runtime.robot.RobotModuleRegistry;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

public final class RobotDeploymentSavedData extends SavedData {
    private static final int MAX_RECORDS = RobotDeploymentRegistry.MAX_DEPLOYED_ROBOTS;
    private static final int MAX_ENCODED_CHARS = 5_500;
    private static final Codec<RobotDeploymentSavedData> CODEC = Codec.STRING.listOf()
            .xmap(RobotDeploymentSavedData::fromEncoded, RobotDeploymentSavedData::encodedSnapshots);
    private static final SavedDataType<RobotDeploymentSavedData> TYPE = new SavedDataType<>("powerup_robot_deployments",
            RobotDeploymentSavedData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private List<String> encodedSnapshots;
    private List<RobotHardwareSnapshot> snapshots;
    private boolean valid;

    private RobotDeploymentSavedData() {
        this(List.of(), List.of(), true);
    }

    private RobotDeploymentSavedData(List<String> encodedSnapshots, List<RobotHardwareSnapshot> snapshots,
                                     boolean valid) {
        this.encodedSnapshots = List.copyOf(encodedSnapshots);
        this.snapshots = List.copyOf(snapshots);
        this.valid = valid;
    }

    public static SavedDataType<RobotDeploymentSavedData> type() {
        return TYPE;
    }

    public static RobotDeploymentSavedData invalid() {
        return new RobotDeploymentSavedData(List.of(), List.of(), false);
    }

    public static RobotDeploymentSavedData fromRegistry(RobotDeploymentRegistry registry) {
        if (!registry.isPersistentValid()) {
            return new RobotDeploymentSavedData(List.of(), List.of(), false);
        }
        List<RobotHardwareSnapshot> snapshots = registry.persistentSnapshots();
        List<String> encoded = new ArrayList<>(snapshots.size());
        for (RobotHardwareSnapshot snapshot : snapshots) {
            encoded.add(RobotHardwareSnapshotCodec.encodeBase64(snapshot));
        }
        return new RobotDeploymentSavedData(encoded, snapshots, true);
    }

    public void applyTo(RobotDeploymentRegistry registry) {
        if (!valid) {
            registry.invalidatePersistent();
            return;
        }
        registry.restorePersistent(snapshots);
    }

    public void updateFrom(RobotDeploymentRegistry registry) {
        RobotDeploymentSavedData updated = fromRegistry(registry);
        this.encodedSnapshots = updated.encodedSnapshots;
        this.snapshots = updated.snapshots;
        this.valid = updated.valid;
        setDirty();
    }

    public boolean isValid() {
        return valid;
    }

    private List<String> encodedSnapshots() {
        return encodedSnapshots;
    }

    private static RobotDeploymentSavedData fromEncoded(List<String> encoded) {
        if (encoded.size() > MAX_RECORDS) {
            return new RobotDeploymentSavedData(List.of(), List.of(), false);
        }
        List<RobotHardwareSnapshot> snapshots = new ArrayList<>(encoded.size());
        for (String value : encoded) {
            if (value == null || value.length() > MAX_ENCODED_CHARS) {
                return new RobotDeploymentSavedData(List.of(), List.of(), false);
            }
            try {
                RobotHardwareSnapshot snapshot = RobotHardwareSnapshotCodec.decodeBase64(value);
                RobotHardware.restore(snapshot, RobotModuleRegistry.withDefaults());
                snapshots.add(snapshot);
            } catch (RuntimeException error) {
                return new RobotDeploymentSavedData(List.of(), List.of(), false);
            }
        }
        return new RobotDeploymentSavedData(encoded, snapshots, true);
    }
}
