# Language v2 — Stage 4 Object-Oriented Programming Design

> **STATUS: IMPLEMENTED FOR THE APPROVED STAGE 4 SCOPE.** The design baseline was
> commit `d719a2e45edab437fdee73c9988cdcaf2133af59639d19af21da15bf02d43e79` on
> `vibe/feat/parser-ast-225498`. The source frontend, compiler, PBC V2 OOP
> metadata/opcodes, verifier, VM object model, inheritance, constructors,
> properties, closures, generators, and focused tests are now present.
>
> Multiple inheritance/C3, dynamic attributes, user-module loading, cross-module
> OOP execution, and OOP object-graph checkpoint restoration remain deferred.
> V2 checkpoint attempts fail explicitly with `CHECKPOINT_NOT_ELIGIBLE`; PBC v1.0
> remains frozen and readable. See [oop-runtime.md](oop-runtime.md) for runtime
> ownership and [oop-test-matrix.md](oop-test-matrix.md) for validation evidence
> and remaining validation gates.

---

## 1. Purpose and initial scope

Stage 4 adds a nominal, class-based object model to the existing Power Up!
language. It must serve general-purpose programs, libraries, computer
applications, and robot controllers without creating a second object runtime or
a parallel scripting language.

The recommended initial Stage 4 baseline is deliberately bounded:

- class definitions and class objects;
- instantiation and `__init__` construction;
- declared instance fields, class attributes, instance methods, and static
  methods;
- single inheritance with a deterministic linear method resolution order;
- method overriding, `self`, and `super`;
- public, protected, and private language-level visibility;
- properties with a getter and an optional setter;
- first-class class, instance, bound-method, and super-proxy values;
- integration with the existing function binder, closures, generators,
  exceptions, managed heap, GC, scheduler, and capability checks.

The following are **not** silently included in the initial baseline:

- multiple inheritance or C3 linearization;
- dynamic addition of undeclared instance attributes;
- decorators, class methods, metaclasses, or custom attribute hooks;
- user-defined exception classes;
- custom `__iter__`/`__next__`, ordering, hashing, or string-conversion protocols;
- cross-module inheritance or a module loader;
- object/class checkpoint serialization or restoration.

These are future design decisions, not hidden limitations. They are listed with
owner-approval gates in [oop-test-matrix.md](oop-test-matrix.md).

---

## 2. Audited current state

The following findings come from source inspection, not from assuming that a
roadmap entry is implemented:

| Capability | Current evidence | Design consequence |
|---|---|---|
| Class syntax | `TokenType.CLASS` and the `class` keyword exist; `Parser.parseStatement()` rejects `CLASS`. | The lexer can be reused; parser and AST work is required. |
| AST | `Ast.java` has no class, object, attribute-assignment, property, or `super` nodes. | New immutable nodes are required; existing nodes must remain unchanged. |
| Attribute reads | `AttributeAccess` is parsed and `CompilerEngine` emits `LOAD_ATTR`. | Existing `LOAD_ATTR` is module/device-specific and must not be silently overloaded. |
| Attribute writes | Assignment targets are identifiers and subscripts; `a.b = 1` is rejected. | An attribute-assignment AST/lowering path is required. |
| Values | `ValueKind` has no class, instance, bound-method, or super-proxy kind. | New guest reference kinds and GC reference sources are required. |
| Calls | `VmExecutionContext.invokeCallable` supports builtins, closures, and device functions. | Class objects and bound methods need explicit adapters into the same call path. |
| Argument binding | `VmArgumentBinder` centralizes guest defaults, keywords, and variadics. | Method receivers must be inserted before this binder, never through a separate binding algorithm. |
| Closures | `VmClosure` retains function identity, captures, defining module, and defaults. | Method closures can reuse capture/default machinery with verified owner-class metadata. |
| Frames | `VmFrame` owns locals, cells, operand stack, instruction pointer, and exception regions. | A class-definition frame needs verified class-context state, not caller-controlled flags. |
| Exceptions | Existing guest hierarchy and pending `finally` actions are implemented. | Constructors, properties, and methods propagate guest exceptions through the existing unwind path. |
| GC | `ManagedHeap` uses registered allocations, roots, identity marking, and bounded sweeping. | Objects, classes, bound methods, proxies, and their references must be registered and rooted. |
| Modules/devices | `LOAD_ATTR` resolves `powerup.*`; capability checks are default-deny. | Object attributes and device attributes remain separate; visibility never grants a capability. |
| Blueprint | `BlueprintAstGenerator` produces the canonical `Ast.Program`. | Blueprint must emit the same new AST nodes later; no Blueprint-only object engine is allowed. |

