# Native Function and Module Architecture (Stage 7 Mission 1)

> **Status:** Implemented and tested. Native functions and modules are
> callable from guest code through the real compiler → VM pipeline.

---

## 1. Overview

The native bridge allows Java-implemented functions and modules to be
exposed to Power Up! guest code as normal callable values and imported
modules. It integrates with the existing:

- Call machinery (`invokeCallable`)
- Module import system (`IMPORT_MODULE` / `resolveModuleState`)
- Attribute access (`LOAD_ATTR` / `loadDeviceAttribute`)
- GC and memory accounting
- Exception conversion (guest `TYPE_ERROR`, etc.)

No new PBC opcodes or format sections were added.

---

## 2. Core Classes

| Class | Purpose |
|-------|---------|
| `VmNativeFunction` | Guest-callable native function value |
| `NativeModuleProvider` | Interface for native module providers |
| `NativeModuleRegistry` | Immutable registry of providers |
| `NativeRegistries` | Factory for default registries |
| `NativeBridgeTest` | Integration tests through the real pipeline |

---

## 3. VmNativeFunction

A `VmNativeFunction` is a `ReferenceValue` (kind `REFERENCE`) that wraps
a Java `NativeImpl` functional interface.

```java
@FunctionalInterface
public interface NativeImpl {
    Value invoke(NativeCallContext ctx, List<Value> args) throws VmFailure;
}
```

Properties:
- Stable identity (allocated through VM identity allocator)
- Guest-visible name
- Min/max argument count validation
- GC integration (registered with managed heap)
- Memory accounting (48 bytes per function)

Native functions are callable through the same `invokeCallable` machinery
as `VmBuiltin`, `VmClosure`, etc. Keyword arguments are rejected (consistent
with existing built-ins).

---

## 4. NativeCallContext

The `NativeCallContext` passed to native implementations provides safe
access to VM services:

| Method | Description |
|--------|-------------|
| `none()`, `bool(b)`, `integer(l)`, `floating(d)`, `string(s)` | Create scalar values |
| `list(List<Value>)`, `dict(Map<Value,Value>)` | Create collections |
| `nativeFunction(name, impl, min, max)` | Create a native function |
| `typeError(msg)`, `valueError(msg)`, etc. | Create guest exceptions |
| `context()` | Access the VM execution context |

Native implementations **never** receive raw Java objects or the
`VmExecutionContext` directly. All value creation goes through the context,
ensuring proper GC registration and memory accounting.

---

## 5. NativeModuleProvider and Registry

```java
public interface NativeModuleProvider {
    String moduleName();
    Map<String, Value> createExports(NativeCallContext ctx);
}
```

The `NativeModuleRegistry` is an immutable map of module name → provider.
It is created via `NativeModuleRegistry.of(Map)` or `NativeModuleRegistry.empty()`.

The default registry (`NativeRegistries.createDefault()`) includes only the
test-only `native_test` module. Production stdlib modules will be registered
here in future missions.

---

## 6. Integration Points

### Import (`importModule`)

When `IMPORT_MODULE` executes, the VM checks the native registry first:
1. If a native provider matches the module name, `importNativeModule` creates
   a `VmModuleValue` and caches the exports
2. Otherwise, falls through to the existing storage/user module loader

### Attribute Access (`loadDeviceAttribute`)

When `module.attr` is accessed:
1. If the module path matches a native module, the export is looked up
   directly from the cached exports map
2. Otherwise, falls through to existing module state lookup

### Call (`invokeCallable`)

When a `VmNativeFunction` is called:
1. Keyword arguments are rejected (consistent with built-ins)
2. Argument count is validated against min/max
3. The native implementation is invoked with the context
4. The result is pushed onto the stack

---

## 7. Error Mapping

| Host Condition | Guest Exception |
|---------------|-----------------|
| Wrong arg count | `TYPE_ERROR` |
| Wrong arg type | `TYPE_ERROR` |
| `ctx.typeError(msg)` | `TYPE_ERROR` |
| `ctx.valueError(msg)` | `VALUE_ERROR` |
| `ctx.runtimeError(msg)` | `RUNTIME_ERROR` |
| `ctx.memoryError(msg)` | `MEMORY_ERROR` |
| Unexpected Java exception | Propagates as host failure (not guest-visible) |

`VmFailure` exceptions thrown by native implementations are guest-catchable
and follow existing exception semantics.

---

## 8. Test-Only Module: `native_test`

The default registry includes a test-only module for exercising the bridge:

| Export | Type | Description |
|--------|------|-------------|
| `add(a, b)` | function | Integer addition |
| `upper(s)` | function | String to uppercase |
| `make_list(...)` | function | Create a list from args |
| `make_dict(k, v)` | function | Create a dict with one entry |
| `fail_type()` | function | Throws guest TYPE_ERROR |
| `fail_host()` | function | Throws host IllegalStateException |
| `busy()` | function | Bounded computation |
| `answer` | constant | Integer 42 |

---

## 9. Security Boundary

- No filesystem, process, reflection, classloader, or network access
- No raw Java objects exposed to guest code
- All value creation through `NativeCallContext` (GC-tracked)
- Host exceptions do not leak stack traces to guest code
- Memory accounting enforced on all allocations

---

## 10. Future Modules

To add a production standard library module:

1. Create a `NativeModuleProvider` implementation
2. Register it in `NativeRegistries.createDefault()`
3. Implement functions using `NativeCallContext` for value creation
4. Add tests in `NativeBridgeTest` or a dedicated test class
