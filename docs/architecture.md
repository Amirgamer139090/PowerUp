# Power Up! architecture

## Platform and workspace

- Minecraft: Java Edition 1.21.11
- Mod loader: NeoForge 21.11.48
- Gradle plugin: ModDevGradle 2.0.150
- Gradle wrapper: 9.2.1
- Java toolchain: 21
- Parchment mappings: 2025.12.20 for Minecraft 1.21.11
- Mod ID: `powerup`
- Base package: `dev.powerup`
- Initial version: `0.1.0-alpha.1`

The workspace is based on the official `NeoForgeMDKs/MDK-1.21.11-moddevgradle` mirror. The mod metadata template is `src/main/templates/META-INF/neoforge.mods.toml`; Gradle expands it into the mod JAR.

## Module boundaries

`dev.powerup.language`, `dev.powerup.language.ast`, `dev.powerup.compiler`, `dev.powerup.blueprint`, `dev.powerup.hardware`, `dev.powerup.runtime`, `dev.powerup.runtime.vm`, `dev.powerup.runtime.scheduler`, `dev.powerup.runtime.pbc`, `dev.powerup.runtime.storage`, `dev.powerup.runtime.device`, `dev.powerup.runtime.computer`, `dev.powerup.runtime.network`, and `dev.powerup.runtime.energy` are JDK-only packages. They do not import Minecraft, NeoForge, logging, or other platform APIs. `dev.powerup.integration.neoforge` and its `dev.powerup.integration.neoforge.client` subpackage are the dedicated NeoForge integration layers and are the only packages that import Minecraft/NeoForge APIs beyond the mod entrypoint; `dev.powerup.PowerUpMod` remains the mod entrypoint. The runtime packages contain the value model, logical resource-accounting foundation, bounded managed heap, PBC model/codec/verifier, bounded VM with incremental sessions, host-driven cooperative scheduler, persistent storage, checkpoint/restore support, a host-side device capability layer, and a platform-independent energy model (`EnergyStore`, `FuelValues`, `EnergyConstants`). The compiler package translates the immutable AST into decoded PBC modules without performing file I/O.

The Ultimate Computer System Stage 1 hardware foundation in `dev.powerup.hardware` separates immutable hardware models from UUID component instances. It provides typed category specifications, deterministic revision-aware registration, validated custom instance names and condition state, bounded versioned codecs, and a minimal NeoForge item data-component adapter without changing the canonical language runtime.

The language engine currently provides lexical analysis, parsing, an immutable AST, contextual AST validation, compile-time name resolution with capture metadata, supported-subset AST-to-PBC compilation, and bounded VM execution for verified modules. It does not expose host filesystem access, process execution, Java reflection, arbitrary Java access, Internet/host networking, or arbitrary Minecraft world access. The M27 wired computer transport is a separate server-authoritative device capability behind deterministic execution budgets; see [the wired-network contract](runtime/wired-network.md).

## Language and runtime documentation

The [language specification](language-specification.md) records the target language-v1 decisions and the distinction between implemented and planned features. The [runtime documentation index](runtime/README.md) links to the authoritative contracts for values, name resolution, execution, exceptions, bytecode, memory, storage, scheduling, device APIs, and security.

The implemented front-end pipeline is lexer → parser → contextual validator → name resolver → AST-to-PBC compiler → canonical PBC codec/`PbcVerifier` → bounded VM and incremental sessions → host-driven cooperative scheduler → bounded persistent storage and checkpoint/restore → host-side device capability contexts. The compiler runs the existing validator and resolver, constructs canonical constant/name/function metadata, emits and relocates instructions, computes exact stack requirements, and calls `PbcVerifier` before returning a successful result. Every public VM execution entry point verifies its input again before creating an execution context. The JDK-only runtime value foundation is also implemented: primitive values, strings, mutable collections, lazy ranges, iterators, equality/identity operations, and logical resource accounting. The [PBC v1.0 specification](runtime/bytecode-specification.md) defines the binary format, instruction set, metadata, and verifier contract. `PbcVerifier` verifies an already-decoded immutable `PbcModule`, including metadata, instructions, control flow, stack effects, exceptions, captures, features, and static limits. The remaining execution pipeline after storage is capability-checked adapters → NeoForge. The runtime includes a bounded managed heap with iterative mark-and-sweep collection at VM safe points. PBC file encoding/decoding, JDK file storage, persistent value graphs, VM/scheduler/device checkpoints, atomic recovery, host-side device API/capability contracts, and the NeoForge computer integration are implemented: `dev.powerup.runtime.computer` provides validated hardware profiles and computer session management, while `dev.powerup.integration.neoforge` provides the `powerup:computer` block/block entity, persistent identity and state, transactional energy, bounded server-tick scheduling, NBT storage, and server-authoritative interaction. See [the NeoForge integration guide](integration/neoforge.md). Guest device binding uses the existing capability-checked bridge, and M27 adds the wired computer network adapter; other real device APIs remain deferred.

