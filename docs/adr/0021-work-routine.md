# ADR-0021: A person follows a daily routine derived from the clock

Date: 2026-09-26
Status: accepted

## Context

[ADR-0020](0020-occupation.md) made a person employable and made a settlement's labor derivable
from the people who hold jobs. It deliberately stopped there: a person could be a laborer and nothing
in the model could say where that person was, so "the mill has three workers" and "the mill is
working" were the same claim.

Semantic location ([ADR-0019](0019-semantic-person-location.md)) already answers *where* a person is
from the model alone, in two states. The obvious next step would be a schedule: shifts, commute
times, travel, a path. All of that is deferred, and none of it is needed to prove the thing that
matters, which is narrower and cheaper than any of it: that a persistent, employed person can have a
*daily* logical routine while nobody is watching, that the routine is a function of the clock rather
than of per-person state, and that a person at work resolves to a workplace anchor without a chunk or
an entity.

The design questions that had to be answered, because the feature is only as small as its answers:

1. Does `AT_WORK` store a building id, or resolve through the occupation?
2. What makes a person eligible, and who is refused?
3. What is the rule, in ticks, and how often does anything run?
4. What happens to a person who is at work when their job or home is taken away?
5. What does the routine do to a person's physical projection?
6. What does the population cost at 100,000 people, and is the existing per-record commit usable?

## Decision

**1. `AT_WORK` is a location variant with no fields at all.**

`PersonLocation` gains exactly one variant, `AtWork`, a record of nothing. The workplace is the
`BuildingId` already on the person's `Occupation`, so the location is the claim "at the workplace my
occupation names" and resolution follows the record one field away: person → occupation → workplace
building → anchor. The alternative — storing the building id on the location as well — was rejected
because it creates two values free to disagree about where somebody works, and the disagreement would
look valid on both sides. This is the same rule `AtSettlement` and `AtHome` already follow: the
location holds the identity it cannot derive, and no other.

That makes `AT_WORK` the one location that is only meaningful alongside another field, so the
invariant `AT_WORK` implies "holds an occupation with a workplace" is enforced at both ends where a
person can be written: the saved document rejects a person who is at work with nothing to resolve
(decisions 3 and 4), and the occupation operation refuses to take the workplace away (decision 5).

**2. Eligibility is one definition, used by the routine and by the operator.**

A person follows the routine only if all of the following hold: alive; holding an assigned
occupation; that occupation naming a workplace; the workplace existing, in the person's own
settlement, and of a kind that may be worked in; the person belonging to a household; that household
in the person's own settlement; and the household's home existing, in that settlement, and of a kind
that may be a home. `WorkRoutineSubsystem.eligible` is the single definition, and
`WorldSimulation.placePersonAtWork` — the operator command — asks the same one, so a person the
routine would never move cannot be put at work by hand and a person it would move cannot be refused.

A person missing anything is simply not in the pass's plan. The routine creates no household, no
home, no job and no workplace, and moves no dead person.

**3. The rule is two explicit fractions of the logical day, and the phase is derived.**

`WorkRoutineSubsystem` runs the work phase from tick 8,000 to tick 16,000 of the 24,000-tick day:
one third of it at work, the rest at home. The numbers are named constants, they are fractions of
`SimulationTime.TICKS_PER_DAY`, and nothing knows what a real hour is — there is no calendar here.
Leaving the last third free means the two home phases join across the day rollover, so the rollover
is not a boundary and the day has two of them rather than three.

The phase is `tick % TICKS_PER_DAY` compared against those two constants. A person therefore carries
no schedule, no phase and no next-transition time: the answer to "is it work time" is a subtraction
from the clock, and a saved person is complete without it. This is the same shape as the derived age
([ADR-0016](0016-temporal-identity.md)): the fact is a function of time and identity, not stored
beside them.

**4. Cadence is the phase length, so passes land on the boundaries and nowhere else.**

`intervalTicks()` is 8,000, which is `TICKS_PER_DAY / 3`: passes run at ticks 8,000 and 16,000 of
each day. Between them the simulation performs no routine work of any kind, at any population. The
third pass, at the day rollover, is elided by a one-field memo of the last phase the subsystem
decided; that memo is derived from the tick rather than state, so losing it costs one scan and changes
no result, which is what makes a restart mid-day safe. Nothing about the routine is per-tick, and
there is no per-person countdown to advance.

**5. Losing the job or the home while at work is refused or redirected, never left invalid.**

- *The occupation operation refuses.* A person who is `AT_WORK` may not be given an occupation
  without a workplace, and may not have theirs cleared to `UNASSIGNED`, because `AT_WORK` resolves
  through that field and removing it would leave a location naming nothing. The refusal does **not**
  relocate the person: an occupation change must never move anybody silently. The operator is told
  what to do — place the person at their settlement or home first — and the same change is then
  allowed.
