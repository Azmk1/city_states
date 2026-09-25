# Testing

Four layers, deliberately separated by cost. The cheap ones run on every change; the expensive ones
exist to catch the class of mistake the cheap ones cannot see.

| Layer | Where | Cost | Catches |
| --- | --- | --- | --- |
| Core unit tests | `:simulation:test` | milliseconds, no game | world model, validation, identity, chronology, migrations, projection |
| Glue integration tests | `:neoforge:test` | seconds, Minecraft on the classpath, no game | the real codec, real NBT, the real migration chain, the command tree, permissions, command output |
| In-game tests (GameTest) | `:neoforge:runGameTestServer` | minutes, a server in a world | world interaction — **not yet used, see below** |
| Dev-server verification | `:neoforge:runServer` + RCON | minutes, manual | the whole thing: mod loads, ticks, persists, reloads |

```bash
./gradlew :simulation:test   # fast lane; run this constantly
./gradlew :neoforge:test     # the persistence boundary
./gradlew build              # everything, plus the module boundary check
```

## Core unit tests

The reason the core is a separate module: `SimulationTime`, `WorldSimulation`, `Settlements`,
`Settlement`, `WorldPosition`, `WorldDimension`, `WorldHistory`, `SettlementFounded`,
`PopulationSubsystem`, `SimulationData` and the migration chain are all tested with no Minecraft on
the classpath, in a couple of seconds. Anything that can be tested here must be, because this is
the only layer that stays fast as the simulation grows.

The properties currently pinned:

- the clock advances exactly one tick per tick, and a restored clock neither repeats nor skips;
- subsystems run in a fixed order and only on their declared cadence;
- duplicate subsystem ids and non-positive cadences are rejected;
- **settlements are reachable but never ticked** — 500 ticks leave a settlement untouched, which is
  the guard on "state is not a system";
- settlement validation: blank, overlong and control-character names, missing arguments, ids below
  1, coordinates outside the world, malformed dimension ids;
- allocation is deterministic, and two independently built worlds are indistinguishable;
- enumeration exposes no mutable collection and earlier snapshots never change;
- duplicate ids are rejected on the load path, names are not identity;
- **history is append-only in time order** — a fact dated before the newest one is refused, facts at
  the same tick keep their recorded order, and `restore` refuses an out-of-order stored history;
- a founding fact cannot disagree with the settlement it carries about when it was founded;
- **founding through the simulation records history; creating through the set does not** — the two
  paths are deliberately distinguishable, so the join that matters cannot be forgotten silently;
- the projection round trip (create → project → migrate → restore), the v1 → v2 upgrade, and the
  v2 → v3 upgrade that keeps settlements and **adds no history it never recorded**;
- history survives the same round trip, including a fact about a settlement in another dimension;
- **population is never negative**, is part of settlement equality, and a reloaded world resumes
  from the population it saved rather than the founding baseline;
- **population moves only at day boundaries** — 23,999 ticks change nothing, tick 24,000 adds one —
  and only when a subsystem is registered: the same world with no subsystem registered does not move;
- **population evolution is deterministic over a simulated year**: two independently built worlds,
  advanced 365 days each, end with identical populations, equal settlement lists and equal persisted
  data;
- population changes record **no history facts**, so a growing world does not accumulate a fact per
  day;
- the v3 → v4 upgrade keeps settlements and history and gives every settlement the founding
  population baseline, crediting no elapsed time.

## Glue integration tests

`:neoforge:test` runs JUnit against the Minecraft classpath, configured by ModDevGradle's
`unitTest { testedMod = ... }`. No game is launched, so this is still fast, but the code under test is
the *real* thing: `SimulationDataCodec` with real `Codec`s, real `NbtOps`, real NBT tags and the
real migration chain.

What it pins:

- settlement state, population, and founding history survive an NBT round trip unchanged;
- the encoded document uses the field names the core declares in `PersistedFields`, and always
  contains `settlements` and `history` **even when they are empty** — a regression test for a defect
  that silently emptied the history field of every file this build wrote (see below);
