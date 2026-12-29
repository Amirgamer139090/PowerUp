package dev.powerup.hardware.peripheral;

import dev.powerup.hardware.HardwareSubtype;

public enum PeripheralCategory {
    DISPLAY(HardwareSubtype.MONITOR),
    KEYBOARD(HardwareSubtype.KEYBOARD),
    MOUSE(HardwareSubtype.MOUSE),
    HEADSET(HardwareSubtype.HEADSET),
    HEADPHONES(HardwareSubtype.HEADPHONES),
    MICROPHONE(HardwareSubtype.MICROPHONE),
    SPEAKERS(HardwareSubtype.SPEAKERS),
    WEBCAM(HardwareSubtype.CAMERA),
    PRINTER(HardwareSubtype.PRINTER),
    EXTERNAL_STORAGE(HardwareSubtype.EXTERNAL_STORAGE),
    GAME_CONTROLLER(HardwareSubtype.GAME_CONTROLLER),
    USB_HUB(HardwareSubtype.USB_HUB),
    NETWORK_ADAPTER(HardwareSubtype.NETWORK_ADAPTER),
    OTHER(HardwareSubtype.OTHER_PERIPHERAL);

    private final HardwareSubtype subtype;

    PeripheralCategory(HardwareSubtype subtype) {
        this.subtype = subtype;
    }

    public HardwareSubtype subtype() {
        return subtype;
    }
}
