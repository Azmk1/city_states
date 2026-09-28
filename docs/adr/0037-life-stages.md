# ADR-0037: A life stage is a reading of an age, and childhood is the only dependency

Date: 2026-09-28
Status: accepted (Roadmap II / Campaign A / A2; implemented)

## Context

[ADR-0016](0016-temporal-identity.md) gave a person an optional `birthAt` and made a lifetime a
subtraction; [ADR-0036](0036-human-time.md) turned that lifetime into completed days and years and
deliberately said nothing about what any age *means*: "Infancy, childhood, adolescence, adulthood,
elderhood, dependency, reproductive age, working age, maturity, retirement and age-based mortality are
all deliberately absent and belong to the slices that need them — chiefly `Roadmap II / Campaign A` A2,
whose subject is exactly that." This is that slice.

Campaign A's subject is the demographic turn, and everything it will build needs to be able to say *who
a rule is about*. A fertility rule (A4) asks whether two people are old enough. A mortality rule (A5)
asks how long somebody has lived. Household provisioning (Campaign C) may ask who is dependent. Each of
those is a producer or a consumer of one shared, coarse idea of a life stage, and the audit this slice
started with found that the repository has **no** idea of one at all: there is not one `age >=`, `isAdult`
or `dependent` threshold in production code or in a test, and the only age arithmetic in the whole model
is `HumanTime`'s. So the danger here is not a competing policy that exists; it is the one that would be
born the moment each future rule compares an age itself.

Three smaller questions come with it, and each has an obvious cheap answer that is the wrong one. Whether
a stage should be *stored*, so a rule would not have to recompute it. What an unknown birth means for a
stage. And what "dependency" means — Roadmap II says only that it "should likewise be derived rather than
stored", which leaves open whether an elder is dependent, and a careless reading of "dependency" as
"needs care" would silently classify every old person as one.

## Decision

**A person's life stage is a coarse function of their age, derived on demand and stored nowhere; the model
has exactly three stages, one exact boundary pair, and one narrow meaning of age dependency.**

1. **Three stages, one explicit boundary pair, and the boundaries are City States model thresholds.**
   `LifeStage` is `CHILD`, `ADULT`, `ELDER`, with `ADULTHOOD_YEARS = 16` and `ELDERHOOD_YEARS = 60` on
   completed years. They are **not** claims of universal biological, legal or historical truth and are not
   a policy any culture owns: they are the smallest round, whole-year convention this model can defend
   while the three words still mean what they say. They are deliberately *not* the numbers of legal
   majority or of state pension age, because those import a legal or a retirement meaning this slice
   explicitly refuses (points 5 and 6). The boundaries are exact in the same way A1's are: one tick before
   the sixteenth birthday is `CHILD` and the birthday itself is `ADULT`.

2. **A stage is derived from the one age path, and there is no other way to get one.**
   `Persons.lifeStageAt(id, at)` is `ageAt(id, at).map(LifeStage::at)`, and `WorldSimulation.lifeStageAt`
   / `lifeStageOf` are the same query at a supplied or current tick. The path is
   `birthAt → lifetimeAt → HumanTime.Age → LifeStage` and nothing else: a caller holds a birth tick, asks
   for an age, and reads a policy. No domain subtracts a birth from a tick to decide who is a child, so
   two adulthoods cannot drift apart, and `LifeStage.at` is the only place the numbers 16 and 60 appear in
   the model.

3. **A stage is descriptive, and it is not a permission.** Nothing about `ADULT` says a person may
   reproduce, marry, work, fight, own, govern, learn, be healthy, be strong, be independent, retire or
   die, and no future rule may read adult-hood off this type as an eligibility flag. Those are separate
   policies that the slices owning fertility (A4), mortality (A5), work (Campaign D), transport (Campaign
   E), ownership (Campaign F) and construction (Campaign G) will each state for themselves, reading an age
   or a stage and applying **their own** threshold. This type exists so that they can agree on a *word*,
   not so that they can inherit a rule.

4. **Dependency is exactly one thing: not having reached demographic adulthood.** `LifeStage.CHILD` is the
   model's only age-dependent stage, and `Persons.isAgeDependentAt` / `WorldSimulation.isAgeDependent`
   derive it from the stage rather than from a second threshold. **An elder is not dependent**, and this
   record settles the ambiguity rather than letting code guess it: old age and dependency are not
   synonyms, the model has no health, disability, sickness, poverty or care system that could make an
   elder dependent, and classifying every old person as one would be an assumption no slice has earned.
   If a later campaign wants need, care or provision to make somebody dependent, that campaign owns the
   meaning and records the decision — this slice models none of them.

