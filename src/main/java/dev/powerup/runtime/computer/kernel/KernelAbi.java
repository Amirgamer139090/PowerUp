package dev.powerup.runtime.computer.kernel;

/**
 * Minimal, versioned Kernel ABI constants. The ABI is host-mediated through the
 * canonical {@code VmDeviceBridge} bridge-factory mechanism: the guest kernel calls
 * narrow, typed, versioned operations under the {@value #ABI_MODULE} module path.
 * Unknown operation identifiers, ABI versions, and malformed arguments are rejected
 * with stable error codes. The ABI never grants host capabilities and never touches
 * the device binding registry.
 */
public final class KernelAbi {
    /** ABI identifier and current version. */
    public static final String ABI_ID = "powerup.kernel.abi";
    public static final int ABI_VERSION = 1;
    /** Guest module path exposing the kernel ABI through the host bridge. */
    public static final String ABI_MODULE = "powerup.kernel";
    /** Kernel guest entry points. */
    public static final String ENTRY_MAIN = "kernel_main";

    /**
     * Host-authorized kernel ABI operation identifiers (default-deny set). Names
     * are two-level {@code powerup.kernel.<operation>} bridge functions, matching
     * the canonical VM bridge dispatch.
     */
    public static final String OP_NEXT_REQUEST = "next_request";
    public static final String OP_RESPOND = "respond";
    public static final String OP_PROCESS_SPAWN = "spawn";
    public static final String OP_PROCESS_STATE = "state";
    public static final String OP_PROCESS_CANCEL = "cancel";
    public static final String OP_MEMORY_USAGE = "memory_usage";
    public static final String OP_MEMORY_COLLECT = "memory_collect";
    public static final String OP_READY = "ready";
    public static final String OP_PANIC = "panic";
    public static final String OP_DIAGNOSTICS = "diagnostics";

    /** Stable kernel ABI error codes (negative integer results / failure codes). */
    public static final int ERR_INVALID_ABI_VERSION = -1;
    public static final int ERR_INVALID_ARGUMENT = -2;
    public static final int ERR_PROCESS_NOT_FOUND = -3;
    public static final int ERR_PROCESS_LIMIT_EXCEEDED = -4;
    public static final int ERR_MEMORY_LIMIT_EXCEEDED = -5;
    public static final int ERR_PERMISSION_DENIED = -6;
    public static final int ERR_INVALID_MODULE = -7;
    public static final int ERR_INVALID_ENTRY_POINT = -8;
    public static final int ERR_UNSUPPORTED_OPERATION = -9;
    public static final int ERR_KERNEL_PANIC = -10;
    /** Process instruction budget exceeded (distinct from the memory budget error). */
    public static final int ERR_INSTRUCTION_LIMIT_EXCEEDED = -11;

    private KernelAbi() {
    }

    /** The fixed, explicit set of host-authorized kernel ABI operations. */
    public static java.util.Set<String> operations() {
        return java.util.Set.of(OP_NEXT_REQUEST, OP_RESPOND, OP_PROCESS_SPAWN, OP_PROCESS_STATE,
                OP_PROCESS_CANCEL, OP_MEMORY_USAGE, OP_MEMORY_COLLECT, OP_READY, OP_PANIC, OP_DIAGNOSTICS);
    }

    public static boolean isKnownOperation(String operation) {
        return operations().contains(operation);
    }
}
