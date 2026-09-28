# ADR-0023: A settlement harvests food autonomously, from capacity and living labor

Date: 2026-09-26
Status: accepted

## Context

[ADR-0022](0022-resource-ledger.md) gave every settlement a ledger it could be credited and debited
through, and refused to populate it: a legacy settlement arrived empty, and the only way to fill a
ledger was for a person to type a number at it. That is a store with no producers. It is enough to
prove persistence and arithmetic, and it is not enough to be useful, because a quantity nobody can
change on its own is a constant a command set.

So the next slice is the smallest thing that makes the ledger move by itself, and the thing a food
system actually needs first. It is deliberately one production system and nothing else: no
consumption, no starvation, no fields, no crops, no soil, no seasons, no weather, no tools, no
livestock, no households that own food, no skills, no productivity variation and no physical items.
Those are all separate arguments, and several of them need the system below to exist before they can
be written honestly.

The questions that had to be answered, because the feature is only as small as its answers:

1. What exactly is produced, and what does one unit mean?
2. What does the formula depend on, and what must it *not* depend on?
3. Who counts as productive labor, and does a worker have to be at work to work?
4. How often does a harvest happen, and what decides one?
5. How does the result reach the ledger without copying the world once per settlement?
6. What happens when the arithmetic cannot be represented?
7. Does this change any persisted state at all?
8. What is deliberately still missing, and where is that recorded?

## Decision

**1. A unit is a count of logical units, and the rule says exactly what it computes.**

One unit is whatever the formula produced on one day, and nothing more. It is not kilograms, meals,
calories, bushels, tonnes or an item stack, and there is no conversion to or from any of them
anywhere in the model. The only honest description is operational: *on this day, this settlement's
conditions and its living laborers yielded this many units.* The unit is named rather than
dimensionless so that a later system which needs a scale has an obvious place to declare one, and so
that an operator reading `/citystates resource info` is never misled into a conversion that does not
exist.

**2. Two terms and a minimum. Neither term is decorative.**

```
laborTerm    = LABORERS_PER_FOOD_UNIT * livingLaborers     (2 per unit)
capacityTerm = FOOD_UNITS_PER_CAPACITY * subsistenceCapacity (1 per unit)
produced     = min(laborTerm, capacityTerm)
```

Both bounds are real and either can bind, which is the point of writing it this way rather than as
one product:

- **Labor binds when workers are scarce.** Four laborers yield `min(8, 200) = 8`. Nobody farms what
  nobody farms, and hiring matters.
- **Capacity binds when workers are plentiful.** Four hundred laborers still yield 200. Conditions cap
  what can be grown, so the thousandth worker in a small place changes nothing. This is what makes
  subsistence capacity a *productive input* rather than only a demographic one, which is the first
  real interaction between the two systems and the reason this slice exists.

`LABORERS_PER_FOOD_UNIT` and `FOOD_UNITS_PER_CAPACITY` are named constants, whole numbers, and
obviously artificial — the same family as `MAX_CAPACITY` and `DEFAULT_REQUIRED_WORK`. Changing one
changes every world's history from the day it changed, which is why neither is a persisted value
nobody can inspect. `/citystates resource info` reports which of the two is binding, so an operator
can see *why* a settlement is not growing.

**3. Population is not an input. Labor is.**

Population does not appear in the formula. A settlement's size is not a food source, and making it
one would close a feedback loop between the ledger and the demographic step with nothing from the
world in it: more people would mean more food would mean more capacity to feed people. Instead the
term is counted from **people who hold the occupation**, which is persistent state somebody set
through `assignOccupation`. A settlement whose population is 137 and whose laborers are 0 produces
nothing, and that is a thing an operator can do something about.

**4. `LABORER` is the only productive occupation, and a craftsman is not a farmer.**

