# Language v2 — Security Model

> **Status:** L0 audit + L2.7 Phase A hardening + L2.8 adversarial validation
> + L3.0 generator design + L3.1 frontend/verifier foundation + the Stage 3
> generator runtime and source-to-VM path. The deterministic, capability-based,
> default-deny sandbox is **preserved**. V2 metadata and call binding receive
> pre-execution validation; unsupported checkpoint/module states fail closed.
> Source-compiled generator modules and verified-V2 generator resumes share the
> existing budgets and boundaries; compiler-wide emission for other features,
> cross-module execution, and checkpoint restoration remain gated. See
> [generators.md](generators.md). The Stage 4 OOP security design is
> **documentation only**; see [oop-runtime.md](oop-runtime.md) §9.

---

## 1. Security objectives

The Power Up! language must **never** gain unrestricted access to:

- the host filesystem,
- host processes,
- arbitrary host network connections,
- Java reflection,
- arbitrary Java objects,
- unrestricted host APIs,
- unsafe deserialization.

Any future host capability must be granted through an **explicit, audited
adapter**.

---

## 2. Audited boundaries (current implementation)

### 2.1 Default-deny VM boundary

- Guest values are first-class `Value` implementations; there is **no path**
  from a guest value to an arbitrary Java object.
- Host interaction happens only through explicit bridges:
  - `VmOutput` (print),
  - `VmDeviceBridge` (device API calls),
  - checkpoint codecs (validated deserialization).
- `VirtualMachine.createSession`/`execute` verify the PBC module **before**
  execution; malformed or unverified bytecode is rejected. V2 signature and
  call-descriptor validation is part of that gate, including stack effects and
  resource bounds.
- The centralized guest binder rejects duplicate, unknown, missing, and excess
  arguments without exposing host callables. Built-in/device adapters retain
  their explicit positional-only conventions and capability checks. L2.8 checks
  normalized argument limits before expansion copies or keyword-key validation.

### 2.2 Capability-based device access

- The `powerup.*` modules are reachable via the `powerup` builtin and
  `LOAD_ATTR`, but **every operation is capability-gated**
  (`runtime/device/DeviceApis.java`, `DeviceVmBridge`).
- **Capabilities:** `SYSTEM, TIME, ENERGY, MACHINE, SENSOR, ROBOT, NETWORK,
  STORAGE`. A device profile declares which are available; unavailable
  capabilities raise `PermissionError`/`ATTRIBUTE_CAPABILITY_UNAVAILABLE`.
- `IMPORT_MODULE` is unavailable; there is no arbitrary module import that could
  bypass the capability check.

### 2.3 Resource budgets (sandbox by limits)

Enforced per execution (`VmExecutionProfile` defaults):

| Budget | Default | Enforced by |
|---|---|---|
| Instructions | 100,000 | `VmExecutionContext.step()` |
| Call depth | 64 | `invokeClosure` |
| Operand stack | 256 | `OperandStack` / verifier |
| Memory (logical bytes) | 4,194,304 | `ResourceAccounting` |
| Collection elements | 1,000,000 | `ResourceAccounting` |
| Call arguments | 64 | `call` / `validateArguments` |
| Recursion (per function) | declared (≤64) | `invokeClosure` / generator resume checks |
| Suspended generators | 64 | `VmGeneratorRuntime` |
| Nested generator drivers | 64 | `VmGeneratorRuntime` |
| Exception nesting | 64 | `setupException` |

Scheduler adds per-cycle instruction/work budgets and task/queue limits
(`SchedulerProfile`). GC adds `maxObjects`/`maxMarkWork`.

### 2.4 Deserialization safety

- PBC decode + verify before execution; CRC32 integrity; canonical ordering;
  unknown sections/opcodes/versions rejected.
- Checkpoint and OS-package codecs validate structure and bounds; malformed
  input is rejected, never executed. Checkpoint version 1 remains V1-only for
  this phase; V2 sessions are refused with `CHECKPOINT_NOT_ELIGIBLE`, and foreign
  module calls are rejected rather than executed with the wrong module state.
- Dictionary keys are restricted to int/str/bool/None on restore
  (`ValueRuntime.restoreDictionaryContents`). Generator-containing V2 execution
  states are also refused rather than serialized with omitted frames, and the
  context requires generator drivers/suspended generators to be idle for checkpoint
  eligibility. The L2.8 adversarial evidence and remaining module/checkpoint
  boundaries are recorded in [pbc-v2-audit.md](pbc-v2-audit.md).

