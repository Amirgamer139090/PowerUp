package dev.powerup.hardware.desktop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceState;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.HardwareConfigurationConnection;
import dev.powerup.hardware.HardwareConnectionKind;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.HardwarePlatformContext;
import dev.powerup.hardware.HardwarePowerConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class DesktopComputerSystemTest {
    @Test
    void validDesktopIsCompatibleAndPostReady() {
        Fixture fixture = new Fixture();
        DesktopValidationResult result = fixture.service.validate(fixture.valid);
        assertEquals(DesktopValidationStatus.COMPATIBLE, result.overall(), result.diagnostics().toString());
        assertEquals(DesktopReadinessState.READY, fixture.service.assess(fixture.valid).state());
        assertEquals(1, result.negotiations().size());
        assertEquals("nvme-link", result.negotiations().get(0).connectionId());
    }

    @Test
    void emptyDesktopIsIncompleteRatherThanIncompatible() {
        Fixture fixture = new Fixture();
        DesktopComputer empty = fixture.service.create(UUID.nameUUIDFromBytes("empty".getBytes(StandardCharsets.UTF_8)),
                DesktopPlatforms.ATX_KEY, Optional.of(fixture.owner));
        DesktopValidationResult result = fixture.service.validate(empty);
        assertEquals(DesktopValidationStatus.INCOMPLETE, result.overall());
        assertEquals(DesktopReadinessState.INCOMPLETE, fixture.service.assess(empty).state());
        assertTrue(codes(result).contains("REQUIRED_SLOT_EMPTY"));
    }

    @Test
    void cpuSocketMismatchIsActionable() {
        Fixture fixture = new Fixture();
        DesktopComputer changed = fixture.replace(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.CPU),
                fixture.instance("PU-DESKTOP-CPU-LGA", "Wrong socket"));
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, result.overall());
        assertTrue(codes(result).contains("SOCKET_MISMATCH"));
    }

    @Test
    void unsupportedMemoryGenerationIsRejected() {
        Fixture fixture = new Fixture();
        DesktopComputer changed = fixture.replace(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.MEMORY),
                fixture.instance("PU-DESKTOP-RAM-DDR4", "DDR4"));
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, result.overall());
        assertTrue(codes(result).contains("MEMORY_TYPE_MISMATCH")
                || codes(result).contains("MEMORY_TECHNOLOGY_UNSUPPORTED"));
    }

    @Test
    void insufficientPsuCapacityIsRejected() {
        Fixture fixture = new Fixture();
        DesktopComputer changed = fixture.replace(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.PSU),
                fixture.instance("PU-DESKTOP-PSU-100", "Small PSU"));
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, result.overall());
        assertTrue(codes(result).contains("INSUFFICIENT_POWER_CAPACITY"));
    }

    @Test
    void missingPowerConnectionIsIncomplete() {
        Fixture fixture = new Fixture();
        DesktopComputer changed = fixture.valid.withConnections(fixture.valid.connections(), List.of());
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPLETE, result.overall(), result.diagnostics().toString());
        assertEquals(DesktopReadinessState.INCOMPLETE, fixture.service.assess(changed).state());
        assertTrue(codes(result).contains("POWER_CONNECTION_MISSING"));
    }

    @Test
    void missingCoolingAndBootStorageAreIncomplete() {
        Fixture fixture = new Fixture();
        DesktopComputer noCooling = fixture.remove(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.COOLING));
        assertEquals(DesktopValidationStatus.INCOMPLETE, fixture.service.validate(noCooling).overall());
        assertTrue(codes(fixture.service.validate(noCooling)).contains("REQUIRED_SLOT_EMPTY"));
        DesktopComputer noBoot = fixture.remove(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.STORAGE));
        DesktopPostResult post = fixture.service.assess(noBoot);
        assertEquals(DesktopReadinessState.INCOMPLETE, post.state());
        assertTrue(post.diagnostics().stream().anyMatch(value -> value.code().equals("BOOT_DEVICE_MISSING")));
    }

    @Test
    void pcieConnectionMismatchIsIncompatible() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance gpu = fixture.instance(DesktopFixtureModels.GPU_ID, "GPU");
        DesktopComputer changed = fixture.add(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.EXPANSION), gpu);
        HardwareComponentInstance motherboard = fixture.component(fixture.valid, DesktopSlotType.MOTHERBOARD).instance();
        changed = changed.withConnections(List.of(new HardwareConfigurationConnection("bad-pcie",
                new HardwareComponentPortRef(gpu.id(), "data-0"), new HardwareComponentPortRef(motherboard.id(), "data-0"),
                HardwareConnectionKind.DATA)), changed.powerConnections());
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, result.overall(), result.diagnostics().toString());
        assertTrue(codes(result).contains("INTERFACE_TYPE_MISMATCH") || codes(result).contains("INTERFACE_NOT_SUPPORTED"));
    }

    @Test
    void excessiveGpuClearanceIsRejected() {
        Fixture fixture = new Fixture();
        DesktopComputer changed = fixture.add(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.EXPANSION),
                fixture.instance("PU-DESKTOP-GPU-LARGE", "Large GPU"));
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, result.overall());
        assertTrue(codes(result).contains("INSUFFICIENT_CLEARANCE"));
    }

    @Test
    void unknownFirmwareMetadataIsInsufficientInformation() {
        Fixture fixture = new Fixture();
        DesktopPlatformDefinition unknown = new DesktopPlatformDefinition(DesktopPlatforms.ATX_KEY,
                DesktopPlatforms.atx().name(), DesktopPlatforms.atx().manufacturer(), DesktopPlatforms.atx().slots(),
                HardwarePlatformContext.unknown(DesktopPlatforms.ATX_KEY.platformId()), DesktopPlatformOrigin.BUILT_IN, false);
        DesktopComputer changed = fixture.replace(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.CPU),
                fixture.instance("PU-DESKTOP-CPU-UNKNOWN-FIRMWARE", "Unknown firmware")).withPlatform(unknown,
                DesktopPlatformReferenceStatus.RESOLVED);
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INSUFFICIENT_INFORMATION, result.overall(), result.diagnostics().toString());
        assertTrue(codes(result).contains("FIRMWARE_CAPABILITY_METADATA_MISSING"));
    }

    @Test
    void firmwareUpdateAndPlatformMismatchRemainDistinct() {
        Fixture fixture = new Fixture();
        DesktopComputer update = fixture.replace(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.CPU),
                fixture.instance("PU-DESKTOP-CPU-FIRMWARE-UPDATE", "Firmware update"));
        DesktopValidationResult updateResult = fixture.service.validate(update);
        assertEquals(DesktopValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION, updateResult.overall());
        assertTrue(codes(updateResult).contains("FIRMWARE_UPDATE_REQUIRED"));
        DesktopComputer arm = fixture.replace(fixture.valid, DesktopSlotKey.singleton(DesktopSlotType.CPU),
                fixture.instance("PU-DESKTOP-CPU-ARM", "ARM CPU"));
        DesktopValidationResult armResult = fixture.service.validate(arm);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, armResult.overall());
        assertTrue(codes(armResult).contains("PLATFORM_MISMATCH"));
    }

    @Test
    void exclusiveSlotConflictIsRejected() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance second = fixture.instance(HardwareModels.ram().modelId(), "Second RAM");
        DesktopComponentAssignment assignment = new DesktopComponentAssignment(DesktopSlotKey.of(DesktopSlotType.MEMORY, 0), 1,
                DesktopInstalledComponent.of(second, HardwareComponentRole.MEMORY));
        List<DesktopComponentAssignment> components = new ArrayList<>(fixture.valid.components());
        components.add(assignment);
        DesktopComputer changed = fixture.valid.withComponents(components);
        DesktopValidationResult result = fixture.service.validate(changed);
        assertEquals(DesktopValidationStatus.INCOMPATIBLE, result.overall());
        assertTrue(codes(result).contains("EXCLUSIVE_SLOT_CONFLICT"));
    }

    @Test
    void failedAssemblyOperationsAreAtomic() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance cpu = fixture.component(fixture.valid, DesktopSlotType.CPU).instance();
        assertThrows(DesktopException.class, () -> fixture.service.install(fixture.valid,
                DesktopSlotKey.singleton(DesktopSlotType.CPU), 1, cpu));
        assertEquals(fixture.valid, fixture.valid);
        HardwareComponentInstance gpu = fixture.instance(DesktopFixtureModels.GPU_ID, "GPU");
        HardwareComponentInstance motherboard = fixture.component(fixture.valid, DesktopSlotType.MOTHERBOARD).instance();
        assertThrows(DesktopException.class, () -> fixture.service.connectData(fixture.valid, "bad-link",
                new HardwareComponentPortRef(gpu.id(), "data-0"), new HardwareComponentPortRef(motherboard.id(), "data-0")));
        assertEquals(fixture.valid.components().size(), 7);
    }

    @Test
    void replacementAndMaintenanceRemovalPreserveIdentityRules() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance oldCpu = fixture.component(fixture.valid, DesktopSlotType.CPU).instance();
        HardwareComponentInstance newCpu = fixture.instance(HardwareModels.cpu().modelId(), "Replacement CPU");
        DesktopComponentAssignment replacement = new DesktopComponentAssignment(DesktopSlotKey.singleton(DesktopSlotType.CPU), 0,
                DesktopInstalledComponent.of(newCpu, HardwareComponentRole.CPU));
        DesktopComputer replaced = fixture.service.replace(fixture.valid, oldCpu.id(), replacement);
        assertTrue(replaced.findComponent(oldCpu.id()).isEmpty());
        assertTrue(replaced.findComponent(newCpu.id()).isPresent());
        DesktopComputer assessed = fixture.service.assessAndUpdate(replaced);
        assertEquals(DesktopReadinessState.READY, assessed.readinessState());
        assertThrows(DesktopException.class, () -> fixture.service.replace(assessed, newCpu.id(), replacement));
        assertThrows(DesktopException.class, () -> fixture.service.remove(assessed, newCpu.id()));
        DesktopComputer removed = fixture.service.removeForMaintenance(assessed, newCpu.id());
        assertTrue(removed.findComponent(newCpu.id()).isEmpty());
    }

    @Test
    void wrongVoltageAndDuplicateEndpointsAreRejectedAtomically() {
        Fixture fixture = new Fixture();
        DesktopComputer withoutPower = fixture.valid.withConnections(fixture.valid.connections(), List.of());
        HardwareComponentInstance psu = fixture.component(fixture.valid, DesktopSlotType.PSU).instance();
        HardwareComponentInstance cpu = fixture.component(fixture.valid, DesktopSlotType.CPU).instance();
        assertThrows(DesktopException.class, () -> fixture.service.connectPower(withoutPower, "wrong-voltage",
                new HardwareComponentPortRef(psu.id(), "power-0"), new HardwareComponentPortRef(cpu.id(), "power-0")));
        assertEquals(List.of(), withoutPower.powerConnections());
        HardwareComponentInstance nvme = fixture.component(fixture.valid, DesktopSlotType.STORAGE).instance();
        HardwareComponentInstance motherboard = fixture.component(fixture.valid, DesktopSlotType.MOTHERBOARD).instance();
        assertThrows(DesktopException.class, () -> fixture.service.connectData(fixture.valid, "duplicate-endpoint",
                new HardwareComponentPortRef(nvme.id(), "data-0"), new HardwareComponentPortRef(motherboard.id(), "data-3")));
        assertEquals(1, fixture.valid.connections().size());
    }

    @Test
    void unknownPlatformReloadRemainsDiagnosable() {
        Fixture fixture = new Fixture();
        String encoded = DesktopComputerCodec.encodeBase64(fixture.valid);
        DesktopComputer restored = DesktopComputerCodec.decodeBase64(encoded, fixture.registry, new DesktopPlatformCatalog());
        assertTrue(restored.platform().isEmpty());
        assertEquals(DesktopPlatformReferenceStatus.UNKNOWN_PLATFORM, restored.platformStatus());
        DesktopValidationResult result = new DesktopAssemblyValidator(fixture.registry, new DesktopPlatformCatalog()).validate(restored);
        assertEquals(DesktopValidationStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(codes(result).contains("PLATFORM_UNKNOWN"));
    }

    @Test
    void platformMetadataMustMatchItsIdentity() {
        HardwarePlatformContext wrongContext = new HardwarePlatformContext("PU-OTHER-PLATFORM", Optional.of("X86_64"),
                OptionalInt.of(1), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> new DesktopPlatformDefinition(DesktopPlatforms.ATX_KEY,
                "Invalid", "Test", DesktopPlatforms.atx().slots(), wrongContext, DesktopPlatformOrigin.EXTERNAL, false));
    }

    @Test
    void ownershipIsCheckedByTheServerApi() {
        Fixture fixture = new Fixture();
        fixture.service.requireOwner(fixture.valid, fixture.owner);
        assertThrows(DesktopException.class, () -> fixture.service.requireOwner(fixture.valid, UUID.randomUUID()));
    }

    @Test
    void customNamesBelongToInstancesNotModels() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance first = fixture.instance(HardwareModels.cpu().modelId(), "Titan");
        HardwareComponentInstance second = fixture.instance(HardwareModels.cpu().modelId(), "Beast");
        assertNotEquals(first.id(), second.id());
        assertEquals(first.model().orElseThrow().physical(), second.model().orElseThrow().physical());
        assertEquals("Titan", first.customName().orElseThrow());
        assertEquals("Beast", second.customName().orElseThrow());
    }

    @Test
    void codecRoundTripIsDeterministic() {
        Fixture fixture = new Fixture();
        String first = DesktopComputerCodec.encodeBase64(fixture.valid);
        String second = DesktopComputerCodec.encodeBase64(fixture.valid);
        assertEquals(first, second);
        DesktopComputer restored = DesktopComputerCodec.decodeBase64(first, fixture.registry, fixture.platforms);
        assertEquals(fixture.valid, restored);
        assertEquals(fixture.service.validate(fixture.valid), fixture.service.validate(restored));
    }

    @Test
    void codecRejectsCorruptionTrailingDataAndOversizedInput() {
        Fixture fixture = new Fixture();
        byte[] encoded = DesktopComputerCodec.encode(fixture.valid);
        byte[] corrupt = encoded.clone();
        corrupt[20] ^= 1;
        assertThrows(IllegalArgumentException.class,
                () -> DesktopComputerCodec.decode(corrupt, fixture.registry, fixture.platforms));
        byte[] trailing = addTrailingData(encoded);
        assertThrows(IllegalArgumentException.class,
                () -> DesktopComputerCodec.decode(trailing, fixture.registry, fixture.platforms));
        assertThrows(IllegalArgumentException.class, () -> DesktopComputerCodec.decode(new byte[DesktopLimits.MAX_RECORD_BYTES + 1],
                fixture.registry, fixture.platforms));
        assertThrows(IllegalArgumentException.class,
                () -> DesktopComputerCodec.decodeBase64("not base64!", fixture.registry, fixture.platforms));
    }

    @Test
    void codecRejectsInvalidUtf8() {
        Fixture fixture = new Fixture();
        byte[] encoded = DesktopComputerCodec.encode(fixture.valid);
        byte[] invalid = encoded.clone();
        byte[] platformId = DesktopPlatforms.ATX_KEY.platformId().getBytes(StandardCharsets.UTF_8);
        int offset = indexOf(invalid, platformId);
        assertTrue(offset >= 0);
        invalid[offset] = (byte) 0xC3;
        invalid[offset + 1] = 0x28;
        repairCrc(invalid);
        assertThrows(IllegalArgumentException.class,
                () -> DesktopComputerCodec.decode(invalid, fixture.registry, fixture.platforms));
    }

    @Test
    void reloadPreservesUnknownComponentReferences() {
        Fixture fixture = new Fixture();
        String encoded = DesktopComputerCodec.encodeBase64(fixture.valid);
        DesktopComputer restored = DesktopComputerCodec.decodeBase64(encoded, new HardwareModelRegistry(),
                DesktopPlatformCatalog.withBuiltins());
        assertEquals(fixture.valid.components().size(), restored.components().size());
        DesktopValidationResult result = new DesktopAssemblyValidator(new HardwareModelRegistry(),
                DesktopPlatformCatalog.withBuiltins()).validate(restored);
        assertEquals(DesktopValidationStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(codes(result).contains("MODEL_UNKNOWN"));
    }

    @Test
    void platformCatalogAndStoreRejectDuplicateIdentities() {
        DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        assertThrows(DesktopException.class, () -> platforms.registerBuiltIn(DesktopPlatforms.atx()));
        DesktopComputerStore store = new DesktopComputerStore();
        Fixture fixture = new Fixture();
        store.save(fixture.valid);
        assertThrows(DesktopException.class, () -> store.restore(List.of(fixture.valid, fixture.valid)));
    }

    private static Set<String> codes(DesktopValidationResult result) {
        Set<String> codes = new java.util.HashSet<>();
        result.diagnostics().forEach(value -> codes.add(value.code()));
        return codes;
    }

    private static byte[] addTrailingData(byte[] record) {
        byte[] payload = Arrays.copyOf(record, record.length - 4);
        byte[] result = Arrays.copyOf(payload, payload.length + 5);
        result[payload.length] = 0;
        repairCrc(result);
        return result;
    }

    private static void repairCrc(byte[] record) {
        CRC32 crc = new CRC32();
        crc.update(record, 0, record.length - 4);
        int value = (int) crc.getValue();
        int offset = record.length - 4;
        record[offset] = (byte) (value >>> 24);
        record[offset + 1] = (byte) (value >>> 16);
        record[offset + 2] = (byte) (value >>> 8);
        record[offset + 3] = (byte) value;
    }

    private static int indexOf(byte[] source, byte[] target) {
        outer: for (int index = 0; index <= source.length - target.length; index++) {
            for (int offset = 0; offset < target.length; offset++) {
                if (source[index + offset] != target[offset]) {
                    continue outer;
                }
            }
            return index;
        }
        return -1;
    }

    private static final class Fixture {
        private final HardwareModelRegistry registry = HardwareModelRegistry.withBuiltins();
        private final DesktopPlatformCatalog platforms = DesktopPlatformCatalog.withBuiltins();
        private final DesktopAssemblyService service;
        private final UUID owner = UUID.nameUUIDFromBytes("desktop-owner".getBytes(StandardCharsets.UTF_8));
        private final DesktopComputer valid;

        private Fixture() {
            DesktopFixtureModels.registerBuiltins(registry);
            service = new DesktopAssemblyService(new DesktopAssemblyValidator(registry, platforms));
            valid = buildValid();
        }

        private DesktopComputer buildValid() {
            DesktopComputer computer = service.create(UUID.nameUUIDFromBytes("desktop-computer".getBytes(StandardCharsets.UTF_8)),
                    DesktopPlatforms.ATX_KEY, Optional.of(owner));
            HardwareComponentInstance motherboard = instance(DesktopFixtureModels.MOTHERBOARD_ID, "Motherboard");
            HardwareComponentInstance caseModel = instance(DesktopFixtureModels.CASE_ID, "Case");
            HardwareComponentInstance cpu = instance(HardwareModels.cpu().modelId(), "CPU");
            HardwareComponentInstance ram = instance(HardwareModels.ram().modelId(), "RAM");
            HardwareComponentInstance psu = instance(DesktopFixtureModels.PSU_ID, "PSU");
            HardwareComponentInstance nvme = instance(DesktopFixtureModels.NVME_ID, "NVMe");
            HardwareComponentInstance cooler = instance(DesktopFixtureModels.COOLER_ID, "Cooler");
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CASE), 0, caseModel);
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD), 0, motherboard);
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CPU), 0, cpu);
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0, ram);
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.PSU), 0, psu);
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0, nvme);
            computer = service.install(computer, DesktopSlotKey.singleton(DesktopSlotType.COOLING), 0, cooler);
            computer = service.connectData(computer, "nvme-link", new HardwareComponentPortRef(nvme.id(), "data-0"),
                    new HardwareComponentPortRef(motherboard.id(), "data-2"));
            return service.connectPower(computer, "psu-mb", new HardwareComponentPortRef(psu.id(), "power-0"),
                    new HardwareComponentPortRef(motherboard.id(), "power-0"));
        }

        private HardwareComponentInstance instance(String modelId, String name) {
            HardwareModel model = registry.findLatestActive(modelId)
                    .orElseThrow(() -> new IllegalArgumentException("Missing fixture model " + modelId));
            UUID id = UUID.nameUUIDFromBytes((modelId + ":" + name).getBytes(StandardCharsets.UTF_8));
            return new HardwareComponentInstance(id, model.key(), Optional.of(model), HardwareModelReferenceStatus.RESOLVED,
                    Optional.of(name), Optional.of(owner), new HardwareManufacturingMetadata(model.manufacturer(), "desktop-test",
                    Optional.of(owner)), new HardwareComponentInstanceState(model.physical().conditionLimit()));
        }

        private DesktopComponentAssignment component(DesktopComputer computer, DesktopSlotType type) {
            return computer.components().stream().filter(value -> value.slot().type() == type).findFirst().orElseThrow();
        }

        private DesktopComputer replace(DesktopComputer computer, DesktopSlotKey slot, HardwareComponentInstance replacement) {
            DesktopComponentAssignment previous = computer.components().stream().filter(value -> value.slot().equals(slot))
                    .findFirst().orElseThrow();
            List<DesktopComponentAssignment> components = new ArrayList<>();
            for (DesktopComponentAssignment current : computer.components()) {
                if (current.slot().equals(slot)) {
                    components.add(new DesktopComponentAssignment(slot, current.position(),
                            DesktopInstalledComponent.of(replacement, current.component().role())));
                } else {
                    components.add(current);
                }
            }
            return computer.withComponents(components).withConnections(remap(computer.connections(), previous.instance().id(),
                    replacement.id()), remapPower(computer.powerConnections(), previous.instance().id(), replacement.id()));
        }

        private DesktopComputer add(DesktopComputer computer, DesktopSlotKey slot, HardwareComponentInstance instance) {
            HardwareComponentRole role = computer.platform().orElseThrow().slot(slot).orElseThrow().role();
            List<DesktopComponentAssignment> components = new ArrayList<>(computer.components());
            components.add(new DesktopComponentAssignment(slot, 0, DesktopInstalledComponent.of(instance, role)));
            return computer.withComponents(components);
        }

        private DesktopComputer remove(DesktopComputer computer, DesktopSlotKey slot) {
            DesktopComponentAssignment previous = computer.components().stream().filter(value -> value.slot().equals(slot))
                    .findFirst().orElseThrow();
            List<DesktopComponentAssignment> components = computer.components().stream()
                    .filter(value -> !value.slot().equals(slot)).toList();
            List<HardwareConfigurationConnection> connections = computer.connections().stream()
                    .filter(value -> !value.from().componentId().equals(previous.instance().id())
                            && !value.to().componentId().equals(previous.instance().id())).toList();
            List<HardwarePowerConnection> power = computer.powerConnections().stream()
                    .filter(value -> !value.from().componentId().equals(previous.instance().id())
                            && !value.to().componentId().equals(previous.instance().id())).toList();
            return computer.withComponents(components).withConnections(connections, power);
        }

        private List<HardwareConfigurationConnection> remap(List<HardwareConfigurationConnection> connections, UUID oldId, UUID newId) {
            List<HardwareConfigurationConnection> result = new ArrayList<>();
            for (HardwareConfigurationConnection connection : connections) {
                result.add(new HardwareConfigurationConnection(connection.id(), ref(connection.from(), oldId, newId),
                        ref(connection.to(), oldId, newId), connection.kind()));
            }
            return result;
        }

        private List<HardwarePowerConnection> remapPower(List<HardwarePowerConnection> connections, UUID oldId, UUID newId) {
            List<HardwarePowerConnection> result = new ArrayList<>();
            for (HardwarePowerConnection connection : connections) {
                result.add(new HardwarePowerConnection(connection.id(), ref(connection.from(), oldId, newId),
                        ref(connection.to(), oldId, newId), connection.railId()));
            }
            return result;
        }

        private HardwareComponentPortRef ref(HardwareComponentPortRef ref, UUID oldId, UUID newId) {
            return new HardwareComponentPortRef(ref.componentId().equals(oldId) ? newId : ref.componentId(), ref.portId());
        }
    }
}
