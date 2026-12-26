package dev.powerup.hardware;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HardwareCompatibilityTest {
    @Test
    void socketMismatchIsActionable() {
        HardwareModel cpu = cpu("TEST-CPU-AM5", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.SOCKET, "AM5", 1, 0)));
        HardwareModel board = motherboard("TEST-BOARD-LGA", HardwarePhysicalSpec.SocketType.LGA1700, Set.of());
        HardwareCompatibilityResult result = engine(cpu, board).evaluatePair(instance(cpu), instance(board));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE,
                result.status(HardwareCompatibilityDimension.PHYSICAL));
        assertTrue(result.diagnostic("SOCKET_MISMATCH").isPresent());
        assertTrue(result.diagnostic("SOCKET_MISMATCH").orElseThrow().message().contains("AM5"));
    }

    @Test
    void matchingSocketCanBeCompatibleWithoutInventingOtherMetadata() {
        HardwareModel cpu = cpu("TEST-CPU-MATCH", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of());
        HardwareModel board = motherboard("TEST-BOARD-MATCH", HardwarePhysicalSpec.SocketType.AM5, Set.of());
        HardwareCompatibilityResult result = engine(cpu, board).evaluatePair(instance(cpu), instance(board));
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE, result.overall());
        assertFalse(result.diagnostic("SOCKET_MISMATCH").isPresent());
    }

    @Test
    void missingSocketMetadataIsInsufficientInformation() {
        HardwareModel cpu = cpu("TEST-CPU-UNKNOWN", null, 1.2, 65, Set.of());
        HardwareModel board = motherboard("TEST-BOARD-UNKNOWN", HardwarePhysicalSpec.SocketType.AM5, Set.of());
        HardwareCompatibilityResult result = engine(cpu, board).evaluatePair(instance(cpu), instance(board));
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(result.diagnostic("SOCKET_METADATA_MISSING").isPresent());
    }

    @Test
    void powerConnectorMismatchIsRejected() {
        HardwareModel psu = psu("TEST-PSU-BARREL", 12, 650, HardwareElectricalSpec.PowerConnectorType.BARREL);
        HardwareModel cpu = cpu("TEST-CPU-POWER", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareCompatibilityResult result = engine(psu, cpu).evaluatePair(instance(psu), instance(cpu));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("POWER_CONNECTOR_MISMATCH").isPresent());
    }

    @Test
    void voltageOutsideKnownRangeIsRejected() {
        HardwareModel psu = psu("TEST-PSU-5V", 5, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareModel cpu = cpu("TEST-CPU-12V", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareCompatibilityResult result = engine(psu, cpu).evaluatePair(instance(psu), instance(cpu));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("VOLTAGE_MISMATCH").isPresent());
    }

    @Test
    void unknownVoltageToleranceIsNotTreatedAsExact() {
        HardwareModel psu = psu("TEST-PSU-TOLERANCE", 12.1, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareModel cpu = model("TEST-CPU-NO-TOLERANCE", HardwareCategory.PROCESSING, HardwareSubtype.CPU,
                processing(), physical(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, HardwarePhysicalSpec.SocketType.AM5,
                        HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET),
                new HardwareElectricalSpec(OptionalDouble.of(12), 65, OptionalDouble.empty(),
                        Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), OptionalDouble.empty(),
                        OptionalDouble.empty(), OptionalDouble.of(95)), List.of(), Set.of());
        HardwareCompatibilityResult result = engine(psu, cpu).evaluatePair(instance(psu), instance(cpu));
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(result.diagnostic("VOLTAGE_TOLERANCE_UNKNOWN").isPresent());
    }

    @Test
    void protocolGenerationAndBandwidthNegotiateAtLimitedMode() {
        HardwareInterfaceSpec pcie4 = interfaceSpec(HardwareInterfaceSpec.Type.PCI_E,
                HardwareInterfaceSpec.ConnectorType.PCIE_EDGE, HardwareInterfaceSpec.Protocol.PCIE_4_0, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(1_000),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareInterfaceSpec pcie5 = interfaceSpec(HardwareInterfaceSpec.Type.PCI_E,
                HardwareInterfaceSpec.ConnectorType.PCIE_EDGE, HardwareInterfaceSpec.Protocol.PCIE_5_0, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(2_000),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareModel first = expansion("TEST-PCIE-4", pcie4);
        HardwareModel second = expansion("TEST-PCIE-5", pcie5);
        HardwareCompatibilityResult result = engine(first, second).evaluatePair(instance(first), instance(second));
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE_WITH_LIMITATIONS, result.overall());
        assertEquals(1, result.negotiations().size());
        assertEquals(HardwareInterfaceSpec.Protocol.PCIE_4_0, result.negotiations().get(0).protocol());
        assertEquals(1_000, result.negotiations().get(0).bandwidthMegabitsPerSecond().getAsDouble());
        assertTrue(result.diagnostic("PROTOCOL_GENERATION_REDUCED").isPresent());
        assertTrue(result.diagnostic("BANDWIDTH_REDUCED").isPresent());
    }

    @Test
    void connectorFitDoesNotOverrideProtocolMismatch() {
        HardwareInterfaceSpec ddr5 = interfaceSpec(HardwareInterfaceSpec.Type.DIMM,
                HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR, HardwareInterfaceSpec.Protocol.DDR5, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(100),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareInterfaceSpec ddr4 = interfaceSpec(HardwareInterfaceSpec.Type.DIMM,
                HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR, HardwareInterfaceSpec.Protocol.DDR4, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(100),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareModel first = expansion("TEST-DDR5", ddr5);
        HardwareModel second = expansion("TEST-DDR4", ddr4);
        HardwareCompatibilityResult result = engine(first, second).evaluatePair(instance(first), instance(second));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("PROTOCOL_MISMATCH").isPresent());
    }

    @Test
    void missingRequiredCapabilityIsRejected() {
        HardwareInterfaceSpec data = interfaceSpec(HardwareInterfaceSpec.Type.USB,
                HardwareInterfaceSpec.ConnectorType.USB_C, HardwareInterfaceSpec.Protocol.USB4, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(1_000),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareInterfaceSpec none = interfaceSpec(HardwareInterfaceSpec.Type.USB,
                HardwareInterfaceSpec.ConnectorType.USB_C, HardwareInterfaceSpec.Protocol.USB4, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(1_000), Set.of());
        HardwareModel first = expansion("TEST-USB-DATA", data);
        HardwareModel second = expansion("TEST-USB-NONE", none);
        HardwareCompatibilityResult result = engine(first, second).evaluatePair(instance(first), instance(second));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("INTERFACE_CAPABILITY_MISSING").isPresent());
    }

    @Test
    void firmwareUpdateIsDistinctFromUnsupportedPlatform() {
        HardwareModel cpu = cpu("TEST-CPU-FIRMWARE", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "CPU_FEATURE", 2, 0)));
        HardwarePlatformContext platform = platform(1, "CPU_FEATURE", 1, "X86_64");
        HardwareCompatibilityResult update = engine(cpu).evaluatePair(instance(cpu), instance(cpu), platform);
        assertEquals(HardwareCompatibilityStatus.REQUIRES_FIRMWARE_OR_CONFIGURATION, update.overall());
        assertTrue(update.diagnostic("FIRMWARE_UPDATE_REQUIRED").isPresent());
        HardwareModel armCpu = cpu("TEST-CPU-ARM", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.PLATFORM, "ARM64", 1, 0)));
        HardwareCompatibilityResult mismatch = engine(armCpu).evaluatePair(instance(armCpu), instance(armCpu), platform);
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, mismatch.overall());
        assertTrue(mismatch.diagnostic("PLATFORM_MISMATCH").isPresent());
    }

    @Test
    void missingFirmwareMetadataIsExplicit() {
        HardwareModel cpu = cpu("TEST-CPU-NO-FIRMWARE", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE, "CPU_FEATURE", 1, 0)));
        HardwareCompatibilityResult result = engine(cpu).evaluatePair(instance(cpu), instance(cpu));
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(result.diagnostic("FIRMWARE_METADATA_MISSING").isPresent());
    }

    @Test
    void validWholeConfigurationExecutesStructuralAndPowerChecks() {
        HardwareModel cpu = cpu("TEST-CONFIG-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareModel psu = psu("TEST-CONFIG-PSU", 12, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareComponentInstance cpuInstance = instance(cpu);
        HardwareComponentInstance psuInstance = instance(psu);
        HardwarePowerPortProfile source = new HardwarePowerPortProfile("source", OptionalDouble.of(12),
                OptionalDouble.of(54), OptionalDouble.of(650), OptionalDouble.of(5),
                Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), Set.of(), Optional.of("rail-a"));
        HardwarePowerPortProfile target = HardwarePowerPortProfile.of("target");
        HardwareConfigurationComponent cpuComponent = new HardwareConfigurationComponent(cpuInstance,
                HardwareComponentRole.CPU, List.of(), List.of(), List.of(target), OptionalDouble.empty(), OptionalDouble.empty());
        HardwareConfigurationComponent psuComponent = new HardwareConfigurationComponent(psuInstance,
                HardwareComponentRole.PSU, List.of(), List.of(), List.of(source), OptionalDouble.empty(), OptionalDouble.empty());
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(cpuComponent, psuComponent), List.of(),
                List.of(new HardwarePowerConnection("power-1",
                        new HardwareComponentPortRef(psuInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuInstance.id(), "target"), Optional.of("rail-a"))),
                Set.of(HardwareComponentRole.CPU, HardwareComponentRole.PSU), Optional.empty());
        HardwareCompatibilityResult result = engine(cpu, psu).evaluateConfiguration(configuration);
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE, result.overall(), result.diagnostics().toString());
    }

    @Test
    void aggregateAndRailOverloadsAreIncompatible() {
        HardwareModel cpu = cpu("TEST-RAIL-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareModel psu = psu("TEST-RAIL-PSU", 12, 1_000, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareComponentInstance cpuOne = instance(cpu);
        HardwareComponentInstance cpuTwo = instance(cpu);
        HardwareComponentInstance psuInstance = instance(psu);
        HardwarePowerPortProfile source = new HardwarePowerPortProfile("source", OptionalDouble.of(12),
                OptionalDouble.of(41.66), OptionalDouble.of(500), OptionalDouble.of(5),
                Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), Set.of(), Optional.of("rail-a"));
        HardwareConfigurationComponent psuComponent = new HardwareConfigurationComponent(psuInstance,
                HardwareComponentRole.PSU, List.of(), List.of(), List.of(source), OptionalDouble.empty(), OptionalDouble.empty());
        HardwareConfigurationComponent first = new HardwareConfigurationComponent(cpuOne, HardwareComponentRole.CPU,
                List.of(), List.of(), List.of(HardwarePowerPortProfile.of("one")), OptionalDouble.of(400),
                OptionalDouble.of(400));
        HardwareConfigurationComponent second = new HardwareConfigurationComponent(cpuTwo, HardwareComponentRole.CPU,
                List.of(), List.of(), List.of(HardwarePowerPortProfile.of("two")), OptionalDouble.of(400),
                OptionalDouble.of(400));
        List<HardwarePowerConnection> power = List.of(
                new HardwarePowerConnection("power-1", new HardwareComponentPortRef(psuInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuOne.id(), "one"), Optional.of("rail-a")),
                new HardwarePowerConnection("power-2", new HardwareComponentPortRef(psuInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuTwo.id(), "two"), Optional.of("rail-a")));
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(psuComponent, first, second), List.of(), power,
                Set.of(), Optional.empty());
        HardwareCompatibilityResult result = engine(cpu, psu).evaluateConfiguration(configuration);
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("RAIL_OVERLOAD").isPresent());
    }

    @Test
    void unknownActiveDemandIsNotZero() {
        HardwareModel cpu = model("TEST-UNKNOWN-DEMAND", HardwareCategory.PROCESSING, HardwareSubtype.CPU,
                processing(), physical(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, HardwarePhysicalSpec.SocketType.AM5,
                        HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET),
                new HardwareElectricalSpec(OptionalDouble.of(12), 0, OptionalDouble.empty(),
                        Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), OptionalDouble.of(13),
                        OptionalDouble.empty(), OptionalDouble.of(95)), List.of(), Set.of());
        HardwareModel psu = psu("TEST-UNKNOWN-PSU", 12, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareComponentInstance cpuInstance = instance(cpu);
        HardwareComponentInstance psuInstance = instance(psu);
        HardwarePowerPortProfile source = new HardwarePowerPortProfile("source", OptionalDouble.of(12),
                OptionalDouble.empty(), OptionalDouble.of(650), OptionalDouble.of(5),
                Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), Set.of(), Optional.empty());
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(
                new HardwareConfigurationComponent(cpuInstance, HardwareComponentRole.CPU, List.of(), List.of(),
                        List.of(HardwarePowerPortProfile.of("target")), OptionalDouble.empty(), OptionalDouble.empty()),
                new HardwareConfigurationComponent(psuInstance, HardwareComponentRole.PSU, List.of(), List.of(),
                        List.of(source), OptionalDouble.empty(), OptionalDouble.empty())), List.of(),
                List.of(new HardwarePowerConnection("power", new HardwareComponentPortRef(psuInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuInstance.id(), "target"), Optional.empty())), Set.of(), Optional.empty());
        HardwareCompatibilityResult result = engine(cpu, psu).evaluateConfiguration(configuration);
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(result.diagnostic("POWER_DEMAND_UNKNOWN").isPresent());
    }

    @Test
    void duplicateExclusiveSlotAndMissingRoleAreReported() {
        HardwareModel keyboard = keyboard("TEST-SLOT-KEYBOARD");
        HardwareComponentInstance first = instance(keyboard);
        HardwareComponentInstance second = instance(keyboard);
        HardwareSlotAssignment slot = HardwareSlotAssignment.of("slot-1", HardwareSlotKind.CUSTOM, 1, true);
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(
                HardwareConfigurationComponent.of(first, HardwareComponentRole.OTHER, List.of(slot), List.of(), List.of()),
                HardwareConfigurationComponent.of(second, HardwareComponentRole.OTHER, List.of(slot), List.of(), List.of())),
                List.of(), List.of(), Set.of(HardwareComponentRole.CPU), Optional.empty());
        HardwareCompatibilityResult result = engine(keyboard).evaluateConfiguration(configuration);
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("EXCLUSIVE_SLOT_CONFLICT").isPresent());
        assertTrue(result.diagnostic("MISSING_REQUIRED_COMPONENT").isPresent());
    }

    @Test
    void unknownAndObsoleteModelsHaveSafeResults() {
        HardwareModel cpu = cpu("TEST-UNKNOWN-MODEL", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of());
        HardwareComponentInstance unknown = new HardwareComponentInstance(UUID.randomUUID(), new HardwareModelKey("MISSING", 1),
                Optional.empty(), HardwareModelReferenceStatus.UNKNOWN_MODEL, Optional.of("Unknown"), Optional.empty(),
                new HardwareManufacturingMetadata("Test", "batch", Optional.empty()), new HardwareComponentInstanceState(10));
        HardwareCompatibilityResult result = engine(cpu).evaluatePair(unknown, instance(cpu));
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(result.diagnostic("MODEL_UNKNOWN").isPresent());
        HardwareModel obsolete = model("TEST-OBSOLETE", HardwareCategory.PROCESSING, HardwareSubtype.CPU, processing(),
                physical(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, HardwarePhysicalSpec.SocketType.AM5,
                        HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET),
                electrical(1.2, 65, 95, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), List.of(), Set.of());
        HardwareModel old = new HardwareModel(obsolete.key(), obsolete.category(), obsolete.subtype(), obsolete.modelName(),
                obsolete.manufacturer(), obsolete.physical(), obsolete.electrical(), obsolete.interfaces(), obsolete.performance(),
                obsolete.compatibilityRequirements(), obsolete.requiredTechnologies(), obsolete.provenance(),
                HardwareModelOrigin.CUSTOM, true);
        HardwareModelRegistry registry = new HardwareModelRegistry();
        registry.registerExternal(old);
        HardwareComponentInstance obsoleteInstance = new HardwareComponentInstance(UUID.randomUUID(), old.key(), Optional.of(old),
                HardwareModelReferenceStatus.OBSOLETE_REVISION, Optional.empty(), Optional.empty(),
                new HardwareManufacturingMetadata("Test", "batch", Optional.empty()),
                new HardwareComponentInstanceState(old.physical().conditionLimit()));
        HardwareCompatibilityResult obsoleteResult = new HardwareCompatibilityEngine(registry)
                .evaluatePair(obsoleteInstance, instance(cpu));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, obsoleteResult.overall());
        assertTrue(obsoleteResult.diagnostic("MODEL_OBSOLETE").isPresent());
    }

    @Test
    void evaluationIsDeterministicAndLimitsAreEnforced() {
        HardwareModel keyboard = keyboard("TEST-DETERMINISTIC");
        HardwareConfiguration configuration = HardwareConfiguration.of(List.of(
                HardwareConfigurationComponent.of(instance(keyboard), HardwareComponentRole.OTHER, List.of(), List.of(), List.of())));
        HardwareCompatibilityEngine engine = engine(keyboard);
        assertEquals(engine.evaluateConfiguration(configuration), engine.evaluateConfiguration(configuration));
        HardwareCompatibilityEngine limited = new HardwareCompatibilityEngine(new HardwareModelRegistry(),
                HardwareCompatibilityRules.defaults(), new HardwareCompatibilityLimits(1, 1, 64, 2, 1));
        HardwareCompatibilityResult result = limited.evaluateConfiguration(new HardwareConfiguration(List.of(
                HardwareConfigurationComponent.of(instance(keyboard), HardwareComponentRole.OTHER, List.of(), List.of(), List.of()),
                HardwareConfigurationComponent.of(instance(keyboard), HardwareComponentRole.OTHER, List.of(), List.of(), List.of())),
                List.of(), List.of(), Set.of(), Optional.empty()));
        assertTrue(result.diagnostic("TOO_MANY_COMPONENTS").isPresent());
    }

    @Test
    void stageOneCodecStillRoundTripsAndNewProtocolIsNameBased() {
        HardwareModel cpu = HardwareModels.cpu();
        assertEquals(cpu, HardwareModelCodec.decode(HardwareModelCodec.encode(cpu)));
        HardwareInterfaceSpec wireless = interfaceSpec(HardwareInterfaceSpec.Type.WIRELESS,
                HardwareInterfaceSpec.ConnectorType.WIRELESS, HardwareInterfaceSpec.Protocol.WIFI, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(100), Set.of(HardwareInterfaceSpec.Capability.NETWORK));
        HardwareModel model = expansion("TEST-WIFI", wireless);
        assertEquals(model, HardwareModelCodec.decode(HardwareModelCodec.encode(model)));
    }


    @Test
    void memorySlotAndMotherboardCaseFormFactorAreChecked() {
        HardwareModel ram = memory("TEST-RAM-DIMM", HardwarePhysicalSpec.MountType.DIMM_SLOT);
        HardwareModel dimmBoard = motherboardWithMount("TEST-BOARD-DIMM", HardwarePhysicalSpec.SocketType.DIMM,
                HardwarePhysicalSpec.MountType.DIMM_SLOT, HardwarePhysicalSpec.FormFactor.MOTHERBOARD, Set.of());
        HardwareCompatibilityResult matchingRam = engine(ram, dimmBoard).evaluatePair(instance(ram), instance(dimmBoard));
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE,
                matchingRam.status(HardwareCompatibilityDimension.PHYSICAL));
        HardwareModel soDimmBoard = motherboardWithMount("TEST-BOARD-SO-DIMM", HardwarePhysicalSpec.SocketType.SO_DIMM,
                HardwarePhysicalSpec.MountType.SO_DIMM_SLOT, HardwarePhysicalSpec.FormFactor.MOTHERBOARD, Set.of());
        HardwareCompatibilityResult mismatch = engine(ram, soDimmBoard).evaluatePair(instance(ram), instance(soDimmBoard));
        assertTrue(mismatch.diagnostic("SLOT_MISMATCH").isPresent());

        HardwareModel atxBoard = motherboardWithMount("TEST-BOARD-ATX", HardwarePhysicalSpec.SocketType.AM5,
                HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET, HardwarePhysicalSpec.FormFactor.ATX, Set.of(
                        new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FORM_FACTOR, "ATX", 1, 0)));
        HardwareModel atxCase = chassis("TEST-CASE-ATX", HardwarePhysicalSpec.FormFactor.CASE_CHASSIS, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FORM_FACTOR, "ATX", 1, 0)));
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE,
                engine(atxBoard, atxCase).evaluatePair(instance(atxBoard), instance(atxCase)).overall());
        HardwareModel microCase = chassis("TEST-CASE-MICRO", HardwarePhysicalSpec.FormFactor.CASE_CHASSIS, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FORM_FACTOR, "MICRO_ATX", 1, 0)));
        HardwareCompatibilityResult formMismatch = engine(atxBoard, microCase)
                .evaluatePair(instance(atxBoard), instance(microCase));
        assertTrue(formMismatch.diagnostic("FORM_FACTOR_MISMATCH").isPresent());
    }

    @Test
    void gpuClearanceIsCheckedInPairAndConfiguration() {
        HardwareModel gpu = gpu("TEST-GPU-LARGE");
        HardwareModel caseModel = chassis("TEST-CASE-CLEARANCE", HardwarePhysicalSpec.FormFactor.CASE_CHASSIS, Set.of());
        HardwareCompatibilityResult pair = engine(gpu, caseModel).evaluatePair(instance(gpu), instance(caseModel));
        assertTrue(pair.diagnostic("CLEARANCE_UNKNOWN").isPresent());

        HardwareComponentInstance gpuInstance = instance(gpu);
        HardwareComponentInstance caseInstance = instance(caseModel);
        HardwareSlotAssignment small = new HardwareSlotAssignment("gpu-slot", HardwareSlotKind.EXPANSION_SLOT, 1, true,
                Optional.empty(), Optional.of(new HardwareClearance(10, 10, 10)),
                Set.of(HardwarePhysicalSpec.MountType.PCI_E_SLOT));
        HardwareConfiguration smallConfiguration = new HardwareConfiguration(List.of(
                HardwareConfigurationComponent.of(gpuInstance, HardwareComponentRole.OTHER, List.of(small), List.of(), List.of()),
                HardwareConfigurationComponent.of(caseInstance, HardwareComponentRole.CASE, List.of(), List.of(), List.of())),
                List.of(), List.of(), Set.of(), Optional.empty());
        HardwareCompatibilityResult smallResult = engine(gpu, caseModel).evaluateConfiguration(smallConfiguration);
        assertTrue(smallResult.diagnostic("INSUFFICIENT_CLEARANCE").isPresent());

        HardwareSlotAssignment large = new HardwareSlotAssignment("gpu-slot", HardwareSlotKind.EXPANSION_SLOT, 1, true,
                Optional.empty(), Optional.of(new HardwareClearance(500, 500, 500)),
                Set.of(HardwarePhysicalSpec.MountType.PCI_E_SLOT));
        HardwareConfiguration largeConfiguration = new HardwareConfiguration(List.of(
                HardwareConfigurationComponent.of(gpuInstance, HardwareComponentRole.OTHER, List.of(large), List.of(), List.of()),
                HardwareConfigurationComponent.of(caseInstance, HardwareComponentRole.CASE, List.of(), List.of(), List.of())),
                List.of(), List.of(), Set.of(), Optional.empty());
        HardwareCompatibilityResult largeResult = engine(gpu, caseModel).evaluateConfiguration(largeConfiguration);
        assertFalse(largeResult.diagnostic("INSUFFICIENT_CLEARANCE").isPresent());
        assertFalse(largeResult.diagnostic("CLEARANCE_UNKNOWN").isPresent());
    }

    @Test
    void directionConflictIsRejected() {
        HardwareInterfaceSpec input = interfaceSpec(HardwareInterfaceSpec.Type.AUDIO,
                HardwareInterfaceSpec.ConnectorType.AUDIO_JACK, HardwareInterfaceSpec.Protocol.ANALOG_AUDIO, 1,
                HardwareInterfaceSpec.Direction.INPUT, OptionalDouble.of(10), Set.of(HardwareInterfaceSpec.Capability.AUDIO));
        HardwareModel first = expansion("TEST-AUDIO-INPUT-1", input);
        HardwareModel second = expansion("TEST-AUDIO-INPUT-2", input);
        HardwareCompatibilityResult result = engine(first, second).evaluatePair(instance(first), instance(second));
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
        assertTrue(result.diagnostic("INTERFACE_DIRECTION_CONFLICT").isPresent());
    }

    @Test
    void laneRequirementsAndDuplicateEndpointsAreConfigurationErrors() {
        HardwareInterfaceSpec pcie = interfaceSpec(HardwareInterfaceSpec.Type.PCI_E,
                HardwareInterfaceSpec.ConnectorType.PCIE_EDGE, HardwareInterfaceSpec.Protocol.PCIE_4_0, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(1_000),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareModel first = expansion("TEST-LANE-FIRST", pcie);
        HardwareModel second = expansion("TEST-LANE-SECOND", pcie);
        HardwareComponentInstance firstInstance = instance(first);
        HardwareComponentInstance secondInstance = instance(second);
        HardwarePortProfile firstPort = new HardwarePortProfile("port", pcie, OptionalInt.of(4), OptionalInt.of(8), Set.of());
        HardwarePortProfile secondPort = new HardwarePortProfile("port", pcie, OptionalInt.of(8), OptionalInt.empty(), Set.of());
        HardwareConfigurationComponent firstComponent = HardwareConfigurationComponent.of(firstInstance,
                HardwareComponentRole.OTHER, List.of(), List.of(firstPort), List.of());
        HardwareConfigurationComponent secondComponent = HardwareConfigurationComponent.of(secondInstance,
                HardwareComponentRole.OTHER, List.of(), List.of(secondPort), List.of());
        HardwareConfigurationConnection connection = new HardwareConfigurationConnection("link",
                new HardwareComponentPortRef(firstInstance.id(), "port"),
                new HardwareComponentPortRef(secondInstance.id(), "port"), HardwareConnectionKind.DATA);
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(firstComponent, secondComponent),
                List.of(connection), List.of(), Set.of(), Optional.empty());
        HardwareCompatibilityResult result = engine(first, second).evaluateConfiguration(configuration);
        assertTrue(result.diagnostic("LANE_COUNT_INSUFFICIENT").isPresent());

        HardwareConfiguration duplicate = new HardwareConfiguration(List.of(firstComponent, secondComponent),
                List.of(connection, new HardwareConfigurationConnection("link-2",
                        new HardwareComponentPortRef(firstInstance.id(), "port"),
                        new HardwareComponentPortRef(secondInstance.id(), "port"), HardwareConnectionKind.DATA)),
                List.of(), Set.of(), Optional.empty());
        HardwareCompatibilityResult duplicateResult = engine(first, second).evaluateConfiguration(duplicate);
        assertTrue(duplicateResult.diagnostic("DUPLICATE_CONNECTION_ENDPOINT").isPresent());
    }

    @Test
    void modelRevisionChangesAreObservedWithoutCaching() {
        HardwareModel revisionOne = cpu("TEST-REVISION", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of());
        HardwareModel board = motherboard("TEST-REVISION-BOARD", HardwarePhysicalSpec.SocketType.AM5, Set.of());
        HardwareModelRegistry registry = new HardwareModelRegistry();
        registry.registerExternal(revisionOne);
        HardwareComponentInstance revisionTwoInstance = new HardwareComponentInstance(UUID.randomUUID(),
                new HardwareModelKey("TEST-REVISION", 2), Optional.empty(), HardwareModelReferenceStatus.UNSUPPORTED_REVISION,
                Optional.empty(), Optional.empty(), new HardwareManufacturingMetadata("Test", "batch", Optional.empty()),
                new HardwareComponentInstanceState(100));
        HardwareCompatibilityEngine engine = new HardwareCompatibilityEngine(registry);
        HardwareCompatibilityResult before = engine.evaluatePair(revisionTwoInstance, instance(board));
        assertTrue(before.diagnostic("MODEL_UNSUPPORTED_REVISION").isPresent());
        HardwareModel revisionTwo = new HardwareModel(new HardwareModelKey("TEST-REVISION", 2), revisionOne.category(),
                revisionOne.subtype(), revisionOne.modelName(), revisionOne.manufacturer(), revisionOne.physical(),
                revisionOne.electrical(), revisionOne.interfaces(), revisionOne.performance(),
                revisionOne.compatibilityRequirements(), revisionOne.requiredTechnologies(), revisionOne.provenance(),
                HardwareModelOrigin.CUSTOM, false);
        registry.registerExternal(revisionTwo);
        HardwareCompatibilityResult after = engine.evaluatePair(revisionTwoInstance, instance(board));
        assertFalse(after.diagnostic("MODEL_UNSUPPORTED_REVISION").isPresent());
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE, after.overall());
    }

    @Test
    void malformedVoltageRequirementReturnsDiagnosticNotRuleFailure() {
        HardwareModel psu = psu("TEST-MALFORMED-PSU", 12, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareModel cpu = cpu("TEST-MALFORMED-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.VOLTAGE, "not-a-number", 1, 0)));
        HardwareCompatibilityResult result = engine(psu, cpu).evaluatePair(instance(psu), instance(cpu));
        assertTrue(result.diagnostic("VOLTAGE_REQUIREMENT_INVALID").isPresent());
        assertFalse(result.diagnostic("RULE_EVALUATION_FAILED").isPresent());
    }

    @Test
    void peakDemandAndUnknownRailCapacityAreNotHidden() {
        HardwareModel cpu = cpu("TEST-PEAK-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareModel psu = psu("TEST-PEAK-PSU", 12, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareComponentInstance cpuInstance = instance(cpu);
        HardwareComponentInstance psuInstance = instance(psu);
        HardwarePowerPortProfile source = new HardwarePowerPortProfile("source", OptionalDouble.of(12), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalDouble.of(5), Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN),
                Set.of(), Optional.of("rail-a"));
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(
                new HardwareConfigurationComponent(cpuInstance, HardwareComponentRole.CPU, List.of(), List.of(),
                        List.of(HardwarePowerPortProfile.of("target")), OptionalDouble.of(100), OptionalDouble.of(800)),
                new HardwareConfigurationComponent(psuInstance, HardwareComponentRole.PSU, List.of(), List.of(), List.of(source),
                        OptionalDouble.empty(), OptionalDouble.empty())), List.of(),
                List.of(new HardwarePowerConnection("power", new HardwareComponentPortRef(psuInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuInstance.id(), "target"), Optional.of("rail-a"))), Set.of(), Optional.empty());
        HardwareCompatibilityResult result = engine(cpu, psu).evaluateConfiguration(configuration);
        assertTrue(result.diagnostic("INSUFFICIENT_POWER_CAPACITY").isPresent());
        assertTrue(result.diagnostic("POWER_CONNECTION_CAPACITY_UNKNOWN").isPresent());
        assertTrue(result.diagnostic("RAIL_CAPACITY_UNKNOWN").isPresent());
    }

    @Test
    void emptyConfigurationAndCustomRulesAreExplicit() {
        HardwareCompatibilityResult empty = engine().evaluateConfiguration(HardwareConfiguration.of(List.of()));
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, empty.overall());
        assertTrue(empty.diagnostic("CONFIGURATION_EMPTY").isPresent());
        HardwareCompatibilityRule custom = new HardwareCompatibilityRule() {
            @Override public String id() { return "test-custom-rule"; }
            @Override public HardwareCompatibilityDimension dimension() { return HardwareCompatibilityDimension.PHYSICAL; }
            @Override public HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input) {
                return HardwareCompatibilityRuleOutcome.diagnostic(HardwareCompatibilityStatus.INCOMPATIBLE,
                        new HardwareCompatibilityDiagnostic(HardwareCompatibilityDimension.PHYSICAL, "CUSTOM_RULE",
                                "Custom rule executed", List.of(), List.of()));
            }
        };
        HardwareModel keyboard = keyboard("TEST-CUSTOM-RULE");
        HardwareCompatibilityEngine engine = new HardwareCompatibilityEngine(registry(keyboard),
                java.util.stream.Stream.concat(HardwareCompatibilityRules.defaults().stream(), java.util.stream.Stream.of(custom)).toList(),
                HardwareCompatibilityLimits.defaults());
        HardwareCompatibilityResult result = engine.evaluatePair(instance(keyboard), instance(keyboard));
        assertTrue(result.diagnostic("CUSTOM_RULE").isPresent());
    }


    @Test
    void exactLinkAndUnknownBandwidthHaveDistinctOutcomes() {
        HardwareInterfaceSpec exact = interfaceSpec(HardwareInterfaceSpec.Type.PCI_E,
                HardwareInterfaceSpec.ConnectorType.PCIE_EDGE, HardwareInterfaceSpec.Protocol.PCIE_4_0, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(1_000),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareModel first = expansion("TEST-EXACT-FIRST", exact);
        HardwareModel second = expansion("TEST-EXACT-SECOND", exact);
        assertEquals(HardwareCompatibilityStatus.COMPATIBLE,
                engine(first, second).evaluatePair(instance(first), instance(second)).overall());
        HardwareInterfaceSpec unknown = interfaceSpec(HardwareInterfaceSpec.Type.PCI_E,
                HardwareInterfaceSpec.ConnectorType.PCIE_EDGE, HardwareInterfaceSpec.Protocol.PCIE_4_0, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.empty(),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareModel unknownModel = expansion("TEST-UNKNOWN-BANDWIDTH", unknown);
        HardwareCompatibilityResult result = engine(first, unknownModel)
                .evaluatePair(instance(first), instance(unknownModel));
        assertEquals(HardwareCompatibilityStatus.INSUFFICIENT_INFORMATION, result.overall());
        assertTrue(result.diagnostic("BANDWIDTH_UNKNOWN").isPresent());
    }

    @Test
    void aggregatePowerCapacityIsCheckedIndependentlyOfRails() {
        HardwareModel cpu = cpu("TEST-AGGREGATE-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareModel psu = psu("TEST-AGGREGATE-PSU", 12, 650, HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareConfiguration configuration = powerConfiguration(instance(cpu), instance(psu), 720, 720,
                OptionalDouble.of(650), Optional.of("rail-a"));
        HardwareCompatibilityResult result = engine(cpu, psu).evaluateConfiguration(configuration);
        assertTrue(result.diagnostic("INSUFFICIENT_POWER_CAPACITY").isPresent());
    }

    @Test
    void secureBootMemoryAndBootDeviceFirmwareChecksAreEnforced() {
        HardwareModel cpu = cpu("TEST-SECURE-BOOT-CPU", HardwarePhysicalSpec.SocketType.AM5, 1.2, 65, Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.FIRMWARE,
                        HardwareFirmwareCapability.SECURE_BOOT, 1, 0)));
        HardwarePlatformContext insecure = new HardwarePlatformContext("TEST-PLATFORM", Optional.of("X86_64"),
                OptionalInt.of(1), Optional.of(Set.of()), Optional.of(Set.of(HardwareMemoryTechnology.DDR5)),
                Optional.of(Set.of()), Optional.of(true), Optional.of(false));
        HardwareCompatibilityResult secure = engine(cpu).evaluatePair(instance(cpu), instance(cpu), insecure);
        assertTrue(secure.diagnostic("SECURE_BOOT_UNSUPPORTED").isPresent());

        HardwareModel ram = memory("TEST-FIRMWARE-RAM", HardwarePhysicalSpec.MountType.DIMM_SLOT);
        HardwarePlatformContext ddr4Platform = new HardwarePlatformContext("TEST-PLATFORM", Optional.of("X86_64"),
                OptionalInt.of(1), Optional.of(Set.of()), Optional.of(Set.of(HardwareMemoryTechnology.DDR4)),
                Optional.of(Set.of()), Optional.of(false), Optional.of(true));
        HardwareCompatibilityResult memory = engine(ram).evaluatePair(instance(ram), instance(ram), ddr4Platform);
        assertTrue(memory.diagnostic("MEMORY_TECHNOLOGY_UNSUPPORTED").isPresent());

        HardwareModel storage = storage("TEST-BOOT-STORAGE");
        HardwarePlatformContext noBootMetadata = new HardwarePlatformContext("TEST-PLATFORM", Optional.of("X86_64"),
                OptionalInt.of(1), Optional.of(Set.of()), Optional.of(Set.of(HardwareMemoryTechnology.DDR5)),
                Optional.empty(), Optional.of(false), Optional.of(true));
        HardwareCompatibilityResult bootUnknown = engine(storage).evaluatePair(instance(storage), instance(storage), noBootMetadata);
        assertTrue(bootUnknown.diagnostic("BOOT_METADATA_MISSING").isPresent());
        HardwarePlatformContext wrongBoot = new HardwarePlatformContext("TEST-PLATFORM", Optional.of("X86_64"),
                OptionalInt.of(1), Optional.of(Set.of()), Optional.of(Set.of(HardwareMemoryTechnology.DDR5)),
                Optional.of(Set.of(HardwareInterfaceSpec.Protocol.SATA_3_0)), Optional.of(false), Optional.of(true));
        HardwareCompatibilityResult bootMismatch = engine(storage).evaluatePair(instance(storage), instance(storage), wrongBoot);
        assertTrue(bootMismatch.diagnostic("BOOT_DEVICE_UNSUPPORTED").isPresent());
    }

    @Test
    void numericPowerOverflowIsBounded() {
        HardwareModel cpu = cpu("TEST-OVERFLOW-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareModel keyboard = keyboard("TEST-OVERFLOW-SOURCE");
        HardwareComponentInstance cpuInstance = instance(cpu);
        HardwareComponentInstance sourceInstance = instance(keyboard);
        HardwarePowerPortProfile source = new HardwarePowerPortProfile("source", OptionalDouble.of(12), OptionalDouble.empty(),
                OptionalDouble.of(Double.MAX_VALUE), OptionalDouble.of(5),
                Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), Set.of(), Optional.empty());
        HardwareConfiguration configuration = new HardwareConfiguration(List.of(
                new HardwareConfigurationComponent(cpuInstance, HardwareComponentRole.CPU, List.of(), List.of(),
                        List.of(HardwarePowerPortProfile.of("target")), OptionalDouble.empty(), OptionalDouble.empty()),
                new HardwareConfigurationComponent(sourceInstance, HardwareComponentRole.OTHER, List.of(), List.of(), List.of(source),
                        OptionalDouble.empty(), OptionalDouble.empty())), List.of(),
                List.of(new HardwarePowerConnection("power", new HardwareComponentPortRef(sourceInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuInstance.id(), "target"), Optional.empty())), Set.of(), Optional.empty());
        HardwareCompatibilityResult result = engine(cpu, keyboard).evaluateConfiguration(configuration);
        assertTrue(result.diagnostic("NUMERIC_LIMIT_EXCEEDED").isPresent());
    }

    @Test
    void reversedConfigurationProducesTheSameResult() {
        HardwareModel keyboard = keyboard("TEST-REVERSED");
        HardwareComponentInstance first = instance(keyboard);
        HardwareComponentInstance second = instance(keyboard);
        HardwareSlotAssignment slot = HardwareSlotAssignment.of("slot", HardwareSlotKind.CUSTOM, 1, true);
        HardwareConfigurationComponent firstComponent = HardwareConfigurationComponent.of(first,
                HardwareComponentRole.OTHER, List.of(slot), List.of(), List.of());
        HardwareConfigurationComponent secondComponent = HardwareConfigurationComponent.of(second,
                HardwareComponentRole.OTHER, List.of(slot), List.of(), List.of());
        HardwareConfiguration forward = new HardwareConfiguration(List.of(firstComponent, secondComponent), List.of(), List.of(),
                Set.of(HardwareComponentRole.CPU), Optional.empty());
        HardwareConfiguration reversed = new HardwareConfiguration(List.of(secondComponent, firstComponent), List.of(), List.of(),
                Set.of(HardwareComponentRole.CPU), Optional.empty());
        HardwareCompatibilityEngine engine = engine(keyboard);
        assertEquals(engine.evaluateConfiguration(forward), engine.evaluateConfiguration(reversed));
    }

    @Test
    void diagnosticAndRuleBoundsAreEnforced() {
        HardwareCompatibilityRule noisy = new HardwareCompatibilityRule() {
            @Override public String id() { return "test-noisy-rule"; }
            @Override public HardwareCompatibilityDimension dimension() { return HardwareCompatibilityDimension.PHYSICAL; }
            @Override public HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input) {
                List<HardwareCompatibilityDiagnostic> diagnostics = new java.util.ArrayList<>();
                for (int index = 0; index < 10; index++) {
                    diagnostics.add(new HardwareCompatibilityDiagnostic(HardwareCompatibilityDimension.PHYSICAL,
                            String.format("CUSTOM_%02d", index), "Noisy custom diagnostic", List.of(), List.of()));
                }
                return new HardwareCompatibilityRuleOutcome(HardwareCompatibilityStatus.INCOMPATIBLE, diagnostics, List.of());
            }
        };
        HardwareModel keyboard = keyboard("TEST-NOISY");
        HardwareCompatibilityEngine engine = new HardwareCompatibilityEngine(registry(keyboard),
                java.util.stream.Stream.concat(HardwareCompatibilityRules.defaults().stream(), java.util.stream.Stream.of(noisy)).toList(),
                new HardwareCompatibilityLimits(64, 128, 64, 3, 1));
        HardwareCompatibilityResult result = engine.evaluatePair(instance(keyboard), instance(keyboard));
        assertEquals(3, result.diagnostics().size());
        assertTrue(result.diagnostic("DIAGNOSTIC_LIMIT_EXCEEDED").isPresent());
        HardwareCompatibilityRule duplicate = new HardwareCompatibilityRule() {
            @Override public String id() { return "test-noisy-rule"; }
            @Override public HardwareCompatibilityDimension dimension() { return HardwareCompatibilityDimension.PHYSICAL; }
            @Override public HardwareCompatibilityRuleOutcome evaluate(HardwareCompatibilityRuleInput input) {
                return HardwareCompatibilityRuleOutcome.of(HardwareCompatibilityStatus.COMPATIBLE);
            }
        };
        assertThrows(IllegalArgumentException.class, () -> new HardwareCompatibilityEngine(registry(keyboard),
                List.of(noisy, duplicate), HardwareCompatibilityLimits.defaults()));
    }


    @Test
    void coolerSocketAndPowerCapabilitiesAreChecked() {
        HardwareModel cooler = cooler("TEST-COOLER-AM5", HardwarePhysicalSpec.SocketType.AM5);
        HardwareModel board = motherboard("TEST-COOLER-BOARD", HardwarePhysicalSpec.SocketType.LGA1700, Set.of());
        HardwareCompatibilityResult socket = engine(cooler, board).evaluatePair(instance(cooler), instance(board));
        assertTrue(socket.diagnostic("SOCKET_MISMATCH").isPresent());

        HardwareModel cpu = cpu("TEST-POWER-CAPABILITY-CPU", HardwarePhysicalSpec.SocketType.AM5, 12, 65, Set.of());
        HardwareModel psu = psu("TEST-POWER-CAPABILITY-PSU", 12, 650,
                HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN);
        HardwareConfiguration configuration = powerConfiguration(instance(cpu), instance(psu), 65, 95,
                OptionalDouble.of(650), Optional.of("rail-a"), Set.of(HardwareInterfaceSpec.Capability.CONTROL));
        HardwareCompatibilityResult power = engine(cpu, psu).evaluateConfiguration(configuration);
        assertTrue(power.diagnostic("POWER_CAPABILITY_MISSING").isPresent());
    }


    @Test
    void declaredProtocolRequirementCannotBeBypassedByMatchingSpecs() {
        HardwareInterfaceSpec ddr4 = interfaceSpec(HardwareInterfaceSpec.Type.DIMM,
                HardwareInterfaceSpec.ConnectorType.DIMM_CONNECTOR, HardwareInterfaceSpec.Protocol.DDR4, 1,
                HardwareInterfaceSpec.Direction.BIDIRECTIONAL, OptionalDouble.of(100),
                Set.of(HardwareInterfaceSpec.Capability.DATA));
        HardwareModel first = withRequirements(expansion("TEST-PROTOCOL-REQUIREMENT", ddr4), Set.of(
                new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.PROTOCOL, "DDR5", 1, 0)));
        HardwareModel second = expansion("TEST-PROTOCOL-SPECS", ddr4);
        HardwareCompatibilityResult result = engine(first, second).evaluatePair(instance(first), instance(second));
        assertTrue(result.diagnostic("PROTOCOL_REQUIREMENT_MISSING").isPresent());
        assertEquals(HardwareCompatibilityStatus.INCOMPATIBLE, result.overall());
    }

    private static HardwareCompatibilityEngine engine(HardwareModel... models) {
        HardwareModelRegistry registry = new HardwareModelRegistry();
        for (HardwareModel model : models) {
            registry.registerExternal(model);
        }
        return new HardwareCompatibilityEngine(registry);
    }

    private static HardwareComponentInstance instance(HardwareModel model) {
        return HardwareComponentInstance.create(model);
    }

    private static HardwareModel cpu(String id, HardwarePhysicalSpec.SocketType socket, double voltage, double power,
                                     Set<HardwareCompatibilityRequirement> requirements) {
        return model(id, HardwareCategory.PROCESSING, HardwareSubtype.CPU, processing(),
                physical(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, socket, HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET),
                electrical(voltage, power, Math.max(95, power), HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN),
                List.of(), requirements);
    }

    private static HardwareModel motherboard(String id, HardwarePhysicalSpec.SocketType socket,
                                              Set<HardwareCompatibilityRequirement> requirements) {
        return model(id, HardwareCategory.PLATFORM, HardwareSubtype.MOTHERBOARD, platform(),
                physical(HardwarePhysicalSpec.FormFactor.MOTHERBOARD, socket, HardwarePhysicalSpec.MountType.MOTHERBOARD_SOCKET),
                electrical(12, 0, 1_000, HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), List.of(), requirements);
    }

    private static HardwareModel psu(String id, double voltage, double capacity,
                                     HardwareElectricalSpec.PowerConnectorType connector) {
        return model(id, HardwareCategory.POWER, HardwareSubtype.PSU, power(capacity),
                physical(HardwarePhysicalSpec.FormFactor.POWER_MODULE, null, HardwarePhysicalSpec.MountType.NONE),
                electrical(voltage, 0, capacity, connector), List.of(), Set.of());
    }

    private static HardwareModel expansion(String id, HardwareInterfaceSpec interfaceSpec) {
        return model(id, HardwareCategory.CONNECTIVITY_EXPANSION, HardwareSubtype.EXPANSION_CARD, connectivity(),
                physical(HardwarePhysicalSpec.FormFactor.EXPANSION_CARD, null, HardwarePhysicalSpec.MountType.PCI_E_SLOT),
                electrical(12, 10, 20, HardwareElectricalSpec.PowerConnectorType.PCIE_8_PIN), List.of(interfaceSpec), Set.of());
    }

    private static HardwareModel keyboard(String id) {
        return model(id, HardwareCategory.PERIPHERAL, HardwareSubtype.KEYBOARD,
                new HardwarePeripheralPerformance(0, 0, OptionalDouble.empty(), OptionalDouble.empty(), OptionalDouble.empty(),
                        OptionalDouble.empty(), 1),
                physical(HardwarePhysicalSpec.FormFactor.PERIPHERAL, HardwarePhysicalSpec.SocketType.USB_C,
                        HardwarePhysicalSpec.MountType.USB), electrical(5, 1, 5,
                        HardwareElectricalSpec.PowerConnectorType.USB_C_PD), List.of(), Set.of());
    }

    private static HardwareModel model(String id, HardwareCategory category, HardwareSubtype subtype,
                                       HardwarePerformanceSpec performance, HardwarePhysicalSpec physical,
                                       HardwareElectricalSpec electrical, List<HardwareInterfaceSpec> interfaces,
                                       Set<HardwareCompatibilityRequirement> requirements) {
        return new HardwareModel(new HardwareModelKey(id, 1), category, subtype, id, "Stage 2 Test", physical, electrical,
                interfaces, performance, requirements, Set.of(),
                new HardwareModelProvenance("test:hardware-compatibility", "TheAGX", "docs/hardware-compatibility.md"),
                HardwareModelOrigin.CUSTOM, false);
    }

    private static HardwarePhysicalSpec physical(HardwarePhysicalSpec.FormFactor formFactor,
                                                  HardwarePhysicalSpec.SocketType socket,
                                                  HardwarePhysicalSpec.MountType... mounts) {
        return new HardwarePhysicalSpec(formFactor, 10, 10, 10, OptionalDouble.of(100), 1_000, Set.of(mounts),
                socket == null ? Set.of() : Set.of(socket));
    }

    private static HardwareElectricalSpec electrical(double voltage, double power, double maximumPower,
                                                      HardwareElectricalSpec.PowerConnectorType... connectors) {
        return new HardwareElectricalSpec(OptionalDouble.of(voltage), power, OptionalDouble.empty(), Set.of(connectors),
                OptionalDouble.of(voltage + 1), OptionalDouble.empty(), OptionalDouble.of(maximumPower));
    }

    private static HardwareInterfaceSpec interfaceSpec(HardwareInterfaceSpec.Type type,
                                                        HardwareInterfaceSpec.ConnectorType connector,
                                                        HardwareInterfaceSpec.Protocol protocol, int version,
                                                        HardwareInterfaceSpec.Direction direction,
                                                        OptionalDouble bandwidth, Set<HardwareInterfaceSpec.Capability> capabilities) {
        return new HardwareInterfaceSpec(type, connector, protocol, version, bandwidth, direction, capabilities);
    }

    private static HardwareProcessingPerformance processing() {
        return new HardwareProcessingPerformance(8, 16, 3_500, OptionalDouble.empty(), 1_000, OptionalDouble.empty(),
                OptionalDouble.empty());
    }

    private static HardwarePlatformPerformance platform() {
        return new HardwarePlatformPerformance(4, 4, 4, 1_000_000_000_000L, 1_000);
    }

    private static HardwarePowerPerformance power(double capacity) {
        return new HardwarePowerPerformance(OptionalDouble.empty(), capacity, HardwarePowerChemistry.PSU);
    }

    private static HardwareConnectivityPerformance connectivity() {
        return new HardwareConnectivityPerformance(OptionalDouble.of(1_000), 0, OptionalDouble.empty(), 1);
    }

    private static HardwareConfiguration powerConfiguration(HardwareComponentInstance cpuInstance,
                                                             HardwareComponentInstance psuInstance, double demand, double peak,
                                                             OptionalDouble sourcePower, Optional<String> rail) {
        return powerConfiguration(cpuInstance, psuInstance, demand, peak, sourcePower, rail, Set.of());
    }

    private static HardwareConfiguration powerConfiguration(HardwareComponentInstance cpuInstance,
                                                             HardwareComponentInstance psuInstance, double demand, double peak,
                                                             OptionalDouble sourcePower, Optional<String> rail,
                                                             Set<HardwareInterfaceSpec.Capability> targetCapabilities) {
        HardwarePowerPortProfile source = new HardwarePowerPortProfile("source", OptionalDouble.of(12), OptionalDouble.empty(),
                sourcePower, OptionalDouble.of(5), Set.of(HardwareElectricalSpec.PowerConnectorType.EPS_8_PIN), Set.of(), rail);
        HardwarePowerPortProfile target = new HardwarePowerPortProfile("target", OptionalDouble.empty(), OptionalDouble.empty(),
                OptionalDouble.empty(), OptionalDouble.empty(), Set.of(), targetCapabilities, Optional.empty());
        return new HardwareConfiguration(List.of(
                new HardwareConfigurationComponent(cpuInstance, HardwareComponentRole.CPU, List.of(), List.of(), List.of(target),
                        OptionalDouble.of(demand), OptionalDouble.of(peak)),
                new HardwareConfigurationComponent(psuInstance, HardwareComponentRole.PSU, List.of(), List.of(), List.of(source),
                        OptionalDouble.empty(), OptionalDouble.empty())), List.of(),
                List.of(new HardwarePowerConnection("power", new HardwareComponentPortRef(psuInstance.id(), "source"),
                        new HardwareComponentPortRef(cpuInstance.id(), "target"), rail)), Set.of(), Optional.empty());
    }

    private static HardwareModel storage(String id) {
        return model(id, HardwareCategory.STORAGE, HardwareSubtype.NVME_SSD,
                new HardwareStoragePerformance(1_000_000_000_000L, 500, 500, OptionalDouble.empty(), 2),
                physical(HardwarePhysicalSpec.FormFactor.STORAGE_MODULE, HardwarePhysicalSpec.SocketType.M_2_M_KEY,
                        HardwarePhysicalSpec.MountType.M_2_SLOT), electrical(12, 5, 10,
                        HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER),
                List.of(interfaceSpec(HardwareInterfaceSpec.Type.M_2_NVME, HardwareInterfaceSpec.ConnectorType.M_2_CONNECTOR,
                        HardwareInterfaceSpec.Protocol.NVME_2_0, 1, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        OptionalDouble.of(1_000), Set.of(HardwareInterfaceSpec.Capability.STORAGE))),
                Set.of(new HardwareCompatibilityRequirement(HardwareCompatibilityRequirement.Type.PROTOCOL, "NVME_2_0", 1, 0)));
    }

    private static HardwareModel withRequirements(HardwareModel model, Set<HardwareCompatibilityRequirement> requirements) {
        return new HardwareModel(model.key(), model.category(), model.subtype(), model.modelName(), model.manufacturer(),
                model.physical(), model.electrical(), model.interfaces(), model.performance(), requirements,
                model.requiredTechnologies(), model.provenance(), model.origin(), model.obsolete());
    }

    private static HardwareModelRegistry registry(HardwareModel... models) {
        HardwareModelRegistry registry = new HardwareModelRegistry();
        for (HardwareModel model : models) {
            registry.registerExternal(model);
        }
        return registry;
    }

    private static HardwareModel cooler(String id, HardwarePhysicalSpec.SocketType socket) {
        return model(id, HardwareCategory.COOLING, HardwareSubtype.AIR_COOLER,
                new HardwareCoolingPerformance(OptionalDouble.of(50), OptionalDouble.of(20), OptionalDouble.empty(),
                        OptionalDouble.empty()),
                physical(HardwarePhysicalSpec.FormFactor.COOLING_MODULE, socket, HardwarePhysicalSpec.MountType.SCREW_MOUNT),
                electrical(12, 5, 10, HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), List.of(), Set.of());
    }

    private static HardwareModel memory(String id, HardwarePhysicalSpec.MountType mount) {
        return model(id, HardwareCategory.MEMORY, HardwareSubtype.RAM,
                new HardwareMemoryPerformance(1_000_000_000L, 5_600, OptionalDouble.empty(), HardwareMemoryTechnology.DDR5),
                physical(HardwarePhysicalSpec.FormFactor.MEMORY_MODULE, HardwarePhysicalSpec.SocketType.DIMM, mount),
                electrical(1.2, 5, 10, HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), List.of(), Set.of());
    }

    private static HardwareModel motherboardWithMount(String id, HardwarePhysicalSpec.SocketType socket,
                                                       HardwarePhysicalSpec.MountType mount,
                                                       HardwarePhysicalSpec.FormFactor formFactor,
                                                       Set<HardwareCompatibilityRequirement> requirements) {
        return model(id, HardwareCategory.PLATFORM, HardwareSubtype.MOTHERBOARD, platform(),
                physical(formFactor, socket, mount), electrical(12, 0, 1_000,
                        HardwareElectricalSpec.PowerConnectorType.MOTHERBOARD_POWER), List.of(), requirements);
    }

    private static HardwareModel chassis(String id, HardwarePhysicalSpec.FormFactor formFactor,
                                         Set<HardwareCompatibilityRequirement> requirements) {
        return model(id, HardwareCategory.PLATFORM, HardwareSubtype.CASE_CHASSIS, platform(),
                physical(formFactor, null, HardwarePhysicalSpec.MountType.CASE_MOUNT),
                new HardwareElectricalSpec(OptionalDouble.empty(), 0, OptionalDouble.empty(),
                        Set.of(HardwareElectricalSpec.PowerConnectorType.NONE), OptionalDouble.empty(), OptionalDouble.empty(),
                        OptionalDouble.of(0)), List.of(), requirements);
    }

    private static HardwareModel gpu(String id) {
        return model(id, HardwareCategory.PROCESSING, HardwareSubtype.GPU, processing(),
                new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.EXPANSION_CARD, 300, 100, 50,
                        OptionalDouble.of(1_000), 1_000, Set.of(HardwarePhysicalSpec.MountType.PCI_E_SLOT), Set.of()),
                electrical(12, 100, 200, HardwareElectricalSpec.PowerConnectorType.PCIE_8_PIN), List.of(), Set.of());
    }

    private static HardwarePlatformContext platform(int firmwareVersion, String capability, int capabilityVersion,
                                                     String architecture) {
        return new HardwarePlatformContext("TEST-PLATFORM", Optional.of(architecture), OptionalInt.of(firmwareVersion),
                Optional.of(Set.of(new HardwareFirmwareCapability(capability, capabilityVersion))),
                Optional.of(Set.of(HardwareMemoryTechnology.DDR5)), Optional.of(Set.of(HardwareInterfaceSpec.Protocol.NVME_2_0)),
                Optional.of(false), Optional.of(true));
    }
}
