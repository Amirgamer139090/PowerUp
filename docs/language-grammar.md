# Power Up! language grammar

> **Implementation status:** the EBNF in this document describes the grammar currently implemented by `dev.powerup.language.Parser`. Target language-v1 semantics and planned syntax extensions are documented separately and are not accepted by the current parser. See the [language specification](language-specification.md).

This document describes the grammar implemented by `dev.powerup.language.Parser`. It is a deliberately small Python-inspired subset, not the complete Python grammar.

## Notation

The notation is EBNF-like. Quoted words are keywords or operators. `IDENTIFIER`, `INTEGER`, `FLOAT`, `STRING`, `NEWLINE`, `INDENT`, `DEDENT`, and `EOF` are lexer token types. Blank and comment-only physical lines are ignored by the lexer.

## Program and statements

```ebnf
program              ::= statement* EOF

statement            ::= simple_statement NEWLINE
                       | compound_statement

simple_statement     ::= assignment
                       | expression_statement
                       | return_statement
                       | raise_statement
                       | break_statement
                       | continue_statement
                       | pass_statement

assignment           ::= IDENTIFIER "=" expression
                       | unpack_assignment
unpack_assignment    ::= pattern "=" expression
pattern              ::= pattern_item ("," pattern_item?)*
pattern_item         ::= ["*"] IDENTIFIER
                       | "(" pattern ")"
                       | "[" pattern "]"
expression_statement ::= expression
return_statement     ::= "return" expression?
raise_statement      ::= "raise" expression
break_statement      ::= "break"
continue_statement   ::= "continue"
pass_statement       ::= "pass"
```

Plain `=` is assignment; `==` is equality. Ordinary assignment targets are identifiers. Unpacking assignments also accept flat identifier sequences and nested parenthesized or bracketed patterns, such as `a, (b, *rest) = value`. Each sequence permits at most one starred name; starred nested patterns are not supported. Parentheses without a comma group a single name (`(name) = value` is ordinary assignment), while `(name,)` and `[name]` are one-element sequence patterns. Augmented assignment and arbitrary attribute/item targets are not supported by this production.

A `return` may have no value. The parser accepts return, break, and continue syntactically; the independent AST `Validator` enforces their contextual rules after parsing.

## Compound statements and suites

```ebnf
compound_statement   ::= if_statement
                       | while_statement
                       | for_statement
                       | function_definition
                       | try_statement

if_statement         ::= "if" expression suite
                         ("elif" expression suite)*
                         ("else" suite)?

while_statement      ::= "while" expression suite

for_statement        ::= "for" IDENTIFIER "in" expression suite

function_definition  ::= ["async"] "def" IDENTIFIER "(" parameters? ")" suite

try_statement        ::= "try" suite (except_clause)+ ("else" suite)? ("finally" suite)?
                       | "try" suite "finally" suite
except_clause        ::= "except" (IDENTIFIER ("as" IDENTIFIER)?)? suite

parameters           ::= IDENTIFIER ("," IDENTIFIER)*

suite                ::= ":" NEWLINE INDENT statement+ DEDENT
```

Every suite must contain at least one statement. Function parameters are simple positional identifiers only: defaults, duplicate names, variadic parameters, and trailing commas are rejected. Nested statements and nested function definitions use the same suite rule recursively.

In the AST, an `IfStatement` stores `elif` branches in order. Its `elseBody` list is empty when no `else` clause is present; a present `else` suite contains its statements.

## Expressions

