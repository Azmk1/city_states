# ADR-0025: Household food allocation

- Status: accepted
- Date: 2026-09-26
- Supersedes nothing. Refines [ADR-0024](0024-household-consumption.md), which it completes.
- Relates to [ADR-0022](adr/0022-resource-ledger.md), [ADR-0014](adr/0014-households.md),
  [ADR-0006](0006-world-history.md).

## Context

Household Consumption V0 ([ADR-0024](0024-household-consumption.md)) made a settlement owe food and
then paid as much of that debt as its store could cover. But it only ever produced two numbers per
settlement: how much was owed, and how much was spent. A settlement of six households could reach
zero and the model could not say *whose* food ran out, whether one household went hungry while
another ate, or whether a household ate a fair share.

That leaves a shortage without household-level meaning, which makes the obvious next step
impossible to take honestly. A consequence system cannot ask "who is short" because the model does
not know. This slice answers that question and stops there — it adds no consequence, no health, no
mortality, and no history.

## Decision

**1. The policy is proportional, and only proportional.** For a settlement with households demanding
`d_i` and a store of `available`:

```
totalDemand = sum of d_i
consumable  = min(totalDemand, available)
base_i      = floor(d_i * consumable / totalDemand)
remaining   = consumable - sum of base_i
```

and then `remaining` single units go, one each, to the households with the largest
`d_i * consumable mod totalDemand`. Ties broken on ascending `HouseholdId`.

**2. Proportional is chosen because it needs no judgement.** Of the plausible policies — first come
first served, equal shares per household, proportional — only proportional is a rule that does not
have to decide *who to favour*. It is the unique allocation, up to ties, that treats a household of
six and a household of two in proportion to the mouths rather than choosing between them.

It is emphatically **not** a claim that six people need three times what two people need. Under V0
every living person needs exactly one unit and the rate is flat. Proportionality is only about *who
absorbs a shortage*, never about what anyone needs. There is no household that is prioritised, no
ration policy, no eligibility test and no social ordering, and none of those is deferred rather than
rejected — they are the reasoning of a different slice that would have to say why.

**3. The invariant is exact: `sum(allocated) == consumable`.** The units either went to households or
they stayed in the store. None was invented and none was lost, and the record checks this in its own
constructor rather than only in a test — a largest-remainder implementation one unit out would
otherwise produce a result whose food disagrees with itself, which is a far more expensive bug to
find later. It also follows that `sum(shortfall) == totalDemand - consumable`, and every share
satisfies `0 <= allocated <= demand`.

**4. The remainder tie-break is `HouseholdId`, and nothing else.** Not the first household listed,
not the last, not whichever a hash table visited. The households are sorted by id before the answer
is assembled, and the ranking that hands out the leftover units is a total order because it breaks
its ties on id too. So hash iteration order, map order, insertion order and JVM order have no path
to the output, and **two worlds holding the same households in a different order get an equal
allocation** — the whole result, not merely the totals. A 200-trial randomized test over shuffled
lists and over `HashMap` iteration asserts record equality, not just numerical agreement.

**5. Arithmetic is exact in `long`, or the allocation is refused.** No floating point, no
saturation, no `BigInteger`, no switching to a different algorithm. The product
`d_i * consumable` is exact whenever `totalDemand <= floor(sqrt(Long.MAX_VALUE))` = 3,037,000,499,
which is checked once, up front. Past that bound `allocate` **refuses**.

That is a refusal, not a fallback, and the reason is worth stating: a rule that quietly changes its
arithmetic at a threshold gives a different answer on a different JVM, and three billion living
household members is not a world. The bound is far above anything the model can hold, and the
alternative — a conditional second algorithm — is a second rule to get wrong. The totals also use
`Math.addExact`, so a demand sum that cannot be represented refuses rather than wrapping into what
would be read as "no demand at all".

**6. The ledger is unchanged; only the interpretation is richer.** The debit is still
`min(totalDemand, storedFoodAfterProduction)` — the same number, arrived at the same way, through the
same `Settlements.applyResourceChanges` batch that the harvest and the meal already share. This
slice adds **no third debit step**. What changed is that the settlement's number is now known to
break down into a per-household one.

**7. A zero-demand household is still listed.** A household whose members have all died is a
household: it is owed nothing, given nothing, and appears in the result with zeroes. "Owed nothing,
received nothing" is an observable outcome; an absent row is not. It costs one entry and it cannot
win a leftover unit, because a zero demand has a zero remainder.

**8. The result is a value, not state.** `HouseholdFoodAllocation` is an immutable record derived
entirely from canonical records, holding no total that can be derived from its own contents:
`totalAllocated` *is* `consumable` and is computed, not stored, and the same for `totalShortfall`.
Nothing here is persisted — no rations, no shortfall history, no accumulator — so there is no schema
change and a save file cannot disagree with the world.

