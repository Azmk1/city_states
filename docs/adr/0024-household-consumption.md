# ADR-0024: Household food consumption

- Status: accepted
- Date: 2026-09-26
- Supersedes nothing. Follows [ADR-0023](0023-food-production.md), which it completes.
- Relates to [ADR-0007](0007-population.md), [ADR-0014](0014-households.md),
  [ADR-0022](0022-resource-ledger.md), [ADR-0006](0006-world-history.md).

## Context

Food Production V1 ([ADR-0023](0023-food-production.md)) gave a settlement a way to fill its
resource ledger. Nothing took any out, so a settlement accumulated food without limit and a
settlement holding a million units was in exactly the same position as one holding none. The
ledger had a writer and no reader, and the production number could not mean anything until
something consumed it.

The existing population subsystem moves a settlement's population one person per day towards its
subsistence capacity, a limit nobody eats. Capacity is a demographic input and a productive one;
it has never been a stock. This slice adds the stock's other side, and deliberately stops there.

## Decision

**1. The demand rule is one unit per living household member per logical day.**

```
householdDemand = number of the household's members who are alive
settlementDemand = sum of householdDemand over the settlement's households
```

One integer, per person, per day. There is no rate table, no age curve, no sex difference, no
pregnancy adjustment, no profession modifier and no ration policy, because each of those is a
modelling decision about people and this is a decision about arithmetic.

**2. A unit is an abstract simulation unit.** It is not a meal, a kilogram, a calorie, a ration or
a day's real-world nutrition, and nothing in the model can convert it into one. What it means is
exactly: *one living modeled household member contributes one unit of daily food demand.* The
unit is named rather than dimensionless so that a later system needing a scale has an obvious place
to declare one — and so no operator is misled into a conversion that does not exist.

**3. Households are the source of demand, and membership is the whole criterion.** A member counts
if and only if they are alive. Occupation, semantic location, materialization, age, kinship role and
workplace change nothing. This is the same reasoning that keeps production independent of the daily
routine ([ADR-0023](0023-food-production.md)): a person at home and a person at work are the same
person eating once, and coupling a daily accounting movement to a routine phase boundary would make
the harvest and the meal depend on which subsystem ran first at a shared tick.

**4. A dead member demands nothing and stays a member forever.** A death is a retained identity, not
a deletion. Nothing in this subsystem removes anybody from anything; it consults each member's
current liveness instead. The day a person dies, they stop eating, which the model gets right for
free by asking.

**5. People in no household demand nothing, and that is a stated limitation, not an oversight.** A
living person who belongs to no household generates no demand. Households are the only membership
structure the model has that is meant to describe who lives with whom, and counting unhouseholded
people through some other path would be inventing a second definition of who counts. It means a
settlement's demand is a **lower bound** on what its people need, and `/citystates resource info`
says so in those words. Household formation — who gets a household, and when — is a human-structure
decision that belongs to its own task, and closing this gap deliberately is how that task would
start.

**6. There is no household food inventory.** FOOD remains owned by the settlement's
`ResourceLedger`. Households derive a demand; the settlement's single pooled stock pays it. So the
settlement's food is shared by definition: nothing here distinguishes one household's portion from
another's, allocates a ration, or reports who went short. A private household store is a different
model with different questions, and nothing here needs it.

**7. Scarcity is ordinary world state, not an error.** For each settlement:

```
consumed  = min(demand, available)
shortfall = demand - consumed
```

The affordable amount is computed *before* anything is requested, and exactly that amount is
debited. The ledger is therefore never asked for money it does not have, never goes negative, and a
settlement with an empty store consumes nothing and the pass still succeeds.

This is why `Settlements.debitResource`'s strict overdraft refusal is **not** used directly. That
refusal is right for an operator asking to withdraw more than a ledger holds — a bad request. A
shortage is a fact about the world, and turning one into a failed simulation pass would make hunger
crash the simulation. So scarcity is resolved here, before the batch, and the strict operation is
left as the invariant it is.

**8. Production runs before consumption at the shared daily boundary, and the world enforces it.**
`FoodProductionSubsystem` claims order 0; `HouseholdConsumptionSubsystem` claims order 1; and
`WorldSimulation` **refuses to construct** a simulation whose subsystem list is not non-decreasing
in it. A day's harvest is therefore available to eat that same day, as a checked invariant rather
than as the order two names happen to be written in. A future edit to the registration list that
reordered them would fail at startup instead of silently eating yesterday's food.

