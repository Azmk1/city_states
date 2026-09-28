# ADR-0009: Subsistence capacity is an abstract settlement field that bounds population at the daily step

- **Status:** accepted
- **Date:** 2026-09-25
- **Supersedes in part:** [ADR-0007](0007-population.md) — the *rule* it specifies. ADR-0007's
  decisions about cadence, ownership, determinism and per-tick cost all stand; its unconditional
  "+1 per day" is replaced by the movement towards capacity described here.
- **Superseded in part (E4.3, 2026-09-27):** the movement towards capacity is retired. Capacity is
  still bounded and drifted, but it no longer bounds *population at a daily step*: population is a
  projection of the living identities and no rule moves it — see
  [ADR-0035](0035-demographic-authority.md). Everything here about the capacity field, its bounds,
  its drift and its ownership stands.

## Context

The world's only autonomous behaviour is [ADR-0007](0007-population.md): every settlement gains one
person at every day boundary, unconditionally, forever. It proved what it was built to prove — the
core advances on its own, deterministically, on a coarse cadence, with no players involved — and the
proof is still in the test suite.

What it did not have is a *reason*. Population rises because the day advanced, not because anything
about the settlement permits it. A number with no cause cannot be wrong in an interesting way, and
cannot be made right by making the world more interesting. Every subsequent feature that reads
population — a player asking how large a settlement is, another settlement's future behaviour
depending on it, a system that needs to explain why a population moved — has nothing to consult. It
would have to invent a reason, and two features would invent different ones.

The smallest honest fix is not a demographic model. It is to give population something to move
*towards*, and to make the movement stop when it arrives. That is one non-negative integer of state
and one three-branch comparison, and it converts an arbitrary growth curve into a constraint: the
world can now be at equilibrium, which is a state that means something.

The temptation to build more at the same time is real, so it is worth being explicit about what this
is **not**. It is not a food inventory, not farms or workers or buildings, not resources or trade or
an economy, not territory or kingdoms, not NPCs, not disasters, not randomness. Capacity is an
*abstract* value for now: a number of people the settlement's current conditions can sustainably
support. It is deliberately not derived from anything, because there is nothing yet to derive it
from. Inventing a production chain here would be guessing at five systems at once, and every guess
would be harder to remove than to write.

## Decision

### The field

`Settlement` carries one more component, `subsistenceCapacity`, validated non-negative like
population. It is part of the record, so it is part of equality, it persists, and a settlement's
founding fact carries the capacity it was founded with.

```java
record Settlement(..., long population, long subsistenceCapacity)
```

### The rule

At each day boundary, population moves one person **towards** capacity and stops:

```java
population < capacity  ->  population + 1
population == capacity ->  unchanged
population > capacity  ->  population - 1
```

Both values are validated non-negative by the constructor, so the floor is unreachable: a
population above capacity is necessarily above zero, and subtracting one can never cross zero. A
settlement at `population 2, capacity 0` declines to `1`, then `0`, and stays there.

A unit step cannot overshoot. Growth from below and decline from above both reach capacity exactly
and then hold; there is no oscillation, no overshoot and no equilibrium to oscillate around. This is
asserted directly, from both sides, over a simulated year, because a rule that overshot would pass
every one-day test and fail only over time.

### The founding default

`Settlement.INITIAL_CAPACITY = 200`, against `INITIAL_POPULATION = 100`.

The default is a named constant, for the same schema-visible reason as the population baseline:
changing it later is a migration, not a code change. It is greater than the founding population on
purpose. A default equal to the founding population would produce settlements that never change,
which would look exactly like a working subsystem while demonstrating nothing about it; a default
below the founding population would make every new world start in decline. Starting 100 people with
room for 100 more makes autonomous growth observable from the moment a settlement is founded, which
is the thing ADR-0007 was for.

### Ownership of the mutation

Unchanged from ADR-0007, and deliberately so. Population enters live state only through
`PopulationSubsystem`, via the package-private `Settlements.applyDailyPopulationStep()`;
`Settlement.withPopulation(...)` remains package-private. There is no public setter and no
general-purpose mutation API. *(E4.3: the subsystem and the daily step are gone; the count now enters
live state inside the demographic commits and the load reconciliation, and `withPopulation` is still
package-private. See [ADR-0035](0035-demographic-authority.md).)*

