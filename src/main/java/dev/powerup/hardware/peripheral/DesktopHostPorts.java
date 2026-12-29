package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareComponentInstance;
import dev.powerup.hardware.HardwareConnectivityPerformance;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwarePortProfile;
import dev.powerup.hardware.HardwarePowerPerformance;
import dev.powerup.hardware.HardwarePeripheralPerformance;
import dev.powerup.hardware.HardwareComponentRole;
import dev.powerup.hardware.desktop.DesktopComponentAssignment;
import dev.powerup.hardware.desktop.DesktopComputer;
import dev.powerup.hardware.desktop.DesktopPorts;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;

public final class DesktopHostPorts {
    private static final Set<dev.powerup.hardware.HardwareInterfaceSpec.Type> HOST_TYPES = EnumSet.of(
            dev.powerup.hardware.HardwareInterfaceSpec.Type.USB,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.DISPLAY,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.AUDIO,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.ETHERNET,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.WIRELESS,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.GPIO,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.UART,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.I2C,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.SPI,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.CAN,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.ADC,
            dev.powerup.hardware.HardwareInterfaceSpec.Type.PWM);

    private DesktopHostPorts() {
    }

    public static List<HostPort> fromDesktop(DesktopComputer desktop) {
        return fromDesktop(desktop, Map.of());
    }

    public static List<HostPort> fromDesktop(DesktopComputer desktop, Map<UUID, HostCapabilities> explicitCapabilities) {
        Objects.requireNonNull(desktop, "desktop");
        Objects.requireNonNull(explicitCapabilities, "explicitCapabilities");
        List<HostPort> result = new ArrayList<>();
        for (DesktopComponentAssignment assignment : desktop.components()) {
            HardwareComponentInstance instance = assignment.instance();
            if (instance.model().isEmpty()) {
                continue;
            }
            HardwareModel model = instance.model().orElseThrow();
            HostCapabilities capabilities = explicitCapabilities.getOrDefault(instance.id(), inferCapabilities(model));
            for (HardwarePortProfile port : DesktopPorts.dataPorts(model)) {
                if (!HOST_TYPES.contains(port.specification().type())) {
                    continue;
                }
                HostEndpoint endpoint = new HostEndpoint(desktop.id(), instance.id(), port.id());
                HardwarePortProfile hostProfile = new HardwarePortProfile(port.id(), port.specification(), port.lanes(),
                        port.requiredLanes(), Set.of());
                result.add(new HostPort(endpoint, hostProfile, capabilities));
            }
        }
        result.sort((left, right) -> left.endpoint().componentInstanceId().toString()
                .compareTo(right.endpoint().componentInstanceId().toString()));
        return List.copyOf(result);
    }

    public static Optional<HostPort> find(DesktopComputer desktop, HostEndpoint endpoint) {
        return fromDesktop(desktop).stream().filter(port -> port.endpoint().equals(endpoint)).findFirst();
    }

    public static Optional<HostPort> find(DesktopComputer desktop, HostEndpoint endpoint,
                                          Map<UUID, HostCapabilities> explicitCapabilities) {
        return fromDesktop(desktop, explicitCapabilities).stream().filter(port -> port.endpoint().equals(endpoint))
                .findFirst();
    }

    public static OptionalDouble availablePowerWatts(DesktopComputer desktop) {
        Objects.requireNonNull(desktop, "desktop");
        BigDecimal total = BigDecimal.ZERO;
        boolean found = false;
        for (DesktopComponentAssignment assignment : desktop.components()) {
            if (assignment.component().role() != HardwareComponentRole.PSU
                    && assignment.component().role() != HardwareComponentRole.BATTERY
                    && assignment.component().role() != HardwareComponentRole.POWER_CONTROLLER) {
                continue;
            }
            OptionalDouble capacity = powerCapacity(assignment.instance().model().orElse(null));
            if (capacity.isPresent()) {
                total = total.add(BigDecimal.valueOf(capacity.getAsDouble()));
                found = true;
            }
        }
        return found ? OptionalDouble.of(total.doubleValue()) : OptionalDouble.empty();
    }

    private static OptionalDouble powerCapacity(HardwareModel model) {
        if (model == null) {
            return OptionalDouble.empty();
        }
        if (model.performance() instanceof HardwarePowerPerformance power) {
            return OptionalDouble.of(power.maximumOutputWatts());
        }
        return model.electrical().maximumPowerWatts();
    }

    private static HostCapabilities inferCapabilities(HardwareModel model) {
        Optional<Set<DisplayMode>> displays = Optional.empty();
        Optional<Set<DisplayMode>> captures = Optional.empty();
        Optional<Set<WebcamFormat>> captureFormats = Optional.empty();
        Optional<Set<Integer>> sampleRates = Optional.empty();
        Optional<Set<AudioFormat>> formats = Optional.empty();
        if (model.performance() instanceof HardwarePeripheralPerformance peripheral) {
            if (peripheral.horizontalPixels() > 0 && peripheral.verticalPixels() > 0) {
                displays = Optional.of(Set.of(new DisplayMode(peripheral.horizontalPixels(), peripheral.verticalPixels(),
                        peripheral.refreshRateHertz())));
            }
        } else if (model.performance() instanceof PeripheralPerformance peripheral) {
            if (peripheral.specification() instanceof DisplaySpecification display) {
                displays = Optional.of(display.supportedModes().isEmpty()
                        ? display.nativeMode().map(Set::of).orElse(Set.of()) : display.supportedModes());
            } else if (peripheral.specification() instanceof AudioSpecification audio) {
                sampleRates = Optional.of(audio.sampleRatesHertz());
                formats = Optional.of(audio.formats());
            } else if (peripheral.specification() instanceof WebcamSpecification webcam) {
                captures = Optional.of(webcam.nativeMode().map(Set::of).orElse(Set.of()));
                captureFormats = Optional.of(webcam.formats());
                sampleRates = Optional.of(webcam.frameRatesHertz());
            }
        } else if (model.performance() instanceof HardwareConnectivityPerformance connectivity
                && connectivity.audioChannels() > 0) {
            sampleRates = Optional.of(Set.of());
            formats = Optional.of(Set.of());
        }
        return new HostCapabilities(displays, captures, captureFormats, sampleRates, formats);
    }
}
