package dev.powerup.runtime.energy;

public record RenewableEnvironment(int daylight, boolean skyVisible, int rainfall, int wind, int exposure,
                                   boolean waterConnected, int waterFlow) {
    public RenewableEnvironment {
        requirePercent(daylight, "daylight");
        requirePercent(rainfall, "rainfall");
        requirePercent(wind, "wind");
        requirePercent(waterFlow, "waterFlow");
        if (exposure < 0 || exposure > 3) {
            throw new IllegalArgumentException("Exposure must be between 0 and 3");
        }
    }

    public static RenewableEnvironment clearDay() {
        return new RenewableEnvironment(100, true, 0, 50, 3, false, 0);
    }

    public static RenewableEnvironment night() {
        return new RenewableEnvironment(0, true, 0, 50, 3, false, 0);
    }

    private static void requirePercent(int value, String name) {
        if (value < 0 || value > 100) {
            throw new IllegalArgumentException(name + " must be between 0 and 100");
        }
    }
}
