# Native Function and Module Architecture (Stage 7)

> **Status:** Implemented and tested. Native functions and modules are
> callable from guest code through the real compiler → VM pipeline.
> The production default registry includes 7 standard library modules:
> `math`, `string`, `json`, `random`, `statistics`, `itertools`, `collections`.

---

## 1. Overview

The native bridge allows Java-implemented functions and modules to be
exposed to Power Up! guest code as normal callable values and imported
modules. It integrates with the existing:

- Call machinery (`invokeCallable`)
- Module import system (`IMPORT_MODULE` / `resolveModuleState`)
- Attribute access (`LOAD_ATTR` / `loadDeviceAttribute`)
- GC and memory accounting
- Exception conversion (guest `TYPE_ERROR`, etc.)

No new PBC opcodes or format sections were added.

---

## 2. Core Classes

| Class | Purpose |
|-------|---------|
| `VmNativeFunction` | Guest-callable native function value |
| `NativeModuleProvider` | Interface for native module providers |
| `NativeModuleRegistry` | Immutable registry of providers |
| `NativeRegistries` | Factory for default registries |
| `NativeBridgeTest` | Integration tests through the real pipeline |

---

## 3. VmNativeFunction

A `VmNativeFunction` is a `ReferenceValue` (kind `REFERENCE`) that wraps
a Java `NativeImpl` functional interface.

```java
@FunctionalInterface
public interface NativeImpl {
    Value invoke(NativeCallContext ctx, List<Value> args) throws VmFailure;
}
```

Properties:
- Stable identity (allocated through VM identity allocator)
- Guest-visible name
- Min/max argument count validation
- GC integration (registered with managed heap)
- Memory accounting (48 bytes per function)

Native functions are callable through the same `invokeCallable` machinery
as `VmBuiltin`, `VmClosure`, etc. Keyword arguments are rejected (consistent
with existing built-ins).

---

## 4. NativeCallContext

The `NativeCallContext` passed to native implementations provides safe
access to VM services:

| Method | Description |
|--------|-------------|
| `none()`, `bool(b)`, `integer(l)`, `floating(d)`, `string(s)` | Create scalar values |
| `list(List<Value>)`, `dict(Map<Value,Value>)` | Create collections |
| `iterate(value)` | Get an iterator over an iterable guest value |
| `iterator(source)` | Create a managed lazy iterator from a native source |
| `nativeFunction(name, impl, min, max)` | Create a native function |
| `consumeWork(units)` | Consume execution budget units (cooperative) |
| `typeError(msg)`, `valueError(msg)`, `runtimeError(msg)`, `memoryError(msg)` | Create guest exceptions |
| `keyError(msg)`, `indexError(msg)`, `overflowError(msg)` | Create additional guest exceptions |

**No raw `VmExecutionContext` access.** The `context()` method was removed
to enforce the host/guest boundary. Native implementations can only use
the narrowly scoped operations above.

Native implementations **never** receive raw Java objects or the
`VmExecutionContext` directly. All value creation goes through the context,
ensuring proper GC registration and memory accounting.

---

## 5. NativeModuleProvider and Registry

```java
public interface NativeModuleProvider {
    String moduleName();
    Map<String, Value> createExports(NativeCallContext ctx);
}
```

The `NativeModuleRegistry` is an immutable map of module name → provider.
It is created via `NativeModuleRegistry.of(Map)` or `NativeModuleRegistry.empty()`.

The production default registry (`NativeRegistries.createDefault()`) includes
all 7 standard library modules:

| Module | Provider Class | Description |
|--------|---------------|-------------|
| `math` | `MathModuleProvider` | Mathematical constants and functions |
| `string` | `StringModuleProvider` | String utility functions |
| `json` | `JsonModuleProvider` | JSON parsing and serialization |
| `random` | `RandomModuleProvider` | Deterministic pseudorandom generator |
| `statistics` | `StatisticsModuleProvider` | Statistical functions |
| `itertools` | `ItertoolsModuleProvider` | Lazy iterator helpers |
| `collections` | `CollectionsModuleProvider` | Counter and deque |

