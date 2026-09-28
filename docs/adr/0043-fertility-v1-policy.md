# ADR-0043: Fertility V1 is one flat hazard over an existing pair, on a thirty-day window

Date: 2026-09-28
Status: accepted (policy — the rule is implemented and registered; the mechanism it runs on is
[ADR-0038](0038-demographic-seam.md), [ADR-0039](0039-fertility-v1.md) and
[ADR-0042](0042-batched-canonical-birth.md))

## Context

A4.5 left Campaign A with the last thing it was missing: a way to commit a window of births at once.
Before it, the world could be *told* that a child exists and could not be told anything else. This
slice is the first time the simulation decides on its own that a person exists, which makes it the
first rule whose output is a change to who the world contains, and therefore the first rule that
every law about determinism, cadence, physical independence and the seam has to hold for
something that matters.

What A4.1 decided and this slice implements, without reopening: the candidate is the canonical
spouse **pair**; the pair's identity is the endpoint that carries the canonical link; A4 forms no
pairs; V1 has no pregnancy; the age window is 16 to 44 completed years inclusive of A4's own
constants; the spacing interval is 730 days; the cadence is 30 days; the hazard is one flat
probability with no modifiers; and nothing about the rule is persisted. What A4.1 could not decide,
and left here, is the **number** — and a number chosen by taste is a number nobody can argue with,
so it was measured instead.

## The decision

### 1. The candidate is the pair that already exists, and only that

`FertilitySubsystem` walks the people in creation order and treats a person as a candidate exactly
when it **carries a canonical spouse link**. That is the whole of candidate discovery, and it is
sufficient because the model guarantees at most one claimer per pair: `Person` refuses a canonical
spouse that is not a *higher* id, on every path including the load path, so the link is on the lower
endpoint by construction rather than by convention, and carrying it already means being the owner.

A4 forms no pairs, and this record does not add any. That is a decision with a consequence, stated
rather than hidden: **a world whose fixed pairs age out stops producing children**, and the long-run
harness asserts that it does. `MeasureFertilityHazardTest` runs a sixty-year cohort and finds the
last birth in year 44; `FertilityLongRunTest` runs thirty years across four seeds and finds the last
ten years empty. Self-sustainment is what Campaigns A and B deliver together; A4 owes turnover, not
continuity.

### 2. Eligibility is a closed list, and the biology condition is about knowledge

A pair is eligible when and only when: both endpoints are alive; both have a known birth inside
`[16, 45)` completed years; their recorded biology is one `MALE` and one `FEMALE` in either order;
they share one household; and the pair has no child younger than 730 days. Not read: occupation,
location, food, capacity, buildings, projection state, chunk loadedness, player proximity, or any
other person's opinion.

**The biology condition says something about the model, and not about anybody.** An unknown
classification and an `INTERSEX` one are both `BIOLOGY_INSUFFICIENT`, which reads: *Fertility V1
cannot establish natural-conception eligibility from the information this model currently
represents.* It is emphatically **not** `INTERSEX = infertile` and **not** `UNKNOWN = infertile`,
and the enum value is named that way deliberately: a value called `INFERTILE` would have asserted
precisely the thing the model does not know, and [ADR-0040](0040-reproductive-identity.md) already
decided that a capability may not be read off this field. A slice that models reproductive health
owns the detail this stand-in declines to guess, and it will have to **widen** this condition rather
than reverse it.

The age window is A4's own constant, not `LifeStage.ADULT`. The two coincide at sixteen today and
that coincidence is recorded as a choice, because the only way to keep it one is to show the
constants are separate values with different meanings: adulthood ends at 60 and the fertility window
at 45. An unknown birth is never a candidate and is never inferred from a household, an occupation, a
spouse, a child, a creation order, a settlement, a name or the clock.

### 3. The newborn is a real person with no name and a stated biology

