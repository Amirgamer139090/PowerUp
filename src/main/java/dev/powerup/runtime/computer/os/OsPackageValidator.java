package dev.powerup.runtime.computer.os;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.computer.ComputerProgramReference;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import dev.powerup.runtime.pbc.PbcCodec;
import dev.powerup.runtime.pbc.PbcDecodingResult;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcVerificationProfile;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public final class OsPackageValidator {
    private OsPackageValidator() {
    }

    public static OsPackage validate(OsPackage pkg, ComputerHardwareProfile hardware) {
        Objects.requireNonNull(pkg, "pkg");
        Objects.requireNonNull(hardware, "hardware");
        OsManifest manifest = pkg.manifest();
        if (!manifest.compatibleWith(ApiVersion.V1_0)) {
            throw failure("OS_INCOMPATIBLE", "OS requires a newer Power Up! API");
        }
        if (!hardware.supportedCapabilities().containsAll(manifest.requiredCapabilities())) {
            throw failure("OS_CAPABILITY_UNAVAILABLE", "Computer hardware lacks a required OS capability");
        }
        final PbcDecodingResult decoded;
        try {
            decoded = PbcCodec.decode(pkg.entrypointPbc(), verificationProfile(hardware));
        } catch (RuntimeException error) {
            throw failure("OS_PACKAGE_INVALID", "OS entry point could not be decoded");
        }
        if (!decoded.isSuccess()) {
            throw failure("OS_PACKAGE_INVALID", "OS entry point is not valid verified PBC");
        }
        if (!hasEntrypoint(decoded.moduleOrThrow(), manifest.entryPoint())) {
            throw failure("OS_ENTRYPOINT_MISSING", "OS manifest entry point is absent from its PBC module");
        }
        return pkg;
    }

    static PbcVerificationProfile verificationProfile(ComputerHardwareProfile hardware) {
        Set<String> capabilities = new HashSet<>();
        for (Capability capability : hardware.supportedCapabilities()) {
            capabilities.add(capability.id());
        }
        return hardware.toVmExecutionProfile().verificationProfile().withGrantedCapabilities(capabilities);
    }

    private static boolean hasEntrypoint(PbcModule module, String entryPoint) {
        if (ComputerProgramReference.MODULE_ENTRYPOINT.equals(entryPoint)) {
            return true;
        }
        for (PbcModule.Function function : module.functions()) {
            if (function.flags() == 1 || function.nameIndex() < 0 || function.nameIndex() >= module.names().size()) {
                continue;
            }
            String name = new String(module.names().get((int) function.nameIndex()).utf8(), StandardCharsets.UTF_8);
            if (name.equals(entryPoint)) {
                return true;
            }
        }
        return false;
    }

    private static dev.powerup.runtime.storage.StorageException failure(String code, String message) {
        return new dev.powerup.runtime.storage.StorageException(code, message);
    }
}
