package dev.powerup.hardware.engineering;

import dev.powerup.hardware.HardwareInterfaceSpec;
import dev.powerup.hardware.HardwareMemoryTechnology;
import dev.powerup.hardware.HardwarePhysicalSpec;
import dev.powerup.hardware.HardwareSubtype;
import dev.powerup.hardware.HardwareTechnology;
import dev.powerup.hardware.manufacturing.ManufacturingCapability;
import dev.powerup.hardware.manufacturing.ManufacturingModels;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

public final class EngineeringProfiles {
    private static final ManufacturingCapability PRECISION = ManufacturingModels.PRECISION_ASSEMBLY;
    private static final ManufacturingCapability SMT = ManufacturingCapability.of("smt_solder");

    private EngineeringProfiles() {
    }

    public static EngineeringConstraintProfile tier1() {
        EnumMap<EngineeringLimitKey, EngineeringQuantity> limits = new EnumMap<>(EngineeringLimitKey.class);
        limit(limits, EngineeringLimitKey.MAX_CORES, 16, EngineeringUnit.COUNT);
        limit(limits, EngineeringLimitKey.MAX_THREADS, 32, EngineeringUnit.COUNT);
        limit(limits, EngineeringLimitKey.MAX_BASE_CLOCK_MHZ, 5_000, EngineeringUnit.MHZ);
        limit(limits, EngineeringLimitKey.MAX_BOOST_CLOCK_MHZ, 6_000, EngineeringUnit.MHZ);
        limit(limits, EngineeringLimitKey.MAX_CACHE_BYTES, 67_108_864, EngineeringUnit.BYTES);
        limit(limits, EngineeringLimitKey.MAX_MEMORY_CAPACITY_BYTES, 68_719_476_736L, EngineeringUnit.BYTES);
        limit(limits, EngineeringLimitKey.MAX_MEMORY_FREQUENCY_MTS, 8_400, EngineeringUnit.MEGATRANSFERS_PER_SECOND);
        limit(limits, EngineeringLimitKey.MAX_STORAGE_CAPACITY_BYTES, 4_398_046_511_104L, EngineeringUnit.BYTES);
        limit(limits, EngineeringLimitKey.MAX_STORAGE_READ_MBPS, 7_000, EngineeringUnit.MEGABYTES_PER_SECOND);
        limit(limits, EngineeringLimitKey.MAX_STORAGE_WRITE_MBPS, 7_000, EngineeringUnit.MEGABYTES_PER_SECOND);
        limit(limits, EngineeringLimitKey.MAX_POWER_WATTS, 250, EngineeringUnit.WATTS);
        limit(limits, EngineeringLimitKey.MAX_VOLTAGE_VOLTS, 1.5, EngineeringUnit.VOLTS);
        limit(limits, EngineeringLimitKey.VOLTAGE_TOLERANCE_PERCENT, 5, EngineeringUnit.PERCENT);
        limit(limits, EngineeringLimitKey.MAX_DIMENSION_MM, 200, EngineeringUnit.MILLIMETERS);
        limit(limits, EngineeringLimitKey.MAX_THERMAL_WATTS, 250, EngineeringUnit.WATTS);
        limit(limits, EngineeringLimitKey.MAX_INTERFACE_VERSION, 5, EngineeringUnit.VERSION);
        limit(limits, EngineeringLimitKey.MIN_FIRMWARE_VERSION, 1, EngineeringUnit.VERSION);
        limit(limits, EngineeringLimitKey.MAX_FIRMWARE_VERSION, 10, EngineeringUnit.VERSION);
        limit(limits, EngineeringLimitKey.MAX_COST_ENERGY_RF, 1_000_000, EngineeringUnit.RF);
        limit(limits, EngineeringLimitKey.MAX_COST_MATERIAL_QUANTITY, 1_000_000, EngineeringUnit.COUNT);
        return new EngineeringConstraintProfile("PU-ENG-TIER1", 1,
                Set.of(HardwareSubtype.CPU, HardwareSubtype.RAM, HardwareSubtype.NVME_SSD, HardwareSubtype.SATA_SSD),
                Set.of(HardwareTechnology.SILICON_08NM, HardwareTechnology.SILICON_05NM,
                        HardwareTechnology.MEMORY_DDR4, HardwareTechnology.MEMORY_DDR5,
                        HardwareTechnology.STORAGE_NVME, HardwareTechnology.STORAGE_SATA,
                        HardwareTechnology.PCB_MULTILAYER, HardwareTechnology.PRECISION_ASSEMBLY,
                        HardwareTechnology.SMT_SOLDER),
                Set.of(PRECISION, SMT),
                Set.of(HardwareInterfaceSpec.Protocol.CPU_BUS, HardwareInterfaceSpec.Protocol.DDR4,
                        HardwareInterfaceSpec.Protocol.DDR5, HardwareInterfaceSpec.Protocol.NVME_1_4,
                        HardwareInterfaceSpec.Protocol.NVME_2_0, HardwareInterfaceSpec.Protocol.SATA_3_0,
                        HardwareInterfaceSpec.Protocol.PCIE_4_0, HardwareInterfaceSpec.Protocol.PCIE_5_0),
                Set.of(HardwarePhysicalSpec.FormFactor.CPU_PACKAGE, HardwarePhysicalSpec.FormFactor.MEMORY_MODULE,
                        HardwarePhysicalSpec.FormFactor.STORAGE_MODULE),
                Set.of(HardwarePhysicalSpec.SocketType.AM5, HardwarePhysicalSpec.SocketType.LGA1700,
                        HardwarePhysicalSpec.SocketType.DIMM, HardwarePhysicalSpec.SocketType.SO_DIMM,
                        HardwarePhysicalSpec.SocketType.M_2_M_KEY, HardwarePhysicalSpec.SocketType.SATA),
                Set.of(HardwareMemoryTechnology.DDR4, HardwareMemoryTechnology.DDR5), limits);
    }