## Blueprint graph model and compiler

`dev.powerup.blueprint` is a separate JDK-only visual source model and compiler. M17 implements immutable graphs, nodes, pins, connections, identifiers, versions, metadata, positions, validation limits, diagnostics, and structural validation. M18 adds immutable node type and pin definitions, a deterministic concurrent node registry, exact/explicit-conversion pin compatibility, a 12-definition built-in catalog, and registry-aware graph validation. M19 adds deterministic graph-to-AST compilation for those built-ins, including data-flow and execution-flow analysis, structured diagnostics, source mappings, resource limits, and generated-name collision prevention. M20 adds `dev.powerup.blueprint.editor`: immutable editing snapshots, bounded undo/redo, selection and viewport state, a deterministic `BPG1` codec/repository/service, draft saves, and explicit server-side compilation. The NeoForge layer adds bounded request/sync payloads, persistent single-owner/read-only computer sessions, and a Vanilla screen with toolbar, palette, canvas, inspector, and diagnostics. Blueprint is not a second programming language and has no runtime of its own. The implemented pipeline is visual editor → Blueprint graph → structural and registry-aware validation → Graph-to-AST compiler → the existing AST → the existing compiler → PBC → the existing VM. Node positions are metadata only and never affect execution order. See [the Blueprint graph model contract](blueprint-graph-model.md), [the node registry contract](blueprint-node-registry.md), [the compiler contract](blueprint-compiler.md), and [the editor contract](blueprint-editor.md).

## Lexical model

`Lexer.lex(String)` returns a `LexerResult` containing immutable token and diagnostic lists.

- `SourceLocation` uses a zero-based character `offset` and one-based `line` and `column` values.
- `Token` contains a `TokenType`, exact source `lexeme`, and `SourceLocation`.
- `LexicalDiagnostic` contains a stable diagnostic `code`, human-readable `message`, and `SourceLocation`.
- `LexerResult.hasErrors()` reports whether any lexical diagnostic was produced.

`=` is `ASSIGN`, `==` is `EQUAL_EQUAL`, and `!=` remains `NOT_EQUAL`; assignment and equality are distinct token types.

The supported lexical subset includes identifiers, the declared keyword set, decimal and base-prefixed integers, decimal floating-point literals, single-line quoted strings with backslash escapes, operators, punctuation, comments, indentation, and end-of-file tokens.

Blank and comment-only lines do not produce structural tokens. Newlines inside brackets are treated as continuation whitespace. At a logical line boundary the lexer emits `NEWLINE`; indentation changes emit `INDENT` and `DEDENT`; `EOF` is always last.

Indentation is compared using visual columns with tab stops every eight characters. Tab indentation produces `TAB_INDENTATION`; use spaces for deterministic source formatting. A dedent to an unknown width produces `INCONSISTENT_DEDENT` and leaves the indentation stack unchanged for recovery.

Other lexical diagnostic codes are:

- `ILLEGAL_CHARACTER`
- `UNTERMINATED_STRING`
- `INVALID_NUMBER`
- `UNMATCHED_DELIMITER`
- `UNCLOSED_DELIMITER`

Invalid tokens are omitted from the token stream when possible so later stages do not consume invalid literals. Delimiter and indentation diagnostics retain source locations for tooling.

## Immutable AST

`src/main/java/dev/powerup/language/ast/Ast.java` contains the complete AST model. A sealed `Node` interface is extended by sealed `Statement` and `Expression` interfaces. Java 21 records implement the concrete nodes, including:

- `Program`, `Assignment`, `ExpressionStatement`, `FunctionDefinition`, `IfStatement`, `ElifBranch`, `WhileStatement`, `ForStatement`, `ReturnStatement`, `BreakStatement`, `ContinueStatement`, and `PassStatement`
- `Literal`, `Name`, `UnaryExpression`, `BinaryExpression`, `ComparisonExpression`, `FunctionCall`, and `AttributeAccess`

