# ADR-0048: A fresh world is a world with no record, and it begins at a positive epoch

Status: accepted (A6.3 — implemented, tested, and the only path that can start a world). It creates no
people, calls no founding commit, and decides no population: the founding policy is A6.4's
([ROADMAP-II.md §6](../ROADMAP-II.md#6-the-campaigns)) and this record leaves it entirely alone.

**Overtaken in two respects by [ADR-0049](0049-founding-population-policy.md), and in no other.** The
beginning this record defines now also commits the founding population, in the same call; and the
operation a startup path uses is `FreshWorld.begin`, with `FreshWorld.bootstrap` remaining the epoch
and the settlement on their own. What did not move is the whole of this record's subject: the epoch and
its derivation, the file-existence discriminator, the first-tick cadence, the unnamed settlement from
the ordinary allocator, `Settlement.name` at schema 23, and `SimulationData.fresh()` at tick 0.

## Context

[ADR-0046](0046-founding-population-research.md) decided what a founder is and named three
prerequisites it deliberately did not work around, because it found that **the clock cannot represent
a founder at all**: a fresh world began at `SimulationTime.ZERO`, a forty-year-old founder needs a
birth at tick `-350,400,000`, and `SimulationTime` refuses a negative tick. [ADR-0047](0047-batched-founding-commit.md)
then built the second prerequisite — one transaction that commits a whole founding population — and
called it from nothing.

This record is the third: the epoch, the settlement a founding population can live in, and the
discriminator that says whether a world is genuinely new. It also revisits one narrow A6.1 decision on
evidence, and reopens one frozen Roadmap I surface for the same reason A4.4.1 reopened `Person`.

## 1. What the runtime can actually observe, and why three of the four cases are one case

The question the slice starts from is how a running server can tell these apart:

| | case | what the load path sees today |
| --- | --- | --- |
| 1 | no simulation file exists | `computeIfAbsent` constructs a state; `data()` returns `SimulationData.fresh()` |
| 2 | a file exists at schema 22 | decoded, then migrated to the current version |
| 3 | a file exists at the current schema and is empty | decoded, unchanged |
| 4 | a newly created in-memory `SimulationData.fresh()` | indistinguishable from 1 **by value** |

**Cases 1 and 4 are the same case**, and that is a finding rather than a nuisance: `fresh()` is the
value the load path produces for a world with no file *and* the value it falls back to when a file
cannot be read. A discriminator that inspected the document could not tell a new world from an
unreadable one — and those must behave differently, because a corrupt save must never be bootstrapped
over.

**Cases 2 and 3 are also the same case**, from the other direction. Neither is new, and — this is the
part that decides the mechanism — **after step 2 has happened once, case 2 has become case 3**. A
schema-22 world that is migrated, saved and restarted is a current-schema empty world on the second
restart, and it must still not be mistaken for a brand-new simulation.

## 2. A6.1's stamp-only discriminator is falsified, and superseded

A6.1 proposed, and this slice was expected to implement, **a stamp-only schema bump**: "a file written
at the current version was written by code that knows about founding", with **no new persisted
field**.

It does not survive the case the brief singles out. The proposed rule reads the version and concludes
that the writer understood founding — but a migrated world is stamped with the current version **by
the very step that does not understand founding yet**. On the second restart of the mandatory
scenario the file is at the current version and contains nobody, and the stamp says exactly the same
thing an actual bootstrap would have said. The version is a statement about *which build wrote the
payload*, and what the question needs is a statement about *whether this world has begun*. Those are
different facts and no amount of stamping makes them the same one.

**What survives is the conclusion A6.1 drew from that proposal, and it is the better half.** No new
persisted field exists. A6.1's reason for refusing one — "a persisted `founded` flag is the shape that
goes stale, and it is not needed" — turns out to be right, and it is right because there is already a
durable record of a world having begun:

> **A world's simulation document is the record that its simulation began.**

It is not a new field, it is not a stamp, and it cannot go stale: the file is written by the first
flush after the world starts and read on every boot afterwards. `FreshWorld.isGenuinelyNew` asks the
question directly — does this world have a simulation document on disk — and the answer is a fact
about the *world*, not about the payload.

| | mechanism | verdict |
| --- | --- | --- |
| A | transient load-origin provenance | **chosen, in its durable form.** The origin is not held in a variable across one boot: it is the document's existence, which persists. It also answers the read-failure case, which a variable does not: a state that failed to load is not a document that never existed |
| B | a fresh-state structural discriminator | rejected. A world with a settlement and nobody in it is **by content** identical to a fresh one — ADR-0046 falsified exactly this — and a state that cannot arise accidentally cannot be manufactured here either, because everything a bootstrap writes (`epoch`, one settlement at the origin) is a state a legacy world can legitimately hold |
| C | a persisted bootstrap-generation/version marker | rejected, and it is what A6.1 refused. It is more state for the same discrimination, it can go stale, and it needs a schema field whose only job is to duplicate a fact the file system already holds |
| D | reject the slice until the read path can be restructured | rejected. Nothing needs restructuring: the storage is asked for a state, and the world's directory is asked whether that state has ever been written |

## 3. The law, and the four ways it could have been wrong

> **A legacy empty world must never become a fresh world merely by being migrated and restarted.**

`FreshWorld.isGenuinelyNew(documentOnDisk, loaded)` answers yes only when **all** of these hold:

- no simulation document exists on disk (the world has never been recorded);
- the loaded document is at the current schema;
- its clock is at zero;
- settlements, people, buildings, households and history are all empty.

The first is the law; the rest are a **fail-closed guard**. A read that failed, or any state holding
content, answers no rather than bootstrapping over something the model does not understand. The guard
is deliberately *not* the activation rule: an empty `Persons` is true of a brand-new world, of a world
whose every person has died, and of a legacy world holding a settlement and nobody — which is exactly
why the question is asked about the record instead of the contents.

| falsification attempt | answer |
| --- | --- |
| Can a migrated empty schema-22 world become fresh on its second restart? | No. It has a document on both boots, and `isGenuinelyNew` is asked the same question on both. Asserted in `FreshWorldTest` |
| Can extinction trigger a second Genesis? | No. Every person dying leaves the document and every other settlement and fact in place; the empty-content case is not the activation condition |
| Can a loaded world have its tick rewritten to the epoch? | No. `bootstrap` runs only on the fresh path, refuses a world that holds a settlement or a person, and refuses a clock that has already moved. No migration touches a tick |
| Can bootstrap run twice? | Not observably. The first flush writes the document, after which the answer is no forever. A crash before that flush leaves nothing persisted, so the retry produces the identical world — the same epoch, the same id-1 settlement at the same place — rather than a second beginning |
| Can a failed save leave a state that bootstraps twice? | No. A failed flush leaves the *previous* generation on disk; the state that was never written never existed as a world |
| Does the schema version masquerade as durable origin? | Not any more. That was the falsified proposal, and this record supersedes it (§2) |
| Can an unreadable file be bootstrapped over? | No. The read failure path sets `persistent = false`, and bootstrap requires `persistent`; the session is read-only and the file is preserved |
| Does bootstrap need a player, a chunk or an entity? | No. It reads the level's spawn **position** from level data, which loads nothing, and touches no entity |

**What is deliberately left as a stated limit.** A world with *no* simulation document is treated as
new, and that includes a world directory that arrived from somewhere without one. There is nothing in
such a directory that could distinguish it from a world that has never been simulated, and inventing a
distinction from the contents is the fabrication this whole section refuses. The consequence is
documented rather than hidden: a world whose simulation document was deleted has its simulation reset.

## 4. The epoch, derived rather than chosen

A genuinely new world begins at **701,280,000 logical ticks**.

It is not written as that literal anywhere. `FreshWorld` derives it:

```
MAX_FOUNDING_AGE_YEARS      = 80          (ADR-0046's oldest authorised founding age)
REQUIRED_EPOCH_DAYS         = 80 × 365 = 29,200        (HumanTime.DAYS_PER_YEAR)
DEMOGRAPHIC_WINDOW_DAYS     = 30          (FertilityV1Policy.EVALUATION_WINDOW_DAYS)
EPOCH_WINDOWS               = ceil(29,200 / 30) = 974
EPOCH_TICKS                 = 974 × 30 × 24,000 = 701,280,000
```

Three properties, each asserted as a relationship in `FreshWorldTest` rather than as a number:

1. **Non-negative and non-zero.** The whole point is that a life can fit below it.
2. **An exact multiple of the 30-day demographic window.** Both rules dispatch on
   `currentTick % intervalTicks() == 0`, so an epoch that was not a multiple would leave a fresh
   world's first mortality window permanently part-way through a month. The epoch is derived from
   fertility's window constant and asserted against mortality's, and a test asserts the two windows
   are the same number: if they ever diverge, this derivation must be revisited rather than satisfying
   one rule and straddling the other.
3. **Large enough for every authorised founder age, and no larger.** One window less would leave an
   eighty-year-old needing a birth before the world; the epoch is the *smallest* whole window that
   does not.

The size is not expanded, and no new age representation is introduced: `SimulationTime` still refuses
a negative tick, no age is stored, `birthAt` is still the whole of a life's beginning, `HumanTime` is
unchanged, and every authorised age is proven representable by constructing its birth time.

**`SimulationData.fresh()` still returns tick zero, deliberately.** ADR-0046 expected it to begin
returning the epoch; this record does not do that, and the reason is the fallback path. `fresh()` is
what a *session that could not read its save* also gets, and a fallback that jumped the clock forward
by eighty years would make a read-only session report a world age nobody recorded. So `fresh()` keeps
meaning "nothing has been recorded for this world yet" and the epoch is established by the bootstrap
that starts one — a different statement, made at a different moment.

## 5. The first tick a fresh world runs is not a demographic boundary

`WorldSimulation.tick()` **advances the clock and then dispatches on the new value**, and the epoch is
itself a multiple of the window. So the first tick a fresh world processes is `epoch + 1`, the epoch
itself is never dispatched, and the first boundary a fresh world reaches is exactly one 30-day window
later.

That is the answer A6.4 needs: **founders receive a full window before their first fertility or
mortality opportunity, and the tick that creates them is not an opportunity itself.** It is a
consequence of arithmetic — a boundary-aligned epoch plus a dispatch rule that reads the clock after
advancing it — and not a special case: neither demographic subsystem is touched, no flag says "first
tick", and no subsystem has an "already fired" memory. `FreshWorldTest` pins it with a recorder
subsystem that declares the same cadence the two rules do, so what is asserted is what a real
registration would observe.

## 6. The initial settlement: the ordinary allocator, and nothing invented

A world begins with exactly one settlement, and it exists because a person cannot be created without
one (`createPerson` refuses an unknown settlement) — so a "fresh world with people and no operator"
is impossible until a bootstrap provides a host.

| decision | why |
| --- | --- |
| **the ordinary allocator** | `Settlements.create` with `max(existing) + 1` over an empty world. It is 1 because that is what the law produces, not because 1 is written anywhere. There is one settlement identity mechanism and the bootstrap uses it |
| **no name** | see §7 |
| **no history fact** | A world's initial settlement is initial state, not an event. `WorldSimulation.foundSettlement` — the *observed* founding transaction — still records `SettlementFounded` and is unchanged; the bootstrap path deliberately does not call it, for the same reason a founding population writes no `PersonBorn`: `ADR-0006`'s law is that history records what was recorded, and nothing recorded this |
| **a location the caller states** | the anchor is the world's own spawn position, read from the level's data. Inventing coordinates would be a fabricated geography, exactly as inventing a name would be a fabricated label. Reading it loads no chunk, consults no player and touches no entity |
| **no people, ever** | `bootstrap` creates a settlement and stops. It does not call `commitFounding`, and nothing in this slice knows a founder exists |

## 7. Settlement naming becomes optional — the same reopening A4.4.1 made for people

A bootstrap has no truthful name for the place a world begins in.

`Settlement.name` was a mandatory `String` until now, and the tempting way to satisfy it is a
placeholder — `"Settlement 1"`, `"Founding Settlement"`, `"Village"`. That is a fabrication of exactly
the kind `ADR-0041` refused for people: a label invented so an API can be satisfied, which then lives
in the record as though somebody had chosen it. `ADR-0041`'s own reasoning already covered
settlements — ADR-0004 point 4 says names are **not identity**, that two settlements may share one,
and that they are player-facing labels people will want to change — and `SettlementId` was always the
whole of settlement identity.

So this slice takes the same step for `Settlement` that A4.4.2 took for `Person`:

- `Settlement.name` is `Optional<String>`; **absence means the model has no name for that place**;
- a **present but blank, over-long or control-bearing** name is still refused, and is never downgraded
  to unknown — unknown is something a caller *states*, structurally;
- every compatibility constructor that took a `String` still takes one and wraps it, because every
  settlement those constructors describe came from a schema in which the field was mandatory;
- **`Settlements.PopulationCorrection` carries the name as the model holds it**, absence included, and
  a surface renders its own fallback from the id rather than the core inventing a label;
- the codec writes the field only when it is present (`optionalFieldOf`), so a file with no `name` says
  the model does not know, rather than saying the name is `""`;
- **schema 23**, with a stamp-only migration step that changes nothing: every legacy name stays known
  and exactly as written.

This is a **reopening of a frozen Roadmap I surface** by the rule that permits one — a later subsystem
proving the representation insufficient — and it mirrors the previous reopening rather than inventing
a new shape. It is recorded here rather than assumed because the alternative was silently writing
cultural truth into the model.

## 8. Why there is no initializer framework

One class, three members: the epoch constants, the discriminator, and one operation. There is no
initializer registry, no ordered stage list, no bootstrap phase hook, no `Genesis` event and no
plugin point. A world begins in exactly one way, on exactly one path, and that way is a clock and a
settlement. A second caller does not exist — A6.4 creates people inside the settlement this slice
provides, and does not need a second bootstrap — and generalized machinery with one caller is the
thing this repository's ADRs refuse most consistently.

## 9. What this supersedes, and what it does not

- **Superseded, narrowly:** ADR-0046 §3's proposal that a stamp-only schema bump is a sufficient
  bootstrap discriminator. The falsification is in §2 and the replacement is §3. ADR-0046's
  *conclusion* — no new persisted field — survives and is what this record implements. The note on
  that record points here rather than its reasoning being rewritten.
- **Not superseded:** everything else in ADR-0046 — what a founder is, the no-`PersonBorn` rule, the
  stratified age model and its ordinal determinism, and the finding that the clock could not represent
  a founder. A6.1's research is intact and remains the governing record for the founding model.
- **Not changed:** ADR-0047's mechanism. `commitFounding` is untouched and still refuses a world with
  people; *overtaken by [ADR-0049](0049-founding-population-policy.md)* on the one point of who calls
  it, since a new world's beginning now does.
- **Not re-opened:** `SettlementId`, settlement identity, ADR-0004's numbering law, the demographic
  hazards, the two windows, the snapshot-debt decision, and the 957 ms preparation stall A6.2 recorded
  as open. None of it is in scope and none of it moved.

## 10. What A6.3 does not do, and the seam it leaves

- **No founders.** No population, no size, no ages, no households, no spouse pairs, no biological-sex
  distribution, and no founding-policy constant. `commitFounding` is not called.
- **No `Person` is created anywhere on this path**, so the `population == 0` and `Persons.empty()`
  states a fresh world passes through are the same states an extinct world passes through — which is
  why the discriminator could not be a content test.
- **No new subsystem, no new cadence, no change to a hazard.**
- **No Campaign B work**: no pairing, no household formation.

**The seam A6.4 works behind** is exactly this: the world is at the epoch, one settlement exists and is
addressable by its canonical id, and the first tick the world runs is not a demographic boundary. A6.4
creates its founding population inside that settlement through `commitFounding`; whether it does so on
the same startup path as the bootstrap, and whether the two must become one atomic startup
transaction, is A6.4's decision — but the shapes it needs are now all in place, and if it does join
them, the joining is a second call from the same place rather than a redesign. **[ADR-0049](0049-founding-population-policy.md)
made that decision and joined them**: the population is committed on the same startup path, and the two
halves became one call (`FreshWorld.begin`) precisely because the discriminator is file existence.

## Consequences

- **A genuinely new world is bounded by one question:** does this world have a simulation document.
  Everything else about it is either derived (the epoch) or stated by the caller (the anchor).
- **The design world stops being the only kind of world.** Every world ever created by the code now
  begins at tick 701,280,000, which is a real reopening of the statement "a fresh world begins at tick
  0" in several documents; they are updated in this change.
- **Settlement and person naming are now the same shape**, so a future slice that needs to name things
  has one precedent rather than two.
- **A read-only session is still a read-only session.** It reports a world at tick zero with nothing
  in it, and writes nothing, which is the conservative reading of a file the model could not
  understand.
- **One stated limit:** a world whose simulation document was deleted is a world that will be
  bootstrapped again.