The complete evidence-based classification remains in
[feature-matrix.md](feature-matrix.md). Classes and inheritance are currently
**MISSING** in source and become **SPECIFICATION ONLY** when this design is
accepted; they are not marked IMPLEMENTED by this document.

---

## 3. Language semantics

### 3.1 Example

```text
class Entity:
    field id
    category = "entity"

    def __init__(self, id):
        self.id = id

    def describe(self, prefix="item"):
        return prefix + " " + self.id

    static def create(id):
        return Entity(id)

    property def label(self):
        return self.id

    property def label(self, value):
        self.id = value

class SpecialEntity(Entity):
    field owner

    def __init__(self, id, owner):
        super().__init__(id)
        self.owner = owner

    def describe(self, prefix="special"):
        return super().describe(prefix) + ":" + self.owner
```

`Entity` and `SpecialEntity` are class objects. `Entity(...)` and
`SpecialEntity(...)` create instances. `field id` declares an instance slot; it
does not create a class attribute. `category = "entity"` declares a class
attribute. The two `label` declarations form one property with a getter and a
setter.

The example uses advanced default syntax only to illustrate the intended
semantics. The current source compiler does not emit all advanced V2 function
signatures; method calls must use the same centralized binder and must not
invent a separate method-argument algorithm. See
[functions.md](functions.md) for the implemented function boundary.

### 3.2 Class definitions and evaluation order

A class definition has one optional base expression and a non-empty class body.
The base expression is evaluated once, before class-object allocation. It must
produce a class object from the same execution context and the class definition
identified by the verified base record. An omitted base means no base. Multiple
base expressions are rejected; `class C(A, B)` is not accepted as a future
syntax alias.

Class definitions may appear in module or function lexical scopes. Each
execution of a class definition creates a distinct class object, even when the
same class definition is executed repeatedly. The class object retains its
module identity, class-definition identity, exact base-class object, MRO, and
definition state. Two executions therefore produce distinct classes and
distinct default/instance behavior.

Evaluation order for one class definition is:

1. Evaluate the base expression, if present.
2. Validate the base class, inheritance depth, class layout, and resource
   limits.
3. Allocate and root a class object in `BUILDING` state.
4. Execute class-member initializers and method-default expressions in source
   order, left-to-right.
5. Mark the class `READY` only after every class attribute and method/property
   member has been initialized successfully.
6. Bind the class name in the enclosing scope. If any step fails, the class is
   not published; an escaped class object is marked `FAILED` and cannot be used.

Class bodies in the initial baseline contain declarations and `pass`, not
arbitrary control-flow statements. This keeps class initialization deterministic
and makes the synthetic class frame verifiable. A future full class-body
execution design requires a separate owner-approved specification; it must not
be added by loosening the current parser or verifier informally.

Class attributes are evaluated once per class-definition execution and are
shared by all instances of that class object. If a class attribute is mutable,
all instances see the same value until it is replaced. Method default values
follow the approved define-time, left-to-right, per-closure semantics: mutable
defaults are shared between calls of that method closure. Explicit `None` is a
value and is different from a missing argument.

### 3.3 Fields, class attributes, methods, and properties

- `field NAME` declares an instance field. It has no initializer in the initial
  baseline. Every declared field, including inherited fields, must be
  initialized before construction completes.
- `NAME = expression` declares a class attribute. Its value is evaluated once at
  class-definition execution.
- `def NAME(self, ...)` declares an instance method. The explicit first
  parameter must be named `self` and is read-only within the method.
- `static def NAME(...)` declares a static method. It has no `self` parameter,
  no receiver binding, and no `super()` form.
- `property def NAME(self)` declares a property getter.
- `property def NAME(self, value)` declares a property setter. A property may
  have one getter and one setter with the same name and visibility.
- `__init__` must be a public instance method. A bare `return` or `return None`
  is allowed; any other return value is a construction failure.
