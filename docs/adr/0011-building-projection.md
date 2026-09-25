# ADR-0011: A building is a logical fact; its blocks are a bounded, conservative projection

Date: 2026-09-25
Status: accepted

## Context

[MATERIALIZATION.md](../MATERIALIZATION.md) had exactly one materialised thing in it: a person,
whose projection is an entity carrying the person's logical id. That worked, and it established the
shape — a logical record that exists whether or not anything physical does, a fence that makes a
stale projection unable to write back, and a boundary where the core stays free of Minecraft types.

A building is the second thing, and the second thing is where the first one's shape stops being
sufficient. A person projection is one entity, so "is the physical thing still the one the model
means" is answered by comparing an epoch. A building projection is a hundred and seventy-seven
blocks, and the interesting failure is not a stale one — it is a *partial* one. Something can be
half built, paused, finished, or interrupted between writing a block and recording that it was
written. The questions "which of these blocks does the model believe in?", "who else wrote this
block?", and "what happens to the other hundred and seventy-six?" have no answer in the person
design.

The obvious wrong turn is to make the structure the record: store the blocks, or store a template
and the world as the rest. Then a player who mines a wall has edited the settlement's history, and
nobody can say whether the building was ever finished.

## Decision

**A building is a logical fact. Its blocks are a projection of that fact, and the projection may
only ever add, never take.**

1. **The logical building is declared, not built.** `WorldSimulation.createBuilding` allocates a
   `BuildingId`, records the owning settlement, the type, the anchor and the base height, and
   returns. No block is placed, no chunk is asked for, and the building is immediately persistent
   and immediately visible to `status`. This is the same discipline as a person existing before it
   is materialised, and it is what makes "the building exists" a statement the model can make.

2. **Identity is allocated, never derived.** `BuildingId` is `max(existing) + 1`, exactly as
   `SettlementId` and `PersonId` are ([ADR-0004](0004-settlements.md)). Nothing about a building's
   identity, existence or ownership is derived from blocks or chunks, so a building whose
   projection was never requested, was paused, or was demolished by a player is untouched by all of
   that.

3. **The blueprint is code; only progress is data.** `BuildingBlueprint` is a fixed, hand-written
   cell list in a fixed order. A save file records which cells a projection has *confirmed* — one
   bit per cell — and never the shape itself. Editing the blueprint therefore changes what a future
   projection builds and cannot silently rewrite what an existing world believes it has.

4. **A cell is confirmed by observation, never by the intent to write it.** A cycle observes a
   bounded batch of unconfirmed cells and reports what the world holds. A cell that already holds
   its desired kind is confirmed and written to nothing; a cell that holds empty space produces a
   placement for the caller to perform; a cell that could not be observed is skipped; a cell that
   holds anything else is preserved, recorded as a conflict, and pauses the whole building. The
   two-phase write-then-confirm is what makes a crash between the two resumable: the model never
   claims a block it has not seen with its own eyes.

5. **The projection is additive by construction.** A blueprint cell may only name a placeable kind.
   There is no way to express "this cell must be empty" or "this cell must be something else", so
   the projection cannot be asked to remove a block, and there is no path from a projection to
   destroying anything.

6. **Work is bounded per cycle, and a finished building costs nothing.** One cycle examines at
   most `BuildingProjection.MAX_CELLS_PER_CYCLE` cells of one building, on a twenty-tick cadence.
   Confirmed cells are skipped without being examined, so the cost of finishing a building is
   proportional to the work left rather than to the size of the structure, and a building that is
   not projecting costs one status check.

7. **A projection never asks for a chunk.** A cell in an unloaded chunk is reported as unavailable
   and skipped. This is the same rule as everywhere else in the project
   ([ADR-0001](0001-target-platform.md), [MATERIALIZATION.md](../MATERIALIZATION.md)), and here it
   is load-bearing: a settlement with a hundred unbuilt buildings must not drag in a hundred
   chunks of terrain on the strength of a debug command.

8. **Divergence is preserved and reported, never resolved.** A building whose cell holds something
   the projection did not put there stops, names the cell and what was found, and waits. It is not
   overwritten, not retried, and not abandoned. Clearing the block and asking again resumes from
   the cells already confirmed.

9. **The projection has no economic effect.** It writes blocks and records which cells it has
   confirmed. It does not charge anything, consume anything, or advance any other subsystem, in the
   same way a person projection produces no economy.

## What this explicitly is not

- **Not a three-way merge.** There is no second writer with its own intent to reconcile against. A
  building's shape is fully determined by its blueprint, so "expected", "actual" and "someone
  else's" collapse into two cases: a block we placed, and a block we did not. A general merge
  framework is a different decision with a different cost, and is deferred until a second writer
  exists.
- **Not a general building framework.** One blueprint, one type, seventeen cells, no rotation, no
  variants, no procedural architecture, no construction workers, no resources, no jobs, no housing,
  no upgrades, no roads and no city generation. Those need at least one of them to be a second use
  case before any of it is generalised ([ADR-0002](0002-module-boundaries.md)).
- **Not spatial.** The poll walks buildings in creation order. With a measured cost of a completed
  building being about 0.01 µs ([PERFORMANCE.md](../PERFORMANCE.md)), an index would be paying for
  a problem this project has not measured.
- **Not a materialisation framework.** Buildings do not instantiate the building pipeline because
  they are not persons, and a shared pipeline for "logical things with projections" would have to
  be justified by the second such thing arriving.

## Consequences

- A building can be declared, saved, reloaded and reported on with no block ever existing, and the
  two halves of that statement are independently observable.
- Half-built is a first-class state, because a server is killed mid-projection and because the
  player is usually the reason. Resuming is a command, not a side effect.
- A player who builds inside a projection's footprint is not fought. The cost is that a projection
  can be stuck, and the price of knowing which block is in the way is one line of output.
- The blueprint can grow, but only by re-deciding this ADR's cap: progress is one bit per cell in a
  `long`, so a blueprint over 64 cells needs a wider representation, and `MAX_CELLS` says so in
  code rather than overflowing quietly.
- The saved world grows by one bit per cell per building, which is nothing, and the shape is still
  not in the save file.
