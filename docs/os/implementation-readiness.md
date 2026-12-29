# OS Implementation Readiness

> **Status: OS-0 contract freeze with OS-1 storage, OS-2 execution, OS-3 boot catalog/guest bootloader,
> OS-4 kernel ABI/process model, and OS-5 volumes/release packages implementation status.** This document
> assesses readiness for each roadmap milestone based on the frozen ADRs in [decisions.md](decisions.md)
> and the authoritative contracts in [contracts.md](contracts.md). It does not authorize implementation.
> OS-1 implements storage; OS-2 implements restricted firmware execution; OS-3 implements the boot
> catalog, real guest bootloader, selection policy, validated handoff, and the OS-3 boot state machine;
> OS-4 implements the real guest kernel, Kernel ABI v1, canonical process model, restricted execution
> profile, KPR1 metadata persistence, strong handoff revalidation, and the KERNEL_INIT boot state; OS-5
> implements logical volumes, the volume catalog and mount/access contract, OS release packages, and
> the staged installation lifecycle with boot integration (all with documented limitations).

## 1. Readiness summary

| Milestone | Depends on | ADR status | Readiness | Blocking prerequisite |
| --- | --- | --- | --- | --- |
| OS-0: Contract freeze | This review | All | **COMPLETE** (this mission) | — |
| OS-1: Firmware region and recovery records | OS-0 | ADR-B ACCEPTED | **COMPLETE WITH LIMITATIONS** (storage only) | Firmware execution and recovery execution remain deferred |
| OS-2: Restricted firmware runner | OS-1 | ADR-C ACCEPTED | **COMPLETE** | Recovery execution remains deferred |
| OS-3: Boot catalog and bootloader | OS-2 | ADR-E, ADR-F ACCEPTED | **COMPLETE WITH LIMITATIONS** (OS loader/kernel and OS-5 volumes deferred) | OS loader content routing (OS-5) for production content sources |
| OS-4: Kernel ABI and process model | OS-3 | ADR-G ACCEPTED | **COMPLETE WITH LIMITATIONS** (guest kernel, Kernel ABI v1, process model, restricted profile, KPR1 persistence, KERNEL_INIT; suspend/resume, per-process hard memory accounting, and OS loader execution deferred) | OS loader content routing (OS-5) for production content sources |
| OS-5: Volumes and release packages | OS-1, OS-3 | ADR-F ACCEPTED | **COMPLETE WITH LIMITATIONS** (logical volumes, VLC1/INS1/PUPR codecs, generation-checked persistence, mount/access contract, staged installation with rollback/reconcile, boot adapter; no partition tables, POSIX filesystem, or publisher signatures) | OS-6 driver binding (ADR-H) for production driver volumes |
| OS-6: Driver system | OS-4, OS-5 | ADR-H **DEFERRED** | **BLOCKED** | Versioned host-authorized device binding extension design |
| OS-7: Default headless reference OS | OS-4, OS-5, OS-6 | ADR-G, ADR-I, ADR-J ACCEPTED | **BLOCKED** | OS-6 completion (driver system) |
| OS-8: Platform and multi-OS validation | OS-7 | ADR-K ACCEPTED | **BLOCKED** | OS-7 completion |
| GUI-1: Optional graphical layer | OS-7 | ADR-L ACCEPTED | **BLOCKED** | OS-7 + separate GUI design approval |

## 2. Accepted decisions (frozen)

