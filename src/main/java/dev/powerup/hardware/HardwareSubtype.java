package dev.powerup.hardware;

public enum HardwareSubtype {
    CPU(HardwareCategory.PROCESSING),
    GPU(HardwareCategory.PROCESSING),
    MICROCONTROLLER(HardwareCategory.PROCESSING),
    RAM(HardwareCategory.MEMORY),
    VRAM(HardwareCategory.MEMORY),
    SPECIALIZED_MEMORY(HardwareCategory.MEMORY),
    HDD(HardwareCategory.STORAGE),
    SATA_SSD(HardwareCategory.STORAGE),
    NVME_SSD(HardwareCategory.STORAGE),
    FUTURE_STORAGE(HardwareCategory.STORAGE),
    PSU(HardwareCategory.POWER),
    BATTERY(HardwareCategory.POWER),
    POWER_CONTROLLER(HardwareCategory.POWER),
    AIR_COOLER(HardwareCategory.COOLING),
    CASE_FAN(HardwareCategory.COOLING),
    LIQUID_COOLER(HardwareCategory.COOLING),
    RADIATOR_PUMP(HardwareCategory.COOLING),
    NETWORK_CARD(HardwareCategory.CONNECTIVITY_EXPANSION),
    AUDIO_CARD(HardwareCategory.CONNECTIVITY_EXPANSION),
    EXPANSION_CARD(HardwareCategory.CONNECTIVITY_EXPANSION),
    CONTROLLER(HardwareCategory.CONNECTIVITY_EXPANSION),
    MOTHERBOARD(HardwareCategory.PLATFORM),
    CASE_CHASSIS(HardwareCategory.PLATFORM),
    LAPTOP_CHASSIS(HardwareCategory.PLATFORM),
    LAPTOP_INTEGRATED(HardwareCategory.PLATFORM),
    SERVER_CHASSIS_BACKPLANE(HardwareCategory.PLATFORM),
    MONITOR(HardwareCategory.PERIPHERAL),
    KEYBOARD(HardwareCategory.PERIPHERAL),
    MOUSE(HardwareCategory.PERIPHERAL),
    HEADSET(HardwareCategory.PERIPHERAL),
    MICROPHONE(HardwareCategory.PERIPHERAL),
    CAMERA(HardwareCategory.PERIPHERAL),
    SPEAKERS(HardwareCategory.PERIPHERAL),
    PRINTER(HardwareCategory.PERIPHERAL),
    HEADPHONES(HardwareCategory.PERIPHERAL),
    EXTERNAL_STORAGE(HardwareCategory.PERIPHERAL),
    GAME_CONTROLLER(HardwareCategory.PERIPHERAL),
    USB_HUB(HardwareCategory.PERIPHERAL),
    NETWORK_ADAPTER(HardwareCategory.PERIPHERAL),
    OTHER_PERIPHERAL(HardwareCategory.PERIPHERAL);

    private final HardwareCategory category;

    HardwareSubtype(HardwareCategory category) {
        this.category = category;
    }

    public HardwareCategory category() {
        return category;
    }
}
