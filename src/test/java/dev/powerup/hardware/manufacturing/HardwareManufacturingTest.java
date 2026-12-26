package dev.powerup.hardware.manufacturing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceCodec;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class HardwareManufacturingTest {
    private static final String STATION = "precision-assembly";
    private static final ManufacturingDefinitionKey CPU_DEFINITION =
            new ManufacturingDefinitionKey("PU-MFG-CPU-08C-35", 1);

    @Test
    void catalogIsImmutableDeterministicAndRejectsDuplicatesAndUnknownModels() {
        ManufacturingCatalog catalog = ManufacturingCatalog.withBuiltins();
        assertEquals(2, catalog.size());
        assertEquals(CPU_DEFINITION, catalog.definitions().get(0).key());
        ManufacturingDefinition cpu = catalog.find(CPU_DEFINITION).orElseThrow();
        ManufacturingCatalogException duplicate = assertThrows(ManufacturingCatalogException.class,
                () -> catalog.registerBuiltIn(cpu));
        assertEquals("DUPLICATE_DEFINITION", duplicate.code());
        ManufacturingCatalogException origin = assertThrows(ManufacturingCatalogException.class,
                () -> catalog.registerExternal(cpu));
        assertEquals("ORIGIN_MISMATCH", origin.code());
        ManufacturingDefinition unknown = definition("PU-MFG-UNKNOWN", new HardwareModelKey("missing-model", 1),
                ManufacturingOutputMetadataPolicy.OPTIONAL_CUSTOM_NAME);
        ManufacturingCatalogException missing = assertThrows(ManufacturingCatalogException.class,
                () -> catalog.registerExternal(unknown));
        assertEquals("UNKNOWN_MODEL", missing.code());
        assertEquals(catalog.definitions(), ManufacturingCatalog.withBuiltins().definitions());
    }

    @Test
    void resourceReservationIsAtomicAndCompensatesExactlyOnce() {
        ManufacturingResourceLedger ledger = ManufacturingResourceLedger.withDefaults();
        ManufacturingResourceRequest request = ManufacturingModels.builtins().get(0).resources();
        long iron = ledger.balance("minecraft:iron_ingot");
        long energy = ledger.balance(ManufacturingEnergyUnit.RF);
        ManufacturingResourceReservation reservation = ledger.reserve(request);
        assertEquals(iron - 4, ledger.balance("minecraft:iron_ingot"));
        assertEquals(energy - 500, ledger.balance(ManufacturingEnergyUnit.RF));
        assertTrue(reservation.commit());
        assertFalse(reservation.commit());
        assertTrue(reservation.rollback());
        assertFalse(reservation.rollback());
        assertEquals(iron, ledger.balance("minecraft:iron_ingot"));
        assertEquals(energy, ledger.balance(ManufacturingEnergyUnit.RF));
        ManufacturingResourceRequest tooMuch = new ManufacturingResourceRequest(List.of(
                ManufacturingMaterial.of("minecraft:iron_ingot", ManufacturingLimits.MAX_QUANTITY)), Optional.empty());
        ManufacturingResourceException insufficient = assertThrows(ManufacturingResourceException.class,
                () -> ledger.reserve(tooMuch));
        assertEquals("INSUFFICIENT_MATERIALS", insufficient.code());
        assertEquals(iron, ledger.balance("minecraft:iron_ingot"));
    }

    @Test
    void zeroEnergyUnitsSurviveSnapshotRestore() {
        ManufacturingResourceLedger ledger = new ManufacturingResourceLedger();
        ledger.grant(ManufacturingEnergy.of(0, ManufacturingEnergyUnit.RF));
        ManufacturingResourceLedgerSnapshot snapshot = ledger.snapshot();
        ManufacturingResourceLedger restored = new ManufacturingResourceLedger();
        restored.restore(ManufacturingResourceLedgerCodec.decode(
                ManufacturingResourceLedgerCodec.encode(snapshot)));
        assertTrue(restored.supportedEnergyUnits().contains(ManufacturingEnergyUnit.RF));
        assertEquals(0, restored.balance(ManufacturingEnergyUnit.RF));
        ManufacturingResourceException error = assertThrows(ManufacturingResourceException.class,
                () -> restored.reserve(new ManufacturingResourceRequest(List.of(),
                        Optional.of(ManufacturingEnergy.of(1, ManufacturingEnergyUnit.RF)))));
        assertEquals("INSUFFICIENT_ENERGY", error.code());
    }

    @Test
    void namingNormalizesUnicodeAndRejectsMalformedOrUnsafeNames() {
        assertEquals("Café", ManufacturingNaming.normalize("Cafe\u0301"));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingNaming.normalize("bad\nname"));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingNaming.normalize(" Titan"));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingNaming.normalize(" "));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingNaming.normalize("x".repeat(65)));
        assertThrows(IllegalArgumentException.class,
                () -> ManufacturingNaming.normalize("\uD800"));
        assertThrows(IllegalArgumentException.class,
                () -> ManufacturingNaming.normalize("\uDC00"));
    }

    @Test
    void manufacturingProducesUniqueNamedInstancesWithoutMutatingModels() {
        Fixture fixture = new Fixture();
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        ManufacturingJob first = fixture.service.submit(firstId, CPU_DEFINITION, STATION,
                Optional.of(ownerA), Optional.of("Titan"));
        assertEquals(ManufacturingJobStatus.QUEUED, first.status());
        assertEquals(first, fixture.service.submit(firstId, CPU_DEFINITION, STATION,
                Optional.of(ownerA), Optional.of("Titan")));
        assertEquals(1, fixture.service.size());
        assertThrows(ManufacturingServiceException.class, () -> fixture.service.submit(firstId, CPU_DEFINITION,
                STATION, Optional.of(ownerB), Optional.of("Beast")));
        fixture.service.start(firstId);
        fixture.service.advance(firstId, 199);
        assertEquals(ManufacturingJobStatus.RUNNING, fixture.service.requireJob(firstId).status());
        ManufacturingJob completed = fixture.service.advance(firstId, 1);
        assertEquals(ManufacturingJobStatus.COMPLETED, completed.status());
        HardwareComponentInstance output = completed.output().orElseThrow();
        assertEquals(HardwareModels.cpu().key(), output.modelKey());
        assertEquals(Optional.of("Titan"), output.customName());
        assertEquals(Optional.of(ownerA), output.owner());
        assertEquals(Optional.of(ownerA), output.manufacturing().manufacturedBy());
        assertEquals(HardwareModels.cpu().physical(), output.model().orElseThrow().physical());
        assertEquals(output, fixture.service.claimOutput(firstId));
        assertTrue(fixture.service.requireJob(firstId).outputClaimed());
        assertEquals(output, fixture.service.claimOutput(firstId));
        assertEquals(fixture.service.requireJob(firstId), fixture.service.complete(firstId));

        fixture.service.submit(secondId, CPU_DEFINITION, STATION, Optional.of(ownerB), Optional.of("Beast"));
        fixture.service.start(secondId);
        ManufacturingJob second = fixture.service.advance(secondId, 200);
        assertNotEquals(output.id(), second.output().orElseThrow().id());
        assertEquals(output.model(), second.output().orElseThrow().model());
        assertEquals(Optional.of("Beast"), second.output().orElseThrow().customName());
        assertEquals(Optional.of(ownerB), second.output().orElseThrow().owner());
    }

    @Test
    void insufficientResourcesDoNotCreateJobsOrConsumePartialBalances() {
        ManufacturingResourceLedger ledger = new ManufacturingResourceLedger();
        ledger.grant("minecraft:iron_ingot", 1);
        ledger.grant(ManufacturingEnergy.of(100, ManufacturingEnergyUnit.RF));
        Fixture fixture = new Fixture(ledger, 1);
        ManufacturingResourceException error = assertThrows(ManufacturingResourceException.class,
                () -> fixture.service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION,
                        Optional.empty(), Optional.empty()));
        assertEquals("INSUFFICIENT_MATERIALS", error.code());
        assertEquals(0, fixture.service.size());
        assertEquals(1, ledger.balance("minecraft:iron_ingot"));
        assertEquals(100, ledger.balance(ManufacturingEnergyUnit.RF));
    }

    @Test
    void cancellationAndFailureReleaseResourcesAndNeverProduceOutput() {
        Fixture fixture = new Fixture();
        UUID cancelledId = UUID.randomUUID();
        fixture.service.submit(cancelledId, CPU_DEFINITION, STATION, Optional.empty(), Optional.of("Cancel"));
        long iron = fixture.ledger.balance("minecraft:iron_ingot");
        ManufacturingJob cancelled = fixture.service.cancel(cancelledId);
        assertEquals(ManufacturingJobStatus.CANCELLED, cancelled.status());
        assertEquals(ManufacturingResourceState.RELEASED, cancelled.resourceState());
        assertTrue(cancelled.output().isEmpty());
        assertEquals(iron + 4, fixture.ledger.balance("minecraft:iron_ingot"));
        assertEquals(cancelled, fixture.service.cancel(cancelledId));

        UUID failedId = UUID.randomUUID();
        fixture.service.submit(failedId, CPU_DEFINITION, STATION, Optional.empty(), Optional.empty());
        fixture.service.start(failedId);
        ManufacturingJob failed = fixture.service.fail(failedId, "TEST_FAILURE", "intentional test failure");
        assertEquals(ManufacturingJobStatus.FAILED, failed.status());
        assertEquals(ManufacturingResourceState.RELEASED, failed.resourceState());
        assertTrue(failed.output().isEmpty());
        assertEquals(failed, fixture.service.fail(failedId, "OTHER", "ignored duplicate"));
    }

    @Test
    void stationCapabilitiesTechnologyEnergyAndCapacityAreValidated() {
        ManufacturingResourceLedger ledger = ManufacturingResourceLedger.withDefaults();
        ManufacturingStationRegistry stations = new ManufacturingStationRegistry();
        stations.register(ManufacturingStations.inMemory(STATION, Set.of(ManufacturingCapability.of("other")),
                1, 1, ledger));
        ManufacturingService service = new ManufacturingService(ManufacturingCatalog.withBuiltins(), stations,
                new AtomicLong()::get);
        ManufacturingServiceException capability = assertThrows(ManufacturingServiceException.class,
                () -> service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION, Optional.empty(), Optional.empty()));
        assertEquals("UNSUPPORTED_CAPABILITY", capability.code());

        Fixture lowTech = new Fixture(ManufacturingResourceLedger.withDefaults(), 1, 0,
                Set.of(ManufacturingModels.PRECISION_ASSEMBLY));
        ManufacturingServiceException technology = assertThrows(ManufacturingServiceException.class,
                () -> lowTech.service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION,
                        Optional.empty(), Optional.empty()));
        assertEquals("INSUFFICIENT_TECHNOLOGY", technology.code());

        Fixture capacity = new Fixture(ManufacturingResourceLedger.withDefaults(), 1);
        capacity.service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION, Optional.empty(), Optional.empty());
        ManufacturingServiceException full = assertThrows(ManufacturingServiceException.class,
                () -> capacity.service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION,
                        Optional.empty(), Optional.empty()));
        assertEquals("STATION_CAPACITY_REACHED", full.code());
        assertEquals(1, capacity.service.size());
    }

    @Test
    void outputMetadataPoliciesAreEnforced() {
        ManufacturingCatalog catalog = ManufacturingCatalog.withBuiltins();
        ManufacturingDefinition required = definition("PU-MFG-REQUIRED", HardwareModels.cpu().key(),
                ManufacturingOutputMetadataPolicy.REQUIRED_CUSTOM_NAME);
        ManufacturingDefinition defaulted = definition("PU-MFG-DEFAULT", HardwareModels.cpu().key(),
                ManufacturingOutputMetadataPolicy.DEFAULT_NAME);
        catalog.registerExternal(required);
        catalog.registerExternal(defaulted);
        Fixture fixture = new Fixture(catalog, ManufacturingResourceLedger.withDefaults(), 4);
        ManufacturingServiceException missing = assertThrows(ManufacturingServiceException.class,
                () -> fixture.service.submit(UUID.randomUUID(), required.key(), STATION,
                        Optional.empty(), Optional.empty()));
        assertEquals("CUSTOM_NAME_REQUIRED", missing.code());
        ManufacturingServiceException forbidden = assertThrows(ManufacturingServiceException.class,
                () -> fixture.service.submit(UUID.randomUUID(), defaulted.key(), STATION,
                        Optional.empty(), Optional.of("Custom")));
        assertEquals("CUSTOM_NAME_NOT_ALLOWED", forbidden.code());
        ManufacturingJob job = fixture.service.submit(UUID.randomUUID(), defaulted.key(), STATION,
                Optional.empty(), Optional.empty());
        assertEquals(HardwareModels.cpu().modelName(), job.instanceName());
    }

    @Test
    void jobAndLedgerCodecsRoundTripAndRejectCorruption() {
        Fixture fixture = new Fixture();
        UUID id = UUID.randomUUID();
        fixture.service.submit(id, CPU_DEFINITION, STATION, Optional.of(UUID.randomUUID()), Optional.of("Titan"));
        fixture.service.start(id);
        ManufacturingJob job = fixture.service.advance(id, 200);
        byte[] encoded = ManufacturingJobCodec.encode(job);
        assertEquals(job, ManufacturingJobCodec.decode(encoded, fixture.catalog));
        assertEquals(job, ManufacturingJobCodec.decodeBase64(ManufacturingJobCodec.encodeBase64(job), fixture.catalog));
        assertArrayEquals(encoded, ManufacturingJobCodec.encode(ManufacturingJobCodec.decode(encoded, fixture.catalog)));
        ManufacturingResourceLedgerSnapshot snapshot = fixture.service.resourceSnapshot();
        assertEquals(snapshot, ManufacturingResourceLedgerCodec.decode(
                ManufacturingResourceLedgerCodec.encode(snapshot)));
        assertEquals(snapshot, ManufacturingResourceLedgerCodec.decodeBase64(
                ManufacturingResourceLedgerCodec.encodeBase64(snapshot)));

        byte[] corrupted = encoded.clone();
        corrupted[corrupted.length - 1] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> ManufacturingJobCodec.decode(corrupted, fixture.catalog));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingJobCodec.decode(
                Arrays.copyOf(encoded, encoded.length + 1), fixture.catalog));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingJobCodec.decode(
                new byte[ManufacturingLimits.MAX_RECORD_BYTES + 1], fixture.catalog));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingJobCodec.decodeBase64("not base64", fixture.catalog));
        assertThrows(IllegalArgumentException.class, () -> new ManufacturingResourceLedgerSnapshot(
                List.of(ManufacturingMaterial.of("minecraft:iron_ingot", 1),
                        ManufacturingMaterial.of("minecraft:iron_ingot", 2)), List.of()));
    }

    @Test
    void restorePreservesCompletedOutputAndInterruptsActiveJobs() {
        Fixture original = new Fixture();
        UUID completedId = UUID.randomUUID();
        original.service.submit(completedId, CPU_DEFINITION, STATION, Optional.empty(), Optional.of("Saved"));
        original.service.start(completedId);
        ManufacturingJob completed = original.service.advance(completedId, 200);
        original.service.claimOutput(completedId);
        completed = original.service.requireJob(completedId);
        UUID activeId = UUID.randomUUID();
        ManufacturingJob active = original.service.submit(activeId, CPU_DEFINITION, STATION,
                Optional.empty(), Optional.of("Interrupted"));

        Fixture restored = new Fixture();
        restored.service.restore(List.of(completed, active));
        ManufacturingJob restoredCompleted = restored.service.requireJob(completedId);
        assertEquals(completed, restoredCompleted);
        assertEquals(completed.output(), restoredCompleted.output());
        assertTrue(restoredCompleted.outputClaimed());
        ManufacturingJob recovered = restored.service.requireJob(activeId);
        assertEquals(ManufacturingJobStatus.FAILED, recovered.status());
        assertEquals(ManufacturingResourceState.RECOVERY_REQUIRED, recovered.resourceState());
        assertTrue(recovered.output().isEmpty());
        assertTrue(recovered.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.code().equals("INTERRUPTED_JOB_RECOVERY_REQUIRED")));
        assertEquals(2, restored.service.size());
    }

    @Test
    void repeatedExecutionIsDeterministicWithInjectedIdentityAndTicks() {
        Fixture first = new Fixture(true);
        Fixture second = new Fixture(true);
        UUID jobId = UUID.randomUUID();
        ManufacturingJob firstJob = first.service.submit(jobId, CPU_DEFINITION, STATION,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000001")), Optional.of("Same"));
        ManufacturingJob secondJob = second.service.submit(jobId, CPU_DEFINITION, STATION,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000001")), Optional.of("Same"));
        assertEquals(firstJob, secondJob);
        first.service.start(jobId);
        second.service.start(jobId);
        firstJob = first.service.advance(jobId, 200);
        secondJob = second.service.advance(jobId, 200);
        assertEquals(firstJob, secondJob);
        assertArrayEquals(ManufacturingJobCodec.encode(firstJob), ManufacturingJobCodec.encode(secondJob));
        assertEquals(first.service.resourceSnapshot(), second.service.resourceSnapshot());
    }

    @Test
    void stageOneInstanceCodecRemainsCompatibleWithManufacturedOutput() {
        Fixture fixture = new Fixture();
        UUID id = UUID.randomUUID();
        fixture.service.submit(id, CPU_DEFINITION, STATION, Optional.empty(), Optional.of("Codec"));
        fixture.service.start(id);
        HardwareComponentInstance output = fixture.service.advance(id, 200).output().orElseThrow();
        HardwareComponentInstance decoded = HardwareComponentInstanceCodec.decode(
                HardwareComponentInstanceCodec.encode(output), HardwareModelRegistry.withBuiltins());
        assertEquals(output, decoded);
        assertEquals(Optional.of("Codec"), decoded.customName());
    }

    @Test
    void interruptedRecoveryCanBeReconciledExactlyOnce() {
        Fixture original = new Fixture();
        UUID id = UUID.randomUUID();
        ManufacturingJob active = original.service.submit(id, CPU_DEFINITION, STATION,
                Optional.empty(), Optional.of("Recovery"));
        ManufacturingResourceLedgerSnapshot snapshot = original.service.resourceSnapshot();
        Fixture restored = new Fixture();
        restored.service.restoreResources(snapshot);
        restored.service.restore(List.of(active));
        long iron = restored.ledger.balance("minecraft:iron_ingot");
        ManufacturingJob reconciled = restored.service.reconcileInterrupted(id);
        assertEquals(ManufacturingResourceState.RELEASED, reconciled.resourceState());
        assertEquals(iron + 4, restored.ledger.balance("minecraft:iron_ingot"));
        assertTrue(reconciled.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.code().equals("INTERRUPTED_JOB_RECONCILED")));
        assertThrows(ManufacturingServiceException.class, () -> restored.service.reconcileInterrupted(id));
    }

    @Test
    void restoreRejectsDuplicateOutputInstances() {
        Fixture fixture = new Fixture();
        UUID id = UUID.randomUUID();
        fixture.service.submit(id, CPU_DEFINITION, STATION, Optional.empty(), Optional.empty());
        fixture.service.start(id);
        ManufacturingJob completed = fixture.service.advance(id, 200);
        ManufacturingJob duplicate = completed.toBuilder().id(UUID.randomUUID()).build();
        assertThrows(ManufacturingServiceException.class,
                () -> fixture.service.restore(List.of(completed, duplicate)));
    }

    @Test
    void insufficientEnergyDoesNotConsumeMaterials() {
        ManufacturingResourceLedger ledger = new ManufacturingResourceLedger();
        ledger.grant("minecraft:iron_ingot", 64);
        ledger.grant("minecraft:redstone", 64);
        ledger.grant("minecraft:gold_ingot", 64);
        ledger.grant(ManufacturingEnergy.of(0, ManufacturingEnergyUnit.RF));
        Fixture fixture = new Fixture(ledger, 1);
        ManufacturingResourceException error = assertThrows(ManufacturingResourceException.class,
                () -> fixture.service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION,
                        Optional.empty(), Optional.empty()));
        assertEquals("INSUFFICIENT_ENERGY", error.code());
        assertEquals(64, ledger.balance("minecraft:iron_ingot"));
    }

    @Test
    void resourceProviderCanSupplyHostSpecificTransactions() {
        ManufacturingResourceLedger stationLedger = new ManufacturingResourceLedger();
        stationLedger.grant(ManufacturingEnergy.of(1_000, ManufacturingEnergyUnit.RF));
        ManufacturingResourceLedger provided = ManufacturingResourceLedger.withDefaults();
        ManufacturingStationRegistry stations = new ManufacturingStationRegistry();
        stations.register(ManufacturingStations.inMemory(STATION,
                Set.of(ManufacturingModels.PRECISION_ASSEMBLY), 1, 1, stationLedger));
        AtomicInteger calls = new AtomicInteger();
        ManufacturingService service = new ManufacturingService(ManufacturingCatalog.withBuiltins(), stations,
                new AtomicLong()::get, UUID::randomUUID, (owner, station) -> {
            calls.incrementAndGet();
            return provided;
        });
        service.submit(UUID.randomUUID(), CPU_DEFINITION, STATION, Optional.empty(), Optional.empty());
        assertEquals(1, calls.get());
        assertEquals(60, provided.balance("minecraft:iron_ingot"));
        assertEquals(0, stationLedger.balance("minecraft:iron_ingot"));
    }

    @Test
    void codecsRejectUnsupportedVersionsEvenWithValidChecksums() {
        Fixture fixture = new Fixture();
        UUID id = UUID.randomUUID();
        fixture.service.submit(id, CPU_DEFINITION, STATION, Optional.empty(), Optional.empty());
        fixture.service.start(id);
        ManufacturingJob job = fixture.service.advance(id, 200);
        byte[] jobRecord = ManufacturingJobCodec.encode(job);
        jobRecord[5] = 2;
        ManufacturingCodecIO.putInt(jobRecord, jobRecord.length - 4, (int) ManufacturingCodecIO.crc(
                jobRecord, 0, jobRecord.length - 4));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingJobCodec.decode(jobRecord, fixture.catalog));
        byte[] resourceRecord = ManufacturingResourceLedgerCodec.encode(fixture.service.resourceSnapshot());
        resourceRecord[5] = 2;
        ManufacturingCodecIO.putInt(resourceRecord, resourceRecord.length - 4, (int) ManufacturingCodecIO.crc(
                resourceRecord, 0, resourceRecord.length - 4));
        assertThrows(IllegalArgumentException.class, () -> ManufacturingResourceLedgerCodec.decode(resourceRecord));
    }

    private static ManufacturingDefinition definition(String id, HardwareModelKey target,
                                                       ManufacturingOutputMetadataPolicy policy) {
        ManufacturingDefinition base = ManufacturingModels.builtins().get(0);
        return new ManufacturingDefinition(new ManufacturingDefinitionKey(id, 1), target, base.resources(),
                base.requiredCapability(), base.technologyLevel(), 10, policy,
                ManufacturingDefinitionOrigin.DATAPACK, ManufacturingDefinitionValidationState.VALID);
    }

    private static final class Fixture {
        private final ManufacturingCatalog catalog;
        private final ManufacturingResourceLedger ledger;
        private final ManufacturingService service;

        private Fixture() {
            this(true);
        }

        private Fixture(boolean deterministicIds) {
            this(ManufacturingCatalog.withBuiltins(), ManufacturingResourceLedger.withDefaults(), 2,
                    Set.of(ManufacturingModels.PRECISION_ASSEMBLY), deterministicIds);
        }

        private Fixture(ManufacturingResourceLedger ledger, int capacity) {
            this(ManufacturingCatalog.withBuiltins(), ledger, capacity,
                    Set.of(ManufacturingModels.PRECISION_ASSEMBLY), true);
        }

        private Fixture(ManufacturingResourceLedger ledger, int capacity, int technology,
                        Set<ManufacturingCapability> capabilities) {
            this(ManufacturingCatalog.withBuiltins(), ledger, capacity, capabilities, true, technology);
        }

        private Fixture(ManufacturingCatalog catalog, ManufacturingResourceLedger ledger, int capacity) {
            this(catalog, ledger, capacity, Set.of(ManufacturingModels.PRECISION_ASSEMBLY), true);
        }

        private Fixture(ManufacturingCatalog catalog, ManufacturingResourceLedger ledger, int capacity,
                        boolean deterministicIds) {
            this(catalog, ledger, capacity, Set.of(ManufacturingModels.PRECISION_ASSEMBLY), deterministicIds);
        }

        private Fixture(ManufacturingCatalog catalog, ManufacturingResourceLedger ledger, int capacity,
                        Set<ManufacturingCapability> capabilities, boolean deterministicIds) {
            this(catalog, ledger, capacity, capabilities, deterministicIds, 1);
        }

        private Fixture(ManufacturingCatalog catalog, ManufacturingResourceLedger ledger, int capacity,
                        Set<ManufacturingCapability> capabilities, boolean deterministicIds, int technology) {
            this.catalog = catalog;
            this.ledger = ledger;
            ManufacturingStationRegistry stations = new ManufacturingStationRegistry();
            stations.register(ManufacturingStations.inMemory(STATION, capabilities, technology, capacity, ledger));
            AtomicLong ticks = new AtomicLong();
            Supplier<UUID> ids = deterministicIds
                    ? new Supplier<>() {
                        private long next;

                        @Override
                        public UUID get() {
                            return new UUID(0, ++next);
                        }
                    }
                    : UUID::randomUUID;
            this.service = new ManufacturingService(catalog, stations, ticks::get, ids);
        }
    }
}
