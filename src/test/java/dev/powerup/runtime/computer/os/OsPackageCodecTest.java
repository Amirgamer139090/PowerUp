package dev.powerup.runtime.computer.os;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.device.Capability;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OsPackageCodecTest {
    @Test
    void packageCodecRoundTripIsDeterministicAndHashesContent() {
        OsPackage pkg = OsTestFixtures.pkg("demo", "1.2.3");
        byte[] encoded = pkg.content();
        assertArrayEquals(encoded, pkg.content());
        OsPackage decoded = OsPackageCodec.decode(encoded);
        assertEquals(pkg.manifest(), decoded.manifest());
        assertArrayEquals(pkg.entrypointPbc(), decoded.entrypointPbc());
        assertEquals(pkg.hash(), OsPackageCodec.hash(encoded));
        byte[] changed = encoded.clone();
        changed[changed.length - 1] ^= 1;
        assertNotEquals(pkg.hash(), OsPackageCodec.hash(changed));
    }

    @Test
    void codecRejectsTruncatedTrailingAndInvalidPackages() {
        byte[] encoded = OsTestFixtures.pkg("demo", "1.0.0").content();
        assertThrows(IllegalArgumentException.class, () -> OsPackageCodec.decode(Arrays.copyOf(encoded, 8)));
        assertThrows(IllegalArgumentException.class, () -> OsPackageCodec.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> OsPackage.decode(new byte[] {1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> OsVersion.parse("1.0"));
        assertThrows(IllegalArgumentException.class, () -> new OsManifest("bad id", "Bad", new OsVersion(1, 0, 0),
                ApiVersion.V1_0, "main", Set.of(), 1));
        assertThrows(IllegalArgumentException.class, () -> new OsManifest("demo", "Bad", new OsVersion(1, 0, 0),
                ApiVersion.V1_0, "main", Set.of(Capability.SYSTEM), 2));
    }

    @Test
    void validatorChecksCompatibilityCapabilitiesAndPbc() {
        dev.powerup.runtime.computer.ComputerHardwareProfile hardware =
                dev.powerup.runtime.computer.ComputerHardwareProfile.defaults();
        assertTrue(OsPackageValidator.verificationProfile(hardware).grantedCapabilities().contains("system"));
        assertTrue(OsPackageValidator.verificationProfile(hardware).grantedCapabilities().contains("energy"));
        assertFalse(OsPackageValidator.verificationProfile(hardware).grantedCapabilities().contains("machine"));
        OsPackage incompatible = OsTestFixtures.pkg("future", "1.0.0", new ApiVersion(1, 1), Set.of(),
                "def main():\n    return 1\n");
        assertThrows(dev.powerup.runtime.storage.StorageException.class,
                () -> OsPackageValidator.validate(incompatible, hardware));
        OsPackage unsupported = OsTestFixtures.pkg("capability", "1.0.0", ApiVersion.V1_0,
                Set.of(dev.powerup.runtime.device.Capability.NETWORK), "def main():\n    return 1\n");
        dev.powerup.runtime.computer.ComputerHardwareProfile withoutNetwork =
                new dev.powerup.runtime.computer.ComputerHardwareProfile(100_000, 4_194_304, 1_048_576, 4, 100,
                        10_000, 10_000, 1_000, Set.of(dev.powerup.runtime.device.Capability.SYSTEM,
                        dev.powerup.runtime.device.Capability.TIME, dev.powerup.runtime.device.Capability.ENERGY,
                        dev.powerup.runtime.device.Capability.STORAGE));
        assertThrows(dev.powerup.runtime.storage.StorageException.class,
                () -> OsPackageValidator.validate(unsupported, withoutNetwork));
        assertThrows(dev.powerup.runtime.storage.StorageException.class,
                () -> OsPackageValidator.validate(OsTestFixtures.invalidPbc("broken"), hardware));
        assertTrue(OsPackageValidator.validate(OsTestFixtures.pkg("valid", "1.0.0"), hardware) != null);
    }
}
