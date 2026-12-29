# Power Up! — Collections (Language v1.1 / L1)

> **Status:** IMPLEMENTED and covered by source-level integration tests (L1).
> This document describes the collection semantics that are now reachable from
> real Power Up source programs. It is based on the audited runtime value model
> and the PBC v1.0 opcode contract; it does not invent new opcode semantics.

---

## 1. What is supported

Power Up source programs can now construct, index, mutate, and iterate over
**lists** and **dictionaries** through the complete pipeline:

```text
source → Lexer → Parser → AST → NameResolver → Compiler → PBC v1.0
       → Verifier → Stack VM → ListValue / DictValue
```

Supported operations:

| Operation | Syntax | Opcode |
|---|---|---|
| List construction | `[e1, e2, ...]` | `BUILD_LIST count` |
| Dict construction | `{k1: v1, ...}` | `BUILD_DICT count` |
| Index/key read | `container[key]` | `GET_ITEM` |
| Index/key write | `container[key] = value` | `SET_ITEM` |
| Length | `len(container)` | builtin `len` |
| Iteration | `for x in container:` | `GET_ITER` / `FOR_ITER` |
| List comprehension | `[e for x in iterable ...]` | synthetic function + `GET_ITER` / `FOR_ITER` + `APPEND_LIST` |
| Dict comprehension | `{k: v for x in iterable ...}` | synthetic function + `GET_ITER` / `FOR_ITER` + `SET_ITEM` |

Empty collections (`[]`, `{}`) and trailing commas (`[1, 2,]`) are supported.

---

## 2. Lists

### 2.1 Construction and ordering

- `[e1, e2, e3]` evaluates elements **left to right** and stores them in that
  order: `e1` at index `0`, `e2` at index `1`, etc.
- A zero-element literal `[]` is valid.
- Elements may be arbitrary expressions (including nested literals, calls, and
  binary expressions).

### 2.2 Indexing

- Indices must be **integers** (`IntValue`). A non-integer index raises
  `TypeError`.
- **Negative indices** count from the end: `a[-1]` is the last element,
  `a[-3]` the third-from-last, etc. (normalized by `Values.normalizeIndex`).
- **Out-of-range** access (positive or negative) raises `IndexError`.
- Reads produce the stored value; the list itself is not copied.

### 2.3 Mutation

- `a[i] = value` **replaces** an existing element. It does **not** grow the
  list (see limitations).
- Writes use the same index rules as reads: integer index, negative allowed,
  out-of-range raises `IndexError`.
- **Aliasing is by reference.** `b = a` makes `b` refer to the same list;
  mutating through `b` is visible through `a`.

### 2.4 Length

- `len(a)` returns the number of elements.

---

## 3. Dictionaries

### 3.1 Construction and ordering

- `{k1: v1, k2: v2}` evaluates keys and values **left to right** and inserts
  entries in that order. Dictionaries preserve **insertion order**.
- A zero-entry literal `{}` is valid.
- **Duplicate keys** in a literal keep the **first insertion position** and the
  **last value** (matching `DictValue` replacement behavior).

### 3.2 Keys

- Keys must be one of: **int, str, bool, or None**. Any other key type raises
  `TypeError` (for example, a list or dict key).
- Key equality uses the value model's `Values.equal` (so `1` and `1.0` would be
  equal keys if floats were allowed; floats are **not** valid keys).
- There is no separate hash function; lookup is by equality over entries.

### 3.3 Access and mutation

- `d[key]` returns the associated value. A **missing key** raises `KeyError`.
- `d[key] = value` **inserts** a new key or **replaces** the value of an
  existing key.
  - **Insertion** is *structural* (increments the modification counter and
    invalidates live iterators).
  - **Replacement** of an existing key is *non-structural* (does not
    increment the counter).
- `len(d)` returns the number of entries.

---

## 4. Iteration

- `for x in container:` works over lists (yields elements in index order) and
  dictionaries (yields **keys** in insertion order).
- Iteration uses the existing `GET_ITER` / `FOR_ITER` opcodes and the
  `IteratorValue` protocol.
- **Exhaustion** raises `StopIteration` internally; a `for` loop treats it as
  normal termination. Calling `next(it)` on an exhausted iterator raises
  `StopIteration`, which is guest-catchable.
- **Nested iteration** and **repeated iteration** over the same collection work
  (each `for` creates an independent iterator).
- `break` and `continue` behave as in other loops.

### 4.1 Mutation during iteration

Iterators are **fail-fast** about *structural* changes:

- **Lists:** index replacement (`a[i] = v`) is non-structural and does **not**
  invalidate an active iterator. (Structural list growth/removal is not yet
  reachable from source — see limitations.)
