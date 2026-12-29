# Power Up! name resolution and closures

> **Status:** compile-time name resolution and capture metadata are implemented by `NameResolver`. The bounded VM and its incremental scheduler sessions also implement runtime frames, shared capture cells, closure execution, late binding, and runtime `UnboundLocalError`/`NameError` behavior for the compiler-supported subset. Managed-heap collection includes capture graphs at VM safe points and preserves them across task suspension; device integration remains planned. The current AST and parser are unchanged.

## 1. Implemented compile-time API

The resolver is a separate JDK-only pass after parsing and contextual validation:

```java
LexerResult lexed = Lexer.lex(source);
ParseResult parsed = Parser.parse(lexed.tokens());
ResolutionResult resolved = NameResolver.resolve(parsed.program());
```

The public entry points are:

```java
NameResolver.resolve(Program program)
NameResolver.resolve(Program program, BuiltinRegistry registry)
```

The first method uses the default registry. The second allows a centralized, explicit registry for embedders and tests. Resolution does not execute code or modify the AST.

`BuiltinRegistry.defaults()` contains `int`, `iter`, `len`, `next`, `range`, `print`, and the closed ordinary guest-exception constructor names. The ordinary functions cover conversion, iteration, length, lazy ranges, and host-provided line output; exception constructors are explicit deterministic registry entries rather than arbitrary unknown built-ins. A custom registry has sorted, immutable names and can be supplied through the overload.

`print` is resolved as a built-in, not as a synthetic module global. It writes one bounded line through the optional host `VmOutput` and returns `None`. If no output handler is available or the host rejects the line, execution fails with `OUTPUT_UNAVAILABLE`; it does not grant device capabilities or provide host filesystem, process, or network access.

## 2. Scope and identity model

The scope chain is:

1. **Local function scope**
2. **Enclosing function scopes**, nearest first
3. **Module global scope**
4. **Built-in scope**

The result also contains an explicit built-in root scope so registry symbols have stable identities. The module scope is its child; function scopes are children of their lexical module or function parent. `if`/`elif`/`else`, `while`, and `for` bodies do not create scopes.

`ResolutionResult.scopes()` contains the built-in root, module scope, and function scopes in deterministic ID order. Each `Scope` exposes:

- `id()` and `kind()` (`BUILTIN`, `MODULE`, or `FUNCTION`)
- `parentId()` and `childIds()` for deterministic relationships
- `location()` and, for functions, `function()` containing the originating AST definition
- `localSymbols()` declared in that scope
- `freeVariables()` needed directly or forwarded through that function
- `capturedSymbols()` declared locally and captured by a descendant function

Scope and symbol IDs are deterministic for the same program and registry. They are stable within a `ResolutionResult`; they are not persistent bytecode identifiers.

## 3. Declarations and lookup

Declarations are collected throughout a scope before any references are resolved. This makes classification independent of statement order. The supported binding forms are:

- function parameters;
- assignment targets, including assignments nested in conditionals and loops;
- function definition names in the enclosing scope;
- `for` loop targets, including comprehension targets;
- synthetic comprehension result and iterator bindings.

Nested function bodies and synthetic comprehension functions are collected in their own function scopes, never in the enclosing scope. Blocks do not create bindings scopes of their own. Repeated assignments to one name reuse one symbol and retain its declaration locations. A comprehension's outermost iterable is resolved in the enclosing scope; its targets and remaining clauses are resolved in the synthetic function scope, preserving isolation and closure capture.

Lookup checks the current scope, then enclosing function scopes, then module declarations, and finally the explicit built-in registry. A local declaration shadows every outer declaration, including a built-in, even when the read textually precedes the assignment.

An unknown name is represented by a synthetic module-global `Symbol` with `declared() == false`. Its references use `GLOBAL`; they are not compile-time errors. The bounded VM produces `NameError` when that global cannot be found. Built-in and module declarations take precedence over synthetic globals.

Attribute names are not variable references. For `powerup.robot.move()`, only the object expression rooted at `powerup` is resolved; `robot` and `move` are attribute names.

## 4. Immutable result model

`ResolutionResult` contains:

- `moduleScope()` and the complete `scopes()` list
- `symbols()` for declared symbols, registry symbols, and synthetic globals
- `references()` for resolved binding occurrences
- immutable `diagnostics()`

Convenience methods include `scope(int)`, `symbol(int)`, `referencesInScope(int)`, `hasErrors()`, and `isValid()`.

