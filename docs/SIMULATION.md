# Simulation

What the model currently is, subsystem by subsystem. Everything on this page is **current** unless
labelled otherwise, and the reasoning for each decision is in the linked ADR rather than repeated
here.

For principles and status labels see [ARCHITECTURE.md](ARCHITECTURE.md). For what is deliberately
not built see [MATERIALIZATION.md](MATERIALIZATION.md).

## The shape

`WorldSimulation` owns a clock and an ordered list of subsystems. `tick()` advances the clock by
exactly one and calls only the subsystems whose declared cadence is due. It iterates nothing else:
no settlements, no people, no history, no world. That is the whole engine, and the reason a world
with a thousand settlements costs the same to tick as an empty one until a subsystem chooses
otherwise.

```java
public void tick() {
    context.setTime(context.time().advance());
    long currentTick = context.time().tick();
    for (Subsystem subsystem : subsystems) {
        if (currentTick % subsystem.intervalTicks() == 0L) {
            subsystem.tick(context);
        }
    }
}
```

`SimulationContext` is everything a subsystem may see: time, the read-only `WorldView` port,
`Settlements`, `Persons`, `WorldHistory`, and `SimulationRandom`. Subsystems receive it rather than reaching
for singletons, which is what makes "who can touch the world" answerable by reading one type.

Two ordering properties are load-bearing:

- **Cadence is absolute, not relative.** A subsystem declaring 24,000 runs on every multiple of
  24,000, so "midnight" is the same event for every settlement. A settlement founded at tick 1 has
  simply not seen one yet; it needs no timer of its own.
- **Subsystem order is registration order** and is therefore fixed and reproducible. Where two
  subsystems share a boundary, the registered order decides who moves first, and that is written
  down at the registration site in `ServerSimulation` rather than left to chance.

## The clock

`SimulationTime` is an immutable tick count. The core's only clock. It is deliberately not the game's
`worldGameTime`, which can jump when a player sleeps or runs `/time set` and is documented as
unusable for cadence. `SimulationTime.TICKS_PER_DAY` is 24,000 and is a world-model constant, not a
Minecraft constant, which is why it lives in the core.

A restored clock never repeats or skips: `restoreTick(t)` means the next processed tick is `t + 1`.

**The world epoch.** `SimulationTime` still refuses a negative tick, and a founder's life predates the
first tick the world processes — so a genuinely new world does not begin at zero. It begins at
`FreshWorld.EPOCH_TICKS`, **701,280,000**, which is derived rather than chosen: the smallest whole
number of 30-day demographic windows that contains the oldest founding age A6.1 authorised, computed
from `HumanTime.DAYS_PER_YEAR`, that age and fertility's own window constant. See
[ADR-0048](adr/0048-fresh-world-bootstrap.md).

**A restored clock never repeats or skips, and the epoch is the same rule from the other side.**
`restoreTick(t)` means the next processed tick is `t + 1`, and the epoch is a multiple of the window
both demographic rules dispatch on, so the first tick a fresh world runs is the boundary *plus one*:
**a fresh world's first tick is not a fertility, mortality or pairing opportunity**, and no subsystem
special-cases it. A recorder declaring the same cadence observes exactly what the three rules do.

**How a genuinely new world begins, and how it is told apart from an empty one.**
`SimulationData.fresh()` is tick `0`, the default seed and **five empty lists**, and it keeps meaning
"nothing has been recorded for this world yet" — it is also what a session that could not read its save
gets, and it must not move a clock. A world with a settlement and nobody in it is *by content*
identical to one that has never begun, and a migrated world carries the current schema version exactly
as a bootstrapped one does, so neither the contents nor the version can tell them apart. What can is
**whether this world has a simulation document at all**: `ServerSimulation` asks the world's own save
directory before it asks the storage, and `FreshWorld` bootstraps only when there is no document *and*
the loaded state is empty, current-schema and at tick zero. A bootstrapped world creates **one
settlement** through the ordinary allocator — with no name, no history and no people — anchored at the
level's own spawn position, and the first flush writes the document that makes the question answer no
forever after.

**A fresh world begins with its people, in the same operation, and nothing between them is written.**
`FreshWorld.begin` is that whole unit: the epoch, one unnamed settlement created by the ordinary
allocator, and one hundred dated founders committed through the ordinary founding transaction — with
**no save requested between the settlement and the people**. The reason is the discriminator above: a
world recorded holding an epoch and a settlement and nobody would be a world that has *begun*, and no
later boot would ever populate it, so the two halves are not separable on a path that can be
interrupted. Nothing about the beginning is an event — it writes **no history**, the settlement stays
unnamed, and a founder is not a birth ([ADR-0049](adr/0049-founding-population-policy.md)).

