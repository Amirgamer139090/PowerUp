# Language v2 — Stage 4 OOP Runtime, GC, and Security Design

> **STATUS: IMPLEMENTED FOR THE APPROVED STAGE 4 SCOPE.** This is the runtime
> companion to [oop.md](oop.md). Managed class, instance, bound-method, and
> super-proxy values are integrated with class frames, centralized argument
> binding, the managed heap, exceptions, generators, and the capability layer.
> Constructor publication, failed-object rejection, cyclic GC, and V2 checkpoint
> refusal are covered by focused tests. Foreign-module execution and OOP
> object-graph checkpoint restoration remain unavailable and are rejected rather
> than silently omitted.

---

## 1. Preserved architecture

The design preserves all of the following current contracts:

- one JDK-only language/runtime core, independent of Minecraft and NeoForge;
- one canonical source/Blueprint → AST → PBC → verifier → VM pipeline;
- the stack VM and `VmFrame` execution model;
- deterministic cooperative scheduling and shared instruction budgets;
- managed-heap allocation, identity marking, bounded sweeping, and logical byte
  accounting;
- centralized guest argument binding and explicit host/device adapters;
- guest exceptions, exception regions, and pending `finally` actions;
- default-deny, capability-based device access;
- PBC v1.0 compatibility and independent checkpoint versioning.

No second object runtime, host-object bridge, preemptive guest thread, or
unrestricted Java callable is introduced.

---

## 2. Proposed runtime values and frame state

### 2.1 Value implementations

The proposed `CLASS`, `OBJECT`, `BOUND_METHOD`, and `SUPER_PROXY` values implement
the existing `Value`/`ReferenceValue` contracts:

- `kind()` returns the new guest kind;
- `identity()` returns a managed `ObjectIdentity`;
- `resourceBytes()` returns checked logical bytes;
- `collectReferences(...)` exposes every outgoing guest reference to
  `ManagedHeap`.

No value exposes a Java field, method, reflection handle, device adapter, or raw
frame to guest code.

### 2.2 Class-definition frames

A synthetic class-definition function is represented in the existing function
table. Its class record in PBC identifies it; no caller-controlled function flag
is needed. While that function is active, its `VmFrame` has verified class-context
state:

- class-definition ID and defining module identity;
- the class object being built, or null before `BUILD_CLASS` succeeds;
- the exact class record/member table view.

The class object is a GC root while the frame is active. `BUILD_CLASS` initializes
this state; `LOAD_CLASS`, `MAKE_METHOD`, and `STORE_CLASS_MEMBER` require the
matching class context. Ordinary frames have no class context and reject these
instructions during verification.

At successful class-body return, the VM requires the returned value to be the
same class object held by the class frame. A malformed class function that
returns another value is rejected by verification or fails atomically before the
class is published. On failure, the frame is closed and its class root is
released; an escaped class object is marked `FAILED`.

### 2.3 Method invocation frames

A method closure retains its defining module, function ID, capture environment,
defaults, and exact owner class object. A bound method additionally retains the
receiver and lookup start class.

The VM creates an ordinary `VmFrame` for the method. The explicit `self`
parameter occupies the first declared parameter slot for instance methods and
property accessors. Static methods have no receiver slot. `super()` is supported
only in a direct instance-method frame; nested functions use an explicitly
captured proxy value rather than a fabricated frame context.

The caller's operand stack does not contain a hidden receiver argument. The
receiver is inserted by the centralized binder after the bound-method/class
callable has been resolved. This keeps verifier stack effects identical for a
bound method and the corresponding explicit-`self` function signature.

---

## 3. Call and construction paths

### 3.1 Ordinary and extended calls

The call paths remain unified:

```text
LOAD_OBJECT_ATTR / class value / bound method value
  → existing CALL or CALL_V2
  → callable adapter
  → VmArgumentBinder
  → ordinary VmFrame invocation
```

For a bound method, the adapter prepends the stored receiver to the normalized
argument list. For a class object, it performs constructor allocation and binds
the receiver to `__init__`. For a static method, it performs no receiver
insertion. Host builtins and device functions retain their explicit adapters;
they do not inherit guest keyword or variadic behavior accidentally.

The binder's existing error precedence is retained after receiver insertion.
Argument and expansion limits are checked before guest collection allocation.
A failed call cleans up its frame and temporary roots without leaving a stale
receiver or bound-method reference on the caller stack.

### 3.2 Constructor transaction

Construction is an atomic guest-visible operation:

1. Evaluate and normalize arguments with pre-allocation limit checks.
2. Resolve the exact class and constructor; check class state, inheritance
   depth, call depth, stack capacity, field count, and memory.
