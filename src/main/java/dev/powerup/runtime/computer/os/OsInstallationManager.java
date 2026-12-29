package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.os.OsPackageStore.ActiveDescriptor;
import dev.powerup.runtime.computer.os.OsPackageStore.Inspection;
import dev.powerup.runtime.computer.os.OsPackageStore.SlotInfo;
import dev.powerup.runtime.storage.ComputerFileSystem;
import dev.powerup.runtime.storage.StorageException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class OsInstallationManager {
    private final OsPackageStore store;
    private final ComputerHardwareProfile hardware;

    public OsInstallationManager(ComputerFileSystem files, ComputerHardwareProfile hardware) {
        this.store = new OsPackageStore(Objects.requireNonNull(files, "files"));
        this.hardware = Objects.requireNonNull(hardware, "hardware");
    }

    public OsPackage validate(OsPackage pkg) {
        return OsPackageValidator.validate(pkg, hardware);
    }

    public Optional<OsPackage> installed() {
        ActiveDescriptor active = store.readActive();
        if (!active.present() || !active.active()) {
            return Optional.empty();
        }
        return Optional.of(validate(store.readActivePackage()));
    }

    public Inspection inspect() {
        return store.inspect();
    }

    public OsPackage install(OsPackage pkg) {
        OsPackage validated = validate(pkg);
        ActiveDescriptor active = store.readActive();
        if (active.present() && active.active()) {
            throw failure("OS_ALREADY_INSTALLED", "An operating system is already installed");
        }
        return replace(validated, active);
    }

    public OsPackage upgrade(OsPackage pkg) {
        OsPackage validated = validate(pkg);
        ActiveDescriptor active = store.readActive();
        if (!active.present() || !active.active()) {
            throw failure("OS_NOT_FOUND", "No operating system is installed");
        }
        validate(store.readActivePackage());
        return replace(validated, active);
    }

    public void uninstall() {
        ActiveDescriptor active = store.readActive();
        if (!active.present() || !active.active()) {
            return;
        }
        store.writeActive(ActiveDescriptor.inactive(active));
    }

    public OsPackage recover() {
        Inspection inspection = store.inspect();
        List<SlotInfo> candidates = new ArrayList<>();
        for (SlotInfo slot : inspection.slots()) {
            if (!slot.present() || !slot.valid() || slot.pkg() == null) {
                continue;
            }
            try {
                candidates.add(new SlotInfo(slot.slot(), true, true, slot.sequence(), slot.hash(),
                        validate(slot.pkg()), null));
            } catch (StorageException ignored) {
            }
        }
        if (candidates.isEmpty()) {
            throw failure("OS_NO_RECOVERY", "No valid recovery operating system is available");
        }
        SlotInfo selected = selectRecovery(inspection, candidates);
        ActiveDescriptor current = inspection.active();
        if (current != null && current.present() && current.active() && current.slot() == selected.slot()
                && current.sequence() == selected.sequence() && current.hash().equals(selected.hash())) {
            return selected.pkg();
        }
        store.writeActive(ActiveDescriptor.active(selected.slot(), selected.sequence(), selected.hash()));
        return selected.pkg();
    }

    private OsPackage replace(OsPackage candidate, ActiveDescriptor active) {
        final int targetSlot;
        if (active.present() && active.slot() >= 0) {
            targetSlot = 1 - active.slot();
        } else {
            Inspection inspection = store.inspect();
            boolean hasValidSlot = inspection.slots().stream().anyMatch(slot -> slot.present() && slot.valid());
            if (hasValidSlot) {
                throw failure("OS_STATE_CORRUPT", "OS recovery metadata must be repaired before installation");
            }
            targetSlot = 0;
        }
        long sequence = store.nextSequence();
        store.writeSlot(targetSlot, candidate, sequence);
        store.writeActive(ActiveDescriptor.active(targetSlot, sequence, candidate.hash()));
        return candidate;
    }

    private static SlotInfo selectRecovery(Inspection inspection, List<SlotInfo> candidates) {
        if (inspection.active() != null && inspection.active().present() && inspection.active().active()) {
            for (SlotInfo candidate : candidates) {
                if (candidate.slot() == inspection.active().slot()
                        && candidate.sequence() == inspection.active().sequence()) {
                    return candidate;
                }
            }
        }
        return candidates.stream().max(Comparator.comparingLong(SlotInfo::sequence)).orElseThrow();
    }

    private static StorageException failure(String code, String message) {
        return new StorageException(code, message);
    }
}
