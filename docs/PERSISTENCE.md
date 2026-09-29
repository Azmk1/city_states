# Persistence

How simulation state is stored, when it is written, and what to do when its shape changes.

This is the runbook: the schema, the load path, the failure policy and the recipes for changing it.
For why the design is this way, read the ADRs — they are authoritative and are not restated here.
For the principles it serves, see [ARCHITECTURE.md](ARCHITECTURE.md).

Decisions behind this document: [adr/0003-persistence.md](adr/0003-persistence.md), with schema
shapes explained in [adr/0005-dimension-aware-locations.md](adr/0005-dimension-aware-locations.md),
[adr/0006-world-history.md](adr/0006-world-history.md), [adr/0007-population.md](adr/0007-population.md),
[adr/0009-subsistence-capacity.md](adr/0009-subsistence-capacity.md),
[adr/0010-deterministic-randomness.md](adr/0010-deterministic-randomness.md),
[adr/0016-temporal-identity.md](adr/0016-temporal-identity.md),
[adr/0017-birth-transaction.md](adr/0017-birth-transaction.md),
[adr/0019-semantic-person-location.md](adr/0019-semantic-person-location.md),
[adr/0020-occupation.md](adr/0020-occupation.md),
[adr/0021-work-routine.md](adr/0021-work-routine.md) and
[adr/0031-persistence-scale.md](adr/0031-persistence-scale.md), which measures what this write path
costs at scale and recommends what to do about it before the identity count reaches the millions.

## The rules this runbook serves

Two invariants govern everything below, and a change that breaks either is wrong even if it
round-trips:

- **Stable identity survives every migration.** A settlement's `SettlementId`, a person's `PersonId`,
  founding time and history must mean the same thing after any number of upgrades. Identity is allocated by the core
  as `max(existing) + 1`
  ([adr/0004-settlements.md](adr/0004-settlements.md)), and a migration that reorders, renumbers or
  drops one silently rewrites a world's past.
- **A save/reload without elapsed simulation preserves semantic state.** Loading and saving a world
  that has not advanced must be a no-op in meaning, not merely in bytes. This is why the codec
  writes defaultable fields explicitly: a file that omits a field and a file that writes the
  default are semantically identical but structurally different, and only one of them tells a
  future reader what the world was.

The current state of the model is in [SIMULATION.md](SIMULATION.md). What is deliberately **not**
persisted, and why, is in [MATERIALIZATION.md](MATERIALIZATION.md) — in particular, ordinary
population movement and capacity drift are state and not history, so they are persisted as current
values and record no facts.

## What is on disk

```
<world>/data/citystates/simulation.dat
```

A gzip-compressed NBT file, written through NeoForge's server-scoped `SavedData`. The vanilla layer
wraps it as a compound with `data` (our payload) and `DataVersion` (Minecraft's own version). Our
payload is `SimulationData`:

| Field | Type | Meaning |
| --- | --- | --- |
| `data_version` | int | Schema version of this document. **Always the first field.** Currently `24`. |
| `tick` | long | The simulation clock. |
| `seed` | long | The world's random seed. Any `long` including negatives. Absent before schema 6, where it means the documented legacy default. |
| `settlements` | list of compound | Every settlement in the world. |
| `settlements[].id` | long | Stable identity, `>= 1`. |
| `settlements[].name` | string | Display label; stripped, at most 64 characters, no control characters. **Absent** means the model has no name for that place — permanently, and never replaced by a derived label, because the absence *is* the record. A name that is present but blank, over-long or control-bearing is **unreadable**, not read as unknown. Optional from schema 23; every earlier schema required it, so a legacy name is always present and is carried forward exactly. A name is **not** settlement identity and never was: `settlements[].id` is ([ADR-0004](adr/0004-settlements.md), [ADR-0048](adr/0048-fresh-world-bootstrap.md)). |
| `settlements[].founded_at` | long | Simulation tick the settlement was founded at. |
| `settlements[].population` | long | How many living identities belong to this settlement, `>= 0`, as a **compatibility projection** of them: every operation that creates or kills a person keeps it equal, and a load recomputes it from the identities beside it. Absent before schema 4, where it means the founding baseline (100) — which the load then replaces with the identity count like any other stored value. |
| `settlements[].subsistence_capacity` | long | How many people the settlement's conditions sustain, in `[0, 500]`. Absent before schema 5, where it means the founding baseline (200). |
| `settlements[].dimension` | string | Namespaced dimension id, e.g. `minecraft:overworld`. Absent before schema 3, where it means the overworld. |
| `settlements[].x`, `settlements[].z` | int | Anchor block coordinates. |
| `settlements[].resources` | list of compound | What the settlement holds. **Always written**, including when empty. Absent before schema 18, where it means it held nothing. |
| `settlements[].resources[].kind` | string | Closed resource vocabulary: `food` or `timber`. An unknown name is unreadable, never substituted. |
| `settlements[].resources[].quantity` | long | Whole logical units, `>= 0`. A zero is written as a row, so "has run out" stays distinguishable from "never had any". |
| `people` | list of compound | Every logical person, in creation order. Absent before schema 7, where it means no people existed. |
| `people[].id` | long | Stable `PersonId`, `>= 1`; never an entity UUID. |
| `people[].name` | string | Human name; stripped, 1–64 characters, no control characters. **Absent** means the model does not know what this person is called — permanently, and never filled in later, and never replaced by a derived label, because the absence *is* the record. A name that is present but blank, over-long or control-bearing is **unreadable**, not read as unknown. Optional from schema 22; every earlier schema required it, so a legacy name is always present and is carried forward exactly ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)). |
| `people[].settlement` | long | Existing settlement id the person belongs to. |
| `people[].location` | string | `at_settlement`, `at_home` or `at_work`. Absent before schema 15; it means `at_settlement` because settlement affiliation is existing canonical truth. `at_work` is added by schema 17 and carries no reference of its own. |
| `people[].location_household` | long | Household id for `at_home`; absent for `at_settlement` and for `at_work`, which a household reference would contradict. The home's building id and anchor are derived through the household record; the workplace's is derived through the occupation. |
| `people[].occupation` | string | Closed occupational kind: `unassigned`, `laborer` or `craftsman`. Absent before schema 16, where it means `unassigned`: nothing in an older file says who worked where. |
| `people[].occupation_workplace` | long | The `BuildingId` the person holds their occupation at. Absent when they have no workplace, and never present for `unassigned`, which cannot hold one. |
| `people[].life_state` | bool | Logical life state. Absent before schema 8, where it means alive. |
| `people[].projection_epoch` | long | Monotonic projection generation, `>= 0`. |
| `people[].projection_active` | bool | Whether that exact generation may have a physical projection. Restart invalidates it. |
| `people[].parents` | list of long | Parent ids, in the order they were assigned; at most two. **Always written**, including when empty. Absent before schema 12, where it means no parents were recorded. |
| `people[].spouse` | long | The spouse's id, present only on the pair's **lower-id endpoint**; the other endpoint stores nothing. **Absent** when the person has no spouse. |
| `people[].birth_tick` | long | The simulation tick the person was born at. **Absent** when the birth time is unknown, which is permanent: a person that predates this field has no valid birth time, and neither the world's start nor a settlement's founding is one. |
| `people[].sex` | string | Closed biological classification: `male`, `female` or `intersex`. **Absent** means unknown, which is permanent and is never filled in later — the same reading as an absent `birth_tick`, and never a default, a random value or a name inference. Added in schema 21; a person that predates it is unknown, because no older file says what anyone's biology was. An unrecognised name is unreadable, never substituted ([ADR-0040](adr/0040-reproductive-identity.md)). |
| `history` | list of compound | Every recorded historical fact, oldest first. Absent before schema 3, where it means nothing was recorded. |
| `history[].type` | string | Closed-union discriminator: `settlement_founded`, `person_died` or `person_born`. Absent before schema 8, where it means `settlement_founded`. |
| `history[].at` | long | Simulation tick the fact became true at. |
| `history[].settlement` | compound | For `settlement_founded`, the settlement **as it was founded**, in the same shape as an entry of `settlements`. |
| `history[].person` | compound | For `person_died`, the retained person **as it was at death**; for `person_born`, the newborn **as the birth created them**, parent ids included. Same shape as an entry of `people`. |
| `buildings` | list of compound | Every logical building, in creation order. Absent before schema 9, where it means no buildings existed. |
| `buildings[].id` | long | Stable `BuildingId`, `>= 1`; never derived from a block or a chunk. |
| `buildings[].type` | string | Which fixed blueprint this building projects. |
| `buildings[].settlement` | long | Existing settlement id that owns the building. |
| `buildings[].dimension` | string | Dimension the anchor is in. |
| `buildings[].x`, `buildings[].z` | int | Horizontal anchor block coordinates. |
| `buildings[].base_y` | int | World Y that the blueprint's local `y = 0` sits at. |
| `buildings[].construction_work` | long | Logical construction done. Absent before schema 10, where it means the building is finished constructing. |
| `buildings[].construction_required` | long | Logical construction needed, `>= 1`. Absent before schema 10, where it means 3. |
| `buildings[].claimed_mask` | long | Bitmask of blueprint cells the projection has observed holding what it wanted. `0` when nothing is confirmed. |
| `buildings[].status` | string | `not_started`, `in_progress`, `conflicted` or `complete`. |
| `buildings[].conflict` | compound | The one cell that stopped a conflicted projection. Present only when the status is `conflicted`. |
| `buildings[].conflict.x`, `buildings[].conflict.y`, `buildings[].conflict.z` | int | Blueprint offsets of that cell. |
| `buildings[].conflict.observed` | string | The kind actually found in that cell. |
| `households` | list of compound | Every logical household, in creation order. Absent before schema 11, where it means no households existed. |
| `households[].id` | long | Stable `HouseholdId`, `>= 1`; never derived from a person, a building or a chunk. |
| `households[].settlement` | long | Existing settlement id the household belongs to. |
| `households[].members` | list of long | The people in the household, in the order they joined. May be empty. |
| `households[].home` | long | Building the household lives in. **Absent** when it has no home. |
| `households[].food_demand` | long | What the household was asked for on its most recent completed daily allocation. **Absent** when it has never had one; added in schema 19, where absence means no daily allocation has happened, not a demand of zero. |
| `households[].food_allocated` | long | What it received that day. **Always paired** with `food_demand`: one without the other is a corrupt document and is refused, because half an observation is not a smaller truth. |
| `households[].food_shortage_days` | long | Consecutive days allocated less than demanded. **Always written**, defaulting to zero, because zero *is* the truthful streak for a household that has never been short. A nonzero value alongside a fully supplied most recent day is refused. |
| `households[].food_episode_demand` | long | Total demand across the household's **current** consecutive shortage days. **Absent** unless that depth is known; added in schema 20, where absence means either no shortage is running or a shortage carried over from schema 19 whose earlier days were never recorded. Never defaulted to zero. |
| `households[].food_episode_allocated` | long | Total allocated across those same days. **Always paired** with `food_episode_demand`, refused for the same reason as `food_allocated`, and stored beside the demand rather than as a shortfall: two episodes can each be ten units short and mean very different things. |
| `ended_pairs` | list of compound | Every pair that has **ended**, in the order the ends were recorded, oldest first. **Always written**, including when empty. Absent before schema 24, where it means no pair was ever recorded as ended — and a schema 23 link whose endpoint is dead is turned into one of these records by the 23 → 24 migration, not by the decoder ([ADR-0054](adr/0054-relationship-lifecycle.md)). |
| `ended_pairs[].first`, `ended_pairs[].second` | long | The pair's two endpoints in **canonical order** (first is the lower id). Both are always written; a symmetric copy is not, because two copies of one fact can disagree after a partial write. A file that lists them the other way round reads back as the same record, because the record's own constructor orients them. |
| `ended_pairs[].ended_at` | long | The tick the model saw the pair end at. **Absent means the model does not know when** — permanently, and never filled in from the clock, the younger endpoint's adulthood, the first child or anything else. Absent is the meaning for every end a migration archived, because a `Person` carries no death tick; a present-but-zero tick is a different record, which is why the field is written through the `Optional`-returning overload rather than defaulted to `0`. |

