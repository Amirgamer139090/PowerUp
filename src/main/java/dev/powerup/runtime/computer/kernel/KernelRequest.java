package dev.powerup.runtime.computer.kernel;

import java.util.Objects;

/**
 * Host-enqueued kernel request envelope. The host validates the envelope structure
 * before queueing; the guest kernel applies its own policy and the host bridge
 * performs hard enforcement for approved operations.
 *
 * @param id            stable bounded request identifier (positive)
 * @param operation     requested operation (for OS-4 initially {@code process.spawn})
 * @param moduleRef     stable module reference (spawn only)
 * @param entryPoint    requested entry-point identifier (spawn only)
 * @param maxMemory     requested per-process memory budget in bytes (spawn only)
 * @param maxInstructions requested per-process instruction budget (spawn only)
 */
public record KernelRequest(long id, String operation, String moduleRef, String entryPoint,
                            long maxMemory, long maxInstructions) {
    public static final int MAX_OPERATION_LENGTH = 64;
    public static final int MAX_TEXT_LENGTH = 128;

    public KernelRequest {
        if (id <= 0) {
            throw new IllegalArgumentException("Request id must be positive");
        }
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(moduleRef, "moduleRef");
        Objects.requireNonNull(entryPoint, "entryPoint");
        if (operation.isEmpty() || operation.length() > MAX_OPERATION_LENGTH) {
            throw new IllegalArgumentException("Invalid operation");
        }
        if (moduleRef.length() > MAX_TEXT_LENGTH || entryPoint.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("Request text too long");
        }
        if (maxMemory < 0 || maxInstructions < 0) {
            throw new IllegalArgumentException("Request budgets must be non-negative");
        }
    }

    public static KernelRequest processSpawn(long id, String moduleRef, String entryPoint,
                                             long maxMemory, long maxInstructions) {
        return new KernelRequest(id, KernelAbi.OP_PROCESS_SPAWN, moduleRef, entryPoint,
                maxMemory, maxInstructions);
    }

    /** Builds the bounded JSON envelope passed to the guest kernel. */
    public String toJson() {
        return "{\"id\":" + id
                + ",\"op\":\"" + operation + "\""
                + ",\"module_ref\":\"" + escape(moduleRef) + "\""
                + ",\"entry_point\":\"" + escape(entryPoint) + "\""
                + ",\"max_memory\":" + maxMemory
                + ",\"max_instructions\":" + maxInstructions + "}";
    }

    private static String escape(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\' || c < 0x20) {
                sb.append('?');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
