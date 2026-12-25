# Stage 15 — Final validation and optimization

## Status and evidence

Stage 15 starts at commit `df35c64a1d51065e994b6f724a36db8151e6f435ee7baaa0cfb7bf6cc3dad7bc`
on `vibe/feat/parser-ast-225498`. This document records the implementation and the evidence
available before the Stage 15 commit is pushed. PR #2 remains the delivery location for the final
commit, signature, and GitHub CI results.

The report distinguishes:

- **Verified:** commands or executions actually run in the development sandbox.
- **Test-covered:** behavior exercised by the JDK-only JUnit suite; this is not a formal proof.
- **Measured:** one recorded sandbox run, not a stable performance guarantee.
- **Inferred:** code-review conclusions that do not have a dedicated adversarial regression.
- **Unverified:** behavior requiring a NeoForge runtime, another host, or a longer soak test.

## 1. Subsystem inventory

| Subsystem | Implementation audited | Validation evidence |
| --- | --- | --- |
| Lexer, parser, AST, resolver, validator, compiler | Canonical frontend and source diagnostics | Full JDK suite; LSP diagnostics and CLI `check` tests |
| PBC V1/V2, optional sections, codec, verifier, verification cache | Existing versioned formats and verifier | V1/V2 execution and malformed-input tests; hostile-count regressions |
| Values, collections, object model, managed heap and GC | Runtime value model and mark/sweep heap | Cyclic-graph, allocation-pressure, and GC tests |
| VM instruction dispatch and execution sessions | Existing bounded VM and incremental sessions | Execution, lifecycle, instruction-limit, and standalone conformance tests |
| Exceptions, tracebacks, source maps | Guest exception chain and optional source metadata | Traceback bounds, context-chain, source-map, and execution tests |
| Functions, closures, generators, comprehensions, OOP | Canonical compiler and VM implementations | Language/runtime regression tests and benchmark workloads |
| Modules, packages, lockfiles, integrity | Existing module loader and package manager | Module-graph, 32-package dependency, depth-limit, and integrity tests |
| VFS, file handles, storage backends, quotas | Existing VFS and standalone host services | File-handle cleanup, output-limit, traversal, and quota tests |
| Cooperative scheduler and async tasks | Existing scheduler and VM async runtime | Async, cancellation, task-limit, and scheduler-determinism tests |
| Debugger, source maps, LSP, DAP, CLI | Existing host-side tooling and debugger | Debugger/DAP security and stress tests; LSP malformed-input tests |
| Standalone host and NeoForge adapter | Shared runtime core with separate host layers | Standalone JAR execution and canonical/standalone conformance; NeoForge requires CI |
| Blueprint graph/editor integration | Existing graph compiler and editor codecs | Graph-codec hostile-count and existing Blueprint regression tests |

The Stage 15 diff does not introduce a second parser, compiler, bytecode format, VM, scheduler,
or module loader. It does not change PBC opcode IDs, operands, or V1/V2 format versions.

## 2. Correctness and compatibility

A fresh JDK-only compilation and JUnit run completed with:

```text
155 containers successful
1446 tests found
1446 tests successful
0 tests failed
0 tests skipped
```

The pre-Stage-15 baseline was 1,410 tests; the current tree adds 36 test methods, including the
new debugger security regressions and the focused regression tests for earlier Stage 15 fixes.
The full command is:

```bash
java -Xmx1g -jar /tmp/powerup/junit-console.jar execute \
  --class-path /tmp/powerup/stage15-test-classes:/tmp/powerup/stage15-classes:src/main/resources \
  --scan-class-path /tmp/powerup/stage15-test-classes --details=summary --disable-ansi-colors
```

The focused Stage 15 suites contain 32 test methods; the complete suite also includes the four
focused regression methods added to existing test classes. PBC V1/V2 decoding and execution are
covered by the existing compatibility tests and the complete run. Existing bytecode without
source maps remains executable; no debug metadata is required for release execution.

Four real canonical-VM/standalone conformance comparisons cover closures/collections/output,
guest exception and exact traceback, async results, and verified PBC execution. Equivalent
NeoForge-host execution is **unverified locally** because the local NeoForm artifact generation
fails; see section 9.

## 3. Defects found and fixed

| Defect | Correction | Regression evidence |
| --- | --- | --- |
| Exception context chains could grow without a total bound | Added identity-cycle, context-depth, and total-frame validation | `VmTracebackTest.tracebackModelRejectsUnboundedContextChains` |
| Standalone runtime and host-service limits could disagree | Configuration rejects mismatched limits | `Stage15SecurityTest.configurationRejectsMismatchedHostServiceLimits` |
| Rejected async operations could schedule a task after a limit failure | Check runnable/waiter/suspended capacity before state transitions | `Stage15AsyncValidationTest.failedAwaitDoesNotScheduleTaskBeyondSuspendedLimit` |
| Untrusted collection counts could cause excessive decoder allocation | Validate counts against remaining input and configured maxima before allocation | Source-map, checkpoint, and Blueprint hostile-count tests; 500-input adversarial sweeps |
| Standalone debugger could not reattach after detach | Reattach when the existing debugger is absent or detached | `Stage15StandaloneStressTest.repeatedDebuggerAttachAndDapDisconnectReleaseCleanly` |
| Debugger inspection returned live mutable guest collections | Detached bounded snapshots for collections; opaque snapshots for live VM/reference values | `Stage15DebuggerSecurityTest` (4 tests), existing debugger/DAP suites |

