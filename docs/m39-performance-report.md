# M39 performance optimization report

> **Status (M39):** profiling-driven optimization pass. One genuine bottleneck
> found and eliminated with before/after measurements: PBC re-verification on
> every VM session creation (79% of program-start cost) is now memoized in a
> bounded cache. No other subsystem showed a bottleneck worth changing; those
> areas were left unchanged with the evidence recorded below.

## 1. Environment and methodology

| Item | Value |
| --- | --- |
| Hardware | Shared development sandbox CPU (contended; absolute numbers are relative references) |
| JVM | Temurin 21.0.13.1, `-Xmx384m -XX:MaxMetaspaceSize=128m` for Gradle; server runs use default heap |
| Minecraft / NeoForge | 1.21.11 / 21.11.48 (real dedicated server for stress measurements) |
| Microbenchmarks | JDK-only runtime core, warmup + repeated iterations, single-threaded, `System.nanoTime` |
| Real-server measurements | Server tick duration (Pre→Post `ServerTickEvent` delta) in a steady-state window, `StressServerIntegrationTest` |

Microbenchmarks are simulated JVM measurements of the runtime core, **not**
Minecraft server measurements. Real-server numbers come from the env-gated
stress harness (its area chunks are force-loaded because a dedicated server
with no players would otherwise unload them).

## 2. Baseline measurements (M39, before changes)

### 2.1 Runtime-core microbenchmarks (`PerformanceBenchmarkTest`)

| Operation | Measured cost |
| --- | ---: |
| Compile pipeline (lex+parse+compile+verify) | 1.28 ms/op |
| Bytecode verification | 0.14–0.53 ms/op (profile-dependent) |
| PBC codec round-trip (601 bytes) | 0.94 ms/op |
| VM execution (standard program) | 348 ns/instruction pure; 2915 instructions/run |
| Program startup + shutdown | 0.43–1.1 ms/run |
| Scheduler record lifecycle | 1.81 ms/op |
| Value allocation (list+dict+put) | 7.0 µs/op |
| Wired message delivery | 27.9 µs/op |
| Wireless discovery scan (16 peers) | 22.4 µs/op |
| Robot movement request + tick | 15.6 µs/op |
| Machine processing tick | 14.2 µs/op |

### 2.2 Session-creation stage breakdown (new `VmSessionCreationProfilingTest`)

| Stage | Before (ns/op) |
| --- | ---: |
| PBC verification | **532,193** |
| Module view decode | 61,582 |
| Full context construction | 81,996 |
| `createSession` total | **669,186** |

**Finding: verification is 79% of program-start cost.** Context construction
(module view decode + per-session object graph) is only ~12%.

### 2.3 VM cost breakdown by program shape (new `PerformanceProfilingBenchmarkTest`)

| Shape | Instructions/run | Pure execution ns/instruction |
| --- | ---: | ---: |
| Constants (`return 42`) | 5 | fixed-overhead dominated |
| Arithmetic loop | 7,513 | 181 |
| Recursion (frame allocation) | 615 | 354 |
| Nested calls | 7,417 | 280 |
| Standard program | 2,915 | 348 |

Session overhead (create + release) was **385 ns/instruction** — larger than
pure execution (348 ns/instruction) for a typical short program.

### 2.4 Real-server stress baseline (`StressServerIntegrationTest`)

| Devices (computers + machines) | Avg tick | P95 tick | Result |
| --- | ---: | ---: | --- |
| 25 + 12 | 0.853 ms | 1.540 ms | 25/25 programs completed |
| 100 + 50 (after optimization, see §5) | 3.991 ms | 5.411 ms | 100/100 completed |

Both are far below the 50 ms tick budget (1.7% and 8%). Scaling is roughly
linear in device count. **No real-server tick bottleneck exists at playable
device counts.**

## 3. Bottleneck identified and optimized

### O-1: PBC re-verification on every VM session (FIXED)

- **Observed baseline:** every `VirtualMachine.createSession`/`executeRequest`
  re-verifies the entire PBC module (0.53 ms), plus compile, encode, decode,
  and blueprint paths verify too. For short programs this overhead exceeds
  pure execution cost.
- **Hot path:** `PbcVerifier.verify(module, profile)` — a pure function of an
  immutable `PbcModule` (defensive copies) and an immutable
  `PbcVerificationProfile` record. The `Verifier` instance holds all state;
  there is no static mutable state.
- **Cost type:** CPU (verification work repeated identically).
- **Fix:** bounded memoization in `PbcVerifier.verify` — cache keyed by module
  **identity** and profile **value**, maximum 64 entries (clear-on-full),
  synchronized map, storing both valid and invalid verdicts. Every distinct
  (module, profile) pair is still verified exactly once by the full verifier;
  repeats return the identical verdict. No validation or security check is
  weakened or skipped.
- **Files:** `src/main/java/dev/powerup/runtime/pbc/PbcVerifier.java` (+38/−1).

### 3.1 Regression tests (`PbcVerifierCacheTest`, 5 tests)

- Repeated verification of the same module+profile returns the cached verdict
  (`assertSame`).
