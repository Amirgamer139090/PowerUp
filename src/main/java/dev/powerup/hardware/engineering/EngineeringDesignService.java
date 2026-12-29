package dev.powerup.hardware.engineering;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.TreeMap;

public final class EngineeringDesignService {
    private final EngineeringProfileRegistry profiles;
    private final TreeMap<EngineeringDesignKey, EngineeringDesignRevision> revisions = new TreeMap<>(
            java.util.Comparator.comparing(EngineeringDesignKey::designId).thenComparingInt(EngineeringDesignKey::revision));

    public EngineeringDesignService(EngineeringProfileRegistry profiles) {
        this.profiles = Objects.requireNonNull(profiles, "profiles");
    }

    public synchronized EngineeringDesignRevision save(EngineeringDesignRevision revision) {
        return save(revision, Optional.empty(), false);
    }

    public synchronized EngineeringDesignRevision save(EngineeringDesignRevision revision, UUID requesterId) {
        return save(revision, Optional.ofNullable(requesterId), true);
    }

    private EngineeringDesignRevision save(EngineeringDesignRevision revision, Optional<UUID> requesterId,
                                           boolean authenticated) {
        Objects.requireNonNull(revision, "revision");
        profiles.require(revision.profileId());
        EngineeringDesignKey key = revision.key();
        if (authenticated) {
            UUID requester = requesterId.orElseThrow(() -> new EngineeringException("OWNER_REQUIRED",
                    "An authenticated owner is required"));
            if (revision.design().ownerId().isEmpty()) {
                throw new EngineeringException("OWNER_REQUIRED", "Design owner is required");
            }
            if (!revision.design().ownerId().orElseThrow().equals(requester)) {
                throw new EngineeringException("OWNER_MISMATCH", "Requester does not own this design");
            }
        }
        EngineeringDesignRevision existing = revisions.get(key);
        if (existing != null) {
            if (!existing.equals(revision)) {
                throw new EngineeringException("REVISION_CONFLICT", "Design revision already exists with different data");
            }
            return existing;
        }
        long designCount = revisions.keySet().stream().map(EngineeringDesignKey::designId).distinct().count();
        long revisionCount = revisions.keySet().stream().filter(value -> value.designId().equals(key.designId())).count();
        if (revisions.size() >= EngineeringLimits.MAX_STORED_REVISIONS || revisionCount >= EngineeringLimits.MAX_REVISIONS_PER_DESIGN
                || designCount >= EngineeringLimits.MAX_DESIGNS && !revisions.keySet().stream()
                .anyMatch(value -> value.designId().equals(key.designId()))) {
            throw new EngineeringException("DESIGN_STORAGE_FULL", "Engineering design storage limit exceeded");
        }
        revisions.put(key, revision);
        return revision;
    }

    public synchronized EngineeringDesignRevision markRegistered(EngineeringDesignKey key, UUID requesterId) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(requesterId, "requesterId");
        EngineeringDesignRevision existing = require(key);
        if (existing.design().ownerId().isEmpty() || !existing.design().ownerId().orElseThrow().equals(requesterId)) {
            throw new EngineeringException("OWNER_MISMATCH", "Requester does not own this design");
        }
        if (existing.design().state() == EngineeringDesignState.REGISTERED) {
            return existing;
        }
        EngineeringDesignRevision registered = new EngineeringDesignRevision(
                existing.design().toBuilder().state(EngineeringDesignState.REGISTERED).build(), existing.profileId());
        revisions.put(key, registered);
        return registered;
    }

    public synchronized Optional<EngineeringDesignRevision> find(EngineeringDesignKey key) {
        return Optional.ofNullable(revisions.get(Objects.requireNonNull(key, "key")));
    }

    public synchronized EngineeringDesignRevision require(EngineeringDesignKey key) {
        return find(key).orElseThrow(() -> new EngineeringException("DESIGN_NOT_FOUND", "Unknown design revision: " + key));
    }

    public synchronized List<EngineeringDesignRevision> revisions(String designId) {
        Objects.requireNonNull(designId, "designId");
        return revisions.keySet().stream().filter(key -> key.designId().equals(designId))
                .map(revisions::get).toList();
    }

    public synchronized List<EngineeringDesignRevision> revisions() {
        return List.copyOf(new ArrayList<>(revisions.values()));
    }

    public synchronized int size() {
        return revisions.size();
    }

    public synchronized void restore(List<EngineeringDesignRevision> restored) {
        Objects.requireNonNull(restored, "restored");
        if (restored.size() > EngineeringLimits.MAX_STORED_REVISIONS) {
            throw new EngineeringException("DESIGN_STORAGE_FULL", "Too many persisted design revisions");
        }
        TreeMap<EngineeringDesignKey, EngineeringDesignRevision> copy = new TreeMap<>(revisions.comparator());
        for (EngineeringDesignRevision revision : restored) {
            Objects.requireNonNull(revision, "revision");
            profiles.require(revision.profileId());
            if (copy.putIfAbsent(revision.key(), revision) != null) {
                throw new EngineeringException("DUPLICATE_REVISION", "Duplicate persisted design revision");
            }
        }
        long designs = copy.keySet().stream().map(EngineeringDesignKey::designId).distinct().count();
        if (designs > EngineeringLimits.MAX_DESIGNS) {
            throw new EngineeringException("DESIGN_STORAGE_FULL", "Too many persisted designs");
        }
        for (String designId : copy.keySet().stream().map(EngineeringDesignKey::designId).distinct().toList()) {
            if (copy.keySet().stream().filter(key -> key.designId().equals(designId)).count()
                    > EngineeringLimits.MAX_REVISIONS_PER_DESIGN) {
                throw new EngineeringException("DESIGN_STORAGE_FULL", "Too many revisions for a persisted design");
            }
        }
        revisions.clear();
        revisions.putAll(copy);
    }

    public EngineeringProfileRegistry profiles() {
        return profiles;
    }
}