```ebnf
expression           ::= or_expression

or_expression        ::= and_expression ("or" and_expression)*
and_expression       ::= not_expression ("and" not_expression)*
not_expression       ::= "not" not_expression | comparison

comparison           ::= additive (comparison_operator additive)?
comparison_operator  ::= "==" | "!=" | "<" | "<=" | ">" | ">="

additive             ::= multiplicative (("+" | "-") multiplicative)*
multiplicative       ::= unary (("*" | "/" | "//" | "%") unary)*
unary                ::= ("+" | "-") unary | "await" unary | exponentiation
exponentiation       ::= postfix ("**" unary)?

postfix              ::= primary ("." IDENTIFIER | "(" arguments? ")")*
arguments            ::= expression ("," expression)*

primary              ::= INTEGER
                       | FLOAT
                       | STRING
                       | "True"
                       | "False"
                       | "None"
                       | IDENTIFIER
                       | "(" expression ")"
                       | list_literal
                       | dict_literal
                       | list_comprehension
                       | dict_comprehension

list_literal         ::= "[" (expression ("," expression)* [","])? "]"
dict_literal         ::= "{" (dict_entry ("," dict_entry)* [","])? "}"
dict_entry           ::= expression ":" expression
list_comprehension   ::= "[" expression comprehension_clause+ "]"
dict_comprehension   ::= "{" expression ":" expression comprehension_clause+ "}"
comprehension_clause ::= "for" pattern "in" or_expression ("if" or_expression)*
```

List and dictionary comprehensions use the same `pattern` production as unpacking assignments, including flat, parenthesized, nested, and starred targets. Clauses and filters are evaluated from left to right. The outermost iterable is evaluated in the enclosing scope; the remaining clauses and the element, key, and value expressions execute in an isolated synthetic comprehension function scope. Comprehension iteration variables therefore do not leak into the enclosing scope. Generator expression syntax is not included.

Function calls and attribute accesses can be chained, including calls on attribute accesses and nested calls. Argument lists may be empty, but may not contain keyword arguments, variadic arguments, or a trailing comma.

### Precedence and associativity

From lowest to highest precedence:

| Level | Construct | Associativity |
| --- | --- | --- |
| 1 | `or` | left |
| 2 | `and` | left |
| 3 | `not` | right |
| 4 | `==`, `!=`, `<`, `<=`, `>`, `>=` | single comparison only |
| 5 | `+`, `-` | left |
| 6 | `*`, `/`, `//`, `%` | left |
| 7 | unary `+`, `-`, `await` | right |
| 8 | `**` | right |
| 9 | attribute access and function calls | left-to-right postfix chain |

Parentheses override precedence. Subtraction, division, floor division, and modulo are left-associative. Exponentiation is right-associative. Chained comparisons such as `a < b < c` and identity/membership expressions using `is` or `in` are rejected rather than given Python semantics that this subset does not implement.

Integer literals retain their source lexeme, including decimal and base-prefixed forms supported by the lexer. String literals are single-line quoted strings with backslash escapes; their AST value retains the source lexeme.

## Unsupported constructs

The following are diagnosed as unsupported rather than silently accepted:

- generator expressions
- classes, decorators, lambdas, and `yield`
- bare `raise`, custom exception classes, exception groups, chained-exception syntax, and arbitrary imports
- keyword arguments and variadic call arguments
- augmented assignments and arbitrary assignment targets
- chained comparisons and `is`/`in` expressions
- trailing commas in parameter or argument lists
- triple-quoted strings and explicit backslash line continuation

Other lexer keywords outside this grammar remain lexical tokens for forward compatibility, but the parser rejects them when used as unsupported syntax. This list describes current parser behavior; the planned extensions below are not exceptions to it. Source-level `yield` remains unsupported; the scheduler API can execute a verified in-memory PBC module containing the `YIELD` opcode without adding language syntax.

## Async functions and tasks

`async def` and `await` are implemented through the V2 compiler, verifier, and VM. `spawn(task)` schedules a lazy async call, `await task` suspends the current root or guest task until completion, and `cancel(task)` requests cancellation. Await is valid in async functions and at module level (the module is the root async context); it is rejected in synchronous functions and lambdas. Async functions cannot also be generators. Execution is cooperative, with bounded task, queue, waiter, memory, and instruction limits. See [the async runtime specification](runtime/async-specification.md).

## Language v1 extension and implementation status

The following EBNF-like fragments describe **target syntax only** unless a subsection explicitly identifies them as implemented. They must not be read as implemented behavior without that qualification. The semantic contracts are in the [language specification](language-specification.md) and [runtime documentation index](runtime/README.md).

### Collections, subscription, and slicing (implemented)