- `__eq__`, if present, must be a public instance method with exactly
  `(self, other)` and no defaults or variadic parameters. It must return a
  Boolean.
- Property accessors and constructors cannot be generator functions. Other
  methods may be generators and follow the existing lazy-generator semantics.

Instance fields are declared-only. Reading an uninitialized field raises
`AttributeError`; writing an undeclared field raises `AttributeError`. This
fixed-layout rule makes object size, verification, and allocation deterministic.
Dynamic attributes require a separate design and are not implicitly supported.

A class with instance fields must have an `__init__` method in its MRO. The
verifier rejects a class with fields and no constructor in its MRO. Runtime
construction still checks that every field was actually initialized.

### 3.4 Visibility and encapsulation

Visibility is language-level encapsulation, not a device capability:

| Visibility | Who may access the member? |
|---|---|
| `public` (default) | Any guest code with a valid reference to the receiver/class. |
| `protected` | Code lexically in the defining class or a subclass, and only when the receiver is an instance/subclass of the defining class. |
| `private` | Code lexically in the defining class only. Subclasses and unrelated code cannot access it. |

Private names are class-scoped. A base class and subclass may each declare a
private member with the same source name; they are distinct members. Public and
protected instance-field names must be unique across the inheritance chain so
that field layout and base-method access cannot become ambiguous.

The VM derives the caller's lexical class context from verified function and
closure metadata. It never trusts a guest-supplied class flag or a raw slot
number. Nested functions retain their lexical class context through verified
capture metadata, just as they retain other lexical captures. Device capability
checks remain independent: a private or public method can call a device
function only when the module's capabilities explicitly grant it.

### 3.5 `self` and `super`

`self` is an explicit, read-only first parameter of instance methods,
properties, and `__init__`. It can be captured by nested closures normally. The
object it references can still be mutated through its fields.

`super()` is a special form valid only directly inside an instance method. It
returns a guest `SuperProxy` containing:

- the actual receiver object;
- the class in which the current method was defined;
- the receiver's MRO and the position immediately after that defining class.

`super().method(...)` starts lookup after the current defining class in the
receiver's MRO, so overridden base implementations can be invoked explicitly.
`super().__init__(...)` uses the same rule for constructors. A super proxy does
not expose arbitrary instance-field writes and does not expose private members.
It is not callable and cannot be used as a general object substitute.

A proxy is an ordinary guest reference value and may be assigned to a local,
placed in a collection, passed to a function, or captured by a nested closure:

```text
def method(self):
    parent = super()
    def nested():
        return parent.describe()
    return nested()
```

Using `super()` directly inside a nested function or lambda is rejected in the
initial baseline because that function has no direct method receiver context.
Capturing an already-created proxy is supported. This restriction avoids
caller-controlled super state; a future implicit nested-super design requires a
separate verified capture specification.

---

## 4. Grammar and AST proposal

### 4.1 Grammar

The following is a design grammar, not accepted source today. Modifier words
are contextual only in a class body; outside a class they remain ordinary
identifiers. Modifier words are reserved as member names in a class body to
keep parsing deterministic.

```text
class_def       := "class" NAME ["(" expr ")"] ":"
                   NEWLINE INDENT class_item+ DEDENT
class_item      := pass_stmt | field_decl | class_attr_decl | method_decl
field_decl      := [visibility] "field" NAME statement_end
class_attr_decl := [visibility] NAME "=" expr statement_end
method_decl     := [visibility] ["static" | "property"]
                   "def" NAME "(" params ")" ":" suite
visibility      := "public" | "protected" | "private"
```

The parser must reject, with source-located diagnostics:

- multiple bases and empty class bodies;
- `yield`, `return`, nested class declarations, or arbitrary statements directly
  in the initial class body;
- an instance method/property/`__init__` without the required explicit `self`;
- a static method declaring `self` or using `super()`;
- duplicate members, except one getter/setter property pair;
- a property getter/setter with an invalid signature;
- `super` without `()`, arguments to `super()`, or `super()` outside a direct
  instance method;
- assignment to `self` or to an undeclared/read-only attribute.

The existing `@` decorator syntax remains rejected. `static` and `property` are
initial class-body declaration forms, not a partial decorator implementation.

### 4.2 Immutable AST nodes