Every node preserves a `SourceLocation`. Collections are defensively copied with `List.copyOf`, and values are non-null. AST nodes contain no Minecraft objects, NeoForge objects, mutable runtime state, or execution capabilities.

### AST source-location convention

Every `location()` identifies the first syntactic token that begins that AST node:

- Assignment starts at its target identifier; expression statements start at their expression.
- Binary and comparison expressions start at the left operand, never at the operator.
- Unary expressions start at the unary operator, including `not`.
- Function calls start at the callee; attribute accesses start at the object expression.
- Function definitions, if statements, elif branches, while statements, for statements, returns, break, continue, and pass start at their respective keywords.
- Literals and names start at their own tokens.
- A program starts at its first statement; an empty program starts at `EOF`.

Parentheses are grouping syntax only: they do not create AST nodes or change the enclosed node's location. The `SourceLocation` offset, line, and column meanings are unchanged.

Literal nodes retain their kind and source lexeme. Binary and comparison nodes use dedicated operator enums. A return without a value uses `Optional.empty()`. An `IfStatement` stores ordered `ElifBranch` records and uses an empty `elseBody` list when no `else` clause exists.

## Recursive-descent parser

`Parser.parse(List<Token>)` is the public entry point:

```java
LexerResult lexed = Lexer.lex(source);
ParseResult result = Parser.parse(lexed.tokens());
Ast.Program program = result.program();
List<ParserDiagnostic> diagnostics = result.diagnostics();
boolean failed = result.hasErrors();
```

The parser is hand-written and deterministic. It copies the supplied token list, synthesizes an EOF token only when the input is empty or lacks one, and never mutates the caller's list. `ParseResult` contains a complete or recovered partial `Program` and an immutable list of `ParserDiagnostic` values. Lexical and parser diagnostics remain separate layers.

The grammar is documented in [the language grammar](language-grammar.md). The implementation supports assignments, expression statements, returns, break, continue, pass, if/elif/else, while, for, and function definitions, including nested blocks and nested functions. Expressions support literals, names, parentheses, calls, attribute accesses, unary operators, binary operators, comparisons, and right-associative exponentiation.

### Operator precedence

From lowest to highest: `or`, `and`, `not`, one comparison, addition/subtraction, multiplication/division/floor division/modulo, unary `+`/`-`, exponentiation, then postfix attribute access and calls. Subtraction and division are left-associative; exponentiation is right-associative. Chained comparisons are rejected.

### Parser diagnostics

`ParserDiagnostic` contains a stable `code`, human-readable `message`, and `SourceLocation`, separately from `LexicalDiagnostic`. Parser codes include:

- `EXPECTED_COLON`, `EXPECTED_NEWLINE`, `EXPECTED_STATEMENT`, and `EXPECTED_DEDENT`
- `EXPECTED_EXPRESSION`, `EXPECTED_CLOSING_PARENTHESIS`, `EXPECTED_ATTRIBUTE`, `EXPECTED_IDENTIFIER`, and `EXPECTED_IN`
- `INVALID_PARAMETER`
- `UNEXPECTED_INDENT`, `UNEXPECTED_DEDENT`, and `UNEXPECTED_TOKEN`
- `UNSUPPORTED_SYNTAX` and the generic `EXPECTED_TOKEN`

Unsupported Python features are rejected explicitly. Keywords outside the supported subset remain available as lexer tokens for forward compatibility, but are not parser features.

### Error recovery

Statement parsing uses an internal failure signal to abandon only the malformed statement. Recovery synchronizes at `NEWLINE`, `DEDENT`, or `EOF`, preventing infinite loops and allowing unrelated later statements to be parsed. Top-level unexpected indentation and dedentation are reported and skipped. Compound-suite recovery can retain a partial body and continue with following statements. The resulting AST is therefore partial when diagnostics are present, never silently complete.

## Contextual AST validation

`Validator.validate(Ast.Program)` accepts the immutable AST and returns a `ValidationResult` containing an immutable list of `ValidationDiagnostic` values. The pipeline is lexer → parser → validator. Parser diagnostics and validation diagnostics remain separate layers.

The validator performs deterministic depth-first traversal in source order and never mutates the AST. Each diagnostic uses the offending node's exact `SourceLocation` and one of these stable codes:

- `RETURN_OUTSIDE_FUNCTION`: `return` appears outside every function definition.
- `BREAK_OUTSIDE_LOOP`: `break` appears outside a `while` or `for` loop in the current function/program context.
- `CONTINUE_OUTSIDE_LOOP`: `continue` appears outside a `while` or `for` loop in the current function/program context.

