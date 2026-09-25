# ADR-0004: A settlement is identity, name, founding time and place — and nothing else

- **Status:** accepted
- **Date:** 2026-09-24

## Context

Settlements are the first thing the simulation knows about the world, so the first domain object
sets the pattern that every later one (polities, trades, wars, histories) will be measured against.
Two failure modes are worth avoiding while the pattern is still free:

- **Modelling ahead of the design.** Population, resources, buildings, jobs, territory and politics
  all interlock; guessing their shape now, before the systems that produce them exist, produces
  fields that are wrong in ways that are expensive to unpick once they are on disk.
- **Smuggling a framework in.** "We need somewhere to put settlements" is how a repository
  abstraction, an entity-component system or an event bus gets built two years before anything
  needs one.

At the same time, the object has to be genuinely useful: persistable, testable, and honest about
what it does not yet cover.

## Decision

`Settlement` is a record of **identity, name, founding time and a logical location**. Nothing else.

```java
public record Settlement(SettlementId id, String name, SimulationTime foundedAt, WorldPosition location)
```

Supporting decisions:

1. **Immutable and self-validating.** The compact constructor rejects nulls, blank or overlong
   names and control characters, and strips surrounding whitespace. An instance that exists is
   valid, so no caller has to re-check it and persistence cannot write invalid state.
2. **Identity is a deterministic, monotonically allocated number**, not a UUID. `Settlements`
   allocates `max(existing id) + 1`, starting at 1. There is no RNG, no wall clock and no
   dependency on iteration order, so the same settlements created in the same order are
   byte-identical across runs, and a test can assert on a simulated world.
3. **Generation lives with the set, not with the id.** `SettlementId` guarantees only that a value
   is positive; `Settlements` owns allocation. That keeps "where do ids come from" answerable in
   one place when deletion, mergers or renaming arrive.
4. **Names are not identity.** Two settlements may share a name. Preserving this now means a future
   rename or a duplicate name is a cosmetic change rather than a schema one.
5. **The set is a concrete class, not a repository.** `Settlements` does create, find and enumerate
   for one domain type. It is not generic, not an interface, and not injected anywhere.
6. **Snapshots are immutable; the set is copy-on-write.** Internally it holds two immutable
   snapshots (lookup index plus creation-ordered list), replaced together on each creation. So
   `all()` can hand out its list directly without copying or risking mutation, and a list a caller
   holds stays exactly as it was. A create is O(n); settlements are created rarely and enumerated
   often, so that is the correct side to pay on. If counts ever make it hot, measure first.
7. **A settlement does not tick.** It is state, not a system. Nothing iterates settlements per tick,
   and a world with a thousand settlements costs the same to tick as an empty one until a subsystem
   chooses otherwise. There is a test that holds this: 500 ticks change nothing about a settlement
   and never touch the set.
8. **`WorldPosition` is a core value type, not `BlockPos`.** A dimension plus X and Z block
   coordinates, bounded to the vanilla world limit, with no dependency on the game's coordinate
   classes. The dimension was added in [ADR-0005](0005-dimension-aware-locations.md), which is why
   the location is a triple rather than the pair this decision originally shipped.
9. **Duplicate identity is rejected where it can only come from outside.** Allocation cannot
   produce duplicates, so `Settlements.restore` — the only path untrusted data takes into the model
   — rejects them loudly. The loader treats that as unreadable data and refuses to write over it,
   rather than silently dropping one of two settlements that would otherwise shadow each other in
   any future index.

## Consequences

- Settlements are persisted as schema v2, and as v3 once locations gained a dimension; v1 files
  (clock only) upgrade through the chain of explicit migration steps. See
  [0003-persistence.md](0003-persistence.md), [0005-dimension-aware-locations.md](0005-dimension-aware-locations.md)
  and [../persistence.md](../persistence.md).
- **Dimension is modelled; height is not.** Everything in this decision is unchanged, but the
  location gained its dimension as predicted — alongside history, which is the first system that
  needed it. Height is still absent, and it is the harder of the two: unlike a dimension it cannot be
  defaulted, because a v1/v2 file does not contain the terrain height at an anchor, so it will have
  to be modelled as genuinely optional rather than assumed. Recorded so that the remaining omission
  stays a decision rather than an oversight.
- **Deletion does not exist**, so `max(id) + 1` is always the correct next id. The moment a
  settlement can cease to exist, id reuse becomes possible and the allocator's state (a
  high-water mark) becomes something that must be persisted — a schema change, not a code change.
  Called out here so it is not discovered by a player whose history refers to a reused id.
- Domain types are cheap to compare, which is what makes the round trip test possible: save,
  reload, and assert the settlements are *equal*, not merely similar.
- The pattern for the next domain object is now visible: immutable record, self-validating,
  deterministic identity, no ticking, no framework.

## Alternatives considered

**A UUID or random id per settlement.** Rejected: unpredictability buys nothing here (nothing is a
security boundary), and it costs determinism — the property that makes a simulation testable and
bugs reproducible.

**Names as identity.** Rejected: names are player-facing labels that people will want to change and
duplicate.

**A generic `Repository<T>`/`Registry<T>` now.** Rejected as the definition of premature: one
implementation does not demonstrate a useful abstraction, and the wrong abstraction is more
expensive to remove than to add.

**A component/ECS model for settlements.** Rejected for now. It would pay off at large numbers of
diverse entities; it would also commit the project to an architecture before it has one domain
object with behaviour.

**Copy-on-write replaced by a live unmodifiable view.** Rejected: a live view can change under a
caller mid-iteration, which is exactly the class of bug the snapshot makes impossible.
