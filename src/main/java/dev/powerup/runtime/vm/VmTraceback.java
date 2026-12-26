package dev.powerup.runtime.vm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Guest-language exception traceback.
 *
 * <p>Frames are ordered innermost (where the exception was raised) first, outermost last. Each
 * frame carries module/source identity, function identity, bytecode offset, and — when debug
 * metadata is present — source line and column plus the caller call site. When metadata is
 * missing, frames fall back to function names and bytecode offsets instead of failing. The
 * formatted output contains only guest-level information: exception type, message, module and
 * function names, and source or bytecode locations. Java stack internals, host filesystem paths,
 * and host objects are never included.</p>
 *
 * <p>An exception context (for example from {@code raise ... from ...} style chaining) is retained
 * as a nested traceback. Each dispatched exception has an independent bounded frame snapshot, so
 * finally re-dispatch does not overwrite earlier raise locations. Depth, snapshot count, total
 * frames, and identity cycles are bounded; entries beyond those limits use safe type/message or
 * offset-only fallback information rather than fabricated locations.</p>
 */
public final class VmTraceback {
    /** Maximum number of frames retained in one traceback. */
    public static final int MAX_FRAMES = 64;
    /** Maximum number of nested context/cause tracebacks. */
    public static final int MAX_CONTEXT_DEPTH = 8;
    /** Maximum number of per-exception frame snapshots retained by one execution context. */
    public static final int MAX_TRACKED_EXCEPTIONS = 64;
    /** Maximum total frames retained across all per-exception snapshots. */
    public static final int MAX_TOTAL_FRAMES = 4096;

    private final String exceptionType;
    private final String message;
    private final List<VmTraceFrame> frames;
    private final VmTraceback context;

    public VmTraceback(String exceptionType, String message, List<VmTraceFrame> frames,
                       VmTraceback context) {
        this.exceptionType = Objects.requireNonNull(exceptionType, "exceptionType");
        this.message = Objects.requireNonNull(message, "message");
        Objects.requireNonNull(frames, "frames");
        if (frames.size() > MAX_FRAMES) {
            throw new IllegalArgumentException("traceback exceeds the frame limit");
        }
        this.frames = List.copyOf(frames);
        this.context = context;
        validateContextBounds();
    }

    private void validateContextBounds() {
        Set<VmTraceback> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
        visiting.add(this);
        VmTraceback current = context;
        int depth = 0;
        long totalFrames = frames.size();
        while (current != null) {
            if (!visiting.add(current) || depth >= MAX_CONTEXT_DEPTH) {
                throw new IllegalArgumentException("traceback context chain is cyclic or too deep");
            }
            totalFrames += current.frames.size();
            if (totalFrames > MAX_TOTAL_FRAMES) {
                throw new IllegalArgumentException("traceback exceeds the total frame limit");
            }
            depth++;
            current = current.context;
        }
    }

    public static VmTraceback of(String exceptionType, String message, List<VmTraceFrame> frames) {
        return new VmTraceback(exceptionType, message, frames, null);
    }

    public String exceptionType() {
        return exceptionType;
    }

    public String message() {
        return message;
    }

    /** Guest call frames, innermost first. */
    public List<VmTraceFrame> frames() {
        return frames;
    }

    /** Nested context traceback, if the guest exception carries one. */
    public Optional<VmTraceback> context() {
        return Optional.ofNullable(context);
    }

    public int depth() {
        return frames.size();
    }

    /**
     * Renders a guest-safe, multi-line traceback. Never includes Java stack frames, host paths,
     * or host object identities.
     */
    public String format() {
        StringBuilder output = new StringBuilder();
        output.append(exceptionType);
        if (!message.isBlank()) {
            output.append(": ").append(message);
        }
        for (VmTraceFrame frame : frames) {
            output.append("\n  at ");
            if (!frame.moduleName().isBlank()) {
                output.append("module \"").append(frame.moduleName()).append("\", ");
            }
            output.append("function ").append(frame.functionName());
            if (frame.hasSourceLocation()) {
                output.append(" (line ").append(frame.line()).append(", column ")
                        .append(frame.column()).append(')');
                if (frame.synthetic()) {
                    output.append(" [generated]");
                }
            } else {
                output.append(" (bytecode offset ").append(frame.instructionOffset()).append(')');
            }
            if (frame.callSiteLine() >= 1) {
                output.append(" [called from line ").append(frame.callSiteLine())
                        .append(", column ").append(frame.callSiteColumn()).append(']');
            }
        }
        if (context != null) {
            output.append("\nDuring handling of context exception:\n").append(context.format());
        }
        return output.toString();
    }

    /** Frames of this traceback and all nested context tracebacks, bounded for inspection. */
    public List<VmTraceFrame> allFrames() {
        List<VmTraceFrame> result = new ArrayList<>(frames);
        VmTraceback current = context;
        while (current != null && result.size() < MAX_FRAMES) {
            for (VmTraceFrame frame : current.frames) {
                if (result.size() >= MAX_FRAMES) {
                    break;
                }
                result.add(frame);
            }
            current = current.context;
        }
        return List.copyOf(result);
    }
}
