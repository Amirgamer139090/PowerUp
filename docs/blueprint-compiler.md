# Blueprint graph-to-AST compiler

> **Status (M19/M29):** implemented as a deterministic, JDK-only compiler in `dev.powerup.blueprint`. It translates a validated Blueprint graph into the existing `dev.powerup.language.ast.Ast.Program`, including device data calls and M29 machine execution-flow calls. It does not define another AST, language, runtime, bytecode format, PBC opcode, UI, or Minecraft/NeoForge dependency.

## 1. Compilation pipeline

The public entry point is:

```java
BlueprintCompilationResult result = BlueprintCompiler.compile(graph, registry);
BlueprintCompilationResult limited = BlueprintCompiler.compile(graph, registry, limits);
```

The pipeline is:

```text
BlueprintGraph
    -> BlueprintRegistryGraphValidator (M18 structural/registry validation)
    -> BlueprintSemanticAnalyzer (supported types, configuration, data dependencies)
    -> BlueprintExecutionFlowAnalyzer (entry, successors, reachability, paths, cycles)
    -> BlueprintAstGenerator (existing Ast.Program)
    -> existing Validator and NameResolver
    -> BlueprintCompilationResult
```

The existing AST-to-PBC compiler and `PbcVerifier` remain separate stages. A successful Blueprint result contains an `Ast.Program`; callers can pass that program to `dev.powerup.compiler.Compiler` and then verify the resulting module with `PbcVerifier`. M19 tests exercise this complete path; Blueprint compilation itself does not execute a graph or produce PBC directly.

`BlueprintCompilationResult` is immutable. It contains an optional existing `Ast.Program`, an immutable list of structured `BlueprintDiagnostic` values, and immutable `BlueprintSourceMapping` values. Ordinary malformed user graphs return diagnostics rather than throwing exceptions. `BlueprintCompilerLimits` can be supplied to bound compilation work.

## 2. Supported node semantics

The compiler supports the built-in control, constant, math, logic, and registered `powerup:device/` definitions. Other registered custom node types are rejected with `BLUEPRINT_COMPILER_UNSUPPORTED_NODE_TYPE`; device definitions must provide valid module/function metadata. The registry remains an open catalog, but the compiler does not invent semantics for unrelated custom types.

| Node type | Lowering and configuration |
| --- | --- |
| `powerup:control/entry` | Emits a `PassStatement` and requires one execution successor. |
| `powerup:control/sequence` | Emits a `PassStatement` and continues to its single execution successor. |
| `powerup:control/end` | Emits a `PassStatement`; it has no outgoing flow and may terminate multiple incoming paths. |
| `powerup:control/branch` | Emits an `IfStatement` with distinct true and false bodies. `condition` is a required boolean data input. |
| `powerup:constant/integer` | Metadata `value` is a signed decimal integer in the signed 64-bit range. |
| `powerup:constant/boolean` | Metadata `value` is exactly `true` or `false`. |
| `powerup:constant/string` | Metadata `value` is string content; quotes, backslashes, Unicode, and supported escapes are encoded as an AST string literal. |
| `powerup:math/add` | Existing binary `+` expression over two integer inputs. |
| `powerup:math/subtract` | Existing binary `-` expression over two integer inputs. |
| `powerup:math/multiply` | Existing binary `*` expression over two integer inputs. |
| `powerup:math/divide` | Existing floor-division `//` expression, preserving the built-in integer result contract. |
| `powerup:logic/compare` | Existing comparison expression. Metadata `operator` must be one of `==`, `!=`, `<`, `<=`, `>`, `>=`. |
| `powerup:device/*` data nodes | Lower to the declared `powerup.*` device call when their output is demanded by data flow. |
| `powerup:device/machine/start`, `stop`, `configure` | Lower to executable device-call expression statements and continue along the single execution-flow successor. |

Constants are validated and lowered as pure assignments before flow generation. This makes even an unused string or boolean constant deterministic and available to later data-flow resolution. Arithmetic and comparison expressions are generated on demand, using temporary assignments and references rather than reparsing source text.

Branch `if-true` and `if-false` are optional data inputs in the M18 definition, but connecting them is not supported by this flow lowering and produces `BLUEPRINT_COMPILER_INVALID_CONFIGURATION`. Their unconnected defaults are validated but do not create branch bodies or values.

## 3. Data-flow rules

- Connections are resolved through the registered pin definitions; exact data types and explicit M18 compatibility rules remain authoritative.
- Required inputs must be connected unless a definition supplies a valid default. Missing or ambiguous dependencies produce structured diagnostics.
- Data expressions are demand-driven. A source expression is memoized by `(node ID, pin ID)` within the current generated path, so shared dependencies do not cause repeated expression generation in that path.
- Data cycles are rejected with `BLUEPRINT_COMPILER_DATA_CYCLE`. Expression depth and total work are bounded; traversal is iterative where practical and never relies on uncontrolled recursion.
- Generated temporary names use `__blueprint_tmp_<counter>`. The name planner collects graph-visible identifiers, metadata, pin references, and type strings and skips collisions.
- The compiler does not perform arbitrary Java casts, reflection, host-object access, filesystem access, networking, or dynamic class loading.

