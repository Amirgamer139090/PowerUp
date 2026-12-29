package dev.powerup.runtime.computer.os;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.runtime.computer.ComputerHardwareProfile;
import dev.powerup.runtime.device.ApiVersion;
import dev.powerup.runtime.storage.StorageException;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class OsBuiltinPackageProviderTest {
    @Test
    void knownPackageIsDeterministicBoundedAndValid() {
        OsBuiltinPackageProvider provider = new OsBuiltinPackageProvider();
        OsPackage pkg = provider.load(OsBuiltinPackageProvider.POWERUP_BASIC);
        assertEquals("powerup-basic", pkg.manifest().osId());
        assertEquals("Power Up! Basic OS", pkg.manifest().displayName());
        assertEquals(new OsVersion(1, 0, 0), pkg.manifest().version());
        assertEquals(ApiVersion.V1_0, pkg.manifest().minimumPowerUpVersion());
        assertEquals("main", pkg.manifest().entryPoint());
        assertEquals(Set.of(), pkg.manifest().requiredCapabilities());
        assertTrue(pkg.content().length <= OsPackageCodec.MAX_CONTENT_BYTES);
        assertEquals("54dfdcdaa2b725132b4a16150235f40cc0e8e70ea0b4823d2abd514aa92e71cc", pkg.hash());
        assertArrayEquals(pkg.content(), provider.load(OsBuiltinPackageProvider.POWERUP_BASIC).content());
        OsPackage regenerated = new OsPackage(new OsManifest("powerup-basic", "Power Up! Basic OS",
                new OsVersion(1, 0, 0), ApiVersion.V1_0, "main", Set.of(), OsManifest.FORMAT_VERSION),
                OsTestFixtures.encode(OsTestFixtures.module("def main():\n    return 0\n")));
        assertArrayEquals(regenerated.content(), pkg.content());
        assertDoesNotThrow(() -> OsPackageValidator.validate(pkg, ComputerHardwareProfile.defaults()));
        assertEquals(Set.of(OsBuiltinPackageProvider.POWERUP_BASIC), OsBuiltinPackageProvider.identifiers());
    }

    @Test
    void unknownIdentifiersAreRejectedBeforeResourceLookup() {
        AtomicReference<String> requested = new AtomicReference<>();
        OsBuiltinPackageProvider provider = new OsBuiltinPackageProvider(path -> {
            requested.set(path);
            return null;
        });
        for (String identifier : List.of("builtin:unknown", "builtin:../powerup-basic", "builtin:",
                "powerup-basic")) {
            StorageException error = assertThrows(StorageException.class, () -> provider.load(identifier));
            assertEquals("OS_BUILTIN_NOT_FOUND", error.code());
        }
        assertEquals(null, requested.get());
        assertThrows(StorageException.class, () -> provider.load(null));
    }

    @Test
    void providerUsesOnlyTheFixedResourcePath() {
        OsPackage expected = new OsBuiltinPackageProvider().load(OsBuiltinPackageProvider.POWERUP_BASIC);
        AtomicReference<String> requested = new AtomicReference<>();
        OsBuiltinPackageProvider provider = new OsBuiltinPackageProvider(path -> {
            requested.set(path);
            return new ByteArrayInputStream(expected.content());
        });
        assertArrayEquals(expected.content(), provider.load(OsBuiltinPackageProvider.POWERUP_BASIC).content());
        assertEquals("/data/powerup/os/powerup-basic.pkg", requested.get());
    }

    @Test
    void corruptMissingAndOversizedResourcesAreRejected() {
        byte[] valid = new OsBuiltinPackageProvider().load(OsBuiltinPackageProvider.POWERUP_BASIC).content();
        byte[] corrupted = valid.clone();
        corrupted[corrupted.length - 1] ^= 1;
        StorageException corrupt = assertThrows(StorageException.class, () -> new OsBuiltinPackageProvider(
                path -> new ByteArrayInputStream(corrupted)).load(OsBuiltinPackageProvider.POWERUP_BASIC));
        assertEquals("OS_BUILTIN_CORRUPT", corrupt.code());

        StorageException missing = assertThrows(StorageException.class, () -> new OsBuiltinPackageProvider(
                path -> null).load(OsBuiltinPackageProvider.POWERUP_BASIC));
        assertEquals("OS_BUILTIN_UNAVAILABLE", missing.code());

        StorageException oversized = assertThrows(StorageException.class, () -> new OsBuiltinPackageProvider(
                path -> new ByteArrayInputStream(new byte[OsPackageCodec.MAX_CONTENT_BYTES + 1]))
                .load(OsBuiltinPackageProvider.POWERUP_BASIC));
        assertEquals("OS_BUILTIN_TOO_LARGE", oversized.code());
    }

    @Test
    void compatibilityValidationStillUsesTheExistingValidator() {
        OsPackage incompatible = OsTestFixtures.pkg("future", "1.0.0", new ApiVersion(1, 1), Set.of(),
                "def main():\n    return 0\n");
        StorageException error = assertThrows(StorageException.class,
                () -> OsPackageValidator.validate(incompatible, ComputerHardwareProfile.defaults()));
        assertEquals("OS_INCOMPATIBLE", error.code());
    }
}
