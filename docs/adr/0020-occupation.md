# ADR-0020: A person holds one occupation, and labor is derived from people

Date: 2026-09-26
Status: accepted

## Context

[ADR-0019](0019-semantic-person-location.md) gave a person a semantic location, which made "where
is this person" answerable from the model alone. What it could not answer was "what is this person".
A settlement's population is an abstract demographic counter
([ADR-0007](adr/0007-population.md), [ADR-0009](adr/0009-subsistence-capacity.md)): it is a number
the model advances, not a count of anybody. So nothing in the model can say that a settlement has
labor, and nothing can say that a particular person has a role, a workplace, or a trade.

The obvious first move is a profession taxonomy. That is the wrong first move: the thing to prove is
not that the model can name twelve medieval trades, but that an occupational identity can be
persistent logical state, that it can hang off a building that may not exist physically, and that a
settlement's available labor can be derived from real people instead of a stored number. Two roles
and one "none" state prove all of that. A taxonomy is a later decision with a real use case behind
it.

There is a second thing to be careful about. A stored "this settlement has 40 laborers" would be a
second source of truth about people, and it would disagree with the people the moment one of them
died, moved or took a new job. The people are the only canonical statement of who works what.

## Decision

**A `Person` holds at most one `Occupation`: a kind from a three-value vocabulary, and optionally
the logical building they hold it at.**

1. **The representation is a closed value, not a framework.** `OccupationKind` is `UNASSIGNED`,
   `LABORER`, `CRAFTSMAN`; `Occupation` is a record of a kind plus an `Optional<BuildingId>`. A
   second assigned kind exists so that "workers by kind" partitions the population instead of
   returning one set twice. There is no profession registry, no skill, no level, no wage, no
   employer beyond the optional building, and no per-kind behaviour of any kind.

2. **Ownership is the person, and nothing is duplicated.** The occupation lives on the `Person`
   record. The settlement is not stored on the occupation because the person already owns theirs and
   the workplace building owns its own. There is no separate person-role relation to maintain, and
   no join to get wrong.

3. **A workplace is a logical `BuildingId` and nothing more.** No coordinate, dimension, height,
   chunk, entity, UUID, animation or path state appears in an occupation. A workplace may be a
   building that has no blocks, that is still constructing, or whose chunk has never loaded, and the
   occupation is identical in all three cases.

4. **One domain operation changes it, and it validates only what the world can contradict.**
   `WorldSimulation.assignOccupation` requires the person to exist and, when there is a workplace,
   that the building exists, belongs to the person's own settlement, and is a kind that may be
   worked in. `clearOccupation` is the same call with `UNASSIGNED`. Assignment changes nothing else:
   not household membership, not kinship, not the semantic location, not a building's construction
   or projection. There is no command that edits an occupation as free-form state.

5. **Unlike a location, an occupation is not fenced on the projection.** An entity carries no job,
   so there is no state for an entity to contradict and no reason to refuse a person a job because
   somebody happens to be able to see them. This is a deliberate difference from
   [ADR-0019](0019-semantic-person-location.md) decision 3, recorded here so it is not read as an
   oversight.

6. **Death keeps the last occupation; it does not invent unemployment, and it does not permit a
   rewrite.** A dead person is immutable in the same way their last location is: the record is
   terminal historical state, so a new occupation, a replaced one and a cleared one are all
   refused, and the refusal does not depend on what is being written. The transition into death
   (`Persons.die`) changes nothing but liveness, so the occupation on the record is exactly the one
   the person died with, and `markDead` on an already-dead person is still a no-op. There is no
   unemployment-on-death semantics, no benefits, and no labour-force exit.

   *The unconditional part is load-bearing, and a dev-server run is what proved it.* The first
   implementation tested idempotence before liveness, as `Persons.locate` does, so
   `person occupation clear <dead person>` returned success for a corpse who had never worked —
   the operation it was asked to perform changed nothing, so the short-circuit answered before the
   terminal rule was ever reached. The same command was correctly refused for a dead person who
   *had* a job. Whether a corpse's record may be rewritten must not be a function of the value
   being written, so the liveness test now comes first. The two orderings still differ on purpose:
   `locate` accepts a no-op placement for a dead person, which is a defect in that path and not a
   precedent to copy.

7. **Labor is derived, never stored.** `workersIn(settlement)`, `workersOfKind(settlement, kind)`
   and `workersAtWorkplace(building)` are scans of the creation-ordered people, and the kind list
   partitions the whole list, so no settlement labor total or workplace head count is persisted. Dead
   people are excluded from all three while keeping their occupation on the record: a dead person is
   not available labor, and a count that included the deceased would be a count of the past. The
   `UNASSIGNED` kind answers empty, because not having a job is the absence of labor.

8. **Persistence is schema 16, and no employment is invented.** Each person carries an `occupation`
   discriminator and, only for a kind that allows one, an `occupation_workplace`. An older file has
   neither, and its only honest reading is `UNASSIGNED`: a household home, a finished building or a
   populated settlement is not evidence that anybody worked anywhere, so no workplace and no history
   is fabricated. The document boundary rejects a workplace that does not exist or that is in
   another settlement, and the value type refuses an `UNASSIGNED` with a workplace. No occupation
   history fact is recorded.

9. **The workplace-compatibility question is asked of the building type, and V0 answers it the
   same way for every role.** `BuildingType.mayServeAsWorkplace()` exists as a named property
   parallel to `mayServeAsHome()`, so the first structure that is not a workplace has one obvious
   place to say so. Today the only type is `HALL` and it answers yes, which is a documented
   limitation rather than a claim about what a hall is: a home building and a workplace building may
   be the same building in V0, and no building-use taxonomy is introduced.

10. **The operator surface is four focused operations.** `person occupation assign <id> <kind>
    [workplace-building-id]`, `person occupation clear <id>`, an `occupation` line in `person info`,
    and `labor <settlement-id>` for the derived summary. There is no general state editor.

## Consequences

- **A settlement's labor is whatever its living people currently hold.** The answer cannot drift
  from the records, because it is computed from them, and a settlement with no stored total has
  nothing to keep in step.
- **An occupation survives everything physical.** Materialization, dematerialization, chunk
  unloading, projection invalidation and a server restart all leave it exactly as it was, because
  nothing physical can read or write it.
- **The dead are visible but not counted.** Their last occupation stays on the record and in the save
  file, and the labor queries answer without them. The gap between those two facts is the honest
  one: what somebody was is history, and who is available is now. The refusal lives in the core
  rather than in the command, so an operator asking for a corpse to be employed, re-employed or
  cleared gets the same rule however the request is phrased.
- **The measurement says the scans are linear and cheap enough, and the read is flat.** Occupation
  lookup is one map lookup, the three labor queries are single O(people) passes over the
  creation-ordered list, and save/restore are unchanged in shape. The figures are in
  [PERFORMANCE.md](../PERFORMANCE.md). No settlement index, employment graph, cached count or
  per-workplace reverse index is justified by that measurement, and none was added.
- **A role is a label, not a job.** Nothing produces anything, consumes anything, pays anybody or
  moves a worker. The first feature that needs a role to *do* something is the one that earns a
  behaviour, a workplace rule that is not the same for everybody, and possibly the second kind of
  building.
