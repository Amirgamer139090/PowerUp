# M41 final QA and release-readiness report

> **Release-readiness decision: CONDITIONALLY READY.**
>
> All automated technical gates passed (unit, integration, stress, build, JAR,
> isolated install, CI). Two owner actions remain before any public release:
> (1) confirm the legal copyright holder in the LICENSE file, and (2) perform
> the graphical-client manual verification, which could not be performed in
> this environment. Completing M41 does **not** authorize publishing the mod,
> pushing a release tag, creating a GitHub Release, or merging PR #2.

## 1. Baseline and scope

- Branch `vibe/feat/parser-ast-225498`, start HEAD `4390bd7` (M40), working
  tree clean except untracked `logs/`.
- PR #2 open, draft, unmerged; CI green on `4390bd7` before M41.
- Version `0.1.0-alpha.1`, mod ID `powerup`, author `TheAGX` — consistent
  across `gradle.properties`, `neoforge.mods.toml`, README, CHANGELOG,
  RELEASE-NOTES, and the tag-triggered release workflow.
- No feature, language, architecture, or version changes were made in M41.

## 2. Automated regression results (all executed in this milestone)

| Suite | Result |
| --- | --- |
| Unit tests | **729 tests, 0 failures, 0 errors, 0 skipped** |
| Robot integration (`RobotServerIntegrationTest`) | **135 PASS / 0 FAIL** |
| M37 matrix write phase | **27 PASS / 0 FAIL** |
| M37 matrix read phase (restart persistence) | **4 PASS / 0 FAIL** |
| M38 energy systems | **11 PASS / 0 FAIL** |
| M39 stress harness (N=25 computers + 12 machines) | **PASS** — 25/25 programs completed, 1.54 ms avg tick |
| M40 texture/model/layout/resource tests | included in the 729 unit tests |
| JSON validation | **124 files, 0 invalid** |
| Clean Gradle build | successful |
| GitHub CI on the pushed commit | green (verified after push) |

No test is skipped or disabled; no test harness class is packaged in the
release JAR; all 28 custom textures are present, referenced, and valid;
all registered blocks/items have models and English translations.

## 3. Manual client testing — NOT VERIFIED

**No graphical Minecraft client could be run in this environment** (no X11
display, no Xvfb, and no input injection capability even with a virtual
display). Therefore **all graphical and in-game manual scenarios are NOT
VERIFIED**, including: survival progression and crafting, in-world energy
setups, terminal/source editor/Blueprint editor interaction, robot assembly
and field operation, sensor automation, wired/wireless networking,
two-player behavior, and all visual rendering checks (textures, GUI scaling,
clipping, readability).

The exact manual procedure is in
[`docs/manual-testing-checklist.md`](manual-testing-checklist.md). No manual
test result is claimed anywhere in this report.

What **was** verified in a real environment: a clean isolated NeoForge
21.11.48 dedicated server (fresh installer download, Java 21) with the release
JAR in `mods/` — the mod was discovered (`Power Up! 0.1.0-alpha.1 (powerup)`),
initialized (`Power Up! initialized`), and the server reached `Done (3.743s)!`
with zero mod-related errors. This verifies server-side discovery and startup,
not gameplay.

## 4. Security and compatibility audit

- **Guest VM sandbox**: the VM executes a fixed opcode set with an allow-listed
  builtin set and a narrow device bridge; no host filesystem, process,
  reflection, or arbitrary network access exists in the runtime core (audited
  by inspection; no `ProcessBuilder`/`Class.forName`/reflection paths).
- **Device capability enforcement**: `DeviceExecutionContext` checks targeting
  capability, supported capabilities, and per-device grants before every
  device operation.
- **PBC verifier and cache (M39 change)**: verification is memoized in a
  bounded cache (64 entries) keyed by module identity and profile value;
  every distinct (module, profile) pair is still verified exactly once by the
  full verifier, and invalid verdicts are still rejected on every call.
  Regression tests prove profile-sensitive keys, invalid-verdict enforcement,
  and bounded size. No validation was weakened.
- **Limits**: instruction, memory, collection, queue, payload, storage, and
  registry bounds are enforced in the runtime core and covered by unit tests.
