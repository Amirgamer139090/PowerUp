# Power Up! runtime value model

> **Status:** the JDK-only value foundation is implemented in `dev.powerup.runtime`: primitive values, Unicode strings, mutable lists and dictionaries, lazy ranges, iterators, equality and identity operations, logical resource accounting, managed guest exception values, and a bounded managed heap with mark-and-sweep collection. The bounded VM implements operators, closures, and the supported guest-exception subset for compiler-supported modules. Persistent value graphs and checkpoint object graphs are implemented with explicit bounded formats. Collection literals and source-level scheduling syntax remain planned. Host-side device value filtering and capability contexts are implemented; real device capabilities and guest binding remain deferred. This document is the authoritative contract for both the implemented foundation and the later language-v1 runtime.

## 1. Value categories

Power Up! is dynamically typed. A value has exactly one runtime category, and operations do not silently unify booleans with integers.

| Category | Contract |
| --- | --- |
| `None` | The singleton absence value. |
| `bool` | `True` or `False`; distinct from `int` for equality, indexing, and arithmetic. |
| `int` | Signed 64-bit integer, from `-2^63` through `2^63 - 1`. |
| `float` | IEEE 754 Binary64 value, including signed zero, NaN, and infinities. |
| `str` | Immutable Unicode string; indexing and length use Unicode code points. |
| `list` | Mutable, ordered, resource-limited sequence. |
| `dict` | Mutable, insertion-ordered mapping with the restricted key types below. |
| `range` | Implemented lazy signed 64-bit range with positive and negative steps. |
| `iterator` | Implemented one-shot list, dictionary, string, and range iterators with fail-fast collection invalidation. |
| Function, module handle | VM closures are implemented reference values with capture-filtered lifetimes; module handles remain planned. |

Collections have bounded sizes. Attempts to exceed a collection, program, or device limit must produce a controlled resource failure rather than unbounded allocation.

## 2. Numeric representation and overflow

### Integers

Every operation that produces an `int` checks its exact mathematical result against the signed 64-bit range. An out-of-range result raises `OverflowError`; wraparound is forbidden. This includes literals, unary minus, arithmetic, exponentiation, conversions, and index calculations. For example, negating `-2^63` raises `OverflowError` because `2^63` is not representable.

### Floats

A `float` is an IEEE 754 Binary64 value. NaN and infinities are valid values, and `+0.0` and `-0.0` are distinct floating-point representations but compare numerically equal. Floating-point representation does not permit silent integer wraparound.

### Exact numeric comparison

Numeric equality and ordering must not convert an `int` to a `float` and then compare the rounded results. For a finite float, the runtime conceptually represents its exact value as `(-1)^sign * significand * 2^exponent`, with an integer significand and exponent. An `int`/(`float`) comparison uses exact integer or rational arithmetic on that representation.

Consequently:

- `1 == 1.0` is `True`.
- `0 == -0.0` is `True`.
- `9007199254740993 == 9007199254740992.0` is `False`; the integer is not rounded to the float.
- NaN is unequal to every value, including itself, and all ordering comparisons involving NaN are `False`.
- An infinity equals only the same infinity and orders above or below finite values according to its sign.
- `!=` is the negation of `==`, so `NaN != NaN` is `True`.

`bool` is never numerically equal to an `int` or `float`: `True == 1` and `True == 1.0` are both `False`. Boolean is not an integer operand for numeric arithmetic; numeric operations that require `int` or `float` reject `bool` with `TypeError`.

## 3. Arithmetic, division, and conversion

### Addition, subtraction, multiplication, and exponentiation

For `+`, `-`, and `*`, two integer operands produce an exact integer result with the overflow check above. If either operand is a `float`, the exact mathematical result is rounded once to Binary64; non-finite propagation follows IEEE 754 rules.

For exponentiation, a nonnegative integer exponent with two integer operands produces an exact integer result with overflow checking. A negative integer exponent produces a `float`; `0` with a negative exponent raises `ZeroDivisionError`. If either operand is a `float`, the result is a Binary64 power result with IEEE-style NaN/infinity propagation. Power Up! has no complex value category, so a negative base with a non-integral exponent raises `ValueError`. Resource limits also bound excessively large exponent computations.

### Division and modulo

The divisor zero check comes first for `/`, `//`, and `%`. Integer zero, `+0.0`, and `-0.0` all raise `ZeroDivisionError`, even when the dividend is NaN or infinite. This rule applies to floating-point operations as well as integer operations.

