# Testing

Four layers, deliberately separated by cost. The cheap ones run on every change; the expensive ones
exist to catch the class of mistake the cheap ones cannot see.

This document is about **invariants, not implementation details**. A test that pins how a class is
written will fail on a harmless refactor and pass through a behaviour change; a test that pins an
invariant catches the change that matters. Every group of tests below is therefore headed by the
property it defends, and the properties are what the suite is for. The model they describe is in
[SIMULATION.md](SIMULATION.md); the policy they serve is in [ARCHITECTURE.md](ARCHITECTURE.md).

| Layer | Where | Cost | Catches |
| --- | --- | --- | --- |
| Core unit tests | `:simulation:test` | milliseconds, no game | world model, validation, identity, chronology, migrations, projection, determinism |
| Glue integration tests | `:neoforge:test` | seconds, Minecraft on the classpath, no game | the real codec, real NBT, the real migration chain, the command tree, permissions, command output |
| In-game tests (GameTest) | `:neoforge:runGameTestServer` | minutes, a server in a world | world interaction — **not yet used, see below** |
| Dev-server verification | `:neoforge:runServer` + RCON | minutes, manual | the whole thing: mod loads, ticks, persists, reloads |

```bash
./gradlew :simulation:test   # fast lane; run this constantly
./gradlew :neoforge:test     # the persistence boundary
./gradlew build              # everything, plus the module boundary check
```

## Invariants: what this suite defends

Two lists, and the distinction between them is the point.

### Enforced now

Each of these has at least one test that fails if the property is broken.

| Invariant | Where |
| --- | --- |
| Same starting state + same seed + same ordered operations ⇒ same canonical state | `SimulationRandomTest`, `SubsistenceDriftSubsystemTest`, `SimulationDataRoundTripTest`, `PersonLifecycleTest` |
| Person identity survives save/reload and materialization generations without an entity UUID | `PersonLifecycleTest`, `SimulationDataCodecTest`, `PersonProjectionMetadataTest` |
| An abstract person does not block simulation progression | `PersonLifecycleTest` |
| Only the current projection epoch is valid; restart invalidates stored active projections | `PersonLifecycleTest`, `PersonProjectionMetadataTest` |
| Enumeration and processing order is creation order, never hash-map order | `SettlementsTest`, `SimulationDataCodecTest` |
| A settlement is state, not a system: it receives no per-tick work | `PopulationSubsystemTest`, `SubsistenceDriftSubsystemTest` (object identity between boundaries) |
| Population and capacity stay within their validated ranges | `SettlementTest`, `SubsistenceDriftSubsystemTest` |
| A daily step cannot overshoot its equilibrium, from either side | `PopulationSubsystemTest` |
| Logical identity is deterministic and independent of any external source | `SettlementsTest` |
| Migrations preserve identity, founding time and history | `SimulationDataMigrationsTest`, `SimulationDataRoundTripTest` |
| A migration never manufactures data or derives a value from the clock or contents | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| Save/reload without elapsed simulation preserves semantic state | `SimulationDataRoundTripTest`, `SimulationDataCodecTest` |
| Defaultable fields are written explicitly, even when they hold the default | `SimulationDataCodecTest` |
| Invalid data is rejected, never repaired into something plausible | `SettlementTest`, `SimulationDataCodecTest` |
| Ordinary state movement records no history facts | `PopulationSubsystemTest`, `SubsistenceDriftSubsystemTest` |
| The simulation owns its own mutation; no public setters | `SettlementTest`, `SubsistenceDriftSubsystemTest` |
| The core is free of Minecraft types | `:simulation:checkNoMinecraftReferences` |
| The world port cannot force-load a chunk or express a global scan | interface shape, documented in [adr/0002](adr/0002-module-boundaries.md) |

Note the last one honestly: it is enforced by the *shape* of `WorldView` — two methods, no
collections — and by the boundary check on its one implementation using `hasChunk`. It is not
enforced by a test, because **no simulation subsystem currently calls `WorldView` at all**. When
something does, a test asserting "this subsystem's result is identical whether or not the chunk is
loaded" becomes both possible and necessary.

### Not yet enforceable

These are the invariants the architecture is built to support, recorded so that the first feature
touching any of them is tested against the right property rather than inventing one afterwards.
**None has a test, and none should until the system exists** — a test for a system that does not
exist tests nothing and is worse than no test, because it looks like coverage.

