# OS ecosystem implementation roadmap

> **Status: OS-1 storage, OS-2 restricted firmware execution, OS-3 boot catalog and guest bootloader,
> OS-4 kernel ABI and process model, and OS-5 logical volumes and release packages implemented (with
> documented limitations).** This is an OS architecture roadmap, not a new language roadmap stage and
> not authorization to implement. OS-6 and later milestones have not started. Stage 8 remains the last
> completed Ultimate Computer System stage; no Stage 9 is created.

## 1. Dependency order

The roadmap is ordered by technical dependencies, not by feature attractiveness. A milestone may
start only after its prerequisite contracts and tests are accepted.

| Milestone | Dependency | Deliverable | Acceptance criteria | Readiness |
| --- | --- | --- | --- | --- |
| OS-0: Contract freeze | This architecture review | Versioned terminology, identity, capability, storage and recovery contracts; ADRs A–L | Every proposed API is labeled; existing API names are verified; unresolved decisions have owners and trade-offs | **COMPLETE** (this mission) |
| OS-1: Firmware region and recovery records | OS-0; hardware/platform metadata review | Dedicated motherboard-bound firmware backend, image codec, primary/custom/recovery slots | Strict codecs, quotas, atomic active descriptor, corruption tests and independent recovery fixture pass | **COMPLETE WITH LIMITATIONS** (storage only; recovery write-once) |
| OS-2: Restricted firmware runner | OS-1; canonical runtime/profile review | Firmware execution profile and host bootstrap for PIOS/custom PBC | Real source-to-VM firmware tests; default-deny API; no second VM/scheduler; stale profile rejection | **COMPLETE** |
| OS-3: Boot catalog and bootloader | OS-2; volume/catalog design | Boot catalog, multi-entry selection, loader handoff and recovery states | Default/priority/manual/timeout/recovery selection, invalid catalog/image tests and M26 regression pass | **COMPLETE WITH LIMITATIONS** (catalog, guest bootloader, handoff, OS-3 state machine; OS loader/kernel and OS-5 volumes deferred) |
| OS-4: Kernel ABI and process model | OS-3; scheduler/process contract review | Power Up! kernel contract, process identities, memory/syscall bridge | Real kernel source executes on canonical VM; process/memory/GC/isolation tests pass; no live-object persistence | **COMPLETE WITH LIMITATIONS** (guest kernel, Kernel ABI v1, canonical process model, restricted profile, KPR1 persistence, KERNEL_INIT; suspend/resume, per-process hard memory accounting, OS loader execution deferred) |
| OS-5: Volumes and release packages | OS-1, OS-3; package-format decision | Volume catalog/routing, versioned OS release manifest, transactional installation | Multi-volume/multi-OS tests, interrupted install/update recovery, package compatibility and quota tests pass | **COMPLETE WITH LIMITATIONS** (logical volumes, VLC1/INS1/PUPR codecs, generation-checked persistence, mount/access contract, staged installation with rollback/reconcile, boot adapter; no partition tables, POSIX filesystem, or publisher signatures) |
| OS-6: Driver system | OS-4, OS-5; binding/capability decision | Standard/custom/advanced driver manifests, lifecycle, discovery and quarantine | Lifecycle atomicity, custom capability binding, malicious driver, dependency and failure-isolation tests pass | **BLOCKED** (ADR-H binding extension) |
| OS-7: Default headless reference OS | OS-4, OS-5, OS-6 | Power Up! kernel, process/memory/filesystem/device/service/security managers, shell and package services | Default OS is guest Power Up! code; headless boot and service tests pass; no Java-only guest OS | BLOCKED (needs OS-6) |
| OS-8: Platform and multi-OS validation | OS-7 | Desktop/laptop/server/MCU/embedded fixtures and multi-boot validation | All platform families execute through the same runtime; compatibility/unknown metadata and recovery tests pass | BLOCKED (needs OS-7) |
| GUI-1: Optional graphical layer | OS-7 and a separately approved display/input/rendering design | Isolated display server, window manager, input and rendering driver contracts | Explicitly optional; headless fallback, GUI isolation and no server-tick monopolization tests pass | BLOCKED (needs OS-7 + separate approval) |

GUI-1 is not part of the initial headless OS and must not be inferred from OS-7/OS-8 completion.

## 2. Cross-cutting test requirements

Every milestone needs deterministic tests at the appropriate level:

| Test level | Required coverage |
| --- | --- |
| Codec/unit | Strict UTF-8, versions, bounds, duplicate IDs, invalid enums, CRC/hash mismatch, truncation, oversized input and trailing data |
| Domain | Identity separation, immutable snapshots, validation outcomes, atomic state transitions and deterministic diagnostics |
| Runtime integration | Real source → AST → compiler → PBC → verifier → scheduler → VM → host API paths; no mocks when the real pipeline is available |
| Security | Capability spoofing, path traversal, cross-process/computer/owner isolation, malicious packages and server authority |
| Persistence | Round trips, corrupt records, unresolved references, reload, server-world isolation and crash recovery |
| Platform | Desktop, laptop, server single/multi-socket, microcontroller and embedded capability/resource outcomes |
| Recovery | Firmware/POST/bootloader/kernel/driver/OOM/storage/power/thermal/hardware-change failure paths |
| Regression | Existing language, VM, scheduler, hardware, compatibility, manufacturing, engineering, desktop, peripheral and Stage 8 suites |

