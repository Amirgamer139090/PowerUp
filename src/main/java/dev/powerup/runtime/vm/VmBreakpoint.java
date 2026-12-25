package dev.powerup.runtime.vm;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * A host-authorized breakpoint resolved by source/module and line.
 *
 * <p>Resolution policy: the breakpoint is resolved against the session root module source map.
 * Every function entry whose source span covers the requested line contributes its instruction
 * offsets, so multiple executable instructions on one line all stop, and lines with no executable
 * instructions resolve to an empty set. When the module has no source map, or the requested module
 * is not the session root module (imported modules are not supported for breakpoints yet), the
 * breakpoint is reported as unresolved instead of being silently ignored.</p>
 */
public final class VmBreakpoint {
    private final long id;
    private final String moduleName;
    private final int line;
    private final boolean resolutionSupported;
    private final Map<Integer, List<Long>> resolvedOffsets;

    VmBreakpoint(long id, String moduleName, int line, boolean resolutionSupported,
                 Map<Integer, List<Long>> resolvedOffsets) {
        this.id = id;
        this.moduleName = Objects.requireNonNull(moduleName, "moduleName");
        if (line < 1) {
            throw new IllegalArgumentException("line must be positive");
        }
        this.line = line;
        this.resolutionSupported = resolutionSupported;
        TreeMap<Integer, List<Long>> copy = new TreeMap<>();
        resolvedOffsets.forEach((functionId, offsets) -> copy.put(functionId, List.copyOf(offsets)));
        this.resolvedOffsets = Map.copyOf(copy);
    }

    public long id() {
        return id;
    }

    public String moduleName() {
        return moduleName;
    }

    public int line() {
        return line;
    }

    /** Whether line resolution is supported for this module at all. */
    public boolean resolutionSupported() {
        return resolutionSupported;
    }

    /** Function id to resolved bytecode offsets, in ascending order. */
    public Map<Integer, List<Long>> resolvedOffsets() {
        return resolvedOffsets;
    }

    public int resolvedInstructionCount() {
        int count = 0;
        for (List<Long> offsets : resolvedOffsets.values()) {
            count += offsets.size();
        }
        return count;
    }

    boolean matches(int functionId, long offset) {
        List<Long> offsets = resolvedOffsets.get(functionId);
        return offsets != null && offsets.contains(offset);
    }
}