No performance optimization was retained. The benchmark campaign did not establish a safe,
measurement-justified optimization that outweighed the runtime's accounting and security invariants.

## 4. Security review

This is a threat-oriented review, not a formal security proof. The guest/host boundary was reviewed
for reflection and class access, host-object leakage, filesystem and archive traversal, symlink
escapes, package integrity and lockfiles, capability escalation, protected imports, malformed PBC,
resource exhaustion, cache retention, GC roots, iterator mutation, async cancellation, debugger
inspection, LSP/DAP framing, standalone I/O, and NeoForge device/energy boundaries.

Test-covered defenses include default-deny capabilities, confined VFS and path checks, package
integrity/dependency bounds, malformed-input rejection, instruction/memory/output limits, task and
file-handle cleanup, cooperative cancellation, and bounded debugger/LSP/DAP inspection. The new
debugger snapshot boundary prevents a host caller from mutating guest lists or dictionaries through
`locals`, `globals`, or `operandStack`; nested cycles terminate and opaque values do not retain the
original VM object. Existing native-memory and host-reference tests remain in the full suite.

Unresolved or inferred risks are not represented as proven safe: checkpoint restore GC callback
behavior was noted but not reproduced as a failure, and a long-running NeoForge soak test was not
performed. No new unrestricted host API was added.

## 5. Resource limits

Standalone defaults include:

```text
maxSourceBytes=1000000       maxPbcBytes=1000000
maxInstructions=100000       maxMemoryBytes=4194304
maxExecutionMillis=30000     maxOutputBytes=1048576
maxStorageBytes=16777216     maxTasks=64
maxSuspendedTasks=64         maxRunnableTasks=65
maxOpenFileHandles=16        maxModules=128
maxSessions=64               maxPackages=128
maxPackageDependencyDepth=16 maxCallDepth=64
maxOperandStack=256          maxCollectionElements=1000000
maxCallArguments=64          instructionsPerSlice=100
```

Other enforced bounds include the 64-entry PBC verification cache, traceback limits of 64 frames,
8 context entries, 64 tracked exception snapshots, and 4,096 total frames, and debugger defaults of
64 inspected frames, 256 variables, 64 operand slots, 64 breakpoints, 4 debugger sessions, and 64
inspected tasks. Debugger value snapshots have an additional 1,024-node, depth-32, 1 MiB bound.
`VmDebugLimits.maxTracebackDepth` remains an API-compatibility field but is not consumed by a
current debugger traceback API; `VmTraceback` enforces the actual traceback bounds.

Standalone CLI exit codes are `0` success, `1` source/PBC/guest failure, `2` usage/host/configuration
failure, `3` cooperative cancellation, and `4` execution/memory/instruction/output limit.

## 6. Stress campaign

The stress tests are bounded and reproducible. The latest run wrote
`build/reports/powerup-benchmarks/stage15-stress.txt`; the following are its measured outcomes.
Durations are nanoseconds from this sandbox run, and logical bytes are guest-heap accounting rather
than total JVM process memory.

| Workload | Outcome | Instructions | Peak logical bytes | Duration ns |
| --- | --- | ---: | ---: | ---: |
| cyclic graph GC (101 objects) | COMPLETED | 0 | 3200 | 11561 |
| 50 session create/run/release cycles | COMPLETED | 250 | 0 | 558625 |
| 80 verification-cache modules (64 entries) | COMPLETED | 0 | 0 | 5649511 |
| 20-module import graph | COMPLETED | 203 | 3352 | 556139 |
| 2,000-element collection | COMPLETED | 12018 | 48520 | 955342 |
| collection over 16-element limit | MEMORY_LIMIT_EXCEEDED | 4 | 264 | 109883 |
| 300 allocation/GC iterations | COMPLETED | 3613 | 14656 | 243846 |
| 16 async tasks | COMPLETED | 215 | 2536 | 280193 |
| cancellation after 20 slices | CANCELLED | 200 | 810 | 254679 |
| recursion depth 20 | COMPLETED | 253 | 4104 | 110701 |
| recursion over depth-2 limit | CALL_DEPTH_EXCEEDED | 15 | 608 | 72433 |
| instruction budget 2,000 | INSTRUCTION_LIMIT_EXCEEDED | 2000 | 4728 | 212534 |