The same reasoning gives the query its shape. `WorldSimulation.foodAllocationOf` **recomputes**
rather than remembering, because an allocation is a pure function of the households, the people and
the ledger, so there is nothing to cache and nothing that can go stale. A consequence subsystem that
needs this later gets the same pure function; if it turns out to need the allocation that *just*
happened rather than the one it would compute now, the answer is a narrow same-boundary handoff, and
that is the next slice's decision to make with a real caller in hand. No event bus, no published
message, no permanent slot.

**9. A shortfall still does nothing.** It is computed, reported, shown per household in the command
and covered by tests — and then dropped. No hunger, no health effect, no mortality, no accumulated
debt, no effect on population, birth or death, and no history fact. The diagnostic says so in the
same breath as the percentage, because an operator looking at a number and finding nothing recorded
for it deserves to be told why. See
[ADR-0024](0024-household-consumption.md), which makes the same decision about the settlement-level
shortfall this one makes about the household-level one.

**10. People in no household are still excluded.** A living person in no household is outside this
system exactly as before, and a settlement's demand remains a lower bound. Allocation cannot fix
that, and pretending otherwise would be worse: an allocation that divided a settlement's food among
its *people* would be a different policy, with a different argument, and would need to decide what to
do about a person who is not in a household at all.

## What the measurement said

The obvious worry with largest-remainder is `O(H log H)`. Measured at a **constant** 200,000
households worldwide while growing the households *per settlement* from 2 to 128 — the axis the sort
actually runs on, because the ranking is settlement-local and never sorts across settlements — the
per-household cost went from 194 ns to 234 ns. A factor of 1.2, not a factor of 64. Two
consequences:

- **No optimization is warranted.** No ration index, no cache, no partial selection, no counting
  sort. The brief asked for this to be measured before optimizing, and the measurement says there is
  nothing to optimize.
- **The sort is skipped entirely when there is nothing to contest.** With a store that covers the
  demand, every remainder is zero, `remaining` is zero, and the ranking never runs. The abundant case
  is not paying for an ordering it does not need.

The ranking being *settlement-local* is the load-bearing part. A world of many small settlements —
which is what the model has, since it has no household-formation policy at all — cannot be hurt by
this sort. The shape that would hurt is one settlement with a very large number of households, and
that requires a household-formation policy nobody has written.

Numbers, environment and method in [PERFORMANCE.md](../PERFORMANCE.md). The daily pass at 100,000
settlements is dominated by the immutable-rebuild batch, as it was for the harvest and the meal
before it.

## Consequences

- "Which households are short" is now a question the model can answer, which is the precondition for
  any consequence subsystem and the reason this slice exists.
- A settlement's food is shared in a stated, proportional, reproducible way, and the way is visible to
  an operator rather than implicit in a ledger total.
- The tie-break is on `HouseholdId`, so a tie is resolved by a fact about the world that is already
  persisted, and not by anything about how the world was walked or stored.

## Alternatives rejected

**A household food inventory, each household holding its own store.** Attractive: it makes
distribution a real state rather than a number, and a household could carry stock across days.
Rejected for this slice. It invents a private store the model has no use for, it makes "settlement
food" ambiguous, and a carried-over balance is a *new kind of state* — the first thing in this model
that would need a reason to be re-derived rather than derived, and therefore a schema question. The
brief asks for allocation semantics, and allocation is not ownership.

**First come, first served in household creation order.** Rejected: it is a queue, and a queue is a
statement about who has been waiting, which for a daily recomputation means it is really a statement
about who was created first. That would encode founding order as a claim about who deserves food.

**Equal shares per household regardless of size.** Rejected: it deliberately makes a household of
six absorb more of a shortage than a household of two, which is a policy claim about households rather
than about people, and a strange one to make when every person is defined to need the same unit.

**Cutting the largest households down first, so nobody exceeds a cap.** Rejected: it is equal-shares
with extra steps, and it needs a cap, which is a rationing policy.

**A Hamilton (minimum-deficit) allocation, which can reduce the worst-off household's relative
shortfall.** Mathematically defensible and genuinely fairer by some measures, and it is the strongest
alternative. Rejected because it needs its households in a global order too, has a more complex
exact-arithmetic story, and is worth choosing only when there is a reason to prefer minimising
relative hardship over minimising deviation from proportionality. That is a judgement about what the
model is optimising, which is a decision for a consequence slice, not this one.

**Floating point, or an iterative reallocation loop.** Rejected outright: floating-point economics
would put a rounding error into a quantity that is supposed to be an exact count of units, and an
iterative loop cannot terminate in a fixed number of steps, so the pass would not have a bounded cost.
