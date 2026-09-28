# Architecture

The map of what this project is, what it is becoming, and what is merely a candidate.

**This document states principles, not a feature list.** The current implementation is described
briefly and the reasoning lives in the [ADRs](adr/), which are not duplicated here. Where this
document and an ADR appear to disagree, the ADR is authoritative and this file is wrong.

## How to read the status labels

Everything below is labelled, because the most expensive documentation mistake in a project like
this is writing a research candidate in the present tense. Three labels are used throughout this
document and its companions:

| Label | Means |
| --- | --- |
| **Current** | Implemented, and covered by a test you can run today. |
| **North star** | Decided in direction, deliberately not built. Writing code against it is premature. |
| **Research** | A candidate technique. Not policy. Needs profiling on this workload, or a concrete feature to justify it, before anyone should build it. |

A fourth category matters just as much: **deferred**, meaning a question we have noticed, recorded
the reasoning for, and consciously not answered. Deferred is not the same as research — deferred
has an argument attached.

## The shape of the thing

```
:simulation  pure Java, no Minecraft anywhere
              WorldSimulation ── owns clock + ordered subsystems
                ├── Subsystem          declares its own cadence, and its place in a shared
                │                     boundary: the world refuses to start if the order is wrong
                │     ├── SubsistenceDriftSubsystem  every ten in-game days
                │     ├── ConstructionSubsystem      every in-game hour
                │     ├── WorkRoutineSubsystem       twice a logical day, at the phase boundaries
                │     ├── FoodProductionSubsystem    every in-game day: min(labor, capacity),
                │     │                              ordered *before* consumption
                │     └── HouseholdConsumptionSubsystem  every in-game day: one unit per living
                │                                     household member, affordable debit only,
                │                                     divided between households in proportion
                │     └── HouseholdFoodAllocation      the result of that division: a value, never
                │                                     persisted, no state of its own
                ├── Settlements / Settlement         state, never ticked; population, capacity,
                │                                     and a resource ledger of whole units
                │     └── ResourceLedger / ResourceKind  the two things a settlement holds, counted
                ├── Persons / Person                 state, never ticked; location, occupation,
                │                                     kinship, optional known birth (age is derived)
                ├── Buildings / Building             state, never ticked
                │     └── Construction / projection  two progress records, in that order
                ├── Households / Household           state, never ticked; members + optional home
                ├── WorldHistory / HistoricalFact    record, never replayed
                ├── SimulationRandom                 stateless, seeded
                ├── DemographicSeam                  the seam a demographic rule decides through:
                │                                     reads as records, one addressed draw, and
                │                                     proposals only the canonical birth and death
                │                                     transactions can commit (no rule registered)
                ├── SimulationSnapshot               one frozen generation: the clock, the seed and
                │                                     the list instances, validated nowhere
                └── SimulationData + migrations      the persisted projection
                    ^
                    | implementation dependency
:neoforge    glue: the only module that knows Minecraft exists
              ServerSimulation   decides when a tick happens and when data is written
              PersonInterest     bounded server-side relevance at each person's semantic anchor
              PersonProjector     one explicit/automatic villager projection lifecycle
              BuildingProjector   bounded, additive block projection for buildings, gated on
                                  the building's construction being complete, and one
                                  commit per poll rather than one per building
              BuildingBlocks      the one block <-> kind translation
              MinecraftWorldView read-only adapter onto one level
              HouseholdSummary   the one phrasing of how a world's households stand
              SimulationDataCodec maps SimulationData to NBT
              SimulationPersistenceService  owns the file: one bounded worker prepares the next
                                  candidate, the server thread promotes it at a flush
              CodecSavePreparer   the only place that turns a generation into bytes
              SavedSimulationState the read path: the registered, deliberately clean record
              SimulationCommands  gamemaster-gated inspection and founding
```

The dependency points one way and the build proves it:
`./gradlew :simulation:checkNoMinecraftReferences` scans the compiled core for `net/minecraft/`,
`net/neoforged/` and `com/mojang/` and fails `check` if it finds any. The reasoning is
[ADR-0002](adr/0002-module-boundaries.md).

## Principles

These are the rules worth holding onto. Each is either **current** — the code and its tests already
enforce it — or **north star**, meaning it is a decision about direction that no code implements yet.
The reasoning for each lives in the linked ADR; this section states what the rule *is*.