| Invariant | Why it is not testable yet |
| --- | --- |
| Chunk unload alone cannot advance, kill, create or destroy a civilization object | Logical people already persist independently, but there is no broader physical object or observation whose behaviour can be varied yet. The core still cannot read chunk state. |
| Ordinary simulation never requests forced chunk loading | No subsystem consults the world at all. Once one does, assert its result is identical with and without the chunk loaded. |
| A stale physical projection cannot overwrite canonical state | The V0 person entity has no writeback path and old epochs are discarded. No physical observation types exist yet. |
| Automatic proximity materialization stays within a tick budget | V0 has only explicit operator commands; no automatic projection policy exists. |
| A logical transaction commits at most once | There is no cross-object transaction concept; founding is single-object. |
| Exactly one fidelity level resolves an outcome | There is one fidelity level, so this is trivially true and not yet a distinction. |
| Player modifications are never silently destroyed unless an explicit policy permits it | Nothing is ever built or removed. This becomes the central test of reconciliation. |
| Large physical world work is bounded, resumable and idempotent | V0 explicitly creates at most one person entity per command; there is no automatic projection workload yet. |

See [MATERIALIZATION.md](MATERIALIZATION.md) for the model these describe.

## Core unit tests

The reason the core is a separate module: `SimulationTime`, `WorldSimulation`, `Settlements`,
`Settlement`, `WorldPosition`, `WorldDimension`, `WorldHistory`, `SettlementFounded`,
`PopulationSubsystem`, `SimulationData` and the migration chain are all tested with no Minecraft on
the classpath, in a couple of seconds. Anything that can be tested here must be, because this is
the only layer that stays fast as the simulation grows.

The properties currently pinned:

- the clock advances exactly one tick per tick, and a restored clock neither repeats nor skips;
- people receive deterministic ids, survive persistence with their settlement association, continue existing
  while abstract, and keep the same id through dematerialize/rematerialize;
- only the latest projection epoch is valid, saved active projections are invalidated on restart,
  and the model has no entity UUID or entity-state writeback;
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
- **a world saved with a chosen seed reloads with that exact seed**, not the default — the
  foundation for restart continuity;
- **save and reload continues the random sequence rather than restarting it**: a world run straight
  through and a world saved and rebuilt partway must end in the same place, checked over a further
  thirty drift runs. A world that re-seeded itself on load, or replayed its generator, would repeat
  values it had already used and diverge here;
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

Randomness and drift ([ADR-0010](adr/0010-deterministic-randomness.md)) are pinned as a group,
because each test corresponds to a way a seeded source could plausibly go wrong:

- **the same coordinates always give the same value**, in any instance — a draw is a pure function
  of seed, stream, tick and subject id, not of call order;
- **drawing the same coordinates twice is idempotent**, because the source is stateless and has no
  cursor to advance;
- **different seeds diverge** over hundreds of draws, and **adjacent seeds are uncorrelated**, so
  the mixer's avalanche is actually doing something;
- **every coordinate matters**: different tick, different subject, different stream each change the
  result, and two streams produce all nine outcome pairs rather than being the same number twice;
- **a subject's value does not depend on the order it was visited in**, which is what makes the
  drift pass safe to iterate;
- **two sources share no state**, so two simulations in one JVM cannot perturb each other;
- **every `long` is a usable seed**, including zero, negatives, `Long.MIN_VALUE` and `MAX_VALUE`;
- a non-positive bound is rejected rather than silently returning zero;
- **drift changes capacity by at most one per run**, and capacity moves in **both** directions over
  a long run — a drift that only ever grew would be a bug, not a model;
- **capacity never leaves `[0, MAX_CAPACITY]`**, checked over hundreds of runs from each edge, not
  just from the middle;
- **two worlds with the same seed evolve identically** over 150 drift runs, in capacity and in the
  population that reacts to it; **two worlds with different seeds diverge**;
- **nothing happens between drift boundaries**, asserted by object identity rather than by value: a
  settlement is not merely unchanged, it is the same object, so it cannot have been rewritten
  every tick;
- the drift interval is a whole number of days, and is rarer than the daily population step;
- **drift alone changes no population**, because only `PopulationSubsystem` may move people;
- **drift records no history facts** — 200 drift runs leave history empty;
- an empty world drifts nothing and does not fail; a no-change draw does not replace the settlement;
- an earlier snapshot is unaffected by a later drift run;
- **capacity cannot be mutated from outside the package** — `withSubsistenceCapacity` is asserted
  non-public, and `withPopulation` is held to the same standard, so neither field can be set by a
  command.

The capacity rule ([ADR-0009](adr/0009-subsistence-capacity.md)) is pinned as a group, because
its value is that the *whole* rule is one story rather than a set of independent numbers:

- a newly founded settlement starts at 100 people with capacity 200, so growth is observable;
- below capacity, population grows by one; at capacity it is stable, and the settlement value is not
  even replaced (`assertSame`); above capacity, population declines by one;
- a unit step cannot overshoot: a simulated year from either side reaches exactly 200 and holds;
- population never becomes negative, including a settlement that declines to 0 against capacity 0;
- two identical worlds advanced a year remain identical (populations and settlement lists);
- save → reload resumes at the saved population and capacity, including a world already at
  equilibrium, which stays there rather than resuming its old growth;
- the v4 → v5 upgrade keeps saved populations exactly and gives every settlement the founding
  capacity baseline;
- the daily step preserves creation order, and a settlement at capacity is left untouched while its
  neighbours are not.

## Glue integration tests

`:neoforge:test` runs JUnit against the Minecraft classpath, configured by ModDevGradle's
`unitTest { testedMod = ... }`. No game is launched, so this is still fast, but the code under test is
the *real* thing: `SimulationDataCodec` with real `Codec`s, real `NbtOps`, real NBT tags and the
real migration chain.

What it pins:

- settlement state, population, subsistence capacity, and founding history survive an NBT round
  trip unchanged;
- the encoded document uses the field names the core declares in `PersistedFields`, and always
  contains `settlements` and `history` **even when they are empty** — a regression test for a defect
  that silently emptied the history field of every file this build wrote (see below);
- **a version 1 document with no `settlements` field at all still decodes and migrates**, a
  version 2 document with no `dimension` and no `history` decodes with the overworld and no facts,
  a version 3 document with no `population` and no `subsistence_capacity` decodes with the founding
  baselines everywhere, a version 4 document with no `subsistence_capacity` decodes with the
  founding capacity while keeping its saved populations exactly, and a version 5 document with no
  `seed` decodes with the documented legacy default — which is the compatibility guarantee the
  schema version exists for;
- re-saving a migrated document writes the defaulted capacity **and** the legacy seed
  **explicitly**, so the next build does not have to guess either again;
- the seed is always written, even when it is the default, and a negative seed round-trips because
  the whole `long` range is usable and nothing sorts or compares it;
- two worlds differing only in seed encode to different documents, so the seed is genuinely part of
  the saved state;
- invalid values (a negative tick, a negative population, a negative or over-large capacity, a fact
  that contradicts its settlement) are rejected rather than repaired into something plausible;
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
7. **Randomness and drift, on a real server.** Four server runs:
   - A hand-written schema v5 file — two settlements at `population: 180, subsistence_capacity:
     200`, no `seed` anywhere — loaded as `Upgraded simulation data from schema v5 to v6` and
     `2 settlement(s), 0 historical fact(s), 2 subsystem(s), seed=4857541737535792485`. That seed
     is `0x4369747953746565` in hex, which is exactly `SimulationData.DEFAULT_SEED`: the legacy
     policy applied, with nothing invented.
   - `/citystates status` showed the two subsystems (`population, subsistence-drift`) and the new
     `random seed:` line, and `/citystates list` showed `population 181 of 199`. The clock had been
     parked at tick 239,999, one tick before the first drift boundary at 240,000: the capacity
     moved **200 → 199** (a seeded −1 draw) and population moved 180 → 181 in reaction through the
     existing daily rule. Drift changed capacity; it did not touch population.
   - `save-all flush` wrote the legacy seed back explicitly alongside the drifted capacities, with
     `history: LIST[0]` — an ordinary fluctuation recorded no fact.
   - **Restart continuity.** A restart logged no further upgrade, resumed the saved seed, and kept
     `capacity 199`. A separate schema v6 fixture with a non-default seed (`424242`) and the clock
     parked at tick 479,999 loaded with `seed=424242` and crossed the next boundary at 480,000 to
     produce `population 199 of 198` — matching, to the digit, what the pure core produces for the
     same seed, tick and starting state, and what the single draw independently predicts (draw `0`
     → delta `−1` → 199 − 1 = 198). A restarted world therefore continues its sequence rather than
     restarting it.
   - All four runs stopped cleanly with `BUILD SUCCESSFUL` and **zero** error, exception or severe
     lines.