Field names are declared once in `com.citystates.simulation.data.PersistedFields` and used by the
codec in the glue module, so renaming a field is a visible schema change rather than a quiet edit
in a serialiser.

**`settlements`, `people`, `buildings`, `households`, `history` and `ended_pairs` are always written,
including when empty.** A document this build writes has all six fields whether or not there is
anything in
them, so a reader
learns the schema's shape from the file rather than from the version number plus an assumption.
Defaultable
scalar fields are explicit too: every person has `life_state` and an explicit `parents` list, and
every history fact has `type`. Five fields are deliberately written only when they have a value,
because their **absence** is their meaning: `people[].spouse` is one canonical link per pair and
absent on everybody else, and `people[].birth_tick` is absent for a person whose birth time is
unknown; `people[].location_household` is absent for `at_settlement`, because that state carries
no household reference; `people[].sex` is absent for a person whose biology is unknown, which is a
permanent truth about that person and not a gap in the file; and `ended_pairs[].ended_at` is absent for
a pair whose end tick nobody recorded, which is every end a migration archived. Writing these absent
references as
defaults would invent distinctions the model does not have.
This costs a few bytes and it is not free to get right: DFU's `optionalFieldOf(name, default)` omits
a field whenever the value equals the default, so the obvious spelling of "a list that might be
missing" silently dropped an empty `history` from every file this build wrote. The codec uses the
`Optional`-returning overload and applies the default itself; there is a test that pins it.
Semantic location has one always-written discriminator. For `at_settlement`, the optional
`location_household` reference is omitted; for `at_home`, it is mandatory. Derived `WorldPosition`
values and any physical Y are never serialized as person location.

Each fact's `at` must agree with the event it carries: a founding fact's `at` equals its settlement's
`founded_at`. They are separate fields because a fact settles what was true at the time and must not
be re-derived from later state, and they are checked against each other on load because a file where
they disagree is not a file we understand. A death fact instead embeds a person whose `life_state` is
`false`; a supposedly dead person with no active projection is the only valid terminal snapshot.
A logical death writes exactly the two things a physical one writes — the person's `life_state` and
one fact — so the schema is unchanged by it: there is no death cause, no death time on the person and
no second fact type, because the tick is already the fact's `at` and "this person died at this tick"
is the whole meaning ([ADR-0018](adr/0018-logical-death.md)).

A birth fact is held to three rules on load, because it is the one fact whose subject is a live
record the file holds separately: the person it names must exist in `people`, the person's stored
`birth_tick` must equal the fact's `at`, and no person may have two birth facts. The first two are
the same "the fact and the world must agree" rule a founding fact follows; the third is a fact about
the model, because the only thing that writes a birth fact creates the identity it describes, so a
second one is a document that cannot have been produced. A death fact's person must exist in
`people` for the same reason. What is deliberately **not** checked: whether the newborn's parents
still exist as they were — a parent may have died, and history is a snapshot, not a join.

A person's semantic location is pure simulation state, not a projection coordinate. `at_settlement`
uses `people[].settlement`; `at_home` names one household, then resolves through its home building
and logical anchor. The `SimulationData` constructor rejects a missing household, non-membership,
no household home, a missing building or any cross-settlement reference. No Minecraft position,
loaded-state value or entity UUID is written. Death snapshots keep the final semantic location.

This is **not** a public format. Only `SimulationData`, its migration chain and `PersistedFields` are
contractual; the layout of anything else may change.

**What is not in this file.** There is no entity UUID, position, equipment, player-interest record or
whole entity snapshot. A person persists only logical identity/state plus the minimum projection
epoch and active flag. The V1 automatic/explicit ownership marker is adapter memory, deliberately
not persisted; the existing logical active flag remains the durable generation fence. The Minecraft
entity has its own native persistence, but it is never authoritative and cannot write back. On load
the server invalidates all active projection generations; an entity from the previous run is stale
until it discards itself. Player-interest V1 introduced the durable generation fence in schema 7;
the terminal-death slice extends the document to schema 8 with explicit life state and a closed
history discriminator. A persisted dead person remains dead and can never rematerialize.

