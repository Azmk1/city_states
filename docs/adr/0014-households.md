# ADR-0014: A household is a persisted relation, not a place

Date: 2026-09-25
Status: accepted

## Context

[ADR-0007](0007-population.md) and the person projection slice gave the model a persistent person
who belongs to a settlement. [ADR-0011](0011-building-projection.md) and
[ADR-0012](0012-logical-construction.md) gave it a persistent building with no blocks required.
Neither says who lives with whom, and neither needed to: a person belongs to a settlement, and a
building belongs to a settlement, and that is as far as both slices go.

The gap shows up as a question with no answer anywhere in the model — *where does this person
live?* — and the tempting answer is one the project has already ruled out twice. A person's
`WorldPosition` anchor is a settlement-level location with no height, and adding an x/z to a person
would be inventing a second, poorer copy of what a building already records. A bed, a chunk, an
entity or a set of blocks would make residence a fact about the physical world, which is exactly
what the projection slices exist to avoid: a city has to be able to have inhabitants in a chunk
nobody has ever loaded.

What is missing is smaller than a location system. It is a **group**: some people, one settlement,
and possibly one building they live in. The value is that the relation is persisted, independent of
chunks, entities and blocks, and that it is the first link of a chain that could later answer the
location question without putting a coordinate into a person:
`person → household → home building → anchor`.

## Decision

**A household is an id, a settlement, an ordered list of members and one optional home building, and
nothing else.**

1. **The record is four fields, three of which are references.**
   `Household(HouseholdId id, SettlementId settlementId, List<PersonId> members, Optional<BuildingId> home)`.
   `HouseholdId` is `max(existing) + 1`, like every other logical id, so nothing about it is derived
   from a person, a building, a clock or an order of iteration. The member list is ordered because
   join order is part of what a household is, and it is carried explicitly so it can never come from
   a hash map's iteration (the determinism rule in `AGENTS.md`, and the defect that rule exists
   for).

2. **The home is a building id, never a position.** A household does not know where its home is.
   The building knows, and it is the only thing that knows, so residence is one chain with one
   record of the coordinates at the end of it rather than a position copied into a person. Nothing
   was added to `Person` to support this — a person's record still holds no location, no household
   and no block coordinate — and a household with no home is a complete, normal household.

3. **One canonical direction, and the reverse questions are scans.**
   A household names its members and its home. Nothing stores the other direction: `householdOf` and
   `householdAtHome` walk the creation-ordered list, which is the same choice `Settlements` and
   `Persons` already make. A reverse field would be a second copy of a relationship that is free to
   disagree with the first, and nothing needs it at the scales the measurements in
   [PERFORMANCE.md](../PERFORMANCE.md) cover.

4. **Membership is a single fact with a fixed set of transitions.**
   A person belongs to at most one household; a person already in one is refused rather than moved.
   A duplicate member is refused by the record itself, not only by the collection. A member must
   exist and must belong to the household's settlement, so a household cannot reach across
   settlements. **A dead person stays a member and a dead person cannot join** — a household keeps
   the identity of somebody who has died, because that is what a record of who belonged to it means,
   and a death is not something a household acquires afterwards.

5. **V0 puts exactly one household in one building, and says so with a named property rather than a
   taxonomy.** `BuildingType.mayServeAsHome()` is the smallest thing that lets residence mean
   anything: one kind of structure exists, and whether it may be lived in is a property of the kind.
   Its `true` for `HALL` is a placeholder for a distinction nobody has earned yet, and it is a named
   property rather than an absent check so the first non-residential type has one visible place to
   say so. There is no use framework, no housing stock and no capacity.

6. **A home needs no construction, no projection, no blocks and no loaded chunk.** Assignment checks
   three things — the building exists, it is in the household's settlement, and its kind may serve as
   a home — and nothing about its state. A household may live in a building that has not been
   started, let alone finished or projected, and a residency whose blocks were never placed loads
   back unchanged. This is the whole claim of the slice, and it is why residence is a logical fact
   about a logical building rather than an observation of the world.

7. **Persistence is schema 11, and the migration invents nothing.** `households` is an always-written
   list; each record carries its settlement, its ordered members and its home, and `home` is
   **absent** for a household that has none, because a household with no home is normal rather than
   defaulted. A file with no `households` list predates them and decodes as empty: settlement
   membership is not household membership, and two people in the same settlement are not thereby
   living together, so no household, no member and no home may be deduced. The load path checks the
   references that need every list at once — unknown settlement, member or home, cross-settlement
   membership or residence, a person in two households, a building that is two households' home,
   duplicate household ids — and rejects the file rather than repairing it.

8. **No framework, and no broader model.** No marriage, parentage, births, genealogy, jobs,
   schedules, inventories, wealth, rent, ownership economics, migration, inheritance, beds,
   pathfinding, dialogue or household AI. There is also **no operation that removes a member**: the
   smallest set of transitions that proves the relation is create, join, assign a home, clear a home,
   and every one of those is additive or replaces a single field.

9. **Nothing here is a system.** Households are state. No subsystem reads them, nothing ticks them,
   `WorldView` is not involved, and there is therefore **no GameTest** for them: a household has no
   block, no entity and no chunk, so there is no seam between the core and the world for an in-game
   test to cross. The adapter's contribution is the codec and the load path, and both are covered by
   headless glue tests.

## Consequences

- **The model gains a relation without gaining a location.** `person → household → home building →
  anchor` is expressible and persisted, so the open question in
  [SIMULATION.md](../SIMULATION.md) about a person's semantic location is narrower than it was: a
  future interest rule can ask where somebody lives instead of only which settlement they belong to.
  Nothing reads it yet, and no person's record changed.
- **The reverse lookups are linear, and it is measured.** `householdOf` is 39 µs, 104 µs and 1.4 ms
  in worlds of 1,000, 10,000 and 100,000 households, because it scans; `find` by id is 16 ns in the
  largest world because it is a hash map. Both are recorded in
  [PERFORMANCE.md](../PERFORMANCE.md) rather than assumed, and 1.4 ms is not a bottleneck on any code
  path that exists.
- **Bulk creation is quadratic, and it is deliberately not fixed.** Creating households one at a time
  is O(n²) for exactly the reason founding settlements one at a time is: the collection is
  copy-on-write, in the same shape as `Settlements` and `Persons`. 1,000 households take 204 ms and
  10,000 take 8.1 s. Current operations create one household per command, so the shape is not
  reachable at those sizes; a future feature that gives a settlement its households in one pass is the
  one that would need a bulk operation, and the number to compare against is on record. Member and
  home mutation have the identical shape and the identical answer.
- **A dead member is retained with no way to remove them.** That is a deliberate deferral, not an
  oversight: removing a member would mean deciding what happens to a household, its other members and
  its home, and there is no reason to decide that yet. The household reports the death — the info
  command prints `(dead)` — so the state is visible rather than implied.
- **Validation is split three ways, by what each layer can see.** The collection owns the invariants
  about itself (distinct members, one household per person, one household per building); the domain
  operation owns the cross-world ones (person exists, building exists, same settlement, kind may
  serve as a home); and `SimulationData` re-checks the whole document where every list is assembled
  for the writer. The load path deliberately does **not** re-check whether a home's kind may serve as
  a home: a world holding such a home must keep loading even if a later build answers that question
  differently.
- **What would make this bigger is a feature, not a shortcut.** Household-level consumption, a
  founding rule that populates households, a person's location resolved through their home, or a
  second kind of structure that may not be lived in — each of those is a concrete second use case,
  and each gets its own decision here rather than being anticipated now.
