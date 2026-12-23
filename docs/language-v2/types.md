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
- **Runtime enforcement**: Parameter and return type checks at function
  boundaries
- **Documentation**: Self-describing function signatures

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

# Variable annotation
value: int = 10
numbers: list[int] = [1, 2, 3]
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
| `ClassRef` | User-defined class reference |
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

The static type checker (`TypeChecker`) runs during compilation and
reports **definite** type errors:

```python
value: int = 10       # OK
value: int = "hello"  # ERROR: TYPE_MISMATCH
```

Unknown/dynamic values are preserved:

```python
value = get_dynamic()  # Unknown type
value: int = value     # OK (unknown is always assignable)
```

The checker analyzes:
- Variable annotations vs assigned values
- Literal type inference
- Binary operator result types (int→float widening)
- Collection literal element types
- Function signatures for call return types

---

## 5. Runtime Enforcement

Runtime enforcement occurs at **function boundaries**:

### 5.1 Parameter checks

```python
def foo(x: int):
    return x

foo(42)      # OK
foo("hello") # TYPE_ERROR: Argument 0 expects int but got str
```

### 5.2 Return checks

```python
def bar() -> int:
    return 42     # OK
    return "hi"   # TYPE_ERROR: Function returns str but expected int
```

### 5.3 Enforcement rules

- Unknown types skip enforcement (dynamic behavior preserved)
- Unannotated functions have no runtime checks
- `int` → `float` widening is allowed at runtime
- Union types accept any member
- Nullable types (`T | None`) accept `T` or `None`
- Violations produce guest-facing `TYPE_ERROR` (no host exceptions)

---

## 6. PBC Metadata

Type annotations are stored in an optional PBC section:

| Section | ID | Flags | Description |
|---------|-----|-------|-------------|
| `SECTION_TYPES` | `0x0103` | 2 (optional) | Function type metadata |

The section payload uses a compact binary format for `TypeDescriptor`
serialization. Modules without annotations have no type section, and V1
output remains byte-for-byte identical.

---

## 7. Security and Limits

- **Nesting depth**: Maximum 16 levels
- **Union size**: Maximum 8 members
- **Type records**: Bounded by module function count
- **Malformed metadata**: Rejected deterministically at load time
- **No host access**: Type resolution never uses Java reflection,
  filesystem, or network

---

## 8. Test Coverage

| Test class | Tests | Coverage |
|------------|-------|----------|
| `TypeAnnotationParserTest` | 9 | Parameter, return, variable, union, nullable, collection annotations |
| `TypeCheckerTest` | 14 | Static assignment checking, unions, nullable, widening |
| `TypeMetadataTest` | 4 | PBC embedding, codec round-trip, malformed rejection |
| `RuntimeTypeEnforcementTest` | 11 | Parameter/return checks, unions, nullable, widening |

Total: **38 new tests**, all passing. Full suite: **991/994** passing
(3 pre-existing OS resource failures unrelated to Stage 6).

---

## 9. Deferred Capabilities

1. **Typed instance fields** — Field annotations in class bodies are not
   yet parsed
2. **Method override checking** — Static verification of override
   signature compatibility is deferred
3. **Cross-module type identity** — Class references across modules use
   name-based resolution, not canonical identity
4. **Generic type variables** — Not yet supported
5. **Type narrowing** — No control-flow-based type refinement
6. **Generator return type distinction** — Yielded vs return value types
   are not yet distinguished