3. Allocate and register the instance in `CONSTRUCTING` state as a temporary
   root.
4. Bind receiver and arguments through the centralized binder.
5. Execute `__init__` using normal frames and exception regions.
6. Require `None` and all field initialized flags; mark `READY` and return the
   instance.
7. On any failure, mark the instance `FAILED`, release temporary roots/frames,
   and propagate the deterministic guest failure. An escaped instance remains
   failed and inaccessible for field/method use.

A two-phase binder may be used internally: normalization validates counts and
preflights allocations before instance allocation, while materialization of
variadic collections occurs after the instance is rooted. No guest-visible
sentinel is used for a missing argument.

Class construction follows the same transaction pattern with a class frame root:
base validation → class allocation in `BUILDING` → ordered member initialization
→ `READY` → enclosing-scope binding. Failure never publishes a partial class.

---

## 4. Attribute dispatch and failure cleanup

`LOAD_OBJECT_ATTR` and `STORE_OBJECT_ATTR` use verified name-table references,
not raw field offsets. The runtime performs the MRO, visibility, property, and
lifecycle checks described in [oop.md](oop.md) §6.

The VM must preserve these cleanup rules:

- a property getter receives the receiver through the normal call path; the
  caller stack is restored to exactly one result on success;
- a property setter receives receiver and value, requires a `None` result, and
  performs no direct field write when it fails;
- a missing setter, unknown member, inaccessible member, uninitialized field,
  and invalid receiver have deterministic guest errors;
- a failed lookup or call does not leave a temporary receiver, proxy, bound
  method, or class object registered as a live root;
- property/method exceptions run existing `finally` regions and preserve pending
  return/jump/exception actions.

The verifier and VM use the same stack-height rules, including temporary
headroom for property calls. A malformed instruction cannot request an arbitrary
slot or bypass the runtime lookup by supplying a class flag.

While a class is `BUILDING`, its class object is accessible only to the active
class-definition frame for verified member initialization. Reads of already
initialized class members are allowed in later initializers; reads of an
uninitialized member fail with `AttributeError`. Instantiation, method invocation,
or other use of a `BUILDING` class from outside that frame raises `RuntimeError`.
If class initialization fails, an escaped class object is marked `FAILED` and is
likewise unusable. `STORE_CLASS_MEMBER` always targets the frame's actual class
object, never a receiver supplied on the operand stack.

---

## 5. Garbage collection and memory accounting

### 5.1 Roots and reference edges

The VM root provider must include, as applicable:

- globals, constants, builtin cache, and module environments;
- operand stacks, locals, cells, capture environments, and active/suspended
  frames;
- class-definition frame class objects;
- class objects, base classes/MRO references, class attributes, and method
  closures;
- instance objects and all initialized field values;
- bound-method receivers/closures/start classes and super-proxy
  receivers/defining classes;
- closure defaults, generator frames/arguments, exception values, and requested
  call arguments/results.

Every new reference edge is visible to marking. Identity-based marking handles
instance ↔ class, collection ↔ instance, closure ↔ cell, bound-method ↔ receiver,
and generator ↔ suspended-frame cycles. GC never executes guest `finally` blocks,
constructors, property setters, or other guest code during abandonment.

### 5.2 Logical bytes

Suggested accounting formulas, using checked arithmetic and the existing
`ResourceAccounting.REFERENCE_BYTES` unit:

| Value | Logical bytes |
|---|---|
| Class object | class header + base/MRO references + class-attribute array + method/property reference array |
| Instance | instance header + `flattenedFieldCount * REFERENCE_BYTES` |
| Bound method | bound-method header + receiver/closure/start-class references |
| Super proxy | proxy header + receiver/defining-class references |

Immutable PBC class/member metadata is charged to the module, not duplicated for
every instance. Instance field slots are charged at allocation even before their
first write, so size is deterministic. Bound methods and proxies are charged at
allocation and released when unregistered/collected.

Allocation checks use wide arithmetic and occur before registration. A failed
allocation unregisters any partially created value and releases exactly the
bytes charged. The existing memory, object-count, mark-work, collection, stack,
call-depth, and scheduler limits remain mandatory.

### 5.3 Failed and abandoned objects

- `FAILED` instances retain only the references needed for safe GC until they
  become unreachable; they cannot be used for guest operations.
- Completed/closed generators release invocation references as they do today.
- Abandoned generators and objects use resource-only cleanup; no guest cleanup
  code is run by the collector.
- If a failed constructor or class initializer escaped a reference, the object
  remains rooted by that reference but is in a terminal invalid state. This is
  safer than resurrection and does not leak a host resource.

