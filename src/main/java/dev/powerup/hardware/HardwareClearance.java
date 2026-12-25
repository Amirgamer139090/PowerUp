package dev.powerup.hardware;

public record HardwareClearance(double widthMillimeters, double heightMillimeters, double depthMillimeters) {
    public HardwareClearance {
        HardwareSpecSupport.nonNegative("widthMillimeters", widthMillimeters);
        HardwareSpecSupport.nonNegative("heightMillimeters", heightMillimeters);
        HardwareSpecSupport.nonNegative("depthMillimeters", depthMillimeters);
        if (widthMillimeters > 100_000 || heightMillimeters > 100_000 || depthMillimeters > 100_000) {
            throw new IllegalArgumentException("Clearance exceeds the supported limit");
        }
    }

    public boolean contains(HardwarePhysicalSpec physical) {
        return physical.widthMillimeters() <= widthMillimeters && physical.heightMillimeters() <= heightMillimeters
                && physical.depthMillimeters() <= depthMillimeters;
    }
}
