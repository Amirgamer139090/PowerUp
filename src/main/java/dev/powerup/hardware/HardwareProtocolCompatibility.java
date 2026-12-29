package dev.powerup.hardware;

import java.util.Optional;

public final class HardwareProtocolCompatibility {
    private HardwareProtocolCompatibility() {
    }

    public record Mode(HardwareInterfaceSpec.Protocol protocol, int version, boolean reduced) {
        public Mode {
            if (version < 1 || version > 1_000_000) {
                throw new IllegalArgumentException("Negotiated protocol version is invalid");
            }
        }
    }

    public static Optional<Mode> negotiate(HardwareInterfaceSpec first, HardwareInterfaceSpec second) {
        return negotiate(first.protocol(), first.version(), second.protocol(), second.version());
    }

    public static Optional<Mode> negotiate(HardwareInterfaceSpec.Protocol firstProtocol, int firstVersion,
                                            HardwareInterfaceSpec.Protocol secondProtocol, int secondVersion) {
        if (firstProtocol == secondProtocol) {
            int version = Math.min(firstVersion, secondVersion);
            return Optional.of(new Mode(firstProtocol, version, version != firstVersion || version != secondVersion));
        }
        Integer firstGeneration = generation(firstProtocol);
        Integer secondGeneration = generation(secondProtocol);
        if (firstGeneration == null || secondGeneration == null || family(firstProtocol) != family(secondProtocol)) {
            return Optional.empty();
        }
        boolean firstNewer = firstGeneration > secondGeneration;
        HardwareInterfaceSpec.Protocol selected = firstNewer ? secondProtocol : firstProtocol;
        int selectedGeneration = Math.min(firstGeneration, secondGeneration);
        int version = selectedGeneration;
        return Optional.of(new Mode(selected, version, true));
    }

    private static Integer generation(HardwareInterfaceSpec.Protocol protocol) {
        return switch (protocol) {
            case PCIE_4_0 -> 4;
            case PCIE_5_0 -> 5;
            case PCIE_6_0 -> 6;
            case NVME_1_4 -> 14;
            case NVME_2_0 -> 20;
            case USB_3_2 -> 32;
            case USB4 -> 40;
            default -> null;
        };
    }

    private static Family family(HardwareInterfaceSpec.Protocol protocol) {
        return switch (protocol) {
            case PCIE_4_0, PCIE_5_0, PCIE_6_0 -> Family.PCI_E;
            case NVME_1_4, NVME_2_0 -> Family.NVME;
            case USB_3_2, USB4 -> Family.USB;
            default -> Family.OTHER;
        };
    }

    private enum Family {
        PCI_E,
        NVME,
        USB,
        OTHER
    }
}
