package dev.powerup.hardware.engineering;

public final class EngineeringLimits {
    public static final int MAX_DESIGNS = 128;
    public static final int MAX_REVISIONS_PER_DESIGN = 32;
    public static final int MAX_PROFILES = 32;
    public static final int MAX_RULES = 64;
    public static final int MAX_DIAGNOSTICS = 64;
    public static final int MAX_CAPABILITIES = 16;
    public static final int MAX_INTERFACES = 64;
    public static final int MAX_REQUIREMENTS = 64;
    public static final int MAX_TECHNOLOGIES = 64;
    public static final int MAX_STORED_REVISIONS = 256;
    public static final int MAX_RECORD_BYTES = 32_768;
    public static final int MAX_BASE64_CHARS = 44_000;
    public static final int MAX_ID_LENGTH = 128;
    public static final int MAX_DESIGN_ID_LENGTH = 120;
    public static final int MAX_NAME_LENGTH = 128;
    public static final int MAX_DESCRIPTION_LENGTH = 1_024;
    public static final int MAX_TECHNOLOGY_TIER = 1_000;
    public static final int MAX_DECIMAL_DIGITS = 18;
    public static final long MAX_QUANTITY = 1_000_000_000_000_000_000L;

    private EngineeringLimits() {
    }
}
