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
- JUnit lexer and parser tests and architecture documentation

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

See [the architecture documentation](docs/architecture.md) and [the language grammar](docs/language-grammar.md) for module boundaries, the supported grammar, diagnostics, and known limitations.