The proposed additions are conceptual records; no AST implementation is made
here:

```text
ClassDefinition(
    name: Name,
    base: Optional<Expression>,
    items: List<ClassItem>,
    location: SourceLocation)

ClassAttribute(
    name: Name,
    visibility: Visibility,
    value: Expression,
    location: SourceLocation)

FieldDeclaration(
    name: Name,
    visibility: Visibility,
    location: SourceLocation)

MethodDefinition(
    function: FunctionDefinition,
    visibility: Visibility,
    kind: INSTANCE | STATIC | PROPERTY_GETTER | PROPERTY_SETTER,
    location: SourceLocation)

AttributeAssignment(
    target: AttributeAccess,
    value: Expression,
    location: SourceLocation)

SuperExpression(location: SourceLocation)
```

A property getter and setter may be represented as two method items and merged
by validation, or as one immutable `PropertyDefinition` containing optional
getter/setter functions. The chosen representation must preserve source order,
locations, and duplicate diagnostics; it must not mutate shared AST nodes.

`AttributeAccess` remains the read expression. `AttributeAssignment` is a new
statement target and does not weaken the existing identifier/subscript rules.
`SuperExpression` has no arguments and is distinct from an ordinary function
call to a variable named `super`.

### 4.3 Resolver and validator rules

- Add a class scope for class-member declarations and class-attribute
  initializers. Class-member names in later initializers resolve to verified
  class-member operations, not ordinary local variables.
- Method bodies skip the class-member scope for ordinary name lookup and resume
  the enclosing lexical scope. Thus a method does not accidentally close over
  the class namespace.
- A nested function retains lexical class context for visibility checks through
  verified capture metadata. It does not inherit generator status from an
  enclosing generator or vice versa.
- Reject duplicate class/member declarations before code generation, except the
  explicit property getter/setter pair.
- Reject inheritance cycles, forward base references that cannot be resolved,
  invalid base expressions, excessive depth, and multiple inheritance during
  validation wherever the class graph is statically known.
- Preserve all existing source locations and diagnostics for non-OOP programs.

---

## 5. Object model and ownership

### 5.1 Guest reference kinds

The proposed runtime adds distinct guest reference kinds for:

- `CLASS`: a class object;
- `OBJECT`: an instance object;
- `BOUND_METHOD`: a method closure bound to a receiver and lookup start class;
- `SUPER_PROXY`: a restricted super lookup context.

They are guest `Value` implementations, not Java objects exposed to guest code.
Existing closures, builtins, modules, device functions, collections, and
generators retain their current kinds and behavior.

### 5.2 Class objects

A class object owns or references:

- module and class-definition identity;
- name and immutable class/member metadata;
- the exact base class object, or none;
- an immutable MRO and flattened field layout;
- class-attribute values;
- method/property closures and their defaults;
- definition state (`BUILDING`, `READY`, `FAILED`).

Class metadata is module-owned and immutable after verification. A class object
created by each class-definition execution owns its evaluated class attributes
and method closures. The base class and MRO are strong GC references. Class
objects can participate in cycles through class attributes or method closures;
identity-based GC must collect them without running guest code.

### 5.3 Instance objects

An instance object owns:

- identity and its exact class object;
- lifecycle state (`CONSTRUCTING`, `READY`, `FAILED`);
- a fixed array of field values and initialized flags matching the class's
  flattened layout;
- logical resource accounting for the header and every field slot.

Methods, properties, and class attributes are not copied into the instance.
They are resolved through the class/MRO at access time. An instance can refer
to its class, its class can refer to an instance through a class attribute, and
collections/closures can form longer cycles. No finalizer or guest cleanup code
is run by GC.

A `CONSTRUCTING` object may be used by its constructor through `self`, but an
uninitialized field read fails with `AttributeError`. If construction fails,
the object becomes `FAILED`; any escaped reference can no longer read fields or
invoke methods. A failed object is never returned as a successfully constructed
instance and is eventually reclaimed normally.

### 5.4 Bound methods and super proxies

A bound method retains the underlying method closure, receiver, defining class,
and lookup start class. It is a fresh guest reference value when produced by an
attribute read. It keeps the receiver and closure alive through GC.

A super proxy retains the receiver and defining/start class. It is rooted like
any other guest reference and has no host-callable representation. It supports
only the restricted lookup operations defined above.