5. **An unknown birth has no stage, and it is never `CHILD`.** `lifeStageAt` returns `Optional.empty()`,
   which is structurally distinct from `Optional.of(CHILD)` and from `Optional.of(Boolean.TRUE)` for
   dependency, exactly as A1 keeps `Optional.empty()` distinct from an age of zero. A stage is never
   inferred from a household, an occupation, a parent link, a spouse, creation order, a settlement, a name
   or the current tick: none of those is a birth. An unknown birth is a permanent, structural state, and
   the operator line prints `unknown` with no stage clause rather than inventing one.

6. **A time before a known birth is refused, and it is not an unknown stage.** `lifeStageAt` reaches
   `ageAt`, which refuses a query preceding a known birth with `IllegalArgumentException` before it
   subtracts. That distinction is kept, not blurred: **empty means information is absent** (no birth was
   ever recorded) while **a refusal means known information contradicts the requested time** (a birth is
   recorded, and the question is before it). Clamping the person to `CHILD`, or reporting `unknown` for a
   contradiction, would each destroy one of the two.

7. **Nothing is persisted, and the schema does not move.** The stage and the dependency are functions of a
   stored birth tick and a clock that already exists, so neither is written, and `SimulationData` is
   unchanged at schema v20. A save and a reload at the same tick return the identical stage; a save and a
   reload after the clock moved return whatever stage the new canonical time implies. There is deliberately
   no `dependent` flag, no next-birthday field and no stage column, because each would be a second copy of
   a fact that can disagree with the clock.

8. **There is no stage-transition subsystem, and this is a design commitment rather than an omission.**
   Nothing ticks people, no cadence makes anybody older or an adult, no birthday or transition is queued,
   no age bucket or stage index exists, and no stage is cached. Crossing `CHILD → ADULT` or
   `ADULT → ELDER` rewrites no person, dirties no persisted state because of a stage, records no historical
   fact, changes no projection and schedules no work: a million people growing older does not schedule a
   million transitions, because there is no transition — only a different answer to the same query at a
   later tick. A person's stage is a query, so the cost stays a lookup and two comparisons at any
   population size, and the registered subsystem set is still exactly the five that existed before this
   slice.

9. **A dead person still has a stage at any past tick, and no death field was added for it.** The stage is
   a function of a birth and a requested time, not of being alive now, so `lifeStageAt(id, at)` answers for
   a dead person exactly as it did while they lived, from the birth time that death preserves. There is
   deliberately no stage-at-death, cached final age or death-specific stage field; the tick somebody died
   at is already in the `PersonDied` fact, as it was.

10. **The operator surface gained one clause and no command.** `person info` already printed the derived
    age beside the stored ticks ([ADR-0036](0036-human-time.md) point 11); it now prints the derived stage
    in the same parenthesis, because the stage is the same age read by the one policy. An unknown birth
    still prints `elapsed lifetime: unknown` with **no age and no stage**, so the honest line stays honest.
    No new command exists for stages, because a stage is a diagnostic and not an operation.

## Consequences

- **Every later life rule reads one word and one age.** A fertility threshold, a mortality curve, a
  provisioning rule and an operator display now agree on who is a child, and changing that agreement is
  one edit in one file — which changes no persisted record, because nothing derived here is stored, and
  needs no migration.
- **The audit that preceded this decision found nothing to migrate and no second policy to unify.** No
  production rule compared an age: the day/year divisions in the routine, construction, food-production,
  consumption and drift subsystems are cadences measured in the clock's own days, not life stages, and the
  only age-shaped code in the model is `HumanTime`. So A2 routes nothing through the new policy and
  changes no Roadmap I behaviour — it adds a reading where none existed.
- **The measurement is the one already on record, and no new one was taken.** Life stages add two integer
  comparisons to a query path already measured in tens of nanoseconds
  ([PERFORMANCE.md](../PERFORMANCE.md#measured-temporal-identity-is-one-subtraction)), and the property
  that would fail if this became a system — advancing a large population through thousands of ticks leaves
  every person the *same object* and appends no fact — is already asserted and is extended to the
  boundaries here. A benchmark of two comparisons would be noise presented as evidence, so none was taken.
- **The interpretation can change without a migration, and the numbers are deliberately few.** A different
  adulthood, a fourth stage, a culture-specific boundary or a second dependency each becomes a change to
  this file's constants and to nothing stored — and each is a *feature* that earns its own decision, not a
  shortcut taken now. Configurability is deliberately absent: one deterministic policy is enough for this
  era, and a policy switch without a caller is infrastructure the repository's scope discipline refuses.
- **What is deliberately deferred.** Fertility and reproductive age (A4), mortality risk and lifespan
  (A5), education, marriage, occupation eligibility, labour participation, legal or military status,
  retirement, leadership, health, strength and every other behavioural meaning of an age are `NOT
  AUTHORIZED` here and belong to the campaigns that own them. A stage is a name for a part of a life; what
  may happen in that part is decided elsewhere.