The test-only registry (`NativeRegistries.createTestRegistry()`) includes
only the `native_test` fixture module. Tests must explicitly inject it.

---

## 6. Integration Points

### Import (`importModule`)

When `IMPORT_MODULE` executes, the VM checks the native registry first:
1. If a native provider matches the module name, `importNativeModule` creates
   a `VmModuleValue` and caches the exports
2. Otherwise, falls through to the existing storage/user module loader

### Attribute Access (`loadDeviceAttribute`)

When `module.attr` is accessed:
1. If the module path matches a native module, the export is looked up
   directly from the cached exports map
2. Otherwise, falls through to existing module state lookup

### Call (`invokeCallable`)

When a `VmNativeFunction` is called:
1. Keyword arguments are rejected (consistent with built-ins)
2. Argument count is validated against min/max
3. The native implementation is invoked with the context
4. The result is pushed onto the stack

---

## 7. Error Mapping

| Host Condition | Guest Exception |
|---------------|-----------------|
| Wrong arg count | `TYPE_ERROR` |
| Wrong arg type | `TYPE_ERROR` |
| `ctx.typeError(msg)` | `TYPE_ERROR` |
| `ctx.valueError(msg)` | `VALUE_ERROR` |
| `ctx.runtimeError(msg)` | `RUNTIME_ERROR` |
| `ctx.memoryError(msg)` | `MEMORY_ERROR` |
| `ctx.keyError(msg)` | `KEY_ERROR` |
| `ctx.indexError(msg)` | `INDEX_ERROR` |
| `ctx.overflowError(msg)` | `OVERFLOW_ERROR` |
| Unexpected Java exception | Propagates as host failure (not guest-visible) |

`VmFailure` exceptions thrown by native implementations are guest-catchable
and follow existing exception semantics.

---

## 8. Test-Only Module: `native_test`

The test-only module is available via `NativeRegistries.createTestRegistry()`.
Tests must explicitly inject this registry:

```java
VirtualMachine.createSession(module, profile, null, null, null, null, null,
        NativeRegistries.createTestRegistry());
```

The production default (`NativeRegistries.createDefault()`) does **not**
include `native_test` — it cannot be imported in production sessions.

Exports:

| Export | Type | Description |
|--------|------|-------------|
| `add(a, b)` | function | Integer addition |
| `upper(s)` | function | String to uppercase |
| `make_list(...)` | function | Create a list from args |
| `make_dict(k, v)` | function | Create a dict with one entry |
| `fail_type()` | function | Throws guest TYPE_ERROR |
| `fail_host()` | function | Throws host IllegalStateException |
| `busy()` | function | Bounded computation (consumes work) |
| `busy_over()` | function | Exceeds instruction budget |
| `answer` | constant | Integer 42 |

---

## 9. Execution Budgets

Native implementations must cooperatively consume work units via
`ctx.consumeWork(units)`. Host CPU execution is **not** automatically
preemptible — native code that runs long loops without consuming work
can exhaust host resources.

`consumeWork` integrates with the existing `executedInstructions`
counter and `maxInstructions` profile limit. When the budget is
exhausted, a guest `INSTRUCTION_LIMIT_EXCEEDED` failure is thrown.

---

## 10. Memory Safety

### Allocation Accounting

All value creation through `NativeCallContext` uses the existing
`ValueRuntime` / `ResourceAccounting` / `ManagedHeap` infrastructure:

- `string(s)` → `StringValue.create()` with `checkStringMemory()` and
  `stringAllocated()`
- `list(elements)` → `ValueRuntime.list()` with `checkAllocation()` and
  `objectAllocated()`
