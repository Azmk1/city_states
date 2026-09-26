# Materialization (person V1 slice, building V0 slice and north star)

> **Two narrow slices are implemented.** A logical `Person` has a closed semantic location — the
> person's settlement or a household's home building — and can exist with no entity, materialize as a
> villager when a server-side player-interest check finds it relevant, remain projected through a
> hysteresis band, dematerialize when nobody remains relevant, and later materialize again with the
> same `PersonId`. If that projection actually dies, one epoch-fenced operation retains the logical
> person as dead and records one historical fact; it can never project again. Explicit operator
> commands remain available for debugging.
>
> A logical `Building` can be declared with no block in existence, and separately have its physical
> projection requested. The projection is additive, bounded to eight cells per cycle, never
> force-loads a chunk, resumes after a restart, and stops dead on a block it did not place — which it
> records rather than overwrites. See [ADR-0011](adr/0011-building-projection.md).
>
> There is no caravan, person progression, travel model or generalized materialization framework.
> Everything beyond these two slices remains **north star**. If you are looking for the logical
> model, read [SIMULATION.md](SIMULATION.md).

The reasoning that made simulation-only the right first step is in
[ADR-0004](adr/0004-settlements.md). This document is about the step after that.

## The core idea

**Logical** and **physical** are different things with different jobs, and the confusion between
them is the single largest source of bugs in a civilization mod.

| | Logical | Physical |
| --- | --- | --- |
| What it is | The simulation's truth: a settlement, its people, its capacity | What the player sees: blocks, entities, chests |
| Where it lives | `:simulation`, in memory and in `simulation.dat` | The Minecraft world, in chunks |
| Lifespan | Forever. Independent of anyone looking | Only while loaded, and disposable |
| Authority | Canonical | Derived. Never the source of truth |
| Advancing | On the server tick, at declared cadence | Minecraft's own rules |
| When a chunk unloads | Unchanged | May vanish, may be rebuilt later |

The direction of information is one-way at the point of authority: **the model decides, the world
is told.** The reverse is permitted only as a *typed observation* that enters the model through a
domain operation, never as a writeback.

### The rule everything else serves