### 2.5 Host access restrictions

- No Java reflection from the guest.
- No host filesystem/process/network API is exposed as a guest builtin.
- The NeoForge integration (`integration/neoforge/`) is the **only** host
  adapter and sits outside the language core.

---

## 3. Rules for future host capabilities

Any new host capability (e.g. a new device API, file access, network) must:

1. Be declared as a `DeviceOperationDefinition` with an explicit `Capability`.
2. Be gated by the device profile; default to **denied**.
3. Declare cost, blocking, and checkpointability.
4. Map errors to catchable guest exceptions where appropriate
   (`mapDeviceErrorToGuestException`).
5. Never expose raw Java objects; translate to `Value`.
6. Be covered by security-boundary tests (positive + negative + limit).

---

## 4. Invariants to preserve

- Default-deny; capabilities are explicit and audited.
- Verification before execution; no unverified bytecode runs.
- Resource budgets are enforced and bounded.
- The language core never touches the host directly; all host access is via
  adapters.
- Deterministic execution (no host randomness or time leaks into guest
  semantics except through explicit, capability-gated APIs).

---

## 5. Generator security and runtime boundary

- Generators are guest `Value`/`IteratorValue` objects. Suspended frames,
  captured cells, closures, and module identity stay inside the managed VM
  boundary; no raw frame or host callable is exposed to guest code.
- Generator resumes share the owning context's instruction, memory, call-depth,
  recursion, and capability limits. The runtime enforces 64 suspended generators
  and 64 nested generator drivers before allocation/attachment; there is no
  unlimited-generator mode. Call-depth and recursion checks also precede
  allocation of the internal `GeneratorExit` used by `close()`.
- Yield transfer preflights the caller's operand-stack capacity before popping
  the value or detaching generator frames. A failed transfer cleans up the active
  driver and leaves no suspended generator or stale suspended-count entry.
- Non-`None` generator returns are hard `RUNTIME_ERROR` failures, not catchable
  guest control flow; they cannot be hidden by an ordinary handler or `finally`.
  Close at protected-region/finally boundaries preserves required cleanup and
  pending-action semantics.
- `ManagedHeap` cleanup callbacks perform resource-only teardown for unreachable
  generator and frame allocations. GC never executes guest `finally` suites or
  arbitrary guest code; explicit `close()` is the guest-cleanup operation.
- Generator yield is not scheduler cancellation or async task suspension. It
  preserves the existing deterministic budget and capability model, and
  `hasNext()` never executes a generator speculatively.
- Generator-containing V2 checkpoint states remain rejected with
  `CHECKPOINT_NOT_ELIGIBLE`; no suspended frame or generator state is silently
  omitted. V1 checkpoint behavior is unchanged. The verifier rejects V1
  `YIELD_VALUE`, module-function yield, and invalid stack/control flow; source-
  compiled generator modules and verified V2 fixtures execute through the same
  managed VM boundary. See [generators.md](generators.md) §§7–10 for the complete
  design and open gates.

---

## 6. Stage 4 OOP security (implemented invariants)

The implemented object model preserves the boundaries above:

- caller class, direct method owner, class frame, and super start class come
  only from verified metadata and closure/frame identity, never guest-controlled
  flags; direct methods must be lexically owned by their synthetic class body;
- object attribute instructions use validated names, while class-member
  initialization uses verified member IDs; raw slot writes, early class
  publication, scheduler yields in class frames, and fake contexts are rejected;
- class/instance/bound-method/super-proxy values remain managed guest values,
  with no Java reflection, raw host object, or unrestricted callable path;
- visibility is language encapsulation only and never grants a device
  capability; all `powerup.*` operations retain default-deny adapter checks;
- malformed signatures, property/equality shapes, inheritance references, and
  call descriptors fail verification before execution; constructor failures and
  escaped partially initialized objects produce guest errors, not host leaks;
- OOP/V2/suspended states remain checkpoint-ineligible until a separately
  versioned complete object-graph checkpoint design exists.

The implemented invariants and resource rules are in [oop-runtime.md](oop-runtime.md)
§9 and the adversarial matrix is in [oop-test-matrix.md](oop-test-matrix.md).
Cross-module execution and OOP checkpoint restoration remain unsupported.
