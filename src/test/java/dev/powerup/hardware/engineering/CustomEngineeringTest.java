package dev.powerup.hardware.engineering;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareCompatibilityRequirement;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModelOrigin;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwareProcessingPerformance;
import dev.powerup.hardware.HardwareStoragePerformance;
import dev.powerup.hardware.HardwareTechnology;
import dev.powerup.hardware.manufacturing.ManufacturingCatalog;
import dev.powerup.hardware.manufacturing.ManufacturingDefinition;
import dev.powerup.hardware.manufacturing.ManufacturingEnergy;
import dev.powerup.hardware.manufacturing.ManufacturingEnergyUnit;
import dev.powerup.hardware.manufacturing.ManufacturingJob;
import dev.powerup.hardware.manufacturing.ManufacturingJobStatus;
import dev.powerup.hardware.manufacturing.ManufacturingModels;
import dev.powerup.hardware.manufacturing.ManufacturingResourceLedger;
import dev.powerup.hardware.manufacturing.ManufacturingService;
import dev.powerup.hardware.manufacturing.ManufacturingStationRegistry;
import dev.powerup.hardware.manufacturing.ManufacturingStations;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CustomEngineeringTest {
    private static final String PROFILE = "PU-ENG-TIER1";
    private static final String STATION = "precision-assembly";

    @Test
    void profilesAndQuantitiesAreBoundedAndValidated() {
        EngineeringProfileRegistry profiles = EngineeringProfileRegistry.withBuiltins();
        assertEquals(2, profiles.size());
        assertThrows(EngineeringException.class, () -> profiles.register(EngineeringProfiles.tier1()));
        assertThrows(EngineeringException.class, () -> profiles.require("missing"));
        assertThrows(IllegalArgumentException.class, () -> EngineeringQuantity.of(-1, EngineeringUnit.COUNT));
        assertThrows(IllegalArgumentException.class, () -> EngineeringQuantity.of(Double.NaN, EngineeringUnit.VOLTS));
        assertThrows(IllegalArgumentException.class,
                () -> EngineeringQuantity.of("1000000000000000001", EngineeringUnit.COUNT));
        assertEquals(1.5, EngineeringProfiles.tier1().limit(EngineeringLimitKey.MAX_VOLTAGE_VOLTS).value().doubleValue());
    }

    @Test
    void designsAreImmutableAndDefensivelyCopied() {
        UUID owner = UUID.randomUUID();
        List<HardwareInterfaceSpec> interfaces = new ArrayList<>(HardwareModels.cpu().interfaces());
        Set<HardwareTechnology> technologies = new java.util.HashSet<>(HardwareModels.cpu().requiredTechnologies());
        EngineeringDesign design = cpuBuilder("immutable", owner).interfaces(interfaces).requiredTechnologies(technologies).build();
        interfaces.clear();
        technologies.clear();
        assertEquals(1, design.interfaces().size());
        assertEquals(2, design.requiredTechnologies().size());
        EngineeringDesign renamed = design.toBuilder().displayName("Renamed").build();
        assertEquals("Demo CPU", design.displayName());
        assertEquals("Renamed", renamed.displayName());
        assertNotEquals(design, renamed);
        assertThrows(UnsupportedOperationException.class, () -> design.interfaces().add(HardwareModels.cpu().interfaces().get(0)));
        assertThrows(IllegalArgumentException.class, () -> cpuBuilder("bad-unicode", owner).displayName("\uD800").build());
        assertThrows(IllegalArgumentException.class, () -> cpuBuilder("bad-category", owner).category(dev.powerup.hardware.HardwareCategory.MEMORY).build());
        assertThrows(IllegalArgumentException.class,
                () -> cpuBuilder("too-many-utf8-bytes", owner).displayName("⚡".repeat(128)).build());
    }

    @Test
    void validCpuAndRamDesignsHaveDeterministicValidation() {
        UUID owner = UUID.randomUUID();
        EngineeringDesignRevision cpu = cpuRevision("valid-cpu", owner);
        EngineeringValidationEngine engine = new EngineeringValidationEngine();
        EngineeringValidationResult first = engine.validate(cpu, EngineeringProfiles.tier1());
        EngineeringValidationResult second = engine.validate(cpu, EngineeringProfiles.tier1());
        assertEquals(EngineeringValidationStatus.COMPATIBLE, first.status());
        assertEquals(first, second);
        assertTrue(first.registrationEligible());
        assertTrue(first.diagnostics().isEmpty());
        EngineeringDesignRevision ram = ramRevision("valid-ram", owner);
        assertEquals(EngineeringValidationStatus.COMPATIBLE,
                engine.validate(ram, EngineeringProfiles.tier1()).status());
    }

    @Test
    void technologyPhysicalElectricalAndThermalLimitsAreEnforced() {
        UUID owner = UUID.randomUUID();
        EngineeringDesign base = cpuRevision("limits", owner).design();
        HardwareProcessingPerformance excessive = new HardwareProcessingPerformance(17, 34, 3_500,
                OptionalDouble.of(4_000), 33_554_432, OptionalDouble.of(80), OptionalDouble.empty());
        EngineeringValidationResult performance = validate(base.toBuilder().performance(excessive).build());
        assertEquals(EngineeringValidationStatus.INCOMPATIBLE, performance.status());
        assertTrue(codes(performance).contains("PERFORMANCE_LIMIT_EXCEEDED"));

        HardwarePhysicalSpec physical = new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE,
                201, 37.5, 3.5, OptionalDouble.of(10), 1_000,
                Set.of(HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET), Set.of(HardwarePhysicalSpec.SocketType.AM5));
        EngineeringValidationResult dimensions = validate(base.toBuilder().physical(physical).build());
        assertTrue(codes(dimensions).contains("DIMENSION_EXCEEDS_PROFILE"));

        HardwareElectricalSpec electrical = new HardwareElectricalSpec(OptionalDouble.of(1.2), 300,
                OptionalDouble.of(5), Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER),
                OptionalDouble.of(1.8), OptionalDouble.of(10), OptionalDouble.of(400));
        EngineeringValidationResult power = validate(base.toBuilder().electrical(electrical).build());
        assertTrue(codes(power).contains("POWER_EXCEEDS_PROFILE"));
        assertTrue(codes(power).contains("THERMAL_LIMIT_EXCEEDED"));

        HardwareElectricalSpec voltage = new HardwareElectricalSpec(OptionalDouble.of(1.6), 65,
                OptionalDouble.of(5), Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER),
                OptionalDouble.of(1.8), OptionalDouble.of(10), OptionalDouble.of(95));
        assertTrue(codes(validate(base.toBuilder().electrical(voltage).build())).contains("VOLTAGE_EXCEEDS_PROFILE"));
    }

    @Test
    void missingMetadataIsDistinctFromInvalidDesign() {
        UUID owner = UUID.randomUUID();
        EngineeringDesign base = cpuRevision("missing", owner).design();
        HardwareElectricalSpec noVoltage = new HardwareElectricalSpec(OptionalDouble.empty(), 65,
                OptionalDouble.of(5), Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER),
                OptionalDouble.of(1.8), OptionalDouble.of(10), OptionalDouble.of(95));
        EngineeringValidationResult result = validate(base.toBuilder().electrical(noVoltage).build());
        assertEquals(EngineeringValidationStatus.INSUFFICIENT_INFORMATION, result.status());
        assertTrue(codes(result).contains("MISSING_VOLTAGE_INFORMATION"));
        assertFalse(result.registrationEligible());

        EngineeringDesign noFirmware = base.toBuilder().compatibilityRequirements(base.compatibilityRequirements().stream()
                .filter(requirement -> requirement.type() != HardwareCompatibilityRequirement.Type.FIRMWARE)
                .collect(java.util.stream.Collectors.toSet())).build();
        assertTrue(codes(validate(noFirmware)).contains("MISSING_FIRMWARE_INFORMATION"));

        EngineeringDesign oldFirmware = base.toBuilder().compatibilityRequirements(Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "CPU_FIRMWARE_0", 0, 0),
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5", 1, 0))).build();
        assertEquals(EngineeringValidationStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION, validate(oldFirmware).status());
    }

    @Test
    void interfaceAndCrossParameterRulesRejectMismatches() {
        UUID owner = UUID.randomUUID();
        EngineeringDesign cpu = cpuRevision("interfaces", owner).design();
        HardwareInterfaceSpec wrongProtocol = new HardwareInterfaceSpec(HardwareInterfaceSpec.Type.USB,
                HardwareInterfaceSpec.ConnectorType.USB_C, HardwareInterfaceSpec.Protocol.USB4, 1,
                OptionalDouble.of(1000), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        EngineeringValidationResult result = validate(cpu.toBuilder().interfaces(List.of(wrongProtocol)).build());
        assertTrue(codes(result).contains("UNSUPPORTED_PROTOCOL"));
        assertTrue(codes(result).contains("CPU_BUS_MISSING"));

        EngineeringDesign ram = ramRevision("memory-mismatch", owner).design();
        HardwareInterfaceSpec ddr4 = new HardwareInterfaceSpec(HardwareInterfaceSpec.Type.DIMM,
                HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR, HardwareInterfaceSpec.Protocol.DDR4, 1,
                OptionalDouble.of(1000), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        assertTrue(codes(validate(ram.toBuilder().interfaces(List.of(ddr4)).build()))
                .contains("MEMORY_PROTOCOL_MISMATCH"));
    }

    @Test
    void storageAndTierTwoDesignsExerciseCategoryAndProfileBoundaries() {
        UUID owner = UUID.randomUUID();
        EngineeringDesignRevision storage = storageRevision("nvme", owner, 1);
        assertEquals(EngineeringValidationStatus.COMPATIBLE,
                new EngineeringValidationEngine().validate(storage, EngineeringProfiles.tier1()).status());

        HardwareModel cpu = HardwareModels.cpu();
        EngineeringDesign tierTwo = EngineeringDesign.builder().key(new EngineeringDesignKey("tier-two-cpu", 1))
                .ownerId(owner).displayName("Tier Two CPU").description("tier two").manufacturer(cpu.manufacturer())
                .category(cpu.category()).subtype(cpu.subtype()).technologyTier(2)
                .requiredCapabilities(Set.of(ManufacturingModels.PRECISION_ASSEMBLY)).physical(cpu.physical())
                .electrical(new HardwareElectricalSpec(OptionalDouble.of(1.2), 500, OptionalDouble.of(20),
                        Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), OptionalDouble.of(1.8),
                        OptionalDouble.of(30), OptionalDouble.of(600)))
                .interfaces(cpu.interfaces())
                .performance(new HardwareProcessingPerformance(32, 64, 6_000, OptionalDouble.of(7_500),
                        134_217_728, OptionalDouble.of(80), OptionalDouble.empty()))
                .compatibilityRequirements(cpu.compatibilityRequirements())
                .requiredTechnologies(Set.of(HardwareTechnology.SILICON_03NM, HardwareTechnology.PRECISION_ASSEMBLY)).build();
        EngineeringDesignRevision tierTwoRevision = new EngineeringDesignRevision(tierTwo, "PU-ENG-TIER2");
        assertEquals(EngineeringValidationStatus.COMPATIBLE,
                new EngineeringValidationEngine().validate(tierTwoRevision, EngineeringProfiles.tier2()).status());
        assertEquals(EngineeringValidationStatus.INCOMPATIBLE,
                new EngineeringValidationEngine().validate(new EngineeringDesignRevision(tierTwo, PROFILE), EngineeringProfiles.tier1()).status());
    }

    @Test
    void costEstimationIsExactDeterministicAndDoesNotConsumeResources() {
        UUID owner = UUID.randomUUID();
        EngineeringDesignRevision revision = cpuRevision("cost", owner);
        EngineeringCostEstimator estimator = new EngineeringCostEstimator();
        EngineeringCostEstimate first = estimator.estimate(revision, EngineeringProfiles.tier1());
        EngineeringCostEstimate second = estimator.estimate(revision, EngineeringProfiles.tier1());
        assertEquals(first, second);
        assertEquals(ManufacturingEnergyUnit.RF, first.energy().orElseThrow().unit());
        assertTrue(first.energy().orElseThrow().amount() > 0);
        ManufacturingResourceLedger ledger = ManufacturingResourceLedger.withDefaults();
        long iron = ledger.balance("minecraft:iron_ingot");
        long energy = ledger.balance(ManufacturingEnergyUnit.RF);
        estimator.estimate(revision, EngineeringProfiles.tier1());
        assertEquals(iron, ledger.balance("minecraft:iron_ingot"));
        assertEquals(energy, ledger.balance(ManufacturingEnergyUnit.RF));

        EngineeringDesign expensive = revision.design().toBuilder().electrical(new HardwareElectricalSpec(
                OptionalDouble.of(1.2), 1_000_000, OptionalDouble.of(5),
                Set.of(HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), OptionalDouble.of(1.8),
                OptionalDouble.of(10), OptionalDouble.of(1_000_000))).build();
        assertThrows(EngineeringException.class, () -> estimator.estimate(new EngineeringDesignRevision(expensive, PROFILE),
                EngineeringProfiles.tier1()));
    }

    @Test
    void registrationValidatesOwnershipCollisionsAndPreservesModels() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        EngineeringDesignRevision revision = cpuRevision("register", owner);
        HardwareModelRegistry models = HardwareModelRegistry.withBuiltins();
        ManufacturingCatalog catalog = ManufacturingCatalog.withBuiltins(models);
        EngineeringProfileRegistry profiles = EngineeringProfileRegistry.withBuiltins();
        EngineeringValidationEngine engine = new EngineeringValidationEngine();
        EngineeringCostEstimator estimator = new EngineeringCostEstimator();
        EngineeringRegistrationService registrations = new EngineeringRegistrationService(models, catalog, profiles, engine, estimator);
        EngineeringSubmission submission = EngineeringSubmission.create(revision, EngineeringProfiles.tier1(), engine, estimator,
                Optional.of(owner));
        HardwareModel model = registrations.registerModel(submission, owner);
        assertEquals("CUSTOM-register", model.modelId());
        assertEquals(HardwareModelOrigin.CUSTOM, model.origin());
        assertEquals(model, models.find(model.key()).orElseThrow());
        assertThrows(EngineeringException.class, () -> registrations.registerModel(submission, owner));
        assertThrows(EngineeringException.class,
                () -> registrations.registerModel(EngineeringSubmission.create(revision, EngineeringProfiles.tier1(), engine,
                        estimator, Optional.of(other)), other));
        ManufacturingDefinition definition = registrations.registerManufacturingDefinition(submission, owner);
        assertEquals(model.key(), definition.targetModel());
        assertEquals(definition, catalog.find(definition.key()).orElseThrow());
        assertThrows(EngineeringException.class, () -> registrations.registerManufacturingDefinition(submission, owner));

        EngineeringDesign invalid = revision.design().toBuilder().performance(new HardwareProcessingPerformance(17, 34, 3_500,
                OptionalDouble.of(4_000), 33_554_432, OptionalDouble.of(80), OptionalDouble.empty())).build();
        EngineeringDesignRevision invalidRevision = new EngineeringDesignRevision(invalid, PROFILE);
        EngineeringSubmission invalidSubmission = EngineeringSubmission.create(invalidRevision, EngineeringProfiles.tier1(), engine,
                estimator, Optional.of(owner));
        int before = models.models().size();
        assertThrows(EngineeringException.class, () -> registrations.registerModel(invalidSubmission, owner));
        assertEquals(before, models.models().size());
    }

    @Test
    void registrationPreflightsDefinitionCollisionsAndCapabilityAmbiguity() {
        UUID owner = UUID.randomUUID();
        EngineeringDesignRevision revision = cpuRevision("preflight", owner);
        HardwareModelRegistry models = HardwareModelRegistry.withBuiltins();
        ManufacturingCatalog catalog = ManufacturingCatalog.withBuiltins(models);
        dev.powerup.hardware.manufacturing.ManufacturingDefinition existing =
                new dev.powerup.hardware.manufacturing.ManufacturingDefinition(
                        new dev.powerup.hardware.manufacturing.ManufacturingDefinitionKey(
                                EngineeringRegistrationService.DEFINITION_PREFIX + "preflight", 1),
                        HardwareModels.cpu().key(), dev.powerup.hardware.manufacturing.ManufacturingModels.builtins().get(0).resources(), ManufacturingModels.PRECISION_ASSEMBLY,
                        1, 200, dev.powerup.hardware.manufacturing.ManufacturingOutputMetadataPolicy.OPTIONAL_CUSTOM_NAME,
                        dev.powerup.hardware.manufacturing.ManufacturingDefinitionOrigin.EXTERNAL,
                        dev.powerup.hardware.manufacturing.ManufacturingDefinitionValidationState.VALID);
        catalog.registerExternal(existing);
        EngineeringProfileRegistry profiles = EngineeringProfileRegistry.withBuiltins();
        EngineeringValidationEngine engine = new EngineeringValidationEngine();
        EngineeringCostEstimator estimator = new EngineeringCostEstimator();
        EngineeringRegistrationService registrations = new EngineeringRegistrationService(models, catalog, profiles, engine, estimator);
        EngineeringSubmission submission = EngineeringSubmission.create(revision, EngineeringProfiles.tier1(), engine, estimator,
                Optional.of(owner));
        int modelCount = models.models().size();
        assertThrows(EngineeringException.class, () -> registrations.registerModel(submission, owner));
        assertEquals(modelCount, models.models().size());

        EngineeringDesign ambiguous = revision.design().toBuilder().requiredCapabilities(Set.of(
                ManufacturingModels.PRECISION_ASSEMBLY, dev.powerup.hardware.manufacturing.ManufacturingCapability.of("smt_solder"))).build();
        EngineeringValidationResult result = validate(ambiguous);
        assertTrue(codes(result).contains("AMBIGUOUS_MANUFACTURING_CAPABILITY"));
    }

    @Test
    void registeredModelCanBeManufacturedIntoIndependentNamedInstances() {
        UUID owner = UUID.randomUUID();
        EngineeringDesignRevision revision = cpuRevision("manufacture", owner);
        HardwareModelRegistry models = HardwareModelRegistry.withBuiltins();
        ManufacturingCatalog catalog = ManufacturingCatalog.withBuiltins(models);
        EngineeringProfileRegistry profiles = EngineeringProfileRegistry.withBuiltins();
        EngineeringValidationEngine engine = new EngineeringValidationEngine();
        EngineeringCostEstimator estimator = new EngineeringCostEstimator();
        EngineeringRegistrationService registrations = new EngineeringRegistrationService(models, catalog, profiles, engine, estimator);
        EngineeringSubmission submission = EngineeringSubmission.create(revision, EngineeringProfiles.tier1(), engine, estimator,
                Optional.of(owner));
        registrations.registerModel(submission, owner);
        ManufacturingDefinition definition = registrations.registerManufacturingDefinition(submission, owner);

        ManufacturingResourceLedger ledger = new ManufacturingResourceLedger();
        ledger.grant("minecraft:iron_ingot", 100);
        ledger.grant("minecraft:gold_ingot", 100);
        ledger.grant("minecraft:redstone", 100);
        ledger.grant(ManufacturingEnergy.of(1_000_000, ManufacturingEnergyUnit.RF));
        ManufacturingStationRegistry stations = new ManufacturingStationRegistry();
        stations.register(ManufacturingStations.inMemory(STATION, Set.of(ManufacturingModels.PRECISION_ASSEMBLY), 1, 8, ledger));
        ManufacturingService service = new ManufacturingService(catalog, stations, () -> 0);
        UUID firstJob = UUID.randomUUID();
        UUID secondJob = UUID.randomUUID();
        service.submit(firstJob, definition.key(), STATION, Optional.of(owner), Optional.of("Titan"));
        service.start(firstJob);
        ManufacturingJob first = service.advance(firstJob, definition.durationTicks());
        service.submit(secondJob, definition.key(), STATION, Optional.of(owner), Optional.of("Beast"));
        service.start(secondJob);
        ManufacturingJob second = service.advance(secondJob, definition.durationTicks());
        assertEquals(ManufacturingJobStatus.COMPLETED, first.status());
        assertEquals(ManufacturingJobStatus.COMPLETED, second.status());
        HardwareComponentInstance firstOutput = first.output().orElseThrow();
        HardwareComponentInstance secondOutput = second.output().orElseThrow();
        assertNotEquals(firstOutput.id(), secondOutput.id());
        assertEquals(Optional.of("Titan"), firstOutput.customName());
        assertEquals(Optional.of("Beast"), secondOutput.customName());
        assertEquals(firstOutput.model().orElseThrow().physical(), secondOutput.model().orElseThrow().physical());
        assertEquals(revision.design().physical(), firstOutput.model().orElseThrow().physical());
    }

    @Test
    void designAndRevisionCodecsRoundTripDeterministically() {
        EngineeringDesignRevision revision = cpuRevision("codec", UUID.randomUUID());
        byte[] designRecord = EngineeringDesignCodec.encode(revision.design());
        assertArrayEquals(designRecord, EngineeringDesignCodec.encode(revision.design()));
        assertEquals(revision.design(), EngineeringDesignCodec.decode(designRecord));
        assertEquals(revision.design(), EngineeringDesignCodec.decodeBase64(EngineeringDesignCodec.encodeBase64(revision.design())));
        byte[] revisionRecord = EngineeringDesignRevisionCodec.encode(revision);
        assertArrayEquals(revisionRecord, EngineeringDesignRevisionCodec.encode(revision));
        assertEquals(revision, EngineeringDesignRevisionCodec.decode(revisionRecord));
        assertEquals(revision, EngineeringDesignRevisionCodec.decodeBase64(EngineeringDesignRevisionCodec.encodeBase64(revision)));
    }

    @Test
    void codecsRejectCorruptionTrailingDataVersionsAndOversizedInput() {
        EngineeringDesignRevision revision = cpuRevision("corrupt", UUID.randomUUID());
        byte[] record = EngineeringDesignRevisionCodec.encode(revision);
        byte[] corrupted = record.clone();
        corrupted[corrupted.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> EngineeringDesignRevisionCodec.decode(corrupted));
        assertThrows(IllegalArgumentException.class,
                () -> EngineeringDesignRevisionCodec.decode(Arrays.copyOf(record, record.length + 1)));
        assertThrows(IllegalArgumentException.class,
                () -> EngineeringDesignRevisionCodec.decode(new byte[EngineeringLimits.MAX_RECORD_BYTES + 1]));
        assertThrows(IllegalArgumentException.class, () -> EngineeringDesignRevisionCodec.decodeBase64("not base64"));
        byte[] version = record.clone();
        version[4] = 0;
        version[5] = 2;
        checksum(version);
        assertThrows(IllegalArgumentException.class, () -> EngineeringDesignRevisionCodec.decode(version));
        byte[] trailing = withTrailing(record);
        assertThrows(IllegalArgumentException.class, () -> EngineeringDesignRevisionCodec.decode(trailing));
    }

    @Test
    void codecsRejectMalformedUtf8AndUnknownEnums() {
        EngineeringDesign design = cpuRevision("utf8", UUID.randomUUID()).design();
        byte[] record = EngineeringDesignCodec.encode(design);
        int description = indexOf(record, "demo description".getBytes(StandardCharsets.UTF_8));
        assertTrue(description >= 0);
        record[description] = (byte) 0xC0;
        record[description + 1] = (byte) 0xAF;
        checksum(record);
        assertThrows(IllegalArgumentException.class, () -> EngineeringDesignCodec.decode(record));

        byte[] enumRecord = EngineeringDesignCodec.encode(design);
        int state = indexOf(enumRecord, "DRAFT".getBytes(StandardCharsets.UTF_8));
        assertTrue(state >= 0);
        byte[] replacement = "XXXX".getBytes(StandardCharsets.UTF_8);
        System.arraycopy(replacement, 0, enumRecord, state, replacement.length);
        checksum(enumRecord);
        assertThrows(IllegalArgumentException.class, () -> EngineeringDesignCodec.decode(enumRecord));
    }

    @Test
    void designServiceEnforcesOwnershipBoundsAndRestoreValidation() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        EngineeringDesignService service = new EngineeringDesignService(EngineeringProfileRegistry.withBuiltins());
        EngineeringDesignRevision revision = cpuRevision("stored", owner);
        service.save(revision, owner);
        assertEquals(revision, service.save(revision, owner));
        assertThrows(EngineeringException.class, () -> service.save(revision, other));
        assertThrows(EngineeringException.class, () -> service.save(cpuRevision("stored", other), other));
        assertEquals(1, service.size());
        assertThrows(EngineeringException.class, () -> service.restore(List.of(revision, revision)));
        EngineeringDesignService restored = new EngineeringDesignService(EngineeringProfileRegistry.withBuiltins());
        restored.restore(List.of(revision));
        assertEquals(revision, restored.require(revision.key()));
    }

    @Test
    void validationEngineRejectsDuplicateRulesAndBoundsCustomRules() {
        EngineeringValidationRule rule = EngineeringRules.parameter();
        assertThrows(IllegalArgumentException.class, () -> new EngineeringValidationEngine(List.of(rule, rule)));
        assertThrows(IllegalArgumentException.class, () -> new EngineeringValidationEngine(List.of()));
        EngineeringValidationEngine engine = new EngineeringValidationEngine(List.of(rule));
        EngineeringValidationResult result = engine.validate(cpuRevision("custom-rule", UUID.randomUUID()), EngineeringProfiles.tier1());
        assertEquals(EngineeringValidationStatus.COMPATIBLE, result.status());
    }

    @Test
    void registeredDesignsReconstructModelsAndDefinitionsAfterReload() {
        UUID owner = UUID.randomUUID();
        EngineeringDesignRevision revision = cpuRevision("recovery", owner);
        EngineeringProfileRegistry profiles = EngineeringProfileRegistry.withBuiltins();
        EngineeringValidationEngine engine = new EngineeringValidationEngine();
        EngineeringCostEstimator estimator = new EngineeringCostEstimator();
        HardwareModelRegistry models = HardwareModelRegistry.withBuiltins();
        ManufacturingCatalog catalog = ManufacturingCatalog.withBuiltins(models);
        EngineeringRegistrationService registrations = new EngineeringRegistrationService(models, catalog, profiles, engine, estimator);
        EngineeringDesignService designs = new EngineeringDesignService(profiles);
        designs.save(revision, owner);
        EngineeringSubmission submission = EngineeringSubmission.create(revision, EngineeringProfiles.tier1(), engine, estimator,
                Optional.of(owner));
        registrations.registerModel(submission, owner);
        designs.markRegistered(revision.key(), owner);
        EngineeringDesignRevision registered = designs.require(revision.key());
        registrations.registerManufacturingDefinition(EngineeringSubmission.create(registered, EngineeringProfiles.tier1(), engine,
                estimator, Optional.of(owner)), owner);

        HardwareModelRegistry restoredModels = HardwareModelRegistry.withBuiltins();
        ManufacturingCatalog restoredCatalog = ManufacturingCatalog.withBuiltins(restoredModels);
        EngineeringDesignService restoredDesigns = new EngineeringDesignService(profiles);
        restoredDesigns.restore(List.of(registered));
        EngineeringRegistrationService restoredRegistrations = new EngineeringRegistrationService(restoredModels, restoredCatalog,
                profiles, engine, estimator);
        restoredRegistrations.restoreRegistered(restoredDesigns);
        assertTrue(restoredModels.find("CUSTOM-recovery", 1).isPresent());
        assertTrue(restoredCatalog.find(new dev.powerup.hardware.manufacturing.ManufacturingDefinitionKey(
                EngineeringRegistrationService.DEFINITION_PREFIX + "recovery", 1)).isPresent());
    }

    private static EngineeringDesignRevision storageRevision(String id, UUID owner, int tier) {
        HardwarePhysicalSpec physical = new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.STORAGE_MODULE,
                80, 20, 5, OptionalDouble.of(10), 1_000, Set.of(HardwarePhysicalSpec.MountType.M_2_SLOT),
                Set.of(HardwarePhysicalSpec.SocketType.M_2_M_KEY));
        HardwareElectricalSpec electrical = new HardwareElectricalSpec(OptionalDouble.of(1.2), 8,
                OptionalDouble.of(2), Set.of(HardwareElectricalSpec.PowerConnectorType.INTERNAL_BUS),
                OptionalDouble.of(1.8), OptionalDouble.of(5), OptionalDouble.of(20));
        HardwareInterfaceSpec interfaceSpec = new HardwareInterfaceSpec(HardwareInterfaceSpec.Type.M_2_NVME,
                HardwareInterfaceSpec.ConnectorType.M_2_CONNECTOR, HardwareInterfaceSpec.Protocol.NVME_1_4, 1,
                OptionalDouble.of(7_000), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE));
        EngineeringDesign design = EngineeringDesign.builder().key(new EngineeringDesignKey(id, 1)).ownerId(owner)
                .displayName("Demo NVMe").description("demo description").manufacturer("Power Up! Example Hardware")
                .category(dev.powerup.hardware.HardwareCategory.STORAGE).subtype(dev.powerup.hardware.HardwareSubtype.NVME_SSD)
                .technologyTier(tier).requiredCapabilities(Set.of(ManufacturingModels.PRECISION_ASSEMBLY))
                .physical(physical).electrical(electrical).interfaces(List.of(interfaceSpec))
                .performance(new HardwareStoragePerformance(1_000_000_000_000L, 7_000, 6_500,
                        OptionalDouble.of(100), 1))
                .compatibilityRequirements(Set.of(
                        new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE,
                                "NVME_FIRMWARE_1", 1, 1),
                        new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.SOCKET, "M_2_M_KEY", 1, 0)))
                .requiredTechnologies(Set.of(HardwareTechnology.STORAGE_NVME, HardwareTechnology.PRECISION_ASSEMBLY)).build();
        return new EngineeringDesignRevision(design, tier == 1 ? PROFILE : "PU-ENG-TIER2");
    }

    private static EngineeringValidationResult validate(EngineeringDesign design) {
        return new EngineeringValidationEngine().validate(new EngineeringDesignRevision(design, PROFILE), EngineeringProfiles.tier1());
    }

    private static Set<String> codes(EngineeringValidationResult result) {
        return result.diagnostics().stream().map(EngineeringDiagnostic::code).collect(java.util.stream.Collectors.toSet());
    }

    private static EngineeringDesignRevision cpuRevision(String id, UUID owner) {
        return new EngineeringDesignRevision(cpuBuilder(id, owner).build(), PROFILE);
    }

    private static EngineeringDesign.Builder cpuBuilder(String id, UUID owner) {
        HardwareModel cpu = HardwareModels.cpu();
        return EngineeringDesign.builder().key(new EngineeringDesignKey(id, 1)).ownerId(owner).displayName("Demo CPU")
                .description("demo description").manufacturer(cpu.manufacturer()).category(cpu.category()).subtype(cpu.subtype())
                .technologyTier(1).requiredCapabilities(Set.of(ManufacturingModels.PRECISION_ASSEMBLY)).physical(cpu.physical())
                .electrical(cpu.electrical()).interfaces(cpu.interfaces()).performance(cpu.performance())
                .compatibilityRequirements(cpu.compatibilityRequirements()).requiredTechnologies(cpu.requiredTechnologies());
    }

    private static EngineeringDesignRevision ramRevision(String id, UUID owner) {
        HardwareModel ram = HardwareModels.ram();
        EngineeringDesign design = EngineeringDesign.builder().key(new EngineeringDesignKey(id, 1)).ownerId(owner)
                .displayName("Demo RAM").description("demo description").manufacturer(ram.manufacturer()).category(ram.category())
                .subtype(ram.subtype()).technologyTier(1).requiredCapabilities(Set.of(ManufacturingModels.PRECISION_ASSEMBLY))
                .physical(ram.physical()).electrical(ram.electrical()).interfaces(ram.interfaces()).performance(ram.performance())
                .compatibilityRequirements(ram.compatibilityRequirements()).requiredTechnologies(ram.requiredTechnologies()).build();
        return new EngineeringDesignRevision(design, PROFILE);
    }

    private static void checksum(byte[] record) {
        EngineeringCodecIO.putInt(record, record.length - 4,
                (int) EngineeringCodecIO.crc(record, 0, record.length - 4));
    }

    private static byte[] withTrailing(byte[] record) {
        byte[] payload = Arrays.copyOf(record, record.length - 4);
        byte[] result = Arrays.copyOf(payload, payload.length + 1 + 4);
        result[payload.length] = 0;
        checksum(result);
        return result;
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
}
