# Language v2 — Type System (Stage 6)

> **Status:** Implemented and tested. Optional type annotations with a
> dynamic-by-default philosophy. Static analysis and runtime enforcement
> are available but never mandatory. Programs without annotations behave
> exactly as before.

---

## 1. Philosophy

Power Up! is **dynamically typed by default**. Type annotations are
optional and provide:

- **Static analysis**: Compile-time detection of definite type errors
  (connected to the normal compilation path via `CompilerEngine`)
- **Runtime enforcement**: Parameter, return, and global variable type
  checks
- **Documentation**: Self-describing function signatures and variables

When the type checker cannot prove something, it preserves dynamic
behavior rather than incorrectly rejecting valid programs. Unknown types
are always assignable.

---

## 2. Type Expression Grammar

```
typeExpr    := typeUnion
typeUnion   := typePrimary ("|" typeUnion)?
typePrimary := IDENTIFIER ("[" typeExpr ("," typeExpr)* "]")?
             | "None"
```

### 2.1 Supported types

| Syntax | Meaning |
|--------|---------|
| `int` | Integer type |
| `float` | Float type (accepts `int` via widening) |
| `bool` | Boolean type |
| `str` | String type |
| `None` | None type |
| `A \| B` | Union of A and B |
| `T \| None` | Nullable T (syntactic sugar for union) |
| `list[T]` | List of T |
| `dict[K, V]` | Dictionary with key K and value V |
| `ClassName` | User-defined class reference |
| `module.ClassName` | Module-qualified class reference |

### 2.2 Annotation positions

```python
# Parameter annotation
def foo(x: int, y: str = "hello"):
    pass

# Return annotation
def bar() -> bool:
    return True

# Variable annotation (module-level, runtime-enforced)
value: int = 10
numbers: list[int] = [1, 2, 3]

# Variable annotation (function-local, static-checked only)
def baz():
    local: str = "hello"

# Typed instance field (runtime-enforced)
class Foo:
    field x: int
    def __init__(self, v):
        self.x = v

# Typed class attribute (runtime-enforced on write)
class Bar:
    count: int = 0
```

---

## 3. Type Model

The internal type model (`TypeDescriptor`) is an immutable sealed
interface with these implementations:

| Descriptor | Description |
|------------|-------------|
| `Primitive` | `int`, `float`, `bool`, `str`, `None` |
| `Union` | Union of 1–8 member types |
| `Collection` | `list[T]` or `dict[K, V]` |
| `ClassRef` | User-defined class reference (stable name-table identity) |
| `Function` | Function type `(params) -> return` |
| `Unknown` | Unknown/dynamic type (always assignable) |

### 3.1 Assignability rules

| Target | Source | Allowed? |
|--------|--------|----------|
| `int` | `int` | ✓ |
| `float` | `int` | ✓ (widening) |
| `float` | `float` | ✓ |
| `int` | `float` | ✗ |
| `A \| B` | `A` | ✓ |
| `A \| B` | `B` | ✓ |
| `A \| B` | `C` (not A or B) | ✗ |
| `T \| None` | `None` | ✓ |
| `T \| None` | `T` | ✓ |
| `list[int]` | `list[int]` | ✓ |
| `list[int]` | `list[str]` | ✗ |
| Any | `Unknown` | ✓ |
| `Unknown` | Any | ✓ |

---

## 4. Static Analysis

The static type checker (`TypeChecker`) runs during compilation
(`CompilerEngine.compile()`) after name resolution and before bytecode
emission. It reports **definite** type errors with source locations:

```python
value: int = 10       # OK
value: int = "hello"  # ERROR: TYPE_MISMATCH
```

Unknown/dynamic values are preserved:

```python
value = get_dynamic()  # Unknown type — no false positive
value: int = value     # OK (unknown is always assignable)
```

The checker analyzes:

- **Variable annotations** vs assigned values (initial + reassignment)
- **Return expressions** vs declared return types (explicit `return` and
  implicit fall-through `None`)
- **Call arguments** vs parameter annotations (positional + keyword)
- **Keyword argument matching**: unexpected keywords, duplicates,
  positional-only violations, positional+keyword duplicates
- **Method overrides**: return type covariance, parameter count and
  type contravariance (constructors `__init__` exempt — subclasses may
  have different constructor signatures)
- **Binary/unary operators** for definite primitive incompatibilities
- **Collection literals** for element type consistency
- **Function signatures** for call result types

