# 0026 — Household food-security memory

Status: accepted

## The decision

A household records the result of its most recent completed daily food allocation, and how many
consecutive logical days it has been allocated less than it asked for. That record is persistent,
household-owned, canonical state. It is written by the daily consumption pass, from the same
allocation that already decided the settlement's food debit.

**Nothing at all follows from it.** No person's life, health, fertility, occupation or liveness
depends on it, and a household at `NONE` for a hundred consecutive days is in no worse a position
than one fed yesterday.

The stored shape is two integers and an optional pair:

```
lastDay                  Optional<(demand, allocated)>   the most recent completed day
consecutiveShortageDays  long                            consecutive days allocated < demanded
```

`shortfall`, and the `FULL` / `PARTIAL` / `NONE` label, are **derived and never stored**. There is no
percentage, no floating point and no stored label anywhere in the type, because each of those is
recomputable from two integers and a stored copy is a second thing that can disagree.

## Why this is a slice and not a subsystem

The food allocation of [ADR-0025](0025-household-food-allocation.md) was computed and then dropped.
It existed for one call, and it was not clear what a second one would be. This task supplies that
caller: the consumer of the allocation is the household that received it.

That is the whole reason the record exists at this point. It is a *memory of food-security
experience*, kept so that the decision about what a shortage means can later be made against a number
rather than a guess. Writing that decision is a separate task with a separate ADR, and until it
exists this record is read by diagnostics and tests only.

The alternative — deciding the consequence now, and persisting what it needs — was rejected because
the consequence is the interesting part and the hard part, and bundling it with the bookkeeping
would have meant choosing a threshold nobody has argued about. A record that is merely remembered
can be read by a subsystem later; a record that encodes a policy is very hard to take back.

## What `consecutiveShortageDays` means, exactly

> Consecutive logical days in which this household's allocated FOOD was less than its modeled
> demand.

It does **not** mean days without any food, malnutrition duration, starvation duration, a calorie
deficit, health damage, or accumulated nutritional debt. A `PARTIAL` day and a `NONE` day both
extend it, because both are days on which the household received less than it asked for. Their
severity stays distinguishable through the persisted `demand`/`allocated` pair, which is exactly
what the streak deliberately does not try to compress.

A household with no living members is **not** starving. It wants nothing, so the day is recorded as
zero demanded, zero allocated, and the streak it was carrying is **cleared**:

```
demand > 0 and allocated < demand   ->  streak + 1
demand > 0 and allocated == demand  ->  streak = 0
demand == 0                         ->  streak = 0
```

The third line is a reset rather than an increment, and it is the rule most likely to be "fixed" by
accident later.

The increment is `Math.addExact`. A streak that would pass what a `long` can hold is refused rather
than wrapped, and the constructor would reject the negative result anyway — the arithmetic is the
first line of defence and the constructor the second.

## Contradictions are refused, not repaired

`FoodSecurity`'s own constructor rejects a negative demand, an allocation above the demand, a
negative streak, a streak with no day to end it on, and a nonzero streak ending on a day that was
fully supplied. The last of those is the one worth naming: a streak counts *consecutive* shortage
days, so "short for three days" and "given everything it asked for yesterday" cannot both be true.

Refusing at construction is what makes a hand-edited save file fail loudly at load rather than
quietly installing a hunger history nobody recorded. The codec adds only the rules that are about
the *file* rather than the value: a stored demand without a stored allocation, or the reverse, is a
corrupt document rather than a smaller truth, and half an observation is refused rather than
resolved.

## The same-boundary handoff

The allocation is computed **once**. Both things it decides are read out of that one result: the
units leaving the settlement's store, and the experience each household is about to record. Nothing
recomputes the allocation after the ledger has been debited, so the number debited and the number
remembered cannot come from two different calculations.

This is a narrow direct handoff inside the one subsystem that already owns the boundary. It is not an
event bus, a message broker, an observer framework or a transaction framework, and none of those
was built.

## Atomicity

The debit and the food-security records describe one daily event, and the pass is whole-event atomic
for every failure that can actually occur:

1. every allocation is computed, and every `DailyFoodResult` is built,
2. `settlements.applyResourceChanges` commits the debits,
3. `households.recordDailyFoodResults` validates every result and rebuilds both snapshots once.

Every food-security record is therefore built and validated **before** either collection is touched.
The resource commit cannot fail on a household that has already been written, and a refusal from the
resource batch leaves every household exactly as it was. What cannot be promised is atomicity across
a hard process death *between* steps 2 and 3: two collections are one event and there is no
transaction framework here. Adding one is not worth it for a window that costs a single day of
food-security memory on a crash, and the next day's result is re-derived from the households
regardless.

## The batch is earned, twice over

A loop of single-record household updates rebuilds the whole collection — the ordered list *and* the
membership index — once per household, which is the copy-on-write quadratic `Settlements` already
pays for in resource changes. Measured on the real daily workload, the naive path is **95.2 s and
99 GiB at 10,000 households** against **60.6 ms** for the batch: **1571×**. The 100,000 figure is
extrapolated and labelled as such, because the naive path does not fit in a test run's heap or its
patience at that size.

`Households.recordDailyFoodResults` is the second real caller of that shape, and the smallest batch
the workload needs: it validates and builds every replacement before mutating either snapshot,
rejects a household listed twice, replaces only the named households in creation order, and leaves
untouched households with their identity.

## Legacy files say nothing rather than saying zero

A household from a schema 18 file has **no truthful observation**. Yesterday's demand and
yesterday's allocation cannot be derived from the current ledger — a store of twenty food today is
not evidence about yesterday — and a streak is history that simply did not exist.

So `lastDay` is an `Optional` pair, and absence is the honest encoding. Zero is *not* used as a
stand-in, because zero is a real observation: it is what a household with no living members records,
and it is what a household receives from an empty settlement. Those are different facts, and
collapsing them would make a legacy household read as a fed one. The command says
`food security: no daily observation yet` rather than printing a comfortable default.

The streak, by contrast, is written unconditionally and defaults to zero, because zero *is* the
truthful streak for a household that has never been short.

## Membership, death, and what does not change

Food security belongs to the household, not to its members, and the model does not distribute a
household's shortage to particular people. That policy has not been decided and nothing here decides
it.

Membership changes do not rewrite the previous day. A death reduces *future* demand, because the
person is no longer alive, and leaves the household's recorded experience exactly as it was — the
member stays a member forever, so a household's member list and its food history can legitimately
disagree about who was counted and when. A new member affects the next pass only.

Occupation, semantic location, materialization and the work routine change nothing here, for the same
reason they change nothing in demand ([ADR-0024](0024-household-consumption.md)): a labourer at work
and the same labourer at home have the same food-security semantics. The one effect those things have
on the numbers is through production, which is its own subsystem.

No history fact is recorded. Ordinary daily eating is a state change, not an event worth
remembering.

## Consequence

**None.** Deliberately, and stated as loudly as the rest of this document. Nothing in the model
reads a `FoodSecurity` to change a person's life. There is no starvation, no hunger, no health
damage, no illness susceptibility, no mortality, no fertility effect, no migration pressure, no
cumulative deficit and no ration priority.

A household can sit at `NONE` for a hundred consecutive days and every one of them is alive, employed
and counted. That is unrealistic and it is intended: the accounting is complete, and the consequence
is a separate decision that will have to earn an ADR of its own. The diagnostic says so in the same
breath as the number, because a streak a hundred days long must not be read as a hundred days of
damage the model has silently chosen not to simulate.
