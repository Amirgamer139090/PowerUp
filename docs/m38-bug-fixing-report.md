# M38 bug-fixing and stabilization report

> **Status (M38):** systematic audit of all Power Up! subsystems against the M37
> baseline. One confirmed defect found and fixed (hydroelectric generators
> ignored flowing water), with a real-world regression test that fails before
> the fix and passes after. New real-server integration coverage added for
> solar, wind, and transformer energy systems. All other audited subsystems
> showed no confirmed defects and were left unchanged.

## 1. Baseline verification

- Branch `vibe/feat/parser-ast-225498`, HEAD `a1968a9` (M37) — matches the
  expected baseline.
- Working tree clean except untracked `logs/` (never committed).
- CI on `a1968a9` green; PR #2 open, draft, unmerged.
- M37 reports (`docs/final-integration-test-report.md`,
  `docs/manual-testing-checklist.md`) reviewed; their known limitations were
  used as audit targets.

## 2. Subsystems audited

| Area | Result |
| --- | --- |
| A. Energy | **One defect found and fixed** (hydro + flowing water). Solar day/night, wind, transformer bridging, cable transfer, capacity bounds: no further defects; new integration coverage added. |
| B. Computers and OS | No defects. VFS path normalization rejects root escapes, forbidden characters, and over-long paths; quota enforcement unit-tested; power-loss suspension and `POWER_RESTORED: run or restart required` recovery verified as deliberate safe design. |
| C. Language and VM | No defects. 715 unit tests cover lexer→parser→compiler→verifier→VM, budgets, exceptions, and checkpoints; no host-exception leakage observed. |
| D. Blueprint | No defects. Graph validation, compilation, PBC verification, and execution covered by unit tests and the M37 matrix (graph→PBC→execute on a real computer). |
| E. Robots | No defects. Deployment registry rejects duplicate identities and enforces limits; movement/collision/persistence covered by the 135-check robot suite. |
| F. Sensors and automation | No defects. All sensor operations guard unloaded chunks at the runtime-core layer (`SensorSupport.requireLoaded`); no chunk force-loading from guest queries. |
| G. Networking | No defects. Wireless manager enforces range, channel, dimension, payload, queue, TTL, and energy checks; distance/signal math is overflow-safe and bounded. |
| H. NeoForge integration | One defect found (in the energy sampler, area A). Registration, capabilities, recipes, creative tab, and JSON resources validated. |

## 3. Confirmed bug

### B-1: Hydroelectric generator ignores flowing water

- **Severity:** High (a whole generator tier was non-functional for the common
  flowing-water case).
- **Reproduction:** place a hydroelectric generator adjacent to a flowing
  (non-source) water block sustained by a source; the generator produces 0
  energy. Adjacent *source* water works.
- **Root cause:** `RenewableEnvironmentSampler.water()` filtered candidates with
  `fluid.is(Fluids.WATER)`. `FluidState.is(Fluid)` is a fluid-**type** identity
  check (`getType() == fluid`), and flowing water has type
  `Fluids.FLOWING_WATER`, so every non-source water block was skipped. The
  non-source flow branch (`amount * 100 / 8`) below the check was unreachable
  dead code — clear evidence the flowing case was intended to work.
- **Fix:** match both water fluid types with the vanilla tag
  `fluid.is(FluidTags.WATER)` (`net.minecraft/tags/FluidTags`).
  Affected file: `src/main/java/dev/powerup/integration/neoforge/RenewableEnvironmentSampler.java`
  (2 insertions, 1 deletion).
- **Regression test:** `EnergySystemsServerTest` (real NeoForge server,
  `POWERUP_ENERGY_IT`). A source feeds one confined flow cell next to the
  hydro block (isolated flowing water cannot be used as a fixture — vanilla
  `FlowingFluid.tick` removes unfed flowing water on its next fluid tick).
  Verified: with the fix reverted the test **fails** on both flowing-water
  checks (stored=0); with the fix all checks **pass** (flowing water detected,
  10 FE/t at flow level 1, production continues at night).

## 4. New integration coverage (no defects found, coverage added)

`EnergySystemsServerTest` (env `POWERUP_ENERGY_IT`, real dedicated server):

- Solar panel produces during the day (200 FE) and produces nothing at night.
- Wind turbine produces during the day and keeps producing at night.
- Hydro generator detects adjacent **source** water (600 FE).
- Hydro generator detects adjacent **flowing** water (regression for B-1).
- Energy crosses a **transformer** from generator → cable → transformer →
  cable → battery (planned-tick path, real block entities and capabilities).
- Capacity bounds hold (no energy duplication).

## 5. Test counts and results (all executed)

| Suite | Result |
| --- | --- |
| Unit tests | **715 tests, 0 failures, 0 errors, 0 skipped** |
| Robot integration (`RobotServerIntegrationTest`) | **135 PASS / 0 FAIL** |
| M37 matrix write phase | **27 PASS / 0 FAIL** |
| M37 matrix read phase (restart) | **4 PASS / 0 FAIL** |
| M38 energy systems (`EnergySystemsServerTest`) | **11 PASS / 0 FAIL** |
| JSON validation | 124 files, 0 invalid |
| CI | run after push (see delivery section) |

## 6. Release JAR integrity

- `build/libs/powerup-0.1.0-alpha.1.jar`, 1,548,380 bytes,
  SHA-256 `379980abd1a5b2314732c3a4202887a1bfc6694ee8cbf5476feb15378f7864e1`.
- Zero test/harness classes (all four harnesses excluded in `build.gradle`).
- Metadata: `modId="powerup"`, `version="0.1.0-alpha.1"` (unchanged),
  `authors="TheAGX"`.
- No debug code, no new dependencies.

## 7. Files changed

| File | Change |
| --- | --- |
| `src/main/java/dev/powerup/integration/neoforge/RenewableEnvironmentSampler.java` | Fix B-1: `FluidTags.WATER` instead of `Fluids.WATER` identity check |
| `src/main/java/dev/powerup/integration/neoforge/EnergySystemsServerTest.java` | New real-server regression/integration harness |
| `build.gradle` | Exclude the new harness class from the distributable JAR |
| `docs/m38-bug-fixing-report.md` | This report |

## 8. Remaining known limitations

- Graphical client scenarios (terminal screens, Blueprint editor UI,
  assembly-station player interaction, two-player multiplayer) remain manual;
  see [manual-testing-checklist.md](manual-testing-checklist.md). The
  underlying logic is unit-tested (terminal protocol, blueprint editor
  service, `RobotAssembly` runtime); only the player/GUI layer is manual.
- Energy cable↔battery "sloshing" (a cable buffering energy back and forth
  with no destination) is observable but conserves energy and matches the
  documented buffer semantics; left unchanged as intended behavior.
- **Release blocker (unchanged, owner action required):** the MIT license
  declaration has no LICENSE file and no verified copyright holder.

## 9. Manual verification still required

Unchanged from M37 — see [manual-testing-checklist.md](manual-testing-checklist.md):
terminal GUI, Blueprint editor screens, assembly-station item interaction,
robot placement/pickup in-game, and two-player multiplayer ownership checks.
