package dev.powerup.hardware.firmware;

import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.runtime.storage.StorageBackend;
import dev.powerup.runtime.storage.StorageException;
import dev.powerup.runtime.storage.StorageIdentifier;
import dev.powerup.runtime.storage.StorageMetadata;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

public final class FirmwareStorage {
    private static final StorageIdentifier ACTIVE_ID = StorageIdentifier.of("data", "firmware/active.bin");
    private static final String IMAGE_PREFIX = "firmware/images/";
    private static final String CANDIDATE_PREFIX = "firmware/candidates/";

    private final FirmwareStorageBinding binding;
    private final StorageBackend backend;
    private final FirmwareLimits limits;
    private final UUID ownerId;
    private final Map<FirmwareImageId, FirmwareImage> images = new TreeMap<>();
    private final Map<FirmwareImageId, List<FirmwareDiagnostic>> imageDiagnostics = new TreeMap<>();
    private final List<FirmwareDiagnostic> diagnostics = new ArrayList<>();
    private FirmwareStorageState state;
    private boolean valid = true;

    public FirmwareStorage(FirmwareStorageBinding binding, StorageBackend backend, FirmwareLimits limits,
                           UUID ownerId) {
        this.binding = Objects.requireNonNull(binding, "binding");
        this.backend = Objects.requireNonNull(backend, "backend");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.state = load();
    }

