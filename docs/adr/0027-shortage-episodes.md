# 0027 — Cumulative shortage episodes

Status: accepted

## The decision

A household accumulates the demand and the allocation of its **current consecutive shortage days**,
in two integers, and the depth of a shortage becomes derivable rather than guessed at.

```
lastDay                  Optional<(demand, allocated)>   the most recent completed day
consecutiveShortageDays  long                            consecutive days allocated < demanded
shortageEpisode          Optional<(demand, allocated)>   the sums over those same days
```

`shortageEpisode` is a pair rather than two fields so that "the episode's depth is known" and "the
episode's depth" are one question with one answer, and a half-recorded episode cannot exist. Both
totals are `Math.addExact`; an episode that would pass what a `long` can hold is refused before any
record is returned, so a caller cannot commit half an update.

Derived from them and **never stored**: `episodeShortfall` (`demand - allocated`) and
`episodeFulfillmentRatio`. There is no percentage, no floating point, no severity enum, no famine
level and no stress score, because every one of those is a function of the two integers and a stored
copy is a second thing that can disagree.

**Nothing at all follows from it.** This is [ADR-0026](0026-household-food-security.md)'s "no
consequence" extended to the new state, and it is stated here just as loudly. A household that is
`100 / 600` allocated over a hundred days is still alive, employed and counted. There is no
starvation, no malnutrition, no health damage, no mortality, no fertility suppression, no migration
pressure, no unrest, no famine declaration, no recovery biology and no ration priority. What a
hundred days of nothing should *mean* is a decision about people that has not been made, and this
record exists so it can be made against a number instead of a guess.

## Why both totals, and not the shortfall

A single accumulated shortfall was the obvious smaller answer, and it was rejected because it throws
away the distinction the record exists to keep. Two households can each be ten units short over five
days and not be remotely in the same position:

| | daily demand | daily allocation | accumulated shortfall | fulfilled |
| --- | ---: | ---: | ---: | ---: |
| a household of two | 2 | 1 | 10 | 50% |
| a household of twenty | 20 | 19 | 10 | 95% |

One household ate half of everything. The other missed a twentieth. Storing both sums preserves
enough for a later system to decide whether depth or duration matters *without rewriting history* when
it decides; a stored shortfall could not answer that question, and answering it later would mean
throwing the shortfall away and recomputing it from totals nobody kept.

The cost of this choice is that the two totals grow with the household's size while the shortfall
does not, so a reader must not mistake a total for a per-day rate. The division is the caller's
arithmetic to make, and nothing in the model makes it.

## The episode ends, and is not kept

```
demand > 0 and allocated < demand   ->  streak + 1, episode accumulates today
demand > 0 and allocated == demand  ->  streak = 0, episode ends
demand == 0                         ->  streak = 0, episode ends
```

A fully supplied or zero-demand day clears both the streak and the episode, and **a completed episode
is not retained as history.** There is no archive of previous episodes, because this state describes
the household's *current unresolved* episode and not a lifetime total — and a lifetime total is a
claim about a household's whole history that nothing here is entitled to make.

The zero-demand line is inherited from ADR-0026 and is the rule most likely to be "fixed" by
accident. A household with no living members wants nothing, so it is not going without, and the
streak and the episode it was carrying are about a demand that no longer exists.

## "There is no episode" means two different things, and the streak tells them apart

This is the part of the representation that is load-bearing. Two situations are both encoded as an
empty `shortageEpisode`, and a third pair of stored values separates them:

| `consecutiveShortageDays` | `shortageEpisode` | meaning |
| ---: | --- | --- |
| 0 | empty | no shortage is happening |
| > 0 | present | a shortage is happening, and its cumulative depth is **known** |
| > 0 | empty | a shortage is happening, and its cumulative depth is **not known** |

The third row is not a hypothetical — it is what a household loaded from a schema 19 file actually
is, and it is discussed under migration below. It is the reason `inShortageEpisode()` and
`episodeSeverityKnown()` are two questions rather than one: a migrated household's shortage is real
and known, and only its depth is missing.

**The streak is the discriminator rather than a flag**, deliberately. A boolean saying "this
episode's depth is unknown" would be a second stored value that can disagree with the numbers, and
some combination of fields would end up meaning two things. Here no such combination exists: the
three rows above are exhaustive and mutually exclusive, and the constructor refuses the fourth
impossible case — an episode recorded beside a zero streak, which would be a shortage nobody is
having.

An unknown episode **stays unknown** while the streak continues. A shortage day extends the streak
and accumulates today's demand and allocation into the episode only when the episode is already
known; a household carried over from a file that never recorded it keeps the totals absent rather
than quietly growing a total of only the days seen since the load, which would read as the whole
episode. The known last day and the known streak both continue, and the totals become knowable again
at the next day that ends the episode.

