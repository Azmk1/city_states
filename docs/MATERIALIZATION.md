# Materialization (V0 slice and north star)

> **One narrow slice is implemented:** a logical `Person` can exist with no entity, be explicitly
> materialized as a villager, be dematerialized, and be materialized again with the same `PersonId`.
> There is no automatic proximity system, building projection, caravan, person progression or
> generalized materialization framework.
>
> The current V0 slice is described below. Every broader section remains **north star**. If you are
> looking for the logical model, read [SIMULATION.md](SIMULATION.md).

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

### Current V0: one person projection

- `Person` lives in `:simulation` and contains a deterministic `PersonId`, name, settlement id,
  projection epoch and active flag. It is saved in `SimulationData` schema 7.
- `/citystates person materialize <id> <x> <y> <z>` creates a no-AI, no-gravity, invulnerable
  villager subclass in an already-loaded chunk. Its NeoForge persistent data carries only
  `PersonId` and projection epoch.
- A repeated materialize returns the existing valid entity. Rematerializing after dematerializing
  may give the new entity a different UUID; the logical `PersonId` does not change.
- Dematerialization discards a loaded entity and clears the active projection. It never removes the
  person. If an entity is unloaded, the logical invalidation still makes its old epoch stale; the
  entity discards itself when next ticked after loading.
- Restart invalidates every persisted active projection before accepting any loaded entity. V0 does
  not guess that an entity survived; the next explicit materialize creates a new generation.
- There is no entity-to-person writeback path. Entity state can never become authoritative.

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

**Epochs are current only for the V0 person projection.** A person stores a monotonic generation;
an entity is valid only when its metadata carries that exact id and generation. Restart invalidates
restored active generations, and stale entities discard themselves when loaded. No other physical
domain has an epoch yet, and this one field is not a generalized reconciliation framework.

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

**Current V0.** A person is a logical object with a stable id and settlement association. The
villager entity is only a costume. Materialize, dematerialize and rematerialize preserve `PersonId`
while the entity UUID may change. The simulation never reads entity state back, and a person remains
present while no entity is loaded.

**North star beyond the proof.** People will eventually need age, life transitions and death as
logical state. Those are deliberately absent from V0; entity disappearance must never manufacture
logical death, and a real death fact will need its own history type.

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

## Crash-safe, idempotent, resumable projection work

Physical world mutation is the first thing in this project that can stall a server tick, and the
first thing that can be interrupted half-way by a crash.

- **Bounded.** A hard cap on physical work per server tick. Always. A projection backlog is
  serviced over many ticks, not drained in one.
- **Resumable.** Interrupted work continues from where it stopped, not from the beginning. This
  requires the work to be *identifiable* — which is the other reason projection epochs exist.
- **Idempotent.** Redoing a step is safe. A crash mid-projection must not duplicate blocks, spawn
  two entities for one person, or apply a delta twice.
- **Server-authoritative.** The server decides. A client never materializes and never reports
  materialization as fact.

## Semantic locations

A settlement's `WorldPosition` today is a dimension plus an (x, z) anchor: a point, with no height
and no extent ([ADR-0004](adr/0004-settlements.md), [ADR-0005](adr/0005-dimension-aware-locations.md)).

When things get built, a point is not a place. The intended direction is a **semantic location**: a
logical region with identity, extent and maybe a kind — a site, a territory, a route node — that a
projection can resolve to a physical position at the moment it needs one, and that the model can
reason about without any block coordinate in hand.

Two properties are already fixed by existing decisions and constrain the design:

- **Height cannot be defaulted.** A pre-height save file does not contain terrain height at an
  anchor, so when height is eventually modelled it has to be genuinely optional, not assumed. This
  is recorded in [ADR-0004](adr/0004-settlements.md) precisely so it is not discovered later.
- **Resolution is the glue's job.** The core defines the semantic location; the glue maps it to a
  `BlockPos`. The core never holds a `BlockPos`, because it cannot hold a `BlockPos`
  ([ADR-0002](adr/0002-module-boundaries.md)).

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
tested. The first slice is now the explicit person lifecycle. There is no proximity trigger,
observation path or second projection type yet; the second slice is deliberately not built until the
first has taught us what we got wrong.

The failure mode to avoid is a `MaterializationService` with entity factories, reconcilers,
schedulers, revision tracking and a plugin interface, written before any of it has ever been
pointed at a real chunk. The project has declined this shape three times already, for reasons that
still hold: no event bus, no ECS, no generic repository. Adding a fourth would be inconsistent for
the sake of appearing thorough.

If a second slice needs something the first slice did not, add it when the second slice needs it.
That is the whole method.

## Summary of the constraints

Everything above reduces to a short list. The V0 person slice meets the identity, authority, epoch
and idempotence constraints; the remaining items are still north-star obligations for future types:

1. The model decides; the world is told. One direction of authority.
2. Chunk loading changes fidelity, never existence.
3. Logical ids are independent of any entity UUID, and outlive any projection.
4. Observations are typed deltas through domain operations — never whole-record writeback.
5. A stale projection cannot overwrite newer logical state; epochs make that checkable.
6. Exactly one fidelity level owns any outcome at a time.
7. Physical work per tick is bounded, resumable, idempotent and server-authoritative.
8. Reconciliation is conservative: a player's unexplained work is never silently destroyed.
9. Materialization never has economic or resource side effects.
10. Strategic movement is logical; pathfinding is a local physical detail that cannot affect it.
11. Build it in vertical slices, and add machinery when a slice needs it.