## 3. Technical risks and mitigations

| Risk | Impact | Mitigation / required decision |
| --- | --- | --- |
| Fixed `Capability` enum and `DeviceModules` | Custom drivers cannot be invoked merely by declaring metadata | Design a versioned, host-authorized binding extension; reject unknown operations until then |
| No firmware-storage hardware metadata | Firmware cannot be safely separated from OS disk | Add typed platform/model metadata or a documented logical firmware-region binding; preserve existing hardware registry |
| `StorageIdentifier` namespace restriction | A new firmware namespace would break compatibility | OS-1 uses a dedicated backend with implemented `data/firmware/...` record keys in the existing `data` namespace; any future namespace change requires a reviewed migration |
| Single-active M26 OS slot model | Multi-boot requires new catalog semantics | Preserve M26 v1 records through an adapter/migration; use a separate generation-checked boot catalog |
| Package manifest strictness | OS metadata cannot be added as unknown JSON fields | Use an explicit backward-compatible manifest version; never silently ignore unknown fields |
| Scheduler has no priority API | OS priorities cannot be hard-enforced in guest code | Start with round-robin/budgets or review a canonical scheduler extension; never create a parallel scheduler |
| Module unloading is not a general runtime feature | Driver replacement may retain objects/references | Define safe module ownership and unload boundaries before dynamic drivers; reject unsafe unload |
| No display/input/rendering implementation | GUI cannot be promised | Keep initial OS headless and treat GUI as a separate later milestone |
| NeoForge artifact infrastructure | Local full build may fail before Java compilation | Report `:createMinecraftArtifacts`/Vineflower separately; use adapter compilation and exact-commit CI evidence |
| Recovery trust | A recovery mechanism could itself become a host escape | Recovery code is guest PBC with narrow APIs; emergency reflash is owner/server-authorized and data-preserving |

## 4. Frozen decisions and unresolved decisions

The Architecture Decision Records (ADRs) in [decisions.md](decisions.md) are the authoritative freeze
for OS-0. The table below summarizes status; the ADRs contain full problem statements, alternatives,
and prerequisites.

| Decision | ADR | Status | Prerequisite to resolve |
| --- | --- | --- | --- |
| Execution and trust architecture | ADR-A | ACCEPTED | — |
| Firmware storage and identity | ADR-B | ACCEPTED | — |
| PIOS and restricted firmware execution | ADR-C | ACCEPTED | — (OS-2 implemented) |
| Independent recovery architecture | ADR-D | ACCEPTED | Pinned PIOS resource + server reflash path (future) |
| Boot chain and state machine | ADR-E | ACCEPTED | — |
| Multi-boot and storage | ADR-F | ACCEPTED | Package manifest extension design (future) |
| Kernel, processes, and scheduler | ADR-G | ACCEPTED | — (priority scheduling sub-decision DEFERRED: canonical scheduler extension design) |
| Driver architecture | ADR-H | **DEFERRED** | Versioned host-authorized device binding extension design |
| Permissions and capabilities | ADR-I | ACCEPTED | — |
| Lazy loading and memory | ADR-J | ACCEPTED | — |
| Platform compatibility | ADR-K | ACCEPTED | — |
| GUI boundary | ADR-L | ACCEPTED | Separate GUI-1 design approval |

Implementation readiness per milestone is tracked in
[implementation-readiness.md](implementation-readiness.md). OS-6 (Driver system) is blocked on ADR-H;
OS-7, OS-8, and GUI-1 are downstream of OS-6.

## 5. Required validation gates before any implementation milestone

- Architecture review approves the relevant contract and unresolved decisions.
- Focused tests exercise actual behavior, not just object construction.
- The complete available JDK-only regression suite passes with exact totals reported.
- Standalone build/execution is run where applicable.
- NeoForge adapter compilation is reported separately from the full Gradle build.
- The full NeoForge Gradle build is attempted and any known Vineflower/NeoForm infrastructure failure
  is reported accurately, not represented as a Java compilation failure or a successful build.
- Exact-commit CI, commit signature, remote HEAD, clean tree and PR #2 state are verified for any
  future delivery.

## 6. Approval boundary

This document is a foundation for a future approved implementation mission. It does not implement
PIOS, a bootloader, a kernel, drivers, an OS, a GUI, or any production runtime feature. Implementation
requires explicit user approval and a new scoped mission; it must not create Stage 9 or alter the
completed language roadmap.
