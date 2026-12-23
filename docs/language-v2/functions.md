# Power Up! — Functions & Function Semantics (Language v1.2 / L2)

> **Status:** Mixed. Lambda expressions, first-class functions, higher-order
> functions, closures, and composition are **implemented and tested** (L2).
> Default parameters, keyword arguments, `*args`, and `**kwargs` are
> **deferred**: they require a PBC v2 format extension (see §6). This document
> records exactly what is implemented, the precise semantics, and the proposed
> bytecode migration for the deferred features.

---

## 1. Implemented function features

### 1.1 First-class functions (E) — IMPLEMENTED

Functions are values. They can be assigned to variables, stored in lists and
dictionaries, passed as arguments, and returned from functions.

```python
def square(x):
    return x * x

operation = square          # assign function to a variable
result = operation(5)       # 25

fs = [square]               # store in a list
result = fs[0](4)           # 16
```

Functions are created by `MAKE_FUNCTION` (which builds a `VmClosure`) and called
by `CALL`. There is no host-language callable escape route: guest functions are
first-class `Value` objects (`VmClosure`), never raw Java callables.

### 1.2 Higher-order functions (F) — IMPLEMENTED

Functions can accept and return other functions.

```python
def apply(operation, value):
    return operation(value)

def double(x):
    return x * 2

result = apply(double, 10)  # 20
```

### 1.3 Lambda expressions (G) — IMPLEMENTED (L2)

Anonymous, expression-bodied functions:

```python
double = lambda x: x * 2
result = double(5)          # 10

# closures capture lexically
x = 10
f = lambda y: x + y
result = f(5)               # 15

# nested / curried
add = lambda x: lambda y: x + y
result = add(3)(4)          # 7
```

**Semantics:**
- A lambda is desugared into a synthetic `FunctionDefinition` (generated unique
  name `<lambda:N>`, the lambda's parameters, and a single `return` of the body
  expression), so it flows through the **existing** function scoping and
  compilation pipeline unchanged — no separate execution engine.
- Parameters are plain positional identifiers only (no defaults, keyword, or
  variadic parameters — those require PBC v2, see §6).
- The body is a **single expression** (not a statement block).
- Lambda parameters and the body are resolved in a fresh function scope; the
  body may reference enclosing variables (lexical capture) and nested lambdas.
- Lambda values are ordinary closures: usable in lists/dicts, as arguments, and
  as return values, with full GC and resource accounting.

### 1.4 Closures and scope correctness (H) — IMPLEMENTED (verified + documented)

The existing closure model is correct and is now covered by dedicated tests:

- **Lexical capture:** a nested function reads an enclosing variable as a free
  variable (captured cell).
- **Shared cell:** multiple closures capturing the same enclosing variable
  observe the same cell; when the enclosing function mutates it, all closures
  see the update.
- **Survival:** a closure keeps its captured cells alive after the enclosing
  function returns (GC retains them).
- **Independent cells per call:** each call to an enclosing function creates a
  fresh captured cell.
- **Recursion:** works for `def` functions and for lambdas that reference
  themselves through an enclosing binding.

**Important scoping rule (no `nonlocal`):** assignments inside a function body
are **hoisted** into that function's scope as locals, shadowing any enclosing
variable of the same name. Therefore:

- A **read-only** reference to an enclosing variable captures it (free
  variable).
- An **assignment** to a name anywhere in a nested function makes it a **local**
  of that function (shadowing the enclosing variable). Reading it before
  assignment raises `UnboundLocalError`.
- Consequently, a nested function **cannot mutate** an enclosing function's
  captured variable; only the enclosing function itself can. This is a
  deliberate, deterministic semantic (documented; `nonlocal` is future work).

### 1.5 Function composition (I) — IMPLEMENTED (via higher-order functions)

No special composition runtime or opcode is needed; composition is expressed
with first-class and higher-order functions:

```python
def compose(f, g):
    return lambda x: f(g(x))

h = compose(double, inc)
result = h(5)               # double(inc(5)) = 12
```

---

## 2. Current argument-binding semantics

Today a guest function call binds arguments **positionally** and requires the
argument count to **exactly equal** the parameter count:

- `CALL` pushes the callable followed by the arguments; the VM binds them to the
  function's parameter slots in order.
- Too few or too many arguments raise `TypeError` (`ARGUMENT_LIMIT_EXCEEDED` for
  the hard cap, `TYPE_ERROR` for count mismatch).
- Recursion is bounded by a per-function declared `recursionLimit` and a global
  `maxCallDepth`.

