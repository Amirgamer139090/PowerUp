# Power Up! language specification

> **Status:** target language version 1 design contract. The repository currently implements the lexer, token model, source locations, parser, immutable AST, contextual validator, compile-time name resolver, capture metadata, supported-subset AST-to-PBC compiler, runtime value foundation, decoded-PBC verifier, bounded VM with incremental sessions, host-driven cooperative scheduler, host-side device capability layer, and guest-language device access through the `powerup` builtin module namespace, with tests. Collection literal/item syntax, imports, source-level `yield`, and persistence are **planned**, not implemented. The [PBC v1.0 specification](runtime/bytecode-specification.md) defines the bytecode binary format, compiler emission contract, verifier, and supported execution subset. The [language grammar](language-grammar.md) is authoritative for the syntax accepted by the current parser.

## 1. Purpose and conformance status

Power Up! defines one Python-inspired language for every programmable device. Devices differ only in their capabilities, resource profiles, and available module registry entries. The target runtime is a custom Java implementation; CPython is not a dependency or execution engine.

The following labels are used throughout the documentation:

- **Implemented:** present as a JDK-only component and covered by existing tests.
- **Planned v1:** a locked language or runtime decision whose implementation has not been started.
- **Conceptual:** an architectural contract whose binary encoding, API signatures, or numeric constants are intentionally not frozen yet.

A semantic rule in this document does not imply parser or runtime support. A feature becomes implemented only when its front end, runtime, and conformance tests are all present.

## 2. Locked language decisions

| Decision | Target language-v1 contract | Current status |
| --- | --- | --- |
| Dynamic typing | Values carry their runtime types; operations use the value model rather than static type inference. | Value model and supported-subset VM operations implemented; complete language v1 remains planned |
| Mutable collections | Lists and dictionaries are mutable and resource-limited. | Value structures implemented; literals and item assignment remain parser-planned |
| Lexical scoping | Local, enclosing-function, module-global, and built-in scopes use lexical name resolution. | Compile-time resolver and supported-subset VM closure cells implemented; GC and device integration planned |
| Cooperative execution | A central scheduler controls VM instruction execution; programs cannot block the Minecraft tick thread. | Host-driven scheduler and incremental sessions implemented for verified PBC `YIELD`; source-level `yield` and Minecraft integration remain planned |
| Python-like truthiness | The exact false-value set and operand-returning `and`/`or` rules are defined in the [value model](runtime/value-model.md). | Syntax and supported-subset VM evaluation implemented |
| Allow-list imports | Only registered modules allowed by the device profile and capabilities can be imported. | Device APIs are accessible through the `powerup` builtin module namespace (for example, `powerup.energy.state()`). Import statement syntax remains planned; the `powerup` namespace is always available as a builtin and every operation is capability-checked at runtime |
| Exception handling | Programs can use structured exception handling, subject to non-catchable hard enforcement failures. | Supported subset implemented: typed/bare handlers, named bindings, `else`, `finally`, and expression `raise`; bare `raise` and advanced exception features remain excluded |
| Multiple scheduled programs | A device can schedule multiple programs with independent resource budgets. | Multiple isolated scheduler tasks implemented with per-task VM profiles; device-wide resource policy remains planned |
| Stack-based VM | Programs execute through a versioned, verifiable stack-based bytecode design. | PBC v1.0 specified; supported-subset compiler, verifier, bounded VM, incremental sessions, and scheduler implemented; file codec planned |
| Custom Java runtime | Use a custom Java runtime for the VM and runtime services, without CPython. | JDK-only value/VM foundation implemented; complete runtime services planned |
| Deterministic sandbox | Host access is denied by default and capabilities are explicit. | VM default-deny boundary implemented; device capability layer planned; see the [security model](runtime/security-model.md) |
| Independent resource limits | Instruction, memory, storage, and device limits apply to programs and devices independently. | VM and per-task scheduler limits implemented; storage and device limits planned |

## 3. Front end and planned pipeline

The implemented pipeline is:

```text
UTF-8 source at the storage boundary (planned)
    -> Java String lexer (implemented)
    -> token list and lexical diagnostics (implemented)
    -> recursive-descent parser and immutable AST (implemented)
    -> contextual validator (implemented)
    -> compile-time name resolver and capture metadata (implemented)
    -> AST-to-PBC compiler with verifier admission (implemented for the supported subset)
```

The implemented and planned execution pipeline is:

```text
verified in-memory PBC module
    -> bounded VM and incremental sessions (implemented for the supported subset)
    -> PBC file codec (planned)
    -> decoded-PBC verifier at load/admission (implemented for in-memory modules)
    -> host-driven cooperative scheduler (implemented for verified sessions)
    -> capability-checked device adapters (planned)
    -> NeoForge integration boundary (planned)
```

Storage and checkpoint services surround the VM; they are not part of the current Java source tree. See [the architecture overview](architecture.md).

### Front-end status and remaining work