8. **Capacity, on a real server.** Four server runs:
   - A hand-written schema v4 file — two settlements with `population: 100` and no
     `subsistence_capacity` — loaded as `Upgraded simulation data from schema v4 to v5` and
     `2 settlement(s), 0 historical fact(s)`. `/citystates list` showed
     `population 101 of 200` and `/citystates info 1` showed `population: 101 of 200 supported`: the
     founding capacity was applied on upgrade and the day boundary moved the population by one.
     `save-all flush` wrote an explicit `subsistence_capacity: 200` on both settlements and
     `history: LIST[0]` — no facts invented for the migration.
   - A restart read the saved 101 back at v5 rather than re-baselining, and `list` still showed
     `population 101 of 200`.
   - A second schema v4 fixture with `population: 200` — already equal to the capacity it would be
     given — upgraded to `population 200 of 200` and then **stayed at 200** across a day boundary
     (the clock advanced 23,999 → 24,677 while the population did not move), and the saved file
     still read `population: LONG 200`. This is the real-server check of the at-capacity rule and of
     a world that resumes at equilibrium rather than resuming its old growth.
   - Every run stopped cleanly with `BUILD SUCCESSFUL` and **zero** error, exception or severe lines
     across all four logs.

   This layer is also the one that proves the admin output is readable over RCON: the capacity pair
   and the seed line survive the console's ASCII, which is why the format is plain ASCII.