Every proposed birth carries `Optional.empty()` for the human name. A fertility rule knows that two
people had a child; it does not know what anybody is called, and a manufactured name would be a
cultural claim the model has no basis for. [ADR-0041](0041-name-and-identity-label-semantics.md)
made the absence representable, and this is the rule that needed it. The child is a real `Person`
with a real `PersonId`; presentation may render `Person #<id>` without that label ever entering
canonical truth.

The newborn's biological classification **is** supplied, because a newborn's biology is a fact the
world has to record and the rule is the only thing that can state it. It comes from its own draw on
its own stream, addressed by the pair and the window — never by the newborn, whose id does not exist
yet and which a rule must therefore not pretend to address.

`INTERSEX` is **not** an outcome of that draw, and that is a stated limitation rather than a claim
that it cannot occur. `BiologicalSex.INTERSEX` exists from the first schema so a person it describes
can be recorded truthfully; what has never been decided is *how often* a reproductive development
outside the two typical ones occurs, and a rule may not invent a frequency nobody authorised. V1's
distribution is an **even split**, chosen because the model has no inheritance, no variance and no
history of developmental variation, so any figure more precise than one half would be invented
precision over an invented mechanism.

### 4. The randomness address is the pair, the window and one declared stream each

Two questions are asked about a pair in a window and they get **two streams**, because a draw is a
pure function of its coordinates and asking the same coordinates twice returns the same number
forever. `FERTILITY_STREAM` answers "does this pair conceive"; `NEWBORN_SEX_STREAM` answers "what is
this child's classification". Both are addressed by the persisted seed, the stream, the window
boundary tick and the **canonical owner id** — never by a traversal index, a counter or a hash order,
which is what makes the traversal order unable to reach an outcome.

There is **no ordinal**. A pair is visited once per window because only the owner carries the link,
so a pair cannot be asked twice in one window, and therefore one pair/window/question coordinate
cannot collide with another.

### 5. Spacing is derived from the children, and it is the rule's idempotence

The pair's most recent child birth tick is aggregated in the same ordered pass that finds the
candidates: each person with two parents credits the pair keyed on the two ids in a fixed order. It
is deliberately not `childrenOf`, which scans every person per call and would make the window
quadratic in the population, and deliberately not a history scan, which grows for the life of a
world.

Nothing about a cooldown is stored — no `lastBirthAt`, no attempt record, no conception date. **The
committed child is the memory**, which is what makes a restart at a boundary harmless: there is no
fertility state for a crash to leave half-written, and re-running a window cannot double-birth a pair
because the child it produced is the evidence that blocks the next draw. `FertilityLongRunTest` runs
a world thirty years across four seeds, checks the interval on every pair in it, and restarts one
run at year twelve to confirm it lands on the uninterrupted world exactly.

### 6. The base hazard is 50 in 1,000, chosen by a measured sweep

One flat probability, no age curve, no scarcity modifier, no household modifier, no occupation
modifier, no health modifier, **no child-count modifier**, and no settlement modifier. Each of those
needs a caller and a decision, and a modifier fed by an input nobody measured is how a model comes to
look calibrated when it is not. Spacing is the one limit on the rate that is *not* a modifier: it is
a floor on how close together two children may be, and without it a pair would produce children in
physically implausible succession.

The constant was measured before it was frozen, by running **the production rule** — four builds,
one per candidate — over a world of 400 pairs held inside the fertility window for 24 years, where
the only limit on the rate is the spacing rule:

| hazard per 1,000 | children per pair over 24 in-window years | children per pair per year | births per 1,000 living per year | mean gap between two children | median gap | spacing share of the gap | stochastic wait |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **50** | **6.77** | **0.282** | **25.33** | **1,266 d (3.47 y)** | **1,110 d (3.04 y)** | **58%** | **536 d (42%)** |
| 75 | 7.95 | 0.331 | 29.83 | 1,097 d (3.00 y) | 990 d (2.71 y) | 67% | 367 d (33%) |
| 100 | 8.66 | 0.361 | 32.81 | 1,014 d (2.78 y) | 930 d (2.55 y) | 72% | 284 d (28%) |
| 125 | 9.25 | 0.386 | 34.98 | 955 d (2.62 y) | 900 d (2.47 y) | 76% | 225 d (24%) |