- **Ownership and permissions**: robot/computer/machine ownership checks are
  enforced server-side and covered by integration tests (including the
  `robot list` ownership regression).
- **Malformed data**: NBT load paths validate and clamp out-of-range values
  (generator, battery, cable, computer storage); corrupted snapshots are
  rejected safely (covered by persistence tests).
- **Client/server separation**: all state-changing logic is server-authoritative
  (`isClientSide` guards); the client package contains only screens/rendering.
- **Dependency scope**: no runtime dependencies are bundled; only test-scoped
  JUnit and provided NeoForge/Minecraft artifacts.
- **Chunk lifecycle and restart**: covered by the M37 matrix read phase
  (battery/computer energy, program, robot identity all restored exactly).

No security weakness was found. No restriction was weakened.

## 5. Release metadata and legal blocker

### Version consistency — PASS

`gradle.properties`, `neoforge.mods.toml` (template), README, CHANGELOG,
RELEASE-NOTES, and the release workflow all agree on: mod ID `powerup`,
version `0.1.0-alpha.1`, Minecraft `1.21.11`, NeoForge `21.11.48`, Java 21,
`authors="TheAGX"`. The release workflow remains tag-triggered (`v*`) and was
not triggered.

### Legal blocker — UNRESOLVED (owner action required)

**Correction to the record**: the M37–M40 reports stated that no LICENSE file
existed. That was inaccurate. A `LICENSE` file **has existed since the initial
commit** and contains the standard MIT license text — but the copyright holder
line reads `Copyright (c) 2026 __AGX__`, a **placeholder**, not a confirmed
legal name.

The owner has confirmed `authors="TheAGX"` for mod metadata, which does **not**
establish the legal copyright holder. Per the milestone rules, no copyright
holder was invented and the license text was not changed.

**Owner decisions still required before any release:**

1. Confirm the legal copyright holder name and update the `LICENSE` file's
   copyright line (currently the placeholder `__AGX__`) if needed.
2. Confirm the MIT license text is the intended license.
3. Perform the graphical-client manual verification checklist.

Until then the release must not be tagged or published.

## 6. Release packaging

- Release candidate JAR: `powerup-0.1.0-alpha.1.jar`, **1,558,675 bytes**,
  SHA-256 **`fc0ff49821786b35c94bc0ea839e51d64b2174bb891bb680b48d26b312d5272f`**
  (reproducible — identical to the M40 build, no code changes since).
- Contents verified: correct mod metadata and author, all 28 original textures,
  all models/translations/recipes, **zero test or harness classes**, no debug
  code, no development dependencies, no secrets or local paths.
- **Isolated install verification: PASS** — clean NeoForge 21.11.48 server
  (fresh installer), release JAR in `mods/`: mod discovered and initialized,
  server started cleanly with no mod-related errors.
- Release workflow remains tag-triggered; no tag was pushed and no GitHub
  Release was created.

## 7. Remaining bugs and limitations

- No known technical bugs. Known limitations are documented per milestone:
  graphical client flows unverified (see §3), assembly-station player
  interaction is chat-based by design, sandbox benchmark numbers are relative
  references.
- Real-server stress coverage for robots/sensors/networking/Blueprint/energy
  at scale remains limited to microbenchmark evidence (M39 report §9).

## 8. Unverified scenarios

Everything in `docs/manual-testing-checklist.md` that requires a graphical
client or players: all gameplay, GUI rendering, visual polish confirmation,
and multiplayer scenarios. **NOT VERIFIED.**

## 9. Release-readiness decision

**CONDITIONALLY READY** — all automated technical gates passed (unit,
integration, stress, build, JAR integrity, isolated server install, CI), but
owner actions remain: (1) confirm the legal copyright holder in the LICENSE
file, and (2) perform the graphical-client manual verification. This is not a
READY decision, and completing M41 does not authorize publishing, tagging,
or merging.

## 10. Delivery

- M41 changes: this report only (no code fixes were required — no
  release-blocking technical defects were found).
- Commit, push, and CI status: see the delivery section of this milestone's
  final report.