| Operation | Finite numeric contract | Non-finite contract |
| --- | --- | --- |
| `/` | Always returns `float`. The exact mathematical quotient is rounded once to Binary64 using round-to-nearest, ties-to-even; overflow to infinity follows IEEE 754. | After the zero-divisor check, NaN and infinity propagation follows IEEE 754. |
| `//` with two ints | Returns `int`; computes floor of the exact quotient and checks the signed 64-bit result range. | Not applicable to two ints. |
| `//` with a float operand | Returns `float`; computes floor of the exact quotient and rounds that result to Binary64, with overflow to infinity following Binary64 rules. | Raises `ValueError`; v1 does not attempt to reproduce Python's non-finite `//` corner cases. |
| `%` with two ints | Returns `int`; computes `a - floor(a / b) * b` exactly. The result has the divisor's sign when nonzero. | Not applicable to two ints. |
| `%` with a float operand | Returns `float`; computes the exact Python-style remainder and rounds once to Binary64. A nonzero result has the divisor's sign; an exact zero result takes the divisor's sign. | Raises `ValueError`; the zero-divisor rule still takes precedence. |

For mixed `int`/`float` operations, the exact value of the integer is used; it is not first rounded to a float. The signed 64-bit range check applies to integer results, not to a deliberately returned `float`.

### `int(float)`

Conversion truncates toward zero and then checks the signed 64-bit range:

- `int(1.9)` is `1`; `int(-1.9)` is `-1`.
- NaN raises `ValueError`.
- Positive or negative infinity raises `OverflowError`.
- A finite value whose truncated result is outside the signed 64-bit range raises `OverflowError`.
- `int(-0.0)` is integer zero.

Other conversion rules, including string and boolean conversions, are deferred until their built-in API contract is defined.

## 4. Mutable collections

Lists and dictionaries are implemented managed runtime values created through `ValueRuntime`. Their literals and item-assignment syntax still require the parser work identified in the [language specification](../language-specification.md).

### Lists

The target list contract preserves element order and supports integer indexing and slicing. The implemented `ListValue` currently supports ordered mutation, negative indexing, bounds validation, and iteration; list slicing remains planned. A valid negative index counts backward from the end. An index outside the list raises `IndexError`; a non-integer index raises `TypeError`. Boolean is not accepted as an integer index. The target slice contract clamps bounds and rejects a zero step with `ValueError`.

Replacing an existing element does not change list length or insertion order. Adding, removing, inserting, or resizing elements is a structural mutation.

### Dictionaries

A dictionary preserves key insertion order. Initially supported key categories are `int`, `str`, `bool`, and `None`; float, list, and dictionary keys are rejected with `TypeError`. Boolean keys and integer keys remain distinct, so `True` and `1` are different keys. `None` is the singleton key value.

Reading a missing key raises `KeyError`. Replacing the value of an existing key preserves its position. Adding a key appends it; removing and later re-adding a key appends it again. Adding or removing keys is a structural mutation.

### Structural equality

List equality is recursive and order-sensitive. Dictionary equality is recursive but independent of insertion order. Equality uses the value rules in this document, including the distinction between `bool` and `int` and the NaN rule. The implementation prechecks the collection graph and raises `ValueError` for direct or indirect cycles, including cyclic self-comparison, rather than recursing indefinitely. Identity comparison does not perform this traversal.

Collection allocation and growth are included in the implemented logical `ResourceAccounting`. The VM uses the value equality operations for `COMPARE_EQ` and `COMPARE_NE`; recursive-equality CPU work has no separate CPU-time budget in this milestone. The value foundation does not claim to be a complete execution resource budget.

## 5. Immutable strings

Strings are immutable Unicode values. The implemented `StringValue` validates that Java input contains no unpaired surrogates, stores its code-point sequence once, and exposes UTF-8 only at the external encoding boundary. Source files and persistent string data use UTF-8. The PBC and persistent-data decoders enforce strict UTF-8 and invalid-encoding diagnostics at their storage boundaries; lexer behavior is separate.

Length, indexing, iteration, and slicing operate on Unicode code points, never UTF-8 bytes or UTF-16 code units. Negative indexing is supported. Slicing uses code-point indices, clamps bounds, and rejects a zero step with `ValueError`. Out-of-range indexing raises `IndexError`.

String ordering compares sequences of Unicode code points lexicographically. Strings do not undergo normalization, and grapheme-cluster-aware indexing is outside v1. Invalid UTF-8 at a file boundary is rejected before parsing with a controlled storage or import diagnostic.

## 6. Equality and identity

`==` means value equality and `!=` means its negation. The numeric, collection, string, NaN, and boolean rules above define value equality. Dictionary equality does not depend on insertion order; list equality does depend on element order.

`is` and `is not` are identity comparisons, not aliases for `==` and `!=`. The implemented `Values.identical` operation compares stable `ObjectIdentity` values and does not invoke recursive collection equality. `None` and booleans are canonical singletons. Mutable collections, ranges, iterators, and VM closures receive allocator-backed identities that remain stable for their lifetimes; module handles can use the same mechanism when implemented.

