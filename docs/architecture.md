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

`dev.powerup.language` is a JDK-only language engine. It does not import Minecraft, NeoForge, logging, or other platform APIs. `dev.powerup.PowerUpMod` is the NeoForge adapter and entrypoint.

The language engine currently provides lexical analysis only. It does not execute programs or expose host filesystem access, process execution, Java reflection, arbitrary Java access, or networking. Future execution APIs must remain behind explicit capability boundaries and deterministic execution budgets.

## Lexical model

`Lexer.lex(String)` returns a `LexerResult` containing immutable token and diagnostic lists.

- `SourceLocation` uses a zero-based character `offset` and one-based `line` and `column` values.
- `Token` contains a `TokenType`, exact source `lexeme`, and `SourceLocation`.
- `LexicalDiagnostic` contains a stable diagnostic `code`, human-readable `message`, and `SourceLocation`.
- `LexerResult.hasErrors()` reports whether any lexical diagnostic was produced.

The supported subset includes identifiers, the declared keyword set, decimal and base-prefixed integers, decimal floating-point literals, single-line quoted strings with backslash escapes, operators, punctuation, comments, indentation, and end-of-file tokens.

Blank and comment-only lines do not produce structural tokens. Newlines inside brackets are treated as continuation whitespace. At a logical line boundary the lexer emits `NEWLINE`; indentation changes emit `INDENT` and `DEDENT`; `EOF` is always last.

Indentation is compared using visual columns with tab stops every eight characters. Tab indentation produces `TAB_INDENTATION`; use spaces for deterministic source formatting. A dedent to an unknown width produces `INCONSISTENT_DEDENT` and leaves the indentation stack unchanged for recovery.

Other diagnostic codes are:

- `ILLEGAL_CHARACTER`
- `UNTERMINATED_STRING`
- `INVALID_NUMBER`
- `UNMATCHED_DELIMITER`
- `UNCLOSED_DELIMITER`

Invalid tokens are omitted from the token stream when possible so later stages do not consume invalid literals. Delimiter and indentation diagnostics retain source locations for tooling.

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

## Current limitations

- No parser, AST, evaluator, or execution budget is implemented yet.
- Triple-quoted strings and explicit backslash line continuation are not supported.
- Python soft keywords and the complete Python grammar are outside this milestone.
- No computer, operating system, robotics, energy, persistence, or networking systems are implemented yet.

## Next milestone

Add an independent recursive-descent parser and AST for the supported lexical subset, with parser diagnostics and unit tests, while preserving the language engine's platform independence.