    public static EngineeringConstraintProfile tier2() {
        EngineeringConstraintProfile tier1 = tier1();
        EnumMap<EngineeringLimitKey, EngineeringQuantity> limits = new EnumMap<>(tier1.limits());
        limits.put(EngineeringLimitKey.MAX_CORES, EngineeringQuantity.of(32, EngineeringUnit.COUNT));
        limits.put(EngineeringLimitKey.MAX_THREADS, EngineeringQuantity.of(64, EngineeringUnit.COUNT));
        limits.put(EngineeringLimitKey.MAX_BASE_CLOCK_MHZ, EngineeringQuantity.of(6_000, EngineeringUnit.MHZ));
        limits.put(EngineeringLimitKey.MAX_BOOST_CLOCK_MHZ, EngineeringQuantity.of(7_500, EngineeringUnit.MHZ));
        limits.put(EngineeringLimitKey.MAX_CACHE_BYTES, EngineeringQuantity.of(134_217_728, EngineeringUnit.BYTES));
        limits.put(EngineeringLimitKey.MAX_MEMORY_CAPACITY_BYTES,
                EngineeringQuantity.of(137_438_953_472L, EngineeringUnit.BYTES));
        limits.put(EngineeringLimitKey.MAX_MEMORY_FREQUENCY_MTS,
                EngineeringQuantity.of(12_000, EngineeringUnit.MEGATRANSFERS_PER_SECOND));
        limits.put(EngineeringLimitKey.MAX_STORAGE_CAPACITY_BYTES,
                EngineeringQuantity.of(17_592_186_044_416L, EngineeringUnit.BYTES));
        limits.put(EngineeringLimitKey.MAX_STORAGE_READ_MBPS,
                EngineeringQuantity.of(14_000, EngineeringUnit.MEGABYTES_PER_SECOND));
        limits.put(EngineeringLimitKey.MAX_STORAGE_WRITE_MBPS,
                EngineeringQuantity.of(14_000, EngineeringUnit.MEGABYTES_PER_SECOND));
        limits.put(EngineeringLimitKey.MAX_POWER_WATTS, EngineeringQuantity.of(500, EngineeringUnit.WATTS));
        limits.put(EngineeringLimitKey.MAX_THERMAL_WATTS, EngineeringQuantity.of(500, EngineeringUnit.WATTS));
        limits.put(EngineeringLimitKey.MAX_INTERFACE_VERSION, EngineeringQuantity.of(6, EngineeringUnit.VERSION));
        limits.put(EngineeringLimitKey.MAX_FIRMWARE_VERSION, EngineeringQuantity.of(20, EngineeringUnit.VERSION));
        limits.put(EngineeringLimitKey.MAX_COST_ENERGY_RF, EngineeringQuantity.of(4_000_000, EngineeringUnit.RF));
        return new EngineeringConstraintProfile("PU-ENG-TIER2", 2,
                tier1.supportedSubtypes(), Set.of(HardwareTechnology.SILICON_05NM, HardwareTechnology.SILICON_03NM,
                HardwareTechnology.MEMORY_DDR4, HardwareTechnology.MEMORY_DDR5, HardwareTechnology.STORAGE_NVME,
                HardwareTechnology.STORAGE_SATA, HardwareTechnology.PCB_MULTILAYER,
                HardwareTechnology.PRECISION_ASSEMBLY, HardwareTechnology.SMT_SOLDER),
                tier1.supportedCapabilities(), tier1.supportedProtocols(), tier1.supportedFormFactors(),
                tier1.supportedSockets(), tier1.supportedMemoryTechnologies(), limits);
    }

    private static void limit(Map<EngineeringLimitKey, EngineeringQuantity> limits, EngineeringLimitKey key,
                              long value, EngineeringUnit unit) {
        limits.put(key, EngineeringQuantity.of(value, unit));
    }

    private static void limit(Map<EngineeringLimitKey, EngineeringQuantity> limits, EngineeringLimitKey key,
                              double value, EngineeringUnit unit) {
        limits.put(key, EngineeringQuantity.of(value, unit));
    }
}
