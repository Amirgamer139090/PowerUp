# Standalone runtime

Stage 14 makes Power Up! executable on a host JDK without starting Minecraft or NeoForge. The standalone host uses the canonical lexer, parser, validator, name resolver, compiler, PBC codec/verifier, VM execution sessions, cooperative guest scheduler, managed heap, module loaders, package manager, VFS, source maps, debugger, and DAP adapter. It does not contain a second language implementation.

## Architecture

The host has three layers:

1. **Language/runtime core** — the existing `dev.powerup.language`, `dev.powerup.compiler`, `dev.powerup.runtime`, and PBC implementations. These remain independent of Minecraft classes.
2. **Standalone host** — `dev.powerup.standalone` provides `StandaloneRuntime`, `RuntimeConfiguration`, `RuntimeSession`, `ProgramSource`, `HostServices`, `CapabilityPolicy`, `RuntimeLimits`, and `RuntimeResult`.
3. **NeoForge adapter** — `dev.powerup.integration.neoforge` and `PowerUpMod` remain the Minecraft-specific host layer. The standalone source set excludes both.

`StandaloneRuntime` owns a bounded collection of independent `RuntimeSession` objects. A session owns one existing `VmExecutionSession`; it does not create another VM. `advanceCycle` and `advanceSlice` execute cooperative instruction slices. `run` continues until a terminal result, cancellation, or a configured limit. Closing a session releases its VM session, debugger, module cache, device bridge, and open file handles. Closing the runtime closes its sessions and, when configured to own the services, the host services.

## Build and run outside Minecraft

Requirements: Java 21. From the repository root:

```bash
./gradlew standaloneJar
java -jar build/libs/powerup-0.1.0-alpha.1-standalone.jar run examples/standalone/hello.pu
```

The expected output is:

```text
Hello from standalone Power Up!
```

The Gradle `standaloneTools` task provides the same entry point without producing a JAR:

```bash
./gradlew standaloneTools -PtoolArgs="run examples/standalone/hello.pu"
./gradlew standaloneTools -PtoolArgs="check examples/standalone/hello.pu"
./gradlew standaloneTools -PtoolArgs="version"
```

`standaloneJar` compiles the shared sources while excluding `dev/powerup/integration/**` and `PowerUpMod.java`. No Minecraft or NeoForge classes are needed on its compile or runtime classpath. The normal mod JAR and NeoForge host are unchanged.

## CLI execution

```text
powerup-tools run <file.pu>
powerup-tools run --pbc <file.pbc>
```

The command accepts these optional settings:

- `--max-instructions <n>` — total VM instruction budget.
- `--max-output-bytes <n>` — combined stdout/stderr budget.
- `--max-execution-ms <n>` — cooperative wall-clock cancellation deadline.
- `--max-source-bytes <n>` and `--max-pbc-bytes <n>` — input size limits.
- `--max-memory-bytes <n>` and `--max-storage-bytes <n>` — guest heap and VFS quotas.
- `--allow-stdin` — enable `powerup.io.readLine` / `read_line`.
- `--allow-virtual-storage` — enable the existing `powerup.storage`, `powerup.file`, and read-only `powerup.package` surfaces.
- `--allow-environment` — enable `powerup.io.getenv` with the explicitly supplied environment.
- `--host-root <path>` — opt into file-backed VFS storage confined to that root; it also grants the required storage/filesystem capabilities.
- `--module-root <path>` — read-only source/PBC module lookup root. By default the CLI uses the entry file's parent directory.
- `--no-source-maps` — omit source maps when compiling source; existing PBC metadata is preserved when loading PBC.

Exit codes are deterministic:

- `0`: successful execution.
- `1`: source, PBC, or guest execution failure.
- `2`: usage, host I/O, configuration, or internal host failure.
- `3`: cooperative cancellation.
- `4`: an execution, memory, instruction, or output limit was reached.