### Civilization state exists independently of loaded chunks

**Current.** A settlement's existence, population and capacity are fields in
`Settlement`/`Settlements`, stored and read without reference to a chunk. The core cannot see a
chunk at all: `WorldView` is a two-method read-only port
(`worldGameTime()`, `isChunkLoaded(x, z)`) that deliberately exposes no collection, no "all chunks",
no "all entities". There is no code path by which an unloaded region could stop a settlement from
being simulated.

**North star.** As people, caravans and buildings arrive, this principle has to keep holding under
more pressure. A citizen far from a player must still age, work and die. This is the property the
whole project exists to preserve, and it is the one most likely to be eroded by a convenient
shortcut.

### Chunk loading changes fidelity, not existence

**Current for the narrow person V1 slice; north star for broader fidelity changes.** A logical
person can exist with no entity, acquire a villager projection from current server-side player
interest, lose that entity, and acquire it again with the same `PersonId`. Its semantic anchor is
`AT_SETTLEMENT` through the person's settlement, or `AT_HOME` through the household's home
building. Physical readiness gates only the projection, not the logical location. Broader fidelity
changes are still unbuilt, and the intended model remains:

- a settlement is always simulated, always persisted, always authoritative;
- when its chunk is loaded, the world *shows* a faithful projection of it;
- when the chunk unloads, the simulation does not pause, the projection is not deleted, and the
  settlement is untouched;
- an unloaded settlement is simulated at whatever fidelity the design assigns to that distance, which
  may be lower — but it still advances, and it is still the same settlement with the same id.

The distinction that matters: **fidelity may vary, existence may not.** A summary-level simulation of
a distant settlement is legitimate; a settlement that stops existing while nobody is looking is not.

### The pure simulation owns civilization-scale logical truth

**Current.** `Settlements`, `Persons`, `Buildings`, `Households` and `WorldHistory` are the
authoritative model. Everything else
is derived or observed. The core holds settlements, people, buildings, households, the clock and
history, and the glue can
read them but not write them: every mutation goes through a domain operation on
`WorldSimulation` ([ADR-0004](adr/0004-settlements.md),
[ADR-0007](adr/0007-population.md), [ADR-0009](adr/0009-subsistence-capacity.md),
[ADR-0014](adr/0014-households.md), [ADR-0015](adr/0015-kinship.md),
[ADR-0016](adr/0016-temporal-identity.md), [ADR-0017](adr/0017-birth-transaction.md),
[ADR-0018](adr/0018-logical-death.md), [ADR-0019](adr/0019-semantic-person-location.md),
[ADR-0020](adr/0020-occupation.md), [ADR-0021](adr/0021-work-routine.md)).

A household is the sharpest current case of the principle, because nothing physical can even
*hint* at one: who lives with whom, and which building they live in, is state the model was told
and never state the world can be read for. A person is a member of a household because a domain
operation said so, and no amount of observing entities, blocks or chunks could establish it.
Kinship is the same case between two people: that somebody is another's parent or spouse is a fact
with one canonical owner — the child for a parent, the pair's lower id for a spouse — and the other
direction is derived, so there is no second copy to disagree with the model or with the file. A birth
is the case for keeping several of those facts consistent at once: one identity, one birth time, two
parent links, one household membership and one history fact are committed together on
`WorldSimulation` or not at all, because half of a birth is a person the model cannot describe
([ADR-0017](adr/0017-birth-transaction.md)).

### Minecraft physical state can create legitimate observations

**Current in one narrow form; broader north star.** A person projection's real Minecraft death is
the first physical event allowed to affect canonical state. The glue reads only the projection's
`PersonId` and current epoch, then calls `WorldSimulation.recordPersonDeath`; ordinary unload,
dematerialization and entity removal do not. A player building a granary, wall or road is the broader
future case. Its intended shape remains narrow and closed: an **observation** is a typed value
produced by the glue from something that happened in the world, and it enters the model only through
a **domain operation** on `WorldSimulation` — the same way `/citystates found` does.

Two rules make this safe, and both are the reason the observation type is not just "a diff":

- **Observations are not authority.** An observation is evidence that something happened, not the
  truth about what a settlement now is. A building the player placed is a fact about the world; the
  settlement's capacity is the model's, and it changes because a domain operation said so.
