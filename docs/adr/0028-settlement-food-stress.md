# 0028 — Settlement food-stress view

Status: accepted

## The decision

A settlement's current food stress is a **derived value** — `SettlementFoodStress`, computed on
demand from its households' own food-security records and their living membership, persisted
nowhere, cached nowhere, and never written to a save file. It exists so that the question the
household records cannot answer — is this settlement's shortage *isolated* or *widespread and
sustained* — has a number to be answered with.

The view carries:

```
households                 every household in the settlement
shortHouseholds            those currently in an active shortage episode
affectedPeople             living members of the short households
currentDemand              what the households asked for on their most recent completed day, summed
currentAllocated           what they received that day, summed
currentShortfall           the difference, derived
longestShortageStreak      the longest currently-active streak
knownEpisode               the summed episode depth of the short households whose depth is known
unknownEpisodeHouseholds   how many short households carry an episode of unknown depth
shortHouseholdIds          the short households ascending by id, for drill-down
```

**Nothing at all follows from it**, exactly as nothing follows from the household records it reads
([ADR-0026](0026-household-food-security.md), [ADR-0027](0027-shortage-episodes.md)). No death, no
birth, no health, no migration, no unrest, no ration priority and no history fact. A settlement
where every household is short loses no one and records nothing; the view is a measurement an
operator can read and a future decision can be made against.

## It is not a famine declaration, and it holds no score

The brief this ADR answers was explicit, and the constraint is load-bearing: **no**
`NORMAL`/`STRESSED`/`CRISIS`/`FAMINE` classification, and **no** 0–100 stress score. Both would be
policy about how much deprivation counts as a crisis, and no such policy has been decided. A label
in a type is a decision wearing a constant; a score is a threshold wearing an integer. The view
exposes the underlying numbers and nothing else, so the classification — when someone earns the ADR
that makes it — can be decided against the real distribution rather than fitted around a threshold
somebody baked in early.

A reflective test enforces this structurally: the type must not grow a `severity`, `stressScore` or
`fulfillmentRatio` method. The one ratio it offers is on the nested known-episode totals, where it
names what it covers — see below for why that placement is the whole point.

## "Currently short" is one question, not a second copy of the rule

A household counts as currently short exactly when it `is in an active shortage episode` —
`FoodSecurity.inShortageEpisode()`. The view does **not** re-derive the membership rule with its own
guard, because a second copy of a rule is a second rule: it would drift, and then "which households
are short" would have two answers.

This works because the household record's constructor already refuses every state the rule would
otherwise have to check. A nonzero streak cannot exist without a last day, cannot end on a fully
supplied day, and a zero-demand day resets the streak rather than extending it. So:

- a household with **no observation** — streak 0, not short;
- a household with **zero demand** — streak 0, not short, and not a hardship;
- a household **fully supplied yesterday** — streak 0, not short;
- a household short on its last day — the streak and the last day cannot disagree, so it is short.

A legacy household whose shortage predates the episode totals still counts as short: the streak and
the last day are known and truthful, and only the depth is missing. Excluding it would hide the
shortage because its cumulative depth was never written — a fact reported missing must not read as a
fact reported false.

## Affected people are members, not victims

`affectedPeople` is the count of **living members of currently-short households**, and the wording
matters enough that the type, the diagnostic and the tests all state it. It does **not** mean those
people personally went without food. The household allocation distributes units to *households*
([ADR-0025](0025-household-food-allocation.md)); no rule has ever distributed a shortage to the
individual members of one. A household of four receiving two units could be two members fully fed
and two with nothing, or a fifth of every member's need unmet — the model does not know, so the
view must not imply it. A test pins the exact case: four members, two units, `affectedPeople == 4`
and `currentShortfall == 2`, and neither number is the other.

Dead members are excluded. A dead person is a member of the household forever
([ADR-0026](0026-household-food-security.md)) but does not eat, and the liveness rule used is the
core's own `HouseholdConsumptionSubsystem.livingMembers` — the same copy the demand pass uses, made
public rather than duplicated, so the view and the pass cannot disagree about who counts as an
eater.