Guest tracebacks are written to stderr with guest module/function/source information. Host diagnostics are separate and never include Java stack frames or host object dumps. `check` and `check-json` remain static and never execute guest code.

## Public API lifecycle

```java
RuntimeConfiguration configuration = RuntimeConfiguration.defaults();
try (StandaloneRuntime runtime = StandaloneRuntime.create(configuration)) {
    RuntimeSession session = runtime.createSession(
            ProgramSource.source("main", "print(\"hello\")\n"));
    RuntimeResult result = session.run();
    if (!result.isSuccess()) {
        System.err.println(result.formattedTraceback());
    }
    session.close();
}
```

Use `ProgramSource.pbc(moduleName, bytes)` for verified precompiled input. `createSession(program, additionalModules)` supplies explicit sibling modules. `executeSource` and `executePbc` are convenience methods that close their temporary session. Sessions and runtimes reject use after close; close is idempotent. A failed compilation or PBC verification is returned as a `RuntimeResult`, not executed.

For debugger integration, call `session.attachDebugger()` or `session.dapAdapter()`. Both use the existing `VmDebugger` and `DapAdapter`; no second debugger or scheduler is created.

## Host I/O and capabilities

`CapabilityPolicy.defaults()` grants only controlled stdout and stderr. Standard input, virtual storage, host filesystem storage, and environment access are default-deny. Network and process grants are rejected by `RuntimeConfiguration`; this stage does not implement those APIs.

Guest code receives guest values through the existing VM/device interfaces, never Java streams, class loaders, reflection, process APIs, or raw host objects. `powerup.io` provides bounded, non-blocking `readLine`, `write`, `writeError`, and `getenv` operations when their corresponding capabilities are granted; unavailable input returns `None`. The existing `powerup.system`, `powerup.time`, `powerup.storage`, `powerup.file`, and read-only `powerup.package` surfaces are available only when their capabilities are granted.

The default VFS backend is in-memory. File-backed storage is explicitly constructed with `HostServices.fileBacked` and requires both `HOST_FILESYSTEM` and `VIRTUAL_STORAGE` grants. Host and module roots reject symbolic-link path escapes. Guest paths remain confined to the existing `/data` VFS rules. Storage quotas, record limits, open-handle limits, and output limits are enforced. Handles are closed on session cancellation, failure, close, and runtime shutdown.

No remote package registry, network installation, process spawning, or general networking API is included. Package loading reuses the existing package database, integrity checks, compatibility checks, lockfiles, and VFS sources; installation does not execute package code.

## Resource limits

`RuntimeLimits.defaults()` provides bounded defaults, including:

- 1,000,000-byte source and PBC inputs;
- 100,000 guest instructions and 4 MiB logical guest heap;
- 30,000 ms cooperative execution deadline;
- 1 MiB combined output and 16 MiB storage;
- 64 tasks, 64 suspended tasks, 65 runnable tasks, and 16 open file handles;
- 128 modules, 64 sessions, 128 packages, and dependency depth 16;
- existing call-depth, operand-stack, collection, and argument limits.

`RuntimeLimits.builder()` exposes the corresponding limits. Wall-clock time is checked only between cooperative VM slices; no watchdog thread mutates VM state. Native host operations must remain bounded and cooperative.

## Cross-host behavior and limitations

`StandaloneConformanceTest` executes the same guest semantics, async programs, exceptions, and VFS file-handle programs through the canonical VM/device path and the standalone host. The normal NeoForge regression and CI suites continue to exercise the Minecraft adapter.

Standalone does not expose Minecraft energy, machine, robot, sensor, or network devices. `powerup.time.wait` is not implemented by the standalone bridge; guest async `spawn`/`await` and cooperative cancellation use the canonical VM scheduler. Host filesystem access is confined storage, not unrestricted guest filesystem access. DAP inherited limitations for suspended non-current task inspection and conditional breakpoints remain unchanged. Stage 15 adds bounded stress, adversarial, cross-host conformance, and benchmark coverage; see [the final validation report](../stage15-final-validation.md).