- **Dictionaries:** inserting a **new** key during iteration is structural and
  **invalidates** the live iterator; the next step raises `RuntimeError`
  ("Dictionary changed structurally during iteration"), which is
  guest-catchable. Replacing an existing key's value does not invalidate.

### 4.2 Comprehensions

List and dictionary comprehensions support multiple `for` clauses and multiple
`if` filters:

```python
squares = [x * x for x in range(10)]
evens = [x for x in range(20) if x % 2 == 0]
values = [x + y for x in range(3) for y in range(4)]
mapping = {x: x * x for x in range(10)}
pairs_mapping = {key: value for key, value in pairs}
```

Clauses and filters execute from left to right, with each later clause nested
inside the preceding clause. The outermost iterable is evaluated once in the
enclosing scope. All remaining evaluation occurs in an isolated synthetic
function scope, so comprehension targets do not leak into the enclosing scope
and closures retain the bindings they reference. Targets use the existing flat,
nested, parenthesized, and starred unpacking patterns.

List results grow through `APPEND_LIST`; dictionary results use `SET_ITEM`, so
duplicate keys retain the first insertion position and the last value. Invalid
iterables, invalid keys, and element/filter evaluation errors propagate through
the normal guest exception path. Result growth and iterator consumption use the
same instruction, collection-element, memory, and GC limits as ordinary loops
and collections.

---

## 5. Errors (guest-catchable)

| Condition | Exception |
|---|---|
| Non-integer list index | `TypeError` |
| List index out of range | `IndexError` |
| Missing dictionary key | `KeyError` |
| Invalid dictionary key type | `TypeError` |
| Subscript on a non-collection | `TypeError` |
| Structural mutation during iteration | `RuntimeError` |

All of these are ordinary guest exceptions and can be caught with
`try`/`except`. Resource-limit failures (memory/collection-size exhaustion) are
**hard** VM failures (`MEMORY_LIMIT_EXCEEDED`), not guest-catchable exceptions.

---

## 6. Resource limits and safety

- **Collection item limit (PBC):** a single `BUILD_LIST`/`BUILD_DICT` literal is
  bounded by `PbcLimits.maxCollectionItems` (default **1024**). The compiler
  rejects larger literals at compile time.
- **Collection element limit (VM):** the runtime enforces
  `VmExecutionProfile.maxCollectionElements` (default **1,000,000**) on
  collection growth.
- **Memory budget:** all collection allocation is charged to the VM's logical
  memory budget (`ResourceAccounting`); exceeding it raises
  `MEMORY_LIMIT_EXCEEDED`. Collection operations, including comprehension
  result growth, never bypass the budget.
- **GC:** lists and dicts are managed heap objects. They are retained while
  reachable and reclaimed by the mark-and-sweep collector when unreachable,
  including **cyclic** reference graphs (e.g. `a = [None]; a[0] = a`).

---

## 7. Examples

```python
# List construction, indexing, mutation
a = [1, 2, 3]
a[1] = 10
total = a[0] + a[1] + a[-1]      # 1 + 10 + 3 = 14

# Dictionary construction, insert, replace
d = {"a": 1, "b": 2}
d["c"] = 3
d["a"] = 100
sum = d["a"] + d["b"] + d["c"]   # 100 + 2 + 3 = 105

# Nested structures and iteration
grid = [[1, 2], [3, 4]]
total = 0
for row in grid:
    for x in row:
        total = total + x        # 10

# Error handling
try:
    return grid[9]
except IndexError:
    return -1
```

---

## 8. Known limitations (deferred)

- **No general list growth/removal methods.** Comprehensions emit `APPEND_LIST`
  internally to grow their result, but `.append()`/`.remove()` method syntax and
  `REMOVE_ITEM` emission remain unavailable. `SET_ITEM` still replaces an
  existing list element rather than appending.
- **No slicing.** `GET_SLICE`/`BUILD_SLICE` exist, but the PBC v1.0 spec marks
  the *list-slice contract* as "planned"; semantics are not finalized. Slicing
  is deferred to a later milestone rather than inventing opcode semantics.
- **No string indexing.** `GET_ITEM` supports lists and dictionaries only;
  indexing a string raises `TypeError`. (String slicing via `GET_SLICE` is also
  deferred with slicing.)
- **No tuples or sets.** The runtime has no `TupleValue`/`SetValue`; they are
  future work, not part of L1.
- **No `in` / `is` operators.** Membership and identity tests are not yet
  supported at the language level.
- **Iteration invalidation for lists** can only be triggered by structural
  list mutation, which is not yet source-reachable (see first limitation).
  Dictionary invalidation is reachable and tested.