- **a version 1 document with no `settlements` field at all still decodes and migrates**, a
  version 2 document with no `dimension` and no `history` decodes with the overworld and no facts,
  and a version 3 document with no `population` decodes with the founding baseline everywhere,
  which is the compatibility guarantee the schema version exists for;
- invalid values (a negative tick, a negative population, a fact that contradicts its settlement)
  are rejected rather than repaired into something plausible;
- **two independently built worlds, each simulated a year, encode to byte-identical documents** —
  the determinism claim asserted at the bytes rather than argued in prose.

## What the command tests cover, and what they cannot

The command surface is tested in the glue, without a server, in three groups:

- **Access control.** The real Brigadier tree is built and asked `canUse(...)` with real
  `CommandSourceStack`es carrying real `PermissionSet`s: a player and a moderator are refused, a
  gamemaster and an owner are allowed. This is the access-control boundary in full — Brigadier
  applies the predicate before parsing arguments, so a predicate bug *is* a security bug, and it is
  cheap to test here because the requirement is a pure function of the source's permissions.
- **What an operator types.** The literal command line an operator would type is parsed with
  Brigadier's own parser, and the arguments are read back. This exists because a dev server run
  found that Brigadier's `word()` argument type cannot parse `minecraft:the_nether`, and because the
  obvious future "simplification" back to `word()` would otherwise be invisible until someone
  typed the command.
- **What the commands report.** Every line of output is asserted: the status block (including the
  read-only warning), the list, and an inspection with its own history and *not* another's. These
  are static functions over a `WorldSimulation`, which is why they need neither a server nor a game.

**Not covered, and stated rather than implied:** the handlers' Brigadier plumbing (argument
extraction, `sendSuccess`/`sendFailure`, return codes) and the transition from a real
`CommandSourceStack` to the live simulation. Those are exercised on a dev server over RCON, because
a test of them would need a server anyway, and a server is the honest place to find that a blank
name is reported as a crash.

Note the deliberate split: the codec lives in the glue module only because `Codec` is a Minecraft
type. Everything it encodes — schema version, field names, migration chain, validation — lives in the
core, so the codec test is checking a translation table rather than a schema.

## In-game tests: not yet, and why

NeoForge supports GameTests, and they are the right tool for the day the simulation touches the
world. They are not used yet, deliberately.

In 26.2 the old annotation API (`@GameTest`, `@GameTestHolder`) is gone. Tests are registered as
objects in the `minecraft:test_instance` datapack registry, each describing a `TestData` that
requires a **structure template** (`data/<namespace>/structure/<name>.nbt`) to define the scene. A
code path exists — NeoForge fires `RegisterGameTestsEvent` on the mod bus, and
`TestFunctionLoader.registerLoader` can contribute a test function — but registering one still means
committing a binary structure asset whose only content would be empty air.

For what we currently need to prove — that a versioned projection and a codec agree, and that a save
file from an older schema still loads — the integration test above is strictly better: it asserts
exact values rather than the absence of a crash, it runs in seconds, and it needs no world. Adding a
GameTest now would mean adding an asset and a registry registration to test less.

**When to add one:** the first change that genuinely interacts with the world — placing a building,
spawning or steering an entity, reading a chunk. At that point, the steps are: register a
`TestEnvironmentDefinition` (or reuse `minecraft:default`), commit a structure template for the
scene, register a test function and a `TestInstance` from `RegisterGameTestsEvent`, and add a
`gameTestServer` run config to `neoforge/build.gradle`.

## Dev-server verification

The only layer that exercises the whole chain. The full recipe is in the README; the short version is
that `neoforge/run/server.properties` keeps the tick loop alive with nobody connected and enables
RCON, so `save-all flush` forces a real write and `stop` shuts down cleanly.

The fixtures are hand-written NBT, not files this mod produced, so the loader is exercised against
bytes it must interpret rather than bytes it can assume. Last performed on 2026-09-24:

