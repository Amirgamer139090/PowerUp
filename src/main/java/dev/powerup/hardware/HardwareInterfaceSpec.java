package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

public record HardwareInterfaceSpec(Type type, ConnectorType connectorType, Protocol protocol, int version,
                                    OptionalDouble bandwidthMegabitsPerSecond, Direction direction,
                                    Set<Capability> capabilities) {
    public HardwareInterfaceSpec {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(connectorType, "connectorType");
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(bandwidthMegabitsPerSecond, "bandwidthMegabitsPerSecond");
        if (version < 1 || version > 1_000_000) {
            throw new IllegalArgumentException("Interface version must be between 1 and 1000000");
        }
        HardwareSpecSupport.optionalPositive("bandwidthMegabitsPerSecond", bandwidthMegabitsPerSecond);
        capabilities = HardwareSpecSupport.enumSet(capabilities);
    }

    public enum Type {
        PCI_E,
        M_2_NVME,
        SATA,
        DIMM,
        USB,
        ETHERNET,
        AUDIO,
        DISPLAY,
        INTERNAL_CONTROLLER,
        WIRELESS,
        GPIO,
        UART,
        I2C,
        SPI,
        CAN,
        ADC,
        PWM,
        POWER,
        NONE
    }

    public enum ConnectorType {
        PCIE_EDGE,
        M_2_CONNECTOR,
        SATA_CONNECTOR,
        DIMM_CONNECTOR,
        USB_A,
        USB_C,
        RJ45,
        HDMI,
        DISPLAY_PORT,
        AUDIO_JACK,
        CPU_SOCKET,
        INTERNAL_BUS,
        BARREL,
        WIRELESS,
        GPIO_HEADER,
        SERIAL_HEADER,
        UART_HEADER,
        I2C_HEADER,
        SPI_HEADER,
        CAN_HEADER,
        ADC_PIN,
        PWM_PIN,
        NONE
    }

    public enum Protocol {
        PCIE_4_0,
        PCIE_5_0,
        PCIE_6_0,
        NVME_1_4,
        NVME_2_0,
        SATA_3_0,
        DDR4,
        DDR5,
        USB_3_2,
        USB4,
        GIGABIT_ETHERNET,
        HDMI_2_1,
        DISPLAY_PORT_1_4,
        CPU_BUS,
        MEMORY_BUS,
        I2C,
        SPI,
        UART,
        WIFI,
        BLUETOOTH,
        GPIO,
        SERIAL,
        CAN,
        ADC,
        PWM,
        ANALOG_AUDIO,
        DIGITAL_AUDIO,
        NONE
    }

    public enum Direction {
        INPUT,
        OUTPUT,
        BIDIRECTIONAL
    }

    public enum Capability {
        POWER,
        DATA,
        CLOCK,
        CONTROL,
        VIDEO,
        AUDIO,
        NETWORK,
        STORAGE,
        EXPANSION
    }
}