| ADR | Decision | Implementation impact |
| --- | --- | --- |
| ADR-A | Single canonical execution pipeline; host is root of trust | All milestones reuse existing VM/scheduler/compiler; no new runtime |
| ADR-B | Dedicated motherboard-bound firmware backend with `data/firmware/...` paths | **OS-1 implemented:** storage, image identity, integrity, atomic selection, recovery protection, and persistence; execution remains proposed |
| ADR-C | PIOS as guest program with narrowed `RuntimeHardwareProfile`; default-deny API | **OS-2 implemented:** `FirmwareExecutionProfile`, `FirmwareExecutionCoordinator`, PIOS guest program, host-controlled lifecycle |
| ADR-D | Two-level independent recovery (recovery firmware + emergency reflash) | OS-1/OS-2 include recovery records and paths |
| ADR-E | Boot state machine mapped to existing lifecycle states; M26 preserved | **OS-3 implemented:** boot catalog, guest bootloader selection, validated handoff, OS-3 state machine, M26 coexistence adapter |
| ADR-F | Logical volume catalog over existing `StorageBackend`; package manifest extension | **OS-5 implemented:** logical volumes over existing backends, strict VLC1/INS1/PUPR codecs, generation-checked persistence, mount/access contract, staged installation with rollback/reconcile, and boot catalog adapter; OS-3 boot catalog persistence unchanged |
| ADR-G | Process ID = scheduler task ID; round-robin; no priority preemption | **OS-4 implemented:** `ProcessId` equals the canonical scheduler task ID; atomic creation; terminal-preserving reconciliation; suspend/resume explicitly unsupported; round-robin only |
| ADR-I | Host capabilities > OS permissions > principal assertions; deny-by-default | OS-4/OS-7 security model is frozen |
| ADR-J | Six-state lazy loading model; Stage 8 RAM accounting authoritative | OS-4/OS-5 memory model is frozen |
| ADR-K | Platform capability profiles evaluated against existing metadata | OS-8 compatibility evaluation is frozen |
| ADR-L | Headless initial OS; GUI as separate future layer | GUI-1 remains optional and separately approved |

## 3. Deferred decisions and prerequisites

| ADR / sub-decision | Status | Exact prerequisite to resolve | Blocks |
| --- | --- | --- | --- |
| ADR-H: Driver binding authorization | **DEFERRED** | Design and review of a versioned, host-authorized device binding extension that preserves `DeviceOperationDefinition` validation while allowing custom driver operations. Must resolve: operation versioning, capability mapping for new typed capabilities, adapter implementation ownership, backward compatibility with existing bindings. | OS-6 (Driver system), OS-7 (reference OS includes driver manager) |
| ADR-G: Priority scheduling | **DEFERRED (sub-decision)** | Design of a canonical `Scheduler` extension defining ordering, starvation prevention, and resource accounting for priority scheduling. Current round-robin model remains authoritative. | None (priority is advisory-only; OS-4 proceeds without hard priorities) |

## 4. Existing infrastructure gaps (verified)

These gaps affect implementation planning but do not block the frozen architecture:

| Gap | Evidence | Impact | Mitigation in frozen design |
| --- | --- | --- | --- |
| No firmware-storage hardware subtype | `HardwareSubtype` enum has no firmware entry | Firmware capacity/endurance cannot come from hardware metadata today | ADR-B: logical region bound to motherboard instance ID; typed metadata extension optional |
| `StorageIdentifier` namespace restriction | Accepts only `program`, `data`, `checkpoint` | Cannot add a `firmware` namespace without codec migration | ADR-B: dedicated backend with `data/firmware/...` paths in existing `data` namespace |
| Fixed device binding registry | `DeviceBindingRegistry.standard()` registers only `DeviceApis.operations()`; rejects unknown operations | Custom driver operations cannot be invoked from a manifest alone | ADR-H DEFERRED: binding extension design is the prerequisite |
| Fixed `Capability` enum | Exactly 8 values: `SYSTEM`, `TIME`, `ENERGY`, `MACHINE`, `SENSOR`, `ROBOT`, `NETWORK`, `STORAGE` | New typed capabilities require host binding, not just manifest text | ADR-I: `CapabilityId` mapping is proposed; host authorization required |
| No priority scheduler API | `Scheduler` uses round-robin (`readyQueue.pollFirst()`), no priority preemption | OS priorities cannot be hard-enforced in guest code | ADR-G: priorities advisory-only; canonical extension deferred |
| No mount/partition model | `StorageDeviceRouter` routes by path patterns; no mount table | Volume/mount semantics must be logical metadata | ADR-F: volume catalog over existing backends |
| No dynamic driver lifecycle | No driver install/load/unload services exist | Driver system requires new services | ADR-H: lifecycle frozen; blocked on binding extension |
| No display/input/rendering | No guest GUI API; peripheral metadata only | GUI cannot be implemented or promised | ADR-L: headless first; GUI-1 separate |
| No pinned PIOS resource | No default firmware game resource exists | PIOS cannot ship until a resource is created | ADR-C: future prerequisite for OS-2 |
| No signing infrastructure | CRC/SHA-256 only; no keys/certificates | Distribution authenticity is limited to integrity | ADR-D: signature scheme is a future decision |