**No block, block state or blueprint is in this file either.** A building persists its identity, its
owner, where it is and how far its projection has got — one bit per blueprint cell — and nothing
about the shape itself, because the shape is code ([ADR-0011](adr/0011-building-projection.md)) and
because the world is not the record. The consequences are deliberate: a world of ten thousand
buildings costs 10,000 entries and about 20 bytes each, and a building whose blocks were demolished
by a player loads back as complete, because the model was never updated to say otherwise. That is
the trade the slice makes in exchange for a building existing independently of its blocks, and it is
why a conflicted projection is persisted rather than resolved.

A household persists its identity, its settlement, an ordered list of member ids and one optional
building id. A person's `at_home` state references only the household; `household → home building
→ anchor` resolves the location without copying a building id or coordinates onto that person.
These are separate claims: household membership and a household's home do not by themselves assert
that any particular member is currently at home. A home may never have been projected and chunks
may never have been loaded; the logical location still survives unchanged.

Kinship is one level further in, and it is the smallest relation in the file. A person's parents are
a list on the child — the order is the order they were assigned in — and a spouse pair is **one**
long, written on the pair's lower-id endpoint, with the reverse direction derived at load rather than
stored. That is what makes a one-sided spouse impossible to persist: there is no second field to
disagree with the first, and the loader refuses a file in which one person holds two links or two
people claim the same person. Nothing about kinship is a location, a household or a physical fact;
a dead person's kinship is written exactly as a living person's, because death is a field and not a
removal ([ADR-0015](adr/0015-kinship.md)).

### Schema history

| Version | Shape | Written by |
| --- | --- | --- |
| 1 | clock only | the bootstrap build |
| 2 | clock + settlements (locations read as overworld) | the settlements build |
| 3 | + `dimension` on each location, + `history` | the history build |
| 4 | + `population` on each settlement | the population build |
| 5 | + `subsistence_capacity` on each settlement | the subsistence-capacity build |
| 6 | + `seed` | the deterministic-randomness build |
| 7 | + `people` with projection epoch/active state | the player-interest/person-projection build |
| 8 | + person `life_state`; typed `settlement_founded` / `person_died` history | the terminal-death build |
| 9 | + `buildings`, with per-cell projection progress and an optional conflict | the building-projection build |
| 10 | + `construction_work` / `construction_required` on each building | the logical-construction build |
| 11 | + `households`, with an ordered member list and an optional home building | the household build |
| 12 | + `parents` and `spouse` on each person | the kinship build |
| 13 | + an optional `birth_tick` on each person | the temporal-identity build |
| 14 | + `person_born` as a third `history[].type`, carrying the newborn snapshot | the birth-transaction build |
| 15 | + each person's closed semantic location (`at_settlement` or `at_home` via household id) | the semantic-person-location build |
| 16 | + each person's occupation kind and optional workplace `BuildingId` | the occupation build |
| 17 | + `at_work` as a third person location, with no companion reference | the work-routine build |
| 18 | + `resources` on each settlement, as a list of `{kind, quantity}` | the resource-ledger build |
| 19 | + `food_demand`, `food_allocated` and `food_shortage_days` on each household | the food-security build |
| 20 | + `food_episode_demand` / `food_episode_allocated` on each household | the shortage-episode build |
| 21 | + an optional `sex` on each person | the reproductive-identity build |
| 22 | person `name` becomes optional | the optional-human-name build |
| 23 | settlement `name` becomes optional | the fresh-world-bootstrap build |
| 24 | + `ended_pairs`, and the current `spouse` link is narrowed to a pair whose **two members are alive**; a 23 → 24 step archives every live-dead link, undated | the relationship-lifecycle build |

## When it is written

The simulation does not write the file, and it does not mark anything dirty. Once a minute the glue
**captures one frozen generation** of the world — the clock, the seed and the list instances the
collections are already holding — and hands it to the persistence service, which validates it, encodes
it, compresses it, forces it and writes it as a candidate file on its own thread. The file itself is
replaced at a flush the game performs:

- **Vanilla autosave**, every `AUTOSAVE_INTERVAL = 6000` ticks (~5 minutes of real time) —
  `MinecraftServer.java`;
- **an explicit save**, e.g. `/save-all`, or `save-all flush` over RCON;
- **server shutdown**.

At such a flush the promotion happens inside the game's own `saveAllChunks`, through the
`LevelEvent.Save` hook, and it takes one of two shapes: promote the candidate for the newest requested
generation by an atomic rename (about 1 ms, whatever the world weighs), or — when nothing fresh was
prepared — prepare and commit on the flushing thread, which costs what a save used to cost and is what
keeps a flush from ever committing a world older than the one it was asked for. Either way a flush that
returns has made the newest requested generation durable, which is why `/save-all` still cannot report
success for work that is merely queued. See
[ADR-0033](adr/0033-prepared-monolithic-persistence.md) for the ownership split and the generation
model.

The durability *moments* are therefore exactly what they were, and the cadence is unchanged: the
glue's tick calls only capture a generation, the worker does the I/O off the tick, and the game still
decides when it is worth replacing the file. Forcing a full world save every minute would be exactly
the cost this project is designed to avoid, and the most a hard crash can lose is still a few minutes of
simulation.

**What that rhythm costs is measured, and it is not free.** A whole-world save is 11.08 s of work at a
million identities — 4.31 s of which used to block the server thread, encoding the entire document
before the write could even start, and it crossed one 50 ms tick at roughly 11,600 identities. That
half has now moved off the thread: what the server thread pays is the capture (3.9 ms at a million
identities, of which history's defensive copy is nearly all) and, at a flush, one rename (~1 ms at
every scale). Nothing about the file, the schema or the moment it becomes durable changed. The
stage-by-stage figures are in
[PERFORMANCE.md](PERFORMANCE.md#what-the-production-path-costs-capture-included) and
[ADR-0033](adr/0033-prepared-monolithic-persistence.md); the *remaining* problem — a one-record change
still rewriting the whole 22.78 MB document — is unchanged and deferred to
[ADR-0031](adr/0031-persistence-scale.md), which sets the thresholds for it.

**The autonomous subsystems add almost no persisted state of their own.** Every one of them is a
function of what is already on disk plus the tick: population and subsistence capacity are
settlement fields, the work routine's phase is derived from `tick % TICKS_PER_DAY`, construction is
per-building counters, and food production and household consumption both derive their arithmetic
from the stored households, the stored people and the `resources` list that schema 18 added. None
keeps a timer, a last-run tick, a per-worker accumulator, a demand total or a shortfall counter.

The one exception, and the only autonomous subsystem state on disk, is the food-security record
schema 19 added to `households[]` and the shortage episode schema 20 added beside it: the demand and
allocation of a household's most recent completed daily allocation, its consecutive shortage days,
and the demand and allocation summed over those same days. That is not a timer or an accumulator —
it is the pass's *result*, held by the household it belongs to rather than recomputed on demand, and
it exists because a shortage's duration and depth cannot be derived from a current ledger. Nothing is
written for a household that has not completed a day, so a legacy file loads as genuinely unobserved
rather than as fed: the migration steps 18 → 19 and manufactures nothing, and a stale-store
inference of "yesterday's demand" is refused by the constructor rather than guessed at.

**The 19 → 20 step is `stampAs(20, data)`, and that is the whole of it.** The cumulative totals of a
household's current episode are not reconstructable from its last day and its streak —
`lastDay × streak` is a number no allocation ever produced, because demand changes as people are born
and die — and a zero would assert that a household in a live shortage has been fed nothing. So the
step fabricates nothing and the decoder leaves the episode pair **absent**, which is what tells the
model that a nonzero streak with no totals is a real shortage whose depth is not known. The known
last day and the known streak are carried forward untouched: a household short for nine days is
still short for nine days after the upgrade, and only a fact about its depth is missing. The totals
become knowable again at the next day that ends the episode. See
[ADR-0027](adr/0027-shortage-episodes.md).

**The 20 → 21 step is `stampAs(21, data)`, and that is the whole of it.** Nothing in a schema-20 file
says what any person's biology was, and every way of guessing would be an invention: a name says
nothing, a parent slot is an assignment order, a spouse position is an id comparison, a household role
and an occupation are facts about a life, an age is a subtraction, and a creation order is an accident
of enumeration. So the step fabricates nothing and the decoder leaves the field **absent**, which is
what tells the model that the biology is unknown rather than that the file predates a field it once had.
The 177 identities of the development world came through that step as 177 unknown people, with **no
population correction, no new identity and no new fact**; a restart afterwards reported no second
upgrade and every value came back exactly, with the deliberately created known and unknown identities
unchanged. The same rule `people[].birth_tick` has followed since schema 13: **absence is a fact, and
a migration may only stamp the version** ([ADR-0040](adr/0040-reproductive-identity.md)).

**The 23 → 24 step is not a stamp, and it is still not an invention.** Schema 24 narrows what
`people[].spouse` means: before it, the field meant *the only pair this person will ever have*, and a
survivor whose partner had died kept it; from 24 it means *a pair whose two members are both alive*, so
a link with a dead endpoint is a shape the new schema refuses to hold. The step walks the people in
creation order once and, for each canonical link, does exactly one of two things: **both endpoints
alive → nothing at all**, and **one endpoint dead → the link is cleared and one `EndedPair` is appended**.
A link that names a person the file does not hold is a referential defect and is refused rather than
repaired. What the step will not do is date the end: a `Person` carries no death tick, the tick lives in
the `PersonDied` fact and a migration never replays history, and every other candidate (the world's
clock, the younger endpoint's adulthood, the first child's birth) is a value no operation ever produced.
So every archived end is stored with **no `ended_at` field at all**, which is the model saying what it
knows — this pair is over, and nobody recorded when. This is the first step in the chain that
*transforms* a relationship rather than stamping a version, and the two rules it keeps are the two every
step keeps: it manufactures no data, and it derives nothing from the clock or the file. It costs 4.1 /
36.2 / 468.4 ms at 10k / 100k / 1M identities, and its table is in
[PERFORMANCE.md](PERFORMANCE.md#measured-what-both-steps-that-end-a-pair-cost)
([ADR-0054](adr/0054-relationship-lifecycle.md) §12).

**The settlement food-stress view adds nothing at all**, and that is deliberate
([ADR-0028](adr/0028-settlement-food-stress.md)). It is a derivation over the household records
above, computed on demand, cached nowhere and persisted nowhere — so there is no schema step, no
version bump and no codec change, and a save-and-reload of unchanged canonical state produces the
view identically because everything in it is already a function of what is on disk. Persisting a
derived value would put a second copy of every number in the file, and the second copy is the one
that eventually disagrees.

**The demographic-coverage view adds nothing either**
([ADR-0029](adr/0029-demographic-coverage.md)). It is derived on demand from three already-persisted
families — the settlement's own aggregate population, its person records and its households' member
lists — so there is no step, no bump and no codec change. Its headline number, the signed gap
between the aggregate population and the living identities, is the one value here that most tempts a
schema, because a disagreement between two counts looks like a fact worth remembering. It is not
one: both counts are already on disk and the gap is their subtraction, so persisting it would create
a third copy that can disagree with either. It is also signed, and a negative value is a real and
reportable inconsistency rather than a reason to clamp or to store anything.

Everything else about the previous statement still holds, and is the reason a restart at any point
produces exactly the same future behaviour as a world that was never restarted: a restart mid-day
neither replays a consumed day nor needs any marker to avoid it, because there is no accumulated
state to replay. See [ADR-0023](adr/0023-food-production.md),
[ADR-0024](adr/0024-household-consumption.md),
[ADR-0026](adr/0026-household-food-security.md) and
[ADR-0027](adr/0027-shortage-episodes.md). Adding a timer, an accumulator or a projected
balance would be a schema change, and each one would need the version bump, a migration and tests
this runbook describes.

## The durability contract

Everything above says what is written. This section says what is *guaranteed*, which is a different
question and the one a crash asks. It was established by reading the code this build actually runs —
`MinecraftServer.autoSave`/`saveAllChunks`, `SavedDataStorage` and NeoForge's `IOUtilities.atomicWrite`
in Minecraft 26.2 / NeoForge 26.2.0.88 — and three labels are used deliberately: a **tested
guarantee** has a test in this repository, an **implementation property** is true of the code as
written but is not defended by a test here, and an **assumption** is something nobody has checked.

### Who owns what

Four things have to be true at once, and each has exactly one owner. The split is the whole design; the
code that implements it is `SimulationPersistenceService` and `SimulationSnapshot`.

| | Owner | Notes |
| --- | --- | --- |
| **Snapshot request** | The server thread | `WorldSimulation.captureSnapshot()` copies nothing but history's list; the glue calls it at its 1,200-tick interval and at the deliberate command paths that already asked for a save. A request is not durability. |
| **Preparation** | One bounded worker thread (`citystates-persistence`) | Validates (`SimulationSnapshot.document()`), encodes, compresses, `force`s and writes a candidate beside the file. It reads a frozen generation and a path, and nothing else — no Minecraft type, no domain operation, no clock. |
| **Durable commit** | The server thread, inside a flush the game performs | Promotes a prepared candidate by one atomic rename, or prepares and commits synchronously when nothing fresh was prepared. Never waits for the worker, and never commits an older world. |
| **Dirty acknowledgement** | Nobody: the record is deliberately never dirty | The game's own encoder is switched **off** for this file rather than left running beside ours, and a record found dirty at a flush is logged as an error and cleared. |

### The pipeline, in order

1. **A generation is captured in memory.** `ServerSimulation.requestSave` calls
   `WorldSimulation.captureSnapshot()`, which takes the clock, the seed and the list instances the
   collections are already holding. No record is copied; `List.copyOf` on an already-immutable list
   returns the same instance, and the one exception is `WorldHistory.all()`, which is a defensive copy.
   *Tested guarantee:* a captured generation shares the live model's lists rather than copying them, and
   is blind to everything that happens after it.
2. **The capture alone writes nothing, and marks nothing dirty.** The glue's call every 1,200 ticks does
   no I/O at all *(implementation property)*; it makes the generation the one the next flush will commit.
3. **A preparation happens on the worker.** The service's `SavePreparer` — `CodecSavePreparer` in
   production — validates the generation by building its document, encodes it with the same codec a load
   uses, wraps it exactly as the game's own writer does, and writes it with `IOUtilities` beside the
   live file, under a generation-stamped name (`simulation.dat.<n>.prepared`). *(Tested: the resulting
   bytes are identical to the game's own.)*
4. **On a flush, the newest requested generation is committed.** `LevelEvent.Save` is posted inside
   `ServerLevel.save`, which autosave, `/save-all` and shutdown all call; the hook promotes the prepared
   candidate with `Files.move(..., ATOMIC_MOVE)` (falling back to a replace where the filesystem has no
   atomic move), or prepares and commits on the flushing thread if no fresh candidate exists. *(Tested
   guarantee: a stale candidate is never promoted, a failed preparation leaves the previous file
   untouched, and a flush never reports success for queued work.)*
5. **Load** is unchanged and is still the game's own: the registered `SavedData` reads and decodes the
   file, the migration chain runs in memory, and any failure pre-empts the whole session's writes. The
   read path is the only thing the record is for.
6. **Candidates are never authority.** A candidate left behind by a crash is deleted when the next
   session starts, and only `simulation.dat` is ever read. *(Tested guarantee.)*

### The two operating modes, and only one of them is the target

This is the single most misreadable thing about the design, so it is stated as its own rule rather
than left in a table. A flush makes the newest requested generation durable in one of two ways, and
they are **different modes with different costs**:

| Mode | When | What the authoritative thread pays | At 1,000,000 identities |
| --- | --- | --- | --- |
| **Prepared promotion** — the normal path | a candidate for the newest generation is already prepared | one `request` at capture time (4.47 ms at the target) and one atomic rename at the flush (1.03 ms, flat in world size) | **≈ 4.5 ms of capture plus 1 ms of commit, against a 50 ms budget — about 9% of it.** This is the target the era's stall budget is declared against. |
| **Synchronous fallback** — the degraded path | the flush arrives with nothing fresh prepared, so the generation is prepared on the calling thread | a whole validation, encode, gzip, `force` and write, plus the same rename | **≈ 10.9 s.** Correctness is chosen over latency: the alternative would be committing a world one generation old. It is counted (`citystates status` reports `fallbacks`) so a world that pays it every flush is visible rather than inferred. |

**Roadmap I does not guarantee a full-file save inside 50 ms.** It guarantees that *normal* prepared
persistence keeps the authoritative thread's work within budget at the declared target, that the
preparation itself is background work in the normal case, and that when immediate durability is
required and no sufficiently fresh candidate exists the system degrades **explicitly and visibly**
rather than silently widening the window in which a crash loses data. The measured figures for both
modes are in
[PERFORMANCE.md §What the production path costs](PERFORMANCE.md#what-the-production-path-costs-capture-included)
and the decision is [ADR-0033](adr/0033-prepared-monolithic-persistence.md).

### What a crash leaves

| Crash point | On disk afterwards | Loss |
| --- | --- | --- |
| before a generation is captured | the previous `simulation.dat`, untouched | simulation progress since the last flush |
| after capture, before any preparation | the previous file, untouched | as above |
| during validation, encoding, compression or the candidate write | the previous file, untouched, plus a partial `simulation.dat.<n>.prepared` and/or an abandoned `simulation.dat*.neoforge-tmp` | as above; both leftovers are deleted at the next start, and the game's own load-time cleanup already removes the temporary files |
| during the rename (the commit) | the previous file or the new one, never a mixture *(implementation property: an atomic rename; where `ATOMIC_MOVE` is unsupported NeoForge falls back to a non-atomic replace, and in that window this can be a truncated file)* | as above, or nothing |
| between the rename and the next flush | the new file | nothing |
| at any point in another saved-data file's write | each file is internally consistent; two files may be a generation apart | as above for this file |

**A brand-new world had nowhere to write, and a real server is what found it** *(tested guarantee)*.
The file lives under the world's own `data` directory, and the game creates a namespace's directory
only when *its own* saved-data storage writes there — which this design deliberately prevents, because
the service owns the file and the game's record is kept clean. On a world that had never been simulated
the directory therefore did not exist, `Files.createTempFile` refused a parent that was not there, and
the first flush failed with `NoSuchFileException` on **every** generation: the world ran perfectly and
was never recorded. `SimulationPersistenceService` now ensures its own directory exists before every
write — before each write rather than once at construction, because a directory can disappear
underneath a running server — and a test points the service at a path whose directory is absent and
asserts that the world records itself anyway. See
[ADR-0049 §9](adr/0049-founding-population-policy.md#9-what-the-real-server-found-two-boots-one-document-and-a-defect).

**No half-a-world, ever** *(tested guarantee, by construction)*: the whole simulation is one NBT
compound in one file, so there is no state in which some records were replaced and others were not. A
logical operation that changes a person, a household and history together is one document, and the
document is replaced in one step. That is the property which makes a database-free persistence design
viable here, and it is also the property a future sharded format has to buy back explicitly — see
[ADR-0031](adr/0031-persistence-scale.md). A prepared file keeps it: the commit is still one rename, so
the table above is unchanged, except that a candidate left behind by a crash is ignored and **deleted**
rather than trusted — the service reclaims every `simulation.dat.*.prepared` and `.fallback` in the
directory when a session starts, and only `simulation.dat` is ever read. See
[ADR-0033](adr/0033-prepared-monolithic-persistence.md).

**The durability point of this file is now the rename, and it happens inside the flush** *(tested
guarantee)*. That is worth stating because it is the one thing this design changes about the contract's
shape: the game's own dirty flag is not involved for this file at all, so there is no window in which
some other layer believes the world was saved. A crash between a request and a flush still loses up to
one interval of simulation — the capture is not a write — and the glue re-requests within one save
interval, because the generation carries the tick and the tick always changes.

**An unreadable file starts an empty world in memory, and writes nothing** *(tested guarantee)*. The
session keeps the file for inspection and refuses to save, so what is on disk is preserved; what an
operator sees in game is a settlement-free, person-free world, and the log says why. Nothing is
repaired and nothing is partially applied.

### What a migration does to the file

`SimulationDataMigrations.migrate` runs in memory on what was decoded, so the file on disk is the old
schema until the next flush. When a migration (or an invalidation of stored projections) changed the
state at startup, the glue **requests a save immediately**, so the generation the next flush commits is
the migrated one and the file is normalised rather than left in the old schema *(implementation
property; the request is a capture, and the write still happens at the game's flush)*. A crash before
that leaves the old file, and the next start repeats the same migration from the same bytes — safe
precisely because a step invents nothing and produces the same result twice. **An old schema is
stamped in memory at startup and rewritten at the next flush, not immediately on load.**

### Determinism of the file

The encoded bytes are a pure function of the simulation state *(tested guarantee: the pipeline harness
asserts that encoding one document twice produces identical bytes)*. Every written list is in creation
order, the resource ledger is written in the vocabulary's declaration order, and no field is read from
a hash iteration. Two worlds in the same state therefore produce the same file, which is what lets a
save be reasoned about as a snapshot rather than as a stream of edits.

### What is deliberately not durable

Derived views (settlement food stress, demographic coverage), the work routine's phase, `Persons`'
lookup and kinship indexes, and the adapter's projection ownership marker. Each is a function of
persisted state or of the tick, so persisting one would create a second copy that can disagree with
the first. The physical Minecraft entity has its own native persistence and is never authoritative.

## What happens on load

1. The server reads `simulation.dat` (creating a fresh state if the world is new).
2. The codec decodes it. A missing `settlements` list or `history` decodes as empty — that is how v1
   and v2 files load — a missing `dimension` decodes as the overworld, which is what a location
   written before schema 3 could only have meant, a missing `population` decodes as the founding
   baseline, which is the only population a pre-schema-4 world can be said to have, a missing
   `subsistence_capacity` decodes as the founding capacity for the same reason, a missing `seed`
   decodes as the documented legacy default because there is no seed in an older file to recover and
   deriving one from the clock or contents would invent data, and a missing `people` list decodes as
   empty because a pre-schema-7 world could not have recorded logical people. A missing person
   `life_state` means alive because schema 7 had only living people; a missing history `type` means
   `settlement_founded` because schemas 3–7 had only that fact type. A missing person `parents` list
   means no parents and a missing `spouse` means no spouse, because a pre-schema-12 file recorded no
   kinship in any form: parentage is not readable from a settlement and a household is not a
   marriage. A missing `birth_tick` means the birth time is **unknown**, and it stays unknown: the
   world's start, a settlement's founding and the person's creation tick are all knowable and none
   of them is a birth, so an older world is never given one ([ADR-0016](adr/0016-temporal-identity.md)).
   A file written before schema 14 contains no `person_born` fact and gains none: a known `birth_tick`
   is a stored point in time, not evidence that a birth was ever recorded, and history means "this was   recorded" ([ADR-0017](adr/0017-birth-transaction.md)). Missing location fields on schema 14 and
   older people become `at_settlement` from their persisted settlement affiliation only; even if the
   file has a household home, migration does not claim the person was at home

   ([ADR-0019](adr/0019-semantic-person-location.md)). A missing `occupation` on a schema 15 or older
   person is `unassigned` with no `occupation_workplace`, and that is the only reading: a household
   home, a finished building or a populated settlement is not evidence that anybody worked anywhere,
   so no workplace and no employment history is manufactured
   ([ADR-0020](adr/0020-occupation.md)). A schema 16 or older person keeps the location they had, and
   that is the whole 16→17 step: an occupation and a home together are the state after a morning,
   not the state a file recorded, so nobody is advanced to a workplace by a migration. A file that
   claims `at_work` for a person whose occupation names no workplace is rejected as unreadable
   ([ADR-0021](adr/0021-work-routine.md)). A missing `resources` list decodes as **empty**, and that
   is the whole 17→18 step. A settlement that predates resource accounting holds nothing, and nothing
   is reconstructed for it: not its population, its capacity, its buildings, its people's
   occupations, its age or its founding tick. A stockpile is a count somebody took, and knowing a
   count was *possible* is not a count ([ADR-0022](adr/0022-resource-ledger.md)).

   A building with no `construction_work` is **finished constructing**, and a missing
   `construction_required` is 3. This is a stated modelling decision rather than a fact recovered
   from the file, and it is the only reading that keeps a schema 9 world loadable: under schema 9 a
   declared building was already the finished thing, so a world whose projection progress is
   `complete` would otherwise be a document the core refuses, because a projection may not outrun
   its construction. The alternative default — not started — was considered and rejected: it would
   have made every existing world's buildings re-construct for three in-game hours, which is a claim
   the file cannot support ([ADR-0012](adr/0012-logical-construction.md)).

   A missing `households` list decodes as empty, and it is the one default here that **cannot** be
   wrong about anything it silently replaces, because no household can be deduced from a world's
   other data. A pre-schema-11 world recorded who lived with whom in no form at all: settlement
   membership is not household membership, and two people in the same settlement are not thereby
   living together. The migration therefore invents nothing — no household, no member, no home — and
   it is not permitted to ([ADR-0014](adr/0014-households.md)). That is the difference between a
   readable absence and a fabricated one, and it is why schema 11 needed no defaulting rule for a
   field that *means* something. The kinship fields are the same case one schema later: no parent
   and no spouse can be deduced for an existing world, so a schema 11 file upgrades with both left
   empty ([ADR-0015](adr/0015-kinship.md)).
3. `SimulationDataMigrations.migrate(...)` brings it to `CURRENT_VERSION`; if a migration ran, the
   server logs `Upgraded simulation data from schema vN to vM`.
4. `Settlements.restore(...)` rebuilds settlements, `Persons.restore(...)` rebuilds people and
   `Buildings.restore(...)` rebuilds buildings, rejecting duplicate identities and missing settlement
   references; `Persons.restore` additionally rejects an unknown parent or spouse, more than one
   persisted spouse link on one person, a person claimed by two spouse pairs, and a cycle in the
   stored parent links — one iterative traversal that also builds the derived spouse index;
   `Households.restore(...)` rebuilds households in persisted order, rejecting duplicate
   household ids, people claimed by two households, or a building claimed as two homes; membership
   and home resolution indexes are derived from these canonical records and are not persisted.
   Both before and after that, `SimulationData`'s own constructor checks every household and every
   kinship reference against the settlements, people and buildings in the same document: an unknown
   settlement, an unknown member, an unknown home, a member or home from a different settlement, a
   person in two households, a building that is the home of two, or a parent or spouse that does not
   exist is a document we do not understand, not one to repair, and the kinship check is re-run
   before the assembled document is handed to the writer. The same check refuses the relationship
   defects schema 24 can now express — a pair held **both current and ended**, an ended pair recorded
   twice (either orientation), an ended pair naming a person the file does not hold, and an end dated
   after the document's own clock — and refuses a current `spouse` link with a dead endpoint **at schema
   24 and above**, reading it in the old vocabulary and then migrating when the file is older.
   `EndedPairs.restore(...)` rebuilds the ended store beside the people, refusing a duplicate pair in
   either orientation and keeping read order.
5. `WorldHistory.restore(...)` rebuilds the closed fact union, rejecting unknown types, facts that
   are out of chronological order, death facts that do not carry a dead snapshot, and birth facts that
   cannot describe their world — a missing person, a birth time that disagrees with the person's
   stored one, or a second birth fact for one person.
6. **The population reconciliation runs as the world is built.** `new WorldSimulation(context, …)`
   groups the living identities by settlement in one pass, recomputes each settlement's stored
   `population` from them, and logs every settlement whose count changed with both numbers. It creates
   nobody, deletes nobody, records no fact, consumes no identity, reads no clock and changes no schema.
   It is here — inside the load, before `restoreTick` and before anything can hold a reference to the
   world — precisely so that it cannot be skipped: a `WorldSimulation` that exists is already
   reconciled, so no subsystem can observe a stale count and no save can be prepared from one. See
   [ADR-0035](adr/0035-demographic-authority.md).
7. `WorldSimulation.recoverPersonProjections()` invalidates every persisted active projection. Any
   loaded entity with an older epoch is stale and discards itself; no entity UUID or automatic
   ownership marker is restored. A relevant player may acquire a new generation at the next
   once-per-second poll, using the semantic location's anchor and only when its chunk is already ready.
   An `at_home` person uses the household home's logical building anchor, even if that building's blocks
   were never projected; unloaded or obstructed placement defers representation without changing the
   person.
8. The upgraded data is written back on the next save, so an old file is normalised once rather than
   migrated on every start. A migrated world gains no people, deaths or historical facts it never
   recorded. A reconciled count is written back the same way: the correction is a value the file
   simply holds differently next time, not a migration and not a schema change.
9. `WorldSimulation.restoreTick(tick)` resumes the clock, so the next tick processed is
   `restored + 1`: no tick is re-run and none is skipped by a restart.
10. **A genuinely new world is begun, and only a genuinely new world is.**
    `ServerSimulation` asks the world's own save directory whether a simulation document exists
    *before* the storage is consulted, and `FreshWorld.isGenuinelyNew` answers yes only when there is
    no document **and** the loaded state is the current schema, at tick zero, and empty in every list.
    When it answers yes, `FreshWorld.begin` moves the clock to the epoch — 701,280,000 ticks, a
    derived whole number of 30-day windows — creates one settlement through the ordinary allocator,
    with no name, no history and no people, anchored at the level's own spawn position, and commits
    the founding population into it. The document the first flush writes **is** the record that the
    world has begun, which is why a migrated legacy world, an extinct world and a restart all answer
    no forever afterwards. See [ADR-0048](adr/0048-fresh-world-bootstrap.md) and
    [ADR-0049](adr/0049-founding-population-policy.md).
11. **The epoch, the settlement and the people are one unit, and no flush happens inside it.**
    `FreshWorld.begin` is one call, and the startup path requests nothing between its halves, because
    the discriminator is *whether a document exists*: a world recorded holding an epoch and a
    settlement and nobody would be a world that has begun and can never be populated, and a refusal
    from the founding commit aborts startup with nothing written so the next boot re-runs the
    identical operation. Only when the beginning has returned does the startup path request the flush
    that records the world as existing.
12. A migrated or newly begun world is requested for the next flush immediately, so the state the
    world is in now becomes the generation the next flush commits. If the process dies first, the
    next startup repeats the same migration or the same beginning safely: nothing partial was ever
    written, and a beginning that re-runs produces the identical world — no duplicate people, because
    none of the previous in-memory state survived.

## Failure policy

| Situation | Behaviour |
| --- | --- |
| Version equals `CURRENT_VERSION` | Load normally. |
| Version older, migration step registered | Upgrade, log, write the upgraded file back. |
| Version older, **no** step registered | Log an error, start fresh, **write nothing this session**. |
| Version newer than this build | Log an error, start fresh, **write nothing this session**. |
| `data_version` missing or `< 1` | Same as above: treated as unreadable, not as "version 1". |
| Payload fails to decode or validate (bad name, off-world coordinate, negative tick, malformed dimension id) | Same as above. |
| A negative population | Same as above. A settlement cannot have negative people, so the file is treated as corrupt rather than clamped to a plausible number. |
| A negative or over-large `subsistence_capacity` | Same as above. The same argument as population: a capacity the player never wrote is not a value to repair, it is a file we do not understand. The valid range is `[0, 500]`. |
| An unknown `resources[].kind` | Same as above. The resource vocabulary is closed, and substituting one kind for another would be a world quietly lying about its own stocks. |
| A negative `resources[].quantity` | Same as above. A quantity is not representable if it is negative, so the file is not repaired to zero. |
| The same resource kind listed twice | Same as above. Ten food and then five food is not a file with an ordering problem; it is a file whose meaning is not knowable, and keeping either number would be inventing data. |
| Duplicate settlement or person ids | Same as above. Two objects sharing an id would shadow each other in any index; the file is treated as corrupt rather than silently edited. |
| A person references a missing settlement | Same as above. The association is invalid rather than repaired to an arbitrary settlement. |
| A fact dated before the fact before it | Same as above. History is chronological by construction, so an out-of-order file is not silently reordered. |
| An unknown history `type` | Same as above. The persisted union is closed; the reader does not guess which payload shape was intended. |
| A founding fact whose `at` disagrees with its settlement's `founded_at` | Same as above. Two answers to the same question; guessing which is right would edit a world's history. |
| A dead person with an active projection, or a death fact carrying a living person | Same as above. Death is terminal, and it is one commit however it was reached: an exact current projection generation, or the logical operation with nothing to fence. |
| A household referencing a missing settlement, an unknown member, or an unknown home building | Same as above. The references are the household; a household with an invented owner or an invented resident is not the household that was written. |
| A household member or home from a different settlement than the household | Same as above. The same rule as a person's settlement, one level further out. |
| A person who is a member of two households, or a building that is the home of two | Same as above. Membership and residence are single facts, and a file holding two answers is not silently resolved by keeping the first. |
| A duplicate household id | Same as above. Two households sharing an id would shadow each other in any index. |
| A person at home through a missing household, non-member household, household without a home, missing building or cross-settlement chain | Same as above. The semantic reference is invalid and is rejected rather than redirected. |
| A parent or spouse id that names no person | Same as above. A reference to nobody is not a relationship with somebody unknown. |
| A person holding two persisted spouse links, or two pairs claiming one person | Same as above. A spouse is one fact held one way; a file with two answers is not resolved by keeping either. |
| A cycle in the persisted parent links | Same as above. Kinship is acyclic by construction, and a file that is not is corrupt rather than reordered or truncated. |
| A current `spouse` link with a dead endpoint, **at schema 24 or above** | Same as above. From 24 the link means *a pair whose two members are both alive*, so a dead endpoint in it is a writer that forgot to archive an end, and accepting it would put the overload back. It is checked **only at 24+** on purpose: at 23 and below the same field meant the wider thing, so a legacy file is read in the old vocabulary and then migrated rather than refused. |
| A pair held **both current and ended**, one pair ended twice (either orientation), an ended pair naming a person the file does not hold, or an end dated after the document's own clock | Same as above. A world that cannot answer "is A paired to B" without choosing a direction is exactly the overload schema 24 removes; one pair ends once; a reference to nobody is not a relationship with somebody unknown; and an end after the clock is a contradiction, the same one a birth after the clock is. |
| A known birth later than the tick the document was written at | Same as above. A birth after the clock is a contradiction rather than a lifetime, and it is the one temporal inconsistency the document can see. A birth in the past relative to a settlement's founding is *not* invalid and is not checked — people can predate settlements. |
| A birth fact naming a person the document does not hold, or whose `at` disagrees with that person's `birth_tick` | Same as above. The fact and the world must agree about when somebody was born; a file holding two answers is not resolved by keeping either. |
| Two birth facts for one person | Same as above. A person is born once, and the only writer of a birth fact creates the identity it describes, so a second fact is a document the model cannot have produced. |
| A death fact naming a person the document does not hold | Same as above. History is a record about the people in the file, and a fact about somebody the world lost rather than buried is corrupt. |
| A background preparation fails (out of space, an unreadable directory, a validation refusal) | Logged and counted, and the authoritative file is untouched. The generation is not published as prepared, so the next flush prepares the document itself rather than committing an older world: **one failure never disables the fallback**. Nothing about it reaches simulation state. |
| A flush cannot promote or prepare | `FAILED` is reported and logged with an explicit stale-file warning, and the previous file stays valid. A shutting-down server therefore writes nothing and says so rather than reporting success. |
| A partial candidate, or one left by a crashed session | Never promoted, never read, and deleted at the next start of a session. Only `simulation.dat` is authority. |

The common rule: a file we do not fully understand is never written over. The cost is one session of
simulation progress and a log line for the operator; the alternative is silently replacing a
year-old world.

## Recipes

**Adding a field that old data can live without.** Add it with a default on the read side (as
`settlements` does), keep `CURRENT_VERSION` as it is, and note the field in the table above. Old
files remain meaningful without being touched. Two rules for the codec:

- **Always write it, even when it equals the default.** Use the `Optional`-returning overload and
  apply the default in the mapping, not `optionalFieldOf(name, default)`, which omits the field when
the value matches. Only write a defaultable field when it can never be reinterpreted later.
- **Never let a default carry information the old schema did not have.** A missing dimension means
  the overworld because that is what a pre-schema-3 location *meant*; a missing height would mean
  nothing, so it would have to be left absent and modelled as optional.

**Adding a field that changes what the document means — or makes an absence meaningful.** Bump
`CURRENT_VERSION`, register a `Step` in `SimulationDataMigrations` keyed by the version it upgrades
*from*, and add tests in both `SimulationDataMigrationsTest` and `SimulationDataCodecTest`.

Version 1 → 2 is exactly this case, and it is worth understanding why it was bumped even though
`settlements` is readable as absent. A v1 file means "saved by a build that had never heard of
settlements"; a v2 file with an empty list means "a world where none have been founded". They are
behaviourally identical today and would be indistinguishable on disk if we had not recorded the
version — and the migration is the point: the chain now has a real, exercised member before the first
migration that has to transform data. **A step always produces the literal version it owns**, never
`CURRENT_VERSION`, so that a later version 3 does not retroactively change what v1 upgrades to.

Version 2 → 3 (dimension-aware locations and history), version 3 → 4 (population), version 4 → 5
(subsistence capacity), version 5 → 6 (seed), version 6 → 7 (people), version 7 → 8 (life state
and typed history), version 8 → 9 (buildings with per-cell projection progress), version 9 → 10
(construction progress), version 10 → 11 (households), version 11 → 12 (parents and one canonical
spouse), version 12 → 13 (an optional known birth time), version 13 → 14 (the `person_born` fact
type) and version 14 → 15 (semantic person location) are the same shape for the same reason,
plus the standing rule below.
**A step stamps the version and carries the payload forward; it never manufactures data.** Absent
fields get their historical meaning while the document is decoded — no settlements meant no
settlements, no dimension meant the overworld, no history meant nothing recorded, no population or
capacity meant the founding baseline, no seed meant the documented legacy default, no people list
meant no people, no person life state meant alive, no fact type meant the sole founding type, no
building list meant no buildings, no household list meant no households, no `parents` or `spouse`
meant no kinship, no `birth_tick` meant an unknown birth, a history written before schema 14 has
no birth facts because a timestamp is not a recorded birth, and a person location absent beforeschema 15 means the person's existing settlement association only — so by the time a step runs the
payload already has the current shape. The consequence worth stating plainly: a v2 world with
settlements and no history migrates to a v3 world with settlements and **no history**,

even though every founding time is known and a fact could be reconstructed from it. History means
"this was recorded", not "this can be deduced". The same sentence is why a pre-schema-11 world gains
no households: they would have to be deduced from who shares a settlement. It is also why a
pre-schema-12 world gains no parents and no spouse: neither can be read off a settlement, a building
or a household. A step must also never
drop a field it did not
create, even if the old schema looks like it could not have contained it. See
[adr/0005-dimension-aware-locations.md](adr/0005-dimension-aware-locations.md),
[adr/0006-world-history.md](adr/0006-world-history.md),
[adr/0007-population.md](adr/0007-population.md),
[adr/0009-subsistence-capacity.md](adr/0009-subsistence-capacity.md),
[adr/0010-deterministic-randomness.md](adr/0010-deterministic-randomness.md),
[adr/0011-building-projection.md](adr/0011-building-projection.md),
[adr/0012-logical-construction.md](adr/0012-logical-construction.md),
[adr/0014-households.md](adr/0014-households.md),
[adr/0015-kinship.md](adr/0015-kinship.md),
[adr/0017-birth-transaction.md](adr/0017-birth-transaction.md),
[adr/0019-semantic-person-location.md](adr/0019-semantic-person-location.md),
[adr/0020-occupation.md](adr/0020-occupation.md) and
[adr/0021-work-routine.md](adr/0021-work-routine.md).

**Renaming or restructuring a field.** Bump the version and migrate. The field names in
`PersistedFields` are contract, not implementation detail.

**Changing what a value means.** Bump the version even if the layout is unchanged. A world saved
under the old meaning is not the same world. The 23 → 24 step is the worked example: the `spouse`
layout did not change, but a link with a dead endpoint means something different under the new
vocabulary, so the version moved, the migration archives those links, and a schema-24 file refusing a
dead endpoint is what tells the two meanings apart ([ADR-0054](adr/0054-relationship-lifecycle.md)).

**Changing `SettlementId` allocation.** Read
[adr/0004-settlements.md](adr/0004-settlements.md) first: ids are currently derived as
`max(existing) + 1`, which is only valid while settlements cannot cease to exist. Deletion turns the
allocator's high-water mark into persisted state.

## Verifying persistence by hand

The dev server's working directory is `neoforge/run/`. Write this into
`neoforge/run/server.properties` so it keeps ticking with nobody connected and can be driven
remotely:

```properties
pause-when-empty-seconds=0
enable-rcon=true
rcon.port=25575
rcon.password=citystates-dev
```

Then, while `./gradlew :neoforge:runServer` is running, any RCON client can force a write and a clean
stop:

```bash
# send "save-all flush", then "stop"
gzip -dc neoforge/run/world/data/citystates/simulation.dat | xxd | head
```

Expect `data_version` to be the current schema and `tick` to match how long the server has been
running (at most one save interval behind). Restarting should log the tick it resumed from and the
counts it loaded:

```
City States simulation started at tick 660916 (data schema v21, 4 settlement(s), 186 person(s), 0 building(s), 5 household(s), 18 historical fact(s), 5 subsystem(s), seed=424242, persistent=true, invalidated projection(s)=0, population correction(s)=0, building construction: none, building projections: none, households: 0 with a home, 5 without, 16 member(s))
```

**The persistence path itself is visible from the console, and worth watching.** `/citystates status`
reports the four generations and the write counters, so a world whose `prepared` is behind `requested`
has a worker that is behind, and a world whose `fallbacks` climbs is a world whose flushes keep arriving
before a preparation finished. The directory should hold `simulation.dat` and, between a preparation and
the next flush, exactly one `simulation.dat.<n>.prepared` — never a second candidate, never a
`*.neoforge-tmp`, and never a candidate that outlives a clean stop. Observed on 2026-09-27 against the
development world at five minutes of runtime, `save-all flush` over RCON, a shutdown and a restart:

```
  persistence: normal - prepared in the background and committed at each flush
  persistence generations: 6 requested, 0 preparing, 6 prepared, 5 committed
  persistence writes: 2 promoted, 0 prepared on the flushing thread, 0 failed