1. **Migration of a real older schema.** A schema v1 file (clock only) was loaded and logged
   `Upgraded simulation data from schema v1 to v2`, with the file coming back as `data_version: 2`.
2. **Migration of the previous schema, with content.** A hand-written schema v2 file — two
   settlements, no `dimension`, no `history` — loaded as `Upgraded simulation data from schema v2 to
   v3` and `2 settlement(s), 0 historical fact(s)`. Zero facts invented, and the next save wrote a v3
   document with an explicit `dimension: minecraft:overworld` on each location that had none.
3. **History across a restart.** A hand-written schema v3 file containing two settlements (one in the
   overworld, one in `minecraft:the_nether`) and two founding facts loaded as `2 settlement(s), 2
   historical fact(s)`; after `save-all flush` the file still carried both facts, with the nether
   dimension intact, and the clock had advanced 2390 → 2400. Load → write → same history, through the
   real `SavedData`, the real codec and the real world folder.
4. **Population, on a real server.** A hand-written schema v3 file with no population field and the
   clock parked one tick before a day boundary: the server logged the v3 → v4 upgrade, crossed tick
   24,000, and the file came back as `data_version: 4` with `population: 101` on both settlements and
   no new historical facts. A restart read the 101 back rather than re-baselining it.
5. **Commands, on a real server.** A world founded entirely from `/citystates found` over RCON —
   including a namespaced dimension and a quoted multi-word name — reached the file as an ordinary
   v4 save with one founding fact per settlement, and came back intact after a full stop and start.
   This is also the layer that found the three defects the unit tests could not: an unparseable
   dimension argument, a blank name reported as a crash, and non-ASCII output mangled in the console.

This layer earned its keep on the first run. Loading a real v2 world is what revealed that an empty
`history` was being omitted from every file the mod wrote, because DFU's `optionalFieldOf(name,
default)` drops a field whose value equals the default. No unit test could have caught it — the round
trip is symmetric, so absent-on-disk and empty-in-memory compare equal. The fix (write the field with
the `Optional`-returning overload) is now pinned by `alwaysWritesTheListFieldsEvenWhenTheyAreEmpty`,
and step 2 above is the check that would catch it again by hand.

## What these layers have already caught

Worth keeping, because each one argues for a layer that looks like overhead until it pays:

1. **The empty `history` field, by the dev-server layer.** Unit and codec tests both round-tripped an
   empty history happily — absent-on-disk and empty-in-memory decode identically, so the round trip
   is symmetric and blind to it. Only reading a file the mod had written to a real world showed that
   the field was not being written at all.
2. **Non-deterministic settlement order, by the core layer — on a re-run.** The ordered snapshot was
   rebuilt from an immutable lookup map's values, and the immutable collections randomise iteration
   order per JVM, so enumeration order varied between *runs* while every property the tests asserted
   remained true within each run. The assertion that caught it had been passing by luck for several
   runs beforehand.

The shared lesson: a green test run is evidence about a run, not about the property. When a test
asserts something structural (an order, an invariant), it should assert it in a way that could not
pass by accident, and the suite is worth re-running — a cache makes it cheap, and a passing run is
the one place a flake hides.

## What is not tested yet

Stated so that the gaps are visible rather than assumed:

- nothing about world interaction, because nothing interacts with the world yet;
- no scale test. The population pass is linear per day and a simulated year runs in a fraction of a
  second, but that is a measurement of the current size, not of a large world: nothing here says
  what a world with thousands of settlements costs, and the daily pass is the first thing that would
  care;
- no test that the connection between a settlement and anything in the world is correct, because
  there is no such connection yet — `WorldPosition` is where a settlement is, not what it occupies,
  and population does not consult the world at all;
- no test that history stays chronological under *concurrent* appends, because there is one thread
  and no concurrency to test;
- nothing checks the file's growth as history accumulates, because there is not yet enough history
  for the growth to mean anything.
