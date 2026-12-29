# Language v2 — Generators and Resumable Iteration

> **Status: Stage 3 source-to-VM generator path implemented with explicit limitations.**
> Statement `yield`, immutable yield AST nodes, per-function generator
> classification, V2-only `YIELD_VALUE = 0x92` decoding/verification, and verified
> generator-function IDs are implemented. Generator-containing source modules
> now compile to an explicitly selected PBC V2 container; ordinary source modules
> remain PBC v1.0. The compiler lowers `yield` and `yield expression` to
> `YIELD_VALUE`, and the VM executes lazy generator objects through `next`,
> `iter`, `close`, and `for`, including closures, exception/`finally` handling,
> GC ownership, scheduler pauses, and the approved resource limits. Verified V2
> fixtures and end-to-end source tests cover this path. Compiler-wide V2 emission
> for other features, V2 checkpoint restoration, and cross-module generator
> execution remain gated. PBC v1.0 and all existing non-generator behavior remain
> unchanged. Stage 3 is not complete until the remaining persistence,
> cross-module, and verifier acceptance criteria are resolved.

---

## 1. Source audit and design constraints

The design is based on the current source, not on an assumption that the
existing iterator or scheduler APIs already provide generator suspension.

| Area | Verified current behavior | Consequence for generators |
|---|---|---|
| Frontend | The L3.1 frontend adds `YieldStatement`, statement parsing, source locations, and `GeneratorAnalysis`; nested function bodies are excluded from each function's own classification. | Generator source is validated, classified, and compiled to V2 when it contains a generator; ordinary source remains V1. |
| Iterators | `IteratorValue` extends `IterableValue` with host-side `next()` and `hasNext()`. `ValueRuntime.iterator` returns an iterator itself or asks an `IterableValue` for one. Lists, dictionaries, strings, and ranges have concrete iterators. `VmGenerator` implements the same interface. | A generator's guest `next()` drives its owned execution domain. `hasNext()` is only a state query and never executes the body. |
| `for` loops | `GET_ITER` obtains an iterator. `FOR_ITER` calls `next()` and catches only `StopIteration` as normal exhaustion; other failures propagate. The VM routes generator iteration through its driver. | Collections and generators share the canonical protocol. Generator failures are not mistaken for normal completion. |
| Scheduler yield | PBC `YIELD` (`0x90`) has no operand and no stack effect. In a scheduler-controlled session it sets `yieldRequested`; `runSlice` returns `YIELDED` and resumes at the next instruction. Legacy execution reports `SCHEDULER_UNAVAILABLE`. | This is scheduler suspension, not a generator yield. It retains its existing meaning and can pause a running generator without changing its state. |
| Frames | `VmFrame` owns an instruction pointer, `OperandStack`, locals and initialization flags, cells, parent/own capture environments, and active `VmExceptionRegion` objects. `VmExecutionContext` owns the active call stack, module state, active-call counts, instruction counter, and GC roots. `VmGeneratorRuntime` owns private generator frame stacks and drivers. | A generator owns its invocation frames and detaches/reattaches them as needed; it does not copy the caller frames or the whole execution context. |
| Exceptions | `VmExceptionRegion` stores protected/finally state and pending exception, return, jump, or normal actions. `dispatchException` unwinds frames and runs required cleanup. The generator driver preserves and restores those regions. | Suspension preserves region state and pending actions. A yield is not an exception and does not exit a protected region. |
| GC | `ManagedHeap` performs bounded mark-and-sweep. Generator and frame allocations have reference sources and resource-only cleanup callbacks. `VmFrame.cleanupForSweep()` releases exception regions and operand slots without executing guest code. | Abandoned generators are reclaimed without running guest `finally` suites. Explicit `close()` remains the guest-cleanup operation. |
| Checkpoints | Checkpoint version 1 supports stable V1 scheduler sessions. `VmCheckpointCodec` rejects V2 encoding and decoding with `CHECKPOINT_NOT_ELIGIBLE`; V2 restore is rejected before graph decoding. The context also requires generator drivers and suspended generators to be idle. | Generator-containing V2 states are rejected explicitly. No generator state may be omitted to make a checkpoint appear valid. |
| Budgets | `VmExecutionProfile` bounds total instructions, call depth, operand stack, logical memory, collection elements, and arguments. `SchedulerProfile` bounds task count, quanta, cycle work, and scheduler memory. `VmGeneratorRuntime` enforces 64 suspended generators and 64 nested generator drivers. | Generator resumes share the owning execution domain's budgets. A generator yield does not reset or transfer an instruction budget. |

