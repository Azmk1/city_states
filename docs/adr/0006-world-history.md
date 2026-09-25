# ADR-0006: World history is a record of facts, not a log to rebuild from

- **Status:** accepted; decision 8 superseded in part on 2026-09-25
- **Date:** 2026-09-24

## Context

The point of this mod is a world with a history: settlements that were founded, kingdoms that rose,
wars that happened, and a record a player can look at years later and find something that was not
about them. That record has to exist before any of those events do, because the first thing a
simulation writes down sets the shape of everything it writes down afterwards.

The obvious implementations are the expensive ones:

- **A generic event bus.** `record(Event)`, subscribers, dispatch, payload maps. It looks like the
  flexible choice and is the reason simulation codebases become untestable: nothing about what
  happened is knowable by reading a type, ordering becomes an emergent property of handler
  registration, and the object that carries a fact degenerates into a string-keyed bag.
- **Event sourcing.** State is derived by replaying the log, so the log is the source of truth and a
  schema change means either rewriting history or maintaining readers for every version of it
  forever. For a mod that must load a year-old world after five releases, that is a permanent tax.
- **A replay journal.** Determinism by re-simulation: rebuild the world by replaying every input.
  Attractive later, exactly wrong now — it makes the tick loop load-bearing for correctness before
  anything has been proven.

Against that: history genuinely has to be append-only, chronological, cheap to add to, and preserved
across saves, and it has to be recorded by the simulation rather than remembered by callers.

## Decision

**History is an append-only, chronologically ordered sequence of typed facts that is itself saved
state.** Nothing derives anything from it.

```java
public sealed interface HistoricalFact permits SettlementFounded { SimulationTime at(); }

public record SettlementFounded(SimulationTime at, Settlement settlement) implements HistoricalFact
```

Supporting decisions:

1. **A fact settles what was true; it does not reference it.** `SettlementFounded` embeds the
   immutable `Settlement` value, not a `SettlementId`. History must say what was true at the time, so
   it cannot be reinterpreted by a later rename, move or (eventually) destruction. It also means the
   founding time appears twice — on the settlement and on the fact — and the record's constructor
   rejects a disagreement *and* the codec turns that into a decode failure, so a file where they
   disagree is unreadable rather than ambiguous.
2. **Facts are typed, the set is sealed.** A new kind of fact is a new record `permits`-ed by the
   interface: a compile-time change, with an exhaustive switch available to whoever reads it. It is
   never a name-and-payload pair, and never a string key that appears in a file without a type
   saying what it is.
3. **Chronology is enforced by the data structure, not by convention.** `WorldHistory.record` throws
   if a fact is dated before the newest one, and `restore` replays through `record` so a stored
   history that is out of order is treated as unreadable instead of quietly reordered. Facts at the
   same tick are allowed, and their order is the order they were recorded in: two settlements can be
   founded in one tick and the record still says which came first.
4. **Append is O(1); reading copies.** This is the opposite trade to `Settlements`, deliberately.
   History grows for the life of a world, so appending must not rebuild a snapshot; `all()` returns
   an immutable copy, which costs O(n) and cannot change under a caller mid-iteration or mid-tick.
5. **The operation, not the primitive, lives on the simulation.**
   `WorldSimulation.foundSettlement(name, location)` creates the settlement and records the fact
   together. `Settlements.create` remains the raw storage primitive and records nothing.
6. **History is persisted inside the existing versioned projection, as state.** `SimulationData`
   carries `history`; it is saved like any other field, not streamed as a log, and nothing is
   replayed on load.
7. **Migration never invents facts.** A v1 or v2 world has no history and keeps no history, even
   though every settlement's founding time is known and a fact could be reconstructed from it.
   History means "this was recorded".
8. **No type discriminator in the on-disk format, because there is exactly one kind of fact.** The
   codec refuses to write a fact type it does not know, so adding a second kind is a schema change
   that has to teach the format about itself. The alternative — a `type` string field written now —
   would be a format guessing at a taxonomy before there is a second instance of it.

   **Superseded in part (2026-09-25).** `PersonDied` is the second fact type, so schema 8 now writes
   an explicit closed-union `type` (`settlement_founded` or `person_died`). A missing type still
   decodes as the sole schema 3–7 founding shape, and an unknown type is rejected. The original
   reasoning remains valid for the one-type schema; this update records the first real taxonomy
   rather than rewriting why the discriminator was deferred.

## Consequences

- **The architecture is proven by a test rather than by a demo.** `foundSettlement` → project →
  migrate → restore → equal facts, in the core, plus a real NBT round trip in the glue, plus a real
  server that loaded two facts from a hand-written file and wrote them back untouched.
- **Determinism is visible without a replay system.** `foundSettlement` takes the founding time from
  the clock, ids are allocated deterministically, and history order is recorded order — so two
  simulation runs that do the same things produce identical data, and a bug is reproducible. That is
  the property a replay journal would have been bought for at this stage.
- **History will grow without bound, and that is now a known cost.** An immortal world's history file
  grows forever, and `all()` copies it. When it matters, the answer is paging and an
  incrementally maintained index, not a format change — but it should be measured before it is
  designed, and it is recorded here so the growth is not a surprise.
- **Facts are only as good as what they settle.** Because a fact embeds a whole domain object,
  adding a fact type later reuses the domain object's validation instead of inventing its own, and
  every fact is automatically as self-describing as the model is.
- **A fact type is now a persisted contract.** Adding one is not just a new record: it is a schema
  version, a codec change, a migration test, and a decision about whether older worlds should have
  the fact at all (they should not).
- `WorldSimulation` is now a place where invariants live, not only a clock and a dispatch loop. The
  test that distinguishes the two paths exists so that this stays intentional: creating through the
  simulation records history, creating through the set does not.

## Alternatives considered

**Record history on `Settlements.create` itself.** Rejected: it would make the settlement set depend
on history — the wrong direction — and it would force every test that wants a world with settlements
to also get history it did not ask for.

**Let callers do both, and document the convention.** Rejected: "remember to also record the fact" is
exactly the invariant that gets forgotten once, in one code path, years later, and leaves a world
whose history has a hole in it.

**A generic event bus.** Rejected as above. There is no subscribe, no dispatch, no handler and no
payload bag here, and adding one should be an explicit decision with a use case.

**Event sourcing.** Rejected. State is authoritative and history is a record of it; deriving state by
replay would make every schema change a historical-data problem forever.

**Store history in its own file.** Deferred, same reasoning as in
[ADR-0003](0003-persistence.md): a second file means a second copy of the version and failure policy
before there is evidence that the blast radius matters. History is the first field where this may
eventually be worth revisiting — it grows faster than anything else in the payload.

**Record facts into a `List<String>`, formatted.** Rejected: unreadable to the compiler, unversionable
as a type, and it is how "we will add types later" becomes a parser.
