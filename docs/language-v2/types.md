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
- **Call arguments** vs parameter annotations (positional; keyword and
  variadic where statically knowable)
- **Binary/unary operators** for definite primitive incompatibilities
- **Collection literals** for element type consistency
- **Function signatures** for call result types

Diagnostics use codes: `TYPE_MISMATCH`, `RETURN_TYPE_MISMATCH`,
`ARGUMENT_TYPE_MISMATCH`. The compilation fails with `TYPE_CHECK_FAILED`
when definite errors are found.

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

### 5.5 Enforcement rules

- Unknown types skip enforcement (dynamic behavior preserved)
- Unannotated functions/globals/fields have no runtime checks
- `int` → `float` widening is allowed at runtime
- Union types accept any member
- Nullable types (`T | None`) accept `T` or `None`
- Violations produce guest-facing `TYPE_ERROR` (no host exceptions)
- Function-local variable annotations are statically checked but not
  runtime-enforced (local slots are reused; per-instruction metadata
  would be required)

---

## 6. PBC Metadata

Type annotations are stored in optional PBC sections:

| Section | ID | Flags | Description |
|---------|-----|-------|-------------|
| `SECTION_TYPES` | `0x0103` | 2 (optional) | Function type metadata (params + return) |
| `SECTION_GLOBAL_TYPES` | `0x0104` | 2 (optional) | Global variable type annotations (slot → type) |
| `SECTION_FIELD_TYPES` | `0x0105` | 2 (optional) | Instance field and class attribute types ((class, field) → type) |

Both sections use a compact binary format for `TypeDescriptor`
serialization. Modules without annotations have no type sections, and
V1 output remains byte-for-byte identical.

### 6.1 ClassRef identity

`ClassRef` descriptors are serialized using name-table indices. The
encoder **fails with a compilation error** if a class name is not present
in the names table — it never emits an unresolved sentinel. The decoder
rejects:
- The `0xFFFFFFFF` sentinel index
- Out-of-bounds name indices
- Truncated descriptors

This guarantees that every emitted `ClassRef` has a stable, verifiable
reference.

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
| `TypeCheckerTest` | 23 | Static assignment, return, call-arg, fall-through, union, nullable checks |
| `TypeCheckerIntegrationTest` | 7 | Public compiler-path integration |
| `TypeMetadataTest` | 8 | PBC embedding, codec round-trip, ClassRef identity, malformed rejection |
| `RuntimeTypeEnforcementTest` | 21 | Parameter/return/global/field checks, unions, nullable, widening, dynamic fallback |

Total: **68 type-system tests**, all passing. Full suite: **1021/1024**
passing (3 pre-existing OS resource failures unrelated to Stage 6;
these pass in CI where the OS package resource is available).

---

## 9. Deferred Capabilities

1. **Function-local variable runtime enforcement** — Local slots are
   reused; would require per-instruction type metadata
2. **Method override checking** — Static verification of override
   signature compatibility is deferred
3. **Cross-module type identity** — Class references across modules use
   name-based resolution, not canonical module identity
4. **Generic type variables** — Not yet supported
5. **Type narrowing** — No control-flow-based type refinement
6. **Generator return type distinction** — Yielded vs return value types
   are not yet distinguished
7. **Keyword/variadic call arg static checking** — Positional args are
   checked; `*args`/`**kwargs` expansion is runtime-only