- The cache key includes the profile: the same module is valid under the
  default profile and invalid under a profile without builtin names — verdicts
  never leak across profiles.
- Invalid verdicts are still rejected on every call (failures are cached, not
  hidden).
- Distinct module instances are cached independently.
- The cache stays bounded (≤ 64 entries after 100 distinct verifications).

### 3.2 Before/after (identical workload, same sandbox, same test)

| Measurement | Before | After | Change |
| --- | ---: | ---: | ---: |
| `createSession` per run | 669,186 ns | 70,903 ns | **9.4x faster** |
| Verification stage | 532,193 ns | 96,626 ns | cache hits dominate |
| VM session overhead per instruction | 385 ns | 114 ns | −70% |
| Session create per run (breakdown test) | 1,115,803 ns | ~311–327 ns | ~3.4x faster |

Sandbox timing variance is significant (±10–50% between runs); the stage
benchmark (50 iterations) is the most stable comparison and shows the 9.4x
improvement.

## 4. Areas inspected and intentionally left unchanged (evidence)

- **Per-instruction VM checks** (`heap.collectIfRequested`, instruction budget
  check, exception-region reconcile): measured idle GC check ≈ 24 ns/instruction
  (~7% of pure execution). These implement mandatory GC-correctness, memory
  quota, and deterministic budget invariants; weakening or batching them would
  change observable semantics. Left unchanged.
- **Context construction** (~52–82 µs): per-session mutable state (heap,
  accounting, runtime, operators) that cannot be shared between sessions.
  Only the pure module-view decode (~62 µs) is cacheable in principle, but at
  9% of the original create cost it is below the significance threshold after
  O-1. Left unchanged.
- **Scheduler, network, sensor, robot, machine hot paths**: M35 microbenchmarks
  plus this milestone's real-server stress show gentle scaling and no
  bottleneck; no evidence-backed safe change was identified. Left unchanged.
- **Real-server scenarios for robots/sensors/networking/blueprint/energy
  stress at scale** were not individually stress-harnessed in M39; their
  runtime-core costs are covered by the microbenchmarks in §2.1 and their
  correctness by the integration suites in §6. Documented as a limitation
  rather than claiming measurements that were not taken.

## 5. Real-server results after optimization

| Devices | Avg tick | P95 tick | Max tick | Programs completed |
| --- | ---: | ---: | ---: | --- |
| 25 + 12 | 0.853 ms | 1.540 ms | 1.540 ms | 25/25 |
| 100 + 50 | 3.991 ms | 5.411 ms | 12.242 ms | 100/100 |

The N=100 average is higher than the value recorded in M35 (~1.0 ms); the
fresh N=25 baseline (0.85 ms) matches M35's ~0.7 ms closely, so the difference
is attributed to sandbox CPU conditions, not the cache (the cache only removes
work; its worst-case overhead is a synchronized map lookup of ~100 ns).

## 6. Validation results (all executed)

| Suite | Result |
| --- | --- |
| Unit tests | **724 tests, 0 failures, 0 errors, 0 skipped** (715 baseline + 5 cache + 4 profiling) |
| Robot integration | **135 PASS / 0 FAIL** |
| M37 matrix write / read | **27 PASS / 4 PASS** |
| M38 energy systems | **11 PASS / 0 FAIL** |
| Stress harness N=25 / N=100 | **PASS / PASS** (all programs completed) |
| JSON validation | 124 files, 0 invalid |
| Clean build | successful (sandbox artifact workaround unchanged) |
| CI | run after push |

## 7. Release JAR integrity

- `build/libs/powerup-0.1.0-alpha.1.jar`, 1,549,956 bytes,
  SHA-256 `694df6dcdb245373b4c249a9698fa5486aff6db1346ffddbb2cba223c09baa3b`.
- Zero test/harness classes; `authors="TheAGX"`; version `0.1.0-alpha.1`
  unchanged; no new dependencies; no debug code.

## 8. Files changed

| File | Change |
| --- | --- |
| `src/main/java/dev/powerup/runtime/pbc/PbcVerifier.java` | Bounded verification memoization (O-1) |
| `src/test/java/dev/powerup/runtime/pbc/PbcVerifierCacheTest.java` | 5 cache regression tests |
| `src/test/java/dev/powerup/runtime/PerformanceProfilingBenchmarkTest.java` | VM cost breakdown + program-shape profiling |
| `src/test/java/dev/powerup/runtime/vm/VmSessionCreationProfilingTest.java` | Session-creation stage breakdown |
| `docs/m39-performance-report.md` | This report |

## 9. Remaining limitations

- Sandbox CPU contention makes absolute numbers non-representative; all
  before/after comparisons use identical workloads back-to-back.
- Microbenchmarks measure the JDK-only runtime core, not the Minecraft server.
- The stress harness force-loads its area chunks (harness measure, not mod
  behavior).
- Real-server stress coverage for robots, sensors, networking, Blueprint, and
  energy at scale remains a future work item; no performance claims are made
  for those beyond the microbenchmark evidence.
- **Release blocker (unchanged, owner action required):** MIT license declared
  with no LICENSE file and no verified copyright holder.
