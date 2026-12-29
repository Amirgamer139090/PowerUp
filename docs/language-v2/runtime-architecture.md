# Language v2 — Runtime Architecture

> **Status:** L0 audit + L2.7 Phase A runtime foundation + L2.8 independent
> audit/hardening + L3.0 generator design + L3.1 frontend/verifier foundation +
> the Stage 3 generator runtime and source-to-VM V2 path. The custom stack VM and
> deterministic model are **preserved**. Generator-containing source modules and
> verified V2 fixtures execute lazy generators, frame suspension/resumption,
> `next`/`iter`/`close`, exception cleanup, GC ownership, scheduler pauses, and
> resource limits; ordinary source remains V1. Compiler-wide migration for other
> features, foreign-module execution, and V2 checkpoint restoration remain
> explicit limitations. See [generators.md](generators.md). The Stage 4 OOP
> runtime design is **documentation only**; see [oop-runtime.md](oop-runtime.md).

---

## 1. Audited architecture

The runtime is a **custom, JDK-only, stack-based VM** with a deterministic,
resource-bounded execution model. There is no CPython or JVM-object
serialization in the execution path.

### 1.1 Value model (`runtime/`)

- `Value` interface: `kind()`, `identity()`, `resourceBytes()`.
- `ValueKind`: `NONE, BOOL, INT, FLOAT, STRING, LIST, DICT, RANGE, ITERATOR,
  REFERENCE`.
- Concrete types: `NoneValue`, `BooleanValue`, `IntValue` (i64),
  `FloatValue` (f64), `StringValue`, `ListValue`, `DictValue` (insertion-ordered),
  `RangeValue`, `IteratorValue` (+ `ListIterator`/`DictIterator`/`StringIterator`/
  `RangeIterator`/`VmGenerator`), and `ReferenceValue` (closures, builtins, modules,
  device functions, exceptions).
- **Equality** (`Values.equal`) is value-based and **cycle-safe**; **identity**
  (`Values.identical`) is reference-based. Int/float equality is exact
  (`exactIntegerFloatEquals`).
- **Truthiness** (`Values.truthy`) defines the false set: `None`, `false`, `0`,
  `0.0`, `""`, empty list/dict.
- **Resource accounting** (`ResourceAccounting`) charges logical bytes per
  object (e.g. `INT_BYTES=16`, `LIST_HEADER_BYTES=24`, `REFERENCE_BYTES=8`).

### 1.2 Stack VM (`runtime/vm/`)

- `VirtualMachine` is a facade; the engine is `VmExecutionContext`.
- **Frames** (`VmFrame`): operand stack (`OperandStack`), locals array +
  initialization flags, cell array, exception-region stack, instruction pointer.
- **Calls:** `CALL` pushes a new frame; `RETURN` pops. V2 `CALL_V2` uses the
  same frame model after descriptor normalization and centralized binding.
  Depth capped by `maxCallDepth` (default 64); per-function recursion capped by
  a declared `recursionLimit`.
- **Closures:** `MAKE_FUNCTION` builds a `VmClosure` capturing a
  `VmCaptureEnvironment` (a chain of `VmCell` maps), its defining `VmModuleView`,
  and a dense default array. `LOAD_FREE` walks the capture chain by depth.
  Captured locals become heap cells.
- **Generators:** `VmGenerator` implements `IteratorValue` and owns a private
  invocation-frame stack. `VmGeneratorRuntime` attaches/detaches those frames for
  `next`, `for` iteration, and `close`, preserving locals, cells, exception
  regions, and pending actions. Suspended frames do not count as active recursion;
  resumes share the caller's execution budget and context.
- **Globals/builtins:** module-level `VmGlobal[]` and builtin slots; synthetic
  (undeclared) globals cannot be assigned (`storeGlobal` guard).
- **Incremental execution:** `runSlice(maxInstructions)` supports cooperative
  scheduling and checkpointing.

### 1.3 Exception model

- **Compile time:** `try` lowers to `SETUP_EXCEPT`/`SETUP_FINALLY` with an
  exception table (`PbcModule.ExceptionRecord`: protected range, handler,
  cleanup, exception name).
- **Runtime:** `VmExceptionRegion` tracks active regions per frame;
  `dispatchException` unwinds frames, runs `finally` regions, and matches
  handlers via `GuestExceptionType.matches()` (subclass-aware).
