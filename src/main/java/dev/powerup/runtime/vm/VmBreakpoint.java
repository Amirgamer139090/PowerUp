package dev.powerup.runtime.vm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * A host-authorized breakpoint resolved by module and line.
 *
 * <p>Resolution is module-view aware: function ids and bytecode offsets are only meaningful within
 * one module, so matching never collapses identical function ids or offsets from different modules.
 * The debugger refreshes this object as imported modules are loaded. The legacy
 * {@link #resolvedOffsets()} view exposes the primary module's offsets for compatibility, while
 * {@link #resolvedInstructionCount()} counts all resolved module targets.</p>
 */
public final class VmBreakpoint {
    private final long id;
    private final String moduleName;
    private final int line;
    private boolean resolutionSupported;
    private Map<VmModuleView, Map<Integer, List<Long>>> resolvedByModule = Map.of();
    private Map<Integer, List<Long>> resolvedOffsets = Map.of();

    VmBreakpoint(long id, String moduleName, int line) {
        this.id = id;
        this.moduleName = Objects.requireNonNull(moduleName, "moduleName");
        if (line < 1) {
            throw new IllegalArgumentException("line must be positive");
        }
        this.line = line;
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

    /** Primary module function id to resolved bytecode offsets, in ascending order. */
    public Map<Integer, List<Long>> resolvedOffsets() {
        return resolvedOffsets;
    }

    /** Module names with at least one resolved instruction, in deterministic order. */
    public List<String> resolvedModuleNames() {
        List<String> result = new ArrayList<>();
        for (Map.Entry<VmModuleView, Map<Integer, List<Long>>> entry : resolvedByModule.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                result.add(entry.getKey().moduleName());
            }
        }
        return List.copyOf(result);
    }

    public int resolvedInstructionCount() {
        int count = 0;
        for (Map<Integer, List<Long>> offsets : resolvedByModule.values()) {
            for (List<Long> functionOffsets : offsets.values()) {
                count += functionOffsets.size();
            }
        }
        return count;
    }

    void resolve(boolean supported, Map<VmModuleView, Map<Integer, List<Long>>> byModule,
                 Map<Integer, List<Long>> primaryOffsets) {
        resolutionSupported = supported;
        LinkedHashMap<VmModuleView, Map<Integer, List<Long>>> copy = new LinkedHashMap<>();
        byModule.forEach((view, offsets) -> {
            TreeMap<Integer, List<Long>> functions = new TreeMap<>();
            offsets.forEach((functionId, functionOffsets) -> functions.put(functionId,
                    List.copyOf(functionOffsets)));
            copy.put(view, Collections.unmodifiableMap(functions));
        });
        resolvedByModule = Collections.unmodifiableMap(copy);
        TreeMap<Integer, List<Long>> primary = new TreeMap<>();
        primaryOffsets.forEach((functionId, offsets) -> primary.put(functionId, List.copyOf(offsets)));
        resolvedOffsets = Collections.unmodifiableMap(primary);
    }

    boolean matches(VmModuleView view, int functionId, long offset) {
        Map<Integer, List<Long>> functions = resolvedByModule.get(view);
        if (functions == null) {
            return false;
        }
        List<Long> offsets = functions.get(functionId);
        return offsets != null && offsets.contains(offset);
    }
}