A pair is offered **12 opportunities a year** — 365 days divided by a 30-day window — and produces a
child roughly **every 3.5 years** at the frozen constant.

**Spacing and the hazard are two different limits, and the second table separates them.** A pair
cannot draw at all until 730 days have passed since its last child; after that it faces one draw per
window until it wins. So the gap is `floor + geometric wait`, and the measurement splits it: at 50 per
thousand the 730-day floor is **58%** of the observed gap and the stochastic wait is **42%**. The
hazard is therefore *not* a decorative constant — it owns nearly half the interval — and an earlier
version of this record said the opposite, in the weaker form "the hazard barely moves the output". It
does not barely move it: **a 2.5-fold change moves the mean gap by 24% and the children per pair by
37%**. What the first version got right was the direction: spacing is the majority share at every
candidate, and it grows from 58% to 76% as the hazard rises, so the two constants are not independent
and a future slice that lowers the hazard is buying interval, not just children.

**The shortest gap any of 400 pairs ever produced is 750 days, not 730.** Eligibility is decided on a
30-day boundary and a birth is dated at a boundary, so the floor is quantised up to the next whole
window: 25 windows, or 750 days. The policy constant is a lower bound and the realisable interval is
slightly longer, which is the model being coarse on purpose and the number a reader should plan
against. This is asserted by the harness rather than left to arithmetic.

**Why 50, restated on the interval evidence rather than inherited.** Campaign A has no mortality yet,
so this hazard is currently the *only* thing growing the population, and every modifier a later
campaign adds — scarcity consequences in [Campaign C](../ROADMAP-II.md), crowding, health — can only
reduce it. 50 is the candidate with the **largest stochastic share** (42% against 24% at 125), which
means it is the one where the draw is doing the most work and a later campaign's modifiers have the
most to move. It is also the slowest: 3.47 years between children rather than 2.62, so a conservative
choice is paid for in interval, which is the honest currency for a population with no mortality to
balance it. 6.77 children per couple across a 24-year span is comfortably visible, which is the other
thing a conservative choice must not be.

**These are City States model parameters, not statistics.** Nothing in the table comes from
demographic literature and no output of this rule may be reported as an observed human fertility
rate. The sweep's job was only to check that the chosen constant does not make a nonsense world, and
that the alternatives differ in the direction and rough size this record argues about.

### 7. The traversal is one ordered pass, and the index is not earned

One walk of `persons().all()` in creation order, building the spacing aggregation and the candidate
list together, with a **lookup-only** map that is read by key and never iterated — so a hash map's
per-JVM ordering cannot reach an outcome by construction rather than by convention. No fertility
index, no settlement-to-people map, no age bucket, no cohort and no persistent candidate list. A4.1
measured this shape against a household-first traversal and a two-pass variant at the target scale
and it was never slower than either; the extra structure is not earned and would be a second thing
to keep true.

### 8. History: a committed birth, and nothing else

No fact for an eligibility check, no fact for a failed draw, no fact for a refused proposal, no
`FertilityAttempted`, no `Conception`, no probability log. A committed child earns exactly the one
canonical `PersonBorn` fact the birth transaction already produces. This is the
"ordinary state changes are not history facts" law applied to a rule that makes ordinary state
changes every thirty days, and the long-run harness checks that the fact count equals the child
count on **every** window rather than only at the end.

### 9. The rule stores nothing and persists nothing