M18 built-in data outputs use `MULTIPLE` cardinality so one pure value can legitimately feed multiple consumers. This is a backward-compatible catalog correction needed for shared data dependencies; custom SINGLE-output definitions retain their strict cardinality behavior.

## 4. Execution-flow rules

The supported flow subset is intentionally small:

- Exactly one Entry and one End are required.
- Entry and Sequence have exactly one outgoing flow successor.
- Registered device flow nodes, including M29 machine start/stop/configure, have one incoming flow predecessor and exactly one outgoing flow successor; their data inputs are lowered before the call.
- Branch has exactly one `exec-true` and one `exec-false` successor.
- End has no outgoing flow and may have multiple incoming paths.
- Non-End nodes may not have multiple flow predecessors; such joins are rejected as ambiguous.
- Executable control nodes disconnected from Entry are rejected rather than silently dropped.
- Dead-end paths, missing successors, and other invalid paths produce diagnostics.
- Reachable execution cycles produce `BLUEPRINT_COMPILER_EXECUTION_CYCLE`. Disconnected control cycles are reported as disconnected executable nodes. Cycles are not rejected by the M17 structural validator itself.

Built-in Branch and Sequence flow inputs, like End, use `MULTIPLE` graph cardinality. This lets structural validation represent joins and cycles so the compiler can report precise semantic diagnostics. The flow analyzer remains stricter than the graph model and rejects unsupported joins and cycles before AST generation.

## 5. AST generation and source mapping

The generator directly constructs the existing AST records: `Program`, `Assignment`, `PassStatement`, `ExpressionStatement`, `IfStatement`, `Literal`, `Name`, `AttributeAccess`, `FunctionCall`, `UnaryExpression`, `BinaryExpression`, and `ComparisonExpression`. It does not generate Python source strings or create a second AST hierarchy.

Generated nodes use a deterministic synthetic location convention:

- A node at sorted graph index `i` uses `SourceLocation(i, i + 1, 1)` (zero-based offset, one-based line and column).
- The program uses `SourceLocation(0, 1, 1)`.
- `BlueprintSourceMapping` records the node index, original node ID, and node type for every graph node.

The generated program is checked with the existing `Validator` and `NameResolver` before it is returned. Later AST/compiler diagnostics can therefore be related back to the originating Blueprint node through the mapping list.

## 6. Resource and diagnostic limits

`BlueprintCompilerLimits.defaults()` uses:

| Limit | Default |
| --- | ---: |
| Nodes | 1,024 |
| Connections | 8,192 |
| Expression depth | 64 |
| Execution-flow depth | 64 |
| Generated statements | 2,048 |
| Generated identifier length | 64 |
| Diagnostics | 256 |
| Total work units | 1,000,000 |

The M17/M18 validators retain their own structural limits. Compiler limits additionally cover graph size, semantic traversal, generated statements, names, diagnostics, and total work. Exceeding a limit returns `BLUEPRINT_COMPILER_COMPILATION_LIMIT` rather than crashing or publishing a partial successful program.

Stable M19 diagnostic codes are centralized in `BlueprintCompilerDiagnosticCodes`, including unsupported types, invalid configuration/constants/operators, missing or ambiguous data dependencies, data and execution cycles, entry/end and successor errors, disconnected nodes, invalid paths, generated-AST failures, and compilation limits.

## 7. Security and deferred work

The implementation is JDK-only. It has no Minecraft/NeoForge imports, reflection-based dispatch, arbitrary Java execution, host filesystem or network access, and no runtime execution. It does not change PBC v1.0, VM behavior, guest imports, or device capabilities.

M20 implements the visual editor and its separate bounded `BPG1` persistence format; Minecraft-specific screen and payload code remains in the NeoForge integration layer. The editor calls this compiler API and the existing AST compiler/PBC verifier on the server. Graph execution is not part of the compiler API or its tests, and `BPG1` does not modify PBC v1.0. See [the editor contract](blueprint-editor.md).

A future editor can consume the API without knowing AST details:

```java
BlueprintCompilationResult result = BlueprintCompiler.compile(graph, registry);
if (result.isSuccess()) {
    Ast.Program program = result.programOrThrow();
    CompilationResult pbc = Compiler.compile(program);
    // Verify and execute pbc through the existing runtime contracts.
}
```

## 8. Tests

`BlueprintCompilerTest` and `BlueprintCompilerValidationTest` cover the API and immutable results, Entry/End, constants and signed boundaries, all arithmetic and comparison operators, branch and sequence lowering, nested and shared data dependencies, name collision prevention, source mappings, deterministic output, malformed configurations, unknown types and versions, missing inputs, data cycles, execution cycles, disconnected and ambiguous flow, invalid paths, resource limits, and end-to-end AST validation/name resolution/PBC verification. All tests are JDK-only and do not launch Minecraft.