- **Hierarchy** (`GuestExceptionType`): `BaseException` → `Exception` →
  {`RuntimeError`, `TypeError`, `ValueError`, `NameError`→`UnboundLocalError`,
  `ZeroDivisionError`, `OverflowError`, `IndexError`, `KeyError`, `ImportError`,
  `PermissionError`, `MemoryError`, `RecursionError`, `StopIteration`}.
  `CancelledError` is a **non-ordinary** control exception (not catchable).
- **Pending actions:** `finally` regions can defer a pending `return`, `jump`,
  or `exception` and resume it at `END_FINALLY` — this correctly handles
  `return`/`break`/`continue` inside `try/finally`.

### 1.4 Garbage collection (`ManagedHeap`)

- **Mark-and-sweep** over registered allocations; roots come from a
  `RootProvider` (the VM context).
- **Bounded work:** `maxObjects` (default 1,000,000) and `maxMarkWork`
  (default 8,000,000); exceeding limits raises a collection failure rather than
  hanging the host.
- Frames, closures, environments, exception regions, and generators register
  reference sources so liveness is precise. Closure default values are included
  in mark traversal and logical memory accounting. Generator/frame cleanup
  callbacks perform resource-only teardown for unreachable allocations; GC never
  executes guest `finally` suites.

### 1.5 Scheduler (`runtime/scheduler/Scheduler.java`)

- **Cooperative, host-driven.** The host calls `advanceCycle()`; the scheduler
  runs each ready task for a quantum (`instructionsPerQuantum`, default 100)
  within per-cycle budgets (`maxInstructionsPerCycle`=10,000,
  `maxSchedulerWorkPerCycle`=100,000).
- **Task lifecycle:** `READY → RUNNING → READY/WAITING → terminal`
  (`COMPLETED`/`FAILED`/`CANCELLED`). `waitFor`/`waitUntil` set deadlines;
  `cancel` injects `CancelledError`.
- **Checkpoint/restore:** tasks can be serialized (`SchedulerCheckpoint`) and
  restored, preserving logical time and deadlines.
- **Limits:** `maxTasks`=64, ready/waiting queues bounded, metadata memory
  bounded (1 MB).

### 1.6 Device capability layer (`runtime/device/`)

- `DeviceVmBridge` exposes the `powerup.*` modules to the VM. Every operation
  is declared in `DeviceApis` with a `Capability`, cost, blocking flag, and
  checkpointability.
- **Capabilities:** `SYSTEM, TIME, ENERGY, MACHINE, SENSOR, ROBOT, NETWORK,
  STORAGE`. Access is gated per device profile.
- Device calls can request a **wait** (cooperative yield) via
  `isWaitPending()`.

---

## 2. Strengths to preserve

1. **Deterministic, bounded execution** — every budget is explicit and
   enforced; no unbounded loops or allocations.
2. **Precise GC with work limits** — safe for constrained devices.
3. **Correct exception/`finally` semantics** — including pending
   return/jump/exception.
4. **Lexical closures with cells** — matches the resolver's capture analysis.
5. **Cooperative scheduler with checkpointing** — enables pause/resume and
   persistence.
6. **Capability-gated host access** — default-deny.

## 3. Gaps and evolution guidance

| Gap | Guidance |
|---|---|
| ~~Collection opcodes unimplemented~~ | **Resolved in L1:** `BUILD_LIST`, `BUILD_DICT`, `GET_ITEM`, `SET_ITEM` are implemented in `VmExecutionContext.execute()` and emitted by the compiler. `APPEND_LIST`/`REMOVE_ITEM`/`GET_SLICE`/`BUILD_SLICE` remain deferred. |
| Generator source/checkpoint gates | **Source-to-VM path implemented:** generator-containing modules compile to V2 and execute lazy lifecycle, suspension/resumption, `next`/`iter`/`close`, exception/`finally` preservation, resource-only GC cleanup, scheduler pauses, and 64/64 limits. Ordinary source remains V1; V2 checkpoint restoration and cross-module execution remain unavailable. See [generators.md](generators.md). |
| Object model/checkpoint gates | **Stage 4 implemented for the approved subset:** managed object/class/bound-method/proxy values, class frames, GC roots, and method dispatch are in [oop-runtime.md](oop-runtime.md). Cross-module OOP and OOP checkpoint restoration remain deferred. |
| No source maps | Add a PBC v2 source-map section for debugger/diagnostics. |
| Scheduler is host-only | Expose task spawn/wait at the language level after generators stabilize. |
| Performance | `PbcVerifier` is cached (identity-keyed, bounded); consider caching compiled modules and interning constants. |

