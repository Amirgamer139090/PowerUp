# Manual testing checklist (Power Up! 0.1.0-alpha.1)

For the project owner. Automated suites cover the runtime, networking, energy
transfer, persistence, and world integration on a headless server; everything
below needs a graphical client (Minecraft 1.21.11 + NeoForge 21.11.48,
Java 21) and has **not** been verified automatically.

## Computer and terminal

- [ ] Place a computer; confirm it appears in the Creative tab and has a recipe.
- [ ] Right-click to open the terminal; confirm the OS boots and the prompt appears.
- [ ] Write a `.pys` program in the editor, save it, run it, and stop it.
- [ ] Confirm program output appears in the terminal and errors are readable.
- [ ] Close and reopen the terminal; confirm state (files, programs) persists.
- [ ] Save and restart the game/world; confirm files and programs persist.

## Energy network (in-game)

- [ ] Build coal generator → energy cable → battery → computer; confirm the
  battery charges and the computer receives power.
- [ ] Break the generator; confirm the battery discharges into the computer.
- [ ] Confirm energy indicators on devices update in-world.

## Robot assembly station (player interaction)

- [ ] Place an assembly station; insert chassis, processor, battery, and motor
  components by holding them and right-clicking.
- [ ] Confirm incompatible components are rejected with feedback.
- [ ] Start the assembly (empty hand), watch progress, and claim the finished
  robot (empty hand on a complete assembly).
- [ ] Shift+right-click with a component to remove it; confirm items return.
- [ ] Shift+right-click empty hand to cancel; confirm component/energy refunds.

## Robot field operation

- [ ] Deploy the claimed robot; confirm placement and ownership.
- [ ] Assign a program from an adjacent computer (`robot assign` in the
  computer shell or terminal).
- [ ] Start/pause/resume/stop the robot; confirm status readout.
- [ ] Run a movement program; confirm the robot physically moves and turns,
  and is blocked by solid blocks.
- [ ] Pick the robot back up; confirm it returns as an item with hardware intact.

## Blueprint editor

- [ ] Open the Blueprint editor; create a graph with entry/end nodes.
- [ ] Connect and disconnect pins; confirm invalid graphs show errors.
- [ ] Save and reopen the graph; compile it to a program and run it on a
  computer.

## Multiplayer

- [ ] With two players on a server, confirm ownership checks: one player
  cannot open another's terminal or control their robots/machines.
- [ ] Confirm both players see consistent device state.

## Known release blocker

- [ ] LICENSE file and copyright holder are still missing for the declared
  MIT license — resolve before public release (see
  [final-integration-test-report.md](final-integration-test-report.md)).
