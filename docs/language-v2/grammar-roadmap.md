# Language v2 — Grammar Roadmap

> **Status:** grammar audit updated through the Stage 4 OOP implementation and
> advanced function source binding. Classes/single inheritance, generators, and
> defaults/keywords/variadics are implemented for their documented subsets;
> ordinary modules remain V1 while features requiring V2 select it per module.
> See [generators.md](generators.md), [oop.md](oop.md), and
> [feature-matrix.md](feature-matrix.md).

---

## 1. Grammar accepted today (implemented)

The recursive-descent parser (`language/Parser.java`) accepts a **deliberate
subset**:

```
program     := statement*
statement   := assignment | attribute_assignment | subscript_assignment | expr_stmt
             | func_def | async_func_def | class_def | if_stmt | while_stmt | for_stmt
             | return_stmt | yield_stmt | break_stmt | continue_stmt
             | pass_stmt | try_stmt | raise_stmt
class_def   := "class" NAME ["(" expr ")"] ":" INDENT class_item+ DEDENT
class_item  := field_decl | class_attr | method_decl | "pass" statement_end
func_def    := "def" NAME "(" [params] ")" ":" suite
async_func_def := "async" "def" NAME "(" [params] ")" ":" suite
yield_stmt  := "yield" [expr] statement_end
expr        := or_expr
or_expr     := and_expr ("or" and_expr)*
and_expr    := not_expr ("and" not_expr)*
not_expr    := "not" not_expr | comparison
comparison  := additive (comp_op additive)?          # no chaining, no is/in
additive    := multiplicative (("+"|"-") multiplicative)*
multiplicative := unary (("*"|"/"|"//"|"%") unary)*
unary       := ("+"|"-") unary | "await" unary | power # unary + rejected by compiler
power       := postfix ("**" unary)?
postfix     := primary ("." NAME | "(" args ")" | "[" expr "]")*
primary     := NUMBER | STRING | "True"|"False"|"None" | NAME | "(" expr ")"
             | "[" [expr ("," expr)*] "]" | "{" [dict_entries] "}" | lambda_expr
args        := [argument ("," argument)*]  # documented expansion ordering applies
params      := parameter ("," parameter)*  # /, bare *, *args, and **kwargs rules apply
```

**Explicitly rejected by the parser** (tokens exist, grammar does not):
`import`/`from`/`as`, `global`, `nonlocal`, `assert`, `del`, `with`, slicing,
chained comparisons, `is`/`in`, augmented assignment, walrus (`:=`),
decorators (`@`), and type annotations (`->`). Advanced argument ordering and
invalid class/member declarations are rejected with deterministic diagnostics.

---

## 2. Target grammar (v2 direction)

The v2 grammar is a **superset** of the current one. New constructs are added
only where they have a matching AST node, compiler lowering, and VM opcode or
runtime support. The lexer already produces tokens for most of these, so the
work is parser + AST + compiler + VM, not lexing.