This layer earned its keep on the first run. Loading a real v2 world is what revealed that an empty
`history` was being omitted from every file the mod wrote, because DFU's `optionalFieldOf(name,
default)` drops a field whose value equals the default. No unit test could have caught it — the round
trip is symmetric, so absent-on-disk and empty-in-memory compare equal. The fix (write the field with
the `Optional`-returning overload) is now pinned by `alwaysWritesTheListFieldsEvenWhenTheyAreEmpty`,
and step 2 above is the check that would catch it again by hand.

## Person projection, on a real server

Verified against the NeoForge 26.2 dedicated development server on 2026-09-25. The operator used
`/citystates person create Lucia 1` against an existing settlement, then exercised the lifecycle:

- With no entity, the simulation clock continued and `person info` still showed the logical person.
- `materialize` refused an unloaded position. A temporary vanilla `/forceload` was used only to make
  the test chunk loaded, then removed; the mod command itself never force-loads a chunk.
- The first materialization created a `citystates:person_projection` villager whose NeoForge data
  was exactly `citystates_person_id: 1` and `citystates_projection_epoch: 1`. Repeating the command
  returned the same entity UUID and explicitly created no duplicate.
- Dematerialization removed the loaded entity; the next status tick still showed one logical person.
  Rematerialization created a different entity UUID with the same `PersonId: 1` and a new epoch.
- Altering the entity's stored epoch to an old value made it disappear on the next entity tick; the
  logical person remained at its current epoch. There is no entity-to-person writeback path.
- Saving while materialized and restarting logged `invalidated projection(s)=1`; the old entity was
  gone and the person remained. The next materialization used a new epoch. Saving while abstract and
  restarting left the person present with no active projection and invalidated nothing.
- The final server run stopped cleanly with no error, exception, or severe log lines.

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

## Scale measurements

**These are observations, not assertions.** There is no benchmark task, no JMH harness and no CI
timing threshold, and adding one is not justified until there is a regression that a threshold
would actually catch. Each figure below came from a throwaway `main` compiled against the already
built `simulation` classes and run from a scratch directory, using only the core's public API. The
harness is not committed; it is reproduced here so the numbers can be re-derived.

Environment for the 2026-09-25 run:

| | |
| --- | --- |
| CPU | Intel Core i5-10500H @ 2.50GHz, 6 cores / 12 threads |
| RAM | 15.8 GiB; JVM max heap 4,052 MiB |
| JDK | Eclipse Adoptium OpenJDK 25.0.4.1 |
| OS | Windows 11 (build 26200), x64 |
| Build | Gradle 9.2.1 |

### The daily population pass

A world of `n` settlements, bulk-loaded with `Settlements.restore` (the shape a real server load
takes), advanced 100 simulated days, settlements growing from 100 toward their capacity of 200. Best
of three runs:

| Settlements | ms per day | µs per settlement-day |
| --- | --- | --- |
| 12,500 | 1.84 | 0.15 |
| 25,000 | 4.09 | 0.16 |
| 50,000 | 8.98 | 0.18 |
| 100,000 | 28.43 | 0.28 |

Roughly linear in settlement count up to 50,000, with a visible superlinear tail at 100,000 that
tracks allocation pressure rather than the comparison itself: the pass rebuilds two immutable
snapshots and allocates one new `Settlement` per changed settlement per day. A full simulated year
(365 days) over 50,000 growing settlements is 1.5 s, or about 4 ms per day.

**At equilibrium the same pass is roughly 3–4× cheaper** — 7.85 ms/day at 100,000 settlements
versus 28.43 ms/day growing — because at capacity nothing is replaced, so no new records are
allocated and the candidate snapshots are discarded. The pass is still O(n); it just stops paying
for the copying it does not need. That difference is a direct consequence of the
`changed |= updated != settlement` guard in `Settlements.applyDailyPopulationStep()`, and it is the
reason an at-capacity settlement is asserted to be the *same object* rather than merely an equal one.

### Per-Minecraft-tick cost

23,998 ticks from tick 0 cross no day boundary, so the population subsystem is never dispatched:

| Settlements | Total for 23,998 ticks | ms per tick |
| --- | --- | --- |
| 50,000 | 0.65 ms | 0.000027 |
| 100,000 | 1.05 ms | 0.000044 |

Settlement count contributes nothing measurable: 24,000 ticks of a 100,000-settlement world cost
about a millisecond in total. This is the scale measurement of the "state is not a system"
invariant in [ADR-0004](adr/0004-settlements.md) — at 100,000 settlements it still holds.

### Founding one settlement at a time is quadratic — a finding, not a gate

`Settlements.create` is copy-on-write, so founding `n` settlements one at a time is O(n²). Measured:

| Settlements | Total | ms each | settlements/s |
| --- | --- | --- | --- |
| 2,000 | 101 ms | 0.051 | 19,800 |
| 4,000 | 365 ms | 0.091 | 10,970 |
| 8,000 | 1,271 ms | 0.159 | 6,290 |
| 16,000 | 5,542 ms | 0.346 | 2,890 |

Doubling the count roughly quadruples the time. Extrapolating, 50,000 would take around a minute and
100,000 several minutes. **This does not affect a running server**, which loads a world in one bulk
`restore` and thereafter only adds settlements as players found them one at a time — a few thousand
over a world's life, where the whole sequence costs a few seconds in total. It is recorded because
it is the one place where settlement count could become visible, and because a future system that
founds settlements in bulk (a migration, a generator, an event-driven founding rule) would hit it.

The obvious fix, if it is ever needed, is a bulk operation on `Settlements` that builds the two
snapshots once — the same shape as the existing daily pass — rather than a per-create optimisation.
That is a decision for whoever first needs it, not a speculative change now.

### The coarse drift pass

The second subsystem's cost, measured the same way. A world of `n` settlements advanced 50 drift
boundaries (12,000,000 ticks, 500 in-game days), with and without `SubsistenceDriftSubsystem`
registered. Best of three:

| Settlements | Without drift | With drift | Extra cost |
| --- | --- | --- | --- |
| 50,000 | 1,988 ms | 3,340 ms | +68% |
| 100,000 | 6,793 ms | 9,151 ms | +35% |

**A measurement trap worth recording.** The first version of this comparison showed drift costing
2.4×, which was wrong. It started every settlement at its capacity, so the daily population pass
computed its snapshots and discarded them (`changed == false`), while a drifting world left
equilibrium and made the daily pass do real work. The comparison was measuring "population at
equilibrium" against "population not at equilibrium", not drift. Starting both cases below capacity
— so both do the same daily work — gives the figures above, which are consistent with one extra
O(n) pass every 240,000 ticks. The lesson is the one this document already records about green runs:
a benchmark that is not controlled measures the wrong thing, and it will report a confident number
either way.

The honest summary: drift roughly a third more CPU at 50k–100k settlements, paid once every ten
in-game days, on top of a daily pass that already runs. It is linear in settlement count like every
other coarse pass here, and it is not a per-tick cost at all.

## What is not tested yet

Stated so that the gaps are visible rather than assumed. The invariant table above separates "not
tested" from "not testable yet"; this section is the former.

- nothing about world interaction, because nothing interacts with the world yet;
- no recurring scale measurement. The figures above are dated observations from a throwaway harness;
  there is no benchmark task and no timing threshold, so a regression in the daily or drift pass
  would not be caught automatically. That is an accepted gap until a change makes it matter, and
  the candidates are recorded in [research/large-scale-simulation.md](research/large-scale-simulation.md);
- no test that the connection between a settlement and anything in the world is correct, because
  there is no such connection yet — `WorldPosition` is where a settlement is, not what it occupies,
  and population does not consult the world at all;
- no test that history stays chronological under *concurrent* appends, because there is one thread
  and no concurrency to test;
- nothing checks the file's growth as history accumulates, because there is not yet enough history
  for the growth to mean anything;
- no test that founding stays affordable at large counts, because founding is currently O(n²) by
  design and the cost is measured and recorded in [PERFORMANCE.md](PERFORMANCE.md) rather than
  defended. A bulk-founding feature would need both.

