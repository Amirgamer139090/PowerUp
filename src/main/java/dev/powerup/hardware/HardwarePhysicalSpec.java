package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

public record HardwarePhysicalSpec(FormFactor formFactor, double widthMillimeters, double heightMillimeters,
                                   double depthMillimeters, OptionalDouble weightGrams, int conditionLimit,
                                   Set<MountType> mountingRequirements, Set<SocketType> socketRequirements) {
    public HardwarePhysicalSpec {
        Objects.requireNonNull(formFactor, "formFactor");
        HardwareSpecSupport.positive("widthMillimeters", widthMillimeters);
        HardwareSpecSupport.positive("heightMillimeters", heightMillimeters);
        HardwareSpecSupport.positive("depthMillimeters", depthMillimeters);
        if (widthMillimeters > 100_000 || heightMillimeters > 100_000 || depthMillimeters > 100_000) {
            throw new IllegalArgumentException("Physical dimensions exceed the supported limit");
        }
        HardwareSpecSupport.optionalPositive("weightGrams", weightGrams);
        if (weightGrams.isPresent() && weightGrams.getAsDouble() > 1_000_000) {
            throw new IllegalArgumentException("Weight exceeds the supported limit");
        }
        if (conditionLimit < 1 || conditionLimit > 1_000_000) {
            throw new IllegalArgumentException("conditionLimit must be between 1 and 1000000");
        }
        mountingRequirements = HardwareSpecSupport.enumSet(mountingRequirements);
        socketRequirements = HardwareSpecSupport.enumSet(socketRequirements);
    }

    public enum FormFactor {
        CPU_PACKAGE,
        MEMORY_MODULE,
        STORAGE_MODULE,
        POWER_MODULE,
        COOLING_MODULE,
        EXPANSION_CARD,
        MOTHERBOARD,
        CASE_CHASSIS,
        LAPTOP_CHASSIS,
        SERVER_CHASSIS,
        ATX,
        MICRO_ATX,
        MINI_ITX,
        E_ATX,
        RACK_MOUNT,
        TOWER,
        VESA,
        LAPTOP_INTEGRATED,
        SERVER_BACKPLANE,
        PERIPHERAL
    }

    public enum MountType {
        MOTHERBOARD_SOCKET,
        DIMM_SLOT,
        SO_DIMM_SLOT,
        M_2_SLOT,
        U_2_SLOT,
        SATA,
        PCI_E_SLOT,
        SCREW_MOUNT,
        CASE_MOUNT,
        BACKPLANE,
        USB,
        WIRELESS,
        PCIE_X1,
        PCIE_X4,
        PCIE_X16,
        RADIATOR_MOUNT,
        FAN_MOUNT,
        VESA_MOUNT,
        NONE
    }

    public enum SocketType {
        AM5,
        LGA1700,
        LGA1851,
        FP8,
        DIMM,
        SO_DIMM,
        M_2_M_KEY,
        SATA,
        PCI_E,
        USB_C,
        NONE
    }
}