No schema change, no migration, no fertility state of any kind, no counter, no candidate list, no
refusal reason. The one thing that is computed on demand is `FertilitySubsystem.Evaluation` — how
many pairs, how many eligible, why the rest were not, how many draws conceived — and it is **not**
persisted, not logged per pair and not operator output. A window in which nothing happened is not an
event, and a rule whose normal operation emitted a line per pair would be the loudest thing in the
world for no reader. It exists so that the first question anyone asks of a rule that invents people
— "why did this pair not have a child?" — can be answered by a test and a diagnostic without one.

## What a window costs

The complete window, measured 2026-09-28 on the documented environment, best of three timed rounds
after an untimed warm-up, 4 GiB heap, on the committed `IdentityScaleFixture` aged and sexed the way
a real population is. Discovery, decision and commit are timed separately because they have
completely different shapes — the first two are linear in the population, the third is one immutable
rebuild plus its per-child records — and a single total would hide which one moved.

| identities | pairs | eligible | births | discovery + decision | commit | **total window** | commit allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 2,000 | 84 | 4 | 2.2 ms | 2.9 ms | **5.1 ms** | 1.8 MiB |
| 100,000 | 20,000 | 834 | 32 | 7.0 ms | 43.7 ms | **50.7 ms** | 19.5 MiB |
| 1,000,000 | 200,000 | 8,334 | 398 | 69.3 ms | 196.0 ms | **265.3 ms** | 183.7 MiB |

And the two floors, which is what makes the third row readable — a window in a world that has
nothing to decide, and a window that finds every pair and refuses every one of them:

| identities | no canonical pairs at all | every pair found, none eligible |
| ---: | ---: | ---: |
| 10,000 | 2.4 ms | 4.1 ms |
| 100,000 | 2.2 ms | 11.3 ms |
| 1,000,000 | 19.8 ms | 89.6 ms |

**398 births in one window at a million identities**, from 8,334 eligible pairs, committed through
the A4.5 batch in one rebuild. For comparison, the same 398 committed one at a time through
`birthPerson` would be roughly 398 × 300 ms ≈ **two minutes** on this machine, and the shape of that
inefficiency is exactly what ADR-0042 removed.

### The snapshot rebuild: acceptable debt, with a named trigger

The commit half is one irreducible person-and-household rebuild under the current immutable snapshot
design — A4.5's remaining bottleneck, measured at 183.7 MiB here and flat in *k*. The question this
slice had to answer is whether a periodic cost of that shape is a blocker or debt.

**It is A: acceptable Roadmap II debt at this cadence**, decided on the amortised and worst-case
numbers rather than on the raw figure:

- **Cadence.** One window every 30 logical days is one window every **10 real hours** (a logical day
  is 20 minutes). It is not a per-tick cost, not a per-day cost, and not a per-hour cost.
- **Amortised.** A window is 720,000 ticks, which is 36,000 real seconds at twenty ticks a second.
  265.3 ms per window is **0.0074 ms per real second** (7.4 µs/s) and **0.00037 ms per server tick**;
  the slower 529.5 ms run is 0.0147 ms per real second and 0.00074 ms per tick. Both are three orders
  of magnitude below anything the project would notice, and both are per-second figures — an earlier
  version of this record gave the per-second number with the unit "per real hour", which understated
  the figure by a factor of 3,600 in the other direction and is corrected here.
- **Worst single stall.** **265–490 ms, once every ten real hours.** That is the number worth
  remembering, and it is under half a second, not the multi-second stall A4.1 feared.
- **The 50 ms budget is not this budget.** [ADR-0031](0031-persistence-scale.md)'s 50 ms is a
  *persistence request* budget, and Roadmap I's target-scale contract does not make every server-thread
  task answer to it. Conflating the two would either condemn a four-hundred-birth commit or quietly
  relax a number that was decided for something else. This record claims only what it measured.

**B, as a named trigger rather than a reopening.** The snapshot representation should be revisited if
either of these becomes true, and neither is true today:

1. **The demographic commit exceeds 1 s at the 1,000,000-identity target** for a window at the
   current cadence — a 3.8× regression from today's figure on the same hardware.