`OccupationKind.LABORER` is the sole productive kind. `CRAFTSMAN` is a real assigned occupation and
contributes zero, deliberately: the model has one productive role and *no rule yet for what a craft
contributes*. Treating a craftsman as a near-laborer would invent a productivity ratio nobody
measured, and treating the whole vocabulary as productive would make every assignment a food source.
The rule is recorded in a test (`aCraftsmanIsNotAProducerUnderTheV1Policy`) because it is the one
most likely to be "fixed" by accident: adding a multiplier to make craftsmen productive is a
modelling decision that belongs to whoever defines what a craft produces.

**5. A worker is productive wherever they are. `AT_WORK` is not required.**

A productive worker must exist, be alive, belong to this settlement, and hold `LABORER`. They need not
be `AT_WORK`, need not be materialized, and need no loaded chunk. The daily routine
([ADR-0021](0021-work-routine.md)) is a **location** system: it moves people between two semantic
places on its own phase boundaries, and it memoizes the phase it last decided. Making the harvest
depend on it would couple the ledger to that schedule, and at a tick where a work boundary and the
production boundary coincide — and they do, because both are day boundaries — the answer would depend
on which subsystem ran first. Occupation is productive membership; the routine is where somebody is;
only the first is a precondition for the second, and the two are never required to agree.

The cost of this choice is that a laborer at home and a laborer at work harvest identically. That is
the honest V1 statement: the model knows who belongs to the productive workforce, not what they are
doing this tick, and a per-worker productivity model is exactly the kind of thing that must not be
guessed at.

**6. One pass per logical day, and no randomness.**

`intervalTicks()` is `TICKS_PER_DAY`, the same cadence as the population step. Between boundaries
the subsystem performs **no work at all**, so a world's settlement count still contributes exactly
nothing to an ordinary Minecraft tick.

There is no `SimulationRandom` stream, no draw and no per-worker accumulator. The whole pass is a
function of the settlement records, the people records and the tick, so two worlds in the same state
harvest the same food, and a restart neither replays nor skips a harvest. The one thing this makes
a production system, as opposed to a growth or labour system, is that it is reproducible.

**7. The labor is derived in one pass, and the result is applied in one batch. Both were measured.**

Two quadratics were available to this pass and both were avoided, deliberately and with numbers
behind them ([PERFORMANCE.md](../PERFORMANCE.md)):

- **Deriving labor.** `Persons.workersOfKind` scans every person, so calling it once per settlement
  is one full population scan per settlement. The pass instead walks the people once and buckets
  living laborers by settlement. Measured at 100,000 settlements and a million people: **19.5 ms**.
- **Applying the result.** A single credit copies the whole settlement collection, so a loop of
  `creditResource` is quadratic. Measured at 1,000 settlements: 77.0 ms; at 10,000: **6.4 s**,
  allocating **10.6 GiB**. At 100,000 that extrapolates to roughly ten minutes and a terabyte *per
  simulated day*, so the naive loop is not a slow path but an unusable one.

So `Settlements.creditResources` exists: compute every delta, validate every resulting ledger, and
rebuild the two immutable snapshots **once**. Measured at 100,000 settlements: **307 ms**. That is
the whole of the added machinery — one record, one method, one rebuild — and it was earned by the
workload rather than anticipated. The single-settlement `creditResource` is untouched and still
serves commands and isolated mutations.

**8. A batch is whole-batch atomic, and the single operations stay per-operation atomic.**

Every credit in a batch is applied to a working copy of the ledgers, and neither snapshot is replaced
until all of them have succeeded. A refusal anywhere — an unknown settlement, a non-positive amount,
an overflow — therefore leaves **every** settlement exactly as it was, including the ones credited
before the bad one.

This is a decision rather than an accident, and it is chosen for *this* workload. A daily production
pass is one deterministic event, so half the world harvesting and half of it not would be a world
whose result depended on which settlement overflowed first, and therefore on the order settlements
happen to sit in — a determinism violation of exactly the kind ADR-0001 exists to prevent. Per-
settlement atomicity remains correct for `creditResource`, because a command is an individual request
and refusing it must not discard the ones before it. Both behaviours are tested.