The implemented architecture is **a generator value with its own
invocation-frame stack, a reusable frame driver, and a verified V2 generator-yield
instruction**. It is not a second VM, a thread, or an asynchronous task.

---

## 2. Language semantics

### 2.1 Generator identification

A function is a **generator function** when its own body contains at least one
`yield` statement. The analysis includes `if`, `while`, `for`, `try`, and other
nested control flow, but excludes nested function and lambda bodies. Thus:

```python
def outer():
    def inner():
        yield 1
    return inner
```

`outer` is an ordinary function; `inner` is a generator function. A function that
merely calls or returns another generator is not itself a generator.

`yield` outside a generator function, at module scope, or in a lambda is a
compile-time syntax error. Generator identification is static and does not depend
on whether a yield is reachable at runtime.

### 2.2 Grammar proposal

The initial grammar is statement-only:

```text
yield_stmt := "yield" [expression] statement_end
```

Examples:

```python
def numbers():
    yield 1
    yield 2

def nothing():
    yield
```

`yield expression` evaluates the expression from left to right and yields its
value. Bare `yield` yields `None`. The yield statement has no result value and
does not push a resume value onto the operand stack. Statement-only yield was
chosen because the current stack has no resume-value channel; expression yield
would require a new, explicitly verified resume-stack contract rather than an
implicit Python-like `send()` behavior.

The initial language deliberately excludes:

- `yield` as an expression or resume-value/`send()` channel;
- `yield from`;
- generator expressions;
- `send()` and `throw()`;
- implicit asynchronous behavior.

These can be added later only with a new, explicitly versioned stack and
protocol design. In particular, adding `send()` later must not silently change
the statement-only stack contract in this document.

### 2.3 Lazy calls and argument binding

Calling a generator function **does not execute its body**. Call-site callable
and argument expressions are evaluated normally from left to right, and the
central guest argument binder validates and normalizes the arguments at call
time. Binding errors therefore occur at the generator call, not at the first
iteration.

The call returns a lazy generator object containing the defining closure,
normalized argument values, and initial `CREATED` state. It does not yet own a
body frame. The first resume creates the frame and binds the already-normalized
arguments through the same frame-binding path; it does not repeat guest argument
matching or evaluate defaults again. Default expressions retain the L2.6
definition-time, left-to-right, exactly-once semantics.

This gives deterministic early arity errors while keeping the body lazy. A
generator object is bound to its defining execution context. It cannot be moved
to another VM session or module context by calling `next()`; such an attempt is
rejected rather than copying module or frame state.

### 2.4 First iteration, yielding, and resumption

`iter(generator)` returns the generator itself. The first `next(generator)` or
`for` iteration transitions `CREATED -> RUNNING`, creates the invocation frame,
and executes from the first body instruction.

At `yield expression`:

1. Evaluate the expression in the current frame.
2. Preflight the caller's operand-stack capacity before changing generator
   state or frame ownership.
3. Pop the value from the generator frame's operand stack.
4. Save the frame at the next instruction, with the post-pop stack height.
5. Detach the generator's private invocation frames from the active driver.
6. Transition to `SUSPENDED` and return the value to the caller of `next()` or
   `FOR_ITER`.

The value is transferred to the caller; it is not left hidden on the suspended
stack and is not retained as a permanent “last yield” root. The caller's operand
stack or host result owns it after the operation returns. If the caller cannot
accept the value, the transfer fails before suspension; the active driver is
cleaned up and no suspended generator or suspended-count entry is left behind.

A later `next(generator)` transitions `SUSPENDED -> RUNNING`, reattaches the same
frames, clears the active-resume flag, and continues at the saved next
instruction. No body instruction is repeated and no operand value is pushed for
the completed yield statement.

Nested control flow does not change these rules. A yield inside a loop, `try`,
or `finally` suspends the complete generator invocation stack, including its
instruction pointers, stacks, locals, cells, and exception regions.

### 2.5 Completion and return values

A generator completes when its body returns after required `finally` cleanup:

- `return` and implicit end-of-body completion produce a completion value of
  `None`.
- Source-level `return expression` in a generator is rejected by the frontend
  while the owner’s non-`None` completion-value restriction is active.
- For verified V2 modules, including source-compiled generator modules, the
  runtime also rejects a non-`None` return with a hard guest `RUNTIME_ERROR`
  (`Generator return values must be None`) and transitions the generator to
  `FAILED`. This guard cannot be caught or hidden by an ordinary handler or a
  `finally` cleanup. The verifier does not yet statically prove this restriction
  for every possible control-flow path.
- Completion releases the invocation frames and transitions to `COMPLETED`.
- The next `next()` raises normal `StopIteration`; `for` treats that as normal
  loop termination and ignores the completion value.
