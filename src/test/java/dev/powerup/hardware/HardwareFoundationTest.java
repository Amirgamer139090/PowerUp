package dev.powerup.hardware;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HardwareFoundationTest {
    private static final HardwareManufacturingMetadata MANUFACTURING = new HardwareManufacturingMetadata(
            "Test Factory", "batch-1", Optional.empty());

    @Test
    void registryIsDeterministicAndHandlesRevisionsAndDuplicates() {
        HardwareModelRegistry registry = HardwareModelRegistry.withBuiltins();
        HardwareModel cpu = registry.find("PU-CPU-08C-35", 1).orElseThrow();
        assertEquals(cpu, registry.findLatest("PU-CPU-08C-35").orElseThrow());
        assertEquals(List.of(cpu.modelId(), "PU-DDR5-16GB-5600"),
                registry.models().stream().map(HardwareModel::modelId).sorted().toList());
        assertThrows(HardwareModelDefinitionException.class, () -> registry.registerBuiltIn(cpu));
        HardwareModel revisionTwo = copyWithKey(cpu, new HardwareModelKey(cpu.modelId(), 2));
        registry.registerBuiltIn(revisionTwo);
        assertEquals(revisionTwo, registry.findLatest(cpu.modelId()).orElseThrow());
        assertEquals(HardwareModelReferenceStatus.UNSUPPORTED_REVISION,
                registry.resolve(cpu.modelId(), 99).status());
        assertEquals(HardwareModelReferenceStatus.UNKNOWN_MODEL, registry.resolve("missing", 1).status());
    }

    @Test
    void modelValidationRejectsInvalidTypedCombinations() {
        HardwareModel cpu = HardwareModels.cpu();
        HardwareModelDefinitionException error = assertThrows(HardwareModelDefinitionException.class,
                () -> new HardwareModel(cpu.key(), HardwareCategory.MEMORY, HardwareSubtype.CPU, cpu.modelName(),
                        cpu.manufacturer(), cpu.physical(), cpu.electrical(), cpu.interfaces(), cpu.performance(),
                        cpu.compatibilityRequirements(), cpu.requiredTechnologies(), cpu.provenance(), cpu.origin(), false));
        assertFalse(error.diagnostics().isEmpty());
        assertThrows(HardwareModelDefinitionException.class, () -> new HardwareModel(cpu.key(),
                HardwareCategory.PROCESSING, HardwareSubtype.CPU, cpu.modelName(), cpu.manufacturer(), cpu.physical(),
                cpu.electrical(), cpu.interfaces(),
                new HardwareMemoryPerformance(1024, 5_600, OptionalDouble.empty(), HardwareMemoryTechnology.DDR5),
                cpu.compatibilityRequirements(), cpu.requiredTechnologies(), cpu.provenance(), cpu.origin(), false));
        assertThrows(IllegalArgumentException.class, () -> new HardwareProcessingPerformance(0, 1, 1,
                OptionalDouble.empty(), 0, OptionalDouble.empty(), OptionalDouble.empty()));
        assertThrows(IllegalArgumentException.class, () -> new HardwareElectricalSpec(OptionalDouble.of(1), 10,
                OptionalDouble.empty(), Set.of(), OptionalDouble.of(0.5), OptionalDouble.empty(),
                OptionalDouble.empty()));
    }

    @Test
    void originChannelsRemainSeparate() {
        HardwareModelRegistry registry = new HardwareModelRegistry();
        HardwareModel custom = copyWithOrigin(HardwareModels.cpu(), HardwareModelOrigin.CUSTOM);
        assertThrows(HardwareModelDefinitionException.class, () -> registry.registerBuiltIn(custom));
        assertThrows(HardwareModelDefinitionException.class, () -> registry.registerExternal(HardwareModels.cpu()));
        assertThrows(HardwareModelDefinitionException.class, () -> registry.register(HardwareModels.cpu()));
        registry.register(custom);
        assertEquals(custom, registry.find(custom.key()).orElseThrow());
    }

    @Test
    void instancesShareSpecificationsButKeepIndependentIdentityAndNames() {
        HardwareModel model = HardwareModels.cpu();
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        HardwareComponentInstance first = HardwareComponentInstance.create(model, "Titan", ownerA, MANUFACTURING);
        HardwareComponentInstance second = HardwareComponentInstance.create(model, "Beast", ownerB, MANUFACTURING);
        assertNotEquals(first.id(), second.id());
        assertEquals(first.model(), second.model());
        assertEquals(first.model().orElseThrow().physical(), second.model().orElseThrow().physical());
        assertEquals(Optional.of("Titan"), first.customName());
        assertEquals(Optional.of("Beast"), second.customName());
        HardwareComponentInstance renamed = first.withCustomName("Titan Prime");
        assertEquals(Optional.of("Titan"), first.customName());
        assertEquals(Optional.of("Titan Prime"), renamed.customName());
        assertEquals(first.id(), renamed.id());
    }

    @Test
    void customNamesAndConditionStateAreValidated() {
        HardwareModel model = HardwareModels.cpu();
        HardwareComponentInstance instance = HardwareComponentInstance.create(model, "Titan ⚡", null, MANUFACTURING);
        assertEquals(Optional.of("Titan ⚡"), instance.customName());
        assertThrows(IllegalArgumentException.class,
                () -> HardwareComponentInstance.create(model, "", null, MANUFACTURING));
        assertThrows(IllegalArgumentException.class,
                () -> HardwareComponentInstance.create(model, "bad\nname", null, MANUFACTURING));
        assertThrows(IllegalArgumentException.class,
                () -> HardwareComponentInstance.create(model, " Titan", null, MANUFACTURING));
        assertThrows(IllegalArgumentException.class,
                () -> HardwareComponentInstance.create(model, "x".repeat(65), null, MANUFACTURING));
        int limit = model.physical().conditionLimit();
        HardwareComponentInstance damaged = instance.withCondition(limit - 1);
        assertEquals(limit - 1, damaged.condition());
        assertEquals(limit, instance.condition());
        assertThrows(IllegalArgumentException.class, () -> instance.withCondition(limit + 1));
        assertEquals(limit, model.physical().conditionLimit());
    }

    @Test
    void modelCodecRoundTripsEveryPerformanceVariantDeterministically() {
        List<HardwareModel> models = List.of(HardwareModels.cpu(), HardwareModels.ram(),
                model(HardwareCategory.STORAGE, HardwareSubtype.NVME_SSD,
                        new HardwareStoragePerformance(1_000_000_000_000L, 7_000, 6_500,
                                OptionalDouble.of(100), 4)),
                model(HardwareCategory.POWER, HardwareSubtype.PSU,
                        new HardwarePowerPerformance(OptionalDouble.of(1_000), 850,
                                HardwarePowerChemistry.PSU)),
                model(HardwareCategory.COOLING, HardwareSubtype.CASE_FAN,
                        new HardwareCoolingPerformance(OptionalDouble.of(80), OptionalDouble.of(25),
                                OptionalDouble.empty(), OptionalDouble.empty())),
                model(HardwareCategory.CONNECTIVITY_EXPANSION, HardwareSubtype.NETWORK_CARD,
                        new HardwareConnectivityPerformance(OptionalDouble.of(10_000), 0,
                                OptionalDouble.empty(), 8)),
                model(HardwareCategory.PERIPHERAL, HardwareSubtype.MONITOR,
                        new HardwarePeripheralPerformance(3_840, 2_160, OptionalDouble.of(144),
                                OptionalDouble.of(1), OptionalDouble.empty(), OptionalDouble.empty(), 0)),
                model(HardwareCategory.PLATFORM, HardwareSubtype.MOTHERBOARD,
                        new HardwarePlatformPerformance(4, 2, 4, 128_000_000_000L, 500)));
        for (HardwareModel model : models) {
            byte[] encoded = HardwareModelCodec.encode(model);
            HardwareModel decoded = HardwareModelCodec.decode(encoded);
            assertEquals(model, decoded);
            assertArrayEquals(encoded, HardwareModelCodec.encode(decoded));
            assertEquals(model, HardwareModelCodec.decodeBase64(HardwareModelCodec.encodeBase64(model)));
        }
    }

    @Test
    void instanceCodecPreservesNamesOwnersAndConditionAcrossReload() {
        HardwareModelRegistry registry = HardwareModelRegistry.withBuiltins();
        HardwareModel model = registry.find(HardwareModels.cpu().key()).orElseThrow();
        UUID owner = UUID.randomUUID();
        HardwareComponentInstance instance = HardwareComponentInstance.create(model, "Titan", owner,
                new HardwareManufacturingMetadata("Factory", "batch-7", Optional.of(owner))).withCondition(42);
        byte[] encoded = HardwareComponentInstanceCodec.encode(instance);
        HardwareComponentInstance restored = HardwareComponentInstanceCodec.decode(encoded, registry);
        assertEquals(instance, restored);
        assertEquals(Optional.of("Titan"), restored.customName());
        assertEquals(Optional.of(owner), restored.owner());
        assertEquals(42, restored.condition());
        assertEquals(instance, HardwareComponentInstanceCodec.decodeBase64(
                HardwareComponentInstanceCodec.encodeBase64(instance), registry));
    }

    @Test
    void unknownUnsupportedAndObsoleteReferencesDoNotLoseInstanceData() {
        HardwareModelRegistry registry = HardwareModelRegistry.withBuiltins();
        HardwareModel model = registry.find(HardwareModels.cpu().key()).orElseThrow();
        HardwareComponentInstance instance = HardwareComponentInstance.create(model, "Beast", null, MANUFACTURING)
                .withCondition(17);
        byte[] encoded = HardwareComponentInstanceCodec.encode(instance);
        HardwareComponentInstance unknown = HardwareComponentInstanceCodec.decode(encoded, new HardwareModelRegistry());
        assertEquals(HardwareModelReferenceStatus.UNKNOWN_MODEL, unknown.referenceStatus());
        assertTrue(unknown.model().isEmpty());
        assertEquals(Optional.of("Beast"), unknown.customName());
        assertEquals(17, unknown.condition());
        assertFalse(unknown.isOperational());

        HardwareModelKey unsupportedKey = new HardwareModelKey(model.modelId(), 99);
        HardwareComponentInstance unsupported = new HardwareComponentInstance(instance.id(), unsupportedKey,
                Optional.empty(), HardwareModelReferenceStatus.UNSUPPORTED_REVISION, instance.customName(),
                instance.owner(), instance.manufacturing(), instance.state());
        assertEquals(HardwareModelReferenceStatus.UNSUPPORTED_REVISION,
                HardwareComponentInstanceCodec.decode(HardwareComponentInstanceCodec.encode(unsupported), registry)
                        .referenceStatus());

        HardwareModel obsolete = copyWithObsolete(model, true);
        HardwareModelRegistry obsoleteRegistry = new HardwareModelRegistry();
        obsoleteRegistry.registerBuiltIn(obsolete);
        assertEquals(HardwareModelReferenceStatus.OBSOLETE_REVISION, obsoleteRegistry.resolve(model.key()).status());
        HardwareComponentInstance obsoleteInstance = new HardwareComponentInstance(instance.id(), model.key(),
                Optional.of(obsolete), HardwareModelReferenceStatus.OBSOLETE_REVISION, instance.customName(),
                instance.owner(), instance.manufacturing(), instance.state());
        assertEquals(HardwareModelReferenceStatus.OBSOLETE_REVISION, HardwareComponentInstanceCodec.decode(
                HardwareComponentInstanceCodec.encode(obsoleteInstance), obsoleteRegistry).referenceStatus());
    }

    @Test
    void codecsRejectCorruptionTrailingDataAndOversizedInput() {
        byte[] model = HardwareModelCodec.encode(HardwareModels.cpu());
        byte[] corrupted = model.clone();
        corrupted[corrupted.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> HardwareModelCodec.decode(corrupted));
        assertThrows(IllegalArgumentException.class,
                () -> HardwareModelCodec.decode(Arrays.copyOf(model, model.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> HardwareModelCodec.decode(new byte[16_385]));

        HardwareComponentInstance instance = HardwareComponentInstance.create(HardwareModels.cpu());
        byte[] instanceRecord = HardwareComponentInstanceCodec.encode(instance);
        byte[] badInstance = instanceRecord.clone();
        badInstance[badInstance.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class,
                () -> HardwareComponentInstanceCodec.decode(badInstance, HardwareModelRegistry.withBuiltins()));
        assertThrows(IllegalArgumentException.class, () -> HardwareComponentInstanceCodec.decode(
                Arrays.copyOf(instanceRecord, instanceRecord.length + 1), HardwareModelRegistry.withBuiltins()));
        assertThrows(IllegalArgumentException.class, () -> HardwareComponentInstanceCodec.decode(new byte[4_097],
                HardwareModelRegistry.withBuiltins()));
        assertThrows(IllegalArgumentException.class,
                () -> HardwareComponentInstanceCodec.decodeBase64("not base64", HardwareModelRegistry.withBuiltins()));
    }

    @Test
    void codecsRejectUnsupportedVersionsWithValidChecksums() {
        byte[] model = HardwareModelCodec.encode(HardwareModels.cpu());
        assertThrows(IllegalArgumentException.class, () -> HardwareModelCodec.decode(withVersion(model, 2)));
        HardwareComponentInstance instance = HardwareComponentInstance.create(HardwareModels.cpu());
        byte[] instanceRecord = HardwareComponentInstanceCodec.encode(instance);
        assertThrows(IllegalArgumentException.class, () -> HardwareComponentInstanceCodec.decode(
                withVersion(instanceRecord, 2), HardwareModelRegistry.withBuiltins()));
    }

    @Test
    void taxonomyCoversTheFoundationFamilies() {
        assertEquals(HardwareCategory.PROCESSING, HardwareSubtype.MICROCONTROLLER.category());
        assertEquals(HardwareCategory.MEMORY, HardwareSubtype.VRAM.category());
        assertEquals(HardwareCategory.STORAGE, HardwareSubtype.FUTURE_STORAGE.category());
        assertEquals(HardwareCategory.POWER, HardwareSubtype.POWER_CONTROLLER.category());
        assertEquals(HardwareCategory.COOLING, HardwareSubtype.RADIATOR_PUMP.category());
        assertEquals(HardwareCategory.CONNECTIVITY_EXPANSION, HardwareSubtype.CONTROLLER.category());
        assertEquals(HardwareCategory.PLATFORM, HardwareSubtype.SERVER_CHASSIS_BACKPLANE.category());
        assertEquals(HardwareCategory.PERIPHERAL, HardwareSubtype.PRINTER.category());
    }

    private static byte[] withVersion(byte[] record, int version) {
        byte[] result = record.clone();
        result[4] = (byte) (version >>> 8);
        result[5] = (byte) version;
        HardwareCodecIO.putInt(result, result.length - 4,
                (int) HardwareCodecIO.crc(result, 0, result.length - 4));
        return result;
    }

    private static HardwareModel model(HardwareCategory category, HardwareSubtype subtype,
                                       HardwarePerformanceSpec performance) {
        return new HardwareModel(new HardwareModelKey("TEST-" + subtype.name(), 1), category, subtype, "Test Model",
                "Test Manufacturer", new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.PERIPHERAL, 10, 10, 10,
                        OptionalDouble.empty(), 100, Set.of(), Set.of()),
                new HardwareElectricalSpec(OptionalDouble.empty(), 0, OptionalDouble.empty(), Set.of(),
                        OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty()), List.of(), performance,
                Set.of(), Set.of(), new HardwareModelProvenance("test", "Test", "test:docs"),
                HardwareModelOrigin.CUSTOM, false);
    }

    private static HardwareModel copyWithKey(HardwareModel model, HardwareModelKey key) {
        return new HardwareModel(key, model.category(), model.subtype(), model.modelName(), model.manufacturer(),
                model.physical(), model.electrical(), model.interfaces(), model.performance(),
                model.compatibilityRequirements(), model.requiredTechnologies(), model.provenance(), model.origin(),
                model.obsolete());
    }

    private static HardwareModel copyWithOrigin(HardwareModel model, HardwareModelOrigin origin) {
        return new HardwareModel(model.key(), model.category(), model.subtype(), model.modelName(), model.manufacturer(),
                model.physical(), model.electrical(), model.interfaces(), model.performance(),
                model.compatibilityRequirements(), model.requiredTechnologies(), model.provenance(), origin,
                model.obsolete());
    }

    private static HardwareModel copyWithObsolete(HardwareModel model, boolean obsolete) {
        return new HardwareModel(model.key(), model.category(), model.subtype(), model.modelName(), model.manufacturer(),
                model.physical(), model.electrical(), model.interfaces(), model.performance(),
                model.compatibilityRequirements(), model.requiredTechnologies(), model.provenance(), model.origin(),
                obsolete);
    }
}