Function definitions establish a fresh function context and reset the enclosing loop depth. Entering a loop increases the loop depth only for that function/program context. Nested functions therefore do not inherit an outer function's loop context, while loops inside a function are validated normally. If/elif/else branches preserve the enclosing context.

`ValidationResult.hasErrors()` reports diagnostics, and `isValid()` reports a diagnostic-free result. The validator does not perform name resolution or undefined-variable detection. `NameResolver` is a separate compile-time pass that produces immutable scopes, symbols, binding references, and capture metadata; see [name resolution](runtime/name-resolution.md). Function-call signature resolution, type checking, type inference, guest import resolution, and guest device binding remain deferred. Host-side device API contracts and resource budgets are implemented separately. The JDK-only cooperative scheduler is implemented separately for verified in-memory sessions. AST-to-PBC compilation and bounded VM execution are implemented separately as described below. Their target contracts are documented in the [language specification](language-specification.md) and [runtime index](runtime/README.md).

## AST-to-PBC compiler

`dev.powerup.compiler.Compiler` exposes `compile(Program)` and `compile(Program, CompilerOptions)`. It returns an immutable `CompilationResult` containing either a decoded `PbcModule` or deterministic `CompilationDiagnostic` values with stable compiler codes and source locations. `CompilerOptions` supplies the built-in registry, PBC verification profile, and recursion declaration. Compilation is JDK-only and does not read or write files.

The compiler supports the current AST statement and expression forms: assignments, expression statements, literals, names, unary minus and `not`, arithmetic and comparisons, short-circuit `and`/`or`, if/elif/else, while, for, break, continue, pass, function definitions, calls, returns, attribute access, nested functions, lexical capture metadata, `try`/`except`/`else`/`finally`, and expression `raise`. It emits dense PBC-local function and slot identifiers rather than persisting resolver IDs. Constants and names are deduplicated and canonically ordered; labels and exception records are relocated after unreachable instructions are removed; and `max_stack` is computed by data-flow analysis. Every successful module is admitted only after `PbcVerifier` accepts it.

Unary plus is currently diagnosed as `UNSUPPORTED_AST`: PBC v1.0 has no unary-plus opcode, and an identity or arithmetic substitute would not preserve the language's type and signed-zero semantics. Collection literals, subscription, imports, `global`, and `nonlocal` remain outside the current parser/AST and are not compiled. Bare `raise` and advanced exception features are also rejected. The compiler does not implement guest device binding; PBC file coding, managed-heap collection, cooperative scheduling, storage, checkpointing, and host-side device capabilities belong to the runtime and are described separately below.

## Bounded stack VM

`dev.powerup.runtime.vm.VirtualMachine` provides `execute(PbcModule, VmExecutionProfile)` and `executeFunction(PbcModule, String, List<Value>, VmExecutionProfile)`, with default-profile overloads. `execute` runs module initialization and returns `None`; `executeFunction` runs the same verified module initialization and then invokes a named global closure, returning its actual value. `VmExecutionResult` contains a deterministic status, an optional value, structured diagnostics, and an immutable snapshot of initialized module globals for side-effect inspection.

The VM decodes the already-verified in-memory instruction stream into explicit function and frame representations. It uses an iterative interpreter loop and an explicit call-frame stack; guest recursion never consumes Java call-stack frames. Locals and parameters are initialized per frame. Captured variables use shared `VmCell` objects, and each closure retains only the capture cells required by its function subtree plus the parent links needed for free-variable depth forwarding. It does not retain an entire discarded frame or uncaptured locals.

The supported execution set covers the compiler-emitted constants, stack, variable, arithmetic, comparison, jump, iteration, function, return, exception, and halt instructions, plus identity comparisons and iterator advancement. `int`, `iter`, `len`, `next`, `range`, and the closed guest-exception constructors are implemented using the existing value model. One instruction costs one deterministic budget unit. Instruction count, guest call depth, operand stack size, logical allocation bytes, collection elements, exception nesting, and call arguments are bounded by `VmExecutionProfile` and the PBC profile. Logical accounting is not an exact JVM heap measurement. The runtime's bounded managed heap performs iterative mark-and-sweep collection at instruction safe points using explicit VM roots; it reclaims logical guest ownership, not JVM heap memory directly.

