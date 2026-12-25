package dev.powerup.hardware.peripheral;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareComponentInstanceCodec;
import dev.powerup.hardware.HardwareComponentPortRef;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareManufacturingMetadata;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelCodec;
import dev.powerup.hardware.HardwareModelReferenceStatus;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwareModels;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.desktop.DesktopAssemblyService;
import dev.powerup.hardware.desktop.DesktopAssemblyValidator;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopPlatformCatalog;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopPorts;
import dev.powerup.hardware.desktop.DesktopSlotKey;
import dev.powerup.hardware.desktop.DesktopSlotType;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class PeripheralConnectivityTest {
    @Test
    void typedModelsAndInstancesRoundTripWithoutSharingIdentity() {
        Fixture fixture = new Fixture();
        for (HardwareModel model : PeripheralFixtureModels.builtins()) {
            if (model.performance() instanceof PeripheralPerformance) {
                assertEquals(model, HardwareModelCodec.decode(HardwareModelCodec.encode(model)), model.modelId());
            }
        }
        HardwareComponentInstance first = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "First");
        HardwareComponentInstance second = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Second");
        assertNotEquals(first.id(), second.id());
        assertEquals(first.modelKey(), second.modelKey());
        assertEquals(first.model(), second.model());
        assertNotEquals(first.customName(), second.customName());
        assertEquals(first, HardwareComponentInstanceCodec.decodeBase64(
                HardwareComponentInstanceCodec.encodeBase64(first), fixture.registry));
        assertThrows(IllegalArgumentException.class,
                () -> fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "bad\nname"));
    }

    @Test
    void everyPeripheralCategoryHasATypedSpecification() {
        Set<PeripheralCategory> found = EnumSet.noneOf(PeripheralCategory.class);
        for (HardwareModel model : PeripheralFixtureModels.builtins()) {
            if (model.performance() instanceof PeripheralPerformance performance) {
                found.add(performance.category());
                assertEquals(performance.category().subtype(), model.subtype());
            }
        }
        assertEquals(EnumSet.allOf(PeripheralCategory.class), found);
    }

    @Test
    void usbKeyboardConnectsAndPersists() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Keyboard");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        PeripheralEndpoint endpoint = PeripheralPorts.endpoints(keyboard).getFirst();
        PeripheralConnectionEvaluation evaluation = fixture.evaluate(state, keyboard, endpoint, host,
                PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.COMPATIBLE, evaluation.status(), evaluation.diagnostics().toString());
        state = fixture.service.connect(state, fixture.desktop, "keyboard-link", endpoint, host.endpoint(),
                PeripheralConnectionKind.WIRED, fixture.capabilities, OptionalDouble.empty());
        assertEquals(PeripheralConnectionStatus.CONNECTED, fixture.service.status(state, fixture.desktop, keyboard.id()));
        String encoded = PeripheralConnectionCodec.encodeBase64(state);
        assertEquals(state, PeripheralConnectionCodec.decodeBase64(encoded, fixture.registry));
    }

    @Test
    void connectorMismatchIsRejectedAtomically() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance monitor = fixture.instance(PeripheralFixtureModels.displayPortMonitor().modelId(), "DP");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), monitor);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.HDMI);
        PeripheralEndpoint endpoint = PeripheralPorts.endpoints(monitor).getFirst();
        PeripheralConnectionEvaluation evaluation = fixture.evaluate(state, monitor, endpoint, host,
                PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INCOMPATIBLE, evaluation.status());
        assertTrue(codes(evaluation).contains("CONNECTOR_MISMATCH"));
        assertThrows(PeripheralException.class, () -> fixture.service.connect(state, fixture.desktop, "bad-dp", endpoint,
                host.endpoint(), PeripheralConnectionKind.WIRED, fixture.capabilities, OptionalDouble.empty()));
        assertTrue(state.connections().isEmpty());
    }

    @Test
    void protocolMismatchIsNotHiddenByConnectorFit() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(
                PeripheralFixtureModels.protocolMismatchKeyboard().modelId(), "Wrong protocol");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        PeripheralConnectionEvaluation evaluation = fixture.evaluate(state, keyboard,
                PeripheralPorts.endpoints(keyboard).getFirst(), host, PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INCOMPATIBLE, evaluation.status());
        assertTrue(codes(evaluation).contains("PROTOCOL_MISMATCH"));
        assertFalse(codes(evaluation).contains("CONNECTOR_MISMATCH"));
    }

    @Test
    void usbGenerationNegotiatesReducedMode() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance mouse = fixture.instance(PeripheralFixtureModels.olderUsbMouse().modelId(), "Old USB");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), mouse);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_C);
        PeripheralConnectionEvaluation evaluation = fixture.evaluate(state, mouse,
                PeripheralPorts.endpoints(mouse).getFirst(), host, PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.COMPATIBLE_WITH_LIMITATIONS, evaluation.status(),
                evaluation.diagnostics().toString());
        assertTrue(evaluation.negotiatedProtocol().orElseThrow().reduced());
        assertEquals(5_000, evaluation.negotiatedBandwidthMegabitsPerSecond().getAsDouble());
    }

    @Test
    void displayResolutionAndRefreshRateAreChecked() {
        Fixture fixture = new Fixture();
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.HDMI);
        HardwareComponentInstance normal = fixture.instance(PeripheralFixtureModels.monitor().modelId(), "Monitor");
        PeripheralConnectionState normalState = fixture.service.register(PeripheralConnectionState.empty(), normal);
        assertEquals(PeripheralConnectionStatus.COMPATIBLE, fixture.evaluate(normalState, normal,
                PeripheralPorts.endpoints(normal).getFirst(), host, PeripheralConnectionKind.WIRED).status());
        for (String modelId : List.of(PeripheralFixtureModels.highRefreshMonitor().modelId(),
                PeripheralFixtureModels.fourKMonitor().modelId())) {
            HardwareComponentInstance display = fixture.instance(modelId, modelId);
            PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), display);
            PeripheralConnectionEvaluation evaluation = fixture.evaluate(state, display,
                    PeripheralPorts.endpoints(display).getFirst(), host, PeripheralConnectionKind.WIRED);
            assertEquals(PeripheralConnectionStatus.INCOMPATIBLE, evaluation.status(), modelId);
            assertTrue(codes(evaluation).contains("DISPLAY_REFRESH_UNSUPPORTED")
                    || codes(evaluation).contains("DISPLAY_MODE_UNSUPPORTED"));
        }
    }

    @Test
    void audioCapabilitiesAndWebcamCaptureModesAreChecked() {
        Fixture fixture = new Fixture();
        HostPort audioHost = fixture.host(HardwareInterfaceSpec.ConnectorType.AUDIO_JACK);
        HardwareComponentInstance headset = fixture.instance(PeripheralFixtureModels.headset().modelId(), "Headset");
        PeripheralConnectionState audioState = fixture.service.register(PeripheralConnectionState.empty(), headset);
        assertEquals(PeripheralConnectionStatus.COMPATIBLE, fixture.evaluate(audioState, headset,
                PeripheralPorts.endpoints(headset).getFirst(), audioHost, PeripheralConnectionKind.WIRED).status());
        HardwareComponentInstance microphone = fixture.instance(PeripheralFixtureModels.highRateMicrophone().modelId(), "96k");
        PeripheralConnectionState microphoneState = fixture.service.register(PeripheralConnectionState.empty(), microphone);
        PeripheralConnectionEvaluation audio = fixture.evaluate(microphoneState, microphone,
                PeripheralPorts.endpoints(microphone).getFirst(), audioHost, PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INCOMPATIBLE, audio.status());
        assertTrue(codes(audio).contains("AUDIO_SAMPLE_RATE_UNSUPPORTED"));

        HostPort usbHost = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_C);
        HardwareComponentInstance webcam = fixture.instance(PeripheralFixtureModels.webcam().modelId(), "Webcam");
        PeripheralConnectionState webcamState = fixture.service.register(PeripheralConnectionState.empty(), webcam);
        assertEquals(PeripheralConnectionStatus.COMPATIBLE, fixture.evaluate(webcamState, webcam,
                PeripheralPorts.endpoints(webcam).getFirst(), usbHost, PeripheralConnectionKind.WIRED).status());
    }

    @Test
    void wirelessAndWiredModesAreNotInterchangeable() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance wireless = fixture.instance(PeripheralFixtureModels.wirelessAdapter().modelId(), "Wireless");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), wireless);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.WIRELESS);
        PeripheralEndpoint endpoint = PeripheralPorts.endpoints(wireless).getFirst();
        assertEquals(PeripheralConnectionStatus.COMPATIBLE, fixture.evaluate(state, wireless, endpoint, host,
                PeripheralConnectionKind.WIRELESS).status());
        PeripheralConnectionEvaluation wrong = fixture.evaluate(state, wireless, endpoint, host,
                PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INCOMPATIBLE, wrong.status());
        assertTrue(codes(wrong).contains("CONNECTION_KIND_MISMATCH"));
        assertThrows(PeripheralException.class, () -> fixture.service.connect(state, fixture.desktop, "wrong-kind", endpoint,
                host.endpoint(), PeripheralConnectionKind.WIRED, fixture.capabilities, OptionalDouble.empty()));
    }

    @Test
    void unidirectionalAudioRolesMustBeComplementary() {
        Fixture fixture = new Fixture(PeripheralFixtureModels.DIRECTIONAL_PLATFORM_KEY,
                PeripheralFixtureModels.DIRECTIONAL_HOST_MOTHERBOARD_ID);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.AUDIO_JACK);
        HardwareComponentInstance headphones = fixture.instance(PeripheralFixtureModels.headphones().modelId(), "Headphones");
        PeripheralConnectionState outputState = fixture.service.register(PeripheralConnectionState.empty(), headphones);
        PeripheralConnectionEvaluation wrong = fixture.evaluate(outputState, headphones,
                PeripheralPorts.endpoints(headphones).getFirst(), host, PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INCOMPATIBLE, wrong.status());
        assertTrue(codes(wrong).contains("DIRECTION_MISMATCH"));
        HardwareComponentInstance microphone = fixture.instance(PeripheralFixtureModels.microphone().modelId(), "Microphone");
        PeripheralConnectionState inputState = fixture.service.register(PeripheralConnectionState.empty(), microphone);
        assertEquals(PeripheralConnectionStatus.COMPATIBLE, fixture.evaluate(inputState, microphone,
                PeripheralPorts.endpoints(microphone).getFirst(), host, PeripheralConnectionKind.WIRED).status());
    }

    @Test
    void unknownMetadataRemainsInsufficientInformation() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.unknownProtocolKeyboard().modelId(),
                "Unknown");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        PeripheralConnectionEvaluation evaluation = fixture.evaluate(state, keyboard,
                PeripheralPorts.endpoints(keyboard).getFirst(), host, PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INSUFFICIENT_INFORMATION, evaluation.status(), evaluation.diagnostics().toString());
        assertTrue(codes(evaluation).contains("PROTOCOL_METADATA_UNKNOWN"));
        assertTrue(codes(evaluation).contains("BANDWIDTH_UNKNOWN"));
    }

    @Test
    void unregisteredEndpointsAndUnknownWebcamMetadataCannotBeAssumedCompatible() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Unregistered");
        HostPort usbA = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        assertThrows(PeripheralException.class, () -> fixture.service.connect(PeripheralConnectionState.empty(), fixture.desktop,
                "unregistered", PeripheralPorts.endpoints(keyboard).getFirst(), usbA.endpoint(), PeripheralConnectionKind.WIRED,
                fixture.capabilities, OptionalDouble.empty()));

        HardwareComponentInstance webcam = fixture.instance(PeripheralFixtureModels.webcam().modelId(), "Webcam");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), webcam);
        HostPort usbC = fixture.service.hostPorts(fixture.desktop).stream()
                .filter(port -> port.profile().specification().connectorType() == HardwareInterfaceSpec.ConnectorType.USB_C)
                .findFirst().orElseThrow();
        PeripheralConnectionEvaluation evaluation = fixture.service.evaluate(state, fixture.desktop,
                PeripheralPorts.endpoints(webcam).getFirst(), usbC.endpoint(), PeripheralConnectionKind.WIRED, Map.of(),
                OptionalDouble.empty());
        assertEquals(PeripheralConnectionStatus.INSUFFICIENT_INFORMATION, evaluation.status());
        assertTrue(codes(evaluation).contains("CAPTURE_CAPABILITY_UNKNOWN"));
    }

    @Test
    void missingHostCapabilityAndInsufficientPowerAreDistinct() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Keyboard");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        HostEndpoint missing = new HostEndpoint(fixture.desktop.id(), fixture.motherboard.id(), "missing-port");
        PeripheralConnectionEvaluation missingResult = fixture.service.evaluate(state, fixture.desktop,
                PeripheralPorts.endpoints(keyboard).getFirst(), missing, PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.HOST_CAPABILITY_UNAVAILABLE, missingResult.status());

        HardwareComponentInstance monitor = fixture.instance(PeripheralFixtureModels.powerHungryMonitor().modelId(), "Power");
        PeripheralConnectionState monitorState = fixture.service.register(PeripheralConnectionState.empty(), monitor);
        HostPort display = fixture.host(HardwareInterfaceSpec.ConnectorType.HDMI);
        PeripheralConnectionEvaluation power = fixture.service.evaluate(monitorState, fixture.desktop,
                PeripheralPorts.endpoints(monitor).getFirst(), display.endpoint(), PeripheralConnectionKind.WIRED,
                fixture.capabilities, OptionalDouble.of(5));
        assertEquals(PeripheralConnectionStatus.POWER_UNAVAILABLE, power.status());
        assertTrue(codes(power).contains("INSUFFICIENT_POWER_CAPACITY"));
        assertThrows(PeripheralException.class, () -> fixture.service.connect(monitorState, fixture.desktop, "too-much-power",
                PeripheralPorts.endpoints(monitor).getFirst(), display.endpoint(), PeripheralConnectionKind.WIRED,
                fixture.capabilities, OptionalDouble.of(5)));
    }

    @Test
    void duplicateEndpointsAndFailedReplacementAreAtomic() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance first = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "First");
        HardwareComponentInstance second = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Second");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), first);
        state = fixture.service.register(state, second);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        state = fixture.service.connect(state, fixture.desktop, "first-link", PeripheralPorts.endpoints(first).getFirst(),
                host.endpoint(), PeripheralConnectionKind.WIRED, fixture.capabilities, OptionalDouble.empty());
        PeripheralConnectionState connected = state;
        assertThrows(PeripheralException.class, () -> fixture.service.connect(connected, fixture.desktop, "second-link",
                PeripheralPorts.endpoints(second).getFirst(), host.endpoint(), PeripheralConnectionKind.WIRED,
                fixture.capabilities, OptionalDouble.empty()));
        assertEquals(1, connected.connections().size());
        HardwareComponentInstance mouse = fixture.instance(PeripheralFixtureModels.mouse().modelId(), "Mouse");
        PeripheralConnectionState withMouse = fixture.service.register(state, mouse);
        assertThrows(PeripheralException.class, () -> fixture.service.replace(withMouse, fixture.desktop, "first-link",
                PeripheralPorts.endpoints(mouse).getFirst(), host.endpoint(), PeripheralConnectionKind.WIRED,
                fixture.capabilities, OptionalDouble.empty()));
        assertEquals(state.connections(), withMouse.connections());
        assertTrue(withMouse.peripheral(mouse.id()).isPresent());
    }

    @Test
    void persistenceRejectsCorruptionVersionsAndTrailingData() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Keyboard");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        state = fixture.service.connect(state, fixture.desktop, "persisted", PeripheralPorts.endpoints(keyboard).getFirst(),
                host.endpoint(), PeripheralConnectionKind.WIRED, fixture.capabilities, OptionalDouble.empty());
        byte[] encoded = PeripheralConnectionCodec.encode(state);
        byte[] corrupt = encoded.clone();
        corrupt[10] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> PeripheralConnectionCodec.decode(corrupt, fixture.registry));
        byte[] wrongVersion = encoded.clone();
        wrongVersion[4] = 0;
        wrongVersion[5] = 2;
        byte[] invalidVersion = withCrc(wrongVersion);
        assertThrows(IllegalArgumentException.class, () -> PeripheralConnectionCodec.decode(invalidVersion, fixture.registry));
        byte[] trailing = Arrays.copyOf(encoded, encoded.length + 1);
        trailing[trailing.length - 1] = 7;
        byte[] trailingWithCrc = withCrc(trailing);
        assertThrows(IllegalArgumentException.class, () -> PeripheralConnectionCodec.decode(trailingWithCrc, fixture.registry));
        assertThrows(IllegalArgumentException.class, () -> PeripheralConnectionCodec.decode(new byte[65_537], fixture.registry));
    }

    @Test
    void unresolvedReferencesRemainDiagnosableAfterReload() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Keyboard");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        byte[] encoded = PeripheralConnectionCodec.encode(state);
        PeripheralConnectionState restored = PeripheralConnectionCodec.decode(encoded, new HardwareModelRegistry());
        assertEquals(1, restored.peripherals().size());
        assertEquals(HardwareModelReferenceStatus.UNKNOWN_MODEL, restored.peripherals().getFirst().referenceStatus());
        PeripheralConnectionEvaluation evaluation = new PeripheralConnectionService(new HardwareModelRegistry()).evaluate(restored,
                fixture.desktop, PeripheralPorts.endpoints(keyboard).getFirst(),
                fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A).endpoint(), PeripheralConnectionKind.WIRED);
        assertEquals(PeripheralConnectionStatus.INSUFFICIENT_INFORMATION, evaluation.status());
    }

    @Test
    void ownershipAndIndependentStoresAreEnforced() {
        Fixture fixture = new Fixture();
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Keyboard");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        UUID other = UUID.nameUUIDFromBytes("other".getBytes(StandardCharsets.UTF_8));
        assertThrows(PeripheralException.class, () -> fixture.service.requireOwner(state, fixture.desktop, other));
        PeripheralConnectionStore first = new PeripheralConnectionStore();
        PeripheralConnectionStore second = new PeripheralConnectionStore();
        first.save(state);
        assertEquals(state, first.state());
        assertTrue(second.state().peripherals().isEmpty());
    }

    @Test
    void hostPortsComeOnlyFromInstalledHardwareAndResultsAreDeterministic() {
        Fixture fixture = new Fixture();
        DesktopComputer empty = fixture.desktopService.create(UUID.randomUUID(), PeripheralFixtureModels.PLATFORM_KEY,
                Optional.of(fixture.owner));
        assertTrue(fixture.service.hostPorts(empty).isEmpty());
        assertFalse(fixture.service.hostPorts(fixture.desktop).isEmpty());
        HardwareComponentInstance keyboard = fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Keyboard");
        PeripheralConnectionState state = fixture.service.register(PeripheralConnectionState.empty(), keyboard);
        HostPort host = fixture.host(HardwareInterfaceSpec.ConnectorType.USB_A);
        PeripheralConnectionEvaluation first = fixture.evaluate(state, keyboard, PeripheralPorts.endpoints(keyboard).getFirst(),
                host, PeripheralConnectionKind.WIRED);
        PeripheralConnectionEvaluation second = fixture.evaluate(state, keyboard, PeripheralPorts.endpoints(keyboard).getFirst(),
                host, PeripheralConnectionKind.WIRED);
        assertEquals(first, second);
        List<HardwareComponentInstance> tooMany = new ArrayList<>();
        for (int index = 0; index < PeripheralConnectionState.MAX_PERIPHERALS + 1; index++) {
            tooMany.add(fixture.instance(PeripheralFixtureModels.keyboard().modelId(), "Bound " + index));
        }
        assertThrows(IllegalArgumentException.class, () -> new PeripheralConnectionState(tooMany, List.of()));
    }

    private static Set<String> codes(PeripheralConnectionEvaluation evaluation) {
        return evaluation.diagnostics().stream().map(value -> value.code()).collect(java.util.stream.Collectors.toSet());
    }

    private static byte[] withCrc(byte[] recordWithFooter) {
        byte[] payload = Arrays.copyOf(recordWithFooter, recordWithFooter.length - 4);
        CRC32 crc = new CRC32();
        crc.update(payload);
        byte[] result = Arrays.copyOf(payload, payload.length + 4);
        long value = crc.getValue();
        for (int index = 0; index < 4; index++) {
            result[payload.length + index] = (byte) (value >>> (24 - index * 8));
        }
        return result;
    }

    private static final class Fixture {
        private final HardwareModelRegistry registry = HardwareModelRegistry.withBuiltins();
        private final UUID owner = UUID.nameUUIDFromBytes("peripheral-owner".getBytes(StandardCharsets.UTF_8));
        private final DesktopAssemblyService desktopService;
        private final PeripheralConnectionService service;
        private final DesktopComputer desktop;
        private final HardwareComponentInstance motherboard;
        private final Map<UUID, HostCapabilities> capabilities;

        private Fixture() {
            this(PeripheralFixtureModels.PLATFORM_KEY, PeripheralFixtureModels.HOST_MOTHERBOARD_ID);
        }

        private Fixture(DesktopPlatformKey platformKey, String motherboardId) {
            DesktopFixtureModels.registerBuiltins(registry);
            PeripheralFixtureModels.registerBuiltins(registry);
            DesktopPlatformCatalog platforms = new DesktopPlatformCatalog();
            platforms.registerBuiltIn(platformKey.equals(PeripheralFixtureModels.PLATFORM_KEY)
                    ? PeripheralFixtureModels.platform() : PeripheralFixtureModels.directionalPlatform());
            desktopService = new DesktopAssemblyService(new DesktopAssemblyValidator(registry, platforms));
            service = new PeripheralConnectionService(registry);
            DesktopComputer computer = desktopService.create(UUID.nameUUIDFromBytes("peripheral-desktop".getBytes(
                    StandardCharsets.UTF_8)), platformKey, Optional.of(owner));
            motherboard = instance(motherboardId, "Host motherboard");
            HardwareComponentInstance caseModel = instance(DesktopFixtureModels.CASE_ID, "Case");
            HardwareComponentInstance cpu = instance(HardwareModels.cpu().modelId(), "CPU");
            HardwareComponentInstance ram = instance(HardwareModels.ram().modelId(), "RAM");
            HardwareComponentInstance psu = instance(DesktopFixtureModels.PSU_ID, "PSU");
            HardwareComponentInstance nvme = instance(DesktopFixtureModels.NVME_ID, "NVMe");
            HardwareComponentInstance cooler = instance(DesktopFixtureModels.COOLER_ID, "Cooler");
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CASE), 0, caseModel);
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MOTHERBOARD), 0, motherboard);
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.CPU), 0, cpu);
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.MEMORY), 0, ram);
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.PSU), 0, psu);
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.STORAGE), 0, nvme);
            computer = desktopService.install(computer, DesktopSlotKey.singleton(DesktopSlotType.COOLING), 0, cooler);
            String motherboardNvme = DesktopPorts.dataPorts(motherboard.model().orElseThrow()).stream()
                    .filter(port -> port.specification().protocol() == HardwareInterfaceSpec.Protocol.NVME_1_4)
                    .findFirst().orElseThrow().id();
            computer = desktopService.connectData(computer, "nvme-link",
                    new HardwareComponentPortRef(nvme.id(), "data-0"),
                    new HardwareComponentPortRef(motherboard.id(), motherboardNvme));
            desktop = desktopService.connectPower(computer, "psu-link",
                    new HardwareComponentPortRef(psu.id(), "power-0"),
                    new HardwareComponentPortRef(motherboard.id(), "power-0"));
            capabilities = Map.of(motherboard.id(), PeripheralFixtureModels.hostCapabilities());
        }

        private HardwareComponentInstance instance(String modelId, String name) {
            HardwareModel model = registry.findLatestActive(modelId).orElseThrow();
            return HardwareComponentInstance.create(model, name, owner,
                    new HardwareManufacturingMetadata(model.manufacturer(), "peripheral-test", Optional.of(owner)));
        }

        private HostPort host(HardwareInterfaceSpec.ConnectorType connector) {
            return service.hostPorts(desktop, capabilities).stream()
                    .filter(port -> port.profile().specification().connectorType() == connector).findFirst().orElseThrow();
        }

        private PeripheralConnectionEvaluation evaluate(PeripheralConnectionState state, HardwareComponentInstance peripheral,
                                                         PeripheralEndpoint endpoint, HostPort host,
                                                         PeripheralConnectionKind kind) {
            return service.evaluate(state, desktop, endpoint, host.endpoint(), kind, capabilities, OptionalDouble.empty());
        }
    }
}