2. **More than one non-empty demographic commit lands in a single 30-day window.** That is the shape
   that would actually reopen it: the cost is one immutable rebuild, so paying it twice for one
   window's births is pure waste, and it is what a future mortality rule (A5) proposing deaths in the
   same window as fertility would create. A4.5 batches births; deaths are not batched, and that is
   recorded as deferred rather than ignored.

C — reopening snapshot representation now — was **not** chosen, and the reason is the evidence
standard rather than a preference: a quarter of a second ten times a day is not a cost anyone is
paying, and reopening a frozen Roadmap I representation to remove a cost no caller is currently
troubled by would be optimising against a number that was chosen for a different question.

### A correction to A4.5's recorded figures, recorded rather than overwritten

Re-running A4.5's own harness today, on the same machine with the same heap, gives a **faster**
1M batched commit than ADR-0042 recorded on 2026-09-28:

| 1M window | A4.5 recorded, 2026-09-28 | re-measured, 2026-09-28 |
| ---: | ---: | ---: |
| k = 1 | 587.1 ms | 229.6 ms |
| k = 10 | 471.5 ms | 315.8 ms |
| k = 100 | 650.0 ms | 212.3 ms |

Same CPU, same RAM, same 4 GiB heap, same harness, same code — so the difference is machine state on
the day, not a different environment. The **allocation** figures reproduce exactly (183.0 / 183.1 /
183.2 MiB) and the **ratio** the harness asserts reproduces exactly (1.0 / 10.0 / 99.9), because
those are structural rather than temporal. The speedup at 100k, k=1,000 reproduces closely too
(834× today, 870× recorded).

**The A4.5 numbers stand as recorded and are not replaced** — a measurement that gets overwritten
when it disagrees with a later one is worth nothing. What changes is the reading: A4.6's 196 ms
commit is consistent with today's 212 ms at k=100 rather than with the 650 ms ADR-0042 recorded, and
the decision above is taken on the current figure for that reason. The honest summary is that the
batched commit at a million identities is **0.2–0.6 seconds depending on the day**, that the
allocation is a stable 183 MiB either way, and that no conclusion in either record turns on the
difference.

