# City States

A Minecraft Java mod for a living world: settlements, kingdoms, economies, conflicts and history
that evolve on their own. The player is an ordinary participant in that world, not its centre.

**Status: the first cause that is not a rule.** Settlements exist as data — identity, name, founding
time, a dimension-aware location, a population and a subsistence capacity — the world records that
they were founded, chronologically, and at every simulated day boundary each settlement moves one
person **towards** the number its conditions can sustain, whether or not a player is watching. A
settlement starts with 100 people and capacity 200, so it grows to equilibrium; every ten in-game
days its capacity drifts by at most one, because conditions change. That drift is seeded and
deterministic: the same world always evolves the same way, and a restart continues where it left
off. Everything persists, survives a restart and validates itself. The drift is deliberately
artificial — a placeholder until farming, resources, weather and trade give the number a real
cause. A minimal persistent `Person` now proves the next boundary: the logical person exists without
an entity, carries one of two semantic locations (its settlement or its household's home building),
and materializes as a villager when nearby server-side player interest makes that anchor relevant.
It remains projected through a hysteresis band, dematerializes when nobody is relevant, and can
materialize again with the same `PersonId` even if the entity UUID changes. A home location survives
unprojected, unloaded or obstructed terrain; only the physical projection waits for a ready chunk.
A logical `Building` exists with no
blocks at all and can be finished *constructing* on simulated time alone, in a chunk nobody has
ever loaded, with its physical projection left as separate, bounded, optional catch-up work. A
`Household` then gives the model its first relation between persistent things: a group of people in
one settlement that may live in one building, persisted and derivable without any member being
materialized, any home being projected or any chunk being loaded. Kinship adds the first relation
*between two people*: a person may name up to two parents and one spouse by `PersonId`, each relation
is held in exactly one canonical direction, and it survives abstraction, save/reload and death
without touching an entity, a chunk or a household. A person may also carry a known birth time, and
an age is a subtraction from the simulation clock rather than a stored field: nobody is ever ticked
older, advancing time does no per-person work, and a person that predates the field keeps an
*unknown* birth instead of being given an invented one. Those ticks now have one human reading,
defined in one place: a human day is the clock's own day, a human year is 365 of them, and an age is
derived on demand rather than stored — which is what any later life rule reads. An employed person
with a home now keeps a daily routine: a third of each logical day at a logical `AT_WORK` location that resolves through the
workplace already on their occupation, derived from the tick rather than stored, moved twice a day
by a coarse subsystem pass and never by a per-tick timer. A birth is now one transaction: it creates
one person with a birth time at the current tick, records both parents, joins the newborn to a
household and appends exactly one durable `PersonBorn` history fact — and a refused birth changes
nothing at all, not even consuming the identity it would have used. A person can now also die for a
purely logical reason: the same terminal dead record and the same `PersonDied` fact an entity's
death commits, with no entity, chunk or player involved at all, and a repeated request appends
nothing. A settlement now owns a **resource ledger**: a closed set of kinds (`food`, `timber`) with
whole-number quantities, credited and debited through domain operations that refuse an overdraft,
an overflow or a non-positive amount and leave the world untouched when they do. It is a count of
things a settlement holds, held on the logical settlement record — no chest, no item stack, no
container, no coordinate, no chunk and no entity anywhere in it — and it survives save, reload and a
world in which nothing has ever been loaded. Food can now also be **produced on its own**: once per
logical day every settlement harvests `min(2 × living laborers, 1 × subsistence capacity)` units
and credits them to its own ledger, from persistent people who hold the productive occupation and
from nothing else. It is a count of abstract logical units, not kilograms or meals; no RNG, no
per-worker timer, no chunk, no entity, and a worker counts whether or not they are at work.
Subsistence capacity is now a *productive* input as well as a demographic one — it bounds the harvest
— and food now has a sink as well as a source: once per logical day, on the same boundary and
guaranteed *after* production, every living member of every household demands one abstract unit and
the settlement's pooled ledger pays as much of that as it can afford. Membership and liveness are
the whole rule, so occupation and location change nothing; a dead member stops eating but stays a
member; a living person in no household demands nothing, so a settlement's demand is a lower bound
and that gap is named rather than hidden. Insufficient food is not an error — the affordable amount
is worked out first, so the ledger never goes negative and an empty store simply eats nothing. And a
shortage is now **shared**: each household is given a share in proportion to how many living members
it has, with the leftover single units decided by a stated rule rather than by anything about the
world's memory layout, and `sum(given) == consumed` exactly. **FOOD can now be produced, stored,
eaten and fairly divided, but running out still has no consequence**: population growth does not
depend on it, and a settlement with a million food and one with none still grow alike.
There is still no travel, pregnancy, fertility, marriage ceremony, divorce, inheritance,
hiring, wage or economy simulation, no starvation, hunger, nutrition, spoilage, market,
trade or transport, no household pantry or rationing, no population growth that runs by itself, no
lifespan, mortality cadence or cause of death, and no calendar or era. A person does have one coarse,
derived reading of their age — `CHILD`, `ADULT` or `ELDER` — and nothing acts on it yet, and one coarse
**stored** biological classification (`male`, `female`, `intersex`, or honestly unknown) that nothing acts
on either and from which nothing infers a gender, a role, a capability or an eligibility
([ADR-0040](docs/adr/0040-reproductive-identity.md)).

## Target platform

| | |
| --- | --- |
| Minecraft | **26.2** |
| Loader | **NeoForge 26.2.0.88** |
| Java | **25** (what Minecraft 26.2 ships) |
| Build | Gradle 9.2.1 + [ModDevGradle](https://github.com/neoforged/moddevgradle) 2.0.147 |
| Mod id | `citystates` |

Reasoning, evidence and revisit triggers: [docs/adr/0001-target-platform.md](docs/adr/0001-target-platform.md).

## Layout

```
simulation/   pure-Java simulation core. No Minecraft, NeoForge or Mojang types, ever.
  .../settlement/   Settlement, SettlementId, Settlements, DemographicCoverage,
                    SubsistenceDriftSubsystem, FoodProductionSubsystem,
                    WorldPosition, WorldDimension
  .../person/       Person, PersonId, PersonLocation, Occupation, OccupationKind, Persons,
                    RoutineMove, WorkRoutineSubsystem; projection lifecycle, semantic location,
                    occupation, the daily work routine, kinship, birth time, death
  .../building/     Building, BuildingId, Buildings, blueprints, construction and projection
  .../household/    Household, HouseholdId, Households (members and an optional home)
  .../resource/     ResourceKind, ResourceLedger (a settlement's accounted quantities)
  .../demography/   DemographicSeam, DemographicTransition, DemographicOutcome (the seam a
                    demographic rule decides through; the canonical transactions commit)
  .../history/      HistoricalFact, SettlementFounded, PersonDied, PersonBorn, WorldHistory
  .../data/         SimulationData, PersistedFields, migration chain
  SimulationRandom, SimulationContext, WorldSimulation at the root
neoforge/     NeoForge glue: mod entry point, server lifecycle, persistence codec, operator
              commands, bounded person-interest policy, one person-projection adapter/entity
              and its renderer.
docs/adr/     architecture decision records 0001–0038 (the platform, module boundaries and
              persistence first, then one record per decision since) — every record is
              authoritative, never rewritten, and routed by docs/adr/README.md, which indexes all
              36 in one line each and maps who superseded whom
docs/         README.md (the router: one route from a task to the smallest set of documents that
              carry its truth, and the five kinds of document kept apart),
              OWNERSHIP.md (the contract layer: what each domain owns, what it does not, and the
              nine boundaries between neighbours),
              ROADMAP.md (the era layer for Roadmap I, COMPLETE / FROZEN, with its campaigns,
              slices, exit gate and freeze record),
              ROADMAP-II.md (the era layer for Roadmap II — Living Civilization, ACTIVE, with its
              campaigns, dependency order, exit gate, research boundary and non-authorization),
              ARCHITECTURE.md (principles), SIMULATION.md (the model as it is),
              MATERIALIZATION.md (current person V1 slice and remaining north star),
              PERFORMANCE.md (measured results), PERSISTENCE.md (schema runbook),
              TESTING.md (invariants and layers), provenance.md
docs/research/ large-scale-simulation.md (candidate techniques; research, not policy)
AGENTS.md     hard rules for coding agents
```

Start with [docs/README.md](docs/README.md) — the router. It takes one task to the smallest set of
documents that carry its truth, and it keeps five kinds of document apart: the project's **laws**, the
**contracts** between owners, the **decisions** that explain why, the **current implementation**, and
the **roadmap** that says what is authorized.

From there, the era you are working in decides what may be built:
[docs/ROADMAP-II.md](docs/ROADMAP-II.md) for `Roadmap II — Living Civilization`, which is active and
where the current work is authorized, and [docs/ROADMAP.md](docs/ROADMAP.md) for `Roadmap I` — closed
and frozen, and the record of the foundation. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) states the
principles and labels every claim as current, north star, or research, and the
[ADRs](docs/adr/) are the authority on *why* and are never rewritten.

The split is not cosmetic. `:simulation` compiles, is tested and can be reasoned about with no
game, no world and no server; `:neoforge` is the only module that knows Minecraft exists. The
build enforces the boundary: `./gradlew :simulation:checkNoMinecraftReferences` fails if the core
ever references a Minecraft or NeoForge type. See [docs/adr/0002-module-boundaries.md](docs/adr/0002-module-boundaries.md).

## Invariants

These are the rules the rest of the project will be held to. They are cheap to keep now and
expensive to retrofit later.

1. **Simulation logic is separable from Minecraft.** The core is a plain library with a
   deterministic tick. Enforced by the build, not by convention.
2. **Authoritative simulation state is server-side.** The simulation is advanced from the server
   tick only, and persisted server-side (`<world>/data/citystates/simulation.dat`). There is no
   client-side simulation and no client-owned state. A `PersonId` is allocated by the pure core;
   a materialized villager carries it as metadata and its entity UUID is never the person's identity.
3. **No per-tick or global world scanning.** Cadence is declared per subsystem, the world is read
   through narrow ports rather than iterated, and the world port deliberately exposes no
   collection-returning methods. Person V1 does one bounded server-side interest scan per second
   over logical people and online-player snapshots; it scans no world entity/chunk collection and
   never loads a chunk. See [docs/adr/0002-module-boundaries.md](docs/adr/0002-module-boundaries.md).
   Corollary, and the reason settlements can exist today: **state is not a system.** A settlement
   does not tick, nothing iterates settlements per tick, and a world with a thousand of them costs
   the same to tick as an empty one. The world's first autonomous behaviour follows the same rule:
   population is updated once per simulated day by a subsystem, which is zero per-tick cost and one
   O(n) pass per day; capacity drifts once every ten days, also off the tick loop. Neither a
   settlement nor its randomness is ever consulted between its own cadence. See
   [docs/adr/0007-population.md](docs/adr/0007-population.md) and
   [docs/adr/0010-deterministic-randomness.md](docs/adr/0010-deterministic-randomness.md).
4. **Persistent data is versioned from day one.** Every save file carries a `data_version`, only
   forward migrations are allowed, and unreadable data is never overwritten. See
   [docs/PERSISTENCE.md](docs/PERSISTENCE.md) and [docs/adr/0003-persistence.md](docs/adr/0003-persistence.md).
5. **History is a record, not a mechanism.** Facts are typed, appended in time order and saved as
   state; nothing subscribes to them, dispatches them, or rebuilds anything from them. There is no
   event bus and no event sourcing here, and adding one has to be a decision with a use case. See
   [docs/adr/0006-world-history.md](docs/adr/0006-world-history.md).
6. **The simulation is the only writer of its own state.** The operator commands are glue over the
   simulation, not a second way in: every one of them that changes anything calls a
   `WorldSimulation` operation, and there is no command that can do what the model cannot. See
   [docs/adr/0008-admin-commands.md](docs/adr/0008-admin-commands.md).
7. **A number needs a reason.** Population moves towards each settlement's subsistence capacity
   rather than rising unconditionally, so a settlement can be growing, shrinking or at equilibrium
   and that is a visible, testable state. Capacity is a validated, persistent field with **no public
   mutator** — only the simulation's own coarse drift changes it, and no admin command can set it.
   See [docs/adr/0009-subsistence-capacity.md](docs/adr/0009-subsistence-capacity.md).
8. **Randomness is reproducible or it is a bug.** A draw is a pure function of a persisted seed, the
   subsystem's stream, the simulation tick and a subject's id — stateless, so a restart cannot
   desynchronise it and there is no wall clock, global state or iteration order anywhere in the
   path. Two worlds with one seed evolve identically; two seeds diverge. See
   [docs/adr/0010-deterministic-randomness.md](docs/adr/0010-deterministic-randomness.md).
9. **Tests are part of the foundation.** The core has unit tests that run in under a second with
   no game, the glue's codec is tested against real NBT without launching one, and the whole chain
   is verified by launching the dev server. See [docs/TESTING.md](docs/TESTING.md).
10. **The world and the model are allowed to disagree, in one direction only.** A building is
    finished when the simulation says so — hours before its blocks exist, in a chunk nobody has been
    near — and a projection may only add, never take, and may never run ahead of the building it is
    projecting. What a player built in the way is preserved and reported, not resolved. See
    [docs/adr/0011-building-projection.md](docs/adr/0011-building-projection.md) and
    [docs/adr/0012-logical-construction.md](docs/adr/0012-logical-construction.md). A poll decides
    every building separately and applies them together, so the cost of a cycle follows the
    buildings that have work rather than the buildings that exist
    ([ADR-0013](docs/adr/0013-batched-projection-apply.md)).
11. **A relation between persistent things is persisted, not deduced.** A person belongs to a
    household because the model was told so, and a household lives in a building because the model
    was told so. Neither needs the other to be materialized: a household with no member in the
    world, no blocks in its home and no chunk loaded anywhere near it is an ordinary household, and
    residence is a chain of ids — person, household, home building, anchor — rather than a
    coordinate copied into a person. A migration that meets a world predating households starts it
    with none, because who lives with whom cannot be read off who shares a settlement. See
    [docs/adr/0014-households.md](docs/adr/0014-households.md).
12. **No third-party code without provenance.** Source, licence and what we took must be recorded
    in [docs/provenance.md](docs/provenance.md) before code is copied.
13. **An age is derived, never stored.** A person may carry a known birth time — one optional point
    on the same logical clock as everything else — and their lifetime at any time is the clock minus
    the birth. Nothing runs to age anybody, no person is rewritten by time passing, and a person that
    predates the field keeps an unknown birth rather than being given a derived one. Elapsed ticks
    stay canonical; what they mean for a life is defined once in `HumanTime` — a human day is the
    clock's day, a human year is 365 of them, and an age is completed days and years derived on
    demand — and there is still no calendar and no named date. What that age *means* is one coarse,
    derived reading — `CHILD`, `ADULT` or `ELDER`, with a derived and equally unpersisted notion of
    age dependency — and nothing is stored, scheduled or wiped because somebody crosses a boundary.
    See [docs/adr/0016-temporal-identity.md](docs/adr/0016-temporal-identity.md),
    [docs/adr/0036-human-time.md](docs/adr/0036-human-time.md) and
    [docs/adr/0037-life-stages.md](docs/adr/0037-life-stages.md).
14. **A relation between two persistent people has one canonical owner.** A person's parents are
    stored on the child, in the order they were assigned; a spouse pair is stored once, on the
    lower id, and the other endpoint's answer is derived from that one field — so no relation can be
    one-sided after an operation, a save or a restore, and no second copy can disagree. Kinship is
    ids only: it requires no entity, chunk, household or location, death keeps it, and it records no
    history. See [docs/adr/0015-kinship.md](docs/adr/0015-kinship.md).
15. **A domain change that spans several pieces of state commits them together or not at all.**
    A birth creates one identity with a known birth time, records both parents, joins a household
    and appends exactly one `PersonBorn` fact in one `WorldSimulation` operation, which checks every
    condition before its first write — so a refusal consumes no id and leaves no half-born person,
    and the fact's snapshot keeps saying what was true when the birth happened. See
    [docs/adr/0017-birth-transaction.md](docs/adr/0017-birth-transaction.md).
16. **Death is one terminal state with two authorities.** An entity's death is accepted only when it
    names the exact current projection generation; a logical death needs no world at all, because
    the simulation itself decided the person died. Both commit the same dead record and exactly one
    `PersonDied` fact, an active projection is invalidated by the same commit so a later stale
    notification cannot add a second one, kinship and household facts survive, and a known birth
    time survives with the lifetime at death derivable from it. See
    [docs/adr/0018-logical-death.md](docs/adr/0018-logical-death.md).
17. **A person's location is semantic, closed and independent of projection.** `AT_SETTLEMENT` uses
    the person's existing settlement association; `AT_HOME` carries only a household id and resolves
    through its home building to the logical anchor. Membership does not imply residence, a schema
    14 or older person migrates without invented whereabouts, and terrain readiness cannot rewrite
    the logical claim. Death freezes the last location: a dead person may not be placed at all, even
    at the location they already hold, while a living person repeating theirs stays a no-op. See
    [docs/adr/0019-semantic-person-location.md](docs/adr/0019-semantic-person-location.md).
18. **A person holds one occupation, and a settlement's labor is derived from its people.** The role
    is one of a three-value vocabulary with an optional logical `BuildingId` workplace — never a
    coordinate, chunk or entity — and assigning one requires the person and the building to exist in
    the same settlement while touching no household, kinship, location or building state. Dead
    people keep their last occupation as history, are excluded from labor, and can be neither given
    a role nor cleared — the refusal does not depend on what is being written — while a schema 15 or
    older person migrates unassigned, because a home or a finished building is not evidence of
    employment.    No settlement total or workplace head count is stored. See
    [docs/adr/0020-occupation.md](docs/adr/0020-occupation.md).
19. **An employed person follows a daily routine derived from the clock.** One third of the logical
    day is spent `AT_WORK` and the rest at home, decided by `tick % TICKS_PER_DAY` against two named
    constants — so a person carries no schedule, no phase and no next-transition time, and the day
    costs nothing on 23,998 of its 24,000 ticks. `AT_WORK` stores no building id at all: it resolves
    through the workplace already on the occupation, which is why losing that workplace is refused
    rather than leaving a location that names nothing. The routine creates no household, home, job or
    workplace, moves no dead person, records no history fact, and ends a stale projection in the
    same commit a logical death does. See
    [docs/adr/0021-work-routine.md](docs/adr/0021-work-routine.md).
20. **A settlement owns a ledger of integral resource quantities, and it is not a chest.** Each
    settlement carries a closed set of kinds — `food` and `timber`, a proof rather than a taxonomy —
    with whole-number `long` counts, written only by the ledger's own arithmetic. A credit is
    overflow-safe, a debit larger than the quantity held is **refused rather than clamped**, a
    movement of zero or less is refused, and every refusal leaves the world byte for byte as it was
    because the arithmetic is finished before the record is replaced. There is no chest, item stack,
    container, coordinate, chunk or entity anywhere in the model, and no chest, so the quantities
    are readable and correct with every chunk unloaded. Enumeration follows the vocabulary's
    declaration order rather than the write order, and two ledgers holding the same amounts are
    equal. Subsistence capacity still governs population and is deliberately **not** reconciled with
    food: a settlement with a million food grows exactly as fast as one with none. See
    [docs/adr/0022-resource-ledger.md](docs/adr/0022-resource-ledger.md).
21. **A settlement harvests food autonomously, from its conditions and its living labor.** Once per
    logical day it produces `min(2 × living laborers, 1 × subsistence capacity)` units and credits
    them to its own ledger — the first system in the model that creates anything. Both bounds are
    real, so a settlement short of workers is labor-limited and one with plenty is limited by its
    conditions. **Population is not an input**: the term is counted from persistent people holding
    the `laborer` occupation, and a craftsman is deliberately not a producer. A worker counts whether
    or not they are at work, are materialized, or have a chunk loaded, because the daily routine is a
    location system and the ledger must not depend on its phase ordering. No RNG, no per-worker
    accumulator, no persisted timer, and a reload mid-day changes nothing. The pass is linear — one
    walk of the people, one rebuild of the settlement collection — which a measurement earned: the
    obvious per-settlement loop costs 6.4 s and 10.6 GiB at 10,000 settlements. See
    [docs/adr/0023-food-production.md](docs/adr/0023-food-production.md).
22. **A settlement's households eat from its ledger, once per logical day, on the same boundary —
    and production is guaranteed to run first.** Each living member of each household demands one
    abstract unit of food per day, pooled and paid from the settlement's single ledger, which stays
    the only store: there is no household pantry and no private share. Membership and liveness are
    the *whole* criterion, so occupation, location, materialization and age change nothing, and a
    dead member stops demanding while remaining a member forever. **A living person in no household
    demands nothing**, so a settlement's demand is a lower bound; that gap is named in the command
    rather than papered over, and household formation is a later task's decision to make
    deliberately. Insufficient food is **not a failure**: the affordable amount is computed before
    anything is requested, so the ledger never goes negative, an empty store simply consumes nothing,
    and the pass still succeeds. Production's order is a checked invariant — the world refuses to
    start if its subsystems are registered out of order — so a day's harvest is available to eat
    that same day. **A shortfall does nothing yet:** no hunger, health, mortality or effect on
    population, and nothing is recorded as a fact. The pass walks the households once and applies
    every debit in a single batch, measured at 15.4 ms and 73 MiB for 10,000 settlements against
    6.5 s and 10.6 GiB for the naive loop. See
    [docs/adr/0024-household-consumption.md](docs/adr/0024-household-consumption.md).
23. **A settlement's shortage is shared between its households in proportion to their members, and
    the share is a number rather than an idea.** Each household receives
    `floor(demand × consumable / totalDemand)`, and the leftover single units go to the largest
    remainders with ties broken on `HouseholdId`. So `sum(allocated) == consumable` exactly: the units
    either went to households or they stayed in the store, and the record checks that in its own
    constructor, because an implementation one unit out would put food in a save file that disagrees
    with itself. **Nothing is prioritised** — no ration policy, no eligibility, no social order, and
    no household ends up owning what it was given: proportionality is a statement about *who absorbs
    a shortage*, not about who deserves food. The arithmetic is exact in `long` or the allocation is
    **refused**; there is no floating point, no saturation and no second algorithm behind a threshold.
    The order the households are walked in cannot reach the answer: the result is a function of the
    *set* of demands, which a randomized test asserts as record equality. The result is a value, not
    state — nothing is persisted, so a settlement's food need not be divided again from a stored
    ration. The ranking is settlement-local and was measured before it was left alone: 1.2x per
    household going from 2 to 128 households per settlement at constant world size, so no index, cache
    or partial selection was added. See
    [docs/adr/0025-household-food-allocation.md](docs/adr/0025-household-food-allocation.md).
24. **A demographic rule decides and the canonical transaction commits, and nothing else may move who
    exists.** A rule observes through a derived, read-only seam — immutable records, the current time,
    one addressed draw — and records a proposal that changes nothing by itself; the world runs each
    proposal through the birth transaction or the logical-death transaction in proposal order and
    reports it committed or refused, and a refusal leaves no identity allocated, no count moved, no
    membership changed and no fact appended. A proposal is never persisted, an evaluation records no
    history, and no rule is registered yet — so nothing in a running world is born or dies on a cadence,
    and no subsystem exists to make it so. See
    [docs/adr/0038-demographic-seam.md](docs/adr/0038-demographic-seam.md).

A household now **remembers** what it was given. The daily pass hands it the allocation it already
computed for it — one calculation, so the number debited and the number remembered cannot disagree —
and the household keeps a small set of integers: the demand and allocation of its most recent
completed day, how many consecutive days it has been short, and the demand and allocation summed
over those same days — its **current shortage episode**. `shortfall`, the episode's shortfall and
the `FULL`/`PARTIAL`/`NONE` reading are *derived*, never stored, because each is recomputable from
the integers. A partial day and a
zero-allocation day both extend the streak, and the stored pair is what keeps their severity
distinguishable; a household with no living members is not starving, so a zero-demand day **clears**
the streak and the episode. A fully supplied day ends the episode, and an ended one is not kept —
this is the current unresolved episode, not a history. A household from an older save file is
**unobserved** rather than fed, because yesterday's
demand cannot be recovered from today's store and nothing is inferred in its place; and a household
whose shortage is already running keeps its known streak and admits that the episode's earlier depth
is unknown, rather than having a number invented for it.

**Nothing follows from that record.** No rule reads it: a household at `NONE` for a hundred
consecutive days — a hundred days of 0/6 — is alive, employed and counted. The accounting is
complete and the consequence is
deliberately unwritten, because what a shortage does to a person is a modelling decision that has to
earn its own decision record. See
[docs/adr/0026-household-food-security.md](docs/adr/0026-household-food-security.md) and
[docs/adr/0027-shortage-episodes.md](docs/adr/0027-shortage-episodes.md).

The settlement can see what its households see. A derived view — persisted nowhere, computed on
demand — sums them into how many households are short, how many living people live in them, what
they asked for and received on the last day, and how long the longest running shortage has lasted,
with episode depth split into known and unknown. It distinguishes isolated hardship from widespread
sustained deprivation, and it is still not a famine declaration: no label, no score, and no claim
that anyone named in it personally went without. See
[docs/adr/0028-settlement-food-stress.md](docs/adr/0028-settlement-food-stress.md).

## Build, test, run

```bash
./gradlew build              # both modules, correctness tests, the boundary check
./gradlew :simulation:test   # the fast lane: the whole simulation core, no Minecraft involved
./gradlew :neoforge:test     # the persistence boundary: real codec, real NBT, no game launched
./gradlew performanceTest    # the committed measurement harnesses; slow, needs 4 GB
./gradlew :neoforge:runClient
./gradlew :neoforge:runServer
```

`build` produces `neoforge/build/libs/citystates-<version>.jar`, which contains the core's classes
folded in, because a NeoForge mod is loaded from a single jar.

`build` deliberately does **not** run the measurement harnesses. Those live in their own source
set (`simulation/src/performanceTest/java`) and build 100,000-settlement and million-person
fixtures, so they need a 4 GB worker heap and about four minutes — the correctness suite runs at
Gradle's default heap in about forty-five seconds. The split is structural rather than a filter, so
a large fixture cannot creep back onto an ordinary build. See
[docs/TESTING.md](docs/TESTING.md#correctness-and-measurement-are-different-tasks) and
[docs/PERFORMANCE.md](docs/PERFORMANCE.md#running-the-harnesses).

## Server commands

Developer and administrative tooling, server-side, gated at the vanilla **gamemaster** operator
level. Not gameplay, and deliberately not a framework.

```
/citystates status                      clock, schema, subsystems, counts, random seed, persistence
                                        (including the four persistence generations and the
                                        promoted / fallback / failed write counters)
/citystates list                        one line per settlement, with population of capacity
/citystates info <id>                   one settlement, including the history about it
/citystates labor <settlement-id>       living workers, by occupation kind and by workplace
/citystates found <name> <x> <z> [dimension]
/citystates person create <name> <settlement-id> <sex>
/citystates person cohort <name> <settlement-id> <count> <sex>
                                        many identities in one commit, named "<name> 1".."<name> N";
                                        no birth, household, occupation or history is invented
/citystates person birth <name> <sex> <first-parent-id> <second-parent-id> <household-id>
/citystates person info <id>                   including household, parents, children, spouse, birth,
                                                 lifetime, the derived age and life stage, the derived
                                                 routine phase and eligibility, biological sex, and
                                                 the name — or "unknown", honestly
/citystates person parent <child-id> <parent-id>
/citystates person spouse <first-id> <second-id>
/citystates person place settlement <id>
/citystates person place home <id> <household-id>  the semantic location, which stores no coordinates
/citystates person place work <id>                at the workplace their occupation already names
/citystates person occupation assign <id> <laborer|craftsman> [building-id]
/citystates person occupation clear <id>
/citystates person die <id>                    a logical death: no entity, chunk or player is involved
/citystates person materialize <id> <x> <y> <z>
/citystates person dematerialize <id>
/citystates building create <type> <settlement-id> <x> <y> <z> [dimension]
/citystates building info <id>                 including projection progress and any conflict
/citystates building project <id>              request or resume the physical projection
/citystates household create <settlement-id>
/citystates household member add <household-id> <person-id>
/citystates household home assign <household-id> <building-id>
/citystates household home clear <household-id>
/citystates household info <id>                members in join order and the home, if any
/citystates resource info <settlement-id>       every resource kind and the quantity held
/citystates resource credit <settlement-id> <kind> <amount>
/citystates resource debit <settlement-id> <kind> <amount>
# `resource info` also reports the whole daily balance: living laborers and
# subsistence capacity (with whichever production bound is binding), living
# household members, daily demand, stored food, whether the next boundary
# leaves a surplus or a shortfall, and a per-household breakdown of how that
# food would be divided. `household info` shows one household's own share.
```

`<sex>` is `male`, `female`, `intersex` or the explicit keyword `unknown`, and it is **required** on the three
commands that create a person: the model never picks a person's biological classification for them, and
`unknown` is a statement rather than a default, so a world the model cannot describe biologically says so.
`person info` prints `biological sex: male` or `biological sex: unknown` — never "gender", and never a
guess. See [ADR-0040](docs/adr/0040-reproductive-identity.md).

`<name>` stays **required** on those same three commands, and deliberately so: an operator creating
somebody is asserting that person's name. The model itself is looser than its own operator surface — a
person created by a *rule* may have no name at all, and `person info` prints `name: unknown` in the same
place a name would be. Where a reply has to refer to somebody the model cannot name, it prints
`Person #<id> (name unknown)`; that reference is derived from the id at print time and is stored nowhere.
See [ADR-0041](docs/adr/0041-name-and-identity-label-semantics.md).

`found` defaults to `minecraft:overworld` and goes through `WorldSimulation.foundSettlement`, so a
settlement created from a command is indistinguishable from one the simulation created: same
identity allocation, same founding fact, same save path. There is no command for deleting,
renaming, moving or editing a settlement, because the simulation has no such operation to call.

The nine `person` subcommands remain the explicit debugging surface; `person birth` is the one that
runs the birth transaction, so the identity, both parent links, the household membership, the newborn's
stated biological classification and the fact are committed by the model together, and a refused birth
reports the model's own reason and changes nothing at all — including consuming no identity. It does not
check that the two parents could biologically conceive: that is a fertility predicate, and the same
transaction also serves a founding population, an import and this command
([ADR-0040](docs/adr/0040-reproductive-identity.md)). `person place` is how an operator sets a semantic
location: the settlement one is the
person's own association, and the home one names a household the person must belong to and that must
have a home, so a refused placement says which rule refused it and the reply states that the location
holds no coordinates. Nothing is loaded, projected or moved to do it. `person die` is the command
that records a logical death: it calls the model's own
operation, so a person nobody has ever materialized can die, a materialized one has its projection
invalidated by the same commit instead of being killed, and a repeated command answers "already
dead" without appending a second fact. Materialization uses an
already-loaded operator-supplied block position and never force-loads a chunk.
 An explicit
materialize/dematerialize takes ownership from the automatic player-interest policy, so debugging a
projection does not make it disappear when the operator later walks away. `person parent` and
`person spouse` are additive only: each establishes one relation, refuses exactly what the model
refuses — a self, duplicate or third parent, a cycle, a second spouse — and there is no command that
removes a parent or ends a spouse pair, because the simulation has no such operation. There is no
arbitrary person state-edit command. A building is declared logically by one command and built physically by
another, which is the whole point of the slice: `building create` places nothing and returns a
building that already exists, is already saved, and is already constructing. `building project` is
what asks for blocks, and it may be run before the construction is finished — the request stands and
the projection begins by itself afterwards, because a projection may not run ahead of the building
it is projecting. `building info` reports both kinds of progress: how much construction is done
(`1 of 3 unit(s)`) and how many cells are confirmed, and if the projection stopped, which cell and
what was found there — the difference between "not finishing" and "somebody's block is in the way".
The projection never force-loads a chunk and never overwrites a block it did not place; there is no
command to edit blocks, because the model has no operation that would. The five `household` subcommands exercise the model's only
relations between persistent things, and they are correspondingly narrow: a household can be created,
joined, given somewhere to live, moved out of and inspected, and there is no command that removes a
member because the simulation has no such operation — `household info` reports a dead member as
`(dead)` and an unprojected home by its id and kind, never by a coordinate, because neither of those
is what residence is. `list` and `info` show the population/capacity pair because that is what
an operator needs to tell
"not growing" from "growing toward a target it has not reached", and `status` shows the seed so a
surprising world can be reproduced — but there is deliberately no command to *set* capacity or to
*change* the seed, because the simulation has no operation that does. Reasoning:
[docs/adr/0008-admin-commands.md](docs/adr/0008-admin-commands.md),
[docs/adr/0009-subsistence-capacity.md](docs/adr/0009-subsistence-capacity.md) and
[docs/adr/0010-deterministic-randomness.md](docs/adr/0010-deterministic-randomness.md).

### Verifying the dev server headlessly

The simulation only advances on the server, which makes a headless check worth having. The dev
server's working directory is `neoforge/run/`; write this into `neoforge/run/server.properties`
before the first run so it keeps ticking with nobody connected, and so it can be driven remotely:

```properties
pause-when-empty-seconds=0
enable-rcon=true
rcon.port=25575
rcon.password=citystates-dev
```

Then, while `./gradlew :neoforge:runServer` is running, `save-all flush` writes the simulation
data to disk immediately and `stop` shuts the server down cleanly. RCON is an operator source, so
it can also drive the commands above — which is the fastest way to build a world to look at:

```bash
node -e "..." # any RCON client: connect, auth with the password above, send "save-all flush",
              # or "citystates found Aquileia 64 -32", or "citystates list"
gzip -dc neoforge/run/world/data/citystates/simulation.dat | xxd | head
```

The simulation data file is compressed NBT whose payload should read `data_version: 20` with a
tick matching how long the server has been running (at most one save interval behind). The write
path prepares the next file in the background and promotes it by one atomic rename at a flush, so
the same directory may briefly hold a single `simulation.dat.<n>.prepared` candidate beside
`simulation.dat` — and only `simulation.dat` is ever read. Restarting must log the tick it resumed
from, and what it loaded:

```
City States simulation started at tick 24000 (data schema v19, 2 settlement(s), 1 person(s), 2 building(s), 3 household(s), 4 historical fact(s), 6 subsystem(s), seed=485123594, persistent=true, invalidated projection(s)=0, building construction: 1 in progress, 1 complete, building projections: 1 in_progress, 1 complete, households: 1 with a home, 2 without, 3 member(s))
```

That line is a recorded run from an earlier build and is kept as it was printed, which is why it reads a
lower schema and one more subsystem than a current build does — the retired `population` step is not in
the list any more ([ADR-0035](docs/adr/0035-demographic-authority.md)). The fields and their meaning are
the part that matters here; the numbers and the count are what that run happened to have.

The two building breakdowns are separate because they can legitimately disagree: a finished building
whose projection has not been asked for, or whose chunk nobody is near, is the ordinary state of a
city. Households are reported for a stronger reason: nothing in the game shows one, so a world whose
households failed to load is indistinguishable from a working one by looking at it. Loading a world written by an older build must additionally log the upgrade, must not invent
history it never had, and should come back with the fields it was missing. Schema 9 worlds have no
construction progress on a building, so every building loads as finished constructing — the only
reading that keeps a world whose projection is already complete loadable. Schema 8 worlds have no
buildings at all, so they load as a world with none; schema 7 people have no life-state field, so
they load as living, and the migration never manufactures a death. Schema 10 worlds have no
households at all, so they load with none — no member, no home and no household is ever deduced
from who shares a settlement. Schema 11 worlds have no kinship fields, so they load with no parents
and no spouse; schema 12 worlds have no birth-time field, so they load with an *unknown* birth —
neither is deduced from a settlement, a household or the world's start — and schema 13 worlds have
no birth facts, so they load with none even for people whose birth time is known: a timestamp is not
a recorded birth, and no fact is manufactured for a birth nobody recorded. Schema 14 worlds have no
person location: they load at the already-recorded settlement, never at a home inferred from
membership. Schema 15 worlds have no occupation at all, so every person loads unassigned with no
workplace — a household home or a finished building is not evidence that anybody worked there, and
no employment history is invented. Schema 16 worlds have no work location, so every person loads
exactly where they were: a job and a home together are the state after a morning, not the state a
file recorded, and the routine will put an eligible worker at work on the next boundary by itself.
Schema 17 worlds have no resource ledger at all, so they load with every settlement holding
nothing: a population, a capacity, a building or an occupation is not a count of anything anybody
held, and no stockpile is reconstructed from one. Schema 18 worlds have no household food-security
record, so every household loads as **unobserved** — yesterday's demand and allocation cannot be
recovered from today's store, and nothing is inferred in their place. Every field is written back
out on the next save:

```
Upgraded simulation data from schema v9 to v19
```

See [docs/TESTING.md](docs/TESTING.md) for what each layer of testing covers, and
[docs/PERSISTENCE.md](docs/PERSISTENCE.md) for the schema itself.

## Open decisions

- **What location states and occupations come after V0?** A person can be `AT_SETTLEMENT` or
  `AT_HOME` through one household and its home building, and can hold one of two roles with an
  optional workplace. Travel, temporary destinations, `AT_WORK`, schedules, shifts, wages, skills,
  promotions, hiring, production and multiple homes each need explicit states and transitions rather
  than overloading either starting placement ([ADR-0019](docs/adr/0019-semantic-person-location.md),
  [ADR-0020](docs/adr/0020-occupation.md)).
- **Licence.** `mod_license` is currently `All Rights Reserved`, the NeoForge default. This needs
  a real answer before anyone else contributes, and it constrains which projects we can copy from
  (see [docs/provenance.md](docs/provenance.md)).
- **Package namespace.** `com.citystates` is a placeholder; it should match wherever this is
  eventually published.
- **Version line.** We target a single game version exactly and port deliberately. When NeoForge
  ships a stable build for 26.3, moving is a decision, not an automatic upgrade.
- **What a settlement's location means.** `WorldPosition` is a dimension plus an (x, z) anchor: no
  height, and no notion of what the settlement occupies in the world. Person V1 uses it as an
  interest/surface-resolution anchor only. Height in a durable logical location has a genuinely
  awkward migration (it is not recoverable from an old file, so it would have to stay absent rather
  than defaulted). A spatial index remains deferred until repeated near-player queries are measured
  becoming a server-thread bottleneck.
- **What owns settlement mutation.** Population is a compatibility projection of the living
  identities and has no writer of its own: it moves only inside the demographic commits and the
  load reconciliation, through a package-private operation with no public setter
  ([ADR-0035](docs/adr/0035-demographic-authority.md)). Founding has another owner: `WorldSimulation`.
  Subsistence capacity is drifted by `SubsistenceDriftSubsystem` and has **no public setter**
  ([ADR-0009](docs/adr/0009-subsistence-capacity.md)); a system with a reason to move it gets that job
  explicitly and narrowly. Everything else (rename, move, merge, destruction) still has
  none, and the next subsystem or command surface will have to be given that job explicitly rather
  than by default.
- **Id allocation before deletion exists.** Ids are currently `max(existing) + 1`, which is only
  valid while settlements cannot cease to exist. See
  [docs/adr/0004-settlements.md](docs/adr/0004-settlements.md).
- **How history stays bounded.** It grows for the life of a world, and `all()` copies it. Paging and
  an index are the eventual answers; the trigger should be a measurement, not a feeling.
- **What eventually moves a settlement's capacity.** Today it moves only because a seeded random
  walk nudges it every ten days, which is a placeholder and not a cause. The first system with an
  honest reason to change it — terrain, soil, a disaster, a build — will need a narrow operation and
  a decision about whether capacity changes continuously or in steps
  ([ADR-0009](docs/adr/0009-subsistence-capacity.md)).
- **The second thing that wants randomness.** `SimulationRandom` has one method, sized for one
  consumer. A second random behaviour has to decide whether it belongs in that class, needs its own
  stream, and is worth persisting — before it is added
  ([ADR-0010](docs/adr/0010-deterministic-randomness.md)).
- **Founding is quadratic.** `Settlements.create` is copy-on-write, so founding settlements one at a
  time is O(n²): ~5.5 s for 16,000, minutes by 100,000. A running server is unaffected (it bulk-loads
  a world and adds settlements as players found them), but a future bulk-founder would need a
  different operation. Measured figures in [docs/TESTING.md](docs/TESTING.md).
- **Households share that shape, and it is recorded rather than fixed.** Creating households one at a
  time is O(n²) for the same copy-on-write reason — 204 ms for 1,000, 8.1 s for 10,000 — while
  loading 100,000 of them from a file takes 16 ms. Current operations create one household per
  command, so a bulk household rule is what would need the bulk operation, and the numbers are in
  [docs/PERFORMANCE.md](docs/PERFORMANCE.md). The reverse lookups (`which household is this person
  in`) are scans by design, measured at 39 µs, 104 µs and 1.4 ms for 1,000, 10,000 and 100,000
  households.
- **Birth V0 is one deliberate act, not a growth rule.** `birthPerson` creates exactly one person,
  records the one `PersonBorn` fact, records both parents and joins a household when an operator or
  a future story asks for exactly that; nothing calls it on a cadence, and since the legacy daily
  growth step was retired the population changes through *nothing else at all* — a settlement with no
  birth and no death simply keeps the people it has. What may grow a population on its own
  — pregnancy as a duration, fertility, who may have children and when, naming and surnames, infant
  mortality — is a set of rules nobody has decided, and the first feature that needs
  one owns it ([ADR-0017](docs/adr/0017-birth-transaction.md)). Elapsed time, though, now has one
  meaning — a human day, a year of 365 of them, an age derived on demand and one coarse stage read from
  it ([ADR-0036](docs/adr/0036-human-time.md), [ADR-0037](docs/adr/0037-life-stages.md)) — and what
  such a feature will reach the world through is the demographic seam: a rule observes and proposes,
  and only the canonical birth and death transactions commit
  ([ADR-0038](docs/adr/0038-demographic-seam.md)). The research for the first of them decided what a
  fertility  rule would be — an existing pair, a 30-day window, its own age window and one draw per pair
  per window — and found that it cannot be written yet: at the era's target scale a window's births are
  hundreds and one transaction at a time costs seconds in a single tick, and a birth requires a name
  the core has no source for
  ([ADR-0039](docs/adr/0039-fertility-v1.md)). A second research slice then found the gap underneath that one:
  a person recorded no reproductive biology at all, so the model could create a child from any two living
  people and could not afterwards say whether that birth was coherent. It decided the durable answer — one
  stored value whose **absence is unknown**, over a vocabulary that admits an atypical development so the
  representation is not a trap — and kept the compatibility question where it belongs, on the fertility
  rule rather than on the birth transaction, which also serves a founding population, operator tooling
  and imported history
  ([ADR-0040](docs/adr/0040-reproductive-identity.md)). **That decision is now built**: a person carries
  `Optional<BiologicalSex>` over `MALE`/`FEMALE`/`INTERSEX`, a schema-20 world loads with every existing
  person honestly unknown and no population correction, and the three creation commands require the value
  or an explicit `unknown`. Still nothing generates one — no frequency, no draw and no fertility rule.
  A third research slice then took the other blocked prerequisite — the name — and found that the question
  had been framed backwards. **A name is a label, not identity**: nothing in the codebase looks anybody up
  by one, names are not unique, the physical projection's link back to a person is only an id and an epoch,
  and `PersonId` is the whole of what the model uses to refer to a human. So a person a *rule* creates may
  have no name at all, no technical label like `Person-186` is ever stored, and no id has to be reserved
  to build one — the display fallback is derived from the id at render time. Measured, the unnamed case is
  **cheaper** than today's world, so the decision was never about storage
  ([ADR-0041](docs/adr/0041-name-and-identity-label-semantics.md)). That too is decided and not yet built.
- **Death is one deliberate act too, not a mortality rule.** `recordLogicalDeath` commits the
  terminal dead record and its one fact for a person the model was told to kill; nothing calls it on
  a cadence, and no age, lifespan, health or cause is consulted. Lifespan distributions, aging
  thresholds, disease, injury, starvation, accidents, childbirth mortality, a cause-of-death
  taxonomy, graves, funerals, widowhood, inheritance, succession and household restructuring are all
  deliberately absent, and the first feature that needs one owns it
  ([ADR-0018](docs/adr/0018-logical-death.md)).
- **Kinship has no lifecycle.** A parent link and a spouse pair can be established and never removed:
  no divorce, no widowhood transition, no parent removal, no adoption, no second marriage. The
  refusal to add a second spouse is tested and delivered; what happens to an existing pair when
  somebody dies, or when a society needs divorce, is deliberately undecided, and the first feature
  that needs it owns that decision ([ADR-0015](docs/adr/0015-kinship.md)). Kinship also records no
  history facts — a parent assignment is ordinary state movement — and where a family fact would
  belong in history is a question for a feature that has one.
- **A projection cycle is charged for the whole world.** `Buildings.applyWork` rebuilds the
  collection's index on every call, so projecting one building costs the same index rebuild whether
  the world has 1,000 buildings or 100,000: 0.24 ms per call against 21.3 ms. A poll in which every
  building is projecting is 188 ms at 1,000 buildings and 15.2 s at 10,000. This predates the
  construction slice, is not fixed by it, and belongs to whoever next needs a city of that size
  ([docs/PERFORMANCE.md](docs/PERFORMANCE.md)). **Fixed on 2026-09-25:** the poll now decides every
  building separately and applies them together, so a ten-thousand-building poll went from 11.5 s to
  11.5 ms and per-building cost is flat in the world's size
  ([ADR-0013](docs/adr/0013-batched-projection-apply.md)). The old figures are kept as recorded.
