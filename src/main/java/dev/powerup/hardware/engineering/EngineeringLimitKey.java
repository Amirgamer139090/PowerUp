package dev.powerup.hardware.engineering;

public enum EngineeringLimitKey {
    MAX_CORES(EngineeringUnit.COUNT),
    MAX_THREADS(EngineeringUnit.COUNT),
    MAX_BASE_CLOCK_MHZ(EngineeringUnit.MHZ),
    MAX_BOOST_CLOCK_MHZ(EngineeringUnit.MHZ),
    MAX_CACHE_BYTES(EngineeringUnit.BYTES),
    MAX_MEMORY_CAPACITY_BYTES(EngineeringUnit.BYTES),
    MAX_MEMORY_FREQUENCY_MTS(EngineeringUnit.MEGATRANSFERS_PER_SECOND),
    MAX_STORAGE_CAPACITY_BYTES(EngineeringUnit.BYTES),
    MAX_STORAGE_READ_MBPS(EngineeringUnit.MEGABYTES_PER_SECOND),
    MAX_STORAGE_WRITE_MBPS(EngineeringUnit.MEGABYTES_PER_SECOND),
    MAX_POWER_WATTS(EngineeringUnit.WATTS),
    MAX_VOLTAGE_VOLTS(EngineeringUnit.VOLTS),
    VOLTAGE_TOLERANCE_PERCENT(EngineeringUnit.PERCENT),
    MAX_DIMENSION_MM(EngineeringUnit.MILLIMETERS),
    MAX_THERMAL_WATTS(EngineeringUnit.WATTS),
    MAX_INTERFACE_VERSION(EngineeringUnit.VERSION),
    MIN_FIRMWARE_VERSION(EngineeringUnit.VERSION),
    MAX_FIRMWARE_VERSION(EngineeringUnit.VERSION),
    MAX_COST_ENERGY_RF(EngineeringUnit.RF),
    MAX_COST_MATERIAL_QUANTITY(EngineeringUnit.COUNT);

    private final EngineeringUnit unit;

    EngineeringLimitKey(EngineeringUnit unit) {
        this.unit = unit;
    }

    public EngineeringUnit unit() {
        return unit;
    }
}