**Affected people are not whole-settlement coverage, and must not be read as it.** The only people
this view can reach are the living householded identities, because those are the only people the food
rule counts so far; the settlement's aggregate population and its living unhouseholded identities are
outside the food model entirely. The demographic-coverage view
([ADR-0029](0029-demographic-coverage.md)) exists to show that beside these numbers, and the
diagnostic prints it so an incomplete food model reads as incomplete rather than authoritative.
Nothing in this ADR's numbers changed when it was added.

## Known and unknown episodes are never merged into a guess

The honest problem in this view is aggregation in the presence of the schema 19 migration case:
some short households' episodes have totals, and some do not.

The view splits them and reports the split:

- `knownEpisode` carries the summed demand and allocation of **only** the short households whose
  depth is known — and carries the *count* of those households inside the total, so a reader cannot
  miss what the numbers cover;
- `unknownEpisodeHouseholds` counts the rest;
- the constructor refuses any state where the two do not add up to `shortHouseholds` — a household
  silently counted twice or dropped from the episode columns would make the totals mean something
  they do not.

**No whole-settlement episode ratio exists.** In a mixed settlement, a settlement-wide ratio would
present a partial sum as a whole: a settlement with one known episode of 2/8 and one unknown-depth
episode is not "25% supplied on its episode depth", because the unknown depth is not zero. That is
why the ratio lives on `EpisodeTotals` and not on `SettlementFoodStress`, and why the command says
`covers known episodes only and is not the settlement's whole depth` when it prints one. The
current-day columns have no such problem — every household's last day is known — so the settlement
fulfilment is printed from those, where it is complete.

## Determinism is carried by the derivation, not promised by the caller

The derivation is a single walk with order-independent addition, and the only order that survives
into the result — the drill-down ids — is sorted ascending by stable `HouseholdId` in the view's own
constructor. Ascending id is a **reporting order, not a priority**: the model has no ration
priority, and the order must not be read as one.

Two equivalent worlds whose households were restored in opposite orders produce equal views — record
equality, asserted in the tests — and a save-and-reload of unchanged canonical state produces an
identical view, because there is nothing to preserve: everything in the view is a function of what
the households already record. A test derives the view five times and asserts no household record,
no person, no population and no history fact moved.

## Persistence: deliberately none

No schema change, no version bump, no migration, no codec. The view is derivable from canonical
household state by construction — that is what makes it a view — and persisting a derived value
would add a second copy of a fact that could then disagree with the first. This is the first
food-related slice that adds no field since the household memory itself; the runbook's schema table
is unchanged and PERSISTENCE.md says so.

## Performance: the filter is the cost, and the caller does not earn an index

The harness measures the **shipped** query against the **same derivation handed only the
settlement's own households** — the input an index would provide — and against the world-wide filter
walk alone. The derivation itself is essentially free and flat across three orders of magnitude of
world size; the shipped query's cost is the walk over the world's household list, and it grows with
world size.

**No index was added.** The only caller today is an operator command that asks one settlement once;
a tens-of-milliseconds query behind a console command is not a bottleneck, and a
settlement-to-household index would need invalidation on every create, restore and membership change
to save a query nothing else makes. If a future consequence subsystem needs every settlement's
stress every day, *that* caller — a whole-world derivation, per day — is what would earn a batched
derivation, and the settlement-local figure is the number it would be compared against. The decision
is deferred to the caller that justifies it, which is the same discipline
[PERFORMANCE.md](../PERFORMANCE.md) applies everywhere else.

## What is deliberately not here

Famine classification, famine history facts, starvation, individual hunger, health, death,
fertility, migration, unrest, disease susceptibility, prices, emergency imports, charity, theft,
ration priority, government response, social class, relief policy, and previous crisis archives.

Every one of those is either a decision about people or a policy about settlements. The measurement
exists; the decisions have not been made.