- **No whole-record writeback.** An observation carries a typed delta, never a whole physical
  entity's state written over a logical record. More on this in
  [MATERIALIZATION.md](MATERIALIZATION.md).

**Current, in a narrower form.** `/citystates found` is a controlled domain operation. A person
entity still carries only `PersonId` plus projection epoch for validation, never a snapshot to copy
back. Its one typed observation is actual death, and only the current projection epoch can commit the
logical transition and its single history fact ([ADR-0008](adr/0008-admin-commands.md)).

**Not every canonical change comes from the world, and the death slice now says so explicitly.**
`WorldSimulation.recordLogicalDeath` commits the same terminal dead record and the same one
`PersonDied` fact with no world input at all — no entity, chunk, player or observation. It is a domain
operation like founding, not an observation, and the difference is the whole point: a settlement or a
person must be able to change because the simulation decided so, and only the *authority* differs
between the two death paths ([ADR-0018](adr/0018-logical-death.md)).

### Exactly one fidelity level owns any gameplay outcome at a time

**North star.** When a settlement can be simulated at several fidelities depending on distance, it
must be unambiguous which one decides an outcome. The rule: at any moment, a settlement has exactly
one **authoritative fidelity level**, and it is the only one permitted to resolve anything that
affects the world. A lower-fidelity tier may *estimate* and may be cheaper, but an estimate must
never be the thing that decides a player's experience; when fidelity changes, the transition is an
explicit event that resolves outstanding outcomes through the new authoritative level.

This exists because the alternative — two systems both able to act on the same settlement — is how a
simulation produces outcomes that depend on which tick happened to run first, which is a
correctness bug wearing a performance costume.

### Persistent logical identity is independent of Minecraft entity UUIDs

**Current.** `SettlementId`, `PersonId` and `BuildingId` are `long` values allocated by the core as
`max(existing) + 1`, with no RNG, clock or iteration-order dependence
([ADR-0004](adr/0004-settlements.md)). A physical person entity has a Minecraft UUID and carries
the logical `PersonId` in metadata, but neither UUID is stored in or used to allocate the logical
person. Dematerialize/rematerialize may change the UUID without changing identity.

### Ordinary simulation never force-loads chunks

**Current, and structurally enforced.** `MinecraftWorldView.isChunkLoaded` calls
`getChunkSource().hasChunk`, which reports what is already loaded and never loads. The core has no
other way to ask about the world. The V1 glue-side interest adapter is equally narrow at the point
of resolution: it uses `getChunkNow`, then requires a FULL, entity-ticking chunk and a primed
heightmap before asking for a surface height. It never calls a loading chunk API. The narrowness of
`WorldView` remains the mechanism that prevents a core subsystem from acquiring a world scan
([ADR-0002](adr/0002-module-boundaries.md)).

Worth stating precisely: **no simulation subsystem currently calls `WorldView` at all.** Player
positions and loaded-chunk readiness are observed only by `:neoforge`; they choose physical
fidelity and never feed a logical location back into the core. `ConstructionSubsystem` is the
clearest case of why that matters: a building finishes being built in a chunk that has never been
loaded, because nothing about its construction is a function of the world's loadedness
([ADR-0012](adr/0012-logical-construction.md)).

### Physical state must never blindly replace newer logical state

**Current for the narrow person projection; north star for everything else.** The dangerous
operation in a materialized world is "read the entity, it looks different, write it back" — because
the entity may be *stale*. The person entity has no whole-record writeback path: it carries only
logical id and projection epoch. Death is a typed delta that the core accepts only for that exact
current epoch; an old epoch, inactive projection or duplicate notification is a no-op. Restart
invalidates restored projection epochs before any loaded entity is accepted. V1 player coordinates
remain an observation for fidelity only, not a person-location writeback. A person's persisted
location is the closed logical choice `AT_SETTLEMENT` or `AT_HOME(householdId)`, and an entity's
physical position never rewrites it ([ADR-0019](adr/0019-semantic-person-location.md)). A person's
occupation is the one place where the model is told what somebody *is* rather than where they are or
who they are related to: a closed role kind plus an optional logical `BuildingId` workplace, held on
the person record, with every labor answer derived from the people rather than stored beside them
([ADR-0020](adr/0020-occupation.md)).

The broader intended protections are:

- typed deltas rather than whole-record writeback;
- projection epochs for each future physical domain type, as the person slice now has;
- crash-safe and idempotent work, so a half-finished projection resumes rather than duplicating.