## Contradictions are refused, not repaired

On top of ADR-0026's rules, the constructor now also refuses a negative episode demand, a negative
episode allocation, an episode allocation at or above its own demand, and an episode recorded beside
a zero streak.

The allocation-above-demand rule is a consequence worth spelling out: every day of an active episode
was a shortage day, so the running total is *strictly* short, and summing strict inequalities over at
least one day keeps the sum strict. An episode that met its own demand describes days the streak would
never have counted.

The codec adds only the rules that are about the *file* rather than the value: a stored episode demand
without a stored allocation, or the reverse, is a corrupt document and is refused, exactly as a half
written daily allocation already was. A hand-edited save file that claims a hundred-day episode of
nothing is refused at load rather than quietly installing a deprivation nobody recorded.

## The same allocation, still computed once

The episode changes no handoff. The daily consumption pass already produced one
`HouseholdFoodAllocation`; the settlement's FOOD debit, the household's last-day observation, the
streak and the episode totals are all read out of that one result. The episode's arithmetic lives
inside `FoodSecurity.afterDay`, which the existing batched commit already calls, so **there is still
exactly one allocation calculation** and no second pass over the households.

No index, no cache and no second batch mechanism were added. There was no reason to: at 200,000
households the whole accumulating update measures **6.5 ms** against a **449 ms** immutable batch
commit, and the episode's own additional cost is **3.2 ms**, or 0.26% of the daily pass. See
[PERFORMANCE.md](../PERFORMANCE.md). The architecture is unchanged because the measurement said it
should be, which is the only reason it is unchanged.

## Migration: a schema 19 shortage keeps its streak and admits it does not know its depth

Schema 20 adds two fields. For a household from a schema 19 file, the cumulative demand and
allocation of its current episode are **not reconstructable** from the last day and the streak.

The tempting repair is `lastDay × streak`, and it is a lie. A household's demand changes as people
are born and die, so a file holding `lastDay 4/6` with a streak of 9 would claim an episode total of
36/54 for nine days of varying membership that almost certainly was not that. Writing a zero would
be worse: it would assert that a household in a live shortage has been fed nothing at all, which is
the one thing a migration must never say.

So the step is `stampAs(20, data)`. It fabricates nothing, and the decoder leaves the episode pair
absent. The known last day and the known streak are carried forward untouched, and the household
lands in the third row of the table above: a real shortage whose depth is unknown.

**A known shortage streak is never erased because its cumulative severity was previously
unavailable.** That is the whole point of representing the unknown case rather than resetting to a
zeroed episode: a household that has been short for nine days is still short for nine days after the
upgrade, and only a fact about its depth is missing.

The cost of the honest representation is that a migrated household's *current* episode can never be
described. The recovery is at the next day that ends the episode: the episode after a full or
zero-demand day is known from its first day, because there is no earlier portion left to be missing.
So a migrated household is permanently one reset away from complete data, and nothing is ever
invented to get there sooner.

## Membership, death, and what does not change

Identical to ADR-0026, extended to the totals. The episode belongs to the **household**, and earlier
totals are left exactly as recorded. A member arriving or a member dying changes the *next* day's
demand and nothing before it: a household of four short one day, then a household of five short the
next, accumulates `4/2` then `5/3` — nine demanded, five delivered — and the first day is not
retroactively restated as a five-member day, because no allocation system ever priced it that way.

A death stays recorded in membership forever, reduces future demand through liveness, and rewrites
no prior total.

Nothing else changes: not `Person.alive`, not population, not births, not natural death, not
occupation, not semantic location, not routines, not subsistence capacity, not production, not the
allocation policy, and no history fact. Ordinary eating remains a state change, not an event worth
remembering.

## Consequence

**None.** As in ADR-0026, and deliberately. Nothing in the model reads an episode to change a
person's life. The diagnostic prints the totals and the derived shortfall, and says in the same
breath that they currently mean nothing at all. For a household whose depth was never recorded, it
prints `earlier episode severity unknown` rather than a fabricated percentage — an operator deciding
whether that matters needs to be able to see that the gap is there.

## What is deliberately not here

Starvation, health damage, malnutrition, mortality, fertility suppression, migration, unrest, a
famine declaration, recovery biology, cumulative lifetime deprivation, an archive of previous
shortage episodes, per-member allocation, age differences, pregnancy effects, household priority,
private reserves, charity, theft, markets, and food quality.

Every one of those is a decision about people. The bookkeeping is done, and the decisions have not
been made.
