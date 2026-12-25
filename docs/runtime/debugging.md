# Guest tracebacks and host debugger (Stage 12)

## Guest tracebacks

`VmExecutionResult.traceback()` carries a `VmTraceback` for unhandled guest exceptions and task
cancellation. It contains:

- exception type and message;
- guest call frames, innermost first, with module/source identity, function identity, bytecode
  offset, and — when debug metadata is present — source line, code-point column, and call-site
  location;
- nested context tracebacks when the guest exception carries a context;
- async task failure and cancellation visibility through the same result channel.

Frames are captured at the first dispatch of each exception, so `finally` re-dispatch keeps the
original raise-site frames and nested context/cause entries retain independent snapshots. Traceback
depth is bounded (`VmTraceback.MAX_FRAMES = 64`), with bounded context depth, snapshot count, and
total retained frames.

**Fallback:** when debug metadata is missing or malformed, frames fall back to function names and
bytecode offsets instead of failing execution.

**Safety:** formatted tracebacks contain only guest-level information. Java stack internals, host
filesystem paths, secrets, and host objects are never included. Host/internal failures remain
separate from guest exceptions and do not gain guest tracebacks.

**Bounded retention:** context chains are cut off at `VmTraceback.MAX_CONTEXT_DEPTH`, identity
cycles are stopped, and snapshot storage is bounded by `MAX_TRACKED_EXCEPTIONS` and
`MAX_TOTAL_FRAMES`. Entries beyond those limits use safe type/message or offset-only fallback
information rather than unbounded history.

## Host debugger API

`dev.powerup.runtime.vm.VmDebugger` controls an existing `VmExecutionSession`. It is a host-only
API: guest programs cannot attach, alter breakpoints, inspect other sessions, or obtain host-only
privileges. The debugger drives the existing cooperative `runSlice(1)` mechanism — no second
interpreter, no Java threads, no preemptive execution, and no guest expression evaluation during
inspection.

Capabilities:

- attach/detach sessions (bounded by `VmDebugLimits.maxDebuggerSessions`);
- `continueExecution()` / `resume()`, cooperative `pause()` at the next instruction boundary;
- `stepInto()`, `stepOver()`, `stepOut()` with frame-depth semantics;
- add/remove/list breakpoints resolved by source/module and line;
- `currentLocation()`, `callStack()`, `locals(frameDepth)`, `globals()`, bounded
  `operandStack(frameDepth, maxSlots)`, and `tasks()` for scheduler-aware inspection.

All inspection is read-only and returns snapshots bounded by `VmDebugLimits` (frames, variables,
operand slots, breakpoints, sessions, tasks). Scalar and immutable range values are safe to share;
lists and dictionaries are copied into an independent bounded snapshot runtime, including nested
collections and cycles. Objects, closures, iterators, native functions, tasks, and exceptions are
returned as opaque snapshot values rather than live VM or host references. Mutating a returned
collection therefore changes only the detached snapshot, not the guest VM. Snapshot copying is
bounded to 1,024 nodes, depth 32, and 1 MiB of independent snapshot accounting. Debugging does not
bypass storage, package, or execution capabilities.

## Breakpoint resolution policy

Breakpoints resolve against the requested module's source map, including imported modules:

- every function entry whose source span covers the requested line contributes its instruction
  offsets, so multiple executable instructions on one line all stop;
- lines with no executable instructions resolve to an empty set;
- continuing after a breakpoint does not immediately stop at the same instruction again; later
  instructions on the same line may stop, which is the documented policy;
- module-view identity keeps identical source ids, function ids, offsets, and line numbers in
  different modules separate; imported modules resolve lazily as they are loaded;
- ambiguous module matches, missing source maps, or unknown modules without a configured loader
  are reported as **unsupported/unresolved** instead of being silently guessed.

Conditional breakpoints are omitted: they would require guest expression evaluation during
inspection, which this API deliberately never performs.

## Step semantics

- **Step into:** executes one instruction and stops at the next instruction boundary.
- **Step over:** executes until the frame depth at step start is reached again; calls run without
  stopping inside the callee.
- **Step out:** executes until the current function returns.

## Async and scheduler-aware debugging

- Execution remains deterministic and cooperative; debugger operations never create threads or
  violate task/resource limits.
- `tasks()` exposes task state (`CREATED`, `RUNNABLE`, `RUNNING`, `SUSPENDED`, `COMPLETED`,
  `FAILED`, `CANCELLED`) and retained frame stacks for read-only inspection, including suspended
  tasks. Tasks without retained frames report `framesAvailable == false` — an explicit limitation,
  not empty or fabricated data.
- Breakpoints before and after `await` resolve through the same source map; suspended frames keep
  their instruction pointers, so locations are correct after resumption.
- Stepping and breakpoint control apply to the session's **currently running task only**. There is
  no operation to step an arbitrary suspended task; requesting one is outside the API rather than
  silently redirected to another task.
- Detach and task termination clean up debugger state; the session itself is unaffected.

## Resource limits

`VmDebugLimits` defaults: 64 traceback frames, 64 inspected frames, 256 inspected variables,
64 operand-stack slots, 64 breakpoints, 4 debugger sessions, 64 inspected tasks. Traceback
context chains are bounded to 8 entries, 64 tracked exception snapshots, and 4,096 total
snapshot frames. Source-map metadata has its own `SourceMapLimits` (100,000 entries /
1,000,000 bytes). Debugger value snapshots additionally have a 1,024-node, depth-32, 1 MiB
bound. `VmDebugLimits.maxTracebackDepth` is retained for API compatibility but is not currently
consumed by a debugger traceback API; actual traceback retention is enforced by `VmTraceback`'s
fixed limits. The corresponding model, codec, snapshot, and debugger bounds are enforced.

## Known limitations and deferred features

- No conditional breakpoints (unsafe expression evaluation is deliberately omitted).
- Ambiguous module identities or modules without usable source maps remain unsupported rather
  than being resolved by guessing.
- Traceback snapshot retention is bounded; entries beyond the configured limits use safe fallback
  information.
- IDE integration is Stage 13 scope and is not part of this API.
