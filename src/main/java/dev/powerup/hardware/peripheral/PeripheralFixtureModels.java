package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareCategory;
import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwareModelKey;
import dev.powerup.hardware.HardwareModelOrigin;
import dev.powerup.hardware.HardwareModelProvenance;
import dev.powerup.hardware.HardwareModelRegistry;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwarePlatformContext;
import dev.powerup.hardware.HardwareTechnology;
import dev.powerup.hardware.desktop.DesktopFixtureModels;
import dev.powerup.hardware.desktop.DesktopPlatformDefinition;
import dev.powerup.hardware.desktop.DesktopPlatformKey;
import dev.powerup.hardware.desktop.DesktopPlatformOrigin;
import dev.powerup.hardware.desktop.DesktopPlatforms;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

public final class PeripheralFixtureModels {
    public static final String HOST_MOTHERBOARD_ID = "PU-PERIPHERAL-HOST-MB";
    public static final String DIRECTIONAL_HOST_MOTHERBOARD_ID = "PU-PERIPHERAL-DIRECTION-MB";
    public static final DesktopPlatformKey PLATFORM_KEY = new DesktopPlatformKey("PU-PERIPHERAL-ATX-01", 1);
    public static final DesktopPlatformKey DIRECTIONAL_PLATFORM_KEY = new DesktopPlatformKey("PU-PERIPHERAL-DIRECTION-ATX", 1);

    private PeripheralFixtureModels() {
    }

    public static List<HardwareModel> builtins() {
        List<HardwareModel> models = new ArrayList<>();
        models.add(hostMotherboard());
        models.add(directionalHostMotherboard());
        models.add(monitor());
        models.add(highRefreshMonitor());
        models.add(fourKMonitor());
        models.add(displayPortMonitor());
        models.add(powerHungryMonitor());
        models.add(keyboard());
        models.add(protocolMismatchKeyboard());
        models.add(mouse());
        models.add(olderUsbMouse());
        models.add(headset());
        models.add(headphones());
        models.add(microphone());
        models.add(highRateMicrophone());
        models.add(speakers());
        models.add(webcam());
        models.add(printer());
        models.add(externalStorage());
        models.add(gameController());
        models.add(usbHub());
        models.add(networkAdapter());
        models.add(wirelessAdapter());
        models.add(unknownProtocolKeyboard());
        models.add(otherPeripheral());
        return List.copyOf(models);
    }

    public static void registerBuiltins(HardwareModelRegistry registry) {
        for (HardwareModel model : builtins()) {
            Optional<HardwareModel> existing = registry.find(model.key());
            if (existing.isPresent()) {
                if (!existing.orElseThrow().equals(model)) {
                    throw new PeripheralException("FIXTURE_MODEL_CONFLICT", "Peripheral fixture model conflict");
                }
            } else {
                registry.registerBuiltIn(model);
            }
        }
    }

    public static DesktopPlatformDefinition platform() {
        DesktopPlatformDefinition base = DesktopPlatforms.atx();
        HardwarePlatformContext context = new HardwarePlatformContext(PLATFORM_KEY.platformId(), base.context().architecture(),
                base.context().firmwareVersion(), base.context().capabilities(), base.context().memoryTechnologies(),
                base.context().bootProtocols(), base.context().secureBootRequired(), base.context().secureBootSupported());
        return new DesktopPlatformDefinition(PLATFORM_KEY, "Illustrative Peripheral ATX Desktop", "Power Up! Peripheral Fixtures",
                base.slots(), context, DesktopPlatformOrigin.BUILT_IN, false, Optional.of(new HardwareModelKey(HOST_MOTHERBOARD_ID, 1)),
                base.caseModel());
    }

    public static DesktopPlatformDefinition directionalPlatform() {
        DesktopPlatformDefinition base = platform();
        HardwarePlatformContext context = new HardwarePlatformContext(DIRECTIONAL_PLATFORM_KEY.platformId(),
                base.context().architecture(), base.context().firmwareVersion(), base.context().capabilities(),
                base.context().memoryTechnologies(), base.context().bootProtocols(), base.context().secureBootRequired(),
                base.context().secureBootSupported());
        return new DesktopPlatformDefinition(DIRECTIONAL_PLATFORM_KEY, base.name(), base.manufacturer(), base.slots(), context,
                DesktopPlatformOrigin.BUILT_IN, false, Optional.of(new HardwareModelKey(DIRECTIONAL_HOST_MOTHERBOARD_ID, 1)),
                base.caseModel());
    }

