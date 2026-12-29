# Power Up! memory management

> **Status:** logical resource accounting, a bounded managed heap, deterministic mark-and-sweep collection, incremental VM sessions, the cooperative scheduler, persistent storage, and checkpoint/restore are implemented in `dev.powerup.runtime`, `dev.powerup.runtime.vm`, `dev.powerup.runtime.scheduler`, `dev.powerup.runtime.storage`, and `dev.powerup.runtime.device`. Collection runs at VM instruction safe points and between scheduler cycles. Disk swapping and real device-wide resource enforcement remain planned; per-task device quotas are implemented.

## 1. Memory regions

| Region | Contents and ownership |
| --- | --- |
| Runtime core memory | Scheduler state, registries, capability adapters, runtime configuration, and bounded runtime caches. |
| Per-program memory | Call stack and frames, operand stacks, local bindings, captured cells, iterators, and program-owned runtime values. |
| Object heap | Managed lists, dictionaries, strings, closures, built-ins, ranges, iterators, guest exceptions, and VM-owned allocation records. |
| Module memory | Loaded module metadata, module handles, and module-owned immutable data. |
| Bounded caches | Lazy-loaded source, bytecode, metadata, and adapter data with explicit eviction policies. |
| Persistent data | Source, bytecode, user data, and checkpoints on persistent storage; loading into RAM is explicit and bounded. |

Persistent storage does not eliminate the need for RAM. Active execution requires live frames, stacks, bindings, and object references; inactive data can remain on disk when practical.

## 2. Managed heap and garbage collection

`ManagedHeap` is a JDK-only, request-scoped allocation registry with explicit ownership. It uses Java object identity for its internal indexes, not Java hash codes or guest equality. A registration records the owned logical bytes, whether the owner is a managed heap object, and an optional explicit reference source. The registry does not treat its own strong references as GC roots.

The implemented object categories are:

- Mutable lists and dictionaries, including their current element, key, and value edges.
- Immutable strings and lazy ranges.
- List, dictionary, string, and range iterators, including their underlying iterable edges.
- VM closures, built-ins, capture environments, shared cells, frames, and exception regions.
- Guest exception objects, their message strings, and optional exception contexts.
- Integer and floating-point allocation records. These are non-heap accounting records because the current value model gives equal primitives canonical guest identities while preserving per-allocation logical accounting. `None` and booleans are canonical singletons and have no allocation records.

`ValueRuntime` registers values it creates. The VM registers frames, operand-stack reference edges, cells, capture environments, closures, built-ins, and exception regions. Frame cleanup releases frame and operand-slot charges and unregisters the frame; cells and capture environments remain registered while a closure or another live object can reference them.

### Roots

The VM installs one centralized root provider in `VmExecutionContext`. It covers:

- Initialized module globals, loaded constants, and cached built-ins.
- Every active frame, its initialized local slots, operand stack, cells, capture environments, and exception regions.
- Requested arguments, requested frames, and pending return values.
- Pending exceptions, exception contexts, and pending `finally` return/exception state.
- Module capture state and values reachable through active iterators and closures.
- Every active scheduler task session, including ready, running, and logically waiting tasks; each task retains its own session heap and root provider.

Values being constructed during an instruction are not collected in the middle of that instruction. The next instruction safe point sees them through the frame, constant table, global table, closure graph, or pending execution state. Host callers that invoke the public heap API directly must supply all strong roots explicitly; an unregistered Java local is not an implicit root.

### Marking, sweeping, and bounds

Collection uses an iterative worklist and identity-based visited set. It handles self-references, mutual cycles, shared children, deep graphs, closure-to-cell edges, iterator edges, and exception contexts without Java call-stack recursion. Marking and sweeping are deterministic and side-effect free for live guest collections.

The heap has configurable object and marking-work limits. Root-provider or reference-source failures, inconsistent ownership, and work-budget exhaustion abort collection before sweeping and produce a structured failure; they are not converted into catchable guest exceptions. The VM maps collector failures to `GC_COLLECTION_FAILED` or `GC_WORK_LIMIT_EXCEEDED` diagnostics.