---

## 6. Lookup, binding, inheritance, and equality

### 6.1 Instance attribute lookup

For `receiver.name`, the runtime performs these steps deterministically:

1. Validate receiver kind and lifecycle state. A failed object raises
   `RuntimeError` before member lookup.
2. Determine the caller's verified lexical class context.
3. Resolve private names in that lexical class first; public/protected names
   use the receiver class's MRO.
4. For an instance receiver, select the most derived applicable member:
   declared field, property, class attribute, or method.
5. Check visibility. A known but inaccessible member raises `PermissionError`;
   an unknown name raises `AttributeError`.
6. Read an initialized field, evaluate a property getter, return a class
   attribute value, or create a bound method. A static method returns its
   unbound closure.

An instance attribute read never falls through to a device/module namespace and
never invokes an arbitrary host resolver. There is no implicit `__getattr__` in
the initial baseline.

For a class receiver, lookup selects class attributes and static methods from
the class MRO. Instance methods and properties are not returned as ordinary
class attributes. For a super proxy, lookup starts after the proxy's defining
class and is limited to accessible methods, properties, and class attributes.

### 6.2 Assignment

For `receiver.name = value`, the receiver is evaluated first, then the value,
left-to-right. The runtime then:

1. Checks receiver state and visibility.
2. If a property setter exists, invokes it with the receiver and value through
   the centralized binder. The setter must return `None`; any other result is a
   `TypeError`.
3. Otherwise writes a declared, initialized-layout field if the member is a
   field and assignment is permitted.
4. For a class receiver, updates the resolved class attribute if permitted.
5. Rejects writes to methods, properties without setters, super proxies,
   undeclared fields, and instance writes to class attributes with
   `AttributeError` (or `PermissionError` when visibility is the failing check).

A failed value evaluation or setter call causes no direct field write. Existing
exception/`finally` behavior determines which exception is visible.

### 6.3 Method binding and calls

`receiver.method` produces a bound method. At call time the VM inserts the
stored receiver as the explicit `self` argument and passes the remaining
arguments to `VmArgumentBinder`. The receiver is stored in the bound-method
value; it is **not** an extra operand-stack argument at the call site.

Consequently:

- defaults, explicit `None`, keywords, `*args`, and `**kwargs` have the same
  semantics as ordinary functions;
- duplicate, unknown, missing, and excess arguments use the existing deterministic
  binder errors;
- static methods receive no inserted receiver;
- class-object calls use the constructor path rather than ordinary closure
  invocation;
- host builtins and device functions keep their explicit adapters and cannot
  accidentally accept guest keyword conventions.

First-class bound methods work in variables, collections, function arguments,
and return values. No Java `Callable` or other host callable is exposed.

### 6.4 Inheritance and MRO

The initial design supports exactly one base class. The MRO is the linear chain:

```text
MostDerivedClass -> BaseClass -> ... -> root class
```

Method and class-attribute lookup selects the first applicable member in that
chain. C3 linearization is unnecessary for a single chain and is deferred with
multiple inheritance. A subclass may override methods, properties, and class
attributes. It may not redeclare a public/protected instance-field name from the
chain; private fields are class-scoped and may be redeclared.

The verifier rejects self/forward/cyclic class-definition references. Runtime
class creation also checks the exact base object's identity, module, state, and
MRO before publishing the subclass. Inheritance depth is bounded by the existing
function-parent-depth profile limit (default 32), checked before MRO/layout
allocation.

Multiple inheritance is rejected with a deterministic unsupported-syntax or
unsupported-metadata diagnostic. It must not be emulated through ambiguous
method lookup.

### 6.5 Equality and identity

- `is`/`is not`, when source-enabled, always use object identity.
- Class objects and super proxies use identity for `==` unless a future protocol
  explicitly says otherwise.
- Instances use identity by default. If the instance class defines `__eq__`,
  `==` invokes it with the receiver and other value. A non-Boolean result raises
  `TypeError`; an exception propagates without an identity fallback.
- `!=` is the logical negation of `==`; a separate `__ne__` protocol is not in
  the initial baseline.
- Bound methods use structural equality for `==`: same receiver identity, same
  method closure identity, and same lookup start class. Their `is` result remains
  object identity, so separately produced bound-method objects need not be
  identical.