The current implementation canonicalizes primitive identities: equal integers and strings share an identity, and floats with identical raw bits share an identity. Consequently, signed zero values are value-equal but have different raw-bit identities, while a NaN can be identical to itself without being value-equal to itself. This canonicalization is an implementation choice, not a portable invariant; programs must use `==` for primitive value comparison.

The VM implements `COMPARE_EQ`, `COMPARE_NE`, `IS`, and `IS_NOT` with these value and identity operations. Identity syntax is not currently accepted by the parser; see the [grammar's planned extensions](../language-grammar.md#planned-language-v1-extensions-not-implemented).

## 7. Truthiness and logic

Exactly these values are false:

- `None`
- `False`
- integer zero
- floating-point zero, including `-0.0`
- empty string
- empty list
- empty dictionary

Every other valid value is true, including NaN and infinities. `not` always returns `bool`.

`and` and `or` short-circuit and return one of their operands rather than forcing a Boolean result. The left operand is evaluated first; the right operand is evaluated only when needed to determine the result. Their syntax and bounded VM evaluation are implemented.

## 8. Iteration and structural mutation

The implemented `IteratorValue` protocol provides `next`, raising `StopIteration` at exhaustion, and `hasNext`. `ValueRuntime.iterator` returns an iterator for each supported iterable, and `iter(iterator)` returns the same iterator. The supported iterable categories are:

| Iterable | Iteration contract |
| --- | --- |
| `list` | Values in increasing index order. |
| `dict` | Keys in insertion order; values are not implicitly iterated. |
| `str` | Unicode code points in string order. |
| `range` | Lazy signed 64-bit integer sequence; no list or other size-proportional allocation is created. |
| iterator | The same one-shot iterator, until exhaustion or invalidation. |

A range's bounds and step are integers, its length is checked against program and device limits, and a zero step raises `ValueError`. Range iteration does not require materializing its elements.

Each list and dictionary has a modification counter. Replacing an existing list element or dictionary value is permitted and does not increment the counter. Adding, removing, inserting, clearing, or resizing a collection increments the counter and invalidates its live iterators.

An iterator records the collection's modification counter when it is created. Structural mutation does not roll back; instead, the invalidated iterator raises `RuntimeError` on its next operation. This is the v1 fail-fast rule. Replacing an existing element or value remains allowed: a list iterator can observe a replacement at a future index, and dictionary value replacement does not change key iteration order. Strings are immutable and do not invalidate iterators. Range iterators depend only on immutable range bounds.

The bounded VM executes `for` loops and iterator operations for these runtime iterables, including fail-fast structural-mutation checks. Collection literals and item-assignment syntax remain parser work; host-supplied collections can already be used through the VM API.

## 9. Implemented API and accounting boundary

`ValueRuntime` is the allocation factory for runtime values. It owns or references a `ResourceAccounting` instance and an `IdentityAllocator`; primitive values have canonical identities, while reference values receive stable allocator-backed identities. `Values` provides value equality, identity comparison, truthiness, checked integer arithmetic, and checked `int(float)` conversion. These are value operations, not an evaluator or VM.

`ResourceAccounting` tracks logical bytes and collection-element limits. Object allocation, collection growth and shrinkage, and string code-point/UTF-8 storage are checked before mutation or allocation, with `MemoryError` reporting the limit failure. The accounting values are deterministic logical estimates, not exact JVM heap measurements. A separate accounting instance can represent a program or device budget. The bounded VM uses this foundation for values, frames, closure cells, guest exception values, and exception-region metadata.

`ValueRuntime` also owns a `ManagedHeap` by default, or accepts a shared heap through its public constructor. The heap registers reference-backed values and VM-owned allocations, traces explicit object-graph edges iteratively, and reclaims unreachable logical allocations at VM safe points. Strings are immutable managed objects; integer and floating-point allocations have non-heap accounting records because their guest identities are canonical; `None` and booleans are untracked singletons. Guest exception headers and message strings have separate ownership records. See [memory management](memory-management.md) for roots, bounds, safe points, and the distinction between logical reclamation and JVM garbage collection. The separate scheduler owns isolated VM sessions and preserves their managed-heap roots while tasks are active or waiting. `GuestExceptionValue` is a managed reference value with closed type identity, stable message and object identity, and optional unwinding context; context may be attached internally without replacing the object, and it is not an arbitrary Java throwable.

## 10. Related contracts

- [Name resolution](name-resolution.md) for bindings and captured cells.
- [Execution semantics](execution-semantics.md) for operator evaluation and calls.
- [Exception model](exception-model.md) for the listed exceptions.
- [Memory management](memory-management.md) for collection resource accounting.
- [Storage specification](storage-specification.md) for UTF-8 persistence and versioned formats.