**The same correction applies to this ADR's own window figure, and is recorded beside it.** A4.6's
whole-window measurement at a million identities was 265.3 ms; two further runs of the identical
harness later the same day gave **490.3 ms** and **529.5 ms**, with 8,334 eligible pairs, 398 committed
children and 183.7 MiB of commit allocation reproducing exactly. So the structural figures are
deterministic and the timed ones are not, on the same machine, on the same day, which is now twice the
finding rather than once. The snapshot verdict above is taken on the **slowest** run — 529.5 ms
against a 1 s trigger, 0.0147 ms amortised per real second — because a debt decision should be made on
the number a reader is most likely to hit, and all three numbers are in
[the record](../PERFORMANCE.md#the-same-window-measured-three-times-on-the-same-day).

### What the falsification pass found: a harness that had quietly stopped measuring production

Registering a sixth subsystem falsified a claim three other files were making, and **nothing failed**,
which is the part worth recording.

`MeasureIdentityDailyCostTest` and `MeasureDirtyStateCostTest` each built a world from a list of
subsystems and then **asserted** that list against the world's registered ids — an assertion whose
entire purpose is to stop a harness measuring a subset. `WorldCompositionTest` built a fixture named
`productionWorld()` from the same shape of list. When the server gained `fertility`, all three lists
kept their five entries, and each assertion compared a stale list with itself and passed.

The consequence is a measurement that was wrong in the direction that flatters: a full in-game day is
24,000 ticks and a fertility window is 720,000, so a production day contains **one third of one
window** and a 30-day production cycle contains exactly one — and the daily harness, which measures a
single in-game day, was therefore measuring a day that fertility never touches. That is a much smaller
omission than it first looks, and it is the honest size: a rule on a thirty-day cadence is
**invisible in a one-day measurement**, and the only place its cost appears is in the window
measurement below.

**The fix is the smallest of the three considered: the harnesses were corrected to the production set.**
Weakening the assertion was rejected — it is the only thing standing between a harness and a subset.
Introducing a shared production registration source was also rejected, and this is the more interesting
of the two rejections: the id assertion answers "is this the list I wrote down?", which no amount of
sharing can turn into "is this the list the server runs?" — a shared constant would have made the
claim *look* checked while moving the check to a place no measurement touches, and it would have
coupled a measurement fixture to production wiring to do it. Three call sites each constructing their
own world for their own fixture is not duplication that is asking to be removed; it is the property
that keeps a measurement independent of the thing it measures.

The price is a rule a person has to keep, stated here rather than in a comment: **the next subsystem
is added to three lists in the same change**, or the measurement of a day quietly stops being a
measurement of a day. The immediate effect on the recorded numbers is bounded and measured: with a
pairless fixture the sixth subsystem adds nothing at all to a one-day measurement, because it is not
due in one, and its floor appears once per 30-day cycle instead — **19.8 ms every thirty in-game
days** at a million identities, which is 0.66 ms per in-game day, about 0.03% of a day. The
[A4.6 re-run](../PERFORMANCE.md#the-a46-re-run-a-day-that-includes-a-demographic-rule) is recorded
beside the five-subsystem figures rather than over them.

## A correction to the first record of this ADR, and the evidence behind it

**The first version of this record claimed the production rule evaluated every 7,200 ticks — that is,
a hundred times more often than A4.1 decided. The code did not. The documentation did.**

The interval has always been `EVALUATION_WINDOW_DAYS * SimulationTime.TICKS_PER_DAY`, and
`SimulationTime.TICKS_PER_DAY` is 24,000, so the rule has run on a **720,000-tick** boundary — thirty
in-game days, one window every ten real hours — since the moment it was written. Three independent
things say so, and none of them is this record:

1. **The source.** `FertilitySubsystem.intervalTicks()` returns
   `FertilityV1Policy.EVALUATION_WINDOW_TICKS`, which is that product and nothing else.
2. **A test that was already passing.** `FertilityV1Test.theCadenceIsThirtyOfTheClocksOwnDays`
   asserts `30L * SimulationTime.TICKS_PER_DAY == intervalTicks()` and had been green since the first
   commit of the slice.
3. **The calibration itself.** `MeasureFertilityHazardTest` computes its own world from the same
   constant and printed **12 windows a year** — a 30-day window, not a 3-hour one. Every figure in
   the sweep above was produced at the correct cadence, which is why the numbers were not discarded
   and re-derived.

**Where the error came from.** It entered this record, and the slice's own report to the operator, as
an arithmetic slip in prose: 30 days multiplied by 240 ticks per day, which is a number that appears
nowhere in this repository. No code, no test, no harness and no measurement carried it. The
consequence was not cosmetic — the snapshot-debt amortization in the first version of this record
divided by a hundred windows an hour instead of twelve, understating the cost by two orders of
magnitude — and the two figures that were wrong have been corrected in place with this section beside
them, rather than by rewriting what was written.

**What was added so the class of error cannot recur quietly.** Four tests, all of which pass against
the code as it always was and would have failed against a rule with a 7,200-tick interval:

- `theCadenceIsDerivedFromTheCanonicalDayAndResolvesToSevenHundredAndTwentyThousandTicks` pins the
  **relationship** first and the resulting literal second, and asserts that the interval is a whole
  multiple of the canonical day so a window is thirty whole days rather than thirty days plus a
  remainder.
- `thirtyLogicalDaysContainExactlyOneFertilityBoundary` and `aLogicalYearHoldsTwelveWindowsBecauseThirtyDoesNotDivideThreeHundredAndSixtyFive`
  count **invocations of the production subsystem inside a real `WorldSimulation`**, so the production
  dispatcher is what is under test. A test that recomputed `720_000 / 720_000` would have passed
  against a broken scheduler, which is exactly how the wrong number survived in prose.
- `aRestoredWorldBeginsAtTickOneAndItsFirstWindowIsAtSevenHundredAndTwentyThousand` audits the one
  assumption nobody had stated: `restoreTick(t)` leaves `t + 1` as the next processed tick, so **tick
  zero is never dispatched** and a restored world's first window is at 720,000, not at 0.

**One more defect, found and fixed in the same pass and worth naming because it was mine.** The
corrective work added a two-pair test with a second household constant, and that constant was
`HouseholdId.of(2L)` — a value another constant in the same file already held under a different name.
Two names for one household in one fixture is a trap: a test that means to give a pair *different*
homes can pass for the wrong reason. It is now a single constant.

## What this slice deliberately does not do

- **No mortality.** A5. Generational turnover needs both halves and this is one.
- **No pairing.** [Campaign B](../ROADMAP-II.md) owns household formation, splitting and dissolution.
  A4 evaluates pairs that already exist and forms none.
- **No pregnancy, no gestation, no maternal state, no maternal consequence.** A successful draw is
  a birth dated at the commit's tick, which is the only tick a birth can be dated at, because a
  proposal carries no birth time.
- **No scarcity coupling.** A household's food security is not read. A shortage that reduces births is
  a *consequence*, and Campaign C owns consequences; reading it here would smuggle one campaign into
  another through the back door.
- **No child-count modifier.** Spacing is a floor on how close together two children may be;
  additionally penalising a pair for how many it already has is household and economic policy.
- **No age curve**, no occupation, no crowding, no health, no settlement modifier, and no tuning of
  any other constant without a new measurement.
- **No names.** No cultural naming, no placeholder label written into canonical truth, and no
  generated identifier that a person could be looked up by.
- **No backfilling.** An existing identity with no birth time and no biology stays without both. The
  long-lived development world therefore has **zero** fertility candidates today, which is the
  documented consequence of how a world begins being A6's subject and not a reason to guess.

## Consequences

- **The world can now create people, and every demographic law is now load-bearing for an outcome
  that matters.** Determinism, the seam's read-and-propose-only surface, the cadence contract and
  "no logical progression depends on chunks, players, entities or render distance" are no longer
  properties of a mechanism that could be argued about hypothetically.
- **A world stops producing when its pairs age out, and that is specified, not a bug.** A5, Campaign B
  and A6 are what remove it, and the long-run harness asserts the end state so a later slice inherits
  a documented condition rather than a surprise.
- **The hazard is a weak lever, and now that is known rather than assumed.** Anyone tuning fertility
  should reach for the spacing interval and the age window before the hazard, because a 2.5× change
  to the hazard moves the output by 37%.
- **The remaining bottleneck is one immutable rebuild per non-empty demographic commit**, measured at
  183.7 MiB and 196 ms at a million identities, with a named trigger for reopening it and a named
  condition (a second non-empty commit in one window) that would create it.
- **The development world will show nothing.** No candidate has a birth time, so fertility fires on an
  empty candidate set forever. That is the correct behaviour of the rule and the wrong reason to go
  and fabricate ages in a long-lived save.
- **Reopening triggers recorded for the future:** a demographic commit over 1 s at the target scale;
  more than one non-empty demographic commit per 30-day window; a fertility rule needing several
  population passes per window, which is the recorded condition for earning an index; and a cadence
  shorter than 30 days, which would multiply both the discovery pass and the rebuild by the same
  factor.

## What Campaign A owes the rest of the era

A4.6 completes the fertility half of Campaign A and **does not freeze the campaign**, because
fertility is only one half of generational turnover. Two things remain, and the roadmap's own order
records that both are now reachable: **A5, mortality** — without which a living population cannot
die and a world's growth is unbounded; and **A6, a coherent starting population** — without which a
world can never begin, which is why the development world produces no children and why the pair
shortage is the first thing A5's interactions will have to reason about.
