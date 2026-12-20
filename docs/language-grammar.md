# Power Up! language grammar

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
                       | break_statement
                       | continue_statement
                       | pass_statement

assignment           ::= IDENTIFIER "=" expression
expression_statement ::= expression
return_statement     ::= "return" expression?
break_statement      ::= "break"
continue_statement   ::= "continue"
pass_statement       ::= "pass"
```

Assignment targets are identifiers only. Plain `=` is assignment; `==` is equality. Augmented assignment and attribute/item assignment targets are not supported.

A `return` may have no value. The parser accepts return, break, and continue syntactically; the independent AST `Validator` enforces their contextual rules after parsing.

## Compound statements and suites

```ebnf
compound_statement   ::= if_statement
                       | while_statement
                       | for_statement
                       | function_definition

if_statement         ::= "if" expression suite
                         ("elif" expression suite)*
                         ("else" suite)?

while_statement      ::= "while" expression suite

for_statement        ::= "for" IDENTIFIER "in" expression suite

function_definition  ::= "def" IDENTIFIER "(" parameters? ")" suite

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
unary                ::= ("+" | "-") unary | exponentiation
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
```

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
| 7 | unary `+`, `-` | right |
| 8 | `**` | right |
| 9 | attribute access and function calls | left-to-right postfix chain |

Parentheses override precedence. Subtraction, division, floor division, and modulo are left-associative. Exponentiation is right-associative. Chained comparisons such as `a < b < c` and identity/membership expressions using `is` or `in` are rejected rather than given Python semantics that this subset does not implement.

Integer literals retain their source lexeme, including decimal and base-prefixed forms supported by the lexer. String literals are single-line quoted strings with backslash escapes; their AST value retains the source lexeme.

## Unsupported constructs

The following are diagnosed as unsupported rather than silently accepted:

- list and dictionary literals, comprehensions, and generator expressions
- classes, decorators, lambdas, and `yield`
- `async` and `await` syntax
- exception-handling statements and arbitrary imports
- keyword arguments and variadic call arguments
- augmented assignments and non-identifier assignment targets
- chained comparisons and `is`/`in` expressions
- trailing commas in parameter or argument lists
- triple-quoted strings and explicit backslash line continuation

Other lexer keywords outside this grammar remain lexical tokens for forward compatibility, but the parser rejects them when used as unsupported syntax.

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