Simulation file committed at tick 580245 by promoting a prepared file (generation 1)
Simulation file committed at tick 584597 by promoting a prepared file (generation 5)   <- vanilla autosave
Simulation file committed at tick 588006 by a synchronous preparation, because nothing fresh was
    prepared (generation 3)                                                            <- shutdown
```

The shutdown line is the interesting one and it is the fallback, correctly: shutdown requests the world
as it is *now* and then flushes immediately, so nothing had been prepared for that generation yet and
the flush did the work itself rather than committing the previous generation. A restart then read
`tick 586379 (data schema v20, 4 settlement(s), 143 person(s), ... 12 historical fact(s), 6
subsystem(s), seed=424242)` with no upgrade and no fact lost, and the directory held only
`simulation.dat` afterwards.

**The strongest check available today** is to hand-write the previous schema's file and let the real
server migrate it, because that exercises the loader, the codec, the migration chain and the write
path together. A v2 file is the shape in the table above without `dimension` or `history`; loading it
must log `Upgraded simulation data from schema v2 to v3`, report `0 historical fact(s)` — no facts
invented — and, on the next save, come back as a v3 document whose locations carry an explicit
`dimension` and which contains an empty `history`. Both of those were wrong the first time they were
checked by hand, which is the argument for doing it by hand. The same applies to the newest links: a
v4 file with no `subsistence_capacity` must log `Upgraded simulation data from schema v4 to v5`, keep
its saved populations exactly, take the founding capacity (200) for each settlement, and write that
capacity back explicitly on the next save; a v5 file with no `seed` must log
`Upgraded simulation data from schema v5 to v6`, take the documented legacy default, and write that
seed back explicitly; a v6 file with no `people` list must upgrade to v7 with an empty list, never
manufacturing a person; and a v7 file whose people have no `life_state` and whose facts have no
`type` must upgrade to v8 by declaring those people alive and those facts `settlement_founded`,
without manufacturing a death. A v8 file has no `buildings` list at all, so it must upgrade to v9
with an empty one, and — the property that actually matters — **a v8→v9 migration must leave every
settlement, person and fact byte-identical**, because a schema that adds one collection has no
reason to touch anything else. That was verified against a real dedicated server on 2026-09-25: a
world holding 2 settlements, 31 people and 3 historical facts logged
`Upgraded simulation data from schema v8 to schema v9` and came back with all of them. The same
check on 2026-09-25 exercised the newest link against that same real world: it logged
`Upgraded simulation data from schema v9 to v12` — the whole chain in one load — reported its 31
people with no parents and no spouse invented, and wrote both fields back out on the next save. A
v11 file should behave identically: no kinship appears until a domain operation establishes it. The
temporal field was checked the same way on 2026-09-25, against that same world at schema 12: the
real server logged `Upgraded simulation data from schema v12 to v13`, all 31 people came back
`birth: unknown`, and a `birth_tick` written into one person by hand then loaded as
`birth: tick 240000` with an elapsed lifetime derived from the clock — surviving the server's own
save and a restart unchanged, while every other person stayed unknown.

**The newest link, 19 → 20, was checked the same way on 2026-09-26**, against the development world
holding a household with a live episode: the copy loaded at `data schema v14` and the server logged
`Upgraded simulation data from schema v14 to v20` — the whole chain in one load — and came back with
its 2 settlements, 34 people and 9 facts, and later with the 7 members it was driven to. After
`save-all flush` and `stop`, the restart reported `data schema v20` with **no** upgrade, and the
household's running episode came back as the exact totals it was holding. The property that matters
for this step is the one that cannot be checked on a file that had nothing to migrate: a **v19** file
holding a household *already short* must keep its streak and its last day, and must not acquire a
cumulative severity. That is covered in the core and codec suites rather than by hand here, because
hand-writing a v19 file whose household has a nonzero streak means editing NBT by hand for a case the
two suites state more precisely.

**The newest link, 23 → 24, is a transformation rather than a stamp, and it is covered by the two
suites rather than by hand for the same reason.** Hand-writing the case that matters — a schema-23 file
whose one `spouse` link points at a dead partner — means editing NBT, and the suites state it more
precisely: `SimulationDataMigrationsTest` loads a schema-23 document holding a live-live pair, a
live-dead pair, a dead-live pair, a dead-dead pair and an unpaired person, and asserts that the three
dead-endpoint links became **undated** `EndedPair` records while the live-live link stayed exactly as it
was and **no tick was taken from the history**; `SimulationDataCodecTest` round-trips a document
holding a dated and an undated ended pair beside a current one and asserts the undated end is written as
**no field at all** rather than as a zero, and that an older file with no `ended_pairs` list loads with
no ended relationships. What a real server would add to that is only the whole chain in one load and the
write-back, which is the same instrument every earlier link used and which the assembled core
save/restart tests already exercise ([ADR-0054](adr/0054-relationship-lifecycle.md) §12).

The newest link was checked the same way, against that same real world at schema 13 on 2026-09-25:
the server logged `Upgraded simulation data from schema v13 to v14`, all 31 people came back with
person 2 still at `birth: tick 240000`, and **not one `person_born` fact** appeared even though a
birth time existed to fabricate one from. A household was then created over RCON and a birth run
through `person birth`: the newborn came back as person 32 with the operation's own tick as its birth
time, both parents recorded, household membership already in place and one new fact that
`citystates info 2` printed as `person 32 born at tick 529461`, taking the world from 31 to 32 people
and from 3 to 4 facts. A deliberately invalid birth (`person birth Refused 2 2 1`, the same parent
twice) was refused with the reason and changed nothing: still 32 people, 1 household, 4 facts. After
`save-all flush` and `stop`, the restart loaded 32 people, 1 household and 4 facts, `person info 32`
returned the exact birth tick, and a second birth after the reload was allocated person 33 and
appended the fifth fact — so ids, history order and membership all continue across a restart.