Diagnostics use codes: `TYPE_MISMATCH`, `RETURN_TYPE_MISMATCH`,
`ARGUMENT_TYPE_MISMATCH`, `UNEXPECTED_KEYWORD_ARGUMENT`,
`DUPLICATE_ARGUMENT`, `DUPLICATE_KEYWORD_ARGUMENT`, `KEYWORD_NOT_ALLOWED`,
`OVERRIDE_RETURN_TYPE_MISMATCH`, `OVERRIDE_PARAMETER_COUNT_MISMATCH`,
`OVERRIDE_PARAMETER_TYPE_MISMATCH`. The compilation fails with
`TYPE_CHECK_FAILED` when definite errors are found.

---

## 5. Runtime Enforcement

Runtime enforcement occurs at:

### 5.1 Function parameter checks

```python
def foo(x: int):
    return x

foo(42)      # OK
foo("hello") # TYPE_ERROR: Argument 0 expects int but got str
```

### 5.2 Function return checks

```python
def bar() -> int:
    return 42     # OK
    return "hi"   # TYPE_ERROR: Function returns str but expected int
```

### 5.3 Global variable checks

Module-level annotated variables are enforced on every assignment:

```python
value: int = 0

def dynamic():
    return "hello"

value = dynamic()  # TYPE_ERROR: Cannot assign str to global 'value' of type int
```

The type is fixed at the first annotated assignment. Subsequent
assignments (annotated or not) are checked against it.

### 5.4 Typed instance field checks

Fields declared with `field x: Type` in a class body are enforced on
every write (constructor initialization and reassignment):

```python
class Foo:
    field x: int
    def __init__(self, v):
        self.x = v   # TYPE_ERROR if v is not int

obj = Foo("hello")   # TYPE_ERROR: Cannot assign str to field 'x' of type int
```

Typed class attributes (`count: int = 0`) are also enforced on write.

### 5.5 Local variable checks

Function-local annotated variables are enforced on every store to the
affected instruction:

```python
def foo():
    x: int = 0
    def dynamic():
        return "hello"
    x = dynamic()   # TYPE_ERROR: Cannot assign str to local variable of type int
```

The type persists for the variable for the rest of its scope — all
subsequent stores (annotated or not) are checked. The metadata is tied
to the specific STORE_LOCAL instruction (via `SECTION_LOCAL_TYPES`),
so it remains correct when VM local slots are reused.

### 5.6 Enforcement rules

- Unknown types skip enforcement (dynamic behavior preserved)
- Unannotated functions/globals/fields/locals have no runtime checks
- `int` → `float` widening is allowed at runtime
- Union types accept any member
- Nullable types (`T | None`) accept `T` or `None`
- Violations produce guest-facing `TYPE_ERROR` (no host exceptions)

---

## 6. PBC Metadata

Type annotations are stored in optional PBC sections:

| Section | ID | Flags | Description |
|---------|-----|-------|-------------|
| `SECTION_TYPES` | `0x0103` | 2 (optional) | Function type metadata (params + return) |
| `SECTION_GLOBAL_TYPES` | `0x0104` | 2 (optional) | Global variable type annotations (slot → type) |
| `SECTION_FIELD_TYPES` | `0x0105` | 2 (optional) | Instance field and class attribute types ((class, field) → type) |
| `SECTION_LOCAL_TYPES` | `0x0106` | 2 (optional) | Per-instruction local variable types ((functionId, bytecodeOffset) → type) |

Both sections use a compact binary format for `TypeDescriptor`
serialization. Modules without annotations have no type sections, and
V1 output remains byte-for-byte identical.

### 6.1 ClassRef identity

`ClassRef` descriptors carry canonical class identity: a class name plus
an optional defining module name.

```java
ClassRef("Player", Optional.empty())           // local class "Player"
ClassRef("Player", Optional.of("entities"))    // "entities.Player"
ClassRef("Player", Optional.of("enemies"))     // "enemies.Player"
```

Two `ClassRef` values are equal (and therefore assignable) only when both
the class name and module name match. Same-named classes from different
modules are **distinct types**.

### 6.2 Module-qualified type syntax

Type annotations support dotted module-qualified names:

```python
value: entities.Player = make_player()
other: enemies.Player = make_enemy()
```

The parser accepts dotted identifiers; the TypeResolver splits on the
last dot to produce a module-qualified `ClassRef`.

### 6.3 Import resolution

When a class is imported via `from module import Class`, the compiler
resolves the annotation to the **defining module's** canonical identity:

```python
from entities import Player
value: Player = make_player()   # resolved to entities.Player
```

The compiler uses its import table (`importedNameToModule`) to map the
imported binding name to the source module. Re-exports preserve the
original defining module identity.

### 6.4 PBC encoding

`ClassRef` descriptors are serialized using name-table indices:

| Kind | Encoding | Description |
|------|----------|-------------|
| `3` | `u32 nameIndex` | Local class reference (backward compatible) |
| `6` | `u32 moduleNameIndex, u32 classNameIndex` | Module-qualified class reference (new) |

The encoder **fails with a compilation error** if a name is not present
in the names table — it never emits an unresolved sentinel. The decoder
rejects:
- The `0xFFFFFFFF` sentinel index
- Out-of-bounds name indices
- Truncated descriptors

### 6.5 Runtime identity

At runtime, `valueToTypeDescriptor()` produces module-qualified `ClassRef`
values when the defining class's module view has a module name:

- **Primary module**: module name is empty → local `ClassRef(className)`
- **Imported modules**: module name is set to the import name at load
  time → module-qualified `ClassRef(className, Optional.of(moduleName))`

This ensures runtime type checks agree with compile-time expectations:
- A `Player` object from the `entities` module produces
  `ClassRef("Player", Optional.of("entities"))`
- A `Player` object from the primary module produces
  `ClassRef("Player", Optional.empty())`
- Same-named classes from different modules are distinct at runtime

Module identity is set when the module is loaded by the module loader and
remains stable for the lifetime of the session. It does not depend on
transient module cache indexes.

---

## 7. Security and Limits

- **Nesting depth**: Maximum 16 levels
- **Union size**: Maximum 8 members
- **Type records**: Bounded by module function/global count
- **Malformed metadata**: Rejected deterministically at load time with
  `TYPE_METADATA_INVALID`
- **No host access**: Type resolution never uses Java reflection,
  filesystem, or network
- **No silent failures**: Unresolvable ClassRef names fail compilation
  rather than producing `<unresolved>` placeholders

---

## 8. Test Coverage

| Test class | Tests | Coverage |
|------------|-------|----------|
| `TypeAnnotationParserTest` | 9 | Parameter, return, variable, union, nullable, collection annotations |
| `TypeCheckerTest` | 31 | Static assignment, return, call-arg, keyword-arg, override, fall-through, union, nullable checks |
| `TypeCheckerIntegrationTest` | 7 | Public compiler-path integration |
| `TypeMetadataTest` | 16 | PBC embedding, codec round-trip, ClassRef identity (incl. module-qualified), adversarial malformed rejection |
| `RuntimeTypeEnforcementTest` | 27 | Parameter/return/global/field/local checks, unions, nullable, widening, dynamic fallback |

Total: **90 type-system tests**, all passing. Full suite: **1043/1046**
passing (3 pre-existing OS resource failures unrelated to Stage 6;
these pass in CI where the OS package resource is available).

---

## 9. Deferred Capabilities and Owner-Approval Requirements

### Implemented in Stage 6

- Static type checking (assignments, returns, call args, keyword args,
  operators, collections, method overrides)
- Runtime enforcement at function boundaries (params, returns)
- Runtime enforcement for module-level globals
- Runtime enforcement for typed instance fields and class attributes
- Runtime enforcement for function-local variables (per-instruction)
- ClassRef identity hardening (no `<unresolved>` sentinel)
- **Module-qualified class identity**: canonical `ClassRef` with
  defining module name, dotted type syntax, PBC kind=6 encoding,
  compiler import resolution to defining module
- **Runtime canonical identity**: `valueToTypeDescriptor()` produces
  module-qualified `ClassRef` for objects/classes from imported modules;
  primary module classes remain local

### Requires Owner Approval (PBC format / architectural change)

1. **Multi-hop re-export identity resolution** — The compiler resolves
   direct imports via `importedNameToModule`. Multi-hop re-export chains
   (e.g., `middle` re-exports from `original`) require the module loader
   to resolve the original defining module through the re-export graph.
   This requires module loader architecture changes.

### Deferred (documented limitations)

2. **Method override checking across modules** — Only checks overrides
   within the same module (where both class definitions are visible
   to the TypeChecker).
3. **Generic type variables** — Not yet supported.
4. **Type narrowing** — No control-flow-based type refinement.
5. **Generator yield vs return type distinction** — Not yet separated.
6. **Variadic call arg static checking** — `*args`/`**kwargs` expansion
   is runtime-only; positional args before variadic are checked.