- `dict(entries)` → `ValueRuntime.dictionary()` + `DictValue.put()` with
  `collectionGrown()` per entry
- `integer(l)`, `floating(d)` → `objectAllocated()` with appropriate
  byte counts
- `nativeFunction(...)` → explicit `checkAllocation()` / `objectAllocated()`
  with rollback on failure

Failed allocations roll back cleanly — no partially registered objects
or incorrectly accounted memory.

### GC Root Safety

GC runs only between VM instructions (`collectIfRequested()` in the
main execution loop), never during a native call. This means:

- Values created during a native call cannot be collected mid-call
- The return value is pushed onto the stack before the next instruction
- Non-returned intermediate values become garbage and are collected
  normally
- No temporary root mechanism is needed — the instruction boundary
  provides the safety guarantee

### Memory vs Instruction Budgets

Memory exhaustion and instruction exhaustion produce distinct errors:
- Memory: `MEMORY_LIMIT_EXCEEDED` (from `ResourceAccounting`)
- Instructions: `INSTRUCTION_LIMIT_EXCEEDED` (from `consumeWork` or
  the instruction loop)

A memory failure does not corrupt the instruction counter or VM state.

---

## 11. Security Boundary

- No filesystem, process, reflection, classloader, or network access
- No raw Java objects exposed to guest code
- All value creation through `NativeCallContext` (GC-tracked)
- Host exceptions do not leak stack traces to guest code
- Memory accounting enforced on all allocations

---

## 12. Standard Library Modules

All 7 standard library modules are implemented as native providers and
registered in the production default registry. They are importable through
normal guest code:

```python
import math
print(math.sqrt(81))

import json
data = json.loads('{"name": "Power Up"}')

import itertools
for i in itertools.islice(itertools.count(1), 5):
    print(i)

import collections
c = collections.counter(['a', 'b', 'a'])
print(c['a'])  # 2
```

### Deferred features

- `itertools.takewhile` / `dropwhile`: **architecturally blocked.** These
  require invoking guest predicate callables synchronously from within
  iterator `next()`. The call chain is:
  `VmExecutionContext.step()` → `ITER_NEXT` opcode → `iterator.next()` →
  `NativeIteratorSource.next()` → needs to invoke guest closure.
  Invoking a guest closure requires `invokeClosure()` which pushes a frame
  onto `callStack` and executes via the main loop. But we are already
  inside `step()` — re-entering would call `heap.collectIfRequested()`
  during a native call, violating the GC-between-instructions guarantee.
  The VM has no nested execution loop mechanism.
  **Smallest future change required**: either (a) add a synchronous call
  API to `NativeCallContext` that safely runs a nested execution loop,
  or (b) implement `takewhile`/`dropwhile` as guest-source generators
  compiled into the module at load time.
- `collections.defaultdict`: requires factory callable invocation
  semantics not supported by the current native call boundary (same
  blocker as takewhile/dropwhile).
- `collections.deque` with `maxlen`: `ListValue` does not carry per-instance
  metadata for max length constraints.

### zip_longest fillvalue convention

Since keyword arguments are not supported by the native call convention,
`zip_longest` uses a positional fillvalue convention:

- `zip_longest(iter1, iter2, ...)` — all arguments iterable, fillvalue = `None`
- `zip_longest(iter1, iter2, ..., fillvalue)` — if the last argument is
  NOT iterable and there are ≥ 2 arguments, it is treated as the fillvalue

This is a documented deviation from Python's keyword-only `fillvalue`.

### Counter API

`Counter` is represented as a `DictValue` (not a full class). The
guest-visible API is:

- `collections.counter(iterable_or_dict)` — construct a counter
- `collections.counter_update(counter, iterable)` — update counts in place
- `collections.counter_get(counter, key)` — lookup returning 0 for missing
  keys (Python Counter-compatible; normal dict access `counter[key]`
  throws `KeyError` for missing keys)

### deque API

