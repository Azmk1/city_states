# 0029 — Demographic coverage view

Status: accepted; the two-statement premise it made visible was later resolved by
[ADR-0035](0035-demographic-authority.md), which made the identities authoritative and the aggregate
a projection of them — the view itself stands, as the diagnostic that shows the two agreeing.

## The decision

A settlement's current demographic representation is a **derived value** — `DemographicCoverage`,
computed on demand from the settlement's own population count, its person records and its
households' canonical member lists, persisted nowhere, cached nowhere and never written to a save
file. It exists because the model grew two independently built statements about who is present and
nothing had ever compared them: `Settlement.population`, the older aggregate count that
`PopulationSubsystem` moved at the time, and the persistent `Person` identities that households,
occupations, food demand, kinship and routines actually use. *(The subsystem was retired in E4.3;
the view is still computed from the same two numbers, which now agree by construction — see
[ADR-0035](0035-demographic-authority.md).)*

The view carries:

```
aggregatePopulation      the settlement's own population count, exactly as recorded
personRecords            every person record associated with the settlement, living and dead
livingPersonRecords      the living ones
deadPersonRecords        the dead ones — retained identities, not deletions
householdedLiving        living members of the settlement's households
unhouseholdedLiving      living identities recorded in none of them
```

and derives two things on read: `representationGap` and `householdFoodConsumers`.

**It is observability only.** Nothing follows from it: no person created or deleted, no household
formed or emptied, no population changed, no demand altered, no demographic state migrated and no
history fact recorded. A settlement whose two representations disagree keeps its disagreement; the
view reports it and nothing reads it.

## The gap is signed, one-directional, and never clamped

The definition is one direction and it is stated once:

```
representationGap = aggregatePopulation - livingPersonRecords
```

- **positive** — the aggregate claims more people than any living identity represents;
- **zero** — the two counts currently agree;
- **negative** — more living identities exist than the aggregate claims.

The value is never clamped to zero, the direction is never flipped to read as a shortfall, and
neither canonical side is modified so the two agree. A negative gap is a useful inconsistency, not
an error to hide: it is exactly what a demographic model wants to know before it decides which
representation becomes authoritative.

## Household coverage partitions the living identities

`householdedLiving` and `unhouseholdedLiving` are counted from the households' own `members()` lists
— the canonical statement of who lives with whom — and never inferred from a home, a semantic
location, kinship or a spouse link. The factory classifies each living person exactly once, so the
partition is a construction property, and the record's constructor refuses any counts that do not
add up:

```
householdedLiving + unhouseholdedLiving == livingPersonRecords
livingPersonRecords + deadPersonRecords == personRecords
```

A dead person may remain recorded in a household, because death is a terminal state and not a
deletion, but a dead record counts only in `deadPersonRecords` — never as living coverage and never
as a consumer.

## FOOD coverage: the view names what the food rule reaches

The Household Food Consumption V0 rule creates demand for one population and no other: one unit per
**living household member** ([ADR-0024](0024-household-consumption.md)). So the modelled consumers
are exactly the living householded identities, and `householdFoodConsumers()` is a name for
`householdedLiving` rather than a second stored number that could drift from it. Unhouseholded
living people and the aggregate population no identity represents create no demand yet, and this
slice deliberately invents none for them.

That is why the diagnostics print the coverage beside the food numbers. `SettlementFoodStress`'s
`affectedPeople` means *living members of currently-short households* and nothing more; it is not
coverage of the settlement's aggregate population, and the view and the command now both say so.
No food-stress arithmetic changed to compensate — the point is to make an incomplete food model
visibly incomplete rather than silently authoritative.

## An unknown settlement answers empty, deliberately unlike the sibling food views

`foodStressOf` and `foodAllocationOf` answer a zero view for an unknown id because an empty set of
households is a truthful answer: every field they carry is a count over that nothing. This view's
headline number is the settlement's own aggregate population, which a missing settlement has not
got. A zero-filled view would invent a real-looking settlement containing nobody, which is the
fabricated result this query exists to refuse. So `demographicCoverageOf` returns `Optional.empty()`,
the same convention `Settlements.resourcesOf` uses, and the command surface still refuses an unknown
id before asking.

## Determinism and persistence: none added

The derivation is one walk over the settlement's households to collect member ids and one walk over
its persons to classify them. Every accumulated figure is order-independent addition; the member set
is only queried, never enumerated into the result; no clock, chunk, entity or random stream is read.
Two equivalent worlds whose people and households were restored in shuffled or reversed order
produce equal views, asserted by record equality. A save and a reload of unchanged canonical state
produce the same view, because there is nothing to preserve: the gap and the coverage totals are
derived from already-persisted settlement, person and household state. Deriving the view five times
rewrites no settlement, person or household and records no fact — all pinned by tests.

No schema change, no version bump, no migration, no codec.

## Performance: measured, and no index earned

`MeasureDemographicCoverageCostTest` measures the shipped query against its two world-wide filters —
person filtering by settlement and liveness, and the household walk that builds the membership
classification input — and against the same derivation handed only the settlement's own records.
Records are shuffled before restore, every bucket of the view is non-empty, and the harness asserts
both shapes produce the same view. Figures and environment are in
[PERFORMANCE.md](../PERFORMANCE.md); the conclusion is the same as the settlement food-stress view:
the two filters are the cost and the derivation is flat, the only caller is an operator command
asking one settlement, so **no settlement-to-person or settlement-to-household index was added**.
A future whole-world reconciliation or demographic subsystem is the caller that would earn the
appropriate index or batch architecture, and the settlement-local figure is what it would be
compared against.

## Relationship to SettlementFoodStress documentation

The `affectedPeople` javadoc now states explicitly that it is not coverage of the settlement's
aggregate population, and the food-stress command section prints the settlement's representation
beside the shortage. Nothing about `SettlementFoodStress`'s arithmetic, membership rule or fields
changed.

## What is deliberately not here

- making `Settlement.population` derived from persons, or deleting it;
- spawning identities to fill the gap;
- anonymous or unrepresented demographic cohorts;
- automatic household formation, or assigning unhouseholded people to households;
- population growth through Birth V0, mortality reconciliation, or migration;
- food demand from the aggregate-only population or from unhouseholded people;
- famine, health, fertility effects, and demographic compression.

Every one of those needs the numbers this view provides first. The mismatch is now visible; which
representation becomes authoritative is still undecided, and this ADR does not decide it.
