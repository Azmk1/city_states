# ADR-0007: Population is a settlement field, grown once a simulated day by a subsystem

- **Status:** accepted; the *rule* below superseded by [ADR-0009](0009-subsistence-capacity.md)
- **Date:** 2026-09-24

> **Superseded in part.** The population rule documented here — unconditional `+1` per day — is no
> longer what the code does. Population now moves towards each settlement's subsistence capacity and
> stops there; see [ADR-0009](0009-subsistence-capacity.md) for the current rule and the field that
> drives it. Everything else in this record still holds: the daily cadence, absolute day boundary,
> package-private ownership, snapshot immutability, per-tick cost of zero, and the decision to
> record no history facts for ordinary population changes. The code examples below describing
> `growPopulationByOnePerDay()` are historical; the method ADR-0009 renamed to
> `applyDailyPopulationStep()` is itself now retired.
>
> **Further superseded (E4.3, 2026-09-27).** The daily step no longer exists. Population is a
> compatibility projection of the persistent living identities, and no cadence moves it at all — see
> [ADR-0035](0035-demographic-authority.md). The cadence, ownership, determinism and zero-per-tick
> arguments below are kept as the record of what was decided, not as a description of the code.

## Context

Settlements and history exist and persist, but the world they describe does not *move*. A world
where a settlement's population is frozen until a player looks at it is a set of facts, not a
simulation, and the architecture built so far — a pure core, a server-authoritative tick, declared
cadences, deterministic identity — has never been exercised by anything that actually changes.

This is the smallest possible exercise of it. The requirements are narrow and deliberately so: prove
that the world advances on its own, on a coarse cadence, deterministically, without people,
resources or any model of how populations really work. Every decision below is chosen for being easy
to state, easy to test, and hard to get wrong by accident.

The alternatives on the table are the ones that look attractive in a mod: percentage growth,
per-settlement timers, a population object, a fact per change, and hooking growth to world state.
Each is a design that deserves its own thinking, and none of it is needed to prove the point.

## Decision

### The rule

**Every settlement gains one person at each in-game day boundary.** Unconditionally, all of them,
by the same amount.

```java
void growPopulationByOnePerDay() { /* population + 1 for every settlement */ }
```

Consequences that are intentional, not accidental:

- **No hidden state.** A settlement's population is a pure function of its population at the start
  and the number of day boundaries since. Nothing per-settlement needs to remember when it last
  grew, so there is no timer state to persist and no way for a settlement to be "behind".
- **No rounding, compounding, or curve.** A percentage would make "what does a year mean" depend on
  a rounding rule, and would make the first migrations' numbers (a baseline times a rate) awkward to
  reason about. A flat increment can be asserted in one line: `baseline + days`.
- **Saturates rather than overflows** at `Long.MAX_VALUE`; population can never go negative,
  because the only way to reach a settlement is a constructor that rejects negatives.

### The starting value

`Settlement.INITIAL_POPULATION = 100` is used for a newly founded settlement and for a settlement
decoded from a save with no population field. It is a named constant, not a literal, because it is
schema-visible: changing it later is a migration (every old baseline would have to be mapped), not
a code change. It is chosen to be obviously synthetic and non-degenerate, so that a "population of
100" in a save is never mistaken for a real number the player earned.

### The cadence

`PopulationSubsystem` implements the existing `Subsystem` interface and declares
`intervalTicks() = SimulationTime.TICKS_PER_DAY` (24,000).

The existing mechanism fits cleanly, so it is used rather than extended. It fits for a specific
reason: the dispatcher runs a subsystem on ticks that are **multiples of the interval**, which makes
the population step an *absolute* time (every midnight) rather than "24,000 ticks after the first
settlement was founded". Every settlement is therefore advanced by the same event, and a settlement
founded at tick 1 has simply not yet seen one — it needs no timer of its own.

### Ownership of the mutation

Population enters live state only through the subsystem. `Settlements.growPopulationByOnePerDay()`
is package-private and `Settlement.withPopulation(...)` is package-private, so no caller, command or
future subsystem can set a population; the only public constructor that accepts a population
validates a value for the decode path and the tests, and cannot write it into a live settlement set.
`Settlements.create` still assigns the founding baseline and records nothing.

### Cost

- **Per Minecraft tick: nothing.** A settlement is still not a system. The dispatcher only checks
  `tick % interval`; no settlement is visited.
- **Per in-game day: O(n), one pass.** The pass rebuilds the two immutable snapshots (the index and
  the creation-ordered list) in a single traversal, rather than doing n separate copy-on-write
  insertions. Snapshot immutability means a list handed out earlier is unaffected.
- **Measured:** the core test that simulates a full year for two worlds (17.5 million ticks) runs in
  well under a second, with no Minecraft on the classpath.

### What is deliberately absent

No people or NPC records, no births or families, no resources, no economy, no buildings, no
territory, no kingdoms, no randomness, and **no history facts for ordinary population changes**. A
fact per change would turn history into a population log and grow without bound; history continues
to mean "this was recorded", and only settlement-founding is recorded.

## Consequences

- **The world is no longer frozen between players.** A settlement's population advances whether or
  not anyone is looking, from the server tick, on the server's authority.
- **Population is part of settlement equality**, so the round trip can assert it, and the founding
  fact carries the population as of founding while the live settlement carries today's. A growing
  settlement does not rewrite its own history.
- **A day boundary is a game concept, not a demographic one.** The subsystem is named for the
  cadence it runs on, not for the model it will eventually implement, so replacing the rule with a
  real demographic one is a change inside this subsystem, not a schema change (unless the
  interpretation of the stored number changes, which it must not).
- **This is the first full pass over settlements in the project.** Until now nothing iterated the
  world at all. It is linear and daily, which is cheap, but it is the first place where settlement
  count could matter, so it is the place to measure before optimising.
- **The founding baseline is baked into old worlds** at migration. That is a stated modelling
  decision, not recovered history: a migrated settlement looks exactly like one founded today.

## Alternatives considered

**Percentage or compound growth (1% per day).** Rejected for now. It is a plausible eventual
model, but it makes small numbers subject to rounding, makes assertions longer, and couples the
meaning of an old world's stored population to a curve that will change. A flat increment is the
most auditable rule available; a real model is a deliberate, later decision.

**A per-settlement timer or tick.** Rejected. It costs a per-Minecraft-tick action for every
settlement, which is exactly the failure this project was designed to avoid, and it would need a new
scheduling mechanism besides the one that already exists.

**Population as its own object keyed by settlement id.** Rejected. It introduces a second identity
for the same fact, a second lookup, and a second thing to keep consistent with the settlement. A
count of "the people living there" is a property of the settlement.

**Storing a per-settlement "last grown at" tick.** Rejected as unnecessary. The day boundary is an
absolute tick and the age is already derivable from `foundedAt`, so the extra field would be a
second, redundant piece of state that could disagree with the clock.

**A history fact for every population change.** Rejected. See above: history is a record of what
happened, not a running log of state; the founding fact already records the starting population.

**Making growth depend on world state (chunk loaded, nearby settlements, resources).** Deferred.
That is the first interesting version of this subsystem, and it is the point at which the spatial
index question from [ADR-0006](0006-world-history.md) and [ADR-0004](0004-settlements.md) becomes a
blocker rather than a curiosity.
