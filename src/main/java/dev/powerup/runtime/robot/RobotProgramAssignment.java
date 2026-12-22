package dev.powerup.runtime.robot;

import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.device.ProgramId;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcEncodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class RobotProgramAssignment {
    public static final int MAX_PROGRAM_BYTES = 1_048_576;

    private final ComputerProgramReference reference;
    private final long fingerprint;
    private final byte[] encodedModule;
    private final PbcModule module;

    private RobotProgramAssignment(ComputerProgramReference reference, long fingerprint, byte[] encodedModule,
                                   PbcModule module) {
        this.reference = reference;
        this.fingerprint = fingerprint;
        this.encodedModule = encodedModule.clone();
        this.module = module;
    }

    public static RobotProgramAssignment create(ComputerProgramReference reference, PbcModule module,
                                                Set<Capability> supportedCapabilities) {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(module, "module");
        validateReference(reference, module);
        PbcVerificationProfile profile = verificationProfile(supportedCapabilities);
        PbcEncodingResult encoded = PbcCodec.encode(module, profile);
        if (!encoded.isSuccess()) {
            throw new IllegalArgumentException("Robot program PBC verification failed");
        }
        byte[] bytes = encoded.bytesOrThrow();
        if (bytes.length > MAX_PROGRAM_BYTES) {
            throw new IllegalArgumentException("Robot program exceeds its assignment byte limit");
        }
        return fromEncoded(reference, bytes, PbcCodec.fingerprint(module, profile), supportedCapabilities);
    }

    public static RobotProgramAssignment fromEncoded(ComputerProgramReference reference, byte[] encodedModule,
                                                     long expectedFingerprint, Set<Capability> supportedCapabilities) {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(encodedModule, "encodedModule");
        Objects.requireNonNull(supportedCapabilities, "supportedCapabilities");
        if (encodedModule.length == 0 || encodedModule.length > MAX_PROGRAM_BYTES) {
            throw new IllegalArgumentException("Invalid robot program assignment length");
        }
        PbcVerificationProfile profile = verificationProfile(supportedCapabilities);
        PbcDecodingResult decoded = PbcCodec.decode(encodedModule, profile);
        if (!decoded.isSuccess()) {
            throw new IllegalArgumentException("Robot program assignment is corrupt or incompatible");
        }
        PbcModule module = decoded.moduleOrThrow();
        validateReference(reference, module);
        long fingerprint = PbcCodec.fingerprint(module, profile);
        if (fingerprint != expectedFingerprint) {
            throw new IllegalArgumentException("Robot program assignment fingerprint mismatch");
        }
        PbcEncodingResult canonical = PbcCodec.encode(module, profile);
        if (!canonical.isSuccess() || !Arrays.equals(encodedModule, canonical.bytesOrThrow())) {
            throw new IllegalArgumentException("Robot program assignment is not canonical PBC");
        }
        return new RobotProgramAssignment(reference, fingerprint, encodedModule, module);
    }

    public ComputerProgramReference reference() {
        return reference;
    }

    public ProgramId programId() {
        return reference.programId();
    }

    public String entrypoint() {
        return reference.entrypoint();
    }

    public long fingerprint() {
        return fingerprint;
    }

    public byte[] encodedModule() {
        return encodedModule.clone();
    }

    public PbcModule module() {
        return module;
    }

    public Set<Capability> requiredCapabilities() {
        Set<Capability> result = new TreeSet<>((left, right) -> left.id().compareTo(right.id()));
        for (PbcModule.ModuleRequirement requirement : module.moduleRequirements()) {
            for (long nameIndex : requirement.capabilityNameIndexes()) {
                if (nameIndex < 0 || nameIndex >= module.names().size()) {
                    throw new IllegalArgumentException("Invalid robot program capability reference");
                }
                String name = new String(module.names().get((int) nameIndex).utf8(), StandardCharsets.UTF_8);
                Capability capability = Capability.fromId(name);
                if (capability == null) {
                    throw new IllegalArgumentException("Unknown robot program capability");
                }
                result.add(capability);
            }
        }
        return Set.copyOf(result);
    }

    public void requireCapabilities(Set<Capability> supportedCapabilities) {
        Objects.requireNonNull(supportedCapabilities, "supportedCapabilities");
        if (!supportedCapabilities.containsAll(requiredCapabilities())) {
            throw new IllegalArgumentException("Robot hardware lacks a required program capability");
        }
    }

    private static PbcVerificationProfile verificationProfile(Set<Capability> supportedCapabilities) {
        Objects.requireNonNull(supportedCapabilities, "supportedCapabilities");
        Set<String> granted = new TreeSet<>();
        for (Capability capability : supportedCapabilities) {
            granted.add(capability.id());
        }
        return PbcVerificationProfile.defaults().withGrantedCapabilities(granted);
    }

    private static void validateReference(ComputerProgramReference reference, PbcModule module) {
        if (ComputerProgramReference.MODULE_ENTRYPOINT.equals(reference.entrypoint())) {
            return;
        }
        for (PbcModule.Function function : module.functions()) {
            if (function.flags() == 1 || function.nameIndex() < 0 || function.nameIndex() >= module.names().size()) {
                continue;
            }
            String name = new String(module.names().get((int) function.nameIndex()).utf8(), StandardCharsets.UTF_8);
            if (name.equals(reference.entrypoint())) {
                return;
            }
        }
        throw new IllegalArgumentException("Robot program entrypoint is missing");
    }
}
