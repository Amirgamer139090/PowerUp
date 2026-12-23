# Power Up!

A modular technology and automation mod for Minecraft Java Edition, featuring a custom Python-subset language and a platform-independent language engine.

## Initial milestones

- Minecraft Java Edition 1.21.11
- NeoForge 21.11.48 with ModDevGradle
- Java 21 and the Gradle 9.2.1 wrapper
- Mod ID `powerup`, version `0.1.0-alpha.1`
- Minimal NeoForge entrypoint and mod metadata
- Independent lexer with source locations, indentation handling, and lexical diagnostics
- Immutable AST and hand-written recursive-descent parser
- Contextual AST validator for return, break, and continue context
- Compile-time name resolution with immutable scope, binding, and capture metadata
- JDK-only supported-subset AST-to-PBC compiler, canonical PBC codec, and decoded-bytecode verifier
- Bounded stack VM with verified synchronous execution and incremental sessions, closures, built-ins, guest exceptions/`finally`, and resource limits
- Deterministic host-driven cooperative scheduler with round-robin quanta, logical waits, cancellation, isolated task sessions, and checkpoint/restore
- Runtime value foundation with logical resource accounting and bounded safe-point mark-and-sweep garbage collection
- Bounded JDK persistent storage, atomic recovery, persistent value graphs, and VM/scheduler/device checkpoint records
- Host-side unified device API and default-deny capability layer with deterministic test adapters and per-task quotas
- NeoForge computer integration: placeable `powerup:computer` block with persistent identity, validated hardware profiles, transactional energy, bounded round-robin server-tick scheduling, NBT persistence, explicit checkpoints, explicit OFF/BOOTING/READY/RUNNING/WAITING/ERROR lifecycle, and a server-authoritative in-game terminal for saved programs
- Advanced energy system: solar, wind, and hydroelectric generators, shared cable distribution, transformer-connected bounded planning, local diagnostics, and CRC-checked renewable persistence while retaining NeoForge FE capabilities
- Robot construction and programming: modular chassis/processor/battery/motor/tool definitions, centralized compatibility validation, bounded assembly station, versioned robot snapshots, persistent duplicate prevention, deployment/pickup, owner-checked program assignment/lifecycle, controlled `powerup.robot` APIs, bounded movement/behavior controllers, and Blueprint integration
- Visual Blueprint editor: immutable editing and undo/redo, searchable node palette and canvas, bounded `BPG1` persistence, persistent computer ownership, read-only sessions, validated network requests, and server-side compile/PBC verification
- JUnit lexer, parser, location, validator, name-resolver, compiler, codec, storage, device API, exception-runtime, VM, scheduler, checkpoint, runtime-value, managed-heap, verifier, computer-runtime, Blueprint editor/protocol, and NeoForge integration contract tests and architecture documentation

## Build and test

```bash
./gradlew build
./gradlew test
```

For memory-constrained environments or CI, use the binary-patch pipeline:

```bash
CI=true ./gradlew build
CI=true ./gradlew test
```

## Documentation

- [Language specification](docs/language-specification.md) — target language-v1 decisions and implementation status
- [Current language grammar](docs/language-grammar.md) — syntax accepted by the existing parser
- [Architecture](docs/architecture.md) — module boundaries, front-end design, and diagnostics
- [Runtime design index](docs/runtime/README.md) — implemented value foundation, supported-subset compiler, PBC codec/verifier, bounded VM, incremental sessions, cooperative scheduler, managed heap, persistent storage, and checkpoint/restore, plus implemented host-side device contracts and deferred real device/guest integrations
- [NeoForge integration](docs/integration/neoforge.md) — layer boundaries, computer lifecycle, hardware model, tick/scheduler mapping, energy, persistence, security, and known limitations
- [Energy system](docs/energy-system.md) — M22/M28 blocks, renewable formulas, transformer/FE semantics, distribution bounds, diagnostics, persistence, and in-game testing
- [Robot construction](docs/runtime/robot-construction.md) — M30 module compatibility, assembly workflow, registry IDs, persistence, security, and in-game testing
- [Robot programming](docs/runtime/robot-programming.md) — M31 assignment workflow, guest API signatures, movement/behavior limits, persistence, security, Blueprint nodes, and the deferred NeoForge translation integration
- [Blueprint editor](docs/blueprint-editor.md) — visual editing, ownership, network trust, `BPG1` persistence, draft/compile behavior, and verification limits
- [Gameplay guide](docs/gameplay-guide.md) — survival recipes and progression, device interaction, automation examples, and known limitations
- [Performance benchmarks](docs/performance-benchmarks.md) — microbenchmark and real-server stress methodology, baselines, scalability fixes, and optimization notes
- [Balancing reference](docs/balancing-reference.md) — robot hardware comparison, machine throughput, energy economy, and recipe progression review

The runtime documents distinguish implemented foundations from design specifications. Guest device calls use the existing capability-checked `powerup` APIs. The Blueprint editor and computer terminal are implemented at the contract and compilation level; no in-game UI verification has been performed.