Untouched settlements keep their record **by identity**, and the creation order is carried by the
existing ordered list rather than rebuilt from the index, so a batch can never change the order
settlements are written to disk in.

**9. Overflow is refused, never saturated, and never partial.**

A term that would not fit a `long` is an `ArithmeticException` from `Math.multiplyExact`, not a
clamp to the other term and not a wrap. Production is therefore never negative, never wrapped, and
never half-applied across a world. The quantity *added* to a ledger is bounded by the formula, and
the *result* in the ledger can only fail to be representable if the settlement was already at the
ceiling — in which case the whole pass is refused and tomorrow is no different.

**10. No schema change, and no persisted timer.**

Nothing new is persisted. `FoodProductionSubsystem` holds no state, derives its phase from the tick
exactly as the routine does, and writes only through the ledger that schema 18 already persists. The
systematic consequence is the useful one: **a reload at any point produces exactly the same future
harvest** as a world that was never reloaded, because there is no per-worker accumulator, no last-
harvest tick and no partial progress to reconcile. A world with a saved quantity of 900 food and four
laborers harvests 8 more units at the next day boundary, whether or not the process restarted in
between.

**11. Population is untouched, and the gap is named.**

FOOD can now be produced and stored, but nobody consumes it yet. Specifically, in this slice:

- population growth **does not** depend on FOOD;
- zero FOOD **does not** reduce population;
- `PopulationSubsystem` and `SubsistenceDriftSubsystem` are **not** deleted, changed or re-tuned.

*(Later note, E4.3 2026-09-27: `PopulationSubsystem` has since been retired — see
[ADR-0035](0035-demographic-authority.md). The property this bullet protected still holds and is
stronger now: a harvest is not a demographic event, and nothing a harvest does moves a Person or the
count. The test named below was replaced by one that pins the same thing without a growth rule.)*

A settlement with a million stored food and a settlement with none grow at exactly the same rate, and
a settlement fills its store until the numbers are absurd. Two tests pin this
(`storedFoodDoesNotFeedOrGrowAnybodyAndTimeMovesNoPopulation`, and the
`theHarvestRecordsNoHistoryFact` boundary) so that changing it later is a deliberate act that also
revisits this ADR rather than a drive-by fix.

Reconciliation — who eats, how much, what happens when a store runs out, and whether capacity survives
as a separate concept at all — is **Food / Subsistence V1**, the next slice, and it needs household
consumption before any of it can be written honestly.

## What is deliberately not here

Household food consumption, starvation, hunger, nutrition, fields, crops, soil, weather, seasons,
livestock, tools, technology, food quality, spoilage, warehouses, inventories, trade, prices, markets,
food distribution, physical food items, agricultural occupations beyond the minimal labor rule, and any
per-worker productivity variation. None has a rule in this model. The pass also records **no history
fact**: a daily harvest is an ordinary state change, and a fact per pass would make the history a
harvest log, which is what [ADR-0006](0006-world-history.md) says history is not for.

## Consequences

- The ledger has a producer, and a later consumption system has a store that was already being filled.
- Subsistence capacity is now a productive input as well as a demographic one. It is still not a
  measure of food, and it still does not mean "how much this settlement can feed" — it bounds a
  harvest, which is a different and smaller claim.
- The number of laborers is now a thing worth watching, and a thing an operator can change, so the
  labor count and the expected next harvest are both reported by `/citystates resource info`.
- A world's food grows without bound, visibly and indefensibly, until the next slice makes somebody
  hungry. That is a stated temporary state, not an oversight.
- `Settlements` gained a batched credit. It is a second way to move resources and therefore a thing to
  keep honest: `aBatchEqualsTheSameCreditsAppliedOneAtATime` is the test that holds it to the single
  operation's meaning.