Every public execution entry point calls `PbcVerifier` exactly once before execution and preserves verifier diagnostics on rejection. `VirtualMachine.createSession` provides the verified incremental API: `VmExecutionSession.runSlice` preserves frames, stacks, instruction position, closures, iterators, and pending exception/`finally` state across bounded slices. `LOAD_ATTR` is recognized but denied with `UNSUPPORTED_FEATURE` until a capability adapter exists; it never exposes host objects. Collection and import opcodes fail explicitly instead of acting as no-ops. `SETUP_EXCEPT`, `SETUP_FINALLY`, `RAISE`, and `END_FINALLY` implement guest dispatch and pending `finally` actions.

`dev.powerup.runtime.scheduler.Scheduler` owns independent verified sessions with deterministic round-robin dispatch, instruction quanta, cycle budgets, logical deadlines, admission limits, host-requested cancellation, and versioned checkpoint/restore for ready and waiting tasks. `YIELD` suspends a scheduler-controlled session at the next instruction; legacy synchronous execution reports `SCHEDULER_UNAVAILABLE`. Cancellation uses non-ordinary `CancelledError`, runs required `finally` cleanup, and cannot be suppressed by ordinary handlers or control transfers. Each task has an isolated managed heap and remains visible to GC while active or waiting. Source-level `yield`, event waits, guest device binding, and non-computer real device adapters remain deferred. Host-side device execution contexts, device checkpoints, and bounded NeoForge server-tick integration for computers are implemented.

## PBC bytecode verification

`dev.powerup.runtime.pbc.PbcVerifier` accepts an immutable decoded `PbcModule` through `verify(module)` or `verify(module, profile)`. It returns an immutable `PbcVerificationResult` containing deterministically ordered `PbcDiagnostic` values with stable `PBC_*` codes, function IDs, and bytecode offsets. The verifier is independent of Minecraft and NeoForge and uses only JDK APIs.

Verification covers module/metadata and section sizes, bounded instruction decoding, references and jumps, per-function control flow with a bounded exceptional-CFG fixpoint, iterative stack data flow, exception regions and handler stack states, closure capture forwarding, feature flags, and static resource/profile limits. It recomputes maximum stack depth and rejects unreachable instructions. The verifier input is not a file: PBC file decoding and footer/CRC verification are separate codec stages; host-side device capability checks are a separate implemented runtime layer, while guest binding remains future work. The compiler and every public VM entry point use this verifier before producing or executing a module. See [the bytecode specification](runtime/bytecode-specification.md) for the authoritative format and verifier contract.

## Build and test

```bash
./gradlew build
./gradlew test
```

On memory-constrained machines, use ModDevGradle's binary-patch pipeline:

```bash
CI=true ./gradlew build
CI=true ./gradlew test
```

NeoForm's default Vineflower decompilation pipeline requests a 4 GiB heap. The `CI=true` pipeline skips Minecraft decompilation/recompilation and applies binary patches instead; GitHub Actions also uses this mode automatically. The trade-off is that Minecraft source jars are not generated in this mode.

