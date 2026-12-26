package dev.powerup.hardware;

public sealed interface HardwarePerformanceSpec permits HardwareProcessingPerformance, HardwareMemoryPerformance,
        HardwareStoragePerformance, HardwarePowerPerformance, HardwareCoolingPerformance,
        HardwareConnectivityPerformance, HardwarePeripheralPerformance, HardwarePlatformPerformance,
        PeripheralPerformanceBase {
    HardwarePerformanceKind kind();
}