A `Symbol` exposes its stable `id()`, `name()`, declaring `scopeId()`, `kind()`, `declarationLocations()`, `declared()`, and `captured()`. For a captured symbol, `cellId()` returns the same stable ID as `id()`; uncaptured symbols have an empty `cellId()`. This is compile-time capture metadata only and does not allocate a runtime cell. The compiler translates it into PBC-local cell descriptors rather than persisting resolver IDs.

A `BindingReference` contains the immutable AST `Name` node, resolved `symbolId`, referencing `scopeId`, `AccessCategory`, and `BindingRole`. Its `name()` and `location()` methods delegate to the AST node. Roles are:

- `READ`: an expression reference
- `WRITE`: an assignment target
- `DECLARATION`: a parameter, function name, or `for` target

Access categories are:

| Category | Meaning |
| --- | --- |
| `LOCAL` | A reference to an uncaptured symbol declared in the current function scope |
| `CELL` | A reference to a captured symbol declared in the current function scope |
| `FREE` | A reference to a symbol declared in an enclosing function scope |
| `GLOBAL` | A module declaration or synthetic module-global reference |
| `BUILTIN` | A reference to an explicit registry symbol |

References to module-scope symbols use `GLOBAL`, including references made at module top level. `ResolutionResult` and all contained lists, symbols, scopes, references, and diagnostics are immutable.

## 5. Capture metadata

A reference from a function to a symbol declared in an enclosing function adds that symbol to the referencing function's `freeVariables()`. If several function levels are involved, the symbol is also added to intermediate functions' `freeVariables()` so they can forward the capture. The declaring function's `capturedSymbols()` and the symbol's `captured` flag are updated.

Only bindings actually referenced by a descendant are captured. Unused locals are not retained by this metadata, and complete enclosing environments are never copied. References and capture lists use the same stable symbol IDs, and a captured symbol's `cellId()` provides its stable compile-time cell identity. The implemented compiler distinguishes direct references from forwarded free variables using the reference and scope metadata and translates them into PBC-local slot descriptors.

For example, if `c` nested inside `b` nested inside `a` references `a.x`, then `a.x` is captured, and both `b` and `c` contain `a.x` in their free-variable metadata. If `b` declares its own `x`, lookup stops at `b.x` and `a.x` is not captured.

This is compile-time metadata consumed by the compiler. The resolver itself does not create runtime closures, retain runtime frames, execute late binding, or implement garbage collection; those execution responsibilities belong to the bounded VM.

## 6. Diagnostics and runtime distinctions

`ResolutionDiagnostic` contains a `SourceLocation`, stable `code`, and message. The resolver defines:

- `INVALID_BINDING_STRUCTURE`: for example, duplicate parameters in a directly constructed AST
- `UNSUPPORTED_BINDING_FORM`: an unsupported AST construct reaches the resolver
- `INVALID_SCOPE_RELATIONSHIP`: an inconsistent parent or capture relationship
- `UNKNOWN_EXCEPTION_TYPE`: an exception handler names a type outside the explicit registry
- `RESOLUTION_CONSISTENCY_ERROR`: an internal scope, symbol, or reference consistency failure

Unknown module globals and reads before local assignment do **not** produce resolver diagnostics. The bounded VM produces `NameError` for an uninitialized synthetic global and `UnboundLocalError` for a local or captured binding read before initialization. The resolver does not duplicate the validator's return, break, or continue placement checks.

Typed and bare `except` suites are resolved in the enclosing lexical scope; an `except Type as name` binding is a declaration in that scope and follows the same local/capture rules as other bindings. Exception type names are checked against the explicit registry. The parser continues to reject unsupported imports, classes, generator expressions, bare `raise`, custom exception classes, `global`, and `nonlocal`; those constructs are not given invented resolver semantics. List and dictionary comprehensions instead use the isolated synthetic-function scope described above.

## 7. Implemented runtime closure contract

The compiler and bounded VM use cell-based captured bindings and late binding. A closure retains only the capture cells and parent capture links required by its function subtree after its defining function returns; it does not retain the complete enclosing frame or uncaptured locals. Shared cells make later assignments visible to existing closures, including multi-level capture forwarding and recursive closures. Runtime reads of uninitialized cells produce `UnboundLocalError`, and invalid capture chains produce controlled runtime failures.

The bounded VM supports both synchronous requests and resumable scheduler sessions. The managed heap includes closure/cell graphs in its VM roots and collects them at safe points; scheduler sessions preserve those roots while tasks are active or waiting. Checkpoint persistence preserves closure/cell graphs; host-side device capabilities are implemented separately, while guest device binding and NeoForge integration remain planned; see [memory management](memory-management.md) and [storage specification](storage-specification.md).