Additional reports cover a 32-package dependency graph and depth-limit rejection, standalone output
and file-handle cleanup, debugger reuse, malformed-input repetition, and repeated LSP/DAP requests.
The adversarial suite performs four deterministic 500-input malformed sweeps over source maps, PBC,
checkpoint graphs, and Blueprint graphs. These tests are bounded; they are not a substitute for an
unbounded production soak test.

## 7. Benchmark campaign

`Stage15BenchmarkTest` uses **2 warmups and 7 iterations**, reports median and p95, and retains raw
samples in `build/reports/powerup-benchmarks/stage15-benchmarks.csv`. Source programs are compiled
once before repeated execution so compilation is separate from session/VM execution; PBC loading
and verification are measured separately. Benchmark limits are `maxInstructions=2000000`,
`maxMemoryBytes=64000000`, `maxCollectionElements=100000`, and `maxOutputBytes=1048576`.

Environment:

```text
javaVersion=21.0.13.1
javaVendor=Eclipse Adoptium
osName=Linux
osArch=amd64
processors=4
maxHeapBytes=1073741824
warmup=2
iterations=7
```

The following are the latest measured median/p95 nanoseconds. They are one noisy sandbox run;
no baseline superiority or cross-language comparison is claimed.

| Workload | Canonical median / p95 | Standalone median / p95 |
| --- | ---: | ---: |
| module imports | 66951 / 161785 | 375953 / 454487 |
| async task switching | 154969 / 595854 | 418941 / 6356239 |
| PBC loading/verification | 41861 / 48680 | 126541 / 200953 |
| arithmetic | 889878 / 997380 | 1208655 / 1377142 |
| function calls/recursion | 101763 / 118696 | 312392 / 342536 |
| collection iteration | 410112 / 515956 | 730788 / 1196701 |
| dictionary lookup | 1089269 / 1289622 | 1451791 / 4956945 |
| string processing | 288801 / 384751 | 890455 / 9178690 |
| comprehension/slicing | 193231 / 319779 | 758095 / 1308645 |
| object method calls | 1031892 / 1436332 | 1275735 / 1384489 |
| generator execution | 137148 / 289658 | 524206 / 753327 |
| allocation/GC pressure | 716349 / 803959 | 1003949 / 1157257 |

VFS measurements use different host backends and are not directly comparable: standalone
`1464591 / 1529141` ns versus canonical in-memory VFS
`62208 / 109536` ns. Startup measurements
are standalone `239354 / 592536` ns and canonical session
`19141 / 71947` ns. Raw min/max and all
seven samples are in the generated CSV.

## 8. Memory, GC, and scheduler findings

The cyclic-graph test verifies that unreachable cyclic objects are reclaimed while a rooted cycle
remains reachable. Repeated session creation/release, verification-cache pressure, async task
completion, cancellation, and file-handle cleanup all completed within their configured bounds.
The scheduler remains cooperative and host-driven; no Java thread or preemptive VM was introduced.
These are deterministic leak-oriented checks, not a proof that every possible host reference is
collected. JVM process memory and guest logical heap usage are reported separately.

## 9. Build and CI validation

Verified locally:

```text
./gradlew standaloneJar standaloneTools -PtoolArgs="run examples/standalone/hello.pu" --no-daemon
BUILD SUCCESSFUL

java -jar build/libs/powerup-0.1.0-alpha.1-standalone.jar run examples/standalone/hello.pu
Hello from standalone Power Up!

java -jar build/libs/powerup-0.1.0-alpha.1-standalone.jar version
powerup-tooling 0.1.0-alpha.1

java -jar build/libs/powerup-0.1.0-alpha.1-standalone.jar check examples/standalone/hello.pu
```

The standalone JAR contains no NeoForge integration or mod entrypoint classes. The complete local
NeoForge/Gradle path was attempted but failed at `:createMinecraftArtifacts` during NeoForm
`decompile` with `NodeExecutionException: Node action for decompile failed` / `Failed to execute
tool`. That failure is not reported as a successful build or hidden with test exclusions. GitHub
CI must provide the NeoForge build/test evidence for the pushed commit; its result is reported in
the final delivery report and PR #2 checks.

## 10. Known limitations and deferred work

- No formal security proof, cross-language performance claim, or unlimited soak-test claim is made.
- Local NeoForge artifact generation and real Minecraft execution remain unverified in this sandbox.
- Conditional breakpoints and arbitrary suspended-task stepping remain unsupported where they would
  require unsafe expression evaluation or misleading scheduler behavior.
- Debugger snapshots intentionally expose opaque metadata for objects, closures, iterators, native
  functions, tasks, and exceptions rather than live internals; nested object-field expansion is not
  provided by the current DAP subset.
- Checkpoint restore GC cleanup callback behavior remains an unreproduced code-review hypothesis,
  not a confirmed defect or a verified guarantee.
- Remote package registries, general networking, process spawning, and unrestricted host filesystem
  access remain outside this stage. Stage 16 is not started.