---

## 6. Resource limits

No unlimited-object mode is introduced. Existing defaults are reused where they
already express the required bound:

| Resource | Proposed Stage 4 bound and rationale |
|---|---|
| Classes | `maxFunctions` (default 1,024), because every class has a synthetic class function. |
| Inheritance depth | `maxFunctionParentDepth` (default 32), checked before MRO/layout allocation. |
| Flattened instance fields | `maxSlots` (default 1,024) per class layout. |
| Class attributes per class | `maxSlots` (default 1,024), with section/file limits also applying. |
| Methods/functions | `maxFunctions` (default 1,024) per module. |
| Class/member records | Bounded by `maxInstructions`, section size, and file size; no unbounded table. |
| Parameters/arguments | Existing `maxParameters` and `maxCallArguments` (both default 64). |
| Operand stack/call depth | Existing `maxStack` (256) and `maxCallDepth` (64). |
| Memory/objects/GC work | Existing execution/heap limits; no increase for OOP. |
| Suspended generators/nesting | Existing 64/64 limits, including generators created by methods. |
| Equality recursion | Existing call/recursion limits plus a bounded active-pair guard. |

A device profile may tighten these limits but may not exceed format ceilings.
Any new independent OOP limit requires a documented rationale and owner approval;
it must not be invented during implementation to make a test pass.

---

## 7. Scheduler and generator interaction

Object operations consume the same instruction and scheduler work budgets as
other VM instructions. Class initialization, constructors, property access, and
method calls do not create a new scheduling domain. Device waits remain
cooperative and preserve task state.

Generator methods follow the existing lazy lifecycle. Binding happens at call
time; the body does not execute until `next()`/iteration. Suspended generator
frames retain method locals, `self`, captures, exception regions, and object
references. The existing generator limits and shared budgets apply. `hasNext()`
remains non-speculative, and GC abandonment remains resource-only.

Objects do not become iterable merely because they have methods. A future
`__iter__`/`__next__` protocol must define how user objects integrate with
`GET_ITER`/`FOR_ITER`, generator drivers, invalidation, and close behavior.

---

## 8. Checkpoint boundary

Current checkpoint behavior remains unchanged:

- V1 checkpoint encoding/restoration is not redefined.
- V2 execution states, including any future OOP state, are refused with
  `CHECKPOINT_NOT_ELIGIBLE` until a separately versioned checkpoint implementation
  exists.
- A session containing a class, instance, bound method, super proxy, OOP class
  frame, or suspended generator frame containing such values is not eligible.
  Refusal happens before encoding or mutation; no object/default/frame state is
  silently omitted.

A future checkpoint version must preserve object identity and cycles, exact
module/class-definition identity, MRO/layout identity, class attributes and
method closures/defaults, instance state and initialized flags, bound receivers
and start classes, super proxies, generator frames, capture cells, exception
regions, and resource/profile identity. Changed class signatures, layouts, or
module identities must be rejected rather than rebound. Checkpoint versioning
remains independent of PBC `formatVersion` and `languageVersion`.

---

## 9. Security invariants

1. **Verified context only.** Caller class, method owner, class frame, and super
   start class come from verified metadata and closure/frame identity, never from
   guest-controlled flags.
2. **No raw layout access.** Object opcodes accept validated names; class-member
   initialization uses verified member IDs in the matching class frame. Malformed
   bytecode cannot write arbitrary memory or skip visibility checks.
3. **Complete verification before execution.** Class/member records, version
   combinations, instruction references, stack effects, control flow, exception
   regions, and generator suspension points are validated before a session runs.
4. **Bounded decoding/allocation.** Counts, offsets, lengths, indexes, and memory
   arithmetic are checked before allocation; malformed input fails atomically.
5. **Centralized binding.** Receiver insertion feeds the same guest binder as
   other calls; host/device adapters remain explicit and positional where
   required.
6. **Capability separation.** Public/private/protected visibility is not a
   capability grant. Every device operation still requires its declared
   capability and adapter checks.
7. **No host escape.** Guest classes, instances, methods, and proxies are managed
   `Value` objects. There is no reflection, raw Java object, host filesystem,
   process, network, or unrestricted callable path.
8. **Deterministic failures.** Error precedence, evaluation order, GC behavior,
   and diagnostics do not depend on host identity hashes, iteration over
   unordered maps, or Java exception leakage.

The complete current security boundary remains in
[security-model.md](security-model.md). The OOP extension is implemented and is
validated by the adversarial matrix in [oop-test-matrix.md](oop-test-matrix.md);
remaining module/checkpoint gates are explicit.