`deque` is represented as a `ListValue` (not a full class). Operations
are module-level functions taking the deque as the first argument:

- `collections.deque([iterable])` — construct
- `collections.deque_append(d, x)` — append to right
- `collections.deque_appendleft(d, x)` — append to left
- `collections.deque_pop(d)` — remove and return rightmost
- `collections.deque_popleft(d)` — remove and return leftmost
- `collections.deque_clear(d)` — clear all elements
- `collections.deque_extend(d, iterable)` — extend from right
- `collections.deque_extendleft(d, iterable)` — extend from left (reversed)
- `len(d)` — length (uses the existing `len()` builtin)

### JSON memory accounting

The JSON module (`json.loads` / `json.dumps`) implements explicit memory
accounting:

**Parsing (`loads`):**
- Parses JSON **directly into guest values** — no intermediate host
  `ArrayList`/`HashMap` object graph is created.
- Each guest value is created through `NativeCallContext`, routing through
  `ValueRuntime`/`ResourceAccounting`/`ManagedHeap`.
- List growth is accounted via `ListValue.add()` → `collectionGrown()`.
- Dict growth is accounted via `DictValue.put()` → `collectionGrown()`.
- String parsing uses a JVM `StringBuilder` as a temporary buffer. This is
  **bounded JVM overhead** (max input 1M chars); the final guest
  `StringValue` is accounted via `ctx.string()`.
- Input size is bounded (1M chars), nesting depth bounded (64 levels).
- Parsing work consumes the instruction budget via `consumeWork()`.

**Serialization (`dumps`):**
- Pre-flight size estimation (`estimateSerializedSize`) rejects output
  exceeding `MAX_OUTPUT_LENGTH` (1M chars) before buffer expansion.
- The output `StringBuilder` is **bounded JVM overhead** — its growth is
  bounded by the size of the guest value being serialized (which is itself
  bounded by the VM memory budget).
- The final guest `StringValue` is accounted via `ctx.string()`.
- Serialization work consumes the instruction budget via `consumeWork()`.

**What is and is not accounted:**
- ✅ Guest-managed memory: all `Value` objects (strings, lists, dicts,
  numbers, booleans, None) are accounted through the VM's
  `ResourceAccounting`/`ManagedHeap`.
- ✅ Accounted temporary native memory: list/dict growth during parsing.
- ⚠️ JVM runtime overhead (not precisely measurable by the guest budget):
  `StringBuilder` buffers during string parsing and serialization. These
  are bounded by the input size limit (1M chars) and the guest value size
  (bounded by the VM memory budget), but the JVM does not charge them to
  `ResourceAccounting`.

### GC safety for native iterators

`NativeIteratorValue` implements `HeapReferenceValue`, allowing the GC
to trace guest `Value` references held by native iterator sources.
Each `NativeIteratorSource` that holds guest values overrides
`collectReferences(ReferenceSink)` to register them:

- `cycle`: registers the guest `ListValue` cache and source iterator
- `chain`: registers all source iterators
- `repeat`: registers the repeated value
- `islice`, `enumerate`: register the source iterator
- `zip_longest`: registers all source iterators and the fill value

The `cycle` cache uses a guest `ListValue` (not a host `ArrayList`),
so cache growth is memory-accounted via `collectionGrown()` and the
cache becomes reclaimable when the iterator is GC'd.

### Iterator support

Native iterators are created via `ctx.iterator(NativeIteratorSource)`.
The source's `next()` must throw `StopIteration` when exhausted, matching
the `IteratorValue` contract. Iterators are GC-managed and charged to the
memory budget (`ITERATOR_BYTES = 24`).

## 13. Future Modules

To add a production standard library module:

1. Create a `NativeModuleProvider` implementation
2. Register it in `NativeRegistries.createDefault()`
3. Implement functions using `NativeCallContext` for value creation
4. Add tests in `StandardLibraryTest` or a dedicated test class
