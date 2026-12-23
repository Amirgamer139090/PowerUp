# Language v2 — Security Model

> **Status:** L0 audit + L2.7 Phase A hardening + L2.8 adversarial validation.
> The deterministic, capability-based, default-deny sandbox is **preserved**.
> V2 metadata and call binding receive pre-execution validation and resource
> boundaries; unsupported checkpoint/module states fail closed.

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
| Recursion (per function) | declared (≤64) | `invokeClosure` |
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
  (`ValueRuntime.restoreDictionaryContents`). The L2.8 adversarial evidence and
  remaining module/checkpoint boundaries are recorded in
  [pbc-v2-audit.md](pbc-v2-audit.md).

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