| Construct | Token(s) exist | Parser | AST node | Compiler/VM |
|---|---|---|---|---|
| List/dict literals, subscript read/write | `[` `]` `{` `}` `:` | **yes (L1)** | **yes (L1)** | `BUILD_LIST`/`BUILD_DICT`/`GET_ITEM`/`SET_ITEM` implemented (L1) |
| Slicing | `[` `]` `:` | **no** | **no** | `GET_SLICE`/`BUILD_SLICE` defined, semantics "planned" — deferred |
| `import` / `from` | `IMPORT` `FROM` `AS` | **no** | **no** | `IMPORT_MODULE` throws |
| `class` / methods / single inheritance | `CLASS` `(` `)` | **yes (Stage 4)** | **yes (Stage 4)** | managed object model and PBC V2 OOP path implemented; multiple inheritance deferred |
| Defaults / keywords / variadics | `=` `/` `*` `**` | **yes (Stage 4)** | **yes (Stage 4)** | V2 signatures, `CALL_V2`, centralized binder implemented |
| `lambda` | `LAMBDA` | **yes (L2)** | **yes (L2)** | desugars to synthetic `FunctionDefinition` + `MAKE_FUNCTION` (v1.0) |
| `yield` / generators | `YIELD` | **statement form (L3.1)** | **yes; `YieldStatement` + derived function classification** | V2 `YIELD_VALUE` source lowering and verified runtime implemented for generator-containing modules; ordinary source remains V1 |
| `global` / `nonlocal` | `GLOBAL` `NONLOCAL` | **no** | **no** | scope model exists |
| `assert` | `ASSERT` | **no** | **no** | — |
| `del` | `DEL` | **no** | **no** | — |
| `with` (context managers) | `WITH` | **no** | **no** | needs `__enter__`/`__exit__` |
| Decorators `@` | `AT` | **no** | **no** | — |
| Type annotations `->` / `:` | `ARROW` `COLON` | **no** | **no** | no type checker |
| `async` / `await` | `ASYNC` `AWAIT` | **yes (Stage 9)** | **yes** | V2 `AWAIT` opcode `0x93`, async function flag, cooperative task runtime implemented |
| Bitwise `& \| ^ ~ << >>` | present | **no** (in expr) | operator enums partial | `VmOperators` partial |
| `is` / `is not` / `in` | `IS` `IN` | **no** | `IS`/`IS_NOT` opcodes exist | VM implements `IS`/`IS_NOT` |
| Augmented assignment `+=` … | present | **no** | **no** | desugar to binary+store |
| Walrus `:=` | `WALRUS` | **no** | **no** | — |
| Unary `+` | `PLUS` | parsed | present | **compiler rejects** |

---

## 3. Recommended grammar landing order

Grammar features should land **only together with** their compiler and VM
support. The order below follows dependency, not syntax convenience.

1. **Collections surface — DONE (L1).** List/dict literals, subscript
   read/write are implemented end-to-end (see [collections.md](collections.md)).
   Slicing is deferred (PBC v1.0 list-slice semantics are "planned").
2. **Lambda expressions — DONE (L2).** `lambda params: expr` is implemented
   (see [functions.md](functions.md)).
3. **Augmented assignment & unary `+`** — small desugaring/compiler fixes;
   removes parser/compiler mismatches.
4. **Bitwise operators & `is`/`in`** — `IS`/`IS_NOT` opcodes already execute;
   add parser support, bitwise opcodes + `VmOperators` support, and membership
   semantics.
5. **Functions: defaults, keyword args, `*args`/`**kwargs` — DONE (Stage 4).**
   Source lowering and V2 emission are implemented for the documented subset
   (see [functions.md](functions.md) §6).
6. **`global` / `nonlocal`** — resolver + compiler store-category changes.
7. **Modules: `import` / `from`** — module loader + `IMPORT_MODULE` + allow-list.
8. **Generators (`yield`)** — L3.1 implements the statement frontend and V2
   verifier foundation; the Stage 3 runtime and source-to-VM V2 path execute
   generator-containing source modules. Checkpoint, cross-module, and stronger
   static-proof work remains before async/await. See [generators.md](generators.md).
9. **Classes & single inheritance — DONE (Stage 4, approved subset).** The
   grammar, object model, PBC V2 path, and tests are in [oop.md](oop.md) and
   [oop-test-matrix.md](oop-test-matrix.md). Multiple inheritance/C3, dynamic
   attributes, and cross-module OOP remain deferred.
10. **Decorators** — built on functions + classes.
11. **Type annotations** — parser + optional checker; independent of runtime.
12. **`async`/`await` — DONE (Stage 9).** Cooperative guest tasks, suspension,
    cancellation, resource limits, and V2 bytecode support are implemented.
    `with`, `assert`, `del`, and pattern matching remain later milestones.

> **Rule:** never add grammar ahead of its compiler/VM support. The current
> codebase already shows the cost of this: many tokens exist with no grammar,
> and several opcodes exist with no VM implementation.
