package dev.powerup.hardware.desktop;

import dev.powerup.hardware.HardwareElectricalSpec;
import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareModel;
import dev.powerup.hardware.HardwarePowerPerformance;
import dev.powerup.hardware.HardwarePowerPortProfile;
import dev.powerup.hardware.HardwarePortProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;

public final class DesktopPorts {
    private DesktopPorts() {
    }

    public static List<HardwarePortProfile> dataPorts(HardwareModel model) {
        List<HardwarePortProfile> result = new ArrayList<>();
        int index = 0;
        for (HardwareInterfaceSpec specification : model.interfaces()) {
            result.add(new HardwarePortProfile("data-" + index++, specification, OptionalInt.empty(), OptionalInt.empty(),
                    specification.capabilities()));
        }
        return List.copyOf(result);
    }

    public static List<HardwarePowerPortProfile> powerPorts(HardwareModel model) {
        List<HardwarePowerPortProfile> result = new ArrayList<>();
        int index = 0;
        for (HardwareElectricalSpec.PowerConnectorType connector : model.electrical().powerConnectors()) {
            OptionalDouble voltage = model.electrical().voltageVolts();
            OptionalDouble current = model.electrical().maximumCurrentAmps().isPresent()
                    ? model.electrical().maximumCurrentAmps() : model.electrical().currentAmps();
            OptionalDouble power = OptionalDouble.empty();
            if (model.performance() instanceof HardwarePowerPerformance performance
                    && performance.maximumOutputWatts() > 0) {
                power = OptionalDouble.of(performance.maximumOutputWatts());
            } else if (model.electrical().maximumPowerWatts().isPresent()) {
                power = model.electrical().maximumPowerWatts();
            } else if (model.electrical().powerConsumptionWatts() > 0) {
                power = OptionalDouble.of(model.electrical().powerConsumptionWatts());
            }
            result.add(new HardwarePowerPortProfile("power-" + index++, voltage, current, power, OptionalDouble.empty(),
                    Set.of(connector), Set.of(HardwareInterfaceSpec.Capability.POWER), Optional.empty()));
        }
        return List.copyOf(result);
    }
}