- Repeated `next()` calls on a completed generator remain completed and produce
  the same deterministic exhaustion behavior. They never restart the body.

The owner has initially restricted generator return values to `None`. The
abstract iterator protocol may carry an optional completion value on normal
`StopIteration`, but the guest surface is deferred until a dedicated
`StopIteration.value` adapter is separately approved. The current
`GuestExceptionValue` contains only type, message, and context, and current
`LOAD_ATTR` handles module/device attributes only. Non-`None` generator return
values must not be silently discarded or simulated through general Java objects.

A generator body that explicitly raises `StopIteration` is **not** normal
generator completion. At the generator boundary it is converted to
`RuntimeError`, so `FOR_ITER` cannot accidentally swallow a guest failure as an
empty loop. Normal exhaustion is generated only by the iterator driver. This is
a deliberate protocol-safety rule, not an invitation to copy every Python edge
case.

### 2.6 Closures, nested generators, and recursion

A generator invocation retains its defining `VmClosure`, defining module identity,
and capture environment. Each invocation has fresh local cells; captured cells
retain the existing shared, late-binding behavior with other closures. Suspending
and resuming does not clone cells or reset captured mutations.

Nested generator functions have independent generator objects and independent
state machines. An outer generator may iterate an inner generator; the inner
yield returns to the outer loop, while the inner object remains suspended. A
recursive generator call creates a new generator invocation object; it does not
reenter the same generator object. Reentrant resume of one object is always an
error.

Generator expressions and `yield from` are deferred. A future generator expression
must desugar into the same synthetic-function and generator runtime pipeline, not
a separate execution engine. A future `yield from` must define delegation of
`next`, `close`, exceptions, and any future send channel explicitly.

---

## 3. Generator lifecycle

### 3.1 States

| State | Meaning |
|---|---|
| `CREATED` | Lazy object exists; body has not started and no body frame is allocated. |
| `RUNNING` | An invocation is active in an execution domain, including between scheduler slices. Only one driver may resume it. |
| `SUSPENDED` | A yield transferred a value to the caller and the invocation frames are detached at a verified safe point. |
| `COMPLETED` | The body returned normally; frames are released and a completion value is retained according to the protocol. |
| `FAILED` | An uncaught exception or hard failure ended the invocation; frames have been cleaned up and no resume is permitted. |
| `CLOSED` | The generator was explicitly closed before normal completion; frames are released and later resumes are exhausted. |

`RUNNING` does not mean that the host is currently executing an instruction. A
scheduler quantum may expire while a generator invocation remains active in the
session's attached frame stack. Such a quantum pause is not a generator yield
and does not change the state to `SUSPENDED`.

### 3.2 Transitions

| Current | Operation/event | Next state and result |
|---|---|---|
| `CREATED` | `next()` | `RUNNING`; execute until a yield, return, or failure. |
| `CREATED` | `close()` | `CLOSED`; do not execute the body. |
| `RUNNING` | `YIELD_VALUE` | `SUSPENDED`; return the yielded value to the caller. |
| `RUNNING` | normal `RETURN` after cleanup | `COMPLETED`; completion value follows the protocol. |
| `RUNNING` | uncaught guest exception or hard failure | `FAILED`; unwind and release invocation state. |
| `SUSPENDED` | `next()` | `RUNNING`; resume at the saved instruction. |
| `SUSPENDED` | successful `close()` | `CLOSED`; run required cleanup without resuming the body normally. |
| `SUSPENDED` | exception during resume | `FAILED`; propagate after required cleanup. |
| `COMPLETED` | `next()` | Remain `COMPLETED`; raise normal `StopIteration` with the completion value. |
| `FAILED` | `next()` | Remain `FAILED`; raise deterministic `RuntimeError` rather than silently exhausting. |
| `CLOSED` | `next()` | Remain `CLOSED`; raise normal `StopIteration` with `None`. |
| `COMPLETED`, `FAILED`, `CLOSED` | `close()` | Remain in the same terminal state; close is idempotent. |
| `RUNNING` | reentrant `next()` or `close()` | Remain `RUNNING`; raise `RuntimeError` without mutating the active invocation. |

A failed generator is distinguishable from a completed one: its first failure
propagates the original guest exception, while later resumes report
`RuntimeError("Generator is in FAILED state")`. This prevents a failed generator
from looking like an empty successful iterator.

### 3.3 Explicit close

The runtime foundation implements the approved `close(iterator)` builtin because
the current language has no general object-method model. Other iterator types
reject it with `TypeError` (`close expects a generator`). The builtin is available
to source-compiled V2 generator programs and verified V2 callers.