### Simulation ordering and randomness must be deterministic

**Current, and tested rather than assumed.**

- **Ordering.** Subsystems run in a fixed registered order, and a shared boundary is sequenced by
  each subsystem's declared `order()` rather than by the order two names happen to be listed in — the
  world refuses to start if the registered list disagrees. Settlement enumeration is creation-ordered
  by construction, because `Map.copyOf` randomises iteration per JVM — a real bug that shipped once
  and is now pinned by a test. A whole-world pass rebuilds the immutable snapshots in one O(n)
  traversal rather than once per record; the drift pass does, and the retired daily population step
  shared that landing ([ADR-0035](adr/0035-demographic-authority.md)).
- **Randomness.** `SimulationRandom` is a stateless counter-based function of the persisted seed, a
  per-subsystem stream, the simulation tick and a subject's id. No cursor, so a restart cannot
  desynchronise the sequence; no `static` mutable state, so two worlds in one JVM cannot perturb
  each other; no time-source parameter, so a wall clock has nowhere to enter
  ([ADR-0010](adr/0010-deterministic-randomness.md)).

The property that follows, and that the test suite asserts: *same starting state + same seed + same
ordered operations ⇒ same canonical state*, across independent long runs and across a save/reload.

### Strategic movement stays abstract; pathfinding is for local physical behaviour

**North star, and a boundary rather than a plan.** When movement exists, a caravan's decision to go
to Ravenna is a logical fact — a destination, an arrival time, possibly a route through intermediate
logical places. It is decided by the model at model cadence. Minecraft pathfinding solves a different
and much smaller problem: how does a specific entity get from block A to block B around that
obstacle. Conflating them is expensive (pathfinding per strategic decision), wrong (a path through
terrain is not a trade route), and destabilising (a reloaded chunk would change a strategic outcome).

The intended split: the model decides *that* a caravan is travelling and *when* it arrives; the
projection works out *how* the visible entity gets there, and may take longer or fail to find a
path, which is a physical fact and not a logical one.

### Large physical world mutation must be bounded, resumable and server-authoritative

**Current for person V1; north star for larger materialization domains.** Person interest runs only
from `ServerTickEvent.Post` once every 20 simulation ticks, attempts at most 16 projection changes
per poll, and resumes a creation-order cursor on later polls. Re-materialization uses the existing
epoch/idempotence fence. This is deliberately a feature-specific cap, not a general scheduler.

The same requirements apply to every broader physical domain that may be added:

- **bounded** — a hard cap on physical work per server tick, always;
- **resumable** — interrupted work continues from where it stopped, not from the beginning;
- **idempotent** — redoing it is safe, because a crash mid-projection must not double anything;
- **server-authoritative** — the server decides; a client never materializes.

### Schema changes require explicit, tested migrations

**Current.** `SimulationData.CURRENT_VERSION` is 20. Every change bumps it, registers a step in
`SimulationDataMigrations`, and adds tests in both the core and the codec. Steps are forward-only,
one version at a time, and **stamp the version and carry the payload forward** — a migration never
manufactures data, and never derives a value from the clock or the file's contents. Unreadable data
is never overwritten: the loader starts fresh, logs, and suppresses writes for that session
([ADR-0003](adr/0003-persistence.md), [docs/PERSISTENCE.md](PERSISTENCE.md)).