## 5. Dependency chain to OS-7 (default reference OS)

```text
OS-0 (this mission) — COMPLETE
  └── OS-1: Firmware region and recovery records — COMPLETE WITH LIMITATIONS (storage only)
        └── OS-2: Restricted firmware runner — COMPLETE
              └── OS-3: Boot catalog and bootloader — COMPLETE WITH LIMITATIONS (ADR-E, ADR-F)
                    └── OS-4: Kernel ABI and process model — COMPLETE WITH LIMITATIONS (ADR-G)
                          ├── OS-5: Volumes and release packages — COMPLETE WITH LIMITATIONS (ADR-F)
                          │     └── OS-6: Driver system — BLOCKED (ADR-H binding extension)
                          │           └── OS-7: Default headless reference OS — BLOCKED (needs OS-6)
                          └── OS-8: Platform validation — BLOCKED (needs OS-7)
                                └── GUI-1: Optional GUI — BLOCKED (needs OS-7 + separate approval)
```

**Critical path:** OS-1 → OS-2 → OS-3 → OS-4 → OS-5 → OS-6 → OS-7.
**Single blocking decision:** ADR-H (driver binding extension) gates OS-6 and therefore OS-7.

## 6. Milestone acceptance criteria (from roadmap)

Each milestone requires: approved contract, focused behavioral tests, full JDK-only regression suite
with exact totals, standalone build/execution where applicable, NeoForge adapter compilation reported
separately, full Gradle build attempt with infrastructure failures reported accurately, and exact-commit
CI/signature/remote/PR verification.

## 7. Readiness assessment

**READY WITH DOCUMENTED DEFERMENTS.**

Eleven of twelve ADRs are ACCEPTED and frozen. OS-1 firmware storage is implemented with documented
limitations: recovery images are write-once, primary history is capped at two installations without a
primary-removal operation. OS-2 restricted firmware execution is implemented: `FirmwareExecutionProfile`,
PIOS guest program, `FirmwareExecutionCoordinator`, and host-controlled lifecycle are in place.
OS-6 (Driver system) and everything downstream (OS-7, OS-8, GUI-1) remain blocked on ADR-H, the
versioned host-authorized device binding extension. The priority scheduling sub-decision (ADR-G) is
deferred but non-blocking because priorities are advisory-only in the frozen design.

OS-3 is implemented with documented limitations: the boot catalog domain/codec, generation-checked
persistence, the real Power Up! guest bootloader with deterministic selection policy, the restricted
execution profile, the validated handoff contract, and the OS-3 boot state machine are in place. The OS
loader, full OS-5 volume routing, and recovery firmware execution remain deferred.

OS-4 is implemented with documented limitations: the real Power Up! guest kernel (`kernel.pu`), the
versioned Kernel ABI v1, the canonical-scheduler process model (`ProcessId` = scheduler task ID), the
restricted default-deny kernel profile, strong OS-3 handoff revalidation, generation-checked KPR1
metadata persistence, and the KERNEL_INIT boot state are in place. The kernel image carries only
authoritative PBC bytes; the executed module is always the one decoded and verified from those exact
bytes at startup (no independently supplied module object). Suspend/resume, independent per-process
hard memory accounting, OS loader execution, services, drivers, IPC, shell, GUI, and priority scheduling
remain deferred.

OS-5 is implemented with documented limitations: logical volumes over existing `StorageBackend`
instances with the strict `VLC1` volume catalog codec and generation-checked persistence, the
mount/access contract with authorization, path confinement, read-only enforcement, and stale-generation
rejection, OS release packages reusing the existing `PackageId`/`SemanticVersion`/archive-entry model
with the strict `PUPR` codec and host-side hardware/ABI/PBC validation, the strict `INS1` installation
catalog, and the staged installation protocol with atomic commit, rollback, upgrade preservation,
`reconcile()` recovery, and the `OsBootCatalogAdapter` boot integration. No partition tables, POSIX
filesystem, publisher signatures, or live-object swapping are claimed. OS-6 (Driver system) and
everything downstream (OS-7, OS-8, GUI-1) remain blocked on ADR-H, the versioned host-authorized device
binding extension. This document authorizes nothing.