For a suspended generator, close injects an internal, non-ordinary
`GeneratorExit` at the suspended yield's source origin. Ordinary `except
Exception` handlers cannot catch or suppress it. Required `finally` regions run
in their normal nested order:

- successful cleanup releases all frames and transitions to `CLOSED`;
- a cleanup exception transitions to `FAILED` and propagates that exception;
- if close arrives at a protected-region boundary, the required `finally` region
  is retained and runs before the close completes;
- if close arrives while a `finally` region is already running, its pending
  action is replaced by `GeneratorExit`; cleanup continues and its exception or
  yield cannot be silently discarded;
- a `YIELD_VALUE` during close is a hard VM failure with a guest-visible
  `RuntimeError` diagnostic, transitions to `FAILED`, and cannot be suppressed by
  an ordinary `except` handler;
- hard resource and cancellation failures follow the existing VM failure rules.

Closing `CREATED` performs no body execution. Closing an already completed,
failed, or closed generator is idempotent. `break` and `continue` do **not**
implicitly close a generator; the iterator remains suspended until explicit
close, later resume, or abandonment cleanup.

---

## 4. Canonical iterator protocol

The canonical consumption protocol is shared by lists, dictionaries, strings,
ranges, generators, and future custom iterable values:

1. `iter(value)` / `GET_ITER` returns an iterator. An iterator returns itself.
2. `next(iterator)` returns one value or raises normal `StopIteration`.
3. `FOR_ITER` catches only that normal exhaustion signal, removes the iterator,
   and takes the verified loop-exit edge. Every other exception propagates.
4. `close(iterator)` is generator-specific and has the lifecycle semantics above.

`hasNext()` is **not** a lookahead operation for generators. It must never execute
the body or reserve a value. For a generator it is a conservative state query:
`false` for `COMPLETED`, `FAILED`, and `CLOSED`, and `true` otherwise. It does
not guarantee that the next call will yield rather than complete. Collection
iterators retain their exact current `hasNext()` behavior, but `for` correctness
must depend only on `next()` and normal exhaustion. Future custom iterators must
follow the same rule or provide a separately specified exact protocol.

Structural mutation of existing list/dictionary iterators retains its current
fail-fast behavior. A generator does not inherit collection modification
counters; its own locals and captured cells follow ordinary guest assignment and
closure semantics.

---

## 5. VM suspension and restoration

### 5.1 Ownership model

A generator object owns a **private invocation-frame stack** and its execution
state. The caller's frames are never copied into that stack. On first resume, the
VM creates the generator function frame from the closure and normalized arguments;
on later resumes it reattaches the same frames. `VmGeneratorRuntime` implements
this ownership with `NEXT`, `FOR_ITER`, and `CLOSE` drivers.

The execution loop temporarily attaches a generator's private stack and then
restores the caller's stack. It reuses the existing `VmFrame`, `OperandStack`,
`VmCell`, `VmCaptureEnvironment`, and `VmExceptionRegion` objects without
duplicating the entire `VmExecutionContext`. Module globals, constants, builtin
adapters, capability checks, and the instruction counter remain shared
execution-domain services.

The current single-module restriction remains: a generator can resume only in
its defining execution context. Foreign-context resumes are rejected with a
guest `RuntimeError`. A future module loader must define how defining module
state, globals, closures, and capabilities are isolated before cross-module
generator calls are allowed.

### 5.2 State preserved at a yield

| State | Required preservation |
|---|---|
| Instruction pointer | Save the next verified instruction index and the yield instruction's source/bytecode offset for diagnostics and close injection. |
| Operand stack | Preserve every remaining value and the exact post-pop height. The yielded value itself is transferred to the caller, not hidden on the stack. |
| Locals | Preserve values and initialization flags, including uninitialized slots. |
| Cells and closures | Preserve cell objects, parent/own capture chains, closure defaults, and defining module identity. |
| Exception state | Preserve every active `VmExceptionRegion`, its state, entry stack height, pending exception/return/jump/normal action, pending origin, and pending values. |
| Generator state | Preserve lifecycle state, active-resume ownership, private frame stack, bound arguments, and terminal diagnostic state. |
| Execution domain | Preserve the owning context, module view, active-call/recursion accounting, capability adapters, and instruction/memory counters. |
| Device state | A yield is allowed only at the same safe-point standard as checkpointing: no ambiguous in-flight device side effect may be hidden. |

Before detaching frames, the runtime checks driver/frame ownership, attached
frame count, frame membership against the active call stack, and the caller's
remaining operand-stack capacity. The verified module supplies the instruction
and exception metadata used by the existing VM. A mismatch or failed transfer
preflight fails closed rather than publishing a partially initialized suspended
generator. Persistent resume-map validation and cross-module state validation
remain future checkpoint/module-loader work.

### 5.3 Resume and quantum boundaries

Resume reattaches the same frames and continues at the saved next instruction.
It does not reconstruct locals or rerun argument binding. A scheduler quantum
expiration pauses the whole session at an instruction boundary; the generator
remains `RUNNING` with its frames attached and resumes automatically on a later
slice. This is distinct from `YIELD_VALUE`, which detaches the generator and
returns a value to the guest caller.

Consequently, generator yield does not produce `VmSliceStatus.YIELDED` and does
not requeue a scheduler task. Scheduling and generator suspension are separate
mechanisms that share safe-point and budget infrastructure.

---

## 6. Exceptions and cleanup

- **Before the first yield:** the body has not run at generator call time. An
  exception on the first resume follows normal guest unwinding, runs required
  `finally` regions, propagates to the caller, and transitions to `FAILED`.
- **After resumption:** an exception follows the same rules from the exact resume
  instruction. An exception handled inside the generator does not change its
  lifecycle state; an uncaught exception fails the generator.
- **Nested generators:** an inner generator failure propagates to its resumer. An
  outer `try/except` may handle it; otherwise the outer generator fails too. Normal
  inner exhaustion is consumed by the inner `for` loop and is not an outer error.
- **Suspension inside `try`:** yielding does not trigger `except`, `else`, or
  `finally`. Those suites run only for their normal exception/completion events.
- **Suspension inside `finally`:** pending return, exception, jump, or normal
  action remains attached to the region. Resume continues the cleanup suite; it
  does not run the suite twice or discard the pending action.
- **Close:** `GeneratorExit` is non-ordinary control flow. It runs required
  cleanup but cannot be suppressed by ordinary handlers. Cleanup failures and
  yields during close follow the deterministic `FAILED` rules in §3.3.
- **Failure cleanup:** every active frame, operand slot, exception region, cell,
  and capture-environment charge is released exactly once. A failed yield
  transfer rolls back driver/suspension accounting before it can become visible
  as a suspended generator. No frame remains attached to two owners and no host
  exception object becomes a guest value.

A generator must never be left half-unwound. If cleanup itself cannot complete
safely, the runtime fails the invocation and releases the remaining VM-owned
resources without executing further guest code.

---

## 7. PBC V2 integration

### 7.1 Keep scheduler `YIELD` unchanged

Existing `YIELD` (`0x90`) retains its scheduler-only meaning in both PBC v1.0 and
the current V2 runtime. It has no operand and no stack effect. Generator semantics
must not silently reinterpret it based on the caller, function name, or a new
context-dependent flag.

### 7.2 Implemented V2 instruction

L3.1 reserves the owner-approved **V2-only generator-yield instruction**:

```text
opcode: YIELD_VALUE = 0x92
operand: none
format: recognized only when formatVersion = 0x0200
stack: [value] -> []
```

The collision audit found no existing assignment for `0x92`; `0x90` remains
scheduler `YIELD`, `0x91` remains `HALT`, and V1 decoding rejects `0x92` as an
unknown/reserved opcode. The frontend/verifier foundation and the verified-V2
runtime now implement decoding, stack verification, derived generator metadata,
and execution.

At runtime, `YIELD_VALUE` pops the yielded value and transfers it to the active
generator caller. Its verified normal resume fallthrough has stack height
`inputHeight - 1`. The source compiler uses this lowering for generator-containing
V2 modules:

```text
yield expression  => evaluate expression; YIELD_VALUE
yield             => LOAD_NONE; YIELD_VALUE
```

There is no trailing `POP`: the instruction itself consumes the value. Ordinary
modules remain V1. If relocation removes every source yield from a syntactic
generator, the compiler inserts a verified, dynamically skipped anchor so the
static generator classification remains instruction-derived; the anchor does not
execute the body at call time. The verifier checks the ordinary control-flow
heights used by the suspended-frame implementation.

### 7.3 Function metadata and feature flags

No new function-record flag, reserved field, or signature-section layout is
required. The generator marker is derived from the **verified presence of
`YIELD_VALUE` in a non-module function's own instruction range**. L3.1 exposes
that marker in `PbcVerificationResult`; the compiler and VM use the same verified
derivation and do not trust a source name or an unverified flag.

This avoids changing the approved function record or signature schema. A function
with no generator instruction remains an ordinary function even if it calls one.
A module function can never contain `YIELD_VALUE`.

L3.1 leaves feature bit `0x08` scheduler-only and does not allocate a new
on-disk generator flag. Generator identity is returned as verified metadata by
`PbcVerificationResult`, derived from each function's own decoded instructions.
A future feature-bit allocation requires a separate owner decision; reserved or
existing flag meanings are not repurposed silently.

An explicit generator signature flag was considered and rejected as unnecessary:
it would duplicate the verified instruction-derived marker and increase migration
risk. If an explicit flag is later desired, it requires a separately approved V2
signature-schema revision; reserved function fields must never be reused.

### 7.4 Verification and suspension maps

The verifier requirements are:

- reject `YIELD_VALUE` in V1 and in the module function;
- validate its fixed width, stack input, post-pop height, maximum stack, and all
  normal and exception control-flow edges;
- derive generator status and per-instruction resume heights from verified code;
- validate every possible suspended cleanup path against the exception table,
  including active `finally` regions and pending actions;
- require a valid terminal return/raise path; a yield is not a terminal
  instruction;
- reject malformed generator metadata before any frame can execute.

The verifier implements opcode/version, module-boundary, stack-effect, terminal,
and ordinary CFG checks and returns verified generator IDs. The runtime preserves
active exception regions and pending actions at suspension. Full static proof of
every suspended cleanup path, persistent resume-map validation, and the related
non-`None` return proof remain future verifier work; the runtime fails closed when
it cannot safely complete an operation.

No new PBC stack-map section is needed for in-memory execution. The verifier's
derived per-instruction height map and exception records supply the ordinary
control-flow contract. A future persistent suspended-frame format must define its
own versioned stack-map/checkpoint representation; it must not alter PBC v1.0 or
silently add fields to existing function records.

### 7.5 Compatibility matrix

| Caller/callee | Required behavior |
|---|---|
| V1 function to existing V1 function | Unchanged. |
| V1 module containing `YIELD_VALUE` | Reject during decode/verification. |
| V2 ordinary call to V2 generator | Return a lazy generator object; use the existing call stack effect because the result is one value. |
| Legacy `CALL` in a V2 container to a V2 generator | Use the centralized adapter and return the same lazy object; do not execute the body inline. |
| V1 caller to V2 generator across modules | Reject until a safe module loader and per-module state design exist. |
| V2 caller to V1 ordinary callable | Existing adapter behavior remains unchanged. |
| Host `next`/`iter` | Use the canonical iterator adapter; never expose a raw frame or host callable to guest code. |
| Device bridge | Receives only already-produced guest values. It must not gain generator resume or raw-frame access. |

Ordinary source output remains V1. Source-compiled generator modules and verified
V2 fixtures execute through decode → verify → VM, including lazy calls, iteration,
suspension, close, and GC. Compiler-wide V2 emission for other features remains
gated.

---

## 8. GC and memory model

### 8.1 Ownership and roots

A generator is a guest iterator/reference value with identity and logical resource
accounting; a new `ValueKind` is not required. Its reference source must retain:

- its private frame stack and each frame's operand stack, initialized locals,
  cells, capture environments, and exception regions;
- its defining closure/module identity and normalized argument values;
- any terminal completion/diagnostic values that the approved protocol retains.

Detached frames are reachable only through the generator object, never simultaneously
through the active caller stack. Active driver frames remain ordinary context
roots. Generator cycles, including generator → closure → cell → generator, use the
existing identity-based, bounded mark traversal.

### 8.2 Implemented abandoned-generator cleanup

`ManagedHeap` now supports allocation cleanup callbacks. Unreachable generator and
frame allocations are processed with **resource-only teardown** before their
records are swept:

1. unreachable generator graphs are identified without running guest code;
2. frame teardown releases exception regions and operand slots idempotently;
3. generator invocation references and frame/accounting charges are released once;
4. caller-owned values and all live generator graphs remain rooted;
5. active generators cannot be collected, and cleanup failures remain bounded and
   deterministic.

Garbage collection does **not** execute guest `finally` suites or arbitrary guest
code. Explicit `close()` is the operation that runs guest cleanup. This policy was
approved for the runtime foundation and is covered by live/abandoned generator GC
tests, including heap validation and suspended-count accounting.

### 8.3 Measurable invariants

- At suspension, all retained frame, stack, cell, environment, and exception-region
  charges remain included in logical memory; no charge is released early.
- Yield transfers the value and releases only the popped operand-slot charge. The
  caller owns the returned value; the generator does not retain a duplicate root.
- Resume allocates no second frame or stack. Completion, close, and failure release
  every invocation charge exactly once.
- A collected abandoned generator leaves no detached frame, stack-slot, exception-
  region, or capture-environment charge behind.
- Generator and frame allocation checks occur before allocation, and partial
  construction failures restore the prior accounting state.
- Suspended count/depth and total logical bytes remain within explicit profile
  limits; there is no unlimited-generator mode.

Inactive programs and saved data remain on persistent storage. Suspended generator
state is active RAM and is never serialized merely to reduce RAM.

---

## 9. Scheduling and resource limits

Generators are synchronous, lazy iterators, not asynchronous tasks. They have no
independent scheduler queue, logical clock, priority, or task cancellation
lifecycle. A generator resumed by a task inherits that task's execution context,
capabilities, and budgets.

- Every executed instruction, including generator yield and resume instructions,
  charges the owning `executedInstructions` counter once.
- Each `next()` drives at most one yield, completion, or failure. It never loops
  internally to exhaust an infinite generator; an infinite body is stopped by the
  existing instruction budget rather than causing an unbounded host loop.
- A generator yield does not reset, transfer, or replenish an instruction budget.
- Quantum exhaustion pauses the whole session at a safe point; it does not create a
  new generator budget or skip frames.
- Nested generator resumes form a bounded synchronous resume chain. Reentrant
  resume of the same object is rejected, and recursive creation of new objects is
  bounded by function recursion and generator-depth limits.
- Scheduled tasks retain deterministic round-robin fairness because instruction
  charges and quantum checks remain in the existing scheduler loop.

The owner-approved initial limits of 64 suspended generators and 64 nested
generator levels are implemented as `MAX_SUSPENDED_GENERATORS` and
`MAX_GENERATOR_DEPTH` in `VmGeneratorRuntime`. The total suspended frame bytes
remain constrained by `maxMemoryBytes`; active frame depth continues to use
`maxCallDepth`. Allocation and resume paths enforce the limits before creating
objects or attaching frames, including checking call depth and recursion before
allocating the internal `GeneratorExit` used by `close()`. Violations surface as
deterministic guest `RUNTIME_ERROR` diagnostics.

Async/await uses a separate cooperative task model rather than generator
suspension; a yielded iterator value is never confused with a scheduled task
suspension. See [the async runtime specification](../runtime/async-specification.md).

---

## 10. Checkpoints and compatibility

V2 checkpoint restoration remains unsupported. Any generator-containing V2
execution state is rejected with `CHECKPOINT_NOT_ELIGIBLE` during encoding and
before graph decoding during restoration. The context also requires all generator
drivers and suspended generators to be idle before checkpoint eligibility. Rejection
does not advance, close, or partially mutate the running session. No suspended
frame, generator object, closure default, or module identity may be silently omitted.

V1 modules cannot contain `YIELD_VALUE`, so existing V1 programs and checkpoint
version 1 behavior remain unchanged.

A future checkpoint version must independently define generator state restoration,
including exact module/profile identity, function code and signature identity,
private frame stacks, instruction pointers, operand stacks, locals and
initialization flags, cells/capture environments, closures/defaults, exception
regions and pending actions, lifecycle/resume state, active-call and recursion
counts, resource counters, and scheduler/device state. Changed code or signature
identity must be rejected. Checkpoint persistence is an explicit bounded snapshot
operation, never a RAM-saving side effect of suspension.

---

## 11. Testing strategy

The focused suites include 32 `GeneratorRuntimeTest` tests and 20
`GeneratorSourceIntegrationTest` tests, plus frontend and verifier coverage. The
complete JDK-only suite passes 930 tests. The table below records the full target
matrix; persistent checkpoint restoration and cross-module execution remain
future acceptance work.

| Area | Required cases |
|---|---|
| Frontend | Statement forms, bare yield, nested control flow, generator classification, nested function/lambda exclusion, yield outside a generator, invalid generator expressions and `yield from`. |
| Lazy execution | No body side effects at call, first resume, multiple yields, empty generator, completion before first yield, repeated terminal resumes. |
| Return protocol | Bare/value return, completion value identity, `for` ignoring completion value, explicit guest `StopIteration` conversion, approved payload API tests. |
| Nested/recursive | Nested generator iteration, recursive generator objects, independent captured cells, nested resume depth, reentrant same-object resume. |
| Exceptions | Failure before/after yield, nested propagation, handled versus uncaught errors, `try/except/else/finally` across suspension, pending return/jump/exception. |
| Close | Created/suspended/completed/failed/closed close, finally cleanup, cleanup exception, yield during close, idempotence, break/continue behavior. |
| GC/memory | GC at every suspension point, closure/default/cell cycles, abandoned generators, cleanup-aware teardown, allocation failure at every construction/resume step, exact accounting invariants. |
| Resources | Instruction budget across yields and quanta, suspended count/depth, call depth, recursion, operand stack, memory exhaustion, bounded cleanup work. |
| PBC/security | V1 opcode rejection, V2 wrong stack/width/module yield, invalid suspension edges, malformed metadata, no host/frame escape, V1 golden compatibility. |
| Scheduling/checkpoint | Quantum pause and fairness, nested resume determinism, generator versus task behavior, V2 checkpoint encode/restore refusal without session mutation, unchanged V1 checkpoints. |
| Determinism | Repeated fixed-seed runs, bounded stress loops, identical values/diagnostics/order, no flaky timing or unbounded fuzz test. |

Every future feature test must include positive, negative, boundary, and
resource-limit cases. In particular, GC tests must inspect accounting and heap
ownership after abandoned-generator collection, not merely object reachability.

---

## 12. Implementation roadmap

L3.1 is complete for frontend and verifier foundations. The Stage 3 runtime
foundation for L3.2–L3.4 is implemented and tested with verified V2 fixtures,
and the L3.5 source-to-VM V2 compiler path is implemented for generator-
containing modules. Ordinary source remains V1. L3.6 checkpoint extension remains
planned and gated.

| Milestone | Scope and dependencies | Required evidence / acceptance |
|---|---|---|
| L3.1 Frontend and verifier foundation | **Complete:** yield AST/parser/static analysis, V2-only `YIELD_VALUE` decoding, derived generator IDs, stack/control-flow verification, and adversarial fixtures. | Frontend/verifier tests pass; V1 golden tests remain unchanged; generator compilation emits verified V2 for generator-containing modules. |
| L3.2 Generator value and lifecycle | **Runtime foundation implemented:** iterator value, lazy call adapter, `next`/`close`, six-state machine, frame creation, and terminal cleanup. | Lazy/first-yield/completion/return/reentrancy tests pass through verified V2 VM fixtures and source-to-VM integration tests. |
| L3.3 Suspension, exceptions, and GC | **Runtime foundation implemented:** private frame-stack detach/attach, pending-finally preservation, resource-only abandoned-generator teardown, and accounting tests. | Suspension/finally/close/GC tests pass; no leaked frames or charges in the focused heap checks. |
| L3.4 Nested execution and resource limits | **Runtime foundation implemented:** nested resume chains, suspended count/depth limits, scheduler integration, and shared instruction budgets. | Budget, recursion, nesting, scheduler, resource-exhaustion, and source-integration tests pass in the JDK-only suite. |
| L3.5 Explicit V2 compiler path | **Source-to-VM path implemented:** generator-containing modules select V2 and use `YIELD_VALUE`; ordinary modules retain V1 output and saved data are not migrated automatically. | Golden V1 compatibility, V2 source-to-PBC-to-VM tests, malformed-bytecode tests, and explicit migration documentation are required and included. |
| L3.6 Checkpoint extension, if requested | Separate owner approval and checkpoint design. Define generator-aware checkpoint versioning and restoration; do not infer it from PBC V2. | Exact-identity restore, malformed-state rejection, no partial mutation, and V1 compatibility are still required. |

Generator expressions, `yield from`, send/throw channels, custom guest iterable
objects, and cross-module generator execution remain later, separately specified
features.

---

## 13. Owner decisions and remaining gates

The approved constraints applied by the runtime foundation are:

1. `YIELD_VALUE = 0x92` is reserved for V2 after the collision audit; scheduler
   `YIELD = 0x90` is unchanged.
2. Generator return values are initially restricted to `None`; a future
   `StopIteration.value` surface needs separate approval. The runtime guard is
   implemented, but static verifier proof remains pending.
3. Abandoned-generator GC cleanup never executes guest code.
4. The suspended-generator and nested-depth limits are 64 each and are enforced.
5. `close(iterator)` is the initial builtin API; `hasNext()` does not execute a
   generator speculatively.
6. Generators remain restricted to their current execution context until a
   module loader exists.

Remaining future gates are optional checkpoint extension, cross-module
execution, and stronger static verifier proofs. Checkpoint restoration and
cross-module execution are outside Stage 3 acceptance; static proof remains a
non-blocking hardening opportunity because the runtime rejects unsafe states and
fails closed. A future feature-bit allocation, non-`None` completion payload,
cross-module execution, or checkpoint restoration requires a separate owner
decision; none is inferred from the source-to-VM implementation.

The final Stage 3 audit added runtime hardening and regression coverage for five
boundary conditions: non-`None` returns cannot be hidden by `finally`, yields at
protected-region boundaries preserve normal cleanup, close at those boundaries
runs cleanup, caller stack-capacity failures cannot leave suspended generators,
and rejected close operations check limits before allocating `GeneratorExit`.
These changes preserve the approved language semantics and PBC formats; they do
not implement checkpoint restoration, a module loader, async generators, `yield
from`, send/throw channels, or generator expressions.
