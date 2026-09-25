# ADR-0012: A building is finished when the simulation says so, not when its blocks appear

Date: 2026-09-25
Status: accepted

## Context

[ADR-0011](0011-building-projection.md) made a building a logical fact with an optional physical
projection, and it drew the line between the two carefully: a projection may add, never take; a
cell is confirmed by observation; no chunk is ever asked for. What it did not decide is *when* a
building becomes a building that may be projected. The answer it left implicit was "now", because
there was no construction to speak of — `createBuilding` returned a building whose projection could
be requested in the same breath.

That is a real gap, and it shows up the moment a settlement is more than one building. A city's
buildings do not all appear at the moment they are declared; they take time, and the time is the
most interesting thing about them. Without a construction state, the only two options are "the
building is complete the instant it is declared" — which is a lie that the save file then has to
perpetuate — and "the projection reports the blocks, so the building is whatever the blocks say" —
which is precisely the design ADR-0011 rejected, because a player who mines a wall would have
edited the settlement's history.

The harder constraint is the one the architecture is built on: **no logical progression may depend
on chunks, players, entities or render distance** (`AGENTS.md`, [ADR-0001](0001-target-platform.md)).
A construction that needs its chunk loaded to advance cannot exist, because then a settlement at the
edge of a render distance would build at a different rate than one next to a player, and two servers
with the same seed and the same tick count would disagree. So construction has to be a function of
simulated time and nothing else — which raises the question of what, exactly, it is a function of.

## Decision

**Construction is a counter advanced by a coarse-cadence subsystem, and the physical projection is
gated on it being complete.**

1. **Construction is two longs and nothing else.** `Construction(work, required)` is the whole
   record. "Complete" is arithmetic — `work == required` — not a stored flag, and "not started",
   "in progress" and "complete" are derived in `Construction.Status` for reporting. There is no
   labour, no cost, no resource, no schedule and no cause to report, and a work unit is documented
   as an abstract step of an abstract process. The purpose is to reach a terminal state with no
   physical world involved at all; anything that needed the world to be interesting would have
   defeated the point.

2. **One pass per in-game hour, for every unfinished building.**
   `ConstructionSubsystem.INTERVAL_TICKS` is 1,000 ticks and `WORK_PER_PASS` is one unit, so a
   building declared now is finished in three in-game hours. The cadence is deliberately far
   coarser than any physical work in the project: construction may not be a per-tick cost, and the
   gap between a three-hour construction and a one-second projection is the feature — the model and
   the world a player walks through are allowed to disagree for hours, and neither waits for the
   other.

3. **The pass reads nothing.** It never consults `WorldView`, never looks at a block, and never
   draws a random number. `BuildingConstructionTest` proves this with a world fixture whose every
   method throws, so a dependency introduced later fails a test rather than quietly slowing
   construction down. The pass adds the same work to every unfinished building, so visiting order
   cannot affect the result; it still walks the creation-ordered list, because that is the world's
   own ordering and never a hash map's.

4. **A finished world pays nothing.** A building whose construction is complete is left alone, and
   a pass that advances nothing does not even replace the collections it would have replaced, so a
   snapshot handed out earlier is still exactly what a save would write. Measured at 0.08–0.13 µs
   per building for a finished city of 100,000 ([PERFORMANCE.md](../PERFORMANCE.md)).

5. **The projection is gated on completion, in the model and in the adapter.** `Buildings.pendingWork`
   and `Buildings.applyWork` both refuse a building that is not finished, and `BuildingProjector`
   checks again before touching a level. Three checks of one rule, because the property is the whole
   claim: the world may lag the model arbitrarily, and it may never get ahead of it. `Building`
   itself refuses a record whose projection is complete while its construction is not, so a document
   that says otherwise is unreadable rather than believed.

6. **A projection request is a standing intent, not a start signal.** Asking for a building that is
   still constructing is accepted and recorded; the projection simply has no work until the
   construction finishes, and then begins by itself. That is what lets an operator ask for a
   building the moment it is declared — which is exactly what an operator does — and it means a
   restart does not need to remember that someone was waiting.

7. **Completion is not history.** A building finishing is state, not an event worth remembering, in
   the same way a settlement's capacity drifting is not ([ADR-0006](0006-world-history.md)). A fact
   per building completion would turn the history file into a building log. There is no upgrade
   path being recorded, no BASE/ACTUAL/DESIRED reconciliation, and no comparison against an earlier
   version of the building: those need a reason that has not arrived.

8. **Schema 10, and a v9 building is finished.** Each building persists `construction_work` and
   `construction_required`, and a `9 → 10` stamping step carries everything forward. A schema 9
   document has no construction fields, and absence is read as *finished* — the only reading that
   keeps an existing world loadable, since a world whose projection progress is complete would
   otherwise be a document the core refuses. It is also the honest reading of the old model, where
   a declared building was already the finished thing. The alternative default, "not started", was
   considered and rejected: it would have made every existing world's buildings re-construct for
   three in-game hours, and would have been a claim the file could not support.

## What this explicitly is not

- **Not labour, materials or an economy.** No workers, no assignment, no cost, no inventory, no
  resource drain. A work unit has no cause and no price, and nothing in the projection or the
  construction path may spend anything ([ADR-0011](0011-building-projection.md)).
- **Not a schedule or a deadline.** A building does not know what it is waiting for, and the pass
  does not ask. Completion is a function of ticks, which is what keeps it deterministic and keeps
  it free of wall-clock, RNG and world state.
- **Not a project framework.** There is no queue of tasks, no dependency graph, no phases and no
  per-building policy. One counter and one pass is the whole thing, and a framework would be the
  same speculation [ADR-0002](0002-module-boundaries.md) warns about.
- **Not a spatial question.** Nothing here asks where the building is, and the poll still walks the
  creation-ordered list. A finished building in a far chunk costs a status check whether or not
  anybody is near it, which is why an index is not justified
  ([PERFORMANCE.md](../PERFORMANCE.md)).
- **Not a change to the conflict policy.** A building that has finished being built and then meets
  a player's block still stops, preserves the block and reports it. Construction is upstream of the
  projection and does not weaken any of it.

## Consequences

- A settlement can be finished hours before its blocks exist, and the world can be empty around it
  for the whole of that time. That is the point: the logical and physical lives are separable, and
  the gap between them is a modelling decision rather than a bug.
- "Finished" becomes observable on its own, in the startup log, in `/citystates status` and in
  `/citystates building info`, as a number of units rather than a guess from the blocks.
- A building that is finished and unprojected is a normal, persistable state, so a save taken in
  the gap between construction and projection reloads into the same gap and projects when somebody
  is actually near.
- The measured cost of the whole feature is 0.02 ms per Minecraft tick for a world with 100,000
  buildings, which is why nothing was changed to make it faster. The measurement that did find a
  real bottleneck — the projection collection's per-call index rebuild — predates this decision and
  is recorded in [PERFORMANCE.md](../PERFORMANCE.md) as a separate question.
- The three-unit requirement and the hourly cadence are both visible constants. When a second
  building type with a different requirement arrives, `construction_required` is already persisted
  per building, so no schema change is needed to give it one.
