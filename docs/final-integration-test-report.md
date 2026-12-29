# Final integration test report (M37)

> **Status (M37):** full integration test matrix executed against a real NeoForge
dedicated server. Unit, robot integration, and new integration-matrix suites all
pass. Graphical client gameplay and player-driven interactions remain manual
verification (see [Manual verification](#manual-verification)). The MIT license
declaration still has no LICENSE file and no verified copyright holder — this
remains an unresolved release blocker (see [Release blockers](#release-blockers)).

## 1. Test environment

| Item | Value |
| --- | --- |
| Minecraft | Java Edition 1.21.11 |
| Loader | NeoForge 21.11.48 |
| Java | Temurin 21.0.13.1 (JDK 21) |
| Server type | Headless dedicated server (`gradlew runServer`), no graphical client, no players online |
| Branch / base commit | `vibe/feat/parser-ast-225498` / `7c938c4` (M36) |
| Mod version | 0.1.0-alpha.1 |

Environment notes that affect interpretation:

- A dedicated server with no players online does not tick block entities in
  chunks that are not in block-ticking range (vanilla behavior:
  `ServerLevel.shouldTickBlocksAt` requires the chunk simulation level to be
  block-ticking). The integration-matrix harness force-loads its test chunk
  (`ServerLevel.setChunkForced`); the forced-ticket propagation to
  block-ticking range takes a variable number of ticks, so the harness
  re-applies the force-load every tick during the first 60 ticks and starts
  assertions afterwards. The pre-existing robot harness
  (`RobotServerIntegrationTest`) instead drives block entities with explicit
  `serverTick()` calls, which is the established pattern for robot, machine,
  and computer ticks in this codebase.
- All server runs used `-x createMinecraftArtifacts` with the restored
  NeoForge artifacts in `build/moddev/artifacts/` (sandbox limitation,
  unchanged from M36).

## 2. Baseline verification

- Branch `vibe/feat/parser-ast-225498`, HEAD `7c938c4` (M36), matching the
  expected baseline.
- Working tree clean except untracked `logs/` (never committed).
- PR #2 open, draft, unmerged. No release tag, no GitHub Release.
- CI on `7c938c4` green before M37 changes.

## 3. Test matrix coverage

| Matrix area | Coverage | Where |
| --- | --- | --- |
| A. Energy and infrastructure | Coal generator burns and produces; energy flows generator → cable → battery (battery charged to 400 FE); after the generator stops, the battery discharges 400 → 0 into a computer through a second cable (computer 0 → 400); no energy appears from nothing (all handlers stay at 0 with no source); capacity bounds hold (no duplication) | `IntegrationMatrixServerTest` write phase |
| B. Computers and OS | Real computer in world: shell `help`, VFS `write`/`cat`/`rm` round-trip, `robot list` discovery of an adjacent owned robot (M31.2 regression) and hiding of robots owned by another owner | `IntegrationMatrixServerTest` write phase |
| C. Language and VM pipeline | Lexer → Parser → Compiler → PBC → Verifier exercised on a real server for program install/run (blueprint scenario and persistence program); full pipeline semantics covered by the 715 unit tests | Unit suite + matrix harness |
| D. Blueprint | Graph → registry validation → AST compile → PBC compile → PBC verify → install on a real computer → program executes to completion (`STOPPED`, not `FAULTED`); invalid graph (missing required inputs) rejected by validator and compiler | `IntegrationMatrixServerTest` write phase |
| E. Programmable machines | Sorter and fabricator placement, processing, and program execution | `RobotServerIntegrationTest` (135 checks) |
| F. Robot construction and operation | Discovery, deployment, pickup/restore, movement, collision, energy, program assignment/start/pause/resume/stop, multi-robot scenarios | `RobotServerIntegrationTest` (135 checks). Assembly-station player interaction (item insertion via held items, claim workflow) is **not** automated — requires a player; see manual checklist |
| G. Sensors and automation | Block/distance/entity/energy/environment/robot-state sensor calls, obstacle-avoidance automation, low-energy response | `RobotServerIntegrationTest` (135 checks) |
| H. Networking | Wired cable network, wireless discovery/send/receive/pending/signal/channel, energy charging on transmission, channel mismatch | `RobotServerIntegrationTest` (135 checks) |
| I. Persistence and world lifecycle | Two-phase save/restart cycle on the same world directory: battery energy (500), computer energy (400), installed computer program, and robot identity/deployment/ownership all verified after a full server restart | `IntegrationMatrixServerTest` read phase |
| J. Multiplayer and isolation | Not automated headlessly (requires players). Ownership enforcement is covered at the service level (`robot list` hides other owners' robots); two-player interaction is manual | Manual checklist |

## 4. Exact commands

```bash
# Unit suite (715 tests)
./gradlew test -x createMinecraftArtifacts \
  -Dorg.gradle.jvmargs="-Xmx384m -XX:MaxMetaspaceSize=128m" \
  --no-configuration-cache --console=plain --rerun-tasks

# Robot integration suite (135 checks)
rm -rf run && mkdir -p run && echo "eula=true" > run/eula.txt
POWERUP_ROBOT_IT=/tmp/robot-it-result.txt ./gradlew runServer \
  -x createMinecraftArtifacts \
  -Dorg.gradle.jvmargs="-Xmx384m -XX:MaxMetaspaceSize=128m" \
  --no-configuration-cache --console=plain

# Integration matrix, write phase (build world, run scenarios, save, stop)
rm -rf run && mkdir -p run && echo "eula=true" > run/eula.txt
POWERUP_MATRIX_IT=/tmp/matrix-write.txt POWERUP_MATRIX_PHASE=write ./gradlew runServer \
  -x createMinecraftArtifacts \
  -Dorg.gradle.jvmargs="-Xmx384m -XX:MaxMetaspaceSize=128m" \
  --no-configuration-cache --console=plain

# Integration matrix, read phase (restart against the same world, verify restore)
POWERUP_MATRIX_IT=/tmp/matrix-read.txt POWERUP_MATRIX_PHASE=read ./gradlew runServer \
  -x createMinecraftArtifacts \
  -Dorg.gradle.jvmargs="-Xmx384m -XX:MaxMetaspaceSize=128m" \
  --no-configuration-cache --console=plain
```

Result files: `/tmp/robot-it-result.txt` (`ROBOT_IT_RESULT`),
`/tmp/matrix-write.txt` and `/tmp/matrix-read.txt` (`MATRIX_IT_RESULT`).

## 5. Results

| Suite | Result |
| --- | --- |
| Unit tests | **715 tests, 0 failures, 0 errors, 0 skipped** (98 suites) |
| Robot integration (`RobotServerIntegrationTest`) | **135 PASS, 0 FAIL** (`ROBOT_IT_RESULT=PASS`) |
| Integration matrix write phase (`IntegrationMatrixServerTest`) | **27 PASS, 0 FAIL** (`MATRIX_IT_RESULT=PASS`) |
| Integration matrix read phase (restart persistence) | **4 PASS, 0 FAIL** (`MATRIX_IT_RESULT=PASS`) |
| JSON/resource validation | 124 files valid (unchanged from M36; no resource changes in M37) |
| Clean build | `compileJava`/`test`/`runServer` successful with the sandbox artifact workaround |

Total automated real-server integration checks: 135 + 27 + 4 = **166**.

## 6. Defects discovered and fixed in M37

| # | Severity | Subsystem | Description | Resolution |
| --- | --- | --- | --- | --- |
| 1 | Metadata | Mod metadata | `neoforge.mods.toml` declared no author; project owner confirmed `TheAGX` | Added `authors="TheAGX"` to `src/main/templates/META-INF/neoforge.mods.toml` |
| 2 | Test gap (documentation) | Integration testing | Energy block-entity tickers (generator/cable) had never been exercised by any automated suite: the robot harness drives ticks manually and headless servers do not tick non-forced chunks without players | New `IntegrationMatrixServerTest` force-loads its chunk and verifies real generator→cable→battery→computer energy flow with naturally ticking block entities; behavior documented in section 1 |
| 3 | Release packaging | Build | The new `IntegrationMatrixServerTest` harness class was initially packaged into the distributable JAR because the jar exclude list only covered the two older harnesses | Added the `IntegrationMatrixServerTest*` exclude to the `jar` task in `build.gradle`; rebuilt JAR verified to contain zero harness classes |

No mod runtime defects were discovered by the M37 matrix runs; all 166
integration checks passed on first complete execution after harness
calibration. Defects 1 and 3 above were found and fixed during M37.

## 7. Automated vs manual verification

- **Automated (this report):** unit suite, robot integration suite,
  integration-matrix write/read phases — all real NeoForge dedicated server
  runs, no mocks for world-dependent behavior.
- **Headless client checks:** none in M37 (no graphical client available in
  the sandbox; the CI client smoke test uses NeoForge's built-in self-test).
- **Manual (not performed here):** see [manual-testing-checklist.md](manual-testing-checklist.md).

## 8. Known limitations

- Assembly-station player interaction (component insertion/removal via held
  items, assembly start/claim via empty-hand/shift interaction) cannot be
  driven headlessly without a player entity; the underlying `RobotAssembly`
  runtime logic is unit-tested, the block-entity interaction path is manual.
- Two-player multiplayer interaction, terminal GUI usage, and Blueprint editor
  screen usage require a graphical client and are manual.
- The integration-matrix energy scenario starts the generator burn by setting
  its burn fields directly (reflection) because fuel insertion is a
  player-interaction path; the burn→production→transfer path itself is
  exercised with naturally ticking block entities.
- Forced-chunk block-ticking propagation in headless servers is timing
  dependent; the harness re-applies the force-load and starts assertions after
  a fixed delay rather than polling the tick state.

## 9. Release blockers

1. **Missing LICENSE file.** `gradle.properties` declares `mod_license=MIT`
   but the repository has no LICENSE file and no verified copyright holder.
   Do not fabricate one; the project owner must supply the legal text and
   holder before public release.
2. Graphical client verification of screens/interaction flows (terminal,
   Blueprint editor, assembly station UI) has not been performed in any
   milestone; required before advertising a polished Alpha.

## 10. Recommended M38 work

1. Supply the LICENSE file and copyright holder (release blocker #1).
2. Run the manual testing checklist on a graphical client and record results.
3. Add a headless fake-player harness if assembly-station interaction should
   be automated (evaluate cost vs. manual coverage first).
4. Consider a persistent integration-test world template so the write/read
   persistence cycle can run in CI without a manual two-phase invocation.
