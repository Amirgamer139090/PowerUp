package dev.powerup.hardware.peripheral;

public sealed interface PeripheralSpecification permits DisplaySpecification, KeyboardSpecification, MouseSpecification,
        AudioSpecification, WebcamSpecification, PrinterSpecification, GenericPeripheralSpecification {
    PeripheralCategory category();
}