- *The routine redirects a worker who has lost their home.* A person at work whose household home is
  cleared (legal, because nobody is semantically residing at it) is moved to the settlement at the
  work-phase end rather than left at work, since the home they would return to no longer exists. The
  settlement is the one location the model can always justify.

**6. The routine is the second authority that may end a physical projection.**

When the routine relocates a person it ends their active projection generation in the same commit.
An entity must not be left standing at the anchor the person has just left, and this is the same move
logical death makes ([ADR-0018](0018-logical-death.md)): the generation is stale by fencing and the
adapter discards it through the existing lifecycle. The operator placement path is deliberately
*different* and keeps the ADR-0019 fence — `place person work` refuses while a person is materialized,
because an operator moving a visible person is a deliberate action, while the clock moving an
abstract one is not. The difference is recorded here so it does not read as an inconsistency.

**7. The cohort commit is one rebuild, and it is earned by measurement.**

`Persons.relocateForRoutine` takes the moves a pass decided and applies them with a single map and
list rebuild. Every single-person commit in this model rebuilds the whole collection, so moving N
people one at a time is quadratic; at 10,000 people that is the difference between 1.9 ms and 3,040 ms
for the same half-cohort boundary, and the measurement is in [PERFORMANCE.md](../PERFORMANCE.md). This
is the first workload that made that cost real, and it is the only new commit shape added: not a
transaction engine, not a mutable collection, and not a second way to change a person.

**8. The routine records no history fact.**

Walking to work is a state change, like a population update or a construction completion. A fact per
commute would make the history a commuting log, which is exactly what
[ADR-0006](0006-world-history.md) says history is not for.

**9. Persistence is schema 17, and no work location is invented.**

The new variant is one discriminator word, `at_work`, with no companion id, so the codec needed no
new field: the existing `location` and `location_household` pair carries it, and a household
reference on an `at_work` location is refused as corruption. A schema 16 or older person keeps the
location they had. Nothing is advanced to a workplace on the strength of an occupation and a home:
that is the state after a morning, not the state a file recorded, and the routine will put an
eligible worker at work on the next boundary anyway. The document boundary rejects an `at_work`
person with no workplace on their occupation; the existence, settlement and workplace-eligibility of
that workplace are checked by the rules that already validate it.

**10. A work anchor is a home anchor one reference shorter.**

`locationAnchor` and `materializationAnchor` gain the `AT_WORK` case and nothing else: the workplace
building's anchor, with the same construction-complete and non-conflicted projection gate a home
passes, the same allowance for a complete but never-projected building, and the same rule that an
unresolvable reference answers empty rather than falling back to the settlement. The adapter is
untouched: it already asks for an anchor, so the entity appears at the workplace when the interest
policy decides somebody should be visible there, and the routine's end-of-projection is what stops a
stale entity remaining authoritative at the old place.

## Consequences

- **A person can be somewhere the model can derive.** "The mill has three workers" now implies "three
  people are at a building", and the labour summary and the anchor agree because both are read from
  the same occupation.
- **The routine is free between boundaries and cheap at them.** 23,998 ticks of every day cost
  nothing; a boundary at 100,000 people is a few tens of milliseconds, twice a day. No index, no
  cache and no per-person timer exists to make that true.
- **Mid-phase changes wait for the boundary.** A person who is hired during the work phase stays
  where they are until the next boundary. That is the price of having no per-person timers, and it is
  a property rather than a bug: nothing moves anybody at an arbitrary moment, and the phase is the
  only clock the routine keeps.
- **Two authorities can relocate a person, and they differ on purpose.** The routine ends a
  projection; an operator command is refused while one is active. Both leave the logical location the
  authority's own business, and neither lets a stale entity keep claiming a place.
- **The measurement changed two things.** The routine pass is linear because the commit is batched,
  and `Households.householdOf` became a lookup rather than a scan of every household's member list —
  which was a pre-existing quadratic the routine was the first thing to run in a loop, and which cost
  7 seconds per 100,000-person pass before the index and 30 ms after it.
- **What it is not.** No commute, no travel time, no roads, no path, no staggered or
  profession-specific shifts, no meals, sleep, sickness absence, schools, markets, guilds or military
  duty; nothing produces, consumes or is paid; no household and no building behaviour changed. The
  routine has exactly two states and one boundary rule.

## What would earn the next thing

- A third location variant, when something other than a house or a workplace is a place a person can
  be. Until then the closed set of three is the honest answer.
- Per-kind or per-building schedules, when a second building type or a second real shift pattern
  exists. The phase is a fraction of the day precisely so it can be replaced rather than extended.
- Commute duration or travel, when a location can be *between* two places — which needs a location
  that is a path, and that is a much larger idea than this one.
