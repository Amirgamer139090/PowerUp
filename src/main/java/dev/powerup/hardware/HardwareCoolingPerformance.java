package dev.powerup.hardware;

import java.util.Objects;
import java.util.OptionalDouble;

public record HardwareCoolingPerformance(OptionalDouble airflowCubicFeetPerMinute, OptionalDouble noiseDecibels,
                                         OptionalDouble pumpFlowLitersPerMinute,
                                         OptionalDouble radiatorLengthMillimeters) implements HardwarePerformanceSpec {
    public HardwareCoolingPerformance {
        Objects.requireNonNull(airflowCubicFeetPerMinute, "airflowCubicFeetPerMinute");
        Objects.requireNonNull(noiseDecibels, "noiseDecibels");
        Objects.requireNonNull(pumpFlowLitersPerMinute, "pumpFlowLitersPerMinute");
        Objects.requireNonNull(radiatorLengthMillimeters, "radiatorLengthMillimeters");
        HardwareSpecSupport.optionalNonNegative("airflowCubicFeetPerMinute", airflowCubicFeetPerMinute);
        HardwareSpecSupport.optionalNonNegative("noiseDecibels", noiseDecibels);
        HardwareSpecSupport.optionalNonNegative("pumpFlowLitersPerMinute", pumpFlowLitersPerMinute);
        HardwareSpecSupport.optionalNonNegative("radiatorLengthMillimeters", radiatorLengthMillimeters);
    }

    @Override
    public HardwarePerformanceKind kind() {
        return HardwarePerformanceKind.COOLING;
    }
}