Capacity has **no public mutator at all**. Nothing in the simulation changed it when this was written,
so a general-purpose operation would have been one nobody had earned. *(Superseded in part by
[ADR-0010](0010-deterministic-randomness.md), which later gave it the one narrow, package-private
operation it justified: `Settlements.applySubsistenceDrift(...)` through
`Settlement.withSubsistenceCapacity(...)`, called by `SubsistenceDriftSubsystem` on a coarse cadence
and still with no public setter.)* When this was written it could change in exactly two ways: a new
settlement was founded with the default, or a save file was decoded. That is the same "state is not a
system" discipline as the rest of the model — when a system arrives that legitimately needs to
change capacity, it gets a narrow operation of its own, through the simulation, and that will be a
decision rather than a default.

This is also why no `/citystates` command was added to set it. [ADR-0008](0008-admin-commands.md)
holds that commands are glue over simulation operations, and the simulation has no operation that
changes capacity. A state-edit command for convenience would be exactly the bypass that ADR was
written to prevent. `list` and `info` show the pair instead, which is what an operator actually
needs in order to tell "not growing" from "growing toward a target it has not reached".

### Persistence and migration

Schema 5 adds `subsistence_capacity` to each settlement, always written. A schema 4 file has no
such field, and the one sensible reading of its absence is the founding capacity, by the same rule
that gives a populationless settlement the founding population. The 4 → 5 step stamps the version and
carries the payload forward; the baseline is applied while decoding, as a stated modelling decision
rather than a fact recovered from the file. A migrated settlement looks exactly like one founded
today, which is the same trade ADR-0007 made and for the same reason.

### Cost

Unchanged. Per Minecraft tick: nothing — a settlement is still not a system, and the dispatcher only
checks `tick % interval`. Per day: one O(n) pass that rebuilds the two immutable snapshots, now
computing a three-branch comparison per settlement instead of an addition. At equilibrium the pass
builds new candidate snapshots and then discards them, because nothing changed; that is O(n) either
way, and O(n) on a day boundary is a cost we accepted in ADR-0007.

## Consequences

- **The world has its first causal relationship.** A population number now has a reason to change
  and a reason to stop. A settlement at capacity is a distinguishable state, not a plateau.
- **Population is bounded by something persistent.** A founding default, an explicit capacity, and a
  validation that refuses negatives mean no code path can produce an unbounded or incoherent
  population.
- **Equilibrium is reachable and testable from both sides.** This is the property that turns "it
  grows" into a model: growth, stability, decline, exact arrival, no overshoot, non-negativity,
  determinism.
- **Capacity is inert state until something can change it.** It is honest about that: a named
  constant, a validated field, a migration, and no mutator. It will become meaningful when a
  subsystem has a reason to move it, and that is a later decision.
- **ADR-0007 is superseded in part, not in whole.** Its cadence, ownership, determinism and
  per-tick-cost analysis all still hold and are still tested; only the rule changed. The schema-4
  population baseline and its migration remain exactly as they were.

## Alternatives considered

**Percentage or compound growth.** Rejected, unchanged from ADR-0007. A percentage makes "what does a
year mean" depend on a rounding rule and couples old populations to a curve that will change.

**A food or resource stockpile that capacity is derived from.** Rejected as premature. It is the
obvious next step and probably the right one eventually, but it is a second causal system, and
deriving capacity from a model before the model exists would give capacity a false precision. The
abstract value can be replaced by a computed one later, at the cost of one migration.

**A per-settlement growth rate, or "fertility".** Rejected. A rate is a second number that can
disagree with the capacity, and two numbers moving towards each other is a harder rule to state,
test and debug than one number with a direction.

**A history fact for every population change, or for reaching equilibrium.** Rejected. History is a
record of what was recorded, not a running log of state; a fact per day would grow without bound.
Reaching equilibrium is ordinary state movement, not a fact. Only founding remains a fact.

**A spatial index or another scheduler to find settlements "near" each other.** Rejected as
explicitly out of scope. Capacity is a per-settlement abstract value with no spatial term; the
spatial question belongs to whatever system eventually changes capacity, and is a decision for that
system.

**Letting capacity change freely, with a public setter.** Rejected. Nothing can earn a public
mutation API it does not have a use for, and [ADR-0004](0004-settlements.md) set the precedent:
identity and population are narrow for the same reason. The absence of a capacity mutator is the
point, not an oversight.
