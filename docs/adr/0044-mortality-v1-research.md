# ADR-0044: Mortality V1 is a background hazard over every living person, and it cannot be written until death is batched

Status: accepted (R&D by A5.1 — the architectural decisions are made and the slice is frozen at `188b3b1`; **no mortality policy is implemented and no mortality subsystem is registered**). The batch this record made a prerequisite of is [ADR-0045](0045-batched-canonical-death.md). **Amended 2026-09-28 by A5.3, which added the one constant §3 left unwritten — see [§11](#11-amendment-the-unknown-age-constant); no other decision here changed.** **This record governs the policy as built — see [§12](#12-a53-as-built).**

## Context

Campaign A has one half of generational turnover. Fertility V1 ([ADR-0043](0043-fertility-v1-policy.md))
lets a world add people; nothing lets it lose them, so a world with fertility and without mortality can
only grow. A5 owns the missing half.

A5.1 is research. It is not allowed to implement a policy, register a subsystem, or let anything die
on its own, and this record therefore decides shapes and prices mechanisms rather than freezing rates.
The three things it had to establish are what death means in this world today, what a mortality rule
is allowed to mean, and what it would cost.

**What the canonical death transaction is today, recorded before it is designed against.** This is
current truth, and nothing in A5.1 changed any of it:

- `WorldSimulation.recordLogicalDeath(PersonId)` calls `Persons.markDead`, applies a `-1` to the
  person's settlement through `applyLivingPopulationChanges`, and appends exactly one
  `PersonDied(context.time(), died)`. Those three steps are the whole transaction and they are
  atomic in the sense that matters: the fact is appended only if the identity commit succeeded.
- **What changes on the person** is `alive = true → false` and `projectionActive → false`. `die()`
  retains the id, name, settlement, **all kinship**, birth time, location, last occupation and
  recorded biological classification. **Death is not deletion, and nothing else about a person
  changes.**
- **Household membership does not change.** A dead person stays in `Household.members`, and the
  household package contains no liveness check at all. The collection is a historical affiliation
  rather than a current roster, and the one place it matters already handles it: household
  consumption asks `HouseholdConsumptionSubsystem.livingMembers`, so a dead member consumes nothing.
  A5.1 records this and changes nothing; Campaign C's consequence work is where a dead member's
  continued presence becomes someone's problem.
- **The canonical spouse link is not cleared.** It is kinship, retained like parent links. A future
  relationship system can distinguish a historical spouse from a current living pairing; a mortality
  rule has no business doing that, and doing it here would destroy a fact.
- **`PersonDied` carries no cause and no killer.** It is a time and a retained person. There is no
  cause field, no cause enum, and nothing in the transaction that could hold one.
- **A repeated death is a no-op, not an error.** `die()` returns the same record for a dead person,
  `markDead` returns empty, and `recordLogicalDeath` returns `false` having written nothing — no
  second fact, no second decrement. Through the seam this is a `DemographicOutcome.Refused` whose
  reason is the transaction's own message. **An unknown person is the one case that throws**, and
  the seam converts that `IllegalArgumentException` into a refusal.
- Save and restart preserve all of it: liveness, the fact, the settlement count, and the retained
  record are all in the snapshot, and the load-time population reconciliation recomputes the count
  from the identities beside it.

Two callers exist: the operator command at `SimulationCommands`, and the A3 seam's commit loop. No
subsystem calls it, and the world says so in the method's own javadoc.

## The decision

### 1. Mortality V1 records no cause, and this is a decision rather than an omission

**`PersonDied` gains nothing. Mortality V1 writes no cause of death, and the absence is permanent
until a system that actually knows a cause writes one.**

The rule's reason for selecting somebody and the human's historical reason for dying are different
facts. A background hazard abstracts over illness, infection, accident, frailty, congenital
complications and environmental exposure — none of which this model simulates. A 74-year-old selected
by an age-rising hazard has **not** been established to have died of old age; age is an **input to
risk**, and a policy that recorded it as a cause would be reporting its own arithmetic as a finding
about a person.

So the options were weighed and C was chosen over the alternatives for a specific reason:

- **A (no ontology at all)** is what ships in V1, and it is not a gap: a mechanism that knows only
  *that* a person died is a truthful mechanism.
- **B (optional cause, added when known)** is the shape that keeps a known-cause system possible
  later, and it costs nothing to leave the door open — the fact is a record, and adding a field to it
  is a schema change a later slice earns, not a shape A5.1 has to guess now.
- **C (mechanism classification)** is available to the *rule* without being persisted. A future
  `MortalityV1Policy` may name what it is doing — `BACKGROUND_MORTALITY` — in its ephemeral
  diagnostics, and the name is constrained: it must describe the **rule's** act, never the person's
  fate. `OLD_AGE`, `DISEASE`, `NATURAL_CAUSES` and `STARVATION` are all forbidden names, and the
  first because a rising age hazard is not evidence of a cause and the rest because each names a
  system that does not exist.

**What Mortality V1 does not own**, and must never quietly take over: starvation, disease and
epidemics, combat, murder, childbirth mortality, accidents, exposure, predation, disaster. Each of
those is a system that will eventually produce canonical deaths itself, and a background rule that
recorded those causes would make a future system unable to express them. Background mortality is the
residual, not the explanation.

### 2. The candidate is one living person

Unlike fertility, whose candidate is a pair, mortality is **inherently individual**: there is no
relationship to establish, no household to share, and no counterparty. So the candidate is one living
`Person`, read in creation order from `persons().all()`.

**No cohort, no age bucket, no life-stage grouping, no settlement-first pass, and no index.** The
measured reason is in §8: a full read pass is 50 ms at a million identities, which once per window is
not a hot path, and a persistent index would be a second structure to maintain on every birth and
every death.

### 3. An unknown age gets its own hazard rather than immunity

**Direction B: a person whose birth the model does not know receives one separate, age-independent
background hazard. Their age is never invented, inferred, or estimated.**

Direction A was rejected on a specific and unpleasant consequence: every identity an operator command
creates has no stored birth time, so Direction A would make the entire long-lived development world
and every operator-founded settlement **immortal**, silently, forever. A world that claims to be a
living civilization should not contain a class of people who cannot die; and a rule that cannot kill
them would report a stable population that is stable only because of a gap in the data.

The consequence of Direction B is real and is recorded rather than smoothed over: **an unknown-age
person faces a lower risk than a known-age infant**, because an age-dependent curve cannot be evaluated
for them and the fallback is a low flat rate. That is a known wrongness in the right direction —
under-mortality rather than invented mortality — and it is the correct trade while A6 owns coherent
starting populations. It also disappears on its own: every person born through the A4 transaction
carries a birth time, so an unknown age is a property of *how a person came to exist*, not of the
person.

Age is never inferred from household role, spouse status, parenthood, occupation, creation order,
name, or biological classification.

> **Amended 2026-09-28 by A5.3.** This section decided the *direction* and the *bound* and left the
> number unwritten, which A5.3 could not implement from. The constant is now **8,000 parts per million
> per year**, chosen by a measured sensitivity characterization whose reasoning and figures are in
> [§11 — Amendment: the unknown-age constant](#11-amendment-the-unknown-age-constant). The reasoning
> above is unchanged and still the reason the number is as high as it is and no higher.

### 4. The hazard is six coarse bands, and one of them exists because the measurement demanded it

**Mortality owns its own age bands. They are not `LifeStage`'s, and they are not 16 and 60 because
A2 happens to use those numbers.** A2's `CHILD`/`ADULT`/`ELDER` are descriptive readings of an age and
`ELDER` is **not** a mortality authority: reading it as one would make "old" a rule rather than a
description, and would import a boundary this model has not earned for deaths.

| band | completed age | annual hazard, parts per million | what it is |
| --- | ---: | ---: | --- |
| 1 | 0 | 12,000 | **early life** — the region the measurement forced into existence |
| 2 | 1–14 | 1,500 | childhood |
| 3 | 15–44 | 4,000 | reproductive and working adulthood |
| 4 | 45–59 | 20,000 | later adulthood |
| 5 | 60–74 | 90,000 | old age |
| 6 | 75+ | 250,000 | advanced age, and rising steeply |

Every number is a **City States baseline model parameter**. None is drawn from demographic literature,
none may be reported as an observed human mortality rate, and the whole table is a starting point that
a later slice may re-measure rather than a claim about people.

**Six bands, because that is the smallest shape that produced a defensible curve and the measurement
is the reason, not taste** (20,000 synthetic people, 95 years, the production addressed draw):

| candidate | survive to 1 | 15 | 45 | 60 | 75 | 90 | mean age at death | deaths under 1 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| flat 10,000/yr | 0.991 | 0.862 | 0.640 | 0.549 | 0.470 | 0.404 | 39.5 | 186 |
| bands, **no** early-life region | **1.000** | 0.980 | 0.872 | 0.641 | 0.157 | 0.004 | 59.1 | **0** |
| **bands + early-life region** | **0.988** | **0.968** | **0.861** | **0.633** | **0.155** | **0.004** | **58.4** | **244** |
| bands, higher childhood | 0.988 | 0.947 | 0.843 | 0.620 | 0.152 | 0.004 | 57.3 | 244 |
| rising curve, 10 bands | 0.988 | 0.975 | 0.894 | 0.741 | 0.293 | 0.015 | 64.7 | 244 |

Three findings, each of which decided something:

- **A flat hazard is wrong in the most visible way possible**: it kills a quarter of everyone before
  15 and leaves 40% alive at 90, because a constant risk has no age in it at all.
- **Bands without an early-life region produce literally zero deaths under one** — not "few", none.
  A first mortality rule that focuses on the old would make childhood a deathless zone, which is
  structurally wrong for a grounded human-life simulator however much the exact rate is deferred. This
  is why band 1 exists, and it exists because the measurement showed its absence, not because anyone
  imported a historical infant mortality rate.
- **The bands are doing real work**: doubling the childhood band moves survival to 5 from 0.983 to
  0.977. A 10-band rising curve produces a similar shape with four more parameters and boundaries that
  have no meaning a reader can hold, so the six bands win on explainability at equal honesty.

The curve is deliberately coarse: it produces rising late-life risk, non-zero early-life risk, and
does not slaughter reproductive-age adults, which is what A4 needs in order to function. It is not a
life table and does not claim to be one.

### 5. Biological sex is not a mortality input

**V1 is sex-neutral.** The coarse classification A4.3 added exists so a pair's compatibility could be
established, not so risk could be modelled, and using it would mean inferring reproductive or
constitutional risk from a field whose entire purpose was to avoid claiming more than the model knows.
A rule that made women die earlier for reasons it cannot name would be the same error as recording
`OLD_AGE`. An unnamed person, an `INTERSEX` person and a person of unknown classification can all die
identically, and liveness is never coupled to metadata a death does not require.

Nor is food, health, disease, occupation, settlement or household status a modifier. Each of those is
a real causal model that does not exist, and each would be a fake precision imported through the back
door — the coupling Campaign C will own when consequences exist.

### 6. Cadence: 30 logical days, for a reason that has nothing to do with symmetry

It is tempting to match fertility's window for tidiness. The reason to match it is sharper, and it is
about **what hazards a cadence can express at all**.

A window of length *W* days can only express an annual hazard of at least `1/W`, because a
probability is drawn once per window and anything smaller rounds to zero:

| cadence | smallest expressible annual hazard | consequence |
| ---: | ---: | --- |
| yearly | 100% | unusable — nothing below certain death exists |
| 90 days | 33% | cannot express childhood or adult risk at all |
| **30 days** | **8.3%** | expressible from infancy upward |
| 7 days | 1.4% | finer than the model deserves, and 4× the population pass |

Age-based risk changes over **years**, not days, so a coarse cadence is right on the phenomenon's own
terms; and 30 days is the coarsest cadence that can still express the whole curve above. The boundary
tick participates in the draw address exactly as fertility's does, so a world restarted at a different
clock reaches a different decision deterministically, and the number of opportunities a person is
offered per year is **12**, which is a parameter a reader can hold.

The cost that cadence implies is measured in §8 and is 50 ms at the capacity target: cheap enough that
the discovery pass needs no index and no incremental scheme.

### 7. The draw is addressed by the person, the window and the seed — and by nothing else

`draw(1_000_000, MORTALITY_STREAM, windowTick, personId)` at the window boundary, in parts per million
so a small rate needs no floating point. A **dedicated stream**, so a second question about the same
person in the same window is a different question. **No death ordinal, no traversal index, no
consumption from a mutable cursor**: walking the population forwards and backwards, or in a different
order, produces the same decision for the same person, because nothing in the address moved. Forward
and reverse traversal are a required test rather than a comment, for the same reason they are one in
fertility: it is the only way to catch an address that leaked a position.

### 8. What a mortality window costs, and why death must be batched before a policy exists

Measured 2026-09-28 on the committed identity-scale fixture (80% of identities living), production
`recordLogicalDeath`, no batching, no policy.

**Candidate discovery** — a walk of every identity reading liveness and completed age, allocating
nothing and building no map:

| identities | living | pass | per 1,000 identities |
| ---: | ---: | ---: | ---: |
| 10,000 | 8,000 | 2.0 ms | 0.196 ms |
| 100,000 | 80,000 | 4.8 ms | 0.048 ms |
| 1,000,000 | 800,000 | **50.4 ms** | 0.050 ms |

**This is the answer to the indexing question, and it is a clear no.** 50 ms once per thirty logical
days is not a hot path. A second persistent structure — an age index, a life-stage bucket, anything —
would be maintained on every birth and every death forever to save 50 ms that nobody pays twice.

**The commit** — the same harness, timing whole windows:

| identities | 1 death | 10 deaths | 100 deaths | 1,000 deaths |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 4.5 ms | 27.3 ms | 133 ms | 783 ms |
| 100,000 | 19.5 ms | 318 ms | 2,622 ms | **19,827 ms** |
| 1,000,000 | 150 ms | 1,997 ms | **19,074 ms** | **≈198,000 ms (3.3 min)** |

**The per-death cost is flat in k — about 0.2 ms, 20 ms and 190 ms at the three sizes — so the window
is linear in the number of deaths, with a constant large enough to be the whole problem.** It is not
O(k × N) in the way birth was, because `Persons.replace` rebuilds an n-person structure per death but
the constant is a list copy rather than a three-collection rebuild; the shape is the same and the
magnitude is what matters. A4.1's finding was that births were quadratic **and** that a window of them
was a hundred thousand; A4.5's finding was that the constant was the whole cost. Death repeats both.

**Why the volume is the deciding number, not the per-death cost.** A mortality policy does not
occasionally kill one person. A4 measured **398 births per 30-day window at a million identities**,
and a mortality curve with a mean age at death of 58 applies to a world of that size, so a
hundred-death window is a scale a living civilization already reaches — that is all the volume
argument needs, and it does not depend on the population being stationary or on deaths and births
balancing, which Campaign A has not established. At the measured 190 ms per death, a hundred deaths
in one window is a **19-second stall on the server thread**, and a thousand is over three minutes. Not
one plausible policy is shippable on this mechanism, and the cadence cannot save it: making the window
rarer makes each window's stall identical and the total cost identical.

**So the batch is a prerequisite, not an optimisation, and the trigger is the volume rather than a
threshold.** A4.5's batch was built because births were measured to be quadratic; this one is needed
because deaths are measured to be a hundred to a thousand per window at the capacity target. The
mechanism is the same shape as A4.5's and should be the same shape of solution: one rule, two entry
shapes, staged records and facts, one rebuild of each owning collection per window — with the
additional care that a **refused** death must consume no identity and no count, which is what keeps
`Settlement.population` equal to the living identities when a window contains a proposal that has
already been killed.

**No snapshot representation work is authorised by this record.** The 190 ms constant is a property of
copying immutable state per death, and a batched commit removes the *k*, not the per-window rebuild.
Reopening the representation remains the named future trigger it was in ADR-0043, unchanged.

### 9. Fertility and mortality in the same window: mortality runs second, and the reason is a refusal

Both rules will be due on the same 30-day boundary, both evaluate against the **same pre-commit
state**, and the seam drains proposals only after every subsystem has run. So neither rule can observe
the other's write, and the window is a coarse interval rather than an instant — the honest reading of
a 30-day bucket is "this happened sometime in these thirty days", not "these two things happened in
this order".

The order still decides one thing, and it decides it by **refusal**: `birthPerson` refuses a dead
parent. So:

- **mortality first** → the death commits, and the birth in the same window is **refused** because a
  parent is now dead. A child is silently lost to a tie-break.
- **mortality second** → the birth commits while the parent is alive, and the death commits after. The
  child is born to a parent who dies in the same window.

**Recommendation: register mortality after fertility.** The second order is the one whose failure mode
is a true statement rather than a lost birth — a coarse interval in which a child was born and a
parent died is coherent, while a birth silently refused by a sibling subsystem's ordering is not
something an operator or a reader can diagnose. The limitation is stated rather than solved: a person
can become a parent and die in the same window, which V1 accepts because it has no pregnancy model,
and which a pregnancy or event-time model will have to revisit with evidence.

**No event-time scheduler is authorised.** The window is a bucket; making it a timeline is a different
and much larger model, and nothing measured here needs it.

### 10. Policy decides; only the canonical transaction mutates

A mortality rule decides *that somebody should die* and proposes a `DemographicTransition.Death`. It
never touches `alive`, `deadAt`, a settlement count, a household, a spouse link, a parent link or the
history. `recordLogicalDeath` remains the only writer, exactly as `birthPerson` is for fertility — and
this is the law that becomes load-bearing for the first time on a **removal**, which is worth stating
plainly: a mistake in a rule that adds people leaves a child nobody claimed, while a mistake in a rule
that removes them destroys a record the model is built to keep.

A failed draw, an ineligible person, an evaluation itself and a refused proposal each write **no
history at all**. Only a committed death appends the canonical `PersonDied`, and that fact is the only
thing a mortality window ever leaves behind. No `MortalityChecked`, no `DeathRiskRolled`, no
`AlmostDied`, no `OldAgeDeath`.

### 11. This is background mortality, or it is not a mortality policy

The rule's entire content is "this person was alive, and background risk at their age selected them".
It models no disease, no health state, no injury, no scarcity, no war and no accident, and it must not
begin to: a background hazard that grew a disease model would stop being a residual and start
competing with the systems that will own those causes. **A5.1 did not become a health system, and the
falsification pass is what confirms it.**

## What this slice deliberately does not do

- **No mortality policy, no subsystem, no autonomous death.** Nothing in this repository can kill a
  person without an operator command, and that is still true after this record.
- **No batched death commit.** It is specified as the next slice and not built.
- **No cause field, no cause enum, no schema change.** A schema change is not authorised by a research
  record, and a known-cause system has to earn the ontology.
- **No pregnancy, no widowhood, no household dissolution, no remarriage.** A dead spouse stays a
  spouse; what that means for a household is Campaign B's and Campaign C's subject, not mortality's.
- **No age bands borrowed from `LifeStage`, no index, no cohort query, no age bucket.**
- **No freezing of the hazard numbers as policy.** They are baseline model parameters chosen to avoid
  a nonsensical world. If a future slice needs a target the repository does not have, it must say so
  rather than invent authority.

## Consequences

- **A5 decomposes in a specific order, decided by evidence rather than by preference**: a batched
  canonical death commit must exist before a mortality policy, because a hundred deaths in a window at
  the capacity target is a nineteen-second stall and every plausible policy produces a hundred.
- **The development world gains nothing observable from this slice**, and that is the correct outcome:
  every identity `person create` and `person cohort` makes has no birth time, so under §3 they fall
  into the unknown-age hazard rather than the age curve, and A6 still owns coherent starting
  populations. Fabricating ages into a long-lived save to make a rule look busy is exactly the
  theatre this repository refuses.
- **Age is now a risk input in two rules and a cause in none**, which is the smallest coherent position
  available while no system knows a cause.
- **The unknown-age fallback is a visible compromise**, stated in §3, that disappears as worlds are
  born rather than founded.

## What Campaign A still owes

- **A5.2 — batched canonical death commit**, the measured prerequisite: one rule, two entry shapes,
  staged records and facts, one rebuild per owning collection per window, a refusal consuming no
  identity and no count.
- **A5.3 — Mortality V1 policy**, on the shapes decided here, with its own measured calibration sweep
  in the same spirit as A4.6's, and its own boundary tests including forward/reverse traversal.
- **A6 — coherent starting populations**, which is what retires the unknown-age fallback and is the
  only thing that can make a mortality policy observable in a live world.

## 11. Amendment: the unknown-age constant

**Added 2026-09-28, by A5.3. Nothing above this line is edited by it.**

§3 committed to a separate age-independent hazard for a person the model cannot date, rejected the
alternative that would leave every operator-created identity immortal, and bounded the answer — "lower
risk than a known-age infant" — **without writing the number.** A5.3 could not implement the policy from
that, and the honest move was to report the gap rather than fill it with a plausible-looking constant:
three candidates satisfy the stated bound, and picking one by taste would have put a number into
production, and into every world's future, that nothing had ever measured.

So the candidates were measured instead, on the question that can actually be answered. **The question
is not "what is the right rate for an undated person"** — the model does not know how old any of them
are, and no rate can be right about an unknown. The question is narrower: **does the fallback visibly
do anything?**

| candidate | measured deaths/1,000/yr | derived median life | alive at 30y | alive at 95y | deaths per 30-day window at a fully undated 1M | deaths/year in the 184-living development world |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,500 ppm | 1.38 | 503 y | 0.957 | 0.869 | 125 | 0.25 — one every 3.9 years |
| 4,000 ppm | 3.31 | 209 y | 0.890 | 0.685 | 333 | 0.61 — one every 1.6 years |
| **8,000 ppm** | **5.55** | **125 y** | **0.792** | **0.473** | **666** | **1.02 — one every year** |

20,000 synthetic people, 95 years, the production addressed draw, the same 30-day boundary the policy
will use, and the same whole-parts per-window division (`annual / 12`) the known-age curve was measured
at — so every effective rate is slightly under its nominal figure, and production must divide the same
way to reproduce the table. "Derived median life" is `0.693 / p` rather than a simulated median, because
a 95-year run cannot measure a lifetime longer than the run itself and a simulated figure would be
censored by the harness rather than reported. The development world is the long-lived
`world-coverage` save, in which **every identity is undated** — so it is not an illustration of this
number, it is the population the number is really about.

**The decision: 8,000 parts per million per year**, on two grounds and not on taste.

- **The lower two candidates reject Direction A in everything but its name.** ADR-0044 §3 refused to
  make the operator-created world immortal, and a 1,500 ppm fallback gives every undated person a
  median life of **503 years** against a frozen known-age mean age at death of **58.4** — undated
  people outliving dated people by a factor of nine, and 87% of an undated cohort still alive at 95.
  The population still has a death in it; the world would not show a reader one for four years at a
  time. 4,000 ppm is better (209 years, one every 1.6 years) and fails for the same reason.
- **8,000 is the highest value the record's own constraint permits**, and "highest permitted" is a
  selection rule that makes no claim about the person at all. §3 bounded the answer by the known-age
  infant band of 12,000 ppm; the fallback exists to be a visible background risk rather than immunity,
  so within that bound the correct end of the range is the one nearest the bound. This is deliberately
  *not* justified by calling an undated person an average adult — **the model does not know that, and
  nothing here infers it.** The reasoning is entirely about the rule's behaviour on a population whose
  ages it lacks.

**Cost does not discriminate, and was checked rather than assumed.** At the capacity target, a fully
undated population of a million loses 666 people per 30-day window at 8,000 ppm, against 125 at
1,500. A5.2 measured a batched commit of 368 ms for 500 deaths and 213 ms for 1,000, so the spread
between the three candidates is one people rebuild either way and none of them is a reason to pick a
lower rate. The choice is made on visibility, which is the property §3 actually argued for.

**What this amendment does not do.** It adds one constant. It does not reopen the six bands, the
cadence, the draw address, the fertility-before-mortality order, the absence of a cause, sex
neutrality, or the decision to keep age out of the history — all of which stand as written above, and
all of which A5.3 implements as they are. It also does not make an undated person's risk *correct*:
a 125-year median life is not a claim that an undated person lives to 125, because the model does not
know how old they are, and the figure is a property of the rule rather than a prediction about anybody.

## 12. A5.3 as built

Every decision above is implemented as written. This section is what the implementation turned out to
be, and the four places where the code and the research are worth reading side by side.

**The policy surface is one constants-only class.** `MortalityV1Policy` holds the cadence, the six
bands, the fallback, the stream and the denominator, and exposes exactly three decisions:
`bandFor(Optional<Long>)`, `annualHazardPpm(Band)` and `perWindowHazardPpm(Person, Optional<Long>)`.
Nothing is persisted, nothing is configurable, and a private constructor throws — the class is a
surface, not a thing. A test reflects over its fields and asserts every one is `static`, because a
policy that could hold state is a policy that could be half-initialised by a crash.

**The production table is measured, not transcribed.** The survival harness reads the band table out
of the policy through two package-private accessors that hand back copies, and then asserts that the
production policy selects **exactly the same people in exactly the same windows** as the researched
candidate C — same death list, same ages, same order, with no tolerance anywhere in the comparison. A
harness holding its own copy of six numbers would have looked identical and proved nothing: it would
keep reporting a beautiful curve for a policy that had moved. The reproduced figures are the frozen
ones: survival 0.988 / 0.983 / 0.968 / 0.861 / 0.633 / 0.155 / 0.004 at ages 1 / 5 / 15 / 45 / 60 /
75 / 90, mean age at death 58.4, median 62.0, and 244 deaths under one.

**One band-edge off-by-one, caught by the test that walks the edges.** `bandFor` walks the edges
*downward* from the last, so the open-ended band is reached before the one below it can claim the age.
Walking upward hands every old person to the band under the last edge and makes 75+ unreachable. The
implementation was written the other way first and the boundary test found it. It is a two-character
bug with a whole mortality band inside it.

**The rule reads three fields of a person.** `alive()`, `id()` and `birthAt()` — nothing else. Not the
name, not the biological classification, not the household, spouse, children or occupation, not the
settlement's food, resources or capacity, and not `LifeStage`. That is checkable by reading the two
classes rather than by trusting a comment, and it is the strongest available statement of what
"background mortality" means here: the residual, not the explanation.

### What the measurements decided

| | |
| --- | --- |
| **A zero-death window is not a thing that happens at scale** | at 10,000 identities a window commits **17** deaths and at a million **1,451**. A quiet window there is not rare, it is arithmetically unreachable, so the honest answer to "what does a zero-death window cost" is that the question only has a referent at a size where a window is quiet — measured at 200 identities, where evaluate is 0.0 ms with and without a commit and the commit is the entire difference |
| **The commit is the boundary, not the draws** | at a million identities: scan 7.7 ms, classification 32.1 ms, addressed draws 87.0 ms, the production evaluate 133.5 ms, the A5.2 commit **341.4 ms**, whole tick **434.5 ms**. Per-identity cost is flat at ~0.4 µs across 10k / 100k / 1M, so the rule is linear and there is nothing in the traversal to fix |
| **One observed redundancy, deliberately left** | the subsystem looks up the band for its census and then asks the policy for the hazard of the same person, which looks the band up again. It is a second branch and an array index against a 32 ms classification phase, and the repository's law is that nothing is restructured for performance without a measurement that says so. It is recorded here rather than fixed |
| **A shared boundary now does two whole-people rebuilds, and the birth one is the larger** | at a million identities a boundary carrying both rules commits 1,453 births and 1,451 deaths, and costs **957 ms** against 372 ms for mortality alone. The 585 ms difference is the birth batch, not the death batch. This is the finding that changes the A4.6 snapshot-debt decision, and it is [§12.1](#121-the-snapshot-debt-decision) |

Every figure is a City States baseline model parameter measured on a synthetic world. None is an
observed human mortality rate and none is evidence about any real population.

### 12.1 The snapshot-debt decision

A4.6 declared the per-window whole-people rebuild **acceptable debt with a named trigger**, on the
grounds that one rebuild every 30 days was a fair price for a simple, auditable commit. A5.3 measured
the boundary that debt now pays for, and the answer is **B: it is a named trigger for a future
unified `Person` mutation batch, and not a blocker.**

- **Not A.** Two rebuilds per 30 days was the cheap case. It is not: at a million identities the
  shared boundary is 957 ms on the server thread, against a 50 ms tick budget at 20 TPS. Amortised
  over the 36,000 real seconds between windows that is nothing at all — twelve hundredths of a
  microsecond per second — and the amortised figure is exactly the one that must not be quoted, because
  it hides a stall of nearly a second in a single tick.
- **Not C.** It is not a blocker. No world in this repository is near a million identities; the stall
  is bounded, happens once per ten real hours, and is recovered by the next tick. Nothing is
  incorrect, nothing is unbounded, and no documented promise is broken.
- **B, and what it costs to say precisely.** A shared boundary is now **two** contiguous
  `Person`-mutating runs, and the seam keeps mixed ordering by design ([ADR-0038](0038-demographic-seam.md)),
  so merging them is a real change to A3, A4.5 and A5.2 semantics and is **not** authorised here. The
  trigger is a measured fact rather than a worry: the first world that reaches a size where the shared
  boundary's stall matters should reopen this, and the measurement to take is already in
  `MeasureMortalityWindowCostTest`.

**What A5.3 does not claim.** It does not claim births and deaths balance, and nothing in the model
makes them: the two rules are independently parameterised, the fixture that measures them at a
million identities is a synthetic identity population rather than a demography, and the 1,453 births
against 1,451 deaths in the table above is a coincidence of two hazards that were never tuned to each
other. Equilibrium is a question for a later campaign, if it is ever a question at all.

## See also
- [ADR-0018](0018-logical-death.md) — the logical death contract this record reads.
- [ADR-0035](0035-demographic-authority.md) — the population invariant a batched death must preserve.
- [ADR-0038](0038-demographic-seam.md) — propose-and-commit, and the proposal-order semantics §9 relies on.
- [ADR-0042](0042-batched-canonical-birth.md) — the batched commit A5.2 will mirror.
- [ADR-0043](0043-fertility-v1-policy.md) — fertility V1, the sibling rule on the same boundary.
- [ADR-0045](0045-batched-canonical-death.md) — the batched canonical death commit this record made a
  prerequisite of, and the one A5.3's policy proposes into.