**Current, and measured.** The whole world is one NBT compound in one file, replaced by one atomic
rename, which is what makes a logical operation that changes a person, a household and history
together atomic without a database. What that costs is recorded rather than assumed: a save is 22.8
compressed bytes per identity and ~11 µs of work per identity, and a one-record change rewrites the
entire file. The stage-by-stage figures, the dirty-state distributions by workload, and the identity
counts at which the format stops being affordable are in
[PERFORMANCE.md](PERFORMANCE.md#the-durability-pipeline-and-what-one-save-rewrites); the successor for
the remaining problem — bounded immutable shards committed by one manifest swap, not built yet — is
[ADR-0031](adr/0031-persistence-scale.md).

**Current: the encode is off the server thread.** The first budget to run out was the server-thread
half of the encode, about 11,600 identities at one 50 ms tick, so [ADR-0032](adr/0032-save-stall.md)
measured removing just that and [ADR-0033](adr/0033-prepared-monolithic-persistence.md) implemented it:
the server thread captures one immutable generation, one bounded worker validates, encodes, compresses
and writes the next file as a candidate, and a flush promotes it with the same atomic rename the format
always used. The file, the schema, the cadence and the crash semantics are unchanged — that is the point
of the change — and what the server thread now pays is the capture (3.9 ms at a million identities,
nearly all of it history's defensive copy) and one rename at a flush (~1 ms at every scale). Write
amplification is untouched and still deferred to sharding, which should reuse this capture / prepare /
commit boundary rather than bypass it.

### Clients never own canonical simulation state

**Current.** The simulation is advanced, and V1 player interest is polled, from
`ServerTickEvent.Post` and nowhere else; there is no client-side simulation, interest poller or
client-owned copy. State is persisted server-side, attached to the server rather than to a level,
because the simulation is a property of the world rather than of a dimension
([ADR-0003](adr/0003-persistence.md)). Networking does not exist yet; when it does, the default
assumption is that clients are *told* the canonical state, never the source of it.

### Optimization follows measurement, not speculation

**Current as policy.** No performance technique has been adopted without a recorded measurement on
this workload, and the measured results are kept in [docs/PERFORMANCE.md](PERFORMANCE.md) with their
date and environment. Concretely: no primitive collections, no structure-of-arrays, no worker pools,
no timing wheels, no alternative GC — not because they are bad, but because adopting them would be
a guess wearing a refactor's clothes. The full rule and the deferred candidates are in
[PERFORMANCE.md](PERFORMANCE.md).

Two findings already on record are why this is a rule rather than a preference. Copy-on-write
founding is O(n²) and was measured rather than assumed, which is why it is documented as a known
cost with a known trigger rather than quietly fixed. And a benchmark of the drift pass initially
reported 2.4× overhead, which was a *measurement* error — it compared an at-equilibrium world
against a drifting one and measured equilibrium, not drift. Both are recorded in
[docs/TESTING.md](TESTING.md).

A third case is the shape that rule is supposed to produce rather than a cautionary tale. Creating
people one at a time is quadratic for the same copy-on-write reason founding is, and it was measured
rather than assumed: 5,643 ms for ten thousand against 2.4 ms for one cohort of the same size. What
was built in response is the smallest thing that fixes it — one method on the collection, one domain
operation, one draft record — with no entity factory, no transaction engine and no demographic policy
attached ([ADR-0034](adr/0034-cohort-identity-creation.md)).

### Concurrency is not an architectural assumption

**Current.** The simulation is single-threaded and server-thread-only. `Settlements` is documented
as not synchronised, and that is deliberate, not an oversight: the server tick is the only writer.
There are no locks, no atomics, no concurrent collections and no thread pools in the core.

This is a **deferred** question, not a closed one. If a future measurement shows a coarse pass
becoming the tick's bottleneck, parallelism is a real option — but it would be a decision with a
measurement behind it, and it would have to preserve determinism, which means static partitioning
or ordered reduction rather than racing threads.

## What is deliberately absent

Not "planned" — absent, with an argument recorded:

- **No event bus, general-purpose scheduler framework, ECS, generic repository, or materialization
  framework.** One consumer does not demonstrate a useful abstraction. This is the most-repeated
  decision in the ADRs and the most expensive to reverse. A feature-specific deterministic event
  queue is not categorically rejected: it must be earned by a concrete sparse feature, and a
  universal discrete-event engine remains out of scope.
- **No person demographics or society.** `Person` proves identity, lifecycle, relations and one
  point in time: parentage, one spouse and an optional known birth, all recorded as ids and ticks and
  nothing more. An age is derived from the clock rather than stored, so there is no aging pass and no
  age field — the ticks have one human reading, a day and a year of 365 of them
  ([ADR-0036](adr/0036-human-time.md)), and one coarse, derived, non-persisted stage on top of it,
  `CHILD` / `ADULT` / `ELDER` ([ADR-0037](adr/0037-life-stages.md)). What any age *means*
  behaviourally is still absent: nobody reproduces, works, fights, retires or dies because of a stage.
  A person has one
  closed semantic location, settlement or household home, but that does not imply movement or travel. A birth exists as one deliberately invoked transaction — create the
  identity, record both parents, join a household, append one fact — and not as a growth rule, so
  there is no pregnancy, conception, fertility, genetics, ceremony, divorce, inheritance,
  wage, shift, skill, promotion, hiring, production, inventory, personality, dialogue, AI, migration
  or health simulation behind any of it, and nothing
  creates a person on a cadence. An occupation is a label on a person — a role kind and an optional
  workplace building — from which a settlement's labor is counted; it schedules nobody, moves nobody,
  produces nothing and pays nobody ([ADR-0020](adr/0020-occupation.md)). The one thing that *does*
  move a person on a cadence is the daily work routine, and it is the narrowest version of a schedule
  that could exist: two phases, two boundaries, the phase derived from the tick, and no commute,
  travel time, shift, meal, absence or work content of any kind
  ([ADR-0021](adr/0021-work-routine.md)). A death is the same shape: one deliberately invoked operation that
  commits the terminal record and one fact, with no lifespan, mortality cadence, cause of death or
  any of the effects a death might eventually have ([ADR-0015](adr/0015-kinship.md),
  [ADR-0016](adr/0016-temporal-identity.md), [ADR-0017](adr/0017-birth-transaction.md),
  [ADR-0018](adr/0018-logical-death.md), [ADR-0019](adr/0019-semantic-person-location.md),
  [ADR-0020](adr/0020-occupation.md)). A settlement's
  **resource ledger** is the same kind of thing: an accounting store and nothing else — a closed set
  of kinds with whole-number quantities, credited and debited by exact amounts, on the settlement
  record and readable with every chunk unloaded. It is not an economy. And its one producer is a
  **resource accounting system and nothing else**: once per logical day a settlement harvests the
  minimum of a labor term and a capacity term and credits the result, and its one consumer is a
  **demand accounting system and nothing else**: once per logical day, on the same boundary and
  guaranteed after production, every living member of every household claims one abstract unit and
  the settlement's pooled ledger pays what it can afford. A shortage is then **divided between the
  settlement's households in proportion to how many living members each has**, by a stated
  largest-remainder rule whose ties break on `HouseholdId` — so the units either went to households
  or they stayed in the store, and the division is reproducible from canonical state rather than
  remembered. No household ends up owning a share: the allocation is a value with no state behind it
  and nothing persisted, so a settlement's food is never divided twice from a stored ration. No
  fields, crops, soil,
  seasons, weather, tools or livestock produce it, no farm block is projected, no household owns a
  share or a pantry, no worker has a productivity rate, and no chest, item stack, container,
  coordinate or inventory is behind it or in front of it. A shortage is resolved by spending what
  exists rather than by failing, and a shortfall then does nothing at all: no hunger, health,
  mortality or effect on population, so a settlement that runs out is in a different position from
  one that did not and the model deliberately says nothing more than that
  ([ADR-0022](adr/0022-resource-ledger.md),
  [ADR-0023](adr/0023-food-production.md), [ADR-0024](adr/0024-household-consumption.md)).  A
  household does now keep the result of its last daily allocation, how long it has been short, and
  the demand and allocation summed over its current shortage episode — with every shortfall, the
  ratio and the `FULL`/`PARTIAL`/`NONE` reading derived rather than stored. A legacy household is
  honestly *unobserved* rather than assumed fed, and a household already short when the episode was
  introduced keeps its known streak and says the earlier depth is unknown rather than being given an
  invented one. But nothing reads that record: a household at `NONE` for a hundred days is in exactly
  the position of one fed
  yesterday, so the model can say *how* a household has been short and not yet *what that means*
  ([ADR-0026](adr/0026-household-food-security.md),
  [ADR-0027](adr/0027-shortage-episodes.md)). A settlement-level view over those records,
  `SettlementFoodStress`, is derived on demand and persisted nowhere, and tells an operator whether
  a shortage is isolated or widespread — with no famine label, no score, and no claim about which
  people personally went without
  ([ADR-0028](adr/0028-settlement-food-stress.md)). The two representations of who is present — the
  settlement's aggregate population and its persistent person identities — are reported beside each
  other, with their exact signed gap, by `DemographicCoverage`, also derived on demand and persisted
  nowhere ([ADR-0029](adr/0029-demographic-coverage.md)). Which representation is authoritative is no
  longer open: the living identities are the population, the aggregate is their projection, and every
  count is recomputed from the identities as the world loads ([ADR-0035](adr/0035-demographic-authority.md))
  — and universal identity, which that decision required, was measured and chosen rather than assumed
  ([ADR-0030](adr/0030-identity-scale-and-demographic-authority.md)). No
  economy, trade, territory, kingdoms,
  politics, war, weather or disasters exist either.
- **No spatial index.** V1 interest has one measured O(players × people) once-per-second query, but
  the synthetic cost does not justify an index. When a measured tick-budget problem or second feature
  needs repeated near-player lookup, the index will live in the feature that owns incrementally
  maintained objects rather than grow a collection-returning method on `WorldView`.
- **No ration index, ration cache or per-settlement household index.** Two derived structures have
  been measured and declined so far, which is the cheapest possible outcome. The largest-remainder
  ranking in the food allocation is settlement-local, and growing a settlement from 2 to 128
  households at a constant world size moved the per-household cost by 1.2x rather than 64x — a data
  structure would have bought nothing. A per-settlement household index is the same story: one linear
  walk answers the same question in tens of milliseconds once a day. Both stand until a measurement
  says otherwise, and a per-settlement *largest remainder* is where a household-formation policy
  would eventually create the world shape that could need one.
- **No replay journal, no event sourcing.** Determinism comes from statelessness, not from
  re-simulating inputs. History is a record, not a log to rebuild from
  ([ADR-0006](adr/0006-world-history.md)). A bounded write-ahead log is a different proposal from event
  sourcing and is still declined: sharded snapshots committed by a manifest swap buy the same crash
  consistency with no replay, no compaction and no second migration surface
  ([ADR-0031](adr/0031-persistence-scale.md)).
- **No second persistence worker, and no pool.** There is exactly one bounded worker
  ([ADR-0033](adr/0033-prepared-monolithic-persistence.md)): one active preparation, one pending
  generation, a third request coalescing the second away, and no unbounded queue. A pool, a second
  encoder or a per-shard worker would each need a measurement and a decision, and the simulation thread
  stays the only writer of canonical state.
- **No encoded-record cache and no retained encoded document.** Both were measured and both are
  declined on retained memory: caching the encoded form of a million identities costs 674 MiB on top
  of the model, and retaining one prepared document costs 1.27 GiB, against a 22.78 MB compressed file
  ([ADR-0032](adr/0032-save-stall.md)). Encoding stays a pure function of the state.
- **No sharded or incremental persistence yet.** The measurement says which architecture scales and
  when it becomes necessary, and nothing says it is necessary now: the current development world's
  143 identities are about 0.6 ms of server thread per save (arithmetic on the measured per-identity
  cost), and the recommended trigger is the server-thread stall exceeding one tick or the whole save
  exceeding 1% of the autosave interval. Building it before a real world crosses either
  would be infrastructure ahead of its caller
  ([ADR-0031](adr/0031-persistence-scale.md)).
- **No deletion of settlements**, which is why `max(id) + 1` allocation is still correct. The
  moment a settlement can cease to exist, the allocator's high-water mark becomes persisted state
  and that is a schema change.

## How the documents relate

| Document | Scope |
| --- | --- |
| [ROADMAP.md](ROADMAP.md) | The era layer for `Roadmap I — Foundation of a Living World`, which is `COMPLETE / FROZEN`. Its campaigns, slices, exit gate and freeze record are there, and it is closed. |
| [ROADMAP-II.md](ROADMAP-II.md) | The era layer for `Roadmap II — Living Civilization`, which is `ACTIVE`: its thesis, the capability audit it starts from, its campaigns and dependency order, its exit gate, its research boundary and what it does not authorize. |
| [ARCHITECTURE.md](ARCHITECTURE.md) | This file: principles and status labels. |
| [SIMULATION.md](SIMULATION.md) | The world model as it exists, subsystem by subsystem. |
| [MATERIALIZATION.md](MATERIALIZATION.md) | The person V1 projection and the north star around it. |
| [PERFORMANCE.md](PERFORMANCE.md) | Measured results and the optimization rule. |
| [PERSISTENCE.md](PERSISTENCE.md) | The schema, the migration chain, and the runbook. |
| [TESTING.md](TESTING.md) | The verification layers and the invariants they defend. |
| [research/large-scale-simulation.md](research/large-scale-simulation.md) | Candidate techniques. Research, not policy. |
| [adr/](adr/) | Why. Authoritative, and never rewritten. |
| [AGENTS.md](../AGENTS.md) | Hard rules, short, for coding agents. |