The mechanism is one coarse `int` per subsystem, not a dependency graph. A dependency graph is
generalized infrastructure, and the one relationship that actually exists is a pair of subsystems on
a shared daily boundary. Adding an edge type for a second relationship is the point at which it
would be worth having.

**9. A shortfall does nothing.** It is computed, reported in the diagnostic and covered by tests —
and then dropped. There is no starvation counter, no hunger state, no health effect, no mortality
and no accumulated food debt. None of it is persisted and none of it is modelled. A settlement that
ends the day at zero food is genuinely in a different position from one that did not, and this slice
deliberately leaves what follows from that unwritten, because a consequence of hunger is a
modelling decision about people rather than a detail of an accounting system. This is the honest
state of the model: **food can be produced, stored and eaten, and running out has no consequence
yet.**

**10. Population is untouched.** Zero food does not shrink a settlement. A shortfall does not reduce
population. A surplus does not increase it. Birth does not depend on food and death does not depend
on hunger. The population subsystem still moves towards subsistence capacity and nothing else
([ADR-0007](0007-population.md)). The temporary chain is
`production → FOOD stock → household consumption → remaining FOOD`, and it stops there.

**11. Nothing new is persisted.** Demand and shortfall are derived from canonical state every
boundary, and a save/reload mid-day neither replays the day nor needs any marker to avoid it: there
is nothing to replay, because there is no accumulated state. The `ResourceLedger` already holds the
remainder, so a schema bump would have stored nothing new. The same canonical state and time after a
reload produce the same future consumption, which is a consequence of the pass being a pure function
of records and tick rather than something separately engineered.

**12. No history fact.** Ordinary daily eating is a state change, not an event worth remembering.
A fact per settlement per day would be exactly the fact-spam [ADR-0006](0006-world-history.md)
exists to forbid.

## One pass, and why it is not quadratic

The obvious shape — for each settlement, find its households, count their members — is quadratic,
and easy to write by accident, because nothing on a `Settlement` record points at its households.
The pass instead walks the world's households **once**, accumulating a demand per settlement, and
then applies the affordable debits in a single `Settlements.applyResourceChanges` commit.

Measured on this project's actual workload (small households, realistic membership) the read side
is linear: 1.18 ms at 1k settlements, 4.29 ms at 10k, 17.4 ms at 100k. No new index was earned and
none was added. The write side is where the cost is, and the batch is why the pass is affordable at
all: at 10k settlements the naive per-settlement debit takes 6.5 s and allocates 10.6 GiB, against
15.4 ms and 73 MiB for the batch — a factor of about 420. Numbers and environment in
[PERFORMANCE.md](../PERFORMANCE.md).

So the batch shape earned by production ([ADR-0023](0023-food-production.md)) earned its second real
caller, and was generalized to take any change — a settlement's resources not only increasing, but
decreasing — rather than replaced. There is still exactly one resource batch architecture.

## Consequences

- A settlement's food stock now has a sink, so a production rule that is too generous is visible
  as a falling store rather than as an ever-rising number.
- Production and consumption compose into one daily balance, and the balance is the number an
  operator reads.
- The unhouseholded are invisible to the food economy. This is the largest honest gap in the model
  and it is named in the diagnostic rather than papered over.
- Nothing here can yet tell a player their settlement is starving, and no statistic can, because
  nothing records that a settlement was short.

## Alternatives rejected

**A household inventory, with each household holding its own food.** Attractive, because it makes
distribution a real question. Rejected: it invents a private stock the current model has no use
for, it makes "settlement food" ambiguous as a number, and distribution policy is explicitly out of
scope. Pooled stock is the smaller model that answers the question this slice asks.

**Consume everything, then allow a negative balance and settle the debt later.** Rejected: a
negative quantity is not representable anywhere in the ledger, and making it representable to
express a shortage that has no consequence yet would be a schema change buying nothing.

**Charge the population subsystem for food, so a settlement that cannot feed itself stops growing.**
Rejected for this slice and reserved for the next one. It is the obvious next decision, it is a
demographic policy choice rather than an accounting one, and the shortfall it would consume does not
exist yet — there is no counter, no health and no death, so "cannot feed itself" currently has no
meaning beyond the day's balance.

**Require the person to be `AT_WORK` or at home, or to be materialized.** Rejected for the same
reason production rejected it: it would make an accounting outcome depend on a routine phase
boundary or on a physical projection, both of which are deliberately downstream of the model.