## 4. L2.7 PBC v2 runtime foundation

- `PbcDecoder`/`PbcEncoder` dispatch explicitly on format version and decode the
  mandatory V2 signature (`0x0100`) and call-descriptor (`0x0101`) sections with
  bounded records and canonical encoding.
- `PbcVerifier` validates signature ordering/flags/defaults/variadics and call
  descriptors before control-flow verification. `MAKE_FUNCTION` derives its
  default-consuming stack effect from the target signature; `CALL_V2` derives
  its effect from the descriptor.
- `VmArgumentBinder` is the single guest binding path for extended signatures.
  It handles required/optional/keyword-only/variadic parameters, dense defaults,
  explicit `None`, deterministic errors, and legacy/host adapters.
- `VmClosure` retains its defining module and default values for GC. The VM does
  not infer a callable's version from the caller.
- V1 behavior and checkpoint version 1 are preserved. V2 checkpoint sessions
  are refused with `CHECKPOINT_NOT_ELIGIBLE`; foreign-module calls are rejected
  with `MODULE_IMPORT_UNAVAILABLE` until a safe loader and per-module state
  design exists. Normal compiler output remains V1 except for explicitly
  versioned generator, advanced-function, and OOP V2 paths documented below.
- L2.8 verified cyclic defaults and GC at suspension points, and fixed partial
  capture-chain cleanup on failed closure construction. `CALL_V2` checks the
  complete normalized argument count before expansion copies or keyword-key
  validation. See [pbc-v2-audit.md](pbc-v2-audit.md) for the execution boundary
  and future module-loader state contract.

## 5. Non-goals for the runtime

- No preemptive threads in the guest.
- No JVM-object exposure to guest values (all guest values are first-class
  `Value` implementations).
- No replacement of the stack VM; evolve it.

---

## 6. Stage 3 generator runtime and source-to-VM path

- The frontend implements statement yield parsing/AST classification and V2-only
  `YIELD_VALUE = 0x92` decoding, stack verification, and derived generator IDs.
- The compiler emits V2 only for modules containing generator functions and lowers
  `yield`/`yield expression` to `YIELD_VALUE`; ordinary modules retain V1 output.
- `VmGenerator` implements the existing `IteratorValue` protocol. A generator call
  returns a lazy object; `next()` drives its private invocation-frame stack, while
  `iter(generator)` returns the same object. `hasNext()` only queries lifecycle
  state and never executes the body.
- The lifecycle is `CREATED`, `RUNNING`, `SUSPENDED`, `COMPLETED`, `FAILED`, and
  `CLOSED`. A yield transfers the popped value to the caller and preserves the
  remaining frames, locals, cells, exception regions, and pending actions.
- `close(iterator)` is implemented as a builtin. Closing a suspended generator
  injects non-ordinary `GeneratorExit` control flow so required `finally` regions
  run; GC abandonment uses resource-only cleanup and never executes guest code.
- Scheduler `YIELD` remains unchanged. Generator yield is separate from instruction-
  budget resets and asynchronous tasks; quantum pauses resume the attached session
  automatically without changing the generator to `SUSPENDED`.
- `VmGeneratorRuntime` enforces 64 suspended generators and 64 nested drivers.
  Suspended frames are deactivated for active-recursion accounting and reactivated
  on resume. The complete JDK-only suite passes 924 tests, including 27 focused
  generator runtime tests and 19 source-to-VM integration tests.
- **Remaining gates:** V2 checkpoint restoration and cross-module execution remain
  unavailable; unrelated compiler-wide V2 emission remains deferred after the
  generator, advanced-function, and OOP paths. The verifier does not yet
  statically prove every generator return is `None`; the runtime rejects
  violations with `RUNTIME_ERROR`.

## 7. Stage 4 OOP runtime (implemented subset)

[oop-runtime.md](oop-runtime.md) documents the implemented class/instance/
bound-method/super-proxy values, verified class-definition frames, fixed
instance layouts, centralized receiver binding, GC roots/accounting, and
checkpoint refusal. OOP source programs use the approved V2 language minor and
metadata; ordinary programs retain V1 behavior. Constructors publish only fully
initialized objects, failed/escaped objects are rejected, and cyclic managed
object graphs are covered by GC tests.

User-module loading, cross-module OOP execution, multiple inheritance/C3,
dynamic attributes, and OOP object-graph checkpoint restoration remain deferred.
V2 checkpoint attempts fail explicitly with `CHECKPOINT_NOT_ELIGIBLE`.
