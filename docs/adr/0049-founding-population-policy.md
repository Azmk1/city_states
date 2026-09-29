# ADR-0049: A world begins with a hundred dated people, and the beginning is one indivisible write

Status: accepted (A6.4 — implemented, tested, and the only automatic caller of
[ADR-0047](0047-batched-founding-commit.md)'s founding transaction). It is the last slice Roadmap II /
Campaign A planned; [§12](#12-the-campaign-a-exit-gate-evaluated) evaluates that campaign's gate on
evidence and does **not** find it fully met.

## Context

Three slices built the way to begin a world and none of them began one.
[ADR-0046](0046-founding-population-research.md) decided what a founder *is* and measured what a
population would do, [ADR-0047](0047-batched-founding-commit.md) built the transaction that commits a
whole founding population, and [ADR-0048](0048-fresh-world-bootstrap.md) made a genuinely new world
distinguishable from a legacy one and gave it an epoch and a settlement. Nothing called any of it: a
fresh City States world still started with a settlement, nobody, and a demographic loop that had
nothing to act on.

This slice is the population, the single automatic caller, and the one thing A6.3 explicitly left
untested — the startup path on a real server.

## 1. One hundred founders, chosen from a measured set

`FoundingPolicy.FOUNDER_COUNT` is 100. The candidates ADR-0046 retained were built by the *production*
policy and run through the *production* fertility and mortality rules, 16 seeds each
(`MeasureFoundingPopulationPolicyTest`). Living population · eligible pairs:

| founders | year 0 | year 10 | year 25 | year 50 | peak | seeds over the settlement's own capacity |
| ---: | --- | --- | --- | --- | ---: | --- |
| 50 | 50 · 8 | 63 · 6.3 | 68 · 0.9 | 46 | 79 | 0 / 16 |
| **100** | **100 · 17** | **128 · 12.8** | **136 · 2.5** | **92** | **148** | **0 / 16** |
| 200 | 200 · 35 | 258 · 26.8 | 279 · 5.1 | 190 | 305 | **16 / 16** |

**Two hundred is excluded by capacity, not by taste.** A settlement is created with
`Settlement.INITIAL_CAPACITY` (200) and the subsistence drift moves it within `MAX_CAPACITY` (500); two
hundred founders reach about 305 living in *every* seed, so such a world spends its whole early life
above the number its own food term is computed from. One hundred peaks at 148 — inside the founding
capacity, with room for the growth the loop then produces.

**Fifty is excluded on robustness.** It is a working world, but its eligible pairs fall to 0.9 by year
twenty-five against this size's 2.5, so one unlucky window is the difference between a world that grows
and one that does not — and Campaign A exists to *observe* turnover rather than to hope for it.

**One hundred is also the size ADR-0046 measured**, so the whole generational table in the research —
out to a century, and the point at which the founding pairs age out of the window — is about this world
rather than an interpolation of it.

**Century extinction is deliberately not a selection input** (it is 6/16, 4/16 and 1/16 for the three
sizes). A larger founding population buys more people, not more generations: the pairs reach zero at
about year forty-five at every size, because the fertility age window binds and density does not.

## 2. The age model: bands, spread in ticks, and no randomness at all

Six bands, A6.1's weights, with one change: the oldest band ends at eighty rather than at eighty-one,
because that is the age the epoch can hold (see §3).

| band (years) | weight | at 100 founders | what it is for |
| --- | ---: | ---: | --- |
| 0 – 1 | 8% | 8 | children, so the world is not a cohort of adults |
| 1 – 15 | 22% | 22 | children |
| 15 – 45 | 46% | 46 | the fertility window must have candidates at the first boundary |
| 45 – 60 | 12% | 12 | |
| 60 – 75 | 8% | 8 | mortality needs dated people old enough to be at risk |
| 75 – 80 | 4% | 4 | the oldest authorised life |

Counts are apportioned by **largest remainder**, so they sum to the population exactly at every size
and no founder is lost or invented in the rounding; the tie-break is the lower band. At one hundred the
weights divide evenly and no rounding happens at all.

Within a band, the members are placed at evenly spaced positions across the band's **whole width in
ticks** — the first on the lower edge, the last one step short of the upper one. That is what stops the
population moving through its age boundaries together, and it is why the spread is in ticks and not in
years: forty founders born on forty different New Years would still cross every completed-year boundary
in the same window. **No two founders share a `birthAt`**, and a test asserts it.

**No stream, no cursor and no address is involved.** Every field of every founder is a pure function of
their ordinal, so two fresh worlds of the same size are byte-identical and the comparison between sizes
is a comparison of *models* rather than of seeds. That is strictly stronger than seeding and costs
nothing.

## 3. The epoch contract, enforced rather than agreed

The oldest band ends at `FoundingPolicy.OLDEST_FOUNDER_AGE_YEARS` = 80, and **`FreshWorld` now takes
its own `MAX_FOUNDING_AGE_YEARS` from that constant** instead of restating it. The epoch
(974 whole 30-day windows = 701,280,000 ticks) is derived from the same number, so "this policy fits
inside this clock" is a property of one constant rather than an agreement between two. The derivation
itself does not move, and no migration touches a clock.

The oldest founder at one hundred is **78.75 years** (28,743 of the epoch's 29,200 days), so no founder
needs a birth before tick zero and no birth time is clamped. A plan that would need one is **refused**
rather than adjusted: `plan` throws if the epoch cannot hold the life it is being asked to state, which
is what makes a divergence between the two constants a loud failure instead of a small world.

## 4. Biology: known for everyone, and never inferred

Every founder is recorded with a coarse biological classification, **alternating by ordinal**. An
unpaired founder's classification is therefore a consequence of position rather than a free parameter,
the population balances exactly at an even size, and — because a band's members are consecutive
ordinals — any two consecutive founders are one of each.

**`INTERSEX` is not an outcome here, and that is a stated limitation rather than a claim.** The value is
representable and persists truthfully; what has never been decided is *how often* it occurs, and
ADR-0040 deliberately refused to invent that frequency. A founded world therefore contains no intersex
person — a property of this slice, not of the model.

## 5. Pairs: initial state, compatible by construction, and never a search

Eighty per cent of the reproductive-age founders — the people inside **Fertility V1's own window**,
16 ≤ completed age < 45, read through the same conversion the rule reads — begin in a canonical spouse
pair, rounded down to whole pairs: 17 pairs at one hundred founders.

The rule is the smallest one that cannot produce a pairing nobody would recognise. The eligible
founders are partitioned by classification, **each side is ordered by age** (ties by ordinal), and the
*i*-th of one side is paired with the *i*-th of the other. Corresponding positions in two age-ordered
lists is what keeps the age gap small without a single rule about age gaps; pairing input order without
sorting, or pairing the youngest of one side with the oldest of the other, is how a founding world ends
up systematically marrying sixteen to forty-four.

The measured result at one hundred founders: **17 pairs, every one of them one male and one female,
every gap one band step — 238 days, about 0.65 years.** The paired founders are the *younger* eligible
ones and the unpaired tail is older; that is stated rather than hidden, and it is a property of initial
state rather than a rule about who may reproduce — every unpaired founder is still an ordinary eligible
person, and Campaign B is what will pair them.

**This is not pair formation.** It runs once, over a population that did not exist a moment earlier. It
seeks no partner, weighs no preference, considers no kinship or age gap, dissolves nothing, and forms
nothing between people who already exist. A pair that dies is not replaced. And **the mechanism applies
no fertility check** — ADR-0047 owns that asymmetry, and this policy is the caller that chooses
compatible pairs rather than the transaction that refuses incompatible ones.

## 6. Households: four where four fit, and a pair always wins

Households are filled in one ascending pass over ordinals. A founder is placed in the household being
filled and a paired founder's partner is placed with them in the same step, so **a pair is never split
by a household boundary**; before placing a pair that would not fit, the household is closed and a new
one is started. Four is therefore a target and not an invariant: households are four where four fit,
three where a pair would otherwise be split, and the last one may be smaller. One hundred founders
produce 25 households.

**Membership means co-residence and nothing else.** No parent link is written, no sibling link is
implied, no dependence is asserted, and a founding household of four unrelated adults and a child is a
correct founding household. A test asserts that every pair shares one and that no founder is in two.

## 7. Nothing is named, parented, employed or recorded

| field | value | why |
| --- | --- | --- |
| human name | `Optional.empty()` | ADR-0041: an unnamed person is one the world has no name for, and no technical label is ever stored — no `Founder 1`, no generated fantasy name |
| parents | `List.of()` | unknown parentage, not absent parents: a parent link is a witnessed biological claim, and Campaign B owns constructing families |
| occupation | unchanged default | Campaign D owns labour; no farmer, hunter, elder or chief is invented to make the village look plausible |
| history | **none** | a founder is not a birth and a world's initial settlement is not an event. Immediately after beginning, history is empty, and the first fact is the first thing the simulation actually observed — a `PersonBorn` or a `PersonDied` |

The last row is the one that will be misread, so it is worth stating the positive form: a founded world's
history begins where its record begins, and a founder's biography *before* the world's first tick is
empty **because there is nothing to say**, not because something was dropped.

## 8. One beginning, on one call, with no flush inside it

`FreshWorld.begin(world, location)` is bootstrap **and** founding: the epoch, the settlement, and the
population, in that order, in one method. A6.3 delivered the first half; this slice adds the second and
makes the pair inseparable, which is the whole of the first-save boundary:

> For a genuinely new world, the epoch, the initial settlement and the founding population become one
> logical unit of startup, and the first save that records the world as existing happens after all
> three.

The reason is not tidiness. The discriminator is *whether a document exists* (ADR-0048), so a world
whose epoch and settlement were recorded and whose founders were not would be a world no later boot
would ever populate: it has begun, and it is empty forever. Making the two halves one call removes that
state from the set of things that can happen — no transaction manager, no rollback log, no second
operation a caller could compose wrongly.

**The save request is not new and its position is unchanged** (it was already after the bootstrap), but
what it now provably contains is different, and the startup path says so where it matters: there is no
`requestSave()` between the settlement and the founders, and a refusal from the founding transaction
aborts startup with nothing written.

| case | what happens |
| --- | --- |
| crash before the founding commit | nothing was persisted, the document is still absent, and the next boot re-runs the whole beginning and produces the identical world — a retry, not a second beginning |
| the founding commit refuses | startup aborts loudly, no save is requested, and the next boot retries the same deterministic operation |
| crash before the first flush finishes | no generation was committed, so the document is absent and the retry is identical; no duplicate people can exist because none of the previous in-memory state survived |
| the first flush commits | the document exists, so neither bootstrap nor founding runs again, on this boot or any later one |
| extinction, migration, an operator action | all leave the document in place. The empty-content case is not the activation condition, and `commitFounding` refuses a world that already holds anybody (ADR-0047) |

## 9. What the real server found: two boots, one document, and a defect

A6.3 left the file-existence half of the discriminator untested end to end, and this slice had to close
it. The in-game test server was booted three times and a **disposable dedicated-server universe** — its
own `--universe`, not the development world — four times, and the difference between the two harnesses
is the whole of the evidence.

**A genuinely new world, on a real dedicated server.** The first boot had no simulation document at all:

```
This world has never been simulated, so it begins at epoch tick 701280000: settlement 1 at
minecraft:overworld (784, 176), unnamed, hosting 100 founder(s) with recorded birth times and no names,
no parents and no history. The whole of it is written by the first flush, so that it is never begun again.
City States simulation started at tick 701280000 (data schema v23, 1 settlement(s), 100 person(s),
0 building(s), 25 household(s), 0 historical fact(s), 7 subsystem(s), seed=4857541737535792485,
persistent=true, population correction(s)=0, fresh bootstrap=true, ...)
Simulation file committed at tick 701280012 by promoting a prepared file (generation 1)
```

One settlement, created unnamed by the ordinary allocator, anchored at the level's own spawn point; one
hundred persons, in 25 households, with **no historical fact at all**; zero population corrections
because the count was never anywhere but on the identities; and generation 1 committed **after** the
founders existed, which is the first-save boundary visible in a log rather than argued in a review.

**The same document, read again — three times.** Every later boot logged no beginning, and the tabular
line is the whole of the discriminator:

```
City States simulation started at tick 701280014 (data schema v23, 1 settlement(s), 100 person(s),
0 building(s), 25 household(s), 0 historical fact(s), 7 subsystem(s), seed=4857541737535792485,
persistent=true, population correction(s)=0, fresh bootstrap=false, ...)
```

`fresh bootstrap=false` at the tick the previous boot committed, with the same hundred people and the
same twenty-five households — no second settlement, no second founding, no population correction — and
`/citystates status` over RCON on that world read `settlements: 1`, `people: 100`,
`households: 25 (0 with a home, 25 without, 100 member(s))`, `historical facts: 0`, and
`time: tick 701280030 (day 29220)`. The boots after that resumed at 701,280,047 and 701,286,000 with the
same counts, which is the exactly-once law observed rather than inferred. **This is the evidence A6.3
explicitly could not produce, and it is why the beginning is described here as one write**: a document
containing an epoch and a settlement and nobody would have been read back by exactly this path, and no
later boot could ever have populated it.

**The in-game test server is what found the defect**, and the dedicated-server run above is what
confirmed the fix — no unit test could have found it. The first flush of every genuinely new world was
failing with `NoSuchFileException`, so a fresh world was silently never recorded.

The cause is a consequence of ADR-0033's design meeting a brand-new world. The simulation file lives
under the world's own `data` directory, and the game creates a namespace's directory only when *its
own* saved-data storage writes there — which this design deliberately prevents, because the record is
kept clean and the persistence service owns the file. On a world that has never been simulated the
directory does not exist, and `Files.createTempFile` refuses a parent that is not there, before a byte
is written. The older design had hidden it: the game wrote the record and created the directory on the
way.

`SimulationPersistenceService` now ensures its own directory exists before every write, and the
invariant is pinned by a test that points the service at a path whose directory is absent
(`aWorldWhoseDataDirectoryDoesNotExistYetCanStillRecordItself`). That is a narrow reopening of a frozen
persistence surface, justified by the rule that permits one — a later subsystem proving the
implementation insufficient — and the evidence is a real server's log.

**What each harness could and could not show, stated rather than implied.** The in-game harness
generates a *new* universe on every run — three runs, three freshly generated worlds, each of which
began correctly — so it can only ever exercise the fresh half. The dedicated-server run exists for the
other half: because the world it boots is named on the command line rather than generated, the second,
third and fourth boots read the document the first one wrote, which is the only way this law is
observable end to end. The canonical development world was deliberately never used, and the core's own
`FreshWorldTest` and `FoundingCommitTest` still carry the law at the layer that owns it: a saved
founded world decodes to a document for which `isGenuinelyNew` is false
(`FreshWorldFoundingTest.aWorldThatHasBeenRecordedIsNeverFreshHoweverEmptyItIs`), and a restarted
world continues rather than beginning again
(`CampaignATurnoverTest.aRestartedWorldContinuesRatherThanBeginningAgain`). One quiet
caveat about the in-game harness: one of its three runs had `citystates:person_home_anchor_materialization`
fail with *the loaded workplace anchor did not resolve to a surface* — a physical-projection test in a
regenerated test world, untouched by this slice — while the other two passed all ten. That is why the
dedicated-server logs, not the gametest log, are the evidence quoted above.

## 10. The first tick is not a boundary, and producing the founders ticks nothing

ADR-0048 established that the epoch is a whole multiple of the 30-day window and that `tick()` advances
the clock *before* dispatching, so a fresh world's first processed tick is the epoch + 1. Because every
registered cadence divides the window, that holds for all seven registered subsystems and not only for
the two demographic ones.

The property this slice has to add is that **founding itself ticks nothing**: `begin` sets the clock and
writes people, and history is still empty immediately afterwards. A test asserts the arithmetic — the
clock is at the epoch after the beginning, `epoch + 1` after one tick with no fact and no change to the
population, and the first window boundary exactly one interval later — with the production subsystem list
registered.

So A6.4's answer to the question A6.3 handed it: **a founder receives a full 30-day window before its
first fertility or mortality opportunity, and the tick that created it is not an opportunity.**

## 11. Policy constants live in one place, and the mechanism holds none

`FoundingPolicy` owns the founder count, the bands, the weights, the household size and the paired
fraction, and builds one `Founding` request. It mutates no person, household, spouse link or count; it
reimplements no part of the transaction; and it is called from exactly one place. The epoch, the schema,
settlement naming and the two demographic hazards are **not** here — they belong to their existing
owners — and nothing here is persisted: a founded person afterwards carries no trace of having been
planned.

## 12. The Campaign A exit gate, evaluated

Campaign A's gate reads: *with no operator, no player and nothing loaded: a settlement's population
changes over simulated years, every change reaches the model as a `Person` transition through the
existing transactions, the compatibility count stays a projection of them, the same seed and the same
world produce the same lives in the same order, and a decade of unattended running at the target scale
stays inside the recorded budgets.*

| criterion | evidence | met? |
| --- | --- | --- |
| population changes over simulated years with no operator, no player, nothing loaded | `CampaignATurnoverTest`: a world begun by `FreshWorld.begin` and driven only by the production subsystems records an autonomous birth **and** an autonomous death inside 400 windows; its `WorldView` throws on any physical read | **MET** |
| every change is a `Person` transition through the existing transactions | the same test asserts identities: persons = founders + births, dead identity count = death facts, and no fact other than `PersonBorn`/`PersonDied` exists | **MET** |
| the compatibility count stays a projection of the identities | `livingPopulationOf` equals the stored count and `populationCorrections()` is empty on the founded path | **MET** |
| same seed and same world produce the same lives in the same order | `FoundingPolicyTest` (a plan is a pure function of size and epoch), `twoIdenticalSimulationRunsEncodeToIdenticalBytes`, and a reloaded world that ends byte-identical to an uninterrupted one | **MET** |
| a decade of unattended running **at the target scale** stays inside the recorded budgets | never run. The characterization reaches year 100 at 200 identities, not a decade at 10⁶; the recorded 10⁶ demographic boundary is **434.5 ms for mortality alone** and about 957 ms for the combined boundary A5.3 measured — a debt this campaign named and deliberately did not fix, and one for which no budget exists in [ROADMAP.md §9a](../ROADMAP.md#9a-the-target-scale-contract), whose budgets are persistence budgets | **NOT MET** |

**So Campaign A does not close here, and A6.4 does not pretend otherwise.** The unmet clause is scale
and cost, not behaviour: a world can now begin, live and turn over without an operator, which is what
this campaign exists to establish, and the thing that is missing is a *measurement of a decade at the
target scale*. Naming it as unmet is the point — the gate is a claim about observation, not a
formality to be waived because the slice that came last works.

The smallest evidence-earned next step is therefore **A6.5 — Campaign A Exit Gate Closure**: run a
decade of unattended simulated time at the target scale, report what it costs against the recorded
budgets, and either close the campaign or name the performance slice the measurement earns. Campaign B
does not start while an explicit Campaign A gate remains unmet.

## 13. What this slice does not do

- **No Campaign B.** No household formation, splitting or dissolution; no second-generation pairing; no
  kinship beyond the co-residence and spouse links the founding mechanism already stores.
- **No hazard or parameter tuning.** `FertilityV1Policy`, `MortalityV1Policy`, both windows and every
  hazard are untouched.
- **No settlement capacity change** and no change to how capacity is read. It is not enforced on a
  birth, and this slice did not make it so.
- **No new subsystem, no new cadence and no schema change** — the schema stays 23 and a founded person is
  an ordinary person, persisted and reloaded with no founder flag, ordinal or marker.
- **No generic initialization framework.** One operation with one caller, built on the two primitives
  ADR-0047 and ADR-0048 already own.
- **No attempt at the 957 ms snapshot debt**, which remains owned by its own trigger.

## See also

- [ADR-0046](0046-founding-population-research.md) — what a founder is, the age model and its determinism,
  and the study this slice's policies are the implementation of.
- [ADR-0047](0047-batched-founding-commit.md) — the transaction this slice calls, its plan-local
  references, and why it applies no fertility check.
- [ADR-0048](0048-fresh-world-bootstrap.md) — the epoch, the settlement, the discriminator and the first
  tick; this slice is the caller of its seam.
- [ADR-0033](0033-prepared-monolithic-persistence.md) — the prepared, atomic write whose directory this
  slice now creates.
- [ADR-0040](0040-reproductive-identity.md) — stored biology whose absence is unknown, and why an
  `INTERSEX` frequency was never invented.
- [ADR-0041](0041-name-and-identity-label-semantics.md) — an unknown name is a real state.
- [ADR-0043](0043-fertility-v1-policy.md) — the age window this policy selects pairs inside, and the
  spacing rule that makes a founding pair's children real.
- [ADR-0006](0006-world-history.md) — history records what was recorded, which is why a world's beginning
  writes nothing.
- [ROADMAP-II.md](../ROADMAP-II.md) — Campaign A's gate and what A6.5 remains.
