# Performance benchmarks and optimization notes

> **Status (M35):** repeatable microbenchmark suite (JDK-only runtime core) and a real-server stress harness are implemented and measured. Baselines below were recorded in the development sandbox (shared CPU, Temurin 21); treat them as relative references, not absolute guarantees. No runtime micro-optimization was applied because profiling showed hot paths dominated by mandatory accounting, quota, and identity invariants that must be preserved; see [Optimization notes](#optimization-notes).

## 1. Measurement methodology

### Microbenchmarks (simulated JVM workloads)

`PerformanceBenchmarkTest` (unit test suite) warms up and repeats each operation, then appends machine-readable lines to `build/reports/powerup-benchmarks/runtime-benchmarks.txt`. These measure the JDK-only runtime core only — they are **not** Minecraft server measurements.

### Real-server stress measurements

`StressServerIntegrationTest` (env-gated, `POWERUP_STRESS_IT=<file> POWERUP_STRESS_DEVICES=<n>`) places N computers running compiled programs plus N/2 programmable fabricators processing items on a real NeoForge server, lets the normal lifecycle tick them (no manual block entity ticks), measures per-tick server work time (Pre→Post event delta) in a steady-state window, and stops the server. The stress area chunks are force-loaded for the run because a dedicated server with no players unloads chunks beyond the spawn area; this is a harness measure, documented here.

## 2. Runtime core baselines (microbenchmarks)

| Operation | Measured cost |
| --- | ---: |
| Compile pipeline (lex + parse + compile + verify, per program) | ~1.3 ms |
| Bytecode verification (per module) | ~0.13 ms |
| PBC codec round-trip (encode + decode, 601-byte module) | ~2.0 ms |
| VM execution | 2915 instructions per program run |
| Program startup + shutdown (session create, run, release) | ~0.4 ms |
| Scheduler record lifecycle (register, run to completion, remove) | ~1.9 ms |
| Value allocation (list + dictionary + put) | ~8 µs |
| Wired message delivery (send + receive + network tick) | ~26 µs |
| Wireless discovery scan (16 peers) | ~19 µs |
| Wireless signal lookup | ~3.6 µs |
| Robot movement request + apply + cooldown ticks | ~19 µs |
| Machine processing tick (fabricator recipe step) | ~15 µs |

## 3. Real-server stress results (fixed build)

Per-tick server work time (average / p95), all placed programs ran to completion:

| Computers (plus N/2 fabricators) | Avg tick | P95 tick |
| ---: | ---: | ---: |
| 1 | ~0.3–10 ms (noisy, single-device window) | — |
| 10 | ~0.7 ms | ~1.6 ms |
| 25 | ~0.7 ms | ~1.4 ms |
| 50 | ~2.7 ms | ~5.7 ms |
| 100 | ~1.0 ms | ~2.1 ms |

All configurations stay far below the 50 ms tick budget; tick cost scales gently with device count. Numbers vary with sandbox CPU contention; rerun the harness for current values.

## 4. Scalability defects found and fixed (M35)

1. **Wired network scope limit bricked devices (fixed).** `WiredNetworkManager.MAX_NODES_PER_SCOPE = 64` caused computer network registration to fail beyond 64 network-capable devices in one scope; `ComputerServerRuntime.register` treated that as fatal and `ComputerBlockEntity.onLoad` deactivated the device, so computers past the limit never ticked and `requestRun` was denied (`COMPUTER_UNAVAILABLE`). Verified experimentally: 64/64 completed at N=64, exactly 64 completed at N=70/100 before the fix. Fix: network endpoint registration is now best-effort per transport — a full scope or wireless registry only disables that device's networking; the device keeps ticking and running programs. Duplicate device identity still fails registration (security invariant preserved). Verified: N=70 and N=100 complete 100%.
2. **Computer double-ticking regression from M34 (fixed).** M34 added a block entity ticker to `ComputerBlock`, but computers are already ticked by the central `ComputerServerRuntime` round-robin loop (max 4 computer ticks per server tick). The added ticker double-ticked selected computers and bypassed the bound. Fix: reverted the ticker; computers tick only through the central runtime. A regression check now asserts the computer block registers no block entity ticker.

## 5. Optimization notes

- The VM dispatch loop, scheduler queues, and value allocation were inspected. Per-operation cost is dominated by mandatory resource accounting, memory-quota checks, heap registration, and identity allocation — invariants that preserve memory limits, GC correctness, and deterministic budgets. Removing or weakening them would violate the runtime's safety contracts, so no micro-optimization was applied.
- The central computer tick loop scans all registered computers each server tick for availability refresh (endpoint updates are no-ops when unchanged) and selects at most 4 computers per tick for execution (round-robin, `ComputerTickSchedule`). This bounds per-tick work; measured scaling is gentle (section 3).
- Optimization candidates for a future profiling-driven milestone: per-instruction accounting in the VM hot loop, and allocation-heavy value creation paths. Both require profiler data to justify changes.

## 6. Known performance limitations

- Stress measurements come from a shared development sandbox; absolute numbers are not representative of player hardware.
- The stress harness force-loads its area chunks (no players online would otherwise unload them); this is a harness measure, not mod behavior.
- Wired energy networks and wired network scopes are bounded at 64 nodes per scope by design; devices beyond a bound degrade gracefully (networking unavailable) rather than breaking.
- Wireless registries are bounded at 256 registered devices globally; overflow degrades wireless links only.

## 7. Stage 15 validation campaign

Stage 15 adds a reproducible JDK-only benchmark and stress campaign for the canonical VM and
standalone host. `Stage15BenchmarkTest` uses two warmups and seven measured iterations, reports
median and p95, and retains every raw sample in
`build/reports/powerup-benchmarks/stage15-benchmarks.csv`. `Stage15StressTest` and the standalone,
package, LSP, and DAP stress suites write their bounded workload results under the same report
directory. These are sandbox measurements, not player-hardware guarantees or comparisons with
ComputerCraft/OpenComputers.

The latest measured environment and summary are recorded in
[the Stage 15 final validation report](stage15-final-validation.md). No Stage 15 performance
optimization was retained: the campaign did not establish a measurement-justified change that
outweighed the required correctness, accounting, and security invariants.