    public static HostCapabilities hostCapabilities() {
        return new HostCapabilities(
                Optional.of(Set.of(new DisplayMode(1920, 1080, OptionalDouble.of(60)),
                        new DisplayMode(1280, 720, OptionalDouble.of(60)))),
                Optional.of(Set.of(new DisplayMode(1920, 1080, OptionalDouble.of(30)),
                        new DisplayMode(1280, 720, OptionalDouble.of(30)))),
                Optional.of(Set.of(WebcamFormat.NV12, WebcamFormat.MJPEG, WebcamFormat.YUV2)),
                Optional.of(Set.of(44_100, 48_000)), Optional.of(Set.of(AudioFormat.PCM)));
    }

    public static HardwareModel hostMotherboard() {
        HardwareModel base = DesktopFixtureModels.motherboard();
        List<HardwareInterfaceSpec> interfaces = new ArrayList<>(base.interfaces());
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                HardwareInterfaceSpec.Protocol.USB4, 1, 40_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.POWER)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI,
                HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 48_000, HardwareInterfaceSpec.Direction.OUTPUT,
                Set.of(HardwareInterfaceSpec.Capability.VIDEO, HardwareInterfaceSpec.Capability.AUDIO)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.AUDIO, HardwareInterfaceSpec.ConnectorType.AUDIO_JACK,
                HardwareInterfaceSpec.Protocol.ANALOG_AUDIO, 1, 1.5, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.AUDIO)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.ETHERNET, HardwareInterfaceSpec.ConnectorType.RJ45,
                HardwareInterfaceSpec.Protocol.GIGABIT_ETHERNET, 1, 1_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.NETWORK)));
        interfaces.add(interfaceSpec(HardwareInterfaceSpec.Type.WIRELESS, HardwareInterfaceSpec.ConnectorType.WIRELESS,
                HardwareInterfaceSpec.Protocol.BLUETOOTH, 1, 2, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                Set.of(HardwareInterfaceSpec.Capability.NETWORK)));
        return new HardwareModel(new HardwareModelKey(HOST_MOTHERBOARD_ID, 1), base.category(), base.subtype(), base.modelName(),
                base.manufacturer(), base.physical(), base.electrical(), interfaces, base.performance(), base.compatibilityRequirements(),
                base.requiredTechnologies(), new HardwareModelProvenance("peripheral:fixtures", "TheAGX",
                        "docs/peripheral-connectivity.md"), HardwareModelOrigin.BUILT_IN, false);
    }

    public static HardwareModel directionalHostMotherboard() {
        HardwareModel base = hostMotherboard();
        List<HardwareInterfaceSpec> interfaces = base.interfaces().stream().map(value -> {
            if (value.type() != HardwareInterfaceSpec.Type.AUDIO) {
                return value;
            }
            return new HardwareInterfaceSpec(value.type(), value.connectorType(), value.protocol(), value.version(),
                    value.bandwidthMegabitsPerSecond(), HardwareInterfaceSpec.Direction.OUTPUT, value.capabilities());
        }).toList();
        return new HardwareModel(new HardwareModelKey(DIRECTIONAL_HOST_MOTHERBOARD_ID, 1), base.category(), base.subtype(),
                base.modelName(), base.manufacturer(), base.physical(), base.electrical(), interfaces, base.performance(),
                base.compatibilityRequirements(), base.requiredTechnologies(), base.provenance(), base.origin(), false);
    }

    public static HardwareModel monitor() {
        DisplayMode nativeMode = new DisplayMode(1920, 1080, OptionalDouble.of(60));
        return peripheral("PU-PERIPHERAL-MONITOR-1080", PeripheralCategory.DISPLAY,
                new DisplaySpecification(Optional.of(nativeMode), Set.of(nativeMode,
                        new DisplayMode(1280, 720, OptionalDouble.of(60))), DisplayTechnology.IPS,
                        Set.of(HardwareInterfaceSpec.Protocol.HDMI_2_1), Optional.of(true)),
                interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI,
                        HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 48_000, HardwareInterfaceSpec.Direction.INPUT,
                        Set.of(HardwareInterfaceSpec.Capability.VIDEO, HardwareInterfaceSpec.Capability.AUDIO)), 20);
    }

    public static HardwareModel highRefreshMonitor() {
        DisplayMode nativeMode = new DisplayMode(1920, 1080, OptionalDouble.of(144));
        return peripheral("PU-PERIPHERAL-MONITOR-144HZ", PeripheralCategory.DISPLAY,
                new DisplaySpecification(Optional.of(nativeMode), Set.of(nativeMode), DisplayTechnology.IPS,
                        Set.of(HardwareInterfaceSpec.Protocol.HDMI_2_1), Optional.of(false)),
                interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI,
                        HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 48_000, HardwareInterfaceSpec.Direction.INPUT,
                        Set.of(HardwareInterfaceSpec.Capability.VIDEO)), 20);
    }

    public static HardwareModel fourKMonitor() {
        DisplayMode nativeMode = new DisplayMode(3840, 2160, OptionalDouble.of(60));
        return peripheral("PU-PERIPHERAL-MONITOR-4K", PeripheralCategory.DISPLAY,
                new DisplaySpecification(Optional.of(nativeMode), Set.of(nativeMode), DisplayTechnology.IPS,
                        Set.of(HardwareInterfaceSpec.Protocol.HDMI_2_1), Optional.of(false)),
                interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.HDMI,
                        HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 48_000, HardwareInterfaceSpec.Direction.INPUT,
                        Set.of(HardwareInterfaceSpec.Capability.VIDEO)), 20);
    }

    public static HardwareModel displayPortMonitor() {
        DisplayMode nativeMode = new DisplayMode(1920, 1080, OptionalDouble.of(60));
        return peripheral("PU-PERIPHERAL-MONITOR-DP", PeripheralCategory.DISPLAY,
                new DisplaySpecification(Optional.of(nativeMode), Set.of(nativeMode), DisplayTechnology.IPS,
                        Set.of(HardwareInterfaceSpec.Protocol.DISPLAY_PORT_1_4), Optional.of(false)),
                interfaceSpec(HardwareInterfaceSpec.Type.DISPLAY, HardwareInterfaceSpec.ConnectorType.DISPLAY_PORT,
                        HardwareInterfaceSpec.Protocol.DISPLAY_PORT_1_4, 1, 32_000, HardwareInterfaceSpec.Direction.INPUT,
                        Set.of(HardwareInterfaceSpec.Capability.VIDEO)), 20);
    }

    public static HardwareModel powerHungryMonitor() {
        HardwareModel source = monitor();
        return copy(source, "PU-PERIPHERAL-MONITOR-POWER", 200);
    }

    public static HardwareModel keyboard() {
        return peripheral("PU-PERIPHERAL-KEYBOARD-USB", PeripheralCategory.KEYBOARD,
                new KeyboardSpecification(KeyboardLayout.US_ANSI, Set.of(KeyboardCapability.TYPING, KeyboardCapability.MEDIA_KEYS),
                        OptionalDouble.of(1_000)),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 2);
    }

    public static HardwareModel protocolMismatchKeyboard() {
        return peripheral("PU-PERIPHERAL-KEYBOARD-PROTOCOL-MISMATCH", PeripheralCategory.KEYBOARD,
                new KeyboardSpecification(KeyboardLayout.US_ANSI, Set.of(KeyboardCapability.TYPING),
                        OptionalDouble.of(1_000)),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.HDMI_2_1, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 2);
    }

    public static HardwareModel mouse() {
        return peripheral("PU-PERIPHERAL-MOUSE-USB", PeripheralCategory.MOUSE,
                new MouseSpecification(MouseSensorClass.OPTICAL, OptionalDouble.of(800), OptionalDouble.of(16_000), 6,
                        OptionalDouble.of(1_000)),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                        HardwareInterfaceSpec.Protocol.USB4, 1, 40_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 2);
    }

    public static HardwareModel olderUsbMouse() {
        return peripheral("PU-PERIPHERAL-MOUSE-USB-OLD", PeripheralCategory.MOUSE,
                new MouseSpecification(MouseSensorClass.OPTICAL, OptionalDouble.of(800), OptionalDouble.of(8_000), 3,
                        OptionalDouble.of(500)),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 2);
    }

    public static HardwareModel headset() {
        return audio("PU-PERIPHERAL-HEADSET", PeripheralCategory.HEADSET, AudioDirection.BIDIRECTIONAL);
    }

    public static HardwareModel headphones() {
        return audio("PU-PERIPHERAL-HEADPHONES", PeripheralCategory.HEADPHONES, AudioDirection.OUTPUT);
    }

    public static HardwareModel microphone() {
        return audio("PU-PERIPHERAL-MICROPHONE", PeripheralCategory.MICROPHONE, AudioDirection.INPUT);
    }

    public static HardwareModel highRateMicrophone() {
        return peripheral("PU-PERIPHERAL-MICROPHONE-96K", PeripheralCategory.MICROPHONE,
                new AudioSpecification(PeripheralCategory.MICROPHONE, AudioDirection.INPUT, 2, Set.of(96_000),
                        Set.of(AudioFormat.PCM), Optional.of(true)),
                interfaceSpec(HardwareInterfaceSpec.Type.AUDIO, HardwareInterfaceSpec.ConnectorType.AUDIO_JACK,
                        HardwareInterfaceSpec.Protocol.ANALOG_AUDIO, 1, 1.5, HardwareInterfaceSpec.Direction.INPUT,
                        Set.of(HardwareInterfaceSpec.Capability.AUDIO)), 3);
    }

    public static HardwareModel speakers() {
        return audio("PU-PERIPHERAL-SPEAKERS", PeripheralCategory.SPEAKERS, AudioDirection.OUTPUT);
    }

    public static HardwareModel webcam() {
        DisplayMode nativeMode = new DisplayMode(1920, 1080, OptionalDouble.of(30));
        return peripheral("PU-PERIPHERAL-WEBCAM", PeripheralCategory.WEBCAM,
                new WebcamSpecification(Optional.of(nativeMode), Set.of(30), Set.of(WebcamFormat.NV12, WebcamFormat.MJPEG),
                        Optional.of(true)),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                        HardwareInterfaceSpec.Protocol.USB4, 1, 40_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 3);
    }

    public static HardwareModel printer() {
        return peripheral("PU-PERIPHERAL-PRINTER", PeripheralCategory.PRINTER,
                new PrinterSpecification(Set.of(PrintMode.DOCUMENT, PrintMode.PHOTO), OptionalInt.of(1_200),
                        OptionalInt.of(1_200), Optional.of(true)),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 15);
    }

    public static HardwareModel externalStorage() {
        return generic("PU-PERIPHERAL-EXTERNAL-STORAGE", PeripheralCategory.EXTERNAL_STORAGE,
                Set.of(PeripheralCapability.STORAGE), OptionalLong.of(1_000_000_000_000L), OptionalInt.empty(), Set.of(),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_C,
                        HardwareInterfaceSpec.Protocol.USB4, 1, 40_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.STORAGE)), 5);
    }

    public static HardwareModel gameController() {
        return generic("PU-PERIPHERAL-GAME-CONTROLLER", PeripheralCategory.GAME_CONTROLLER,
                Set.of(PeripheralCapability.BUTTONS, PeripheralCapability.POINTING, PeripheralCapability.FORCE_FEEDBACK),
                OptionalLong.empty(), OptionalInt.empty(), Set.of(),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 3);
    }

    public static HardwareModel usbHub() {
        return generic("PU-PERIPHERAL-USB-HUB", PeripheralCategory.USB_HUB, Set.of(PeripheralCapability.HUB),
                OptionalLong.empty(), OptionalInt.of(4), Set.of(),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA, HardwareInterfaceSpec.Capability.CONTROL)), 5);
    }

    public static HardwareModel networkAdapter() {
        return generic("PU-PERIPHERAL-NETWORK-ADAPTER", PeripheralCategory.NETWORK_ADAPTER,
                Set.of(PeripheralCapability.ETHERNET), OptionalLong.empty(), OptionalInt.empty(), Set.of(),
                interfaceSpec(HardwareInterfaceSpec.Type.ETHERNET, HardwareInterfaceSpec.ConnectorType.RJ45,
                        HardwareInterfaceSpec.Protocol.GIGABIT_ETHERNET, 1, 1_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.NETWORK)), 5);
    }

    public static HardwareModel wirelessAdapter() {
        return generic("PU-PERIPHERAL-WIRELESS-ADAPTER", PeripheralCategory.NETWORK_ADAPTER,
                Set.of(PeripheralCapability.BLUETOOTH), OptionalLong.empty(), OptionalInt.empty(),
                Set.of(HardwareInterfaceSpec.Protocol.BLUETOOTH),
                interfaceSpec(HardwareInterfaceSpec.Type.WIRELESS, HardwareInterfaceSpec.ConnectorType.WIRELESS,
                        HardwareInterfaceSpec.Protocol.BLUETOOTH, 1, 2, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.NETWORK)), 2);
    }

    public static HardwareModel unknownProtocolKeyboard() {
        return peripheral("PU-PERIPHERAL-KEYBOARD-UNKNOWN", PeripheralCategory.KEYBOARD,
                new KeyboardSpecification(KeyboardLayout.OTHER, Set.of(), OptionalDouble.empty()),
                new HardwareInterfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.NONE, 1, OptionalDouble.empty(), HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of()), 2);
    }

    public static HardwareModel otherPeripheral() {
        return generic("PU-PERIPHERAL-OTHER", PeripheralCategory.OTHER, Set.of(PeripheralCapability.OTHER),
                OptionalLong.empty(), OptionalInt.empty(), Set.of(),
                interfaceSpec(HardwareInterfaceSpec.Type.USB, HardwareInterfaceSpec.ConnectorType.USB_A,
                        HardwareInterfaceSpec.Protocol.USB_3_2, 1, 5_000, HardwareInterfaceSpec.Direction.BIDIRECTIONAL,
                        Set.of(HardwareInterfaceSpec.Capability.DATA)), 1);
    }

    private static HardwareModel audio(String id, PeripheralCategory category, AudioDirection direction) {
        return peripheral(id, category, new AudioSpecification(category, direction, 2, Set.of(44_100, 48_000),
                Set.of(AudioFormat.PCM), Optional.of(category == PeripheralCategory.HEADSET
                        || category == PeripheralCategory.MICROPHONE)),
                interfaceSpec(HardwareInterfaceSpec.Type.AUDIO, HardwareInterfaceSpec.ConnectorType.AUDIO_JACK,
                        HardwareInterfaceSpec.Protocol.ANALOG_AUDIO, 1, 1.5, interfaceDirection(direction),
                        Set.of(HardwareInterfaceSpec.Capability.AUDIO)), 3);
    }

    private static HardwareInterfaceSpec.Direction interfaceDirection(AudioDirection direction) {
        return switch (direction) {
            case INPUT -> HardwareInterfaceSpec.Direction.INPUT;
            case OUTPUT -> HardwareInterfaceSpec.Direction.OUTPUT;
            case BIDIRECTIONAL -> HardwareInterfaceSpec.Direction.BIDIRECTIONAL;
        };
    }

    private static HardwareModel generic(String id, PeripheralCategory category, Set<PeripheralCapability> capabilities,
                                         OptionalLong capacity, OptionalInt ports, Set<HardwareInterfaceSpec.Protocol> wireless,
                                         HardwareInterfaceSpec interfaceSpec, double power) {
        return peripheral(id, category, new GenericPeripheralSpecification(category, capabilities, capacity, ports, wireless),
                interfaceSpec, power);
    }

    private static HardwareModel peripheral(String id, PeripheralCategory category, PeripheralSpecification specification,
                                            HardwareInterfaceSpec interfaceSpec, double power) {
        return new HardwareModel(new HardwareModelKey(id, 1), HardwareCategory.PERIPHERAL, category.subtype(), id,
                "Power Up! Peripheral Fixtures", physical(), electrical(power), List.of(interfaceSpec),
                new PeripheralPerformance(specification), Set.of(), Set.of(HardwareTechnology.PCB_MULTILAYER),
                new HardwareModelProvenance("peripheral:fixtures", "TheAGX", "docs/peripheral-connectivity.md"),
                HardwareModelOrigin.BUILT_IN, false);
    }

    private static HardwareModel copy(HardwareModel source, String id, double power) {
        return new HardwareModel(new HardwareModelKey(id, 1), source.category(), source.subtype(), source.modelName(),
                source.manufacturer(), source.physical(), electrical(power), source.interfaces(), source.performance(),
                source.compatibilityRequirements(), source.requiredTechnologies(), source.provenance(), source.origin(), false);
    }

    private static HardwarePhysicalSpec physical() {
        return new HardwarePhysicalSpec(HardwarePhysicalSpec.FormFactor.PERIPHERAL, 100, 100, 20, OptionalDouble.of(250), 1_000,
                Set.of(HardwarePhysicalSpec.MountType.USB, HardwarePhysicalSpec.MountType.WIRELESS,
                        HardwarePhysicalSpec.MountType.VESA_MOUNT), Set.of());
    }

    private static HardwareElectricalSpec electrical(double power) {
        return new HardwareElectricalSpec(OptionalDouble.of(12), power, OptionalDouble.of(2),
                Set.of(HardwareElectricalSpec.PowerConnectorType.BARREL), OptionalDouble.of(13.2), OptionalDouble.of(5),
                OptionalDouble.of(Math.max(20, power * 2)));
    }

    private static HardwareInterfaceSpec interfaceSpec(HardwareInterfaceSpec.Type type,
                                                        HardwareInterfaceSpec.ConnectorType connector,
                                                        HardwareInterfaceSpec.Protocol protocol, int version, double bandwidth,
                                                        HardwareInterfaceSpec.Direction direction,
                                                        Set<HardwareInterfaceSpec.Capability> capabilities) {
        return new HardwareInterfaceSpec(type, connector, protocol, version, OptionalDouble.of(bandwidth), direction, capabilities);
    }
}