**Chunk loading changes fidelity, not existence.** A settlement is simulated, persisted and
authoritative whether or not anyone is within render distance. Loading its chunk makes the world
*show* a faithful version of it. Unloading does not pause it, does not delete it, does not change
its id, and does not alter its trajectory. See
[ARCHITECTURE.md](ARCHITECTURE.md#civilization-state-exists-independently-of-loaded-chunks).

### Current V1: one player-interest person projection

- `Person` lives in `:simulation` and contains a deterministic `PersonId`, name, settlement id,
  semantic location, alive/dead state, projection epoch and active flag. `AT_SETTLEMENT` resolves
  through the person's settlement; `AT_HOME(householdId)` resolves through the household's home
  building. The location is logical state and is persisted. No person coordinate, travel state or
  persisted interest field is added.
- The current person's semantic anchor is the settlement or home building's existing `WorldPosition`:
  a dimension plus horizontal x/z. It is a rule for deciding relevance and a physical-neutral anchor,
  not a claim that the person has an exact physical position.
- Every 20 simulation ticks (about one second), `ServerSimulation` takes one server-side snapshot of
  online players and visits people in creation order with a resumable cursor. No client participates
  and no world entity or chunk collection is scanned.
- In the anchor's dimension, a player at or inside 32 horizontal blocks acquires an abstract person.
  Once automatic, that projection remains while any player is at or inside 48 horizontal blocks and
  is dematerialized after all players are outside 48. The 32/48 band is hysteresis: crossing back
  and forth over 32 cannot recreate an existing projection.
- With multiple players, each poll makes one any-player decision per person, and the existing
  epoch/map lifecycle still permits at most one current valid entity. One player leaving does not
  dematerialize while another remains relevant; a teleport, dimension change or disconnect is just
  a new server-side snapshot and therefore needs no permanent per-player ownership record.
- Automatic materialization resolves the semantic anchor to the first surface position above a
  primed `MOTION_BLOCKING_NO_LEAVES` heightmap only when `getChunkNow` returns the already-loaded
  FULL chunk, that chunk is entity-ticking, and the height is in bounds. Otherwise it leaves logical
  state alone and retries on a later poll. It never calls a loading chunk API or adds a forceload
  entry.
- `/citystates person materialize <id> <x> <y> <z>` still creates the same no-AI, no-gravity,
  invulnerable villager subclass at an already-loaded operator position. An explicit materialization
  takes ownership from the automatic policy, so the debugging projection remains until explicitly
  dematerialized. Explicit dematerialization releases automatic ownership as well as the projection.
- A repeated automatic or explicit materialize returns the existing valid entity. Rematerializing
  after dematerializing may give the new entity a different UUID; the logical `PersonId` does not
  change. NeoForge persistent data on the entity carries only `PersonId` and projection epoch.
- The projection's actual Minecraft death is the one physical-to-logical event. The adapter supplies
  only its `PersonId`, current epoch and projection UUID bookkeeping to
  `WorldSimulation.recordPersonDeath`; it never copies the entity over `Person`. The core changes the
  retained person to dead/inactive and appends one `PersonDied` fact. A stale epoch, inactive
  projection, remembered different UUID or duplicate notification cannot commit a second death.
  A dead person is excluded from interest and every later materialization attempt is rejected.
- **A logical death invalidates the projection without touching the entity.**
  `WorldSimulation.recordLogicalDeath` commits the same dead record, so the generation the entity
  carries is stale the moment it returns; the entity discards itself on its next tick through the
  existing reconcile path, exactly as it does after a restart, and the `LivingDeathEvent` it may
  still deliver in that window fails the alive check and cannot append a second fact. Death is
  thereby a one-way, one-fact transition whether the world reported it or the simulation decided it
  ([ADR-0018](adr/0018-logical-death.md)).
- Dematerialization discards a loaded entity and clears the active projection. It never removes or
  kills the person. If an entity unloads, logical invalidation still makes its old epoch stale; the
  entity discards itself when next ticked after loading. Neither path calls the death operation. If
  a relevant automatic projection is merely unloaded, the next ready poll may create a new living
  generation at the same semantic anchor.
- One poll attempts at most 16 physical/logical projection changes. If more work is waiting, the
  creation-order cursor resumes on the next poll instead of draining an unbounded backlog into one
  server tick.
- Restart remains conservative: every persisted active projection is invalidated before any loaded
  entity is trusted. Adapter-only automatic ownership is not persisted; after restart, a nearby
  player may acquire a new generation at the next poll when the anchor is ready.
- There is no whole-entity-to-person writeback path. The typed death delta is the sole exception to
  one-way materialization, and it remains authoritative only after the core accepts the epoch.

## Logical objects versus physical projections

A **logical object** is the simulation's own thing: a settlement, a person, a caravan, a building's
*meaning*. It has a stable logical id, persists, and is the only thing that decides outcomes.

A **physical projection** is one rendering of a logical object into blocks and entities. It has its
own identity — a block position, an entity UUID — which belongs to the *projection*, not to the
logical object. When a projection is destroyed and rebuilt, possibly on a different entity, the
logical object is untouched. A logical object may have zero projections (chunk unloaded) or one
(live), and its outcomes must not depend on which.

The asymmetry that matters: **a physical object may reference a logical id; a logical id may never
be derived from a physical object.** Entity UUIDs are assigned by the game, are not stable across
unload/reload in a useful sense, and are not allocated by the core. Logical identity stays
`SettlementId` or `PersonId`: a core-allocated `long`, deterministic, `max(existing) + 1`.

## Typed observations and deltas, not whole-record writeback

The dangerous operation in a materialized world is:

> read the entity → it differs from my model → write the entity's state back into the model

This is wrong for a reason that is easy to miss: **the entity may be the stale side.** It may be
from an older projection epoch, from before a migration, from a chunk that was never re-synced, or
simply the version the client saw. Applying it destroys newer logical state with an older physical
copy, and the player loses work that is visible on the ground.

The intended shape is therefore:

- **Observations are typed.** A "granary completed here" is a different type from "road built from A
  to B", not a generic diff or a stringly-typed event bag. Each has a known, narrow meaning and its
  own domain operation.
- **Deltas, not whole records.** An observation carries what changed, never a complete replacement
  of a logical object. A settlement's capacity is changed by a capacity-changed delta of at most
  one, not by "the chest says 347".
- **Observations are not authority.** They are evidence that something happened in the world. What
  the model *is* after that is the model's decision.
- **Entering the model is an operation, not an assignment.** Every observation arrives as a call on
  `WorldSimulation`, which validates it, records history if it is the kind of event worth
  recording, and returns the new canonical state. This is the same shape as `/citystates found`
  already has ([ADR-0008](adr/0008-admin-commands.md)).

**Materialization code must not have economic or resource side effects.** A projection makes the
world look like the model. If a projected building would change what a settlement can sustain, that
change belongs in the model as a domain operation — otherwise the physical layer becomes a second,
unversioned, unreproducible source of simulation truth, which is precisely the thing this whole
architecture is arranged to prevent.

## Projection epochs and revisions

A **projection epoch** (or revision) is a monotonically increasing number attached to a projection
and remembered by the logical object. The intent:

- when the model changes, it increments the epoch;
- a projection carries the epoch it was built from;
- any writeback or observation that arrives against an **older** epoch is rejected, not applied.

This is the mechanism that makes "physical state must never blindly replace newer logical state"
enforceable rather than aspirational. Without it, staleness is undetectable; with it, staleness is
a cheap comparison.

**Epochs are current only for the person projection.** A person stores a monotonic generation;
an entity is valid only when its metadata carries that exact id and generation. Both V1 automatic
operations and explicit commands use this fence. Restart invalidates restored active generations,
and stale entities discard themselves when loaded. No other physical domain has an epoch yet, and
this one field is not a generalized reconciliation framework.

## Single outcome ownership

A settlement can be simulated at more than one fidelity depending on distance, and it must be
unambiguous which of them decides anything.

- At any moment a logical object has exactly one **authoritative fidelity level**.
- Only the authoritative level may resolve an outcome that affects the world.
- Lower-fidelity tiers may estimate, and may be cheaper, but an estimate must never be what a
  player experiences. When fidelity changes, the transition is an explicit event that resolves any
  outstanding outcome through the new authoritative level.
- The fidelity level is part of the logical object's persisted state, not a function of where the
  player is standing.

The reason is correctness, not tidiness: two systems both able to act on one object produces
outcomes that depend on which ran first, which is a determinism bug wearing a performance costume —
and this project has already established that determinism is not optional
([ADR-0006](adr/0006-world-history.md), [ADR-0010](adr/0010-deterministic-randomness.md)).

## Person materialization and dematerialization

**Current V1.** A person is a logical object with a stable id, settlement association and minimal
alive/dead state. The villager entity is only a costume. Automatic and explicit
materialize/dematerialize calls share the same projection-epoch lifecycle, preserve `PersonId`, and
may change the entity UUID. The simulation never copies entity state back, and a living person
remains present while no entity is loaded. Automatic interest is server glue observing player
positions; it is not a new source of logical truth. Actual projection death is different: it enters
the core as a typed, current-epoch operation, commits the terminal state and records one fact.

**North star beyond the slice.** People will eventually need richer life transitions, but the rules
that *surround* a birth — pregnancy, conception, fertility, genetics, age stages and health
simulation — remain absent, and the birth itself is one deliberate logical transaction: it creates
the identity, both parent links, the household membership and one history fact, touching no entity,
chunk or block, and nothing calls it on a cadence
([ADR-0017](adr/0017-birth-transaction.md)). The facts the model does have — a known birth time
([ADR-0016](adr/0016-temporal-identity.md)), parents and a spouse
([ADR-0015](adr/0015-kinship.md)) and the `PersonBorn` snapshot — are logical values with no physical
projection at all: ticks and ids, carried through death, never materialized, observed or written
back. Entity disappearance from an unload, ordinary removal or dematerialization must never
manufacture logical death.

## Conservative building reconciliation

"Reconciliation" means making the physical world match the logical one. The intended policy is
**conservative**: where the model and the world disagree and the model cannot prove the world is
stale, the world is left alone and the disagreement is recorded, not resolved by force.

Rationale, in order of weight:

1. **A player may have built something on purpose.** An unexplained building is a player action, not
   a bug. Silently deleting it is the worst outcome available.
2. **Destruction is much harder to undo than construction.** Removing blocks a player placed loses
   work that cannot be recovered; placing blocks that turn out wrong can be reverted by the player.
3. **The model does not know everything.** It has no height, no terrain, no player inventory. It is
   not in a position to adjudicate most disagreements.

So: a projection may *complete* a logical building, may *add* what the model says should be there,
and may *remove* only what the model can prove it created and nothing has since changed. Anything
else is a discrepancy to surface, not a decision to take unilaterally.

**The building V0 slice implements the conservative half of this and not the removal half.** A
blueprint cell may only name a placeable kind, so there is no way to express "this cell must be
empty" and the projection is additive by construction — it can never remove a block, including one
of its own. For one unconfirmed cell the rule has exactly four cases, and the model decides all four
([ADR-0011](adr/0011-building-projection.md)):

| The world holds | The projection does |
| --- | --- |
| The desired kind | Confirms the cell. Writes nothing. Never examines it again. |
| Empty space | Returns a placement for the caller to perform. Confirms nothing yet. |
| Nothing — the chunk is not loaded | Skips the cell. Claims nothing. Asks for nothing. |
| Anything else | Preserves it, records the conflict, and pauses the whole building. |

The two-phase confirm is the part that matters for resumability: a cell is confirmed when a *later*
observation finds it holding what was wanted, so a crash between the write and the confirmation
resumes instead of leaving a building that claims a block it never placed. The cost is that a
projection needs one extra cycle to finish a cell, and that is the whole trade.

## The logical and physical halves of a building are allowed to disagree

A building is finished being built by the simulation, hours before its blocks exist. That gap is
the point of the construction model, and it puts an ordering rule in front of the whole physical
half: **a projection may not do anything until the building's construction is complete.**

The rule is enforced three times over — `Buildings.pendingWork` and `Buildings.applyWork` refuse an
unfinished building, and `BuildingProjector` checks again before touching a level — because the
property is the entire claim. The world may lag the model by as long as it likes; it may never lead
it. `Building` itself refuses to be constructed with a complete projection and an unfinished
construction, so a save file that claims otherwise is unreadable rather than believed.

A projection request is a standing intent rather than a start signal, so an operator can ask for a
building the moment it is declared and the projection begins by itself when the construction
finishes. After that point everything is the same bounded, resumable, no-force-loading work
described above: a finished building whose chunk is loaded is projected within seconds, and one
whose chunk is unloaded waits, costing a status check per second, until somebody is near.
[ADR-0012](adr/0012-logical-construction.md).

The two states are reported separately — the startup log and `/citystates status` both give a
construction breakdown and a projection breakdown — because a world where one building is finished
being built and a different one is finished being materialized is the ordinary state of a city, and
an operator needs to be able to tell those two apart.

## Crash-safe, idempotent, resumable projection work

Physical world mutation is the first thing in this project that can stall a server tick, and the
first thing that can be interrupted half-way by a crash. The narrow person V1 slice implements the
first three properties directly: at most 16 projection changes are attempted per once-per-second
poll, a creation-order cursor resumes the backlog, and repeated work goes through the existing
person/epoch idempotence checks. Automatic ownership is adapter-only, so an interrupted poll can be
retried without manufacturing persisted state. Server authority is structural: only
`ServerSimulation` invokes the policy.

The building V0 slice reaches the same three properties by a different route, because a building
does not need a backlog cursor at all: **its own state is the cursor.** One confirmed bit per
blueprint cell is persisted, confirmed cells are skipped without being examined, and the next cycle
resumes at the first cell that is not confirmed. So there is no separate scheduling structure to
build, resume or reconcile — the resume rule is the same data the projection writes.

- **Bounded.** At most `MAX_CELLS_PER_CYCLE` (8) cells of one building per cycle, on the same
  twenty-tick cadence as the interest poll. The bound is a constant in the core, not a tuning knob
  in the adapter, so the per-cycle cost of a projection is checkable without launching a game. A
  building whose construction is unfinished is skipped before any of this, so a city that is still
  being built costs one status check per building per second.
- **One poll, one commit.** A cycle over many buildings decides each of them separately and applies
  them together (`Buildings.applyWorkBatch`), so the model replaces its collections once per poll
  rather than once per building, and the cost of a second follows the buildings that have work
  instead of the buildings that exist. Without this, projecting one building was charged for the
  whole world: 11.5 seconds for a poll over ten thousand projecting buildings, against 11.5 ms now
  ([ADR-0013](adr/0013-batched-projection-apply.md), [PERFORMANCE.md](PERFORMANCE.md)). The batch
  changes nothing about the rule — `decide` is one method shared by the batch and the single call,
  and a batch of one is tested to be identical to a single apply — and a batch that decides nothing
  rebuilds nothing at all.
- **Idempotent.** Observations for already-confirmed cells are ignored, so repeating a cycle cannot
  duplicate an effect. A completed building is not polled at all, and a paused one costs one status
  check.
- **Resumable.** Progress is persisted, and a restart picks up at the first unconfirmed cell. A real
  dedicated server was verified restoring a finished, a half-built and a paused building from one
  save file and reporting all three states on startup, and a mid-construction restart was verified
  preserving exact progress — `1 of 3` and `2 of 3` units on two different buildings, read back
  through the live command surface before a single construction pass had run.
- **No force-loading.** A cell in an unloaded chunk is skipped and reported as such, so an unbuilt
  building in a far chunk costs one status check and never drags the chunk in. Verified on a real
  dedicated server with no players online: a finished building's projection was requested and left
  at zero confirmed cells for as long as the server ran, and the blocks appeared only after an
  operator force-loaded the chunk with a vanilla command.

What is deliberately absent is a second scheduler. Buildings are polled by the same tick handler as
persons, on the same cadence, with their own bound — not by a general projection framework that
could later grow its own queue.

## Semantic locations

A settlement's `WorldPosition` today is a dimension plus an (x, z) anchor: a point, with no height
and no extent ([ADR-0004](adr/0004-settlements.md), [ADR-0005](adr/0005-dimension-aware-locations.md)).
A person's closed semantic location is either `AT_SETTLEMENT`, using that existing association, or
`AT_HOME(householdId)`, following the household's home building to its anchor. This is intentionally
smaller than a movement or general-purpose location model: it records no coordinates on the person
and does not infer home from membership. See [ADR-0019](adr/0019-semantic-person-location.md).

The core resolves that logical chain to a physical-neutral `WorldPosition` without inspecting the
world. The adapter applies the separate physical-readiness rule: a complete, non-conflicted home can
be used at its logical anchor even before its blocks are projected, but surface Y is resolved only
from an already-loaded, entity-ticking chunk. Unloaded or obstructed placement defers the projection
without changing canonical person location.

## Occupations have no projection at all

A person holds at most one occupation — a role kind plus an optional logical `BuildingId` — and that
is the entire physical story for this slice: none. There is no villager variant for a laborer, no
work animation, no workplace signage, no path, and nothing for a chunk to be loaded or unloaded
about. The workplace is a building id, so a person can hold an occupation at a building that has no
blocks, is still constructing, or sits in a chunk nobody has ever loaded, and the record is identical
in all three cases. A settlement's labor is derived from its living people, so the world cannot show
it either — `/citystates labor <settlement-id>` is the one place it can be read
([ADR-0020](adr/0020-occupation.md)).

That is a deliberate boundary rather than a missing piece. An occupation is logical state about what
somebody *is*; the moment a role is given something to *do* — a destination, a shift, an output — the
first honest question becomes where that person is, which is a location question. That question now
has an answer, and it is the next section.

## A work location is a home location one reference shorter

`AT_WORK` resolves the way a home does and through the same adapter: person → occupation →
workplace building → logical anchor, and the projection is placed there by the ordinary
person-interest policy, with no work-specific code anywhere in the adapter. The differences from
`AT_HOME` are the ones the smaller reference forces, and all three are deliberate:

- **The building is a workplace, not a home, and a home building may be the same building.** What
  a person stands at is the building their occupation names; that the same building may also be
  somebody's home is a V0 limitation of there being one building type, not a rule
  ([adr/0014-households.md](adr/0014-households.md), [adr/0020-occupation.md](adr/0020-occupation.md)).
- **The same construction and projection gate applies.** A workplace that is still constructing, or
  partially projected or conflicted, is not a place to stand: `materializationAnchor` answers empty
  and the person is simply not physically represented yet. A complete but never-projected workplace
  is allowed through, exactly as a home is, because the anchor is logical and the adapter resolves a
  surface from it.
- **Nothing about the routine is physical.** The routine moves a location, ends the stale projection
  in the same commit, and then has nothing further to do. It does not build a road, spawn an entity,
  request a chunk, or wait for one.

An unloaded workplace behaves like an unloaded home, which is the whole point: the logical anchor
resolves, the physical one defers, the chunk stays unloaded, and the location is unchanged in all
three states. A worker's return home is the same event with the anchor on the other building — there
is no travel, no path and no intermediate state, because `AT_WORK` and `AT_HOME` are two values of one
field rather than two places somebody walks between
([adr/0021-work-routine.md](adr/0021-work-routine.md)).

Two properties from earlier decisions still constrain future expansion:

- **Height cannot be defaulted.** A pre-height save file does not contain terrain height at an
  anchor, so durable height has to be genuinely optional, not assumed. This is recorded in
  [ADR-0004](adr/0004-settlements.md).
- **Resolution is the glue's job.** The core defines semantic identity and logical anchors; the glue
  maps those anchors to a `BlockPos`. The core never holds a `BlockPos` ([ADR-0002](adr/0002-module-boundaries.md)).

## Abstract caravans and armies

Movement is the first case where strategic and physical concerns genuinely differ, and conflating
them is expensive, wrong, and destabilising.

- **Strategic movement is abstract and logical.** A caravan decides to travel from Aquileia to
  Ravenna. That is a destination, an expected arrival, possibly intermediate stops — a logical fact
  that the model owns, advances at model cadence, and persists.
- **Physical movement is local and physical.** Pathfinding answers "how does this entity get from
  block A to block B around these obstacles". It is a much smaller question, and its answer may be
  long, may fail, or may differ between runs after a reload — none of which may affect the
  strategic outcome.
- **The split is the point.** A reloaded chunk must never change where a caravan was going or when
  it arrives. If physical pathing could, pathing would have become a simulation input, and the
  determinism guarantee would be gone.
- **Loss is logical, not physical.** A caravan that is destroyed is destroyed as a logical fact,
  after which its projection is removed. An entity dying off-screen is an *observation* that may
  cause that fact, not the fact itself.
- Armies are the same shape with more of them and a stronger claim on the server's attention, which
  is why bounded per-tick work is a hard requirement rather than a nicety.

## Progressive world projection

The world should reveal itself as a player explores and as simulation progress demands, rather than
being built in one burst:

- **Nothing is materialized for an unloaded, unvisited region.** There is no reason to build
  anything the player cannot see, and doing so is the unbounded-work failure.
- **Materialization is triggered, not scheduled.** A logical object is projected when something
  makes it worth projecting — a player approaching, a logical change needing a physical one, a
  chunk loading. Not "every object, eventually".
- **Dematerialization is cheap and safe** for objects with no player nearby and no outstanding
  physical consequence.
- **The backlog is a first-class thing.** If projection falls behind, it is visible and bounded. The
  simulation does not slow down to wait for it, and physical work does not stall the simulation.

## How this should be built

**Through small vertical slices, not a universal materialization framework.** This is the single most
important process note on this page, and it is the project's established position rather than a new
one ([ADR-0004](adr/0004-settlements.md), [ADR-0006](adr/0006-world-history.md)).

A vertical slice means: one logical thing, one projection, proven end to end, with its invariants
tested.The first slice established the explicit person lifecycle; V1 added a bounded server-side
player-interest trigger around that same projection; the semantic-location slice lets the existing
policy follow a person's persisted home when present. No second projection type or generalized
reconciliation framework is added.
 There is still no generalized reconciliation framework or
second projection type.

The failure mode to avoid is a `MaterializationService` with entity factories, reconcilers,
schedulers, revision tracking and a plugin interface, written before any of it has ever been
pointed at a real chunk. The project has declined this shape three times already, for reasons that
still hold: no event bus, no ECS, no generic repository. Adding a fourth would be inconsistent for
the sake of appearing thorough.

If a second slice needs something the first slice did not, add it when the second slice needs it.
That is the whole method.

## Summary of the constraints

Everything above reduces to a short list. The person V1 slice meets the identity, authority, epoch,
idempotence and bounded-work constraints; semantic location stays physical-neutral, and the remaining
items are still north-star obligations for future types:

1. The model decides; the world is told, except for an explicitly typed physical event that must
   re-enter through a domain operation.
2. Chunk loading changes fidelity, never existence.
3. Logical ids are independent of any entity UUID, and outlive any projection.
4. Observations are typed deltas through domain operations — never whole-record writeback.
5. A stale projection cannot overwrite or kill newer logical state; epochs make that checkable.
6. Exactly one fidelity level owns any outcome at a time.
7. Physical work per tick is bounded, resumable, idempotent and server-authoritative.
8. Reconciliation is conservative: a player's unexplained work is never silently destroyed.
9. Materialization never has economic or resource side effects.
10. Strategic movement is logical; pathfinding is a local physical detail that cannot affect it.
11. Build it in vertical slices, and add machinery when a slice needs it.