    public FirmwareStorageBinding binding() {
        return binding;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public FirmwareLimits limits() {
        return limits;
    }

    public byte[] serialize() {
        if (backend instanceof FirmwareStorageBackend serializable) {
            return serializable.serialize();
        }
        throw new FirmwareException("PERSISTENCE_UNSUPPORTED", "The firmware backend cannot be serialized");
    }

    public FirmwareStorageInspection inspect(UUID requesterId) {
        requireRequester(requesterId);
        requireValid();
        long used;
        List<FirmwareDiagnostic> inspectionDiagnostics = allDiagnostics();
        try {
            used = backend.quota().usedBytes();
        } catch (RuntimeException error) {
            used = limits.totalCapacityBytes();
            inspectionDiagnostics = boundedDiagnostics(inspectionDiagnostics,
                    FirmwareDiagnostic.of("STORAGE_USAGE_UNKNOWN", "Firmware storage usage could not be verified"));
        }
        return new FirmwareStorageInspection(binding, limits.totalCapacityBytes(), used, imageInspections(),
                state.activePrimary(), state.recovery(), state.pendingUpdate(), inspectionDiagnostics, valid);
    }

    public List<FirmwareImageInspection> listImages(UUID requesterId) {
        requireRequester(requesterId);
        requireValid();
        return imageInspections();
    }

    public FirmwareImageMetadata metadata(FirmwareImageId imageId, UUID requesterId) {
        requireRequester(requesterId);
        requireValid();
        return requireImage(imageId).metadata();
    }

    public byte[] readImage(FirmwareImageId imageId, UUID requesterId) {
        requireRequester(requesterId);
        requireValid();
        return requireImage(imageId).content();
    }

    public FirmwareRecoveryStatus recoveryStatus(UUID requesterId) {
        requireRequester(requesterId);
        requireValid();
        Optional<FirmwareImageInstallation> installation = state.installations().stream()
                .filter(value -> value.role() == FirmwareImageRole.RECOVERY).findFirst();
        if (installation.isEmpty()) {
            return new FirmwareRecoveryStatus(Optional.empty(), Optional.empty(), false,
                    List.of(FirmwareDiagnostic.of("RECOVERY_MISSING", "No recovery image is installed")));
        }
        FirmwareImageInspection inspection = inspection(installation.orElseThrow());
        boolean available = state.recovery().filter(installation.orElseThrow().imageId()::equals).isPresent()
                && inspection.metadata().isPresent();
        return new FirmwareRecoveryStatus(installation, inspection.metadata(), available, inspection.diagnostics());
    }

    public FirmwareCompatibilityResult validateImage(FirmwareImage image, DesktopComputer computer,
                                                      UUID requesterId) {
        requireComputer(computer, requesterId);
        requireValid();
        validateCandidate(image);
        return FirmwareCompatibility.evaluate(image, computer);
    }

    public FirmwareImageInstallation installPrimary(FirmwareImage image, DesktopComputer computer,
                                                     UUID requesterId) {
        return install(image, computer, Optional.empty(), true, requesterId);
    }

    public FirmwareImageInstallation installPrimary(FirmwareImage image, DesktopComputer computer,
                                                     Optional<String> displayName, UUID requesterId) {
        return install(image, computer, displayName, true, requesterId);
    }

    public FirmwareImageInstallation installCustom(FirmwareImage image, DesktopComputer computer,
                                                    UUID requesterId) {
        return install(image, computer, Optional.empty(), false, requesterId);
    }

    public FirmwareImageInstallation installCustom(FirmwareImage image, DesktopComputer computer,
                                                    Optional<String> displayName, UUID requesterId) {
        return install(image, computer, displayName, false, requesterId);
    }

    public FirmwareImageInstallation installRecovery(FirmwareImage image, DesktopComputer computer,
                                                      UUID requesterId) {
        return install(image, computer, Optional.empty(), false, requesterId);
    }

    public FirmwareImageInstallation installRecovery(FirmwareImage image, DesktopComputer computer,
                                                      Optional<String> displayName, UUID requesterId) {
        return install(image, computer, displayName, false, requesterId);
    }

    public FirmwareImageInstallation install(FirmwareImage image, DesktopComputer computer,
                                              Optional<String> displayName, boolean selectPrimary,
                                              UUID requesterId) {
        requireComputer(computer, requesterId);
        requireValid();
        requireNoPending();
        validateCandidate(image);
        if (selectPrimary && image.metadata().role() != FirmwareImageRole.PRIMARY) {
            throw new FirmwareException("INVALID_SELECTION", "Only a primary image can be selected");
        }
        FirmwareCompatibilityResult compatibility = FirmwareCompatibility.evaluate(image, computer);
        requireCompatible(compatibility);
        checkInstallationLimits(image.metadata().role());
        FirmwareImageInstallation installation;
        try {
            installation = new FirmwareImageInstallation(image.metadata().id(), image.metadata().role(),
                    nextSequence(), requesterId, displayName);
        } catch (IllegalArgumentException error) {
            throw new FirmwareException("INVALID_INSTALLATION_METADATA", "Invalid firmware installation metadata");
        }
        FirmwarePendingUpdate pending = new FirmwarePendingUpdate(installation, selectPrimary);
        FirmwareStorageState pendingState = state.withPending(pending);
        byte[] originalEncoded = FirmwareStorageCodec.encode(state, limits);
        writeActive(pendingState);
        long pendingGeneration = -1;
        StorageIdentifier candidate = candidatePath(image.metadata().id());
        StorageIdentifier installed = imagePath(image.metadata().id());
        try {
            pendingGeneration = backend.metadata(ACTIVE_ID).generation();
            byte[] encodedImage = FirmwareImageCodec.encode(image, limits);
            checkNewRecordCapacity(encodedImage.length);
            backend.write(candidate, encodedImage);
            FirmwareImage candidateImage = FirmwareImageCodec.decode(backend.read(candidate), limits);
            if (!candidateImage.metadata().equals(image.metadata())
                    || !Arrays.equals(candidateImage.content(), image.content())) {
                throw new FirmwareException("IMAGE_VERIFICATION_FAILED", "Staged firmware image verification failed");
            }
            checkNewRecordCapacity(encodedImage.length);
            backend.write(installed, encodedImage);
            if (backend.exists(candidate) && !backend.delete(candidate)) {
                throw new FirmwareException("UPDATE_INTERRUPTED", "Could not remove the staged firmware image");
            }
            List<FirmwareImageInstallation> updated = new ArrayList<>(state.installations());
            updated.add(installation);
            Optional<FirmwareImageId> activePrimary = state.activePrimary();
            Optional<FirmwareImageId> recovery = state.recovery();
            if (image.metadata().role() == FirmwareImageRole.PRIMARY && selectPrimary) {
                activePrimary = Optional.of(image.metadata().id());
            }
            if (image.metadata().role() == FirmwareImageRole.RECOVERY) {
                recovery = Optional.of(image.metadata().id());
            }
            FirmwareStorageState committed = new FirmwareStorageState(binding, updated, activePrimary, recovery,
                    Optional.empty());
            writeActive(committed);
            state = committed;
            images.put(image.metadata().id(), image);
            imageDiagnostics.remove(image.metadata().id());
            return installation;
        } catch (RuntimeException error) {
            FirmwareException failure = asFirmwareException(error);
            if (pendingGeneration < 0 || !rollback(originalEncoded, pendingGeneration, installed, candidate)) {
                state = pendingState;
                failure = new FirmwareException("UPDATE_INTERRUPTED", "Firmware update requires reconciliation",
                        boundedDiagnostics(failure.diagnostics(),
                                FirmwareDiagnostic.of("UPDATE_ROLLBACK_FAILED", "The active state could not be rolled back")));
            }
            throw failure;
        }
    }

    public FirmwareImageMetadata selectPrimary(FirmwareImageId imageId, DesktopComputer computer,
                                                UUID requesterId) {
        requireComputer(computer, requesterId);
        requireValid();
        requireNoPending();
        FirmwareImage image = requireImage(imageId);
        if (image.metadata().role() != FirmwareImageRole.PRIMARY) {
            throw new FirmwareException("INVALID_PRIMARY_IMAGE", "The selected image is not a primary firmware image");
        }
        requireCompatible(FirmwareCompatibility.evaluate(image, computer));
        FirmwareStorageState updated = state.withActivePrimary(Optional.of(imageId));
        writeActive(updated);
        state = updated;
        return image.metadata();
    }

    public void removeCustom(FirmwareImageId imageId, DesktopComputer computer, UUID requesterId) {
        requireComputer(computer, requesterId);
        requireValid();
        requireNoPending();
        FirmwareImageInstallation installation = state.installations().stream()
                .filter(value -> value.imageId().equals(imageId)).findFirst()
                .orElseThrow(() -> new FirmwareException("IMAGE_NOT_FOUND", "The firmware image is not installed"));
        if (installation.role() != FirmwareImageRole.CUSTOM) {
            throw new FirmwareException("REMOVAL_NOT_PERMITTED", "Only inactive custom images can be removed");
        }
        if (state.activePrimary().filter(imageId::equals).isPresent()
                || state.recovery().filter(imageId::equals).isPresent()) {
            throw new FirmwareException("REMOVAL_NOT_PERMITTED", "The selected firmware image cannot be removed");
        }
        List<FirmwareImageInstallation> updated = new ArrayList<>(state.installations());
        updated.remove(installation);
        FirmwareStorageState committed = state.withInstallations(updated);
        writeActive(committed);
        state = committed;
        images.remove(imageId);
        imageDiagnostics.remove(imageId);
        try {
            backend.delete(imagePath(imageId));
        } catch (RuntimeException error) {
            diagnostics.add(FirmwareDiagnostic.of("ORPHANED_IMAGE_CONTENT",
                    "Custom image metadata was removed but its content awaits reconciliation"));
        }
    }

    public void reconcile(UUID requesterId) {
        requireRequester(requesterId);
        requireValid();
        if (state == null) {
            throw new FirmwareException("PERSISTENCE_INVALID", "Firmware storage is not initialized");
        }
        state = reconcile(state);
    }

    private FirmwareStorageState load() {
        try {
            backend.recover();
            assertDedicatedBackend();
            if (backend.quota().usedBytes() > limits.totalCapacityBytes()) {
                throw new FirmwareException("CAPACITY_EXCEEDED", "Persisted firmware records exceed the region capacity");
            }
            if (!backend.exists(ACTIVE_ID)) {
                if (!backend.list("data", "firmware", null, 1).isEmpty()) {
                    throw new FirmwareException("PERSISTENCE_INVALID",
                            "Firmware records exist without a valid active-state record");
                }
                FirmwareStorageState empty = new FirmwareStorageState(binding, List.of(), Optional.empty(),
                        Optional.empty(), Optional.empty());
                byte[] encoded = FirmwareStorageCodec.encode(empty, limits);
                checkNewRecordCapacity(encoded.length);
                backend.write(ACTIVE_ID, encoded);
                return empty;
            }
            FirmwareStorageState decoded = FirmwareStorageCodec.decode(backend.read(ACTIVE_ID), limits);
            if (!decoded.binding().equals(binding)) {
                throw new FirmwareException("MOTHERBOARD_BINDING_MISMATCH",
                        "The firmware region is bound to a different computer or motherboard");
            }
            return reconcile(decoded);
        } catch (FirmwareException error) {
            valid = false;
            throw error;
        } catch (StorageException error) {
            valid = false;
            throw storageFailure(error);
        } catch (RuntimeException error) {
            valid = false;
            throw new FirmwareException("PERSISTENCE_INVALID", "Firmware storage could not be loaded");
        }
    }

    private FirmwareStorageState reconcile(FirmwareStorageState decoded) {
        images.clear();
        imageDiagnostics.clear();
        diagnostics.clear();
        for (FirmwareImageInstallation installation : decoded.installations()) {
            try {
                StorageIdentifier path = imagePath(installation.imageId());
                if (!backend.exists(path)) {
                    throw new FirmwareException("IMAGE_MISSING", "The firmware image content is missing");
                }
                FirmwareImage image = FirmwareImageCodec.decode(backend.read(path), limits);
                if (!image.metadata().id().equals(installation.imageId())
                        || image.metadata().role() != installation.role()) {
                    throw new FirmwareException("IMAGE_IDENTITY_MISMATCH",
                            "The firmware image identity or role does not match its installation");
                }
                images.put(installation.imageId(), image);
            } catch (RuntimeException error) {
                imageDiagnostics.put(installation.imageId(), List.of(imageDiagnostic(error)));
            }
        }
        Optional<FirmwareImageId> activePrimary = decoded.activePrimary().filter(id -> isUsable(id,
                FirmwareImageRole.PRIMARY));
        if (decoded.activePrimary().isPresent() && activePrimary.isEmpty()) {
            diagnostics.add(FirmwareDiagnostic.of("ACTIVE_PRIMARY_INVALID",
                    "The active primary image is missing or corrupt"));
        }
        Optional<FirmwareImageId> recovery = decoded.recovery().filter(id -> isUsable(id, FirmwareImageRole.RECOVERY));
        if (decoded.recovery().isPresent() && recovery.isEmpty()) {
            diagnostics.add(FirmwareDiagnostic.of("RECOVERY_IMAGE_INVALID",
                    "The recovery image is missing or corrupt"));
        }
        if (decoded.pendingUpdate().isPresent()) {
            diagnostics.add(FirmwareDiagnostic.of("INTERRUPTED_UPDATE_ABORTED",
                    "An interrupted firmware update was discarded without changing the active image"));
            abortCandidate(decoded.pendingUpdate().orElseThrow().installation().imageId(), decoded);
        }
        FirmwareStorageState reconciled = new FirmwareStorageState(binding, decoded.installations(), activePrimary,
                recovery, Optional.empty());
        cleanOrphans(reconciled);
        if (!reconciled.equals(decoded)) {
            writeActive(reconciled);
        }
        return reconciled;
    }

    private void abortCandidate(FirmwareImageId imageId, FirmwareStorageState current) {
        try {
            backend.delete(candidatePath(imageId));
            boolean referenced = current.installations().stream()
                    .anyMatch(installation -> installation.imageId().equals(imageId));
            if (!referenced) {
                backend.delete(imagePath(imageId));
            }
        } catch (RuntimeException error) {
            diagnostics.add(FirmwareDiagnostic.of("RECONCILIATION_FAILED",
                    "An interrupted firmware candidate could not be removed"));
        }
    }

    private void cleanOrphans(FirmwareStorageState current) {
        cleanOrphans(IMAGE_PREFIX, current);
        cleanOrphans(CANDIDATE_PREFIX, current);
    }

    private void cleanOrphans(String prefix, FirmwareStorageState current) {
        try {
            for (StorageMetadata metadata : backend.list("data", prefix.substring(0, prefix.length() - 1), null,
                    listingLimit())) {
                String path = metadata.id().path();
                if (!path.startsWith(prefix) || !path.endsWith(".bin")) {
                    diagnostics.add(FirmwareDiagnostic.of("INVALID_FIRMWARE_RECORD_PATH",
                            "A firmware record has an invalid path"));
                    continue;
                }
                String value = path.substring(prefix.length(), path.length() - 4);
                final FirmwareImageId id;
                try {
                    id = FirmwareImageId.of(value);
                } catch (IllegalArgumentException error) {
                    diagnostics.add(FirmwareDiagnostic.of("INVALID_FIRMWARE_RECORD_PATH",
                            "A firmware record has an invalid image identifier"));
                    continue;
                }
                boolean referenced = current.installations().stream().anyMatch(installation -> installation.imageId().equals(id));
                if (!referenced && !backend.delete(metadata.id())) {
                    diagnostics.add(FirmwareDiagnostic.of("ORPHANED_IMAGE_CONTENT",
                            "An unreferenced firmware content record could not be removed"));
                }
            }
        } catch (RuntimeException error) {
            diagnostics.add(FirmwareDiagnostic.of("RECONCILIATION_SCAN_FAILED",
                    "Firmware content records could not be reconciled"));
        }
    }

    private void assertDedicatedBackend() {
        for (String namespace : List.of("data", "program", "checkpoint")) {
            for (StorageMetadata metadata : backend.list(namespace, "", null, listingLimit())) {
                if (!namespace.equals("data") || !metadata.id().path().startsWith("firmware/")) {
                    throw new FirmwareException("INVALID_STORAGE_LAYOUT",
                            "The firmware backend contains records outside its dedicated region");
                }
            }
        }
    }

    private List<FirmwareImageInspection> imageInspections() {
        List<FirmwareImageInspection> result = new ArrayList<>();
        for (FirmwareImageInstallation installation : state.installations()) {
            result.add(inspection(installation));
        }
        return List.copyOf(result);
    }

    private FirmwareImageInspection inspection(FirmwareImageInstallation installation) {
        FirmwareImage image = images.get(installation.imageId());
        if (image != null) {
            return new FirmwareImageInspection(installation, Optional.of(image.metadata()),
                    FirmwareIntegrityStatus.VERIFIED, List.of());
        }
        List<FirmwareDiagnostic> problems = imageDiagnostics.getOrDefault(installation.imageId(),
                List.of(FirmwareDiagnostic.of("IMAGE_UNAVAILABLE", "The firmware image is unavailable")));
        return new FirmwareImageInspection(installation, Optional.empty(), FirmwareIntegrityStatus.CORRUPT, problems);
    }

    private FirmwareImage requireImage(FirmwareImageId imageId) {
        Objects.requireNonNull(imageId, "imageId");
        FirmwareImage image = images.get(imageId);
        if (image == null) {
            throw new FirmwareException("IMAGE_UNAVAILABLE", "The firmware image is missing or corrupt");
        }
        return image;
    }

    private boolean isUsable(FirmwareImageId imageId, FirmwareImageRole role) {
        FirmwareImage image = images.get(imageId);
        return image != null && image.metadata().role() == role;
    }

    private void validateCandidate(FirmwareImage image) {
        Objects.requireNonNull(image, "image");
        if (image.metadata().formatVersion() != FirmwareLimits.FORMAT_VERSION) {
            throw new FirmwareException("UNSUPPORTED_FORMAT_VERSION", "Unsupported firmware image format version");
        }
        if (image.content().length > limits.maxImageBytes(image.metadata().role())) {
            throw new FirmwareException("IMAGE_TOO_LARGE", "Firmware image exceeds its role size limit");
        }
        if (state.installations().stream().anyMatch(value -> value.imageId().equals(image.metadata().id()))
                || state.pendingUpdate().filter(value -> value.installation().imageId().equals(image.metadata().id()))
                .isPresent()) {
            throw new FirmwareException("DUPLICATE_IMAGE_ID", "The firmware image identity is already installed");
        }
    }

    private void checkInstallationLimits(FirmwareImageRole role) {
        if (state.installations().size() >= limits.maxImages()) {
            throw new FirmwareException("TOO_MANY_IMAGES", "The firmware image count limit has been reached");
        }
        long count = state.installations().stream().filter(value -> value.role() == role).count();
        if (role == FirmwareImageRole.CUSTOM && count >= limits.maxCustomImages()) {
            throw new FirmwareException("CUSTOM_IMAGE_LIMIT", "The custom firmware image limit has been reached");
        }
        if (role == FirmwareImageRole.PRIMARY && count >= limits.maxPrimaryImages()) {
            throw new FirmwareException("PRIMARY_IMAGE_LIMIT", "The primary firmware history limit has been reached");
        }
        if (role == FirmwareImageRole.RECOVERY && count > 0) {
            throw new FirmwareException("RECOVERY_PROTECTED", "The recovery image is write-once in OS-1");
        }
    }

    private long nextSequence() {
        long maximum = state.installations().stream().mapToLong(FirmwareImageInstallation::sequence).max().orElse(0);
        if (maximum == Long.MAX_VALUE) {
            throw new FirmwareException("SEQUENCE_OVERFLOW", "Firmware installation sequence overflow");
        }
        return maximum + 1;
    }

    private void requireCompatible(FirmwareCompatibilityResult result) {
        if (result.status() == FirmwareCompatibilityStatus.COMPATIBLE) {
            return;
        }
        String code = result.status() == FirmwareCompatibilityStatus.INCOMPATIBLE ? "INCOMPATIBLE_FIRMWARE"
                : "INSUFFICIENT_FIRMWARE_METADATA";
        List<FirmwareDiagnostic> problems = result.diagnostics().isEmpty()
                ? List.of(FirmwareDiagnostic.of(code, "Firmware compatibility could not be established"))
                : result.diagnostics();
        throw new FirmwareException(code, "The firmware image is not compatible with this computer", problems);
    }

    private void requireComputer(DesktopComputer computer, UUID requesterId) {
        Objects.requireNonNull(computer, "computer");
        requireRequester(requesterId);
        if (!binding.computerId().equals(computer.id())) {
            throw new FirmwareException("COMPUTER_BINDING_MISMATCH", "The computer does not match the firmware region");
        }
        if (computer.ownerId().isEmpty() || !computer.ownerId().orElseThrow().equals(ownerId)
                || !requesterId.equals(ownerId)) {
            throw new FirmwareException("OWNERSHIP_DENIED", "The requester does not own the firmware computer");
        }
    }

    private void requireRequester(UUID requesterId) {
        Objects.requireNonNull(requesterId, "requesterId");
        if (!ownerId.equals(requesterId)) {
            throw new FirmwareException("OWNERSHIP_DENIED", "The requester is not authorized for firmware storage");
        }
    }

    private void requireValid() {
        if (!valid) {
            throw new FirmwareException("PERSISTENCE_INVALID", "Firmware persistence is invalid");
        }
    }

    private void requireNoPending() {
        if (state.pendingUpdate().isPresent()) {
            throw new FirmwareException("UPDATE_IN_PROGRESS", "A firmware update is awaiting reconciliation");
        }
    }

    private void writeActive(FirmwareStorageState updated) {
        byte[] encoded = FirmwareStorageCodec.encode(updated, limits);
        StorageMetadata current = backend.metadata(ACTIVE_ID);
        checkReplacementCapacity(encoded, current);
        backend.atomicReplace(ACTIVE_ID, encoded, current.generation());
    }

    private void checkNewRecordCapacity(long payloadLength) {
        try {
            long projected = Math.addExact(backend.quota().usedBytes(),
                    Math.addExact(payloadLength, FirmwareLimits.STORAGE_RECORD_OVERHEAD));
            if (projected > limits.totalCapacityBytes()) {
                throw new FirmwareException("CAPACITY_EXCEEDED", "Firmware storage capacity would be exceeded");
            }
        } catch (ArithmeticException error) {
            throw new FirmwareException("CAPACITY_OVERFLOW", "Firmware storage capacity arithmetic overflow");
        } catch (StorageException error) {
            throw storageFailure(error);
        }
    }

    private void checkReplacementCapacity(byte[] encoded, StorageMetadata current) {
        try {
            long projected = Math.addExact(Math.subtractExact(backend.quota().usedBytes(), current.recordSize()),
                    Math.addExact(encoded.length, FirmwareLimits.STORAGE_RECORD_OVERHEAD));
            if (projected > limits.totalCapacityBytes()) {
                throw new FirmwareException("CAPACITY_EXCEEDED", "Firmware storage capacity would be exceeded");
            }
        } catch (ArithmeticException error) {
            throw new FirmwareException("CAPACITY_OVERFLOW", "Firmware storage capacity arithmetic overflow");
        } catch (StorageException error) {
            throw storageFailure(error);
        }
    }

    private boolean rollback(byte[] originalEncoded, long pendingGeneration,
                             StorageIdentifier installed, StorageIdentifier candidate) {
        try {
            StorageMetadata current = backend.metadata(ACTIVE_ID);
            if (current.generation() != pendingGeneration) {
                return false;
            }
            backend.atomicReplace(ACTIVE_ID, originalEncoded, pendingGeneration);
            if (backend.exists(installed)) {
                backend.delete(installed);
            }
            if (backend.exists(candidate)) {
                backend.delete(candidate);
            }
            return true;
        } catch (RuntimeException error) {
            return false;
        }
    }

    private List<FirmwareDiagnostic> allDiagnostics() {
        List<FirmwareDiagnostic> result = new ArrayList<>(diagnostics);
        for (List<FirmwareDiagnostic> problems : imageDiagnostics.values()) {
            result.addAll(problems);
        }
        return boundedDiagnostics(result);
    }

    private List<FirmwareDiagnostic> boundedDiagnostics(List<FirmwareDiagnostic> values,
                                                         FirmwareDiagnostic... additional) {
        List<FirmwareDiagnostic> result = new ArrayList<>(values);
        result.addAll(Arrays.asList(additional));
        result.sort(Comparator.comparing(FirmwareDiagnostic::code).thenComparing(FirmwareDiagnostic::message)
                .thenComparingLong(FirmwareDiagnostic::offset));
        if (result.size() > FirmwareLimits.MAX_DIAGNOSTICS) {
            return List.copyOf(result.subList(0, FirmwareLimits.MAX_DIAGNOSTICS));
        }
        return List.copyOf(result);
    }

    private List<FirmwareDiagnostic> boundedDiagnostics(List<FirmwareDiagnostic> values) {
        return boundedDiagnostics(values, new FirmwareDiagnostic[0]);
    }

    private FirmwareDiagnostic imageDiagnostic(RuntimeException error) {
        if (error instanceof FirmwareException firmware) {
            return FirmwareDiagnostic.of(firmware.code(), firmware.getMessage());
        }
        if (error instanceof StorageException storage && storage.code().equals("NOT_FOUND")) {
            return FirmwareDiagnostic.of("IMAGE_MISSING", "The firmware image content is missing");
        }
        return FirmwareDiagnostic.of("IMAGE_CORRUPT", "The firmware image content is corrupt or unreadable");
    }

    private FirmwareException asFirmwareException(RuntimeException error) {
        if (error instanceof FirmwareException firmware) {
            return firmware;
        }
        if (error instanceof StorageException storage) {
            return storageFailure(storage);
        }
        return new FirmwareException("UPDATE_FAILED", "The firmware update failed");
    }

    private FirmwareException storageFailure(StorageException error) {
        String code = switch (error.code()) {
            case "QUOTA_EXCEEDED" -> "CAPACITY_EXCEEDED";
            case "LIMIT_EXCEEDED" -> "LIMIT_EXCEEDED";
            case "CONFLICT" -> "UPDATE_CONFLICT";
            case "INTERRUPTED_WRITE" -> "UPDATE_INTERRUPTED";
            case "CORRUPT_RECORD" -> "PERSISTENCE_INVALID";
            case "NOT_FOUND" -> "IMAGE_NOT_FOUND";
            default -> "STORAGE_ERROR";
        };
        return new FirmwareException(code, "Firmware storage operation failed",
                List.of(FirmwareDiagnostic.of(code, error.getMessage())));
    }

    private int listingLimit() {
        return Math.min(limits.maxRecords(), 256);
    }

    private static StorageIdentifier imagePath(FirmwareImageId imageId) {
        return StorageIdentifier.of("data", IMAGE_PREFIX + imageId.value() + ".bin");
    }

    private static StorageIdentifier candidatePath(FirmwareImageId imageId) {
        return StorageIdentifier.of("data", CANDIDATE_PREFIX + imageId.value() + ".bin");
    }
}
