package dev.powerup.runtime.pbc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable, deterministic mapping from bytecode instruction ranges to source spans.
 *
 * <p>Entries are kept sorted by {@code (functionId, startOffset)} and must not overlap within a
 * function. Lookup is a binary search and returns {@link Optional#empty()} for instructions that
 * have no direct source span, so release execution never depends on debug metadata. Line
 * resolution for breakpoints uses the documented policy that an entry covers every source line
 * from {@code span.startLine()} through {@code span.endLine()} inclusive.</p>
 */
public final class SourceMap {
    public static final int FORMAT_VERSION = 1;

    private final int version;
    private final String sourceId;
    private final List<SourceMapEntry> entries;

    public SourceMap(String sourceId, List<SourceMapEntry> entries) {
        this(FORMAT_VERSION, sourceId, entries);
    }

    public SourceMap(int version, String sourceId, List<SourceMapEntry> entries) {
        if (version != FORMAT_VERSION) {
            throw new SourceMapException("SOURCE_MAP_VERSION", "Unsupported source-map version: "
                    + version, -1);
        }
        this.version = version;
        this.sourceId = Objects.requireNonNull(sourceId, "sourceId");
        if (sourceId.isBlank()) {
            throw new IllegalArgumentException("sourceId must not be blank");
        }
        Objects.requireNonNull(entries, "entries");
        List<SourceMapEntry> sorted = new ArrayList<>(entries);
        sorted.sort((left, right) -> {
            int byFunction = Integer.compare(left.functionId(), right.functionId());
            if (byFunction != 0) {
                return byFunction;
            }
            return Long.compare(left.startOffset(), right.startOffset());
        });
        SourceMapEntry previous = null;
        for (SourceMapEntry entry : sorted) {
            if (previous != null && previous.functionId() == entry.functionId()
                    && entry.startOffset() < previous.endOffset()) {
                throw new SourceMapException("SOURCE_MAP_OVERLAP",
                        "Overlapping source-map entries in function " + entry.functionId()
                                + " at offset " + entry.startOffset(), entry.startOffset());
            }
            previous = entry;
        }
        this.entries = Collections.unmodifiableList(sorted);
    }

    public int version() {
        return version;
    }

    public String sourceId() {
        return sourceId;
    }

    public List<SourceMapEntry> entries() {
        return entries;
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Entries of one function in bytecode order. */
    public List<SourceMapEntry> entriesForFunction(int functionId) {
        List<SourceMapEntry> result = new ArrayList<>();
        for (SourceMapEntry entry : entries) {
            if (entry.functionId() == functionId) {
                result.add(entry);
            } else if (entry.functionId() > functionId) {
                break;
            }
        }
        return List.copyOf(result);
    }

    /**
     * Finds the entry covering a bytecode offset in a function.
     *
     * <p>Returns empty when the offset is not covered by any entry, which is the defined behavior
     * for instructions without a direct source span (for example release-generated or synthetic
     * glue code without provenance).</p>
     */
    public Optional<SourceMapEntry> lookup(int functionId, long offset) {
        List<SourceMapEntry> functionEntries = entriesForFunction(functionId);
        int low = 0;
        int high = functionEntries.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            SourceMapEntry entry = functionEntries.get(mid);
            if (offset < entry.startOffset()) {
                high = mid - 1;
            } else if (offset >= entry.endOffset()) {
                low = mid + 1;
            } else {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /**
     * Resolves bytecode offsets for a source line in a function, in ascending bytecode order.
     *
     * <p>Policy: an entry covers a line when {@code span.startLine() <= line <= span.endLine()}.
     * Lines with no executable instructions produce an empty list.</p>
     */
    public List<Long> offsetsForLine(int functionId, int line) {
        if (line < 1) {
            throw new IllegalArgumentException("line must be positive");
        }
        List<Long> result = new ArrayList<>();
        for (SourceMapEntry entry : entriesForFunction(functionId)) {
            if (entry.span().startLine() <= line && line <= entry.span().endLine()) {
                result.add(entry.startOffset());
            }
        }
        return List.copyOf(result);
    }

    /** All functions that have at least one entry. */
    public List<Integer> functionIds() {
        List<Integer> result = new ArrayList<>();
        int previous = -1;
        for (SourceMapEntry entry : entries) {
            if (entry.functionId() != previous) {
                result.add(entry.functionId());
                previous = entry.functionId();
            }
        }
        return List.copyOf(result);
    }
}