- Reentrant instance `__eq__` comparisons are detected with a bounded per-context
  pair guard and raise `RuntimeError`; call-depth and recursion limits still
  apply. Ordering comparisons on objects are rejected unless a later protocol is
  approved.

---

## 7. Construction and exception semantics

Construction uses the existing call and exception machinery with an explicit
object lifecycle:

1. Evaluate call arguments left-to-right and enforce argument/expansion limits.
2. Resolve the class and its `__init__` through the MRO. If there is no
   constructor and the class has no fields, use an implicit no-argument
   constructor; otherwise reject the call.
3. Preflight call depth, normalized argument count, field layout, binder
   allocations, frame stack, and logical memory.
4. Allocate and root the instance in `CONSTRUCTING` state.
5. Bind the receiver and arguments through the centralized guest binder.
6. Invoke `__init__`. Normal attribute/method access through `self` is allowed,
   but uninitialized field reads fail.
7. Require a `None` return and verify that every declared field is initialized.
   Only then mark the instance `READY` and return it.

If argument binding, allocation, constructor execution, a `finally` action, or
the final initialization check fails:

- the original guest exception semantics are preserved;
- a non-`None` constructor result raises `TypeError`;
- an uninitialized-field result raises `RuntimeError`;
- the instance is marked `FAILED`, is not returned, and cannot be resurrected;
- temporary roots and frames are released without executing guest cleanup code
  during GC.

If a constructor stores `self` somewhere before failing, that escaped object is
still `FAILED`; subsequent field or method access raises `RuntimeError`. This
prevents a partially constructed object from being treated as valid.

Property getters/setters and methods use the same exception-region and pending
`finally` machinery as ordinary calls. A property setter's non-`None` result is
a `TypeError`. Generator methods preserve their existing suspension and close
semantics; abandonment never runs guest `finally` code from GC.

---

## 8. Interaction with existing language systems

### Functions and closures

Methods are functions with verified owner-class metadata. They use the same
lexical capture cells, defaults, recursion limits, first-class values, and
centralized argument binder as ordinary functions. A method closure retains its
defining module and exact class object. Nested closures can capture `self` and
an explicitly created super proxy.

### Generators and iteration

A generator method binds `self` at call time and returns a lazy generator. Its
suspended frames retain the receiver, captures, exception regions, and any
objects reachable from them. Existing 64-suspended-generator and 64-nested-driver
limits and shared instruction budgets apply unchanged.

Objects are not automatically iterable. Custom `__iter__`/`__next__` support is
a later protocol design; it must not be inferred from the existence of methods.

### Modules and devices

Stage 4 does not implement a module loader. Class definitions, inheritance, and
method calls remain within the current execution context. Foreign-module class
or closure invocation is rejected rather than rebound to caller state. Device
modules continue to use `LOAD_ATTR` and capability checks; object attribute
operations never bypass them.

A future module loader must namespace class-definition/member identities by
module, preserve exact base/MRO identity, isolate private/protected visibility,
and retain each closure's defining module and capabilities.

### Blueprint and robot programs

Blueprint must eventually emit the same class, method, attribute-assignment,
and super AST nodes and then use the same validator/compiler/PBC/VM pipeline.
There must be no Blueprint-only object runtime. Robot controllers can use
class instances as data and behavior containers, but every robot/device operation
still goes through the explicit capability-gated `powerup.*` adapters.

### Scheduler

Class initialization, constructors, properties, and methods execute
synchronously within the existing cooperative instruction budget. Object
allocation does not reset or bypass scheduler work limits. Device calls that
wait retain their existing task state and capability behavior.

---

## 9. Design references and approval gate

- [oop-runtime.md](oop-runtime.md): frame/call design, GC roots, resource
  accounting, scheduler/checkpoint behavior, and security invariants.
- [oop-pbc-v2.md](oop-pbc-v2.md): implemented V2 language minor, section schema,
  opcode allocations, verifier rules, and compatibility matrix.
- [oop-test-matrix.md](oop-test-matrix.md): adversarial tests, acceptance
  criteria, implementation phases, and owner decisions.

The approved design and PBC allocation have been implemented for the Stage 4
scope. Deferred features remain listed explicitly rather than being inferred
from this design document.
