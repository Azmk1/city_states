# ADR-0013: One poll decides every building and commits once

Date: 2026-09-25
Status: accepted

## Context

[ADR-0011](0011-building-projection.md) gave a building a bounded physical projection and put every
decision it makes — confirm, place, skip, conflict — in the pure model, in one method per cell
budget. [ADR-0012](0012-logical-construction.md) put logical construction in front of it. Both were
about *meaning*, and neither said anything about the shape of a cycle that covers more than one
building. The shape they implied was the obvious one, and it was what the adapter did: walk the
world's buildings, and for each one that is projecting, ask for its cells, observe them, hand them
over, and write what came back.

That shape is quadratic, and the measurement found it rather than a reading:

`simulation/src/main/java/com/citystates/simulation/building/Buildings.java` — `applyWork` end of the
old contract — replaced the building by rebuilding both of its collections: the lookup snapshot and
the creation-ordered list, each immutable, each the size of the world. One building's cycle was
therefore charged for every building in the world: 0.24 ms per apply in a thousand-building world and
21.3 ms in a hundred-thousand-building one. As the adapter's once-per-second poll, over a world where
every building is projecting and every one of them writes, that is **11.5 seconds for ten thousand
buildings** against 0.5 ms for the same poll when every building is finished. It predates the
construction slice and was recorded, deliberately unfixed, in
[PERFORMANCE.md](../PERFORMANCE.md). What made it worth fixing is that it is not a rounding error
anywhere: it is the difference between a poll that scales with the work and a poll that scales with
the world.

The pressure that produced the fix is the project's own rule about not optimising from hypothetical
bottlenecks (`AGENTS.md`, and [the maturity rule](../PERFORMANCE.md#the-maturity-rule)): this was not
hypothetical. It was measured, with a throwaway harness, at the sizes that matter, before a line was
changed.

## Decision

**A cycle is decided per building and committed once per batch, and `applyWorkBatch` is the batch's
entry point.**

1. **The decision is separated from the commit.** `Buildings.decide` takes one building and its
   observations and returns the projection it should now have, what to place, and whether anything
   happened at all. It reads nothing else, so it does not matter whether it is called alone or as one
   of thousands, and it is the *same* method for both entry points. `applyWork` is the batch of one;
   `applyWorkBatch` is the batch of many. There is no second reconciliation rule to drift from the
   first.

2. **A batch commits once.** `replaceAll` is the only place a building is ever replaced, for one
   building or for ten thousand: one copy of the lookup snapshot, one walk of the creation-ordered
   list substituting by id, one copy of the list. A batch that decided nothing does not rebuild
   anything, so a finished, paused or unreachable city costs a decision per building and no
   allocation at all. A batch is a set of buildings, not a set of cells: two requests for the same
   building are rejected rather than merged, and an unknown id is rejected rather than inserted.

3. **Order is explicit, and it does not reach the outcome.** Steps come back in request order, because
   a caller matches them to its requests by position; the world's buildings are in creation order
   afterwards whatever order the requests arrived in, because the commit substitutes into the
   existing list rather than rebuilding from the batch. A caller that gathers by scanning a list, a
   map or a set therefore produces byte-identical state, which is the determinism the rest of the
   model is built on and is tested by running the same cycle forwards and backwards.

4. **The adapter gathers a poll and submits it once.** `BuildingProjector.tick` filters for buildings
   that are projecting and finished, observes their cells — reporting a cell in an unloaded chunk as
   unobservable, never loading it — and hands the whole poll to the model in one call, writing the
   cells it approves afterwards. Nothing is written between decisions, and the model's own rule makes
   that harmless: a cell one building fills is one another confirms a cycle later, so two buildings
   sharing a cell still converge.

5. **The single-building path stays.** `Buildings.applyWork`, `WorldSimulation.applyBuildingWork` and
   `BuildingProjector.projectCycle` are kept: a command, a diagnostic and a GameTest all want to
   advance exactly one building without a cadence, and `projectCycle` is now the batch's one-building
   case rather than a parallel implementation of it. It is also what makes the equivalence between
   the two paths testable at all.

6. **No framework.** No transaction object, no batched-mutation proxy, no alternate collection, no
   primitive collections, no spatial index, no worker pool. The whole change is one method that
   decides without committing, one that commits many at once, and a request record that pairs a
   building with its own observations. A second caller with the same problem would be the second use
   case this shape needs before it may generalise.

## Consequences

- **Measured, 2026-09-25, same environment and harness shape as the finding.** One poll over ten
  thousand projecting buildings: **11.5 s → 11.5 ms**, 997×, and per-building cost flat in the
  world's size (0.87 µs at a thousand buildings, 1.15 µs at ten thousand, 1.81 µs at a hundred
  thousand). Allocation per poll: 126 MB → 1.4 MB at a thousand buildings, and 12.6 GB → 14.2 MB at
  ten thousand. One building's catch-up is unchanged (1.01× at a thousand buildings, 1.03× at ten
  thousand), and at one building the batch is 1.1× faster and allocates 336 bytes more, which is the
  request and the step. The full tables are in [PERFORMANCE.md](../PERFORMANCE.md).
- **The idle poll is untouched.** It is the adapter's filter over the world's buildings and no apply
  at all: 2.4 ms per poll for a hundred thousand finished buildings, before and after.
- **A caller must filter before it batches.** Handing `applyWorkBatch` a request per building when
  none of them has anything to decide costs 20 ms at a hundred thousand buildings, because the
  request objects are built before the model can say there is no work. The adapter filters first; the
  ADR records the boundary so the next caller knows it is the caller's job.
- **What is left is the observations, not the commit.** At a hundred thousand projecting buildings
  the remaining per-building cost is 1.8 µs and 1.4 KB per poll, essentially all of it short-lived
  objects for eight cells — pending cells, observations, the request, the step. That is the next
  lever if a world ever needs it, and it is a change to the observation shape rather than to the
  model.
- **The old shape is gone, but its measurement is not.** The recorded before-figures and the "not
  fixed here" conclusion stay in [PERFORMANCE.md](../PERFORMANCE.md) as they were written, with the
  later measurement beside them, because a superseded number is evidence about how the project
  reasons and not a mistake to erase.