The lexer, parser, validator, name-resolver, compiler, VM, runtime-value, managed-heap, PBC codec/verifier, storage, checkpoint, and scheduler tests run without launching Minecraft. `CompilerTest` and `ExceptionCompilerTest` cover emission, metadata, control flow, closures, exception tables, diagnostics, determinism, limits, and verifier admission. `VirtualMachineTest` and `VmExceptionTest` cover actual values, side effects, frames, closures, built-ins, invalid PBC, unsupported instructions, resource boundaries, handler matching, propagation, and `finally` precedence. `ManagedHeapTest` covers allocation ownership, roots, cycles, deep graphs, iterators, exception contexts, exact reclamation, and collector bounds. `VmGarbageCollectionTest` covers safe-point collection during loops, closures, and exception unwinding. `SchedulerTest` covers session slices, round-robin fairness, quanta, voluntary `YIELD` (including inside `finally`), pending returns/exceptions, closures and iterators, logical deadlines, cancellation, admission and overflow limits, failure isolation, and GC root retention. `LexerTest` covers lexical behavior and the assignment/equality token correction. `ParserTest` inspects AST structure, precedence, nesting, immutability, diagnostics, recovery, and unsupported syntax. `AstLocationTest` checks exact source locations. `ValidatorTest` covers contextual return, break, and continue rules, nested scopes, deterministic diagnostics, and immutability. `NameResolverTest` covers lexical scopes, binding categories, shadowing, nested captures, built-ins, unknown globals, diagnostics, determinism, and immutability. `RuntimeValueModelTest` covers primitive values, exact numeric equality, collections, Unicode strings, ranges, iterators, cyclic equality, identity, and resource limits. `PbcVerifierTest` uses hand-built decoded modules to cover valid arithmetic, control flow, closures, exceptions, modules, malformed instructions, stack analysis, limits, determinism, and immutability. `PbcCodecTest`, `FileStorageBackendTest`, `PersistentDataCodecTest`, `VmCheckpointTest`, `SchedulerCheckpointTest`, and `CheckpointStoreTest` cover canonical round trips, malformed input, atomic recovery, cyclic graphs, suspension/restoration, compatibility, and scheduler checkpoints. `DeviceApiTest` and `DeviceCheckpointTest` cover capabilities, revocation, domain APIs, host-reference rejection, quotas, network/storage isolation, adapter failures, and device checkpoint revalidation. `ComputerRuntimeTest` covers hardware profile validation/conversions, codec round trips and corruption, computer program install/start/stop/tick, stale context rejection, and checkpoint delegation. `ComputerStorageBackendTest`, `ComputerEnergyHandlerTest`, and `ComputerTickScheduleTest` cover the NeoForge integration contracts: storage generations/quotas/corruption, transactional energy limits and zero-energy behavior, and bounded round-robin tick selection. `BlueprintGraphModelTest` and `BlueprintGraphValidatorTest` cover immutable graph construction, deterministic ordering, defensive copies, structural relationships, diagnostics, cycles, and resource limits. `BlueprintNodeRegistryTest` and `BlueprintRegistryGraphValidatorTest` cover definitions, registry concurrency and snapshots, pin compatibility, built-ins, and registry-aware validation. `BlueprintCompilerTest` and `BlueprintCompilerValidationTest` cover M19 AST lowering, data and execution flow, diagnostics, limits, source mappings, determinism, and end-to-end PBC verification. `BlueprintEditorTest`, `BlueprintEditorServiceTest`, and `BlueprintEditorProtocolTest` cover M20 editing, drafts, persistence, generations, corruption, real compiler/PBC integration, payload round trips, and bounds. These tests run without launching Minecraft; no in-game/GameTest verification has been performed.

## Current limitations

- Guest device binding is not implemented: the VM still denies `LOAD_ATTR`, and guest import syntax is absent, so in-game programs cannot yet call device operations. The NeoForge computer integration is implemented and tested at the contract level only; no Minecraft server launch or GameTest has been performed.
- Name resolution is compile-time; the bounded VM implements runtime frames, shared cells, closure execution, runtime uninitialized-local/global errors, and bounded safe-point garbage collection for the supported subset. Computer devices are drivable only through host-side contexts until guest binding lands.
- The runtime documents distinguish the implemented value, verifier, and bounded-VM foundations from target design contracts. The grammar is intentionally a subset of Python; see [the grammar document](language-grammar.md) for currently supported and planned syntax.
- Triple-quoted strings and explicit backslash line continuation are not supported.
- Chained comparisons, keyword/variadic arguments, trailing commas, and non-identifier assignment targets are not supported by the current parser.
- Bare `raise`, custom exception classes, exception groups, source-level `yield`, event/device waits, and advanced exception chaining are not implemented. Scheduler cancellation is implemented only for incremental sessions.
- Blueprint M17–M20 provide the immutable graph model, registry/validation, graph-to-AST compiler, bounded `BPG1` persistence, editing/undo/redo, and the NeoForge visual editor. Custom-node compiler semantics remain unimplemented. The editor has a persistent single-owner/read-only model and a 16,000-byte graph payload limit; no in-game UI verification has been performed.
- The computer integration supports one installed program and one task per computer, with no terminal or visual operating system. Robotics, machines, sensors, real energy networks, and guest network transport are not implemented. Computer storage is in-memory plus block-entity NBT; there is no asynchronous background disk persistence.

## Future work

Implement guest device binding and additional real capability adapters (robots, machines, sensors, networks) against the [language specification](language-specification.md), [runtime documentation](runtime/README.md), and [NeoForge integration guide](integration/neoforge.md). Extend the implemented Blueprint editor described in [the Blueprint editor contract](blueprint-editor.md) with custom node semantics and real client/server verification. The compiler, PBC codec/verifier, bounded VM, incremental sessions, host-driven scheduler, JDK persistence, checkpoint/restore, host-side device capability layer, NeoForge computer integration, Blueprint graph model/validator, M18 node registry, M19 graph-to-AST compiler, and M20 editor are implemented; guest binding, other device types, and custom Blueprint node semantics remain future work.