Sweeping removes unreachable allocation records and releases exactly the logical bytes owned by those records. List and dictionary ownership follows their current content size. A guest exception owns its header separately from its independently registered message, preventing double release. Repeated collection is idempotent, and live object identities are unchanged.

Collection is requested by allocation pressure and performed only before a VM instruction. The threshold grows after collection but remains below the hard memory limit with a reserve where possible. `Scheduler.collectGarbage()` explicitly collects active task sessions only between scheduler cycles, never during a dispatch slice. There is no background thread, concurrent collector, generational collector, object-moving compaction, disk swapping, or automatic unsafe allocation retry. Hard memory limits remain enforced when live data cannot be reclaimed.

**Logical managed-memory reclamation is not JVM heap reclamation.** Removing a registry entry does not directly free a Java object. Java's own garbage collector remains responsible for Java heap reclamation, and this subsystem does not inspect or control JVM internals.

## 3. Resource accounting

The runtime accounts for memory independently at program and device levels. Accounting covers managed objects, frames, operand and call stacks, captured cells, iterators, module data, and recoverable caches. Limits are explicit device-profile and program-budget values; they are not inferred from the amount of free host RAM.

`ResourceAccounting` tracks logical bytes and collection-element counts for values, list/dictionary growth, strings, ranges, iterators, guest exceptions, and exception-region metadata. `ValueRuntime` performs checked allocation before mutation or allocation, with `MemoryError` reporting limit failure. A failed allocation or growth does not apply the collection mutation. Hard VM budget exhaustion remains non-catchable, while an explicitly raised checked guest `MemoryError` follows the ordinary hierarchy.

The VM charges deterministic logical bytes for frames, operand-stack slots, captured cells, capture-environment links, closures, built-ins, exception regions, and values created through `ValueRuntime`. Frame, operand-slot, and exception-region resources are released on cleanup. Managed heap collection reclaims unreachable value and VM-owned allocation records and updates the same logical accounting. `VmExecutionProfile` supplies independent instruction, call-depth, operand-stack, memory, collection, and argument limits. Host-supplied function arguments are checked before module initialization.

These are deterministic logical estimates, not exact JVM heap measurements. A Power Up! managed-heap limit is **not** a limit on total JVM process memory. JVM thread stacks, metaspace, native libraries, adapter buffers, and other host resources require separate boundaries. Scheduler metadata is separately bounded: each retained task record costs 128 logical bytes under `SchedulerProfile.maxSchedulerMemoryBytes`.

## 4. Memory-pressure response

The implemented response to allocation pressure is a bounded mark-and-sweep collection at the next VM safe point. If the configured hard limit is still exceeded, execution terminates with a controlled resource result; guest handlers cannot suppress that hard failure.

The implemented scheduler enforces active, ready, waiting, retained-record, instruction, work, logical-time, and scheduler-metadata admission limits. It does not implement the broader device-level response. That future response remains ordered as follows:

1. Evict recoverable caches.
2. Release reloadable metadata and bytecode caches.
3. Persist eligible inactive contexts at safe points using the asynchronous storage contract.
4. Refuse new program admission when necessary.
5. Terminate programs that exceed hard resource limits in a controlled manner.

Cache eviction, device-wide pressure response, and device admission policy remain deferred; bounded JDK persistence and checkpoint restoration are implemented. No response requires blocking disk I/O on the tick-critical path.

## 5. Cache and persistence interaction

Caches are bounded and lazy-loaded. Cache entries have explicit invalidation conditions based on source/bytecode versions, module versions, capability changes, and device resets. The implemented persistent-data and checkpoint formats are defined in the [storage specification](storage-specification.md); Java native object serialization is not a persistent format. Restoring a checkpoint creates a fresh bounded managed heap and validates its roots and accounting before publication.

The [scheduler specification](scheduler-specification.md) defines the implemented admission control, active-program limits, retained task records, safe session suspension, and checkpoint/restore. Each active or waiting task remains visible to its session's root provider; terminal task contexts release their active roots when their snapshots are retained or removed. Restored tasks participate in the same root provider and GC model. Device-wide memory-pressure policy remains planned.
