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

`dev.powerup.language` and `dev.powerup.language.ast` are JDK-only language-engine packages. They do not import Minecraft, NeoForge, logging, or other platform APIs. `dev.powerup.PowerUpMod` is the NeoForge adapter and entrypoint.

The language engine currently provides lexical analysis, parsing, and an immutable AST. It does not execute programs or expose host filesystem access, process execution, Java reflection, arbitrary Java access, networking, or Minecraft world access. Future execution APIs must remain behind explicit capability boundaries and deterministic execution budgets.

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

The grammar is documented in [docs/language-grammar.md](language-grammar.md). The implementation supports assignments, expression statements, returns, break, continue, pass, if/elif/else, while, for, and function definitions, including nested blocks and nested functions. Expressions support literals, names, parentheses, calls, attribute accesses, unary operators, binary operators, comparisons, and right-associative exponentiation.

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

The lexer and parser tests run without launching Minecraft. `LexerTest` covers lexical behavior and the assignment/equality token correction. `ParserTest` inspects AST structure, precedence, nesting, immutability, diagnostics, recovery, and unsupported syntax.

## Current limitations

- No interpreter, evaluator, bytecode compiler, VM, scheduler, or device APIs are implemented.
- The grammar is intentionally a subset of Python; see [the grammar document](language-grammar.md) for unsupported constructs.
- Triple-quoted strings and explicit backslash line continuation are not supported.
- Chained comparisons, keyword/variadic arguments, trailing commas, and non-identifier assignment targets are not supported.
- No computer, operating system, robotics, energy, persistence, or networking systems are implemented yet.

## Future work

The next language-engine stage can define bytecode compilation and a sandboxed VM against this immutable AST. No such execution stage has been started in this milestone.
