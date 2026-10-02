# ADR-0053: Pairing V1 — a pair forms in the settlement, once a life, on evidence the model holds

Status: accepted (B1.3 — implemented, tested, measured and registered in production; the rule decides and
`Persons.establishSpousesBatch` alone mutates, exactly as [ADR-0052](0052-batched-canonical-pair-commit.md)
required. The relationship lifecycle is **built** by B1.4.2 ([ADR-0054](0054-relationship-lifecycle.md)),
and the rate this record selected was **re-validated on that lifecycle by B1.4.3 and kept unchanged** —
see [§20](#20-b143-the-rate-re-validated-on-a-world-where-a-pair-can-end). Remarriage policy, household
movement and relationship history remain unimplemented, and are B2's and later.)

## 1. Why this exists

[ADR-0051](0051-pairing-from-a-cause.md) measured the problem before anyone wrote a rule: a founded world's
pairs are **initial state**, no rule forms any, and the founding cohort's pairs leave the fertility window
together. The control is in §14 below: on seed 1 the century ends with **one living person and no live pair
at all**. Relationships were not decaying; they were never being created. A civilisation whose only
relationships are the ones it started with is a civilisation with one generation in it.

So this record decides the first rule in this model that can form a relationship without being told to.
**It decides, and the canonical transaction mutates** — every pair it chooses leaves the rule as a
`Persons.PairFormation` handed to `Persons.establishSpousesBatch`, which is the only operation that writes
a canonical spouse link. The subsystem holds a `Persons`, reads it, and calls exactly one mutating method.

**What this record does not decide**, and each is a named dependency rather than an omission: what happens
when one partner dies (**B1.4**), whether a pair that has ended is a fact (**B1.4**), and whether the two
people end up under one roof (**B2**). The last one is not a detail: §13 shows it is the binding constraint
on reproduction, and this rule deliberately cannot touch it.

## 2. One policy surface, and why the numbers are constants

Every number the rule may decide by is in `PairingV1Policy`, in one file, each with a comment saying what
model parameter it is rather than what it is a fact about. Six of them: the cadence, the minimum age, the
kinship depth, the hazard's denominator and numerator, and the random stream. Nothing is configuration,
nothing is persisted, and nothing is derived.

**A changed constant changes every world's future from that day**, which is the reason they are constants
with a written reason rather than a settings file: a parameter that can be tuned at runtime cannot be
compared between two measurements. `PairingV1Policy` also owns the eligibility predicate — the rule's
*policy* — while `PairingSubsystem` owns the traversal, which is a performance shape. Keeping them apart
means the reasons a pair was skipped can be asked directly, by a test or a diagnostic, without running a
world-wide pass, and means a future pass shape cannot quietly change what counts as eligible.

## 3. The causal boundary is the settlement, and that is a claim about knowledge, not about people

Two people may be proposed only if they share a canonical **settlement**. Not a household, not a distance,
not a loaded chunk, not a nearby entity, not a player's presence: those are read nowhere in this rule.

The settlement is the boundary because it is the whole of a person's *represented* social environment. What
the model is saying is therefore narrow and it is stated in the class itself: **a formed social pair is the
coarse outcome of compatible conditions in one settlement.** It is not an arranged marriage, a chosen
marriage or a courtship success, because the model represents no interpersonal process, no attraction, no
preference, no consent, no status and no custom. No output of this rule may be reported as a finding about
a human population.

**The household was rejected as the pool by B1.1 and stays rejected.** A settlement's households are
dominated by descendants of one family — a household of descendants is a household of siblings — and
co-residence is neither required for nor implied by a pair
([ADR-0014](0014-households.md), [ADR-0015](0015-kinship.md)). So this rule may form a pair whose members
live in two households, and it may not move anybody into one.

## 4. The eligibility contract, in the order the rule reads it

A pair may form when all of these hold, and there is no other condition anywhere:

1. **both are living**;
2. **both are in the same settlement**;
3. **neither already holds a canonical spouse**;
4. **both have a recorded birth time**, so the model can read an age;
5. **both are at least `LifeStage.ADULTHOOD_YEARS` (16)**, with **no ceiling**;
6. **one is `MALE` and one is `FEMALE`**, in either order;
7. **the model holds no recorded kinship** between them within four generations.

**Nothing else is read.** Name, occupation, household, location, food, resources, buildings, capacity,
projection state, chunk loadedness and player proximity are all absent from the predicate, and a test
asserts that a pair in the same settlement with different households and a deliberately policy-invalid
relationship (a canonical commit that V1 would never choose) still commits.

## 5. Age is one threshold, and it is not fertility's window

`age >= 16` with **no upper bound**: 16, 44, 45, 60 and 75 are all eligible and are all asserted to be. It
reads `LifeStage.ADULTHOOD_YEARS` and never `FertilityV1Policy`'s copy of the same number, so changing one
policy cannot silently move the other. Adulthood here means **eligible for Pairing V1 formation** and
nothing else — not fertile, not married, not independent, not healthy, not culturally marriageable.
Fertility V1 independently decides whether a pair can produce a child, and a seventy-year-old may form a
pair this rule will record and that rule will never act on.

**An unknown age is ineligible, and no fallback hazard is invented.** Pairing is not inevitable the way
death is, so a person the model cannot date is not given a rate; mortality's own unknown-age fallback is
deliberately not borrowed. Every founder and every descendant carries a birth time, so no normal world is
affected.

## 6. Biology is what the model can read, not a permission

One recorded `MALE` and one recorded `FEMALE`, in either order. `INTERSEX` and unknown are both refusals,
and the meaning is stated precisely and must not be quoted without it: **V1 has one pair concept, the one a
reproductive rule reads, and no second purely social one to be broader in.** This is *not* an ontology-level
claim that a person with `INTERSEX` cannot form a partnership; it is the statement that this narrow
autonomous rule does not model the case.

The canonical transaction is untouched by this and still accepts any stated pair
([ADR-0052](0052-batched-canonical-pair-commit.md) §3 asserts six policy-refused pairings commit, including
one with no recorded biology at all). Policy and transaction remain separate, and the test suite keeps both
claims: V1 refuses, the transaction commits.

## 7. Kinship is an intersection of two ancestor lists, and unknown genealogy is not "unrelated"

The predicate is [ADR-0051](0051-pairing-from-a-cause.md) §4's, kept exactly: each person contributes
themselves and everyone the model can walk up to within **four recorded generations**; if the two lists
share one id, the model can show a family relationship and the pair is refused. Everything it can see falls
out of that one test — self, parent and child, siblings and half-siblings, grandparent and grandchild,
great-grandparent and great-grandchild, aunt or uncle with niece or nephew, and **first cousins** (the
shared grandparent, one generation out from each side).

**It is symmetric by construction, and that took two attempts.** The first formulation walked only the
second person's parents, so the answer depended on which way round the rule asked; the second asked both
ways but still climbed only one side's ancestry, so **first cousins were permitted one way round and refused
the other**. B1.1's cousin harness caught both, and the surviving formulation is an intersection rather
than a walk from one side to the other. A test asserts symmetry over every pair of people in a fixture.

**Unknown ancestry is not called unrelated.** The absence of a refusal means *no prohibited recorded
kinship was found*, which is a statement about the model and not about the people. Founders have no
recorded parents at all, so two founders are indistinguishable from strangers — and they are not made
permanently ineligible for it either. Nothing is fabricated to fill the gap.

**No index, no cache, no graph.** Two bounded lists of ids and a containment test, with no descendant
index, no lineage cache, no transitive closure and no child lists, because the model persists none of them
and [ADR-0015](0015-kinship.md) refused to build one. §12 measures the walk at a few per cent of the
window, so the decision stands and no index is earned.

## 8. The matching algorithm: one pass, creation order, one pending person per settlement

For each settlement, in the order the settlement is first seen in the **creation-ordered** people: hold one
person pending; the next eligible person either completes a candidate with them or replaces them. That is
O(pool) with constant work per step. The exhaustive alternatives — every pair in the settlement, or every
pair in the world — are orders of magnitude more work and are not written.

**The consequences are stated rather than hidden.** The order is creation order and **not a social claim**,
so a person whose immediate neighbour in creation order is incompatible is passed over even when a later
person would have suited; and a candidate whose draw fails consumes both endpoints for the window, so
nobody receives a second stochastic opportunity in one annual window. Both are part of the bounded-cost
design, and both are pinned by tests (`aPersonReceivesAtMostOneChancePerWindow`, and a
`passedOverByReason` distribution in the report so the limiting reason is visible rather than guessed).

**Nothing is iterated from a hash map.** The grouping is a `LinkedHashMap` keyed by settlement, populated
in creation order, and the pools therefore come out in the same order on every JVM, before and after a
restart. The pools themselves are `ArrayList`s in creation order. There is no settlement-to-people index, no
living set, no age bucket and no persistent candidate list.

## 9. Randomness is addressed, and the address is the pair

Each candidate's decision is a pure function of the persisted seed, one dedicated stream
(`PAIRING_STREAM`, the value B1.1's research used), the boundary tick, and the pair's own address. Nothing
reads a traversal position, a pool index, a hash iteration order or a mutable cursor — there is no cursor
to read.

**The pair's address is one number because of how the model stores a pair**: a canonical link lives on the
lower-id endpoint, so under a rule that never gives anybody a second pair the lower id identifies the pair
exactly. That is a consequence of one-pair-a-life semantics rather than a coincidence, and it is recorded as
one: the slice that allows a second pair in a life cannot address a draw this way and will have to say what
a pair *is*.

Orientation cannot reach the draw: `Candidate` canonicalises lower-id-first in its own constructor, so
`(10,20)` and `(20,10)` are one value and a caller cannot express a preference. Same pair, same boundary,
same seed → same decision, and a reversed candidate gives the same answer.

## 10. Cadence: one year, on the demographic grid, which is twelve windows and not 365 days

The rule runs once every **twelve 30-day windows** = 360 model days, and the reason is the grid rather
than the calendar: the demographic rules run on a 30-day boundary, and pairing's year has to land on that
grid or it would evaluate on a tick of its own and would never share a boundary with fertility and
mortality. 365 days does not divide the grid — it leaves five days belonging to no window and would drift
five days further from the demographic clock every year. The consequence is stated rather than hidden:
**pairing's year is 360 model days, not the 365 `HumanTime.DAYS_PER_YEAR` defines**, and the two must not
be confused. Twelve windows and not a tick literal, derived from `SimulationTime.TICKS_PER_DAY`.

A test pins the relation, that no ordinary tick runs the rule, that exactly one opportunity exists per
annual boundary, and that a restart either side of the boundary produces the same future.

## 11. The rate: 50 in 1,000 per year, and it was chosen by a sweep of this rule

The hazard is `50/1,000` per candidate pair **per annual boundary**, over a denominator of a thousand so a
reader can hold the rate in their head and a later modifier can be expressed without renaming it. It is not
a marriage rate, not a social statistic and not a claim about any human population: it is a **City States
baseline model parameter**, and what a real population's rate would depend on is exactly the list this rule
does not read.

`MeasurePairingRateTest` ran the **production rule** — the real matcher and the real canonical commit —
over a century of a founded world at each of B1.1's three candidates, on one settlement, recording what
each produced:

| rate per year | living at year 100 | live pairs at year 100 | pairs formed in a century | births in a century |
| --- | --- | --- | --- | --- |
| 2% | 12 | **0** | 24 | 95 |
| **5%** | **12** | **2** | **53** | **101** |
| 10% | 44 | 12 | 76 | 147 |

**Why 5%.** The acceptance criterion is that descendants pair and that a pair is still intact late in a
century — not that the population is largest. At 2% the last live pair is gone by year 75 and the century
ends with none, so that candidate does not meet it. At 5% it does, and 5% is **the lowest measured rate
that does**, which matters because every social modifier a later campaign adds — scarcity, crowding,
culture, health — can only reduce a formation rate, so a baseline chosen near its ceiling has nothing left
to give. Ten per cent produces a visibly larger century and is **not selected, precisely because it is
selected on a figure the criterion does not ask about**.

The sweep also settled what the rate is *not*: it is not the binding constraint. The candidates are spread
across a rate change far less than the cliff all of them move together — eligibility is, because in every
run most living adults have already had their one pair and this rule gives nobody a second one.

The harness is the instrument, not the answer: a later slice that wants a denser civilisation re-measures
this constant rather than assuming it.

## 12. Where a pairing year goes at scale

One annual window of the shipped rule, on the identity-scale demographic fixture (1 in 5 dead, the age
mixture, recorded biology, the fixture's own canonical pairs), one fresh fixture per row:

| identities | living visited | eligible | candidates | draws | committed | refused | window | allocated |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 10,000 | 8,000 | 2,000 | 934 | 41 | 41 | 0 | 5.1–10.3 ms | 2.0–2.2 MiB |
| 100,000 | 80,000 | 20,000 | 9,334 | 443 | 443 | 0 | 48.3–48.9 ms | 20.2–21.1 MiB |
| 1,000,000 | 800,000 | 200,000 | 93,334 | 4,648 | 4,648 | 0 | **280.3–291.5 ms** | **194.6–198.9 MiB** |

The counts are identical on every execution and the timings are a range, because the shape is the
measurement and the clock moves. The 10,000 and 100,000 rows come from a first sample of a rule that had
already run, which is why their low ends are below the target-scale row's proportion.

Draws are 5% of candidates by construction, and **no canonical refusal occurs** — the rule's own matching
already guarantees one pair per person, so the transaction's exclusivity has nothing to refuse. The
harness asserts that a window found candidates at every scale (the assertion that caught three earlier
fixtures measuring a world with nobody the rule could pair), that no endpoint was consumed twice, and that
the counts add up: committed plus refused equals draws.

The same window with each phase timed on its own, on a fresh fixture:

| identities | scan | eligibility | per-adjacency judgement | draws | one canonical rebuild |
| --- | --- | --- | --- | --- | --- |
| 1,000,000 | 36.2–36.3 ms | 43.4–45.5 ms | 22.4–24.2 ms | 1.8–2.2 ms | **254.6–373.5 ms** |

The rebuild's spread is the widest of them and it is the least surprising: it is one publication of the
whole world, so it carries the allocation of eight hundred thousand people's records and whatever garbage
collection that provokes, and it is measured here on a fixture of its own rather than inside the window it
belongs to.

Read honestly, and this is the whole point of the table: **the window is bounded by work that is linear in
the population, not in the candidates.** One pass over the living people, one eligibility filter per
identity, and **one** canonical rebuild of the people however many pairs the window holds. The per-candidate
kinship judgement is the smallest named part — a few per cent of the window — so ADR-0051's decision to
decide kinship from persisted parent links with no index is supported by this measurement rather than
challenged by it. The draw is a counter-based function rather than a cost: ninety-odd thousand of them are
noise beside one rebuild. **Nothing is indexed, cached or optimized here**, because the maturity rule is
measure, identify, and then the smallest fix — and the identification is what this table puts on the
record.

## 13. The boundary pairing shares with fertility and mortalityAt one million identities, on the identity-scale fixture, with the rules registered one at a time — each
row its own fixture and its own world, ticked once at a discarded boundary and then once at the boundary
it reports:

| registered | facts appended | boundary | allocated |
| --- | --- | --- | --- |
| nothing (an ordinary tick) | 0 | 0.0 ms | 0.0 MiB |
| fertility alone | 1,409 | 674.1 ms | 222.3 MiB |
| mortality alone | 1,367 | 429.5 ms | 233.6 MiB |
| **pairing alone** | **0** | **322.0 ms** | **193.6 MiB** |
| fertility + mortality | 2,777 | 639.1 ms | 447.0 MiB |
| pairing + fertility + mortality | 2,881 | **1,326.1 ms** | **633.5 MiB** |

And on a running world, ticked forward through the timeline, the same kinds of boundary measured by
difference on one world: an ordinary tick 0.00 ms, a thirty-day boundary 881–1,004 ms, the annual
boundary 993–1,030 ms, and the rule's own window measured warm outside the boundary 267–315 ms.

**Two methods, and the difference between them is recorded rather than averaged.** Four runs of the
difference method put the annual-minus-thirty-day gap at −164 ms, −8 ms, +107 ms and +113 ms, against a
rule whose own window costs a third of a second — a difference whose sign moves is not a measurement, and
the reason is that the two rows are *different worlds*: the later tick has already run the earlier
boundaries. So the attribution above isolates each rule instead, and it says what the difference method
could not: at the target scale **pairing is about 0.32 s of work, fertility about 0.67 s, mortality about
0.43 s, and the whole annual boundary about 1.3 s on this fixture.** Pairing's share is real and its size
is a fifth to a quarter of the boundary, not nothing and not the whole of it.

### A decade at the target scale with the rule registered

`MeasureDecadeAtTargetScaleTest` runs the decade of 122 windows and 87,840,000 ticks at a million
identities with the pairing rule registered, on the committed identity fixture — the run that did not exist
before this slice, because A6.5's gate decade runs the two demographic rules, and the
production-composition test above runs one thirty-day window on which pairing is never due.

| what | figure |
| --- | --- |
| the rule's first annual boundary, through the whole production composition | 800,000 visited, 200,000 eligible, **93,334 candidates**, **4,549 pairs committed** (5% of candidates) |
| annual boundaries crossed in the decade | 10 |
| pairs formed over the decade | **39,108** |
| living, identities and history | **800,000 → 800,000**, **1,000,000 → 1,000,000**, **644,167 facts → 644,167 facts** |
| an annual boundary, warm, in a running decade | min 0.0, median 0.0, p95 **358.6 ms**, max **541.5 ms** (the mean 33.1 ms includes the 112 windows in which nothing is due) |
| a thirty-day boundary | max 0.006 ms, because the rule is not due on one |
| quiet ticks | 14.4 ns each, 1.3 s over 87.8M ticks |
| **the whole decade's server-thread time** | **11.4 s, amortised 0.130 µs per tick** |

The harness asserts the fixture had candidates and that the rule committed pairs — the guard that caught
three earlier fixtures measuring a world with nobody to pair — and that the decade moved no count, changed
nobody's liveness and appended no fact. **So the rule's own annual window at the target scale is 358–542 ms
in a running decade**, well inside 1 s, and the fifteen hundred millisecond figure in the isolation table
above is a *cold first call* on a fixture that has never run the rule before. That distinction is the whole
reason both are recorded.

### The exact scope of the 1 s trigger, quoted rather than assumed

The trigger has a written subject, and it is narrower than a tick:

* **[ADR-0043](0043-fertility-v1-policy.md) §B wrote it about the demographic commit**: *"The demographic
  commit exceeds 1 s at the 1,000,000-identity target for a window at the current cadence — a 3.8×
  regression from today's figure."*
* **[ADR-0044](0044-mortality-v1-research.md) §12.1 measured the *shared boundary* against it** — 957 ms —
  and decided **B: "a named trigger for a future unified `Person` mutation batch, and not a blocker"**, with
  *"the first world that reaches a size where the shared boundary's stall matters should reopen this."*
* **[ADR-0050](0050-target-scale-decade-gate.md) §2 settled its use**: *"the clause is judged against the
  demographic transaction's trigger of 1 s at the target scale, and the 50 ms prepared-path budget is not
  applied to a demographic boundary"* — and §4 records that its 933.6 ms figure *"is the whole boundary",*
  so *"the commit the trigger names is smaller than the number compared to it."*

So: **the subject is a demographic commit; the instrument this project actually uses is the whole shared
boundary compared to 1 s, deliberately conservatively; and the 50 ms figure is a persistence budget by its
own text and no part of this judgement.**

### Is it crossed? Both readings, and the classification

**By its literal subject, no — and this slice cannot cross it.** B1.3 changes no demographic commit: no
birth, no death, no seam, no batch and no cadence of either demographic rule. The code the trigger names
is byte-for-byte what Campaign A froze, so its regression condition is untouched, and ADR-0043's *second*
trigger — more than one non-empty **demographic** commit in a 30-day window — is untouched too: pairing
writes no demographic transition at all.

**By the conservative instrument, it is at the line and this slice is not what put it there.** Before
B1.3, three independent measurements of the whole shared boundary at the target scale were **714–934 ms**
(A6.5's five decade runs), **957 ms** (ADR-0044 §12.1) and 980.8–1,185.5 ms for the *shared* day boundary
A6.5 recorded. After B1.3 this slice measures **993–1,030 ms** on a running world and **1,326 ms** on a
fresh fixture with all three rules — while the rule's own annual window, warm, in the decade above is
**358–542 ms**. The crossing is therefore real at the conservative reading, it is **partly** pairing's (its
isolated 322 ms), and it is partly the fixture, the day and a cold first call.

**Classification: B — the trigger applies at the conservative reading and is crossed, and repository
doctrine already defines that as named debt rather than a blocker.** Exactly what is recorded:

1. **The debt is named, with its new shape.** ADR-0044 §12.1 wanted "a future unified `Person` mutation
   batch". B1.3 makes the annual window hold **three** publications rather than two — one canonical pair
   commit, one contiguous birth run, one contiguous death run — and it does **not** merge them, because
   merging them is a mechanism change that nothing in this slice is authorized to make.
2. **Its amortised weight is stated beside its worst case, and neither is hidden behind the other.** The
   annual boundary runs once per 360 model days = 8,640,000 ticks, which at twenty ticks a second is once
   per **five real days** of uptime, so a 1.3 s worst-case stall is about 3 µs per real second — 0.0003% of
   server-thread time — while the eleven other boundaries of the year are unchanged and the day-to-day cost
   of the rule is nothing at all. A stall that costs a second and a third every five days is recorded as a
   stall, not amortised into a claim that it is free.
3. **Nothing is optimized and no policy is moved to make the number smaller.** No rate was lowered, no
   cadence lengthened, no kinship check weakened, no settlement pool narrowed and no target scale reduced
   — a performance reading is not evidence that a social parameter is wrong, and B1.1's own reproduction
   above is what says the rule is the researched one.
4. **The slice freezes, and B1.4 stays next** — §15 and §16 are the social findings that earn it, and the
   debt's own reopening condition ("the first world that reaches a size where the shared boundary's stall
   matters") is not met by a stall this size at this cadence. The smallest fix are already known and are
   named in §19: one publication per window instead of three.

## 14. A century of the production composition: descendants pair, and co-residence does not

Real composition — the founding policy's hundred dated founders, Pairing V1, Fertility V1, Mortality V1,
no operator pair formation — run to year 100 on several deterministic seeds. `desc` counts pairs in which
both partners are living *and* both were born after the world began.

| run | year | living | identities | pairs | live | desc | formed by B1 | fertility-eligible | co-resident | **of the formed, co-resident** | widowed | unpaired adults | facts | pair facts |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| seed 1 | 25 | 150 | 192 | 42 | 35 | 18 | 1 | 15 | 8 | **7** | 12 | 58 | 134 | 0 |
| seed 1 | 50 | 151 | 235 | 84 | 54 | 26 | 14 | 10 | 0 | **9** | 4 | 78 | 219 | 0 |
| seed 1 | 75 | 92 | 238 | 146 | 76 | 22 | 22 | 1 | 1 | **1** | 12 | 33 | 284 | 0 |
| seed 1 | 100 | 23 | 240 | 217 | 80 | **5** | 5 | 0 | 2 | **2** | 4 | 9 | 357 | 0 |
| seed 7 | 100 | 13 | 208 | 195 | 62 | **1** | 1 | 0 | 1 | **1** | 2 | 9 | 303 | 0 |
| seed 20260929 | 100 | 19 | 236 | 217 | 87 | **2** | 2 | 0 | 0 | **0** | 8 | 7 | 353 | 0 |
| **control, no pairing rule (seed 1)** | 25 | 128 | 169 | 41 | **17** | 0 | 0 | 0 | 1 | **0** | 8 | 78 | 110 | 0 |
| **control** | 50 | 90 | 169 | 79 | **17** | 0 | 0 | 0 | 0 | **0** | 1 | 87 | 148 | 0 |
| **control** | 100 | 1 | 169 | 168 | **17** | 0 | 0 | 0 | 0 | **0** | 1 | 1 | 237 | 0 |

Per century: 63 pairs formed on seed 1, 45 on seed 7 and 70 on seed 20260929, against **zero facts about
relationships in every run** (checked at every boundary). The whole history is births and deaths — 357,
303 and 353 facts at year 100 — and not one of them is a relationship.

**What this shows, precisely.** Without a rule the pair set never grows past the founding cohort's 17 and
the last of them dies out — the control's `live` column falls 17 → 17 → 17 → 17 while its living
population falls to one. With the rule, every seed ends the century holding living pairs **whose partners
were both born after the world began**: descendants pair with other descendants. Some of those pairs also
produce descendants when they happen to satisfy Fertility V1's separate conditions, which is the second half
of the acceptance criterion and it is met in every seed.

**What this does not show, and must not be reported as showing.** No equilibrium: every run peaks in the
middle of the century and declines after it. The century ends small on purpose — the model still has no
second-generation household mechanism, and co-residency is the binding constraint: fertility-eligible pairs
fall to zero while live pairs stay in the dozens.

**The co-residence number, measured as "newly formed pairs that share a household".** Seed 1: **7** at year
25, **9** at year 50, **1** at year 75 and **2** at year 100, against 80 live pairs — and on the other two
seeds it reaches 0 by year 75. So most pairs this rule forms are cross-household, a handful are not, and
the number falls away late in the century exactly as B1.1 predicted. **Relationship continuity is what this
slice restores. Co-residential reproductive continuity is B2's, and nothing here moves a person to make
the curve prettier.**

## 15. The lifetime-pair limitation, visible and deliberate

A canonical link outlives its partner, and this model cannot say that a pair has **ended**. So a survivor
remains canonically paired, is not available, and stays that way for the rest of their life. There is **no
`if the partner is dead, treat them as free` branch in this rule and there must never be one**: it would
destroy the only trace of the first relationship.

The consequence is in the table above and is not hidden: the `widowed` column grows, and those people are
permanently unavailable to this rule. ADR-0051 §3 decided the ontology; ADR-0052 preserved it; **B1.4 is
where it changes**, and B1.4 exists for no other reason.

**This section records the state before that change, and B1.4 delivered it.**
[ADR-0054](0054-relationship-lifecycle.md) is the decision and its B1.4.2 section the implementation: the
link now ends with the death that causes it, the survivor is available at the next annual boundary through
this same rule and rate, and §20 below is the re-validation that kept the rate.

## 16. What is not written

* **No history.** A pair forms, a draw fails, a person is passed over — none of it is a fact. `pair-facts`
  is asserted to be zero at every boundary of every long run. Whether a pair formation is ever a fact
  belongs beside the relationship-lifecycle question in B1.4. This is **temporary model scope, not a
  statement that relationships are historically meaningless.**
* **No household and no settlement is written.** No movement, no merge, no creation, no requirement that
  the two share one. That is B2's, and this rule having no household write is asserted.
* **No identity is allocated and no person is created.** A pair allocates nothing.
* **No demographic seam.** `DemographicSeam` carries births and deaths
  ([ADR-0038](0038-demographic-seam.md)); a pairing is neither, and a second seam for relationships would be
  the generalized infrastructure this era forbids. The rule commits through the relationship transaction
  directly, which is what that transaction was built for.
* **No state.** Not a cooldown, not a last-attempt, not a candidate list, not a counter, not a refusal
  reason. Every piece of state the rule appears to have is derived from the world, which is what makes a
  restart harmless: there is no half-written pairing state for a crash to leave behind. The report
  (`Evaluation`) is computed on demand, used by tests and diagnostics, and **not persisted**.

## 17. Where it sits in the tick

`pairing` is registered **after household consumption and before fertility**, and mortality stays last
exactly as Campaign A froze it. The order decides exactly one thing: this rule commits its own batch inside
its own tick rather than through the seam's end-of-tick drain, so pairing first means a pair formed at a
shared boundary is visible to fertility thirty days earlier than it otherwise would be. Mortality must not
run before the births it could refuse, so it stays last. The chain is now
`household-consumption → pairing → fertility → mortality`; only the relative order is meaningful, it is
validated at construction, and the ordering is asserted in `PairingV1CompositionTest`, in
`LifeStageTest` and in the server's own command test — the three places Campaign A repeatedly caught stale
"production subsystems" fixtures.

## 18. As built

* `simulation/src/main/java/com/citystates/simulation/person/PairingV1Policy.java` — every constant and the
  eligibility predicate, with the reasoning beside each.
* `simulation/src/main/java/com/citystates/simulation/person/PairingSubsystem.java` — the one-pass
  matcher, the settlement grouping, the addressed draw and the single call to `establishSpousesBatch`. It
  mutates no person, no household, no settlement, no count and no history.
* `simulation/src/test/java/com/citystates/simulation/person/PairingV1Test.java` — the policy: age
  boundaries, unknown age, biology in both orders, the settlement pool, the already-paired and the
  dead-spouse case, self, the dead, the whole four-generation kinship table including first cousins,
  symmetry over every pair in a fixture, unknown genealogy, one chance per window, the draw's address.
* `simulation/src/test/java/com/citystates/simulation/person/PairingV1CompositionTest.java` — cadence,
  the boundary, zero history/household/identity writes, ordering, and a restart beside the boundary.
* `simulation/src/test/java/com/citystates/simulation/person/PairingAfterEndingTest.java` (B1.4.3) — the
  lifecycle and the rule together: repeat-pair eligibility, refusal while paired or dead, a same-boundary
  death that cannot re-pair in its own window but can at the next annual boundary, a migrated schema-23
  widow whose undated end stays undated, and a 120-year restart compared document-for-document.
* `simulation/src/performanceTest/.../MeasurePairingRateTest.java` — the calibration sweep of §11,
  re-run as §20's re-validation with the lifecycle registered.
* `simulation/src/performanceTest/.../MeasurePairingPolicyCostTest.java` — §12 and §13, and §20's
  lifecycle-shaped window and shared boundary.
* `simulation/src/performanceTest/.../MeasurePairingContinuityTest.java` — §14, with a control arm running
  the same seeds with no pairing rule, now on the B1.4.2 lifecycle, and `MeasurePairingCostTest` retained
  from B1.2 as the mechanism's own record. `PairingResearch.java` (B1.1's harness-only hypothesis) is
  **deleted**: the policy is the rule now, and a second copy of it would be the A4.6 composition-drift
  defect with a different name.

**No schema change.** `canonicalSpouse` already persists, no new field was added, and no migration was
registered — which is asserted by the suite rather than claimed here.

## 19. Open questions this record deliberately leaves

1. **Relationship lifecycle** (B1.4): whether a pair can end, whether a widow may pair again, and whether
   any of it is a fact. **Answered**: the end is [ADR-0054](0054-relationship-lifecycle.md)'s state, built
   by B1.4.2, and the answer to the second half is §20 below — a widow pairs again through this same rule
   and rate, and there is still no relationship fact.
2. **Co-residence** (B2): the rule that moves people under one roof, which §14 shows is what actually
   gates reproduction. Still open and still B2's; §20 re-measures it.
3. **The rate under pressure**: 5% is a baseline to be modified by the social conditions Campaign C adds,
   not a target to be preserved. §20 re-confirms it as the baseline, and names the same reopen trigger.
4. **Pair identity beyond one pair per life**: §9's address depends on one-pair-a-life semantics and stops
   being available the moment a person may pair twice. **Answered in the form it was asked**: a person may
   now hold several pairs in a life, and the address survives because a person still forms at most one pair
   per boundary, so `(boundary, lower id)` still names each decision once ([ADR-0054](0054-relationship-lifecycle.md) §10).
5. **The annual boundary's three publications** (§13): a unified `Person` mutation batch is the named fix
   ADR-0044 §12.1 asked for, and this slice left it where it was. It is not a prerequisite for B1.4, and it
   becomes one only when a world reaches a size where a stall of this size, once every five real days,
   matters. §20 re-measures the boundary on a lifecycle-shaped world and leaves it where it was.

## 20. B1.4.3: the rate, re-validated on a world where a pair can end

**The question, and the answer.** B1.3 selected 50 in 1,000 against a world in which nothing removed a
canonical spouse link: a survivor kept a link to a dead partner and was **permanently unavailable**, so the
candidate pool shrank with every death (§15 measured the stranding). B1.4.2 then built the transition — a
death clears the link and archives one `EndedPair` inside the death's own commit — and the widowed return to
this rule's pool through the rule as written. **Is 50 still the right baseline? Yes: re-measured on the
production lifecycle, it is, and no production code changed in this slice.**

**How it was re-run.** `MeasurePairingRateTest`, the instrument that selected the rate, now drives the
registered composition — the founding policy's hundred founders, household consumption, the rule at the
production subsystem's own order and cadence **with the hazard stated rather than copied**, Fertility V1,
Mortality V1 and the lifecycle — at the same three candidates, three deterministic seeds, 150 annual
boundaries each. One pair episode is one current link or one ended record; every person's lifetime pair
count is asserted at every boundary to be the ended records about them plus their current pair, and the
run fails on a mismatch, a same-boundary end-and-reform, a stale link or a relationship fact.

**The candidates at year 100, seed 1** (three seeds in the harness output; the shape is the same in all):

| rate | living | current pairs | ended | episodes ever | rule-formed | descendant current | people 2+ | max lifetime | repeat median |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 20/1,000 | 10 | 1 | 47 | 48 | 31 | **1** | 3 | 2 | 12.0 y |
| **50/1,000** | **23** | **6** | **91** | **97** | **80** | **6** | **25** | **3** | **5.0 y** |
| 100/1,000 | 32 | 9 | 120 | 129 | 112 | 9 | 46 | **6** | 5.0 y |

**Why 50 and not 20 or 100.**

- **2% still fails the criterion §11 named.** By year 100 a single live pair remains in one seed and none
  in the other two; that one remaining pair happens to be descendant-descendant, and the other two seeds
  hold no descendant pair at all. One pair in one seed is not continuity, and its century still ends at
  the cliff.
- **5% is still the lowest candidate that keeps descendant pairs alive to year 100**: 6 / 1 / 3 current
  pairs whose partners were both born after the world began, and 51 / 28 / 49 descendant-descendant
  episodes ever formed across the three seeds. The pool is now genuinely reusable — 25 / 14 / 30 people
  ever hold a second-or-later pair — and the maximum remains **three** lifetime pairs.
- **10% is larger in every column and shows the first pathological shape**: one seed reaches a **sixth**
  lifetime pair and 46 of its 258 identities hold two or more. It is not selected for the same reason as
  in §11 — it wins figures the criterion does not ask about.
- **The population curve is essentially B1.3's**, which is the "corrected availability, not a retune"
  reading: seed 1 living at 25 / 50 / 75 / 100 years is 149 / 151 / 92 / 23 against B1.3's 150 / 151 / 92 /
  23 (§14), a difference of one person at year 25. What moved is the number of **episodes** — 97 ever
  formed, 80 of them by this rule, where the same seed's century formed 63 pairs under the old ontology —
  because a freed survivor can be paired again.
- **Nothing about repeat pairing is special-cased.** A second pair uses the same predicate and the same
  addressed draw as a first; its waits are the rule's own outcome, not a cooldown's. At 50/1,000 a survivor
  re-pairs within 3 years in 37 / 21 / 17% of cases and within 5 years in 56 / 43 / 40%, median 5.0 / 8.0 /
  6.5 years — slow enough to be room for a future modifier. First pair waits are the same character: within
  5 years in 23–30% of cases, median 9–15 years.
- **No equilibrium is claimed and none is shown.** Every rate peaks mid-century and empties by year 150 in
  a closed world, exactly as Campaign A's mortality alone would leave it.
- **The household limitation is unchanged and now quantified per rate**: at year 100, current pairs sharing
  a household are 2 / 1 / 1 of 6 / 1 / 3 and Fertility-V1-eligible pairs are 0 / 0 / 0 (at year 75, 1 / 1 / 0
  and 1 / 1 / 0). Co-residence is B2's, and **no rate was raised to compensate for it**.
- **A control arm** runs the same world, clock and lifecycle with the pairing rule left out: one living
  person at year 100 and no current pair after year 75, which is Campaign A's cliff with the ended store
  accumulating on the way down.

**Target scale, and the delta.** `MeasurePairingPolicyCostTest` re-ran one annual window on a
lifecycle-shaped million-identity state — every second current pair of the fixture archived as an undated
record, which leaves 300,000 eligible people of whom 95,322 carry ended history. The window cost **538 ms
and 624 ms in two recorded runs** (202 MiB both times), committing 6,620 pairs from 133,333 candidates;
the static fixture measured **701 ms and 626 ms (194 MiB)** with 4,648 commits **in the same runs**, so
the lifecycle changes the pool and the commit batch without changing the window's envelope — the shaped
window is not the slower of the two in either run. The shared boundary with all three rules was
**1,524–1,637 ms** on the shaped state against **1,331–1,345 ms** on the static reader of the same runs —
the accepted debt, roughly 0.2–0.3 s larger because the pool and the batch are larger, and still the same
shape. Eligibility never reads the ended store: the store is a load and memory cost (~72 B/record,
B1.4.2's measurement), not a per-window tax.

**What would reopen it.** The same thing §11 named: a real modifier (Campaign C's scarcity, crowding,
culture or health) that can only reduce a formation rate, or a measured failure of one of the criteria
above. The constant, the cadence, the pool, the matcher, the kinship rule, the draw address and the
subsystem order are exactly B1.3's.
