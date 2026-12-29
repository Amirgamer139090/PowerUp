# Power Up! security model

> **Status:** the language front end, runtime value foundation, PBC codec/verifier, bounded VM, incremental sessions, cooperative scheduler, bounded managed heap, persistent storage, checkpoint/restore, host-side device capability layer, guest-language device access, the Stage 10 synchronous confined `powerup.file` API, and the Stage 11 package manager/read-only `powerup.package` API are implemented and JDK-only. NeoForge device adapters beyond the computer block entity remain deferred.

## 1. Trust boundaries

```text
untrusted source or PBC
    -> lexer/parser/validator and decoded-PBC verifier (implemented)
    -> bounded VM and incremental sessions (implemented for the supported subset)
    -> cooperative scheduler (implemented, host-driven)
    -> bounded storage and checkpoint restore (implemented, host-driven)
    -> host-side device capability layer (implemented)
    -> NeoForge device adapters (planned)
    -> Minecraft and host services
```

Source code, bytecode, persistent data, and device events are untrusted inputs. The VM, capability layer, and adapters are separate trust boundaries; compromising one must not implicitly grant access to the next.

## 2. Sandbox invariants

The runtime must enforce these invariants:

- No CPython interpreter or embedded Python host is used.
- Programs have no arbitrary Java access, reflection-based execution, host process execution, or unrestricted host filesystem/network access.
- The VM never directly invokes Minecraft internals. All platform access goes through explicit, capability-checked adapters.
- Imports use only the allow-list registry and device profile. Importing a module does not grant unauthorized capabilities.
- Package archives are untrusted input. Archive paths, manifests, hashes, dependency graphs, export collisions, and resource limits are validated before a committed database is published; installation never executes package code.
- Device APIs are accessed only through the contract in the [device API contract](device-api-contract.md).
- Instruction, memory, storage, and device resource limits apply independently to programs and devices.
- Hard instruction, memory, and security enforcement failures cannot be bypassed by catching exceptions.
- Persistent data uses explicit versioned formats, never Java native object serialization.
- Storage I/O is bounded and host-driven. Stage 10 file operations are synchronous and bounded; future asynchronous Minecraft tick integration must not block the tick-critical path.
- In-game storage quotas are simulated device resources and do not automatically allocate equal host files or RAM buffers.
- Recovery never blindly replays an in-flight or non-idempotent device side effect.

## 3. Input and bytecode safety

The lexer, parser, immutable AST, contextual validator, decoded-PBC verifier, bounded VM, incremental sessions, scheduler, and supported guest-exception runtime are implemented stages. The verifier validates PBC metadata, references, stack effects, control-flow targets, exception ranges, closure metadata, and resource declarations before admission. Every public VM execution entry point, including `createSession`, performs that verification before creating an execution context and preserves verifier diagnostics on rejection. Scheduler registration uses the verified session factory, so invalid modules cannot execute. The VM accepts only an in-memory `PbcModule`; `PbcCodec` performs bounded file decoding and footer/CRC validation before verification, and runtime capability checks remain a separate default-deny responsibility. The `powerup` builtin module namespace is resolved by the VM through a `VmDeviceBridge` that delegates to the executing task's `DeviceExecutionContext`. `LOAD_ATTR` on non-module values remains default-denied; no opcode exposes Java reflection, host objects, process execution, filesystem, or networking.

Invalid source or bytecode produces controlled diagnostics and is not executed. Malformed persistent data is rejected during loading; it is not deserialized into arbitrary Java objects.

## 4. Capability and adapter safety

Capabilities are default-deny and tied to a device profile. The implemented host-side `DeviceExecutionContext` validates program grants, per-device restrictions, device exposure, API versions, arguments, results, quotas, and operation costs at every call. Adapters are explicit host interfaces; no guest import or retained handle can bypass revocation. Guest values are deeply filtered so host references cannot cross the binding boundary.

A future program-visible blocking operation must be mediated asynchronously and enter the scheduler's waiting state without blocking the Minecraft tick-critical thread or providing an unrestricted host I/O channel. The current scheduler supports host-supplied logical deadlines and synchronous, bounded device operations. `powerup.file` is confined to each program's virtual `/data` subtree, requires `Capability.STORAGE`, uses opaque task-local handles, and never exposes host paths or Java file objects. Open handles block checkpoints and are closed on termination, release, revocation, and host shutdown. `powerup.package` is read-only, requires the same storage capability, exposes only bounded metadata/verification results, and has no guest mutation operations; installation and source configuration remain host-authorized.

## 5. Resource and failure safety

The bounded VM, scheduler, and managed heap enforce hard limits independently of user exception handlers. The scheduler bounds task admission, ready/waiting counts, instruction quanta, cycle work, logical time, and scheduler metadata; each task has an isolated VM profile and heap. The heap uses bounded iterative marking, explicit roots and reference sources, and safe-point collection without reflection, filesystem, network, process, or host-object access. Collector failures remain host-side structured failures and cannot be caught as guest exceptions. Ordinary program exceptions and cancellation are isolated to the failing or cancelled task; hard security or resource failures follow the controlled non-catchable path. Other tasks are not intentionally terminated by one task's ordinary exception.

Memory pressure and storage pressure follow the ordered contracts in the [memory management](memory-management.md) and [storage specification](storage-specification.md). Checkpoints are taken only at safe points, and incomplete writes are recovered to the last valid generation.

## 6. Determinism and external events

The sandbox is deterministic for a fixed initial state, event sequence, capability results, scheduler calls, and configuration. Ready-queue order, quantum consumption, logical wakeups, cancellation, diagnostics, and GC outcomes are deterministic for identical inputs. Minecraft events, other mods, wall-clock time, and asynchronous host services are external influences. They must be represented explicitly and must not be hidden behind unrestricted host access; deterministic world outcomes are not promised when those influences vary.

## 7. Required future security work

The codec/verifier, bounded VM, incremental sessions, scheduler, managed heap, storage backend, persistent-data codec, and checkpoint/restore APIs have unit coverage for invalid PBC rejection, explicit unsupported-instruction/feature results, resource limits, closures, guest-exception isolation, `finally`, pending-state suspension, voluntary `YIELD`, deterministic scheduling, logical deadlines, cancellation, task isolation, cyclic graphs, root retention, bounded collection, canonical codec round trips, malformed storage records, atomic recovery, checkpoint corruption, and module/profile compatibility. Host-side capability-denial and binding tests are implemented. Real adapter audits beyond the computer/test adapters, asynchronous I/O bounds, binary file buffers, and recovery without duplicate device side effects remain deferred. Guest file path, capability, quota, symlink, generation-conflict, lifecycle, and failure-injection behavior is covered by the runtime tests.