**The person an operator command creates has an unknown birth time, deliberately.** `PersonDraft` carries
a name, a settlement and a biological classification, and `Persons.createCohort` hard-codes
`Optional.empty()` for `birthAt`: a bulk insert that invented a plausible birth time would be
fabricating history under the cover of a convenience. The consequence is exact and it is the reason
neither autonomous rule can act on such a person — Fertility V1 refuses it as `AGE_UNKNOWN`, and
Mortality V1 gives it the [unknown-age fallback](PERFORMANCE.md#measured-a-mortality-window-and-what-it-costs)
rather than a life.

## Subsystems

Eight exist — the ones below, the daily `work-routine` described with the person it moves, the two
demographic rules `fertility` and `mortality`, described last because they are the only two that change
who is in the world, and `pairing`, described with them because it is the only one that changes **who is
a couple**.
Each is a deterministic function of state, seed and tick, and each declares its own cadence.

### The seam, and what is registered on it

A settlement's `population` is a compatibility projection of the persistent living identities that
belong to it: every operation that creates or kills a person moves the count inside the same commit,
the load recomputes it from the identities beside it, and no cadence moves it on its own
([ADR-0035](adr/0035-demographic-authority.md)). The legacy daily step that used to walk the count
towards subsistence capacity was retired in E4.3, so an unattended world's population is exactly its
identities. Subsistence capacity is still drifted (below), but it no longer bounds population: it
describes how many people the conditions could sustain, and nothing follows it into the count.

Ownership: `Settlement.withPopulation(...)` remains package-private and is reached only by the identity
commits and the load reconciliation; no public setter exists. The count cannot be moved without the
identities moving with it.

**A demographic rule reaches the world through `SimulationContext.demography()`** — a `DemographicSeam`
exposing the world as immutable records, the current time, one addressed draw and `propose`. It offers
no mutable collection, no history and no `WorldView`, so a rule written against it *cannot* move a
count, edit a person, touch a household or record a fact; that is a property of what it is handed
rather than a rule to remember. What it records is a `DemographicTransition` — a `Birth` carrying
exactly the birth transaction's arguments, or a `Death` carrying a person id — which changes nothingby itself: `WorldSimulation` drains the proposals its passes made at the end of the same tick and runs
each one through `birthPerson` or `recordLogicalDeath`, reporting `Committed` or `Refused` with the
transaction's own reason. A refusal is an outcome rather than a crash and leaves nothing behind, an
`IllegalStateException` from the population contract is not caught, and a rule that needs to see its
own refusals calls `commitDemographicTransitions` directly. **The drain does not run one proposal at a
time**: it batches each maximal contiguous run of births and each maximal contiguous run of deaths into
one commit, and a transition of the other type starts a new run — so proposal order is preserved
exactly while a window of the same kind of transition pays for one rebuild instead of *k*
([ADR-0042](adr/0042-batched-canonical-birth.md), [ADR-0045](adr/0045-batched-canonical-death.md)).
Randomness is
`draw(bound, stream, subjectId)` at the current tick — `SimulationRandom`'s existing address, so no
cursor exists to restart and the order a rule visits people in cannot reach a number.

**Two rules are registered on the seam, and there is no framework around them.** There is no
`DemographicSubsystem`, no coordinator, no rule registry, no policy DSL and no index: `fertility` and
`mortality` are ordinary subsystems with their own ids, their own `intervalTicks()` and their own places
in the boundary, and they reach the world through the seam like any other rules would. A world with no
candidate pair still does a full population pass every thirty days and decides nothing.

**The pairing rule is deliberately *not* registered on the seam.** `DemographicSeam` carries
*demographic identity transitions* — a birth, a death — and a pair is neither: it allocates no identity
and changes no population. Its outcome is relationship-shaped, so `pairing` commits through the
canonical relationship transaction directly ([ADR-0053](adr/0053-pairing-v1-policy.md)). A second seam
for relationships would be the generalized infrastructure this era forbids.

### `subsistence-drift` — every ten in-game days

Each settlement's capacity moves by at most one, in a direction chosen by the seeded draw, clamped
to `[0, 500]`. It is a placeholder for changing conditions until farming, resources, weather and
trade exist to give the number a cause, and it is deliberately not a model of any of them.

It changes **no population**: a capacity change is felt only because the existing daily rule moves
people towards the new number. It records **no history fact** — an ordinary fluctuation is state,
not an event worth remembering.

Its interval is a whole number of days, so drift lands on day boundaries and both subsystems agree
on when a day is. [ADR-0010](adr/0010-deterministic-randomness.md).

### `building-construction` — every in-game hour

Every unfinished building gains one unit of construction work. It is the only thing that moves
construction, and it reads nothing at all: no `WorldView`, no block, no clock, no draw. A building
declared now is finished in three in-game hours, in a chunk that nobody has ever been near.

The requirement is a fixed three units for every building, which is a placeholder with just enough
structure to be worth having, exactly like the capacity drift above. It records **no history fact**
— a building finishing is state, not an event worth remembering — and it moves **no projection
state**: the model may be finished long before any block is placed. [Construction](#construction)
below and [ADR-0012](adr/0012-logical-construction.md).

### `food-production` — every in-game day

Once per logical day, every settlement harvests a quantity of food and credits it to its own resource
ledger. This is the only system in the model that creates anything.

```
laborTerm    = 2 * livingLaborers          // LABORERS_PER_FOOD_UNIT
capacityTerm = 1 * subsistenceCapacity     // FOOD_UNITS_PER_CAPACITY
produced     = min(laborTerm, capacityTerm)
```

- **Both bounds bind.** Few workers means the settlement is labor-limited; abundant workers means its
  conditions limit it, so hiring past that point changes nothing. Both multipliers are named
  constants, whole numbers, and placeholders in the same family as `MAX_CAPACITY` — not a claim
  about agriculture.
- **Population is not an input.** The term is counted from persistent people holding the `laborer`
  occupation. A craftsman contributes zero, deliberately: the model has one productive role and no
  rule for what a craft produces.
- **A worker counts wherever they are.** `AT_WORK` is not required, nor is materialization, nor a
  loaded chunk. The daily routine is a location system, and the harvest must not depend on which
  subsystem ran first at a shared day boundary.
- **No randomness and no state.** No draw, no per-worker accumulator, no persisted timer. The pass is
  a function of the records and the tick, so two equal worlds stay equal and a restart neither
  replays nor skips a harvest. It records **no history fact**.
- **The pass is linear.** One walk of the people bucketing laborers by settlement, then one rebuild of
  the settlement collection for the whole day — 307 ms at 100,000 settlements. The obvious
  per-settlement loop was measured at 6.4 s and 10.6 GiB at 10,000, which is what earned the batch.
- **Something is consumed, after it.** This pass claims order 0 and
  [`household-consumption`](#household-consumption--every-in-game-day) claims order 1, so a day's
  harvest is available to eat that same day — enforced by the world refusing to start out of order,
  not by the order two names are written in.
  See [ADR-0023](adr/0023-food-production.md).

### `household-consumption` — every in-game day

Once per logical day, every household in a settlement claims food and the settlement's ledger pays
as much of that as it can afford. Runs after `food-production` on the same boundary.

```
householdDemand  = number of the household's members who are alive
settlementDemand = sum of householdDemand over the settlement's households
consumed         = min(settlementDemand, storedFood)
shortfall        = settlementDemand - consumed
```

- **One unit per living member per day.** An abstract logical unit: not a meal, a kilogram, a
  calorie, a ration or a day's real-world nutrition, and nothing can convert it into one. It means
  exactly that one living modeled household member contributes one unit of daily demand.
- **Membership and liveness are the whole criterion.** Not occupation, not location, not
  materialization, not age, not kinship role, not workplace. The same independence production has:
  an accounting outcome must not depend on a routine phase boundary or a physical projection.
- **A dead member demands nothing and stays a member.** Nothing here removes anybody from anything.
- **People in no household demand nothing — a stated limitation.** A settlement's demand is a
  **lower bound** on what its people need, and `/citystates resource info` says so. Household
  formation is a later task's decision to make deliberately.
- **The ledger is pooled at the settlement.** No household pantry, no private share, no ration, and
  nothing that distinguishes one household's portion from another's.
- **Scarcity is ordinary world state.** The affordable amount is computed before anything is
  requested, so the ledger is never asked for food it does not have, never goes negative, and an
  empty store simply consumes nothing — the pass still succeeds. This is why the strict overdraft
  refusal on `debitResource` is not used directly: a shortage is a fact about the world, and a bad
  request is not.
- **A shortfall does nothing.** No starvation counter, no hunger, no health effect, no mortality, no
  accumulated food debt, and **no history fact**. Population does not depend on food in either
  direction, and birth and death do not either.
- **One walk, one commit.** Demand is derived in a single pass over the world's households — the
  per-settlement scan is quadratic and easy to write by accident — and the affordable debits are
  applied in one `applyResourceChanges` commit: 15.4 ms at 10,000 settlements, against 6.5 s for
  the naive loop.
  See [ADR-0024](adr/0024-household-consumption.md).

#### How a shortage is divided

Once `consumable = min(totalDemand, available)` is known, the settlement's food is shared between its
households **in proportion to how many living members each has**:

```
base_i      = floor(demand_i * consumable / totalDemand)
remaining   = consumable - sum of base_i
```

and `remaining` single units go to the households with the largest
`demand_i * consumable mod totalDemand`, **ties broken on ascending `HouseholdId`**.

- **The units are accounted for exactly.** `sum(allocated) == consumable` — the food either went to
  households or stayed in the store — and every share satisfies `0 <= allocated <= demand`, so
  `sum(shortfall) == totalDemand - consumable`. The result record checks both in its own constructor,
  because an allocation one unit out would otherwise produce food that disagrees with itself.
- **Iteration order cannot decide who eats.** The households are sorted by id before the answer is
  assembled, and the ranking is a total order because it breaks its ties on id. The result is a
  function of the *set* of demands, so two worlds holding the same households in a different order
  get an equal allocation.
- **Arithmetic is exact or the allocation is refused.** No floating point, no saturation. The product
  `demand_i * consumable` is exact while `totalDemand <= floor(sqrt(Long.MAX_VALUE))`, and past that
  the allocation refuses rather than reaching for a different algorithm — a rule that changed its
  arithmetic at a threshold would give a different answer on a different JVM.
- **Nobody is prioritised.** No ration policy, no eligibility, no social order, and no household owns
  what it was given. Proportionality is a statement about *who absorbs a shortage*, not about who
  deserves food: under V0 every living person wants exactly one unit, so the rate is flat and the
  question is only who goes without.
- **A household with nobody in it is still listed**, owing nothing and receiving nothing. A zero
  demand has a zero remainder, so it cannot take a leftover unit either.
- **It is a value, not state.** `HouseholdFoodAllocation` is derived from canonical records, stores no
  total that can be derived from its own contents, and is not persisted. The query recomputes rather
  than remembering, because there is nothing to cache and nothing that can go stale.
  See [ADR-0025](adr/0025-household-food-allocation.md).

### A household remembers what it was given

The daily pass hands each household the result it already computed for that household — no second
allocation, so the number debited and the number remembered cannot disagree — and the household
records it as persistent state:

```
lastDay                  the most recent completed day: what it asked for, and what it received
consecutiveShortageDays  consecutive days on which it received less than it asked for
shortageEpisode          the demand and the allocation summed over those same days
```

All three are whole units. `shortfall`, `episodeShortfall` and the `FULL` / `PARTIAL` / `NONE` reading
are **derived**, never stored, because each is recomputable from the integers and a stored copy is a
second thing that can disagree. There is no percentage, no floating point and no severity label
anywhere in the record. The rule is:

```
demand > 0 and allocated < demand   ->  streak + 1, episode accumulates today
demand > 0 and allocated == demand  ->  streak = 0, episode ends
demand == 0                         ->  streak = 0, episode ends
```

A `PARTIAL` day and a `NONE` day both extend the streak; their severity stays readable from the
stored pair, which is what the streak deliberately does not compress. A household with no living
members is **not** starving, so a zero-demand day clears the streak and the episode rather than
extending them — the rule most likely to be "fixed" by accident. An episode that ends is **not
kept**: this is the current unresolved episode, not a history of them.

The episode stores the demand *and* the allocation rather than their difference, because "ten units
short" is not a severity: a household of two receiving one a day and a household of twenty receiving
nineteen are both ten short, and they are not the same event. A shortfall could not tell a later
system whether depth or duration matters without the underlying totals, which are not recoverable
from it.

A household loaded from a save file written before this state existed is **unobserved** until its
first daily pass, and nothing is inferred from the current store: twenty food today is not evidence
about yesterday. Zero is never used as a stand-in for absence, because zero is a real observation —
it is what a household with no living members records.

A shortage running in a household that predates the *episode* is a third case, and the streak is
what tells it apart from the two above: a nonzero streak with no episode totals is a real shortage
whose **cumulative depth is not known**, and it stays that way until a day ends the episode. The
known streak and last day are kept rather than zeroed, because a household that has been short for
nine days is still short for nine days; only a fact about its depth is missing.

**Nothing follows from this record.** It is a memory of food-security *experience*, kept so the
decision about what a shortage means can be made against a number rather than a guess. No rule reads
it: a household at `NONE` for a hundred consecutive days — 100/0 over the episode — is alive, employed
and counted, which is unrealistic and deliberate. The accounting is complete; the consequence is the
next decision ([ADR-0026](adr/0026-household-food-security.md),
[ADR-0027](adr/0027-shortage-episodes.md)).

### A settlement sees its own shortage

The household records are summed into a settlement-level view, `SettlementFoodStress`, computed on
demand and persisted nowhere ([ADR-0028](adr/0028-settlement-food-stress.md)). It answers the
question one household's record cannot: whether a shortage is isolated — one household, briefly — or
widespread and sustained — most households, deep into an episode. It carries how many households are
short, how many living people live in them, what the households asked for and received on their most
recent day, the longest active streak, and the short households' episode depth split into known and
unknown.

Three rules carry the semantics, and each is stated because each is load-bearing:

- **Currently short** is exactly "in an active shortage episode" — one question, not a second copy
  of the household rule. A household with no observation, zero demand, or a fully supplied last day
  is not short, and a household short in a pre-episode save still is, because its streak is truthful
  even where its depth is not.
- **Affected people** are the *living members of short households* — not people who personally went
  without. The allocation has never decided which member of a household eats, so the view may not
  imply it.
- **No famine label, no score, no whole-settlement episode ratio.** The episode ratio exists only
  over the households whose depth is known, and says so; a mixed settlement's true depth is bigger
  than any total by an amount nobody recorded, and a number with a hole must not print as whole.

Nothing follows from the view either: no death, no birth, no fact, no migration, no unrest. It is
the measurement a famine decision would need, and the decision has not been made.

### A settlement sees how much of itself is represented

Before any famine, health, mortality, fertility or migration decision is assigned to a shortage, the
model states the other mismatch it has been carrying since populations and people were built: the
settlement's aggregate `population` is the older demographic count, while the persistent `Person`
identities are the people households, occupations, food demand, kinship and routines actually use.
`DemographicCoverage`, computed on demand and persisted nowhere
([ADR-0029](adr/0029-demographic-coverage.md)), reports the aggregate population beside the
identities that represent it — living and dead, householded and unhouseholded — and the exact signed
gap between the two, which is never clamped:

```
representationGap = aggregatePopulation - livingPersonRecords
```

A positive gap is aggregate population no living identity stands behind; a negative one is living
identities the aggregate does not know about; both are findings rather than errors. Householded plus
unhouseholded equals the living identities by construction, with membership read from the
households' own member lists and a dead member counted only as a retained identity rather than as
living coverage. The view also names what the food rule reaches: V0 household demand is one unit per
living household member, so `householdFoodConsumers` is exactly the householded living count, while
unhouseholded people and unrepresented aggregate population demand nothing yet. It is observability
only — it creates nobody, forms no household, changes no population and records no fact — and the
diagnostics print it beside food stress so an incomplete food model reads as incomplete rather than
authoritative.

### `pairing` — every twelve thirty-day windows

The rule that can form a **relationship** without being told to, and the only one. On each annual
boundary it groups the living by settlement in creation order, keeps one pending person per settlement,
and either completes a candidate with the next eligible person or replaces them; each candidate it finds
is decided by one addressed draw, and every pair it chooses is committed in **one** call to
`Persons.establishSpousesBatch` — the canonical pair transaction, which is the only operation that
writes a spouse link. The subsystem mutates nothing itself: no person, no household, no settlement, no
count, no history.

```java
PairingV1Policy.WINDOWS_PER_YEAR              12      the cadence, in demographic windows
PairingV1Policy.MINIMUM_PAIRING_AGE_YEARS     16      `LifeStage.ADULTHOOD_YEARS`, inclusive, no ceiling
PairingV1Policy.KNOWN_KIN_GENERATIONS         4       upward hops the kinship check will take
PairingV1Policy.PAIRING_DENOMINATOR           1,000   the hazard's denominator
PairingV1Policy.PAIRING_HAZARD_NUMERATOR      50      per candidate pair per year, in 1,000ths
PairingV1Policy.PAIRING_STREAM                0x70616972_696e67
```

- **The pool is the settlement**, and that is a claim about what the model represents rather than about
  people: a formed social pair is the coarse outcome of compatible conditions in one represented social
  environment. Nothing about attraction, courtship, consent, status, custom, distance, chunks, entities
  or players is read, because none of it exists. A household of descendants is a household of siblings,
  so the household was rejected as the pool by [ADR-0051](adr/0051-pairing-from-a-cause.md).
- **Eligibility is a closed list**: both alive, the same settlement, neither already holding a canonical
  spouse, a recorded birth time, age at least sixteen with **no ceiling**, one `MALE` and one `FEMALE`
  in either order, and no recorded kinship within four generations. Not read: name, occupation,
  household, location, food, resources, buildings, capacity, projection state, or anybody's opinion.
- **A widow or widower is unpaired, and available again.** A death ends the pair its subject was in, so
  the canonical link is gone and the survivor is an ordinary candidate at the next annual boundary
  through this rule as written — **there is no branch that frees them** and no `if the partner is dead`
  test, because the ontology answers "is this pair over" once
  ([ADR-0054](adr/0054-relationship-lifecycle.md)). They return at the same `50/1,000` hazard with **no
  delay and no special term**, and the rate was re-validated under the lifecycle rather than assumed:
  **B1.4.3 kept it** ([ADR-0053](adr/0053-pairing-v1-policy.md) §20).
- **Kinship is the intersection of two bounded ancestor lists** — not a genealogy engine: no descendant
  index, no closure cache, no graph. It excludes parents and children, siblings and half-siblings,
  grandparents, great-grandparents, aunts or uncles with nieces or nephews, and **first cousins**, and
  it is symmetric. Unknown ancestry means *no prohibited recorded kinship was found* and is never
  reported as "unrelated".
- **One pass, creation order, one pending person, one chance a window.** The limitations are stated:
  creation order is not a social claim, so a person whose neighbour is incompatible is passed over
  rather than searching on; and a candidate whose draw fails consumes both endpoints, so nobody receives
  a second stochastic opportunity in one annual window.
- **The draw is addressed, and the address is the pair.** One dedicated stream, the boundary tick and
  the pair's own lower id — which identifies the decision exactly because a person forms **at most one
  pair per boundary**, even though a life may now hold several. Orientation cannot reach it (`Candidate`
  canonicalises in its own constructor) and neither can a traversal position, a pool index, a hash
  iteration order or a mutable cursor, because none of those is read. **The premise that makes the address unique is asserted rather than assumed:** a
  person's two pairs would be judged at *different* boundaries, because the matcher gives one
  opportunity per settlement pass and the rule runs once a window, so
  `(boundary, lower id)` names each decision once
  ([ADR-0054](adr/0054-relationship-lifecycle.md) §10).
- **The year is twelve windows = 360 model days**, not the 365 `HumanTime.DAYS_PER_YEAR` defines, and the
  reason is the grid: 365 days does not divide the 30-day demographic boundary and would drift from it
  every year. The two must not be confused.
- **The hazard is one flat number**, `50/1,000` per candidate per year, chosen by a sweep of this rule
  ([ADR-0053](adr/0053-pairing-v1-policy.md) §11) and **re-validated under the lifecycle and kept** when
  the widowed returned to the pool (§20). It is a City States baseline parameter and not a marriage
  rate, and no output of this rule is a finding about a human population.
- **It writes no history, no household, no settlement and no identity.** No `PairFormed`, no `Marriage`,
  no `RelationshipStarted`; nobody moved, merged or created; nothing allocated. **Whether a pair
  formation is ever a fact is answered: not in this version** — a pair is canonical state and an end's
  occurrence is already `PersonDied`
  ([ADR-0054](adr/0054-relationship-lifecycle.md) §13).
- **The pair it forms may not be able to conceive.** Fertility V1 needs a shared household, this rule
  creates none, and so a pair formed here is a relationship and not yet a reproductive unit. That is
  correct and it is Campaign B's **B2** that changes it.
- **One annual window at a million identities costs 280–292 ms** (4,648 pairs committed, one rebuild of
  the people), and the boundary it shares with fertility and mortality is **993–1,030 ms** on a running
  world — 1,326 ms when each rule is measured in isolation on its own fixture, where pairing alone is
  322 ms, fertility 674 ms and mortality 430 ms. The window therefore holds **three** publications rather
  than two, they are **not merged**, and the result is recorded as accepted debt against Campaign A's 1 s
  trigger rather than as something this slice hid. See
  [PERFORMANCE.md](PERFORMANCE.md#measured-one-pairing-year-end-to-end).

### `fertility` — every thirty days

The one registered rule that can make a person exist. On each 30-day boundary it walks the people in
creation order, finds every **canonical pair**, judges it against a closed list of hard conditions,
draws once per eligible pair, and **proposes** a birth for each draw that succeeds. The proposal is
committed by the canonical birth transaction at the end of the same tick, in one batched commit.

```java
FertilityV1Policy.EVALUATION_WINDOW_DAYS      30      a cadence window, not a calendar month
FertilityV1Policy.MINIMUM_FERTILE_AGE_YEARS   16      inclusive
FertilityV1Policy.MAXIMUM_FERTILE_AGE_YEARS   45      exclusive: ages 16..44
FertilityV1Policy.MINIMUM_SPACING_DAYS        730     since the pair's most recent child
FertilityV1Policy.BASE_HAZARD_NUMERATOR       50      in BASE_HAZARD_DENOMINATOR (1,000)
```

- **The candidate is an existing canonical pair**, and the pair's identity is the endpoint carrying the
  canonical link — which is the lower id by construction, because `Person` refuses a link that is not a
  higher id. This rule still **forms no pairs**: [`pairing`](#pairing--every-twelve-thirty-day-windows)
  does, and when it did not, a world whose fixed pairs aged out stopped producing children — the end
  state A4 specified and asserted. With pairing registered the world keeps producing them, and the pairs
  it forms are candidates here **only when they already share a household**, which pairing never creates.
  A century measured on the production composition ends with live pairs and no fertility-eligible pair:
  co-residence, not the hazard, is what limits reproduction ([ADR-0053](adr/0053-pairing-v1-policy.md) §14).
- **Eligibility is a closed list**: both alive, both with a known age inside `[16, 45)`, biology the
  model can read as one `MALE` and one `FEMALE` in either order, one shared household, and no child
  younger than 730 days. Not read: occupation, location, food, capacity, buildings, projection state,
  chunk loadedness, player proximity, or any other person's opinion.
- **The biology condition is about the model's knowledge, not about a person.** An unknown
  classification and an `INTERSEX` one are both refused as *insufficient* — which reads "Fertility V1
  cannot establish natural-conception eligibility from what this model records", and is **not** a
  claim that either person is infertile ([Reproductive identity](#reproductive-identity)).
- **The age window is A4's own constant.** It coincides with `LifeStage.ADULT`'s boundary at sixteen
  by choice, and `ADULT` is never read as an eligibility flag.
- **The newborn has no name and a stated biology.** The human name is `Optional.empty()` — a fertility
  rule knows two people had a child, not what anybody is called — and the coarse classification comes
  from its **own** draw on its own stream, addressed by the pair and the window rather than by the
  newborn, whose id does not exist yet. The split is even; `INTERSEX` is never produced, because V1
  has not modelled a frequency for it, which is a stated limitation rather than a claim that it cannot
  occur.
- **Two streams, because a draw is a pure function of its coordinates.** `FERTILITY_STREAM` asks
  whether the pair conceives; `NEWBORN_SEX_STREAM` asks the child's classification. Both are
  addressed by the persisted seed, the stream, the boundary tick and the pair's canonical owner id —
  never by a traversal index, so the order pairs are visited in cannot reach an outcome.
- **Spacing is derived, and it is the rule's idempotence.** The pair's most recent child is found by
  aggregating the parent links in the same pass; nothing about a cooldown is stored. **The committed
  child is the memory**, which is why a restart at a boundary cannot double-birth a pair and a window
  can be re-evaluated harmlessly.
- **The hazard is one flat number with no modifiers** — no age curve, no scarcity, no crowding, no
  occupation, no health, no settlement, and deliberately no child-count modifier. It is a City States
  model parameter, not a demographic statistic, chosen by a measured sweep
  ([ADR-0043](adr/0043-fertility-v1-policy.md)).
- **The rule stores and persists nothing.** No cooldown, no candidate list, no counter, no refusal
  reason, no schema change. A committed child earns exactly the one canonical `PersonBorn` fact; an
  eligibility check, a failed draw and a refused proposal record nothing at all.
- **It asks the physical world nothing.** No chunk, no entity, no player, no distance: the seam offers
  no way to express any of them, and a world produces the same children whether or not anyone is
  watching.
- **One window costs 265 ms at a million identities** — 398 births, 69 ms of discovery and decision,
  196 ms of commit — and it runs **once every ten real hours**. See
  [PERFORMANCE.md](PERFORMANCE.md#measured-one-complete-fertility-window-end-to-end).

### `mortality` — every thirty days

The one registered rule that can end a person without being told to. On each 30-day boundary it walks
the people in creation order, skips the dead, reads each living person's **whole completed years**,
takes the band that age falls in, draws once, and **proposes** a `Death` for each draw that succeeds.
The proposal is committed by the canonical death transaction at the end of the same tick, batched
exactly as births are.

```java
MortalityV1Policy.EVALUATION_WINDOW_DAYS       30      a cadence window, not a calendar month
MortalityV1Policy.WINDOWS_PER_YEAR            12      the divisor for every annual hazard
MortalityV1Policy.HAZARD_DENOMINATOR      1,000,000    the draw is in parts per million
MortalityV1Policy.MORTALITY_STREAM  0x6d6f7274616c6974  the stream for "does this person die"
MortalityV1Policy.UNKNOWN_AGE_HAZARD_PPM     8,000      a person the model cannot date
```

The six known-age bands, as **annual** parts per million — a City States baseline model parameter, not
a historical life table and not a claim about any human population:

| completed years | annual hazard (ppm) | read as |
| --- | ---: | --- |
| 0 | 12,000 | the early-life region the A5.1 sweep forced into existence: bands without one produce **zero** deaths under one |
| 1–14 | 1,500 | childhood is the safest band in the curve |
| 15–44 | 4,000 | the reproductive and working ages A4 needs alive |
| 45–59 | 20,000 | risk begins to climb |
| 60–74 | 90,000 | old age |
| 75+ | 250,000 | advanced age, rising steeply |
| *unknown* | 8,000 | **not a seventh age** — the absence of one, with its own explicit rate |

The per-window hazard is the annual figure **divided by twelve in whole parts**, which is the exact
resolution A5.1's survival curve was measured at, so production reproduces the researched figures
rather than approximating them.

- **Age is an input to risk and never a cause.** The bands exist so risk can rise with age; the rise is
  the rule's own arithmetic. A person selected by the 75+ band has **not** been established to have
  died of old age, of frailty or of anything else. `PersonDied` carries no cause and this rule offers
  nothing that could become one.
- **The band enum contains a constant called `OLD_AGE`, and it reaches no record.** The vocabulary is
  close to a cause on purpose: `OLD_AGE`, `DISEASE`, `NATURAL_CAUSES` and `STARVATION` are names a
  future disease or scarcity system will need for itself, and a background rule must not spend them.
- **An unknown age stays unknown.** It is not read as 0, not rounded to a band, and not inferred from
  a spouse link, a parenthood, an occupation, a household, a name or a biological classification. The
  fallback is a **policy compromise**, stated as one: an undated person is neither immortal nor
  accurately modelled, and the limitation is a property of missing data rather than of the person. It
  disappears on its own, because every person born through the canonical birth transaction is dated.
- **Sex-neutral.** The rule does not branch on `MALE`, `FEMALE`, `INTERSEX` or an unknown
  classification, and a person with no name at all can die.
- **`LifeStage` is not read.** A2's `CHILD`/`ADULTHOOD`/`ELDER` are descriptive readings with boundaries
  at 16 and 60, and `ELDER` is not a mortality authority: mortality reads an age and owns its own edges.
- **It reads three fields of a person** — `alive()`, `id()` and `birthAt()` — and nothing else. Not the
  name, the classification, the household, the spouse, the children, the occupation, and not the
  settlement's food, resources or capacity. Background mortality is the residual, not the explanation.
- **It runs after fertility, and that order is a decision.** Both rules are due on the same 30-day
  boundary and the seam drains only after every subsystem has run, so the order decides one thing, by
  refusal: `birthPerson` refuses a dead parent. Fertility first means a birth commits while the parent
  is alive and the death follows. **This is a V1 deterministic tie-break, not a claim about exact
  chronology** — the window is a bucket, and the honest reading of it is "this happened sometime in
  these thirty days". The world refuses to construct the two rules in the other order at all.
- **The rule stores and persists nothing.** No cooldown, no last-attempt, no candidate list, no
  counter, no band, no refusal reason, no schema change. A window in which nobody dies writes nothing;
  a committed death earns exactly the one canonical `PersonDied` fact; and re-running a window cannot
  kill anybody twice, because the dead person is the evidence that blocks the next draw.
- **It asks the physical world nothing.** No chunk, no entity, no player, no distance: the seam offers
  no way to express any of them, and a world loses the same people whether or not anyone is watching.
- **One window costs 434 ms at a million identities** — 1,451 deaths, 134 ms of traversal, decision and
  draws, 341 ms of commit — and it runs **once every ten real hours**, the same boundary as fertility.
  At that size a shared boundary commits both a birth batch and a death batch and costs 957 ms. See
  [PERFORMANCE.md](PERFORMANCE.md#measured-a-mortality-window-and-what-it-costs).

That leaves the question the view was built to raise: whether every human should have an identity, and
what one costs. It was measured before it was answered: one identity costs about 420 bytes of heap,
contributes nothing to a tick on which no subsystem is due, and the first thing that breaks at a
million of them is the save rather than the memory. The figures are in [PERFORMANCE.md](PERFORMANCE.md#identity-scale-what-one-identity-costs) and
the comparison in [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md).

**The authority is decided and implemented.** [ADR-0035](adr/0035-demographic-authority.md)
concluded that the living persistent identities *are* the population, and
[`WorldSimulation`](#the-authoritative-population) now keeps the two statements equal: every operation
that creates or kills a person moves the settlement's count with it, and the load recomputes each count
from the identities beside it. The positive gap therefore resolves to "the count was stale" rather than
to 164 manufactured humans — no type, id, name or fact in the model can refer to one of them, so an
identity created for it would be an invention rather than a reconciliation — and the view is now a
diagnostic of staleness rather than a comparison of two rival counts.

## The authoritative population

The living persistent identities **are** the population. `Settlement.population` is a
compatibility projection of them: a number kept equal to the count of living identities that belong to
the settlement, written so older readers and the operator surface keep working, and never an input to
anything ([ADR-0035](adr/0035-demographic-authority.md)).

**The query.** `WorldSimulation.livingPopulationOf(SettlementId)` answers "how many living people
belong here" from the identities themselves, and it is what future simulation code should ask.
`WorldSimulation.livingPopulationsBySettlement()` returns every settlement's count from one pass over
the people, and `Persons.livingCountsBySettlement()` is that pass: O(people), allocating one entry per
settlement that has any living person at all, absent meaning zero. Asking `livingPopulationOf` once per
settlement is the shape to avoid — it costs the world per settlement, measured at 232–272× the grouped
pass at 100,000 identities — and no index between settlements and people is maintained, because nothing
needs one yet.

**The invariant, and who keeps it.** After every operation that creates or kills a person, the count
and the identities agree: `createPerson`, `createPeople`, `birthPerson`, `recordLogicalDeath`,
`commitDeathBatch`, `commitBirthBatch`, `recordPersonDeath`. Each of those commits the settlement's count as a byproduct of the records it is
already holding — there is no separate increment that could succeed while the record failed — and each
is measured to move the count by exactly its own identities and nothing else. Nothing else moves it: a
household, a membership, a home, an occupation, a location, a projection generation, a kinship link and
a resource movement all leave it alone.

**The load.** `new WorldSimulation(context, …)` reconciles every settlement against its identities
before the clock is restored and before anything can hold a reference to it — which is what makes the
transition unskippable, so no subsystem can observe a stale count and no save can be prepared from one.
It groups the living identities once, recomputes each count, and reports each settlement whose number
changed, with both numbers, through `populationCorrections()`: logged by the server at startup and
printed by `citystates status`. It creates nobody, deletes nobody, records no fact, consumes no
identity, reads no clock or chunk, draws no random number, and is idempotent — a world that arrives
agreeing is not even rebuilt, and a corrected world's next load reports nothing. It is not a migration
and changes no schema: a migration stamps a version and carries a payload forward, while this recomputes
a *derived* value from the canonical records beside it.

A stale count is corrected in either direction. Larger than the identities means recomputed downward
and **nobody created** — the people it claimed cannot be named by any id, name or fact, so an identity
made for one would be an invention rather than a reconciliation. Smaller means recomputed upward and
**nobody deleted**. A dead identity is retained and never living population, on either side. An identity
naming a settlement that is not in the file is a referential defect, and the load refuses it rather than
guessing at a count for a settlement the world does not have.

**Founding is not a demographic act.** `foundSettlement` creates a settlement with nobody in it, and
its count reads zero: it is a projection of the identities that belong to it, and there are none yet.
The hundred people the old founding path asserted were the second population ontology this removes, so
`INITIAL_POPULATION` survives only as what a file with no population field decodes to — and the load
replaces that with the identity count like any other stored value.

**What it deliberately does not do.** It invents no biography and closes no representation gap by
creating people: a cohort is bounded identity creation by an operator who asserts that people exist, it
is not a reconciliation. It adds no second stored count: `population` travels with the settlement record
exactly as it did before, so the file's shape, name and meaning are unchanged. It reconciles nothing
except at load, and nothing else moves the count any more: the one rule that used to — the legacy daily
`population` step — was retired in E4.3 ([ADR-0035](adr/0035-demographic-authority.md)). A running
world may now *create* people, because `fertility` proposes births on its own cadence, but the identity
commits remain the only thing that ever moves a count: a rule proposes, and the commit writes.

## Settlement

An immutable, self-validating record:

```java
record Settlement(
    SettlementId id, Optional<String> name, SimulationTime foundedAt, WorldPosition location,
    long population, long subsistenceCapacity, ResourceLedger resources)
```

- **Identity is a `long`**, allocated by `Settlements` as `max(existing) + 1`. No RNG, no clock, no
  iteration-order dependence. Two worlds built the same way get the same ids. There is no deletion,
  which is what makes that rule still correct — see the open questions below.
- **`name` is `Optional<String>` and `Optional.empty()` means the model has no name for that
  place.** Optional canonical metadata since schema 23, by the same step a person's name took at schema
  22: a caller states a name or states there is none, a present-but-blank name is refused rather than
  read as unknown, and nothing derives a label from the id. A name was never identity — two settlements
  may share one — and `SettlementId` is the whole of it. A world's own initial settlement has no name,
  because the model has none and will not invent one ([ADR-0048](adr/0048-fresh-world-bootstrap.md)).
- **Validation is in the constructor**, so an instance that exists is valid: a
  control-character-free name of at most 64 characters when one is present; non-negative population;
  capacity in `[MIN_CAPACITY, MAX_CAPACITY]`.
- **`population` is a projection of the living identities**, not an independent claim about who is
  here: the identity operations keep it equal to them, a load recomputes it, and nothing decides an
  outcome from it. See [the authoritative population](#the-authoritative-population).
- **Replacement is immutable and package-private.** `withPopulation`, `withSubsistenceCapacity` and
  `withResourceLedger` all return a new record, or `this` when nothing changed. A test asserts all
  three are non-public, which is what keeps the count reachable only through operations that move
  identities with it.
- **A settlement does not tick.** It is state, not a system. The test for that is object identity
  between boundaries, not merely an unchanged value.

[ADR-0004](adr/0004-settlements.md), [ADR-0009](adr/0009-subsistence-capacity.md).

### What a death is today, and what a mortality rule may not add to it

A living identity becomes dead through exactly one operation, `recordLogicalDeath`, which does three
things and nothing else: the person record is replaced with a dead, non-projectable copy of itself
(`alive` false, `projectionActive` false, **everything else retained** — id, name, settlement, kinship,
birth time, location, last occupation, recorded classification), the owning settlement's `population`
takes a `-1` inside the same call, and exactly one `PersonDied` fact is appended at the current time.
That fact carries **no cause and no killer**, and the transaction has nowhere to put one.

**Death is not deletion, and the things that are not deleted are deliberate.** A dead person keeps
their place in `Household.members` — that collection is a historical affiliation, not a roster, and
the one place it is counted asks `HouseholdConsumptionSubsystem.livingMembers`, so a dead member
consumes nothing. **A dead person also stays a parent**: a parent link is a fact about the past and no
operation clears one. **And a dead person stops being anybody's current partner**, which is the one
relationship a death now changes twice over: the pair's link is cleared in the same commit and the
relationship is kept as **one ended record dated at the tick the death was committed at**, so the
survivor is structurally unpaired while the fact that the pair existed is not destroyed
([ADR-0054](adr/0054-relationship-lifecycle.md)). Which endpoint the death rewrites follows from where
the link is, so a window whose **survivor** carries the link rewrites a living person's record — and a
window that kills both members of one pair ends it **once**, because the staged carrier is the
canonically lower id. Nothing else moves: no household, no settlement count beyond the death's own `-1`,
no name, no occupation, no location, no birth time. A repeated death is a
no-op returning `false`, not a second fact; an unknown person throws, which the A3 seam turns into a
refusal carrying the transaction's own reason. Inside a batch both of those become ordinary refusals
carrying that same reason, so a window of a hundred proposals answers a hundred outcomes and commits
only the deaths that were valid.

**A mortality rule proposes and does not decide, exactly as fertility proposes and does not
decide.** `mortality` names somebody and hands a `DemographicTransition.Death` to the seam;
`recordLogicalDeath` remains the only writer. That law matters more for a removal than for an
addition — a rule that mis-adds leaves a child nobody claimed, and a rule that mis-removes destroys a
record this model exists to keep.

**A window of deaths is one commit, and a single death is that commit with one element.** `recordLogicalDeath`
delegates to `commitDeathBatch`, so there is one death rule rather than two that could drift; the
single-death method keeps its `true` / `false` / `IllegalArgumentException` contract by reading the
batch's own refusal reason. The batch judges every proposal against the pre-batch world *and* the
deaths already accepted earlier in the same run — a person proposed twice in one window is refused the
second time exactly as a repeat across separate calls is — then builds every dead record, sums the
deltas per settlement and appends one `PersonDied` per accepted death, in accepted-input order, before
publishing once. **It allocates no identity** and **writes no household, spouse or parent record at
all** ([ADR-0045](adr/0045-batched-canonical-death.md)).


### Resources

A settlement also holds a **resource ledger**: a closed set of kinds with whole-number quantities.
This is an accounting store and nothing else — the first half of what a food system would need,
without the system.

```java
record ResourceLedger(Map<ResourceKind, Long> quantities)   // ResourceKind: FOOD, TIMBER
```

- **A quantity is a `long` of whole logical units.** Never a fraction: nothing divides a resource,
  and a fraction would import a scale, a rounding rule and a "nearly the same amount" that nobody
  has asked for. There is no floating-point economics here and no `0.5` food.
- **The arithmetic refuses rather than clamps.** A credit is `Math.addExact`, so a quantity that
  would pass `Long.MAX_VALUE` is an error rather than a wrap. A debit larger than the quantity held
  is refused, not clamped to zero and not partially filled. A movement of zero or less is refused. A
  negative quantity is not representable: the constructor rejects it, so no operation can produce
  one.
- **Every refusal changes nothing.** The new ledger is computed before the settlement record is
  replaced, so a refused credit, overdraft, overflow or unknown settlement leaves the world exactly
  as it was. There is no rollback because there is nothing to roll back.
- **Absence is zero, and a spent-to-zero quantity is a recorded zero.** A settlement that has never
  been credited holds no entries and answers zero for every kind; a kind debited to exactly zero
  keeps its zero row, so "has run out" is a state that can be read rather than inferred.
- **Enumeration is the vocabulary's order.** `entries()` walks `ResourceKind.values()`, so a ledger
  credited timber-first reports food-first, and a restored ledger reports the same list as a fresh
  one. Two ledgers holding the same amounts compare equal whatever order they were built in.
- **Nothing in it can be materialized, loaded or unloaded.** No chest, item stack, container,
  coordinate, chunk or entity, which is why a quantity is correct with the whole world unloaded. The
  test for that is a `WorldView` whose every method throws.

Operations, all through `WorldSimulation`:

| Operation | Effect |
| --- | --- |
| `resourceQuantity(id, kind)` | The quantity held. Zero for a kind never credited *or* an unknown settlement — a question, not an operation. |
| `resourcesOf(id)` | The whole ledger, in vocabulary order. Empty for an unknown settlement. |
| `creditResource(id, kind, amount)` | Adds `amount`. Refuses a non-positive amount and an overflow. |
| `debitResource(id, kind, amount)` | Takes `amount`. Refuses a non-positive amount and an overdraft. |

`Settlements.creditResource`/`debitResource` are the only writers. There is no setter, so a quantity
is reachable only as the sum of movements somebody asked for, and a movement records no history fact.

[ADR-0022](adr/0022-resource-ledger.md).

#### Capacity and food are two different numbers

They are related now — capacity bounds the harvest — and they are still not the same number. The
distinction is load-bearing:

| | Subsistence capacity | Resource ledger |
| --- | --- | --- |
| Question | How many people can these conditions sustain? | How much of each kind is held? |
| Shape | One `long` per settlement, bounded 0..500 | A set of quantities |
| Who writes it | `subsistence-drift`, clamped to bounds | `food-production` and `household-consumption`, or an operator, by exact amounts |
| What it affects | Population moves one person per day towards it; **and** it bounds the daily harvest | How much the settlement can eat each day |
| Unit | People | Whole logical units of an unnamed commodity |

**Population does not depend on `FOOD`.** A settlement holding a million food and one holding none
grow at exactly the same rate, and neither grows faster because it is fed. Capacity is an abstract
limit on a rate of support, a placeholder for climate, terrain and agriculture; a ledger is an
account of stock. The two are linked in exactly one place today — capacity caps production, which
is a *productive* input and not a statement that anybody is fed. Consumption sits on the other side
of the ledger, and **what running out of food does is deliberately unwritten**: there is no
shortage counter, no hunger, no health effect and no mortality, so a settlement that ends the day
at zero food is distinguishable in the ledger and by nothing else. Turning that into a demographic
consequence is a later decision about people, not a detail of this accounting system
([ADR-0009](adr/0009-subsistence-capacity.md), [ADR-0023](adr/0023-food-production.md),
[ADR-0024](adr/0024-household-consumption.md)).

## Person

A deliberately tiny logical record exists to prove that identity survives materialization:

```java
record Person(
    PersonId id, Optional<String> name, SettlementId settlementId, boolean alive,
    long projectionEpoch, boolean projectionActive,
    List<PersonId> parents, Optional<PersonId> canonicalSpouse,
    Optional<SimulationTime> birthAt, PersonLocation location,
    Occupation occupation, Optional<BiologicalSex> biologicalSex)
```

`PersonLocation` currently has only two states: `AT_SETTLEMENT`, which uses the existing
`settlementId`, and `AT_HOME(householdId)`, which resolves through that household's home building.
No physical coordinates or loaded-state are part of the person.

- `PersonId` is a deterministic `max(existing) + 1`, independent of entity UUIDs. **It is the whole of
  machine identity**: every collection holding people is keyed by it, nothing in the model looks anybody
  up by anything else, and no operation derives an identity from a name, a hash of a name or a clock
  ([ADR-0010](adr/0010-deterministic-randomness.md)).
- `name` is a **human-readable label about a person, and it is not identity**. It is
  `Optional<String>`, and `Optional.empty()` means exactly one thing: **the model does not know what
  this person is called**. It is not unique — two people may carry the same name, and no operation
  refuses a duplicate — it is never revised, and when it is present it is validated exactly as before
  (stripped, non-blank, ≤ 64 characters, no control characters). **A present but blank name is refused,
  not read as unknown**: absence is stated structurally by the caller, so a bug upstream cannot present
  as a person the world simply has no name for. The model does not know what a name *is*: it has no
  source for one, no naming policy, no generator, and no inference from a name to anything else. A
  person is referred to by their id; a name is what an operator or a rule supplies for a person they
  know something about ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)). **There is no second
  name-like field**: the `Person #<id>` reference a diagnostic or an entity shows for somebody the
  model cannot name is derived from `PersonId` at render time and stored nowhere.
- A person belongs to an existing settlement and is persistent state, not a system. Their semantic
  location is a separate closed value: `AT_SETTLEMENT`, or `AT_HOME(householdId)` through a household
  home building. Membership alone does not assert `AT_HOME`.
- The kinship fields are the whole of kinship: up to two parent ids in assignment order, and a
  spouse id stored only on the lower-id endpoint of a pair. Neither depends on life state, a
  household, an entity or a location ([Kinship](#kinship)).
- `birthAt` is a known point on the simulation clock or nothing at all, and a person's age is
  derived from it on demand. Nothing stores an age ([Temporal identity](#temporal-identity)).
- `biologicalSex` is a **coarse, persistent, immutable biological classification** —
  `MALE`, `FEMALE` or `INTERSEX` — or **nothing at all, which means unknown**. It is not
  inferred from a name, a parent slot, a spouse position, a household role, an occupation, a
  settlement, an age, a creation order or the clock, and it is never filled in later: a person
  the model cannot describe biologically says so, permanently, exactly as a person with no
  recorded birth time has no age ([Reproductive identity](#reproductive-identity)).
- `projectionEpoch` advances on every materialization, whether V1 player-interest or explicit
  operator driven. A physical entity is valid only when its metadata carries the same id and current
  epoch.
- Dematerialization clears `projectionActive` but never removes, kills or otherwise changes the
  person. Chunk unload follows the same rule because no unload path calls the death operation.
- Death has one terminal state and two authorities. `recordPersonDeath(id, projectionEpoch)` is the
  fenced one: the core accepts it only when the epoch is current and the projection is active.
  `recordLogicalDeath(id)` is the one with nothing to fence: the simulation itself decided the
  person died, so no entity, chunk, player, household or projection is required ([Logical death](#logical-death)).
  Both change the retained person to dead/inactive and append one `PersonDied` fact with that
  immutable person snapshot, and a repeated request on either is a no-op. A dead person cannot
  materialize again.
- Restart conservatively invalidates an active living projection before any physical entity is
  trusted; persisted death remains dead.
- **Cohorts** create many identities in one bounded domain operation:
  `createPeople(List<PersonDraft>)`, or the operator's
  `person cohort <name> <settlement> <count> <sex>`.
  One call resolves every draft's settlement, allocates the ids in request order and rebuilds the
  people collection once, and it is all-or-none: an unknown settlement or a refused name fails the
  whole batch before anything is written, and a failed batch consumes no identity, leaves no gap and
  cannot have an id reused. Cost is the population plus the cohort, not their product — the
  single-record commit is quadratic, which is measured in [PERFORMANCE.md](PERFORMANCE.md) and is why
  the operation exists ([ADR-0034](adr/0034-cohort-identity-creation.md)). Each draft carries the
  biological classification the caller is asserting, so a cohort may hold any mixture of known and
  unknown and no distribution is ever invented.
- A cohort creates identity and nothing else: an unknown birth time, no parents, no spouse, no
  household membership, no home, no occupation, no projection and no history fact. It is deliberately
  *not* a birth, and it is not a demographic rule: nothing calls it on a cadence, no policy produces
  one, and it exists as engine infrastructure for a future demographic growth pass. What it *does* do
  is demographic in the smallest sense — its people are living people, so the settlement's
  population count rises by exactly the cohort's size in the same commit
  ([the authoritative population](#the-authoritative-population)).
- `birthPerson(...)` is the only operation that creates a person with a known birth time: it checks
  every condition first, then creates the identity at the current tick, assigns both parents, joins
  the household and appends one `PersonBorn` fact — or changes nothing. The newborn's biological
  classification is **stated by the caller** and committed with everything else in the same
  transaction; the transaction draws no value and judges no parent pair by theirs. `createPerson`
  still produces a birth-unknown person and records nothing ([Birth](#birth)), and a cohort-created
  identity cannot be the subject of a birth fact, because `PersonBorn` requires the fact's tick to be
  the person's own recorded birth time.
- Semantic location is logical persisted state, separate from physical placement. A new or migrated
  person starts `AT_SETTLEMENT`, anchored by its existing settlement association. An explicit pure-core
  operation may place a household member `AT_HOME(householdId)` only if the household exists, the
  person is its member, it has a same-settlement home building, and the building can serve as a home.
  The physical building may be unfinished, unprojected or unloaded; that affects only whether the
  person can be represented now.
- `locationAnchor` follows the logical chain without reading world state. Automatic materialization
  additionally waits for logical construction completion and a non-partial/non-conflicted building
  projection; a complete but never-projected home uses its logical anchor. The adapter resolves the
  terrain surface only from an already loaded entity-ticking chunk. A failed, obstructed or unloaded
  placement leaves semantic location alone. Materialize/dematerialize and death also retain it.
  Death retains the last location terminally: a dead person may not be placed at all, including at
  the location they already hold, and a living person's repeat of their current location remains the
  no-op it always was. The liveness test is evaluated before the idempotence one, so whether a
  corpse's record may be rewritten does not depend on the value being written.
- A schema v14 person migrates honestly to `AT_SETTLEMENT`; an existing household or home does not
  prove historical residence. Persistence rejects dangling, non-member, homeless or cross-settlement
  `AT_HOME` references. The operator commands `person place settlement <id>`,
  `person place home <id> <household-id>` and `person place work <id>` call those same operations and
  add no placement of their own; nothing moves a person on a cadence
  ([ADR-0019](adr/0019-semantic-person-location.md)).
- A person holds at most one **occupation**: a kind from `UNASSIGNED`, `LABORER`, `CRAFTSMAN`, plus
  an optional logical `BuildingId` workplace. It is a fact about the person, not a place or a
  behaviour: no coordinate, chunk, entity or path, no schedule, no wage and no production. One
  domain operation assigns or clears it, and it changes nothing else — not the household, not
  kinship, not the location, not a building's construction or projection. Unlike a location it is
  *not* refused while a projection is active, because an entity carries no job to contradict. Death
  ends it: the transition into death changes nothing but liveness, so the occupation on the record
  is the one the person died with, and a dead person can be neither given a role, re-roled, nor
  cleared — including a clear that would change nothing ([ADR-0020](adr/0020-occupation.md)).
- An employed person with a home has a **daily routine**: `AT_HOME` for the first third of the
  logical day, `AT_WORK` for the second third, home again for the rest, with the two boundaries at
  ticks 8,000 and 16,000 of a 24,000-tick day. The phase is `tick % TICKS_PER_DAY` compared against
  those two constants, so a person stores no schedule, no phase and no next-transition time.
  `AT_WORK` stores no reference: it resolves through the workplace already on the occupation, which is
  why clearing or re-roling somebody who is at work is refused rather than left naming nothing. A
  person missing any of alive, a job with a workplace in their own settlement, or a household with a
  home in it stays exactly where they are; the routine creates none of them. A worker whose home is
  taken away falls back to their settlement, and death freezes `AT_WORK` like every other location.
  Nothing else about a commute exists: no travel, duration, path, shift, meal, absence or output
  ([ADR-0021](adr/0021-work-routine.md)).

There is deliberately no stored age, wage, inventory, schedule, dialogue, AI, health simulation,
migration or travel. The one cadence that moves a person is the daily work routine, and it is two
phases wide: no commute, no travel time, no road, no path, no staggered or profession-specific shift,
no meal, sleep, sickness absence, school, guild, market or military duty
([ADR-0021](adr/0021-work-routine.md)). Kinship is the one family fact that exists — parentage and one spouse, recorded
and nothing more — and there is no ceremony, divorce, inheritance or social behaviour behind it
([Kinship](#kinship)). A person's age is derived from their birth time and the clock, and nothing
about growing up exists yet ([Temporal identity](#temporal-identity)). A birth is a deliberate
operation rather than a rule: nothing creates people on its own ([Birth](#birth)), and the cohort
operation is the same kind of thing — called by an operator or a future pass, deciding nothing about
who is there. Death is the same
kind of operation ([Logical death](#logical-death)): one deliberate, terminal transition, with no
mortality rule behind it. The Minecraft-side projection and its one physical death observation are
described in [MATERIALIZATION.md](MATERIALIZATION.md).

## Temporal identity

A person may have a known birth time, and their age is derived from the clock rather than stored.

```java
Optional<SimulationTime> birthAt   // a point on the same logical clock as everything else
```

- **An age is a subtraction.** `WorldSimulation.lifetimeAt(id, at)` returns the ticks lived at the
  time asked about, or empty when the birth is unknown. Nothing stores an age and nothing ages a
  person: somebody with a known birth becomes older exactly because time moved.
- **Unknown is structural.** `birthAt` is empty for every person that predates the field, and it
  stays empty: no world start, settlement founding or creation tick is a birth, so an old world is
  never given one ([ADR-0016](adr/0016-temporal-identity.md)).
- **The query refuses a time before birth.** A negative lifetime is not a fact about anybody, so the
  comparison happens first and the request is refused rather than answered.
- **There is no aging system.** No subsystem reads or advances people, a person is never rewritten
  to be older, and advancing a hundred thousand of them through thousands of ticks does no per-person
  work at all
  ([PERFORMANCE.md](PERFORMANCE.md#measured-temporal-identity-is-one-subtraction)).
- **Death keeps it**, whoever recorded the death, and a dead person still has an age at any past
  tick; the death snapshot carries their exact birth time, so the lifetime at death is the death
  tick minus the birth tick and is never stored. A person with an unknown birth stays unknown after
death: having died is not evidence of when they were born.
- **No interpretation is stored.** Elapsed time is ticks. Days, years, eras and age categories are
  derived rather than stored, so changing one later rewrites no person record.
- **A human day is the clock's day and a human year is 365 of them.** `HumanTime` is the single
  definition every caller reads: `SimulationTime.TICKS_PER_DAY` reused rather than restated, a year as
  365 days, and an age as *completed* days and years — one tick short of a birthday is still the
  previous year, and the birthday itself is the boundary. There is no calendar: no months, weeks,
  weekdays, seasons, leap rules, named dates or eras exist or are contemplated, and the year
  deliberately does not track the solar one ([ADR-0036](adr/0036-human-time.md)).
- **Age is a query, and it is asked at any tick.** `WorldSimulation.ageAt(id, at)` returns
  `Optional<HumanTime.Age>`, and `ageOf(id)` is the same question at the current tick, which is what
  lets a future rule ask how old somebody was when something happened. An unknown birth answers empty —
  structurally distinct from an age of zero — and a time before a known birth is refused. Nothing about
  asking ages anybody, and no birthday queues, cached ages or year rewrites exist.
- **What that age means is one derived stage, and a stage is not a permission.**
  `WorldSimulation.lifeStageAt(id, at)` returns `Optional<LifeStage>` and `lifeStageOf(id)` asks at the
  current tick; the only stages are `CHILD`, `ADULT` and `ELDER`, with boundaries on *completed* years at
  16 and 60 that are City States model thresholds rather than claims of biological or historical truth
  ([ADR-0037](adr/0037-life-stages.md)). The stage is `HumanTime`'s age read by one policy, so there is
  exactly one path from a stored birth to a stage and no domain compares an age itself. A stage says what
  part of a life somebody is in and nothing at all about what they may do: it is not reproductive, marital,
  occupational, military, legal, educational, health, strength, independence, retirement or leadership
  eligibility, and `ADULT` is deliberately not a permission flag.
- **Dependency is that stage's one narrow reading.** `isAgeDependentAt(id, at)` and `isAgeDependent(id)`
  answer true for a known `CHILD` and false for a known `ADULT` or `ELDER`. The model's only age-derived
  dependency is *has not reached demographic adulthood*; an elder is not dependent, because old age and
  dependency are not synonyms and no health, disability or care system exists to make one so.
- **An unknown birth has no stage, and a query before a known birth is refused.** Exactly as with an age:
  `Optional.empty()` is "no stage" and is structurally distinct from `Optional.of(CHILD)`, while a time
  before a known birth throws rather than clamping anybody to a child. Nothing is stored, no subsystem was
  added, and crossing a stage boundary rewrites nobody, records no fact and schedules nothing.

## Kinship

Kinship is the model's first relation *between two people*, and it is deliberately only two facts:
parentage and one spouse.

```java
List<PersonId> parents                 // at most two, in assignment order
Optional<PersonId> canonicalSpouse     // present only on the lower-id endpoint
```

- **One canonical direction per relation.** Parent ids are stored on the child; there is no child
  list on a parent, and `childrenOf` derives one by scanning creation order. A spouse pair is one id
  on the lower-id endpoint; `spouseOf` answers from that canonical link on the owning endpoint and
  from a derived, never-persisted index on the other, so the two answers cannot disagree and a
  one-sided relation cannot be written to disk ([ADR-0015](adr/0015-kinship.md)).
- **The limits are the model.** At most two parents and at most one spouse. `assignParent`
  refuses a self-parent, a duplicate parent and a third parent; `establishSpouse` refuses a
  self-spouse and a person who already has one, naming both endpoints and what each already holds.
  **There is no removal, no divorce and no replacement**, and no operation ends a pair by hand — a
  partner's death is the only cause in this version. The link means **a current pair, which is a pair
  whose two members are both alive**: a death clears the link and keeps the relationship as one
  `EndedPair`, in a canonical append-only store on the document beside the people, owned by the
  person/kinship domain and maintained by no subsystem
  ([ADR-0054](adr/0054-relationship-lifecycle.md)). The overload that used to live here — the link read
  as *the current pair* by both rules that want one, and as *the only pair this person will ever have*
  because nothing cleared it — is what schema 24 removed, and the migration that introduced it archives
  every live-dead link it finds, **undated**, because a person carries no death tick.
- **A window of pairs is one commit, and the single pair is a batch of one.**
  `Persons.establishSpousesBatch` takes a list of `PairFormation` requests — each canonicalised in its own
  constructor, so orientation cannot reach storage — and returns one `PairOutcome` per request, in input
  order: committed, or refused because one endpoint already held a canonical spouse, whether from before
  the call or from an earlier accepted request inside it. Every accepted link is staged into **one**
  rebuild of the lookup map, the creation-ordered list and the derived reverse lookup. Requests are judged
  sequentially, so a refused request consumes nobody and a duplicate is refused rather than formed twice;
  a request naming a person who does not exist, or naming one person twice, throws and commits **none** of
  the window. `establishSpouse` is that call with a list of one, which is why there is one validation here
  and not two. The transaction enforces existence and exclusivity and **nothing else** — age, known age,
  biological compatibility, settlement, household and kinship are a pairing policy's conditions and not
  the commit's ([ADR-0052](adr/0052-batched-canonical-pair-commit.md)).
- **Cycles are refused twice.** An assignment walks the candidate parent's ancestors and rejects the
  edge that would reach the child; restore validates every stored parent edge with an iterative
  traversal, so a hand-edited file cannot introduce one either. The walk is iterative on purpose — a
  deep but valid lineage must not depend on the call stack — and it is deliberately not a genealogy
  engine: no closure cache, no descendant index, no ancestor queries.
- **Kinship does not require households, blocks or entities.** Spouses and parents need not share a
  household, no kinship operation creates or moves one, and related people may live in different
  settlements. A kinship operation leaves households, settlements, buildings and history
  object-identical, and a household operation leaves kinship untouched.
- **Death keeps parentage and ends a pair.** `die()` carries both fields forward, so a dead person is
  still a parent; the pair link is cleared and archived instead, which is what lets a survivor be
  available again. The two are deliberately different because they are different claims: *this person is
  your parent* is a fact about the past, and *this person is your current partner* is a fact about now.
  Before schema 24 the second claim was made in the first one's vocabulary, and the measured cost was
  **4–27 living people per checkpoint, 7–20% of the living, permanently unavailable to `pairing` while
  carrying a link to a dead partner** ([ADR-0054](adr/0054-relationship-lifecycle.md) §1). With the
  lifecycle committed that count is **zero at every checkpoint of a simulated century**, and 3 of 3
  survivors per seed are back in the candidate pool through the unchanged rule.
- **Kinship is state, not history.** No fact is recorded for a parent assignment or a spouse pair:
  ordinary state movement is exactly what [History](#history) does not log.
- **Six things read it, and the list is the whole of them.** `Persons.spouseOf` and its derived index;
  [`fertility`](#fertility--every-thirty-days), which discovers its candidates by walking the persisted
  links themselves rather than by asking a lookup, so the endpoint that carries the link *is* the pair
  owner; `PairingV1Policy.available` and `whyNotEligible`; the pair commit's own write path; and the
  codec with the document's whole-world validation. [`pairing`](#pairing--every-twelve-thirty-day-windows)
  reads parents to decide whether two people are kin, and reads and writes the canonical spouse link
  through the pair commit — it is the commit's only automatic caller and the operator command's
  single-pair path is the other. So its
  cost is the operator commands, one annual pairing window and the one-pass load validation, plus the
  lookups an inspection makes
  ([PERFORMANCE.md](PERFORMANCE.md#measured-kinship-is-a-lookup-a-derived-index-and-one-validation-pass)).

## Birth

A birth is the one operation that creates a person with a known birth time. It is a domain
transaction on `WorldSimulation`, not five calls that can half-happen:

```java
WorldSimulation.birthPerson(Optional<String> name, Optional<BiologicalSex> biologicalSex,
        PersonId firstParentId, PersonId secondParentId, HouseholdId householdId) -> Person
```

A `String` overload sits beside it for the operator-assertion path: it wraps the name the caller
supplied and invents nothing, so an operator command that requires a name does not wrap it by hand.

A **window** of births is committed by one call rather than by repeating it:

```java
WorldSimulation.commitBirthBatch(List<DemographicTransition.Birth> births) -> List<DemographicOutcome>
```

**These are one rule, not two.** `birthPerson` *is* that method with a list of one, and a batch
returns one outcome per proposal in proposal order — committed, or refused with the reason
([Batched birth](#batched-birth)).

- **Everything is checked before anything is written.** The household and both parents exist, the
  parents are distinct people, both are alive, and history can accept a fact dated now. A refusal
  throws with the reason and changes nothing at all: no identity is consumed, no parent link is
  written, no membership moves, no classification is assigned and no fact is appended.
- **The birth time is the operation's tick**, never a caller's choice, and the newborn's settlement
  is the household's.
- **The newborn's biological classification is the caller's, stated not drawn.** The transaction
  takes it as an argument — a value, or a deliberate unknown, which is what a founding or an import
  needs — and records it in the same commit as everything else above. It draws no value, because a
  low-level identity operation that draws is one whose atomicity depends on a policy decision, and a
  refused birth would have consumed a draw
  ([Reproductive identity](#reproductive-identity)).
- **A parent needs no other relation, and no particular biology.** Parents need not be spouses, need
  not be members of the newborn's household, and need not even live in its settlement. The model
  records that two ids are the parents of a third and nothing more — and, deliberately, it does **not**
  refuse a pair whose stored classifications a fertility rule would have declined, because this same
  transaction serves a founding population, an import and operator tooling, and only one of those four
  callers has a notion of compatibility. Who may conceive is a policy predicate that does not exist.
- **A dead person cannot be recorded as a parent of somebody born later**, which points the same way
  as the rule that keeps a dead person out of a household. Keeping the relations somebody already had
  is unaffected.
- **A birth requires no known name.** `Optional.empty()` means the model does not know what this
  person is called, and such a birth commits exactly as a named one does: identity, classification,
  parents, household, count and fact, together. No condition anywhere in this transaction inspects the
  name, and a blank present name is refused rather than quietly becoming an unnamed birth — a bad name
  cannot be used to smuggle a different birth past the same checks
  ([Name and identity labels](#name-and-identity-labels)).
- **Exactly one history fact is appended**, a `PersonBorn` carrying the newborn as the birth created
  them — id, name, settlement, exact birth time, both parent ids and whatever the caller stated about
  their biology. Later events never rewrite the snapshot ([History](#history)). The fact does not
  carry a classification field of its own: it snapshots the whole `Person`, so the value rides along
  inside a snapshot that was already there and cannot disagree with the record.
- **The developer path is unchanged.** `createPerson` still makes a birth-unknown person and records
  nothing, so a test or an operator can make an abstract adult without pretending a birth happened.
- **No pregnancy, no conception, and one rule that creates people.** Nothing calls a birth because a
  pregnancy reached a term: V1 has no pregnancy, no gestation, no maternal state and no maternal
  consequence, and a successful fertility draw is a birth dated at the commit's tick. `fertility` is
  the first rule that creates people by itself, and it does so through this transaction
  ([ADR-0043](adr/0043-fertility-v1-policy.md)).

One birth is O(people + households) because the collections are copy-on-write, in the same shape as
founding a settlement and creating a household; the newborn's record is constructed once, already
carrying both parents, so each collection is rebuilt once per birth rather than once per relation.
The components and the cost are measured in
[PERFORMANCE.md](PERFORMANCE.md#measured-a-birth-is-one-transaction).

## Reproductive identity

A person carries a coarse, persistent, **immutable** biological classification, or the absence of one.
That is the whole of it.

```java
enum BiologicalSex { MALE, FEMALE, INTERSEX }   // persisted as male / female / intersex
Person.biologicalSex() -> Optional<BiologicalSex>
```

- **Unknown is the absence of the field, not a fourth constant.** There is no `UNKNOWN` member,
  because "this schema predates the field" and "this person's biology is not recorded" are told
  apart by the schema version rather than by a value pretending to be a fact. A person created
  before the field existed is unknown forever, exactly as a person with no recorded birth time has
  no age ([Temporal identity](#temporal-identity)).
- **It is descriptive and nothing reads a permission off it.** This is a biological classification
  and it is **not** a gender identity, **not** a social gender role, **not** a legal sex or legal
  status, **not** fertility eligibility, **not** gestational capability and **not** a health state —
  in either direction. There is deliberately no `canPregnant()`, no `canFertilize()` and no
  `isFertile()`: a capability is a biological fact *combined with* an age, a health state and a
  policy window, all of which move, so storing one would persist a derived value free to disagree
  with its inputs. The same separation a life stage draws
  ([ADR-0037](adr/0037-life-stages.md)).
- **`INTERSEX` is not one homogeneous reproductive role.** It is the single coarse bucket for a
  development that is not one of the two typical ones, and it stands for no particular anatomy, no
  particular physiology and no particular outcome. It exists so such a person is recorded truthfully
  rather than filed under one of the other two or as unknown, both of which would be false — and
  **no rule may read a single capability off it**. A later slice with a caller for more resolution may
  narrow it; the vocabulary is a closed enum persisted as a string, so widening it is a constant plus
  a schema decision and no destructive migration.
- **Unknown is strictly better than invented, and nothing infers it.** Not from a name, a parent
  slot, a spouse position, a household role, an occupation, a settlement, an age, a creation order or
  the clock. A migrated world is a world of unknown people, not a world of guessed ones. The
  migration from schema 20 **stamps the version and manufactures nothing**.
- **Every creation path takes the value explicitly, and none of them picks one.** `Persons.create`,
  `createCohort` (through `PersonDraft`), `createBorn`, `createPerson`, `createPeople` and
  `birthPerson` all take it, and there is no overload that supplies a default — a caller that has
  nothing to say passes an explicit unknown, which is a statement rather than a fallback. The
  operator commands `person create`, `person cohort` and `person birth` therefore require a `<sex>`
  argument whose value is `male`, `female`, `intersex` or the explicit keyword `unknown`, and
  `person info` prints `biological sex: unknown` honestly rather than omitting the line.
- **It is immutable, and that is stated so a later slice does not add a setter by drift.** No
  operation revises it, exactly as none revises a birth tick, a name or a parent link. Every mutator
  that already existed — death, both projection transitions, a parent or spouse assignment, a
  location change, an occupation — carries it through untouched, and a saved world keeps it exactly,
  with unknown still unknown ([PERSISTENCE.md](PERSISTENCE.md)).
- **Nothing generates one yet.** No frequency, no distribution, no draw and no `SimulationRandom` call
  exist; the first rule that produces people by itself owes its own decision
  ([ADR-0040](adr/0040-reproductive-identity.md)).

## Batched birth

A birth is a copy-on-write mutation of three world-sized collections, so a window of births committed
one at a time costs *k* rebuilds of an *n*-person structure — the product, not the sum. Measured at a
hundred-thousand identities, a thousand-birth window was **44.4 seconds**; committed as one batch it is
**51 milliseconds**. See [PERFORMANCE.md](PERFORMANCE.md#measured-a-window-of-births-is-hundreds-and-one-transaction-at-a-time-cannot-carry-it).

- **The commit is staged, then published, and publication is all-or-nothing.** Every proposal is judged,
  the accepted ones are turned into records, memberships and settlement deltas, and only then are the
  collections replaced. Nothing is published until every fallible step has already succeeded, so a
  refused proposal — or a structural failure anywhere in the window — leaves the world exactly as it
  was rather than half a window applied.
- **Every proposal is judged against the state as it was when the call began**, and for a run of births
  that is provably the same answer a sequence of single births would give: a birth kills nobody, a
  newborn's id is allocated inside the run so no proposal can name a parent who does not exist yet, each
  newborn belongs to no household until the commit, and every fact in the run is dated at the same tick.
- **Accepted births receive contiguous ids** in accepted-input order. A refused proposal consumes no
  identity, so one refusal between two acceptances leaves no gap.
- **Households and settlements are grouped, not repeated.** Accepted births are grouped by the household
  they join and each affected household's final record is built once; they are summed per settlement and
  applied as one delta map, so an affected settlement's count moves by exactly the number of children
  that landed in it.
- **Every committed child earns exactly one `PersonBorn` fact, in committed order.** A window is never
  collapsed into an aggregate fact — a hundred births are a hundred individually meaningful events.
- **It changes when the world is rebuilt, never what it contains.** Committing a window and committing
  the same births one at a time produce identical people, ids, memberships, counts and facts
  ([ADR-0042](adr/0042-batched-canonical-birth.md)).

## Founding

A **founder** is a person who existed before the world's recorded history began. There is a way to
create a whole population of them, as one transaction, and a genuinely new world is now begun through
it — see [what a world begins with](#what-a-world-begins-with) for the population itself.

- **`Founding` is a request, not a rule.** It carries three things and decides none: the founders
  themselves, the households they begin in, and the spouse pairs they begin with. There is no
  founder count, age distribution, sex ratio, pair fraction or household size anywhere in it, so
  there is nothing here that can drift into demographic policy by accident. Who the population *is*
  is the caller's assertion; the model's job is to check that the assertions are coherent and commit
  them exactly as given.
- **A founder is a third creation shape, not a variation on the second.** `Persons.createCohort`
  invents no birth time; `Persons.createBornBatch` shares one time across the list and requires
  parents. A founding population needs **per-person** birth times and **no** parents, so
  `Persons.createFounders` is its own method, sharing the same single `commitNew` as the other two
  rather than generalizing either.
- **A founder has a known `birthAt` and no parents, and no history at all.** No `PersonBorn` and no
  substitute under another name: a founder predates the record, and a fact claiming their arrival
  would be a statement about the past the model cannot make. **"No parent links" means the model does
  not know who their parents were — not that they had none.** Every parent link in a founded world is
  one the simulation watched being made.
- **Founder references are local to the plan.** A `Persons.FounderRef` is a founder's position in
  the plan's own list, and exists only so a plan can name relationships before anyone has an id. It
  is never persisted and never appears on a person; the only reference to a founder afterwards is
  their `PersonId`. Ids are allocated in founder order, so ordinal *n* **is** the *n*-th id and no id
  is ever reserved to seed a plan.
- **A future birth time is refused, not repaired.** `SimulationTime` already makes a birth time
  before the world's origin unrepresentable, and a `birthAt` later than the current clock is refused
  outright — not clamped forward and not turned into an unknown age, which would hide a caller's bug
  behind a person no demographic rule can reason about.
- **A pair is stated, not found.** The plan says who is married; nothing here seeks a partner,
  considers kinship or co-residence, or applies **fertility**: a canonical relationship is not a
  biological capacity to conceive. The link is stored once on the lower id, so `pair(2, 5)` and
  `pair(5, 2)` persist identically.
- **A household states co-residence and nothing more** — not parentage, siblinghood, partnership or
  dependence. A founder may be in at most one household, must belong to that household's settlement,
  and a household that names nobody is refused as a plan defect.
- **The population projection is the ordinary one.** Each affected settlement's count moves by
  exactly the number of founders committed into it, in one batched commit. No anonymous population,
  and nothing to reconcile after a load.
- **Founding is all-or-nothing, identity included.** Every part of the plan is judged while the world
  is still untouched, and a refusal leaves people, households, settlements, history and the next
  identity exactly as they were. Thirty-seven founders committed and one refused is not a refusal; it
  is an accidental society built out of bad initialization data.
- **Nothing is persisted about being a founder.** No flag, no ordinal, no plan, no initialization
  marker, and no schema change. A committed founder is an ordinary person, subject to the same
  ageing, fertility, mortality, household, kinship and persistence contracts as everybody else.
- **The transaction refuses a world that already has people**, so it can never inject strangers into
  a living civilization. That is a safety invariant of the commit, not the activation rule — the
  activation rule is *whether this world has ever been recorded*, which is the discriminator's question
  and not this transaction's ([ADR-0048](adr/0048-fresh-world-bootstrap.md)).
- **It has exactly one automatic caller, and the world's beginning is where it runs.**
  `FreshWorld.begin` — the epoch, the settlement and the population, in one operation — is invoked from
  the startup path for a genuinely new world and from nowhere else, so a founder cannot appear in a
  loaded, migrated, extinct or operated-on world ([ADR-0049](adr/0049-founding-population-policy.md)).

See [ADR-0047](adr/0047-batched-founding-commit.md) and
[PERFORMANCE.md](PERFORMANCE.md#measured-what-a-fresh-world-costs-to-begin).

## What a world begins with

The population a new world starts with is **policy over that mechanism**, and it lives in one class
that owns nothing else: `FoundingPolicy` decides how many, how old, what biology, who is paired and who
shares a home, and hands `Founding` a request it neither reimplements nor mutates
([ADR-0049](adr/0049-founding-population-policy.md)).

- **One hundred founders.** The count is a selection from ADR-0046's retained candidates, built by the
  production policy and run through the production rules: two hundred reach ~305 living and pass the
  settlement's own founding capacity of 200 in every seed, and fifty leave 0.9 eligible pairs at year
  twenty-five against this size's 2.5. One hundred peaks at 148 — inside the capacity, with room for the
  growth the frozen loop then produces — and it is the size the research measured, so the generational
  table a later slice reads is about this world rather than an interpolation of it. Century extinction
  was deliberately **not** an input: a bigger founding population buys more people, not more generations,
  because no second-generation pairing exists before Campaign B.
- **Six age bands, apportioned by largest remainder**, so the counts sum to the population exactly at
  every size: 8 / 22 / 46 / 12 / 8 / 4 per hundred. The largest band is the fertility window, because
  the first demographic boundary must find candidates.
- **Ages are spread in ticks across each band's whole width**, one distinct position per member, so **no
  two founders share a `birthAt`** and none of them crosses an age boundary in the same window. In years
  it would still be forty founders on forty New Years; the model has no calendar below a day.
- **Every founder has a recorded coarse biology**, alternating by ordinal, so a balanced population
  needs no invented frequency. `INTERSEX` stays representable and ungenerated: how often it occurs has
  never been decided, and a founding policy is not where that decision may be smuggled in.
- **Eighty per cent of reproductive-age founders begin in a spouse pair**, built by corresponding
  positions in two age-ordered lists — a 238-day age gap in every pair at this size. Pairing input order
  is how a founding world systematically marries sixteen to forty-four, which is why the ordering is
  stated rather than incidental. There is no search, no preference, no age-gap rule and no courtship,
  and a pair that dies is not replaced.
- **Households hold four where four fit and three where a pair would otherwise be split**, because a
  pair always wins over the size target: `FertilityV1Policy` refuses a pair that shares no household, so
  a tidier accommodation would be a world that cannot reproduce for a reason no rule states. Membership
  is co-residence — no parent, sibling, partner or dependence link is written or implied.
- **Every part of it is a pure function of the founder's ordinal.** No stream, no cursor, no address and
  no `Map` order: two fresh worlds of the same size are byte-identical, which is strictly stronger than
  seeding and is why the size study compares *models* rather than seeds.
- **Producing the founders ticks nothing.** The clock sits at the epoch when `begin` returns, the
  population is committed, and history is still empty; the first boundary arrives a full 30-day window
  later, so a founder gets one whole window before its first fertility or mortality opportunity.

## Name and identity labels

A person may have a human name the model knows, or may not. That is the whole of it. **A settlement's
name is the same shape** — `Optional<String>` since schema 23, absent meaning the model has no name for
the place — and the rules below about derivation, keys and rendering apply to it unchanged, with
`Settlement #<id>` where a surface must refer to a place it cannot name.

- **`Person.name` is `Optional<String>` and `Optional.empty()` means unknown.** It is optional canonical
  metadata, not identity, and not a display label. The distinction is structural rather than textual: a
  caller states a name or states there is none, and nothing in the model fills the gap
  ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)).
- **A name is never derived, generated or inferred.** Not from `PersonId`, not from a parent, a spouse, a
  household, a settlement, an occupation or a creation order, and not from any of the cultures,
  languages, religions or ethnicities this model does not have. There is no generator, and none is
  authorized.
- **A name is not a key.** Nothing indexes by one, looks one up, or refuses a duplicate; two people may
  carry the same name and remain two people, because `PersonId` is the identity.
- **The `Person #<id>` form is a rendering, not a name.** A diagnostic that needs to refer to somebody it
  cannot name derives that string from their id at print time, and a projected entity may be labelled
  with it. It is written to no record, no history fact, no save file and no command, and it is never read
  back — the only link between an entity and a person is `(PersonId, projectionEpoch)`.
- **A known name is immutable and so is an unknown one.** There is no `withName`, no `rename` and no
  `assignName`; a person whose name is unknown today may be named by a later cultural system, and
  nothing here pre-empts that decision.
- **The operator surface is deliberately stricter than the model's.** `person create`, `person cohort`
  and `person birth` still require a `<name>`, because an operator creating somebody is asserting that
  name. The looser form exists for rules, which may not know.

## Logical death

A person can die because the simulation decided so, with no world involved anywhere.

```java
recordLogicalDeath(PersonId id)      // refused for an already-dead person; never a roll or a cause
```

- **One terminal state, two authorities.** The projection-fenced `recordPersonDeath` exists because a
  physical notification must prove it names the current generation. The logical operation needs no
  proof because nothing physical claims anything, and it commits exactly the same dead record —
  keeping the id, name, settlement, birth time, kinship and projection history — and exactly the
  same one `PersonDied` fact, at the current tick.
- **Death is terminal and idempotent.** A person who is already dead is returned unchanged and no
  second fact is appended; the operation answers with a boolean so a caller can tell "recorded" from
  "there was nothing to record". An unknown id is refused like every other operation on an unknown
  person.
- **An active projection is invalidated by the same commit.** A dead person cannot have an active
  projection, so the fencing field is cleared in the same record; the adapter discards the stale
  entity through the existing lifecycle, and the `LivingDeathEvent` it may still deliver fails the
  alive check and cannot append a second death.
- **Nothing else moves but the pair.** Parent links, household membership, the home (a building
  id) and the settlement association are untouched, and so is every other person in the world. The one
  exception is the current pair: a death ends it, clears the one-sided link in the same commit, and keeps
  the relationship as one ended record dated at the death's tick
  ([ADR-0054](adr/0054-relationship-lifecycle.md)). Inheritance, succession, household restructuring
  and dependants are still effects nobody has decided, and are not part of the terminal transition.
- **No cause, no cadence, no clock beyond the tick.** Nothing calls the operation on its own, and
  there is no lifespan, aging threshold, disease, injury, starvation, accident or cause-of-death
  taxonomy. The operator command `person die <id>` calls the operation directly
  ([ADR-0018](adr/0018-logical-death.md)).

One logical death is O(people), because it is one mutation of `Persons` — the same copy-on-write
commit every person change pays — plus one constant-time history append; the physical and logical
authorities share that mutation. The parts are measured in
[PERFORMANCE.md](PERFORMANCE.md#measured-a-logical-death-is-one-person-commit-and-one-fact).

## Building

A logical building exists independently of any block that represents it. The smallest record that
can carry that claim is:

```java
record Building(
    BuildingId id, BuildingType type, SettlementId settlementId,
    WorldPosition anchor, int baseY, Construction construction, BuildingProjection projection)
```

- `BuildingId` is a deterministic `max(existing) + 1`, so a building's identity never comes from a
  block, a chunk or anything about the world it stands in.
- A building belongs to an existing settlement. Its anchor is a `WorldPosition` (a dimension and an
  x/z) plus a separate explicit `baseY`, because `WorldPosition` deliberately has no height.
- `createBuilding` places nothing and asks for nothing. The building exists, is owned, is
  persistent from that moment, and starts constructing. This is the property the whole slice exists
  to demonstrate.
- The two kinds of progress are separate records, and the order between them is enforced. See
  [Construction](#construction) below.
- The only physical state is `BuildingProjection`: one confirmed bit per blueprint cell, a status,
  and optionally the one conflict that stopped it. That is enough to resume a half-built
  projection and to tell an operator what is in the way, and deliberately not enough to rebuild the
  structure — because the structure is not what the building *is*.
- `BuildingBlueprint` is code, not save data: one fixed seventeen-cell hall, listed in a fixed
  order. Changing it changes what a future projection builds and cannot rewrite what an existing
  world believes it has.
- `requestBuildingProjection` is the separate, explicit step that asks for blocks. It is idempotent,
  and re-requesting after a conflict resumes from the cells already confirmed. It may be made while
  the building is still constructing: the request stands and the projection begins by itself when
  the construction finishes.
- Buildings are state, not a system. Nothing ticks them. The projection advances only when the
  adapter asks for work, on its own bounded cadence.
- `buildingWork`, `applyBuildingWork` and `applyBuildingWorkBatch` are how that work happens: the
  adapter asks for a bounded batch of cells, observes them, and hands the observations back. The
  batch form decides each building separately and applies them together, so one poll rebuilds the
  world's buildings once instead of once per building. `applyBuildingWork` remains the single-
  building form and is the same decision — see [ADR-0013](adr/0013-batched-projection-apply.md).

There is no construction worker, resource, staffing requirement, housing, upgrade, road, city
generation, rotation, variant or procedural architecture — a building neither needs an occupant to be
built nor gains one from being finished. The logical half — the construction counter, its cadence and
the gate it puts in front of the projection — is in [ADR-0012](adr/0012-logical-construction.md),
and the physical half — bounded per-cycle work, resumption, the conservative conflict rule and the
no-force-loading rule — is in [MATERIALIZATION.md](MATERIALIZATION.md) and
[ADR-0011](adr/0011-building-projection.md).

## Construction

A building is not finished when its blocks appear. It is finished when the simulation says so, and
the two events can be hours or days apart.

```java
record Construction(long work, long required)
```

- `work` and `required` are the whole record. **Complete is arithmetic** — `work == required` — not
  a stored flag, and `Construction.Status` (`not started`, `in progress`, `complete`) is derived
  from the two numbers for reporting. Two fields that could disagree are worse than one field that
  is computed.
- `ConstructionSubsystem` advances every unfinished building by one unit once every
  `INTERVAL_TICKS = 1000` ticks — one in-game hour — with a requirement of
  `DEFAULT_REQUIRED_WORK = 3`. A building declared now is finished in three in-game hours.
- The pass reads **nothing**: not `WorldView`, not a block, not a clock, not a random number. That
  is what lets a settlement finish being built in a chunk no player has ever been near, and it is
  tested with a `WorldView` whose every method throws rather than with a permissive stub.
- A finished building is left alone, and a pass that advances nothing does not even replace the
  collections it would have replaced.
- **The projection may not run before the construction is complete.** `Buildings.pendingWork` and
  `Buildings.applyWork` both refuse an unfinished building, `BuildingProjector` checks again before
  touching a level, and `Building` itself refuses a record whose projection is complete while its
  construction is not. The world may lag the model by as long as it likes; it may never lead it.
- A work unit is an abstract step of an abstract process. There is no labour, cost, resource,
  schedule or cause behind it, and the record says so rather than implying a model that does not
  exist. See [ADR-0012](adr/0012-logical-construction.md).

## Household

A household is a persistent group of people with a settlement and, optionally, a home. It exists
for the same reason a building does: it is a fact about the world that no block, entity or chunk can
hold.

```java
record Household(HouseholdId id, SettlementId settlementId, List<PersonId> members,
        Optional<BuildingId> home)
```

- `HouseholdId` is `max(existing) + 1`, like every other logical id, so it comes from no person, no
  building and no clock.
- The members are `PersonId`s in the order they joined, and the order is part of the record. A
  household enumerates the same way in every process because the list is carried explicitly rather
  than rebuilt from a set.
- The home is a **building id**, not a position. Where the building stands is the building's own
  record, so an `AT_HOME` person's anchor resolves through `person → household → building → anchor`;
  no x/z is duplicated into the person or the household. Membership and home assignment alone do not
  mean a member is currently at home ([ADR-0019](adr/0019-semantic-person-location.md)).
- **Nothing in the record can be materialized, loaded or unloaded.** A household whose every member
  is abstract, whose home has never been projected and whose chunks have never been loaded is a
  complete, normal household. This is the slice's whole claim, and it is the same claim the building
  slice makes, one level up.
- Membership is one fact, held in one direction: a household names its members, and "which household
  is this person in" is a scan ([ADR-0014](adr/0014-households.md)). There is no reverse field to
  keep in step, and no bed, no ownership, no rent and no economics.
- A dead person stays a member. The household keeps the identity of somebody who has died because
  the record is of who belonged to it, and removing them would be a modelling decision nobody has
  needed yet — V0 has no operation that removes a member at all.
- Households are state, not a system. Nothing ticks them, no subsystem reads them, and the only
  things that change them are the operator commands and whatever future rule gives a settlement its
  households ([ADR-0014](adr/0014-households.md)).

## `WorldPosition`

A dimension id plus X and Z block coordinates, bounded to the vanilla world limit. It is **not** a
`BlockPos` and it carries **no height** — the harder of the two omissions, because a v1/v2 file
does not contain terrain height at an anchor and so it cannot be defaulted. It is recorded in
[ADR-0004](adr/0004-settlements.md) so it stays a decision rather than an oversight.

## Randomness

`SimulationRandom` is an immutable value holding one `long` seed, with one method:

```java
long nextLong(long bound, long stream, long tick, long subjectId)
```

A value is a pure function of the seed and the coordinates naming it. Consequences worth stating,
because each is a failure mode made impossible rather than merely discouraged:

- **Stateless.** No cursor, so a restart cannot desynchronise the sequence and there is no position
  to persist beyond the seed. Save and reload continue the sequence by construction.
- **No global state.** No `static` mutable field, so two simulations in one JVM cannot perturb each
  other and no other code can perturb this one.
- **No wall clock.** The class has no time source and accepts no clock parameter.
- **Order-independent.** A value is addressed by id, not by visit order, so no collection's
  iteration order can reach a result.
- **Streams keep subsystems uncorrelated**, so capacity drift and any future random behaviour do
  not see the same numbers.

The surface is one method because one behaviour needed one method. [ADR-0010](adr/0010-deterministic-randomness.md).

## History

`WorldHistory` is an append-only, chronologically ordered sequence of typed facts that is itself
saved state. It is a record, not a mechanism: nothing subscribes to it, dispatches from it, or
rebuilds anything by replaying it. Its closed set currently contains `SettlementFounded`, carrying
the settlement as it was at founding, `PersonDied`, carrying the retained person as it was at the
one accepted death — from either authority, which is why there is one fact type and no cause — and
`PersonBorn`, carrying the newborn as the birth transaction created them — parent ids included, and
never rewritten by what happened later.

A founding fact must agree with the settlement it carries about founding time, and a birth fact must
name a person the world has, whose stored birth time is the fact's own tick; a person may hold at
most one birth fact. Both are checked on load, because a file where they disagree is not a file we
understand.

Founding, a person's one death (whichever authority recorded it) and each deliberate birth are
recorded. Population
movement, capacity drift, materialization, dematerialization and projection recovery are not: history
means "this was recorded", not "this can be deduced", and a fact per tick, projection or drift would
make history a running log of state wearing a domain model's clothes.

[ADR-0006](adr/0006-world-history.md).

## The world port

`WorldView` has two methods, and the narrowness is the point:

```java
long worldGameTime();                              // the game's own clock, readable, never used for cadence
boolean isChunkLoaded(int chunkX, int chunkZ);     // hasChunk: reports, never loads
```

There is no "all chunks", no "all entities", no collection-returning method, because that shape of
API is how a simulation acquires a per-tick global scan. `MinecraftWorldView` is the only
implementation and is a thin read-only adapter over one `ServerLevel`.

**Current state, stated plainly: no simulation subsystem calls `WorldView` at all.** The port
exists, is documented and is unused. That is honest and it is a good position — a simulation that
never asks about the world cannot accidentally load it. It also means the "simulation does not
depend on chunk loading" invariant is currently true *structurally* (there is no path from a chunk
to any result) rather than *by test* (no subsystem observes chunk state to be tested against).
[ADR-0002](adr/0002-module-boundaries.md).

## Persistence projection

`SimulationData` is the one persisted shape: `data_version`, `tick`, `seed`, settlements, people,
buildings, households, the ended pairs, history. It is deliberately not the live model — a projection
is a stable contract, the model is free to refactor. Schema is at version 24. See
[PERSISTENCE.md](PERSISTENCE.md) and [ADR-0003](adr/0003-persistence.md).

## What the model does not have

Absent, with the reasoning recorded rather than forgotten:

| Absent | Why |
| --- | --- |
| Demographics, births, families, NPC behaviour | A minimal `Person` proves identity, projection, a known birth time and terminal death from both authorities, a minimal `Household` proves persistent membership and residence, kinship records parentage and one spouse (plus the ended-pair store a death appends to), an occupation records one role with an optional workplace, a daily routine moves an employed person between that workplace and a home, and births and deaths now arrive from **registered rules rather than commands**: Fertility V1 and Mortality V1 on the demographic windows, the founding policy at a world's first write, and Pairing V1 forming relationships ([ADR-0043](adr/0043-fertility-v1-policy.md), [ADR-0044](adr/0044-mortality-v1-research.md), [ADR-0049](adr/0049-founding-population-policy.md), [ADR-0053](adr/0053-pairing-v1-policy.md)). Everything *behind* them remains absent: no ageing transition, no causes of death (deliberately), no pregnancy or gestation, no genetics or inherited traits, no marriage ceremony, divorce or separation, no widowhood or dependency mechanics beyond a pair ending at death, no genealogy query, inheritance or succession, no surnames, job assignment, wages, promotions, dialogue, AI or health. |
| A person's name, and anything derived from one | A person has a name today, and it is a label: not unique, never revised, never used to find or identify anybody, and never derived from anything the model knows. **The model has no source of names** — no generator, no list, no culture, language, religion or ethnicity, no given/family/lineage structure, no patronymic, matronymic, clan name, title, alias or nickname, no transliteration, and no rename operation. It is also not known whether a person a *rule* creates may have no name at all: that is decided ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)) and not yet built, so today every person the model holds has a name an operator or a test supplied ([Reproductive identity](#reproductive-identity)). |
| Gender, social role, legal status, health and reproductive capability | A person now records a coarse biological classification ([Reproductive identity](#reproductive-identity)) and that is the whole of what the model knows about a body. It is **not** a gender identity, a social gender role, a legal sex, a legal majority, a fertility eligibility, a gestational capability or a health state, and nothing may read a social, legal or occupational attribute off it in either direction — a descriptive biological fact that quietly becomes a permission is how a model acquires a policy it never decided. No pregnancy, no gestational subject, no genotype and no inherited trait exist, so a later pregnancy must **store** who gestated rather than infer it from a parent's stored biology. There is also no capability method at all: `BiologicalSex` has no `canPregnant()` ([ADR-0040](adr/0040-reproductive-identity.md)). |
| Buildings, jobs, terrain, resources, food, economy, trade | Their producing systems do not exist. Guessing their shape produces fields that are wrong in ways that are expensive to unpick once on disk. Households deliberately carry no wealth, rent, ownership or inheritance for the same reason, an occupation deliberately carries no wage, skill, output or employer beyond an optional workplace building ([ADR-0020](adr/0020-occupation.md)), and the daily routine deliberately carries no commute, travel time, road, path, staggered or profession-specific shift, meal, sleep, sickness absence, school, guild, market or military duty ([ADR-0021](adr/0021-work-routine.md)). The resource ledger, its one producer and its one consumer are the parts of an economy that *are* here, deliberately: a closed vocabulary, whole-number quantities, exact credit and debit, a daily harvest that is `min(labor, capacity)` and nothing else, and a daily demand that is one unit per living household member and nothing else — no fields, crops, soil, seasons, weather, livestock, tools, spoilage, storage, quality, price, market, trade, transport, tax, wealth or currency behind either, no worker productivity rate, and no household that owns a share or a pantry of anything. Two kinds is a proof that a set works, not a commodity taxonomy ([ADR-0022](adr/0022-resource-ledger.md), [ADR-0023](adr/0023-food-production.md), [ADR-0024](adr/0024-household-consumption.md)). |
| Hunger, starvation, nutrition, health, mortality from shortage | Consumption exists and a shortfall is computed, so a settlement can end a day at zero food — and then nothing happens. There is no shortage counter, no hunger state, no health effect and no effect on population, birth or death, and no history fact records that a settlement was short. The gap is the *consequence* of running out, not the accounting of it, and it is a modelling decision about people ([ADR-0024](adr/0024-household-consumption.md)). |
| Age, pregnancy, profession and household-size effects on demand; rationing, unequal distribution, household pantries, charity, theft, taxation | The demand rule is one unit per living member per day and the stock is pooled at the settlement. A shortage is now *divided* in proportion to household size, so the model can say **which** households went without and by how much — but it still cannot say who inside a household ate, because the split is not modelled. No ration, no priority, no eligibility test and no social order exist: proportionality is the one rule that needed no judgement about who to favour, and choosing a different one is a decision about what the model optimises ([ADR-0025](adr/0025-household-food-allocation.md)). |
| Starvation, hunger, health, mortality, illness, fertility, migration pressure, cumulative deficit, per-person hunger | A household now **remembers** its last daily allocation, how long it has been short, and the demand and allocation summed over its current shortage episode ([ADR-0026](adr/0026-household-food-security.md), [ADR-0027](adr/0027-shortage-episodes.md)), which is what the next decision needs in order to be made against a number. But nothing reads that record: a household can sit at `NONE` for a hundred consecutive days and every one of them is alive, employed and counted. The accounting is complete and the consequence is deliberately unwritten, because what a shortage does to a person is a modelling decision that has to earn its own decision record. |
| Household formation | A living person in no household demands no food at all, so a settlement's demand is a lower bound on what its people need. The gap is reported in `/citystates resource info` rather than hidden, and deciding who gets a household and when is its own decision ([ADR-0024](adr/0024-household-consumption.md)). |
| Territory, kingdoms, politics, war, weather, disasters | Same. Recorded in [ADR-0004](adr/0004-settlements.md) as a deliberate omission. |
| Movement of any kind | Nobody travels yet, so there is nothing to route; the three semantic placements are not a travel system. A person whose location changes changes it outright, and the routine's home-to-work change is a change of state, not a journey. |
| Deletion of settlements | The moment a settlement can cease to exist, `max(id) + 1` needs a persisted high-water mark — a schema change. |
| A spatial index | V1 interest has one concrete access pattern: for each person, test current player snapshots against the person's resolved semantic anchor once per second. It is an O(players × people) adapter scan whose measured cost is recorded in [PERFORMANCE.md](PERFORMANCE.md). A chunk bucket or other index is deferred until that scan is a measured bottleneck or a second feature needs the same query. |
| Networking | The simulation is server-authoritative with no client counterpart. |

## Open questions

Recorded so they stay decisions:

- **What location states and movement rules come next?** The persisted set is now
  `AT_SETTLEMENT`, `AT_HOME(householdId)` and `AT_WORK` ([ADR-0019](adr/0019-semantic-person-location.md),
  [ADR-0021](adr/0021-work-routine.md)). Travel, temporary destinations, a location that is a path
  rather than a place, multiple homes, staggered or per-kind shifts and finer-grained places need
  distinct semantics and transitions rather than overloading these.
- **What does the routine become?** V0 has two phases, one boundary rule and no content: what a
  person does at work, how long the commute takes, whether shifts differ by role or building, and
  what happens to a worker whose building is destroyed are each separate decisions with their own use
  cases ([ADR-0021](adr/0021-work-routine.md)).
- **What does an occupation become?** V0 records one role and an optional workplace, and derives a
  settlement's labor from its living people; nothing produces, consumes, pays or schedules. Wages,
  taxes, skills, promotions, hiring, unemployment dynamics, production and a workplace AI are each a
  separate decision with its own use case, and so is the profession taxonomy that would replace the
  three-value vocabulary ([ADR-0020](adr/0020-occupation.md)).
- **What owns settlement mutation beyond population and drift?** Founding is `WorldSimulation`;
  population and capacity are their subsystems. Rename, move, merge and destruction have no owner
  and need one explicitly.
- **What eventually moves a capacity for a real reason?** Terrain, soil, a build, a disaster. The
  first such system gets a narrow domain operation.
- **How do resources and subsistence capacity become one system?** Both halves now exist and neither
  has a consequence: a harvest is `min(labor, capacity)` and is trusted, one unit per living
  household member is eaten each day, what could not be allocated is recorded per household with its
  shortage streak, and a settlement can report how many people that reached. What is still missing is
  the **effect** — nothing gets hungrier, sicker, slower or likelier to die, nothing grows or shrinks
  because of a shortage, and a settlement with a million stored units is not better off in any
  behavioural sense than one with none. Food / Subsistence V1 has to decide what a shortage *does*
  (to a person, a household, a settlement's growth), whether capacity survives as a separate concept
  or becomes a consequence of food, and whether stored food should influence capacity at all
  ([ADR-0022](adr/0022-resource-ledger.md), [ADR-0023](adr/0023-food-production.md),
  [ADR-0024](adr/0024-household-consumption.md), [0028](adr/0028-settlement-food-stress.md)).
- **Does the second random behaviour belong in `SimulationRandom`?** One method was sized for one
  consumer. A second consumer has to decide that, needs its own stream, and is worth persisting.
- **What grows a population, and by what rules?** A birth is one deliberate transaction and nothing
  calls it on a cadence; since E4.3 retired the legacy aggregate writer, nothing else creates a person
  either, and an unattended world simply keeps the people it has. The first rule that creates people by
  itself — a fertility model, a founding rule that populates households, an immigration story — has to
  decide who, how often and when, and gets its own decision. What is no longer open is *how* such a rule
  reaches the world: it observes and proposes through the demographic seam, and the birth transaction
  commits ([ADR-0017](adr/0017-birth-transaction.md), [ADR-0035](adr/0035-demographic-authority.md),
  [ADR-0038](adr/0038-demographic-seam.md)).
- **What kills a person, and when?** A logical death is one deliberate operation and nothing calls
  it on a cadence: there is no lifespan distribution, aging threshold, disease, injury, starvation,
  accident or cause-of-death taxonomy. The first rule that decides a death by itself — a mortality
  model, a war, a famine — owns that decision, and the operation it would call already exists, reached
  the same way a birth is: propose through the demographic seam, let the logical-death transaction
  commit ([ADR-0018](adr/0018-logical-death.md), [ADR-0038](adr/0038-demographic-seam.md)). The pair a
  death ends is the one effect that *is* decided ([ADR-0054](adr/0054-relationship-lifecycle.md)); the
  rest of a death's effects — household restructuring, dependency, inheritance and succession — are all
  still undecided.
- **What should `WorldPosition` represent as the world grows?** It is still only a dimension and
  horizontal anchor, without height or extent; a semantic location does not change that.
