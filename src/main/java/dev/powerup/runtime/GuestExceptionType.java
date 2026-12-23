package dev.powerup.runtime;

public enum GuestExceptionType {
    BASE_EXCEPTION(null, false, "BaseException"),
    EXCEPTION(BASE_EXCEPTION, true, "Exception"),
    RUNTIME_ERROR(EXCEPTION, true, "RuntimeError"),
    TYPE_ERROR(EXCEPTION, true, "TypeError"),
    VALUE_ERROR(EXCEPTION, true, "ValueError"),
    NAME_ERROR(EXCEPTION, true, "NameError"),
    UNBOUND_LOCAL_ERROR(NAME_ERROR, true, "UnboundLocalError"),
    ZERO_DIVISION_ERROR(EXCEPTION, true, "ZeroDivisionError"),
    OVERFLOW_ERROR(EXCEPTION, true, "OverflowError"),
    INDEX_ERROR(EXCEPTION, true, "IndexError"),
    KEY_ERROR(EXCEPTION, true, "KeyError"),
    ATTRIBUTE_ERROR(EXCEPTION, true, "AttributeError"),
    IMPORT_ERROR(EXCEPTION, true, "ImportError"),
    PERMISSION_ERROR(EXCEPTION, true, "PermissionError"),
    MEMORY_ERROR(EXCEPTION, true, "MemoryError"),
    RECURSION_ERROR(EXCEPTION, true, "RecursionError"),
    STOP_ITERATION(EXCEPTION, true, "StopIteration"),
    CANCELLED_ERROR(BASE_EXCEPTION, false, "CancelledError"),
    GENERATOR_EXIT(BASE_EXCEPTION, false, "GeneratorExit");

    private final GuestExceptionType parent;
    private final boolean ordinary;
    private final String languageName;

    GuestExceptionType(GuestExceptionType parent, boolean ordinary, String languageName) {
        this.parent = parent;
        this.ordinary = ordinary;
        this.languageName = languageName;
    }

    public GuestExceptionType parent() {
        return parent;
    }

    public boolean isOrdinary() {
        return ordinary;
    }

    public String languageName() {
        return languageName;
    }

    public String diagnosticCode() {
        return name();
    }

    public boolean matches(GuestExceptionType handler) {
        if (!ordinary || handler == null || !handler.ordinary) {
            return false;
        }
        GuestExceptionType current = this;
        while (current != null) {
            if (current == handler) {
                return true;
            }
            current = current.parent;
        }
        return false;
    }

    public static GuestExceptionType fromName(String name) {
        if (name == null) {
            return null;
        }
        for (GuestExceptionType type : values()) {
            if (type.ordinary && type.languageName.equals(name)) {
                return type;
            }
        }
        return null;
    }
}
