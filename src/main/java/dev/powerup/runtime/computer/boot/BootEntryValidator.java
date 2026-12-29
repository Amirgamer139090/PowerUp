package dev.powerup.runtime.computer.boot;

import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import dev.powerup.runtime.pbc.PbcVerifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Host-side boot-entry validation (root of trust). Before an entry can be
 * selected, the host verifies content availability and integrity (SHA-256 against
 * the entry's content hash), loader PBC decoding and verification, loader
 * entry-point identity, platform family, architecture, hardware requirements,
 * required capability availability, and explicit unknown-metadata handling.
 *
 * <p>Unknown required metadata produces {@code INSUFFICIENT_INFORMATION}; known
 * incompatibility produces an explicit incompatible reason. An unknown capability
 * is never assumed to be available. A player-provided capability declaration is
 * never treated as an authorization grant.
 */
public final class BootEntryValidator {

    /** Host validation outcome for one catalog entry. */
    public record Candidate(BootEntry entry, boolean valid, String reason) {
        public Candidate {
            if (valid && (reason == null || !reason.isEmpty())) {
                throw new IllegalArgumentException("Valid candidates must have an empty reason");
            }
            if (!valid && (reason == null || reason.isEmpty())) {
                throw new IllegalArgumentException("Invalid candidates require a reason code");
            }
        }

        public static Candidate valid(BootEntry entry) {
            return new Candidate(entry, true, "");
        }

        public static Candidate invalid(BootEntry entry, String reason) {
            return new Candidate(entry, false, reason);
        }
    }

    private BootEntryValidator() {
    }

    /** Validates every catalog entry against hardware and resolvable content. */
    public static List<Candidate> validate(BootCatalog catalog, BootHardwareView hardware,
                                           BootContentSource contentSource) {
        List<Candidate> candidates = new ArrayList<>(catalog.entries().size());
        for (BootEntry entry : catalog.entries()) {
            candidates.add(validateEntry(entry, hardware, contentSource));
        }
        return List.copyOf(candidates);
    }

    private static Candidate validateEntry(BootEntry entry, BootHardwareView hardware,
                                           BootContentSource contentSource) {
        // Platform family requirement (explicit insufficient-information when unknown).
        if (!entry.requiredPlatformFamilies().isEmpty()) {
            if (!hardware.platformKnown()) {
                return Candidate.invalid(entry, "INSUFFICIENT_INFORMATION");
            }
            if (!entry.requiresPlatform(hardware.platformFamily())) {
                return Candidate.invalid(entry, "INCOMPATIBLE_PLATFORM");
            }
        }
        // Architecture requirement.
        if (!entry.requiredArchitectures().isEmpty()) {
            if (!hardware.architectureKnown()) {
                return Candidate.invalid(entry, "INSUFFICIENT_INFORMATION");
            }
            if (!entry.requiresArchitecture(hardware.architecture())) {
                return Candidate.invalid(entry, "INCOMPATIBLE_ARCHITECTURE");
            }
        }
        // Hardware requirements.
        if (entry.minRamBytes() > hardware.ramBytes()) {
            return Candidate.invalid(entry, "INSUFFICIENT_RAM");
        }
        if (entry.minStorageBytes() > hardware.storageBytes()) {
            return Candidate.invalid(entry, "INSUFFICIENT_STORAGE");
        }
        // Required capability availability — never assumed present.
        if (!entry.requiresCapabilities(List.copyOf(hardware.capabilities()))) {
            return Candidate.invalid(entry, "MISSING_CAPABILITY");
        }
        // Content availability, integrity, PBC decode/verify, entry-point identity.
        if (contentSource == null) {
            return Candidate.invalid(entry, "CONTENT_SOURCE_UNAVAILABLE");
        }
        Optional<byte[]> content = contentSource.loaderContent(entry);
        if (content.isEmpty()) {
            return Candidate.invalid(entry, "MISSING_OS_IMAGE");
        }
        byte[] bytes = content.orElseThrow();
        if (!BootloaderProvisioner.sha256Hex(bytes).equals(entry.contentHash())) {
            return Candidate.invalid(entry, "CONTENT_INTEGRITY");
        }
        PbcDecodingResult decoded = PbcCodec.decode(bytes, PbcVerificationProfile.defaults());
        if (!decoded.isSuccess()) {
            return Candidate.invalid(entry, "LOADER_PBC_CORRUPT");
        }
        PbcModule module = decoded.moduleOrThrow();
        if (!PbcVerifier.verify(module, PbcVerificationProfile.defaults()).isValid()) {
            return Candidate.invalid(entry, "LOADER_PBC_INVALID");
        }
        if (!hasFunction(module, entry.loaderEntry())) {
            return Candidate.invalid(entry, "INVALID_ENTRY_POINT");
        }
        return Candidate.valid(entry);
    }

    private static boolean hasFunction(PbcModule module, String name) {
        for (PbcModule.Function function : module.functions()) {
            long nameIndex = function.nameIndex();
            if (nameIndex >= 0 && nameIndex < module.names().size()) {
                String functionName = new String(
                        module.names().get((int) nameIndex).utf8(), StandardCharsets.UTF_8);
                if (functionName.equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Builds the bounded JSON candidate array passed to the guest bootloader. */
    public static String toJson(List<Candidate> candidates) {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        boolean first = true;
        for (Candidate candidate : candidates) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            BootEntry entry = candidate.entry();
            sb.append('{');
            field(sb, "id", quote(entry.id().value()));
            sb.append(',');
            field(sb, "priority", Integer.toString(entry.priority()));
            sb.append(',');
            field(sb, "default", Boolean.toString(entry.defaultEntry()));
            sb.append(',');
            field(sb, "recovery", Boolean.toString(entry.recoveryEntry()));
            sb.append(',');
            field(sb, "valid", Boolean.toString(candidate.valid()));
            sb.append(',');
            field(sb, "reason", quote(candidate.reason()));
            sb.append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    private static void field(StringBuilder sb, String name, String value) {
        sb.append('"').append(name).append("\":").append(value);
    }

    private static String quote(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