```ebnf
subscript_expression ::= postfix "[" expression "]"
slice_expression     ::= postfix "[" expression? ":" expression? (":" expression)? "]"
item_assignment      ::= subscript_expression "=" expression
```

List and dictionary literal productions are defined with the current primary expressions above. Subscription, slicing, and item assignment use the existing collection AST, compiler, verifier, and VM pipeline. The ordinary identifier-only assignment rule remains unchanged.

### Identity comparisons

```ebnf
identity_comparison  ::= comparison ("is" | "is" "not") comparison
```

Identity syntax requires an AST/operator extension and runtime identity semantics. The existing lexer already has an `IS` token, but the current parser rejects identity and chained comparisons. Other membership uses of `in` remain unsupported unless separately specified.

### Allow-list imports

```ebnf
import_statement     ::= "import" dotted_name ("as" IDENTIFIER)?
                       | "from" dotted_name "import" import_names
dotted_name          ::= IDENTIFIER ("." IDENTIFIER)*
import_names         ::= IDENTIFIER ("as" IDENTIFIER)? ("," IDENTIFIER ("as" IDENTIFIER)?)*
```

This is planned syntax for the allow-list registry only. Arbitrary imports, Java package imports, dynamic host imports, and package downloads remain forbidden. The `powerup` builtin module namespace provides device API access without import syntax: guest programs write `powerup.energy.state()` and similar attribute-access expressions, which the compiler lowers to `LOAD_BUILTIN` + `LOAD_ATTR` + `CALL`. Parser/AST work for explicit `import` statements must be accompanied by module identity, version, and capability checks.

### Advanced exception features

The implemented `try`/`except`/`else`/`finally` and expression-`raise` productions above are not planned syntax. Bare `raise`, custom exception classes, multiple inheritance, exception groups, chained-exception syntax, and arbitrary dynamic exception types remain unimplemented or excluded. See the [exception model](runtime/exception-model.md) for the supported hierarchy and diagnostics.

Nested function syntax, compile-time name resolution with capture metadata, supported-subset closure bytecode emission, and bounded-VM closure execution with shared cells are implemented. `range` has a lazy runtime iterable implementation, so existing `for` syntax can execute it. `global` and `nonlocal` remain excluded from v1. The parser accepts unary `+`, but the current PBC compiler reports `UNSUPPORTED_AST` for it because the v1 instruction set has no faithful unary-plus lowering.

## Parser API and diagnostics

```java
LexerResult lexed = Lexer.lex(source);
ParseResult result = Parser.parse(lexed.tokens());
Ast.Program program = result.program();
List<ParserDiagnostic> diagnostics = result.diagnostics();
boolean failed = result.hasErrors();
```

The parser copies the supplied token list and does not mutate it. Lexical diagnostics remain in `LexerResult.diagnostics()` and are not merged into parser diagnostics. A `ParseResult` contains a partial or complete `Program` plus immutable parser diagnostics; errors are never silently discarded.

## Contextual validation

The grammar does not encode function or loop scope. After parsing, `Validator` checks that `return` occurs inside a function definition and that `break` and `continue` occur inside a `while` or `for` loop in the current function/program context. Function definitions start a fresh function context and do not inherit an outer loop context. These are semantic validation rules, not additional grammar productions.

Validation diagnostics use `RETURN_OUTSIDE_FUNCTION`, `BREAK_OUTSIDE_LOOP`, and `CONTINUE_OUTSIDE_LOOP`. Name resolution, type checking, compilation, and execution are not part of this validation stage.

## AST source locations

Every AST node's `location()` starts at the first syntactic token of that node:

- Assignments start at the target identifier; binary and comparison expressions start at the left operand.
- Unary expressions start at the unary operator.
- Calls start at the callee; attribute accesses start at the object expression.
- Function definitions and compound statements start at `def`, `if`, `elif`, `while`, or `for`; returns, break, continue, and pass start at their keywords.
- Literals and names start at their own tokens. A program starts at its first statement, or at `EOF` when empty.

Parentheses are grouping syntax only and do not create AST nodes or alter the enclosed node's location. `SourceLocation` continues to use zero-based offsets and one-based line and column values.

See [the architecture document](architecture.md) for AST and recovery details.
