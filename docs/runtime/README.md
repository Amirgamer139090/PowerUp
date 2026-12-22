# Power Up! runtime documentation

> **Status:** the JDK-only runtime value foundation, supported-subset AST-to-PBC compiler, canonical PBC codec and decoded-module verifier, bounded VM with incremental sessions, host-driven cooperative scheduler, bounded managed heap, persistent storage, checkpoint/restore, and host-side device capability layer are implemented, including the supported guest-exception, `finally`, suspension, and cancellation subset. The NeoForge computer integration (hardware profiles, persistent computer runtime, server-tick scheduling, energy, and NBT storage) is also implemented at the contract level; see the [NeoForge integration guide](../integration/neoforge.md). Guest device binding and other real device APIs remain deferred. The [language specification](../language-specification.md) explains conformance labels and links to the current front end.

Each document is the authoritative source for its contract. Other documents cross-reference it instead of repeating the full contract.

- [Value model](value-model.md) — implemented primitive values, collections, strings, ranges, iterators, equality, identity, truthiness, logical accounting, and supported-subset VM operators.
- [Name resolution](name-resolution.md) — implemented compile-time scopes, bindings, references, capture metadata, and bounded-VM closure/cell behavior.
- [Execution semantics](execution-semantics.md) — implemented bounded VM API, incremental sessions, frames, calls, returns, closures, built-ins, control flow, resource limits, and cooperative execution.
- [Exception model](exception-model.md) — implemented hierarchy, source-ordered matching, unwinding, `finally`, pending-state suspension, non-ordinary cancellation, and host-failure isolation.
- [Bytecode specification](bytecode-specification.md) — specified PBC v1.0 binary layout, opcode and stack semantics, function/closure metadata, supported-subset compiler and VM, implemented canonical codec and decoded-module verifier, limits, integrity, and conceptual examples.
- [Memory management](memory-management.md) — implemented logical accounting, managed heap ownership, root discovery, bounded mark-and-sweep collection, safe points, scheduler root retention, and memory-pressure behavior.
- [Storage specification](storage-specification.md) — implemented PBC/persistent-data/checkpoint formats, atomic writes, quotas, recovery, and the NeoForge computer NBT storage backend.
- [Virtual filesystem and shell](virtual-filesystem.md) — implemented M24 computer-isolated virtual paths, records, quotas, PBC program files, server-authoritative shell commands, and terminal integration.
- [In-game source editor](source-editor.md) — implemented M25 `.pys` source files, bounded editing, lexer-backed highlighting, staged diagnostics, verified PBC publication, secure networking, and terminal execution integration.
- [Replaceable operating system](operating-system.md) — implemented M26 OS manifests/packages, deterministic boot and recovery, atomic slot replacement, system services, and server-side OS shell integration using the existing VM.
- [Scheduler specification](scheduler-specification.md) — implemented task states, incremental sessions, round-robin execution, budgets, logical waiting, cancellation, checkpoint/restore, and bounded NeoForge server-tick integration.
- [Device API contract](device-api-contract.md) — implemented host-side module/operation registry, default-deny capabilities, adapter interfaces, test adapter, quotas, device checkpoint/restore, and the NeoForge computer adapter; guest binding and other real devices are deferred.
- [Security model](security-model.md) — sandbox invariants and host/Minecraft trust boundaries.