| Feature | Current front-end status | Work required before implementation |
| --- | --- | --- |
| Nested functions | Nested `def` syntax and AST nodes are implemented. Compile-time resolution, capture metadata, closure bytecode emission, and supported-subset VM closure execution are implemented. | Bounded managed-heap collection includes capture graphs; device integration remains planned. Basic nested `def` needs no grammar change. |
| List and dictionary values | List/dictionary literals are rejected. | Add AST nodes, parser productions, validation, bounded runtime collections, and tests. |
| Item assignment and indexing | Only identifier assignment targets are accepted; subscription is rejected. | Add target/expression AST forms, parser support, bounds checks, and mutation rules. |
| String and collection slicing | Subscription and slice syntax are rejected. | Add slice AST/parser support and code-point or collection semantics. |
| Identity comparisons | `is` and `is not` are rejected; the lexer has an `IS` token. | Add AST/operator support, parser productions, and identity runtime rules. |
| Exception handling | `try`, typed/bare `except`, optional `as` bindings, `else`, `finally`, and expression `raise` are implemented. Bare `raise` is rejected. | Advanced exception syntax and active-exception bare re-raise remain deferred; no custom exception classes or exception groups. |
| Allow-list imports | `import`, `from`, and `as` tokens exist, but the parser rejects them. The `powerup` builtin namespace provides device API access without import syntax. | Add AST/parser support for `import` statements if explicit module loading is desired. Device API access through the `powerup` builtin namespace is already implemented and capability-checked at runtime. |
| `range` iteration | Lazy ranges and their iterator protocol are implemented; existing `for` syntax executes them in the bounded VM. | No new `for` grammar is required. |
| `global` and `nonlocal` | Tokens exist but these features are intentionally excluded from v1. | No parser work unless the language requirements change. |

Classes, decorators, lambdas, generators, comprehensions, and arbitrary host imports remain outside v1. Asynchronous syntax is implemented separately for verified PBC V2 modules; see [the async runtime specification](runtime/async-specification.md).

## 4. Language-level contracts

Each contract has one authoritative document; summaries here do not replace it.

### Values, operators, and iteration

The [value model](runtime/value-model.md) defines `None`, `bool`, signed 64-bit `int`, IEEE 754 Binary64 `float`, Unicode `str`, mutable lists and dictionaries, equality, identity, truthiness, numeric edge cases, and iterator invalidation. In particular, boolean is distinct from integer, integer overflow is an error, and strings are indexed by Unicode code point rather than UTF-8 byte or UTF-16 code unit.

### Names and closures

The [name-resolution contract](runtime/name-resolution.md) defines the implemented lexical lookup, local binding, binding references, and capture metadata. The bounded VM implements captured cells, late binding, closure execution, uninitialized-local errors, and safe-point managed-heap collection for the supported subset; device integration remains planned. Version 1 does not support `global` or `nonlocal`.

### Calls and control flow

The [execution-semantics contract](runtime/execution-semantics.md) defines callee/argument evaluation order, positional binding, frames, return behavior, recursion limits, cooperative yields, and program termination. The current validator checks only return/break/continue context; it is not a name resolver or runtime.

### Output

`print(...)` is an implemented built-in, not a user-defined global variable. It accepts zero or more existing runtime values, joins arguments with spaces, and returns `None`. The host computer supplies output through the existing bounded terminal buffer; a VM without an available output handler reports `OUTPUT_UNAVAILABLE`. Output does not provide host filesystem, process, network, or arbitrary Java access.

### Exceptions

The [exception model](runtime/exception-model.md) defines the implemented exception hierarchy, source-ordered matching, unwinding, `finally`, scheduler cancellation, and the distinction between catchable program exceptions and hard resource or security enforcement. The supported syntax is accepted by the current parser and compiler; bare `raise`, custom exception classes, and exception groups remain deferred or excluded. Cancellation is an internal non-ordinary session/scheduler control path, not new source syntax.

### Imports and device capabilities

The [device API contract](runtime/device-api-contract.md) defines the allow-list registry, module identity and versioning, module handles, and the required API definition fields. Importing a module never grants a capability that the device profile does not already grant.

## 5. Versioning and deferred features

This document records semantic decisions, not a claim that language v1 has been released. Bytecode format versions, module API versions, and persistent format versions are independent version axes. The PBC v1.0 binary layout and instruction set are defined in [the bytecode specification](runtime/bytecode-specification.md); the supported-subset compiler, decoded-module verifier, bounded VM, incremental sessions, and host-driven scheduler are implemented, while the file codec remains planned. Unary plus is diagnosed rather than given an unfaithful bytecode lowering because PBC v1.0 has no corresponding opcode.

Deferred or excluded features include CPython embedding, arbitrary Java access, reflection-based execution, host process execution, unrestricted filesystem or network access, Java native object serialization as a persistent format, grapheme-cluster-aware string indexing, Unicode normalization, and deterministic world outcomes when external Minecraft events or other mods affect execution.

## 6. Authoritative documentation map

| Contract | Authoritative document |
| --- | --- |
| Current syntax and AST | [language grammar](language-grammar.md), [architecture](architecture.md) |
| Runtime values and iteration | [value model](runtime/value-model.md) |
| Scope and closures | [name resolution](runtime/name-resolution.md) |
| Calls, frames, and control flow | [execution semantics](runtime/execution-semantics.md) |
| Exceptions and cancellation | [exception model](runtime/exception-model.md) |
| Bytecode and verification | [bytecode specification](runtime/bytecode-specification.md) |
| Memory and garbage collection | [memory management](runtime/memory-management.md) |
| Persistence and checkpoints | [storage specification](runtime/storage-specification.md) |
| Scheduling and resource budgets | [scheduler specification](runtime/scheduler-specification.md) |
| Modules and device APIs | [device API contract](runtime/device-api-contract.md) |
| Sandbox and trust boundaries | [security model](runtime/security-model.md) |