Host/device functions use a **separate** adapter path (`VmDeviceFunctionValue`
→ `DeviceVmBridge`) and are not subject to guest function arity validation; the
two calling conventions remain cleanly separated.

---

## 3. Deferred features and why (PBC v2 required)

The following requested features **cannot be represented in PBC v1.0** and are
deferred pending a PBC v2 format extension. Per the L2 bytecode-compatibility
rules, this milestone **does not** implement a format migration; the exact
incompatibility and a proposed migration are documented below for owner review.

| Feature | Why PBC v1.0 cannot represent it |
|---|---|
| **A. Default parameters** | The PBC v1.0 `Function` record stores only `parameterCount` and `localSlots(nameIndex, flags)`. There is **no field to store a default value** per parameter, and the `reserved` fields must be zero. The VM also cannot tell *which* missing parameters have defaults. |
| **B. Keyword arguments** | The `CALL` opcode operand is only an **argument count**; it conveys **no parameter names**, so the VM cannot match `f(host="x")` to a parameter by name. |
| **C. `*args` (variadic positional)** | The `Function` record has **no variadic marker**; `LocalSlot` flag bits 2–15 are undefined (using them would reinterpret an existing field). The VM requires `argumentCount == parameterCount`. |
| **D. `**kwargs` (variadic keyword)** | Combines the keyword-name problem (B) with the variadic problem (C). |

A sentinel-based workaround for defaults was considered and **rejected**: it
would require the VM to pre-fill missing parameters with a sentinel and the
compiler to emit sentinel checks, but hand-crafted bytecode could omit those
checks and leak the sentinel — violating the rule that malformed bytecode must
never bypass runtime validation.

### 3.1 Proposed PBC v2 migration (for approval — not implemented)

The full reviewed PBC v2 architecture and migration specification —
header/versioning, signature layout, default-evaluation semantics, CALL
encoding, verifier, compatibility guarantees, checkpoint rules, and migration
strategy — is documented in **[pbc-v2-design.md](pbc-v2-design.md)**
(**DESIGN ONLY**, L2.5/L2.6). In brief, the final recommendation is:

- **Function signature metadata:** dense records in new section `0x0100`, with
  separate declared/positional counts and per-parameter flags
  (`POSITIONAL_ONLY`, `HAS_DEFAULT`, `VARIADIC_POSITIONAL`,
  `VARIADIC_KEYWORD`, `KEYWORD_ONLY`). The existing function record's
  positional `parameterCount` and local-slot flags retain their v1 meanings.
- **Function creation:** reuse `MAKE_FUNCTION`; its existing function ID finds
  the target signature, and the signature's default count determines the v2
  stack effect. **No `MAKE_FUNCTION_V2` is proposed.**
- **Default values:** evaluated once at definition time, left-to-right, and
  stored on the closure; mutable defaults are shared and explicit `None` is
  distinct from a missing argument. The current `VmClosure` and checkpoint
  formats lack this state, so safe implementation requires GC/checkpoint
  extensions or checkpoint refusal (design doc §6.4 and §11).
- **Call convention:** `CALL_V2` (`0x63`) with descriptors in new section
  `0x0101`, so the VM can match keyword arguments and detect
  unknown/duplicate/missing parameters through one centralized guest binder.
- **Verifier and versions:** validate all new metadata and stack effects before
  execution. `formatVersion` selects binary decoding; `languageVersion`
  independently selects language semantics.
- **Compatibility:** v1.0 modules load and execute unchanged on a v2-capable
  VM; the compiler emits v1.0 for programs using only the current subset and
  v2 only when a v2-only feature is used. Conversion v1.0 → v2 is an explicit
  tool step; persisted data is never silently rewritten.

**Owner approval is requested before implementing this migration.**

---

## 4. Limits and security

- Parameter count, argument count, and call depth are bounded
  (`maxParameters`, `maxCallArguments`, `maxCallDepth`); recursion is bounded per
  function and globally.
- Lambda closures are ordinary heap objects under the existing GC and logical
  memory accounting; no host callables, reflection, filesystem, process, or
  network access is exposed to guest code.
- Errors that are normal guest-language failures raise guest exceptions
  (`TypeError` for bad arity / calling a non-function); resource exhaustion
  remains a hard `MEMORY_LIMIT_EXCEEDED` failure.

## 5. Examples

```python
# first-class + higher-order
def apply(op, v):
    return op(v)

def double(x):
    return x * 2

print(apply(double, 10))            # 20

# lambda + closure
d = 10
addd = lambda x: x + d
print(addd(5))                      # 15

# composition
def compose(f, g):
    return lambda x: f(g(x))

def inc(x):
    return x + 1

print(compose(double, inc)(5))      # 12
```
