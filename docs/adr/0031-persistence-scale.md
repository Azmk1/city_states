# 0031 — Durability at scale, and what one save actually rewrites

Status: proposed (research note; nothing here is implemented)

## Why this exists

[ADR-0030](0030-identity-scale-and-demographic-authority.md) concluded that universal persistent
identity is affordable and that **persistence binds first** — a whole-world snapshot every 1,200
ticks, encoded in full and compressed in full, with the encode parked on the server thread. That
conclusion was arithmetic on two measured per-identity costs (encode, decode) and one assumption: that
a save rewrites the entire document whatever changed. This note replaces the assumption with
measurements, establishes what the current durability contract actually guarantees, and asks which
architecture is the smallest one that can carry millions of identities without changing any simulation
semantics.

It implements nothing. No schema change, no format change, no cadence change, no optimisation.

## The durability contract as it stands

Verified from the sources this build runs against — Minecraft 26.2 and NeoForge 26.2.0.88 — not from
documentation. The full statement, with the crash windows enumerated, is in
[PERSISTENCE.md](../PERSISTENCE.md#the-durability-contract). The parts that decide the architecture:

| | |
| --- | --- |
| Canonical in-memory state | `Settlements`, `Persons`, `Buildings`, `Households`, `WorldHistory`, the clock and the seed. All of it immutable records behind copy-on-write collections. |
| Snapshot | `ServerSimulation.save` builds one `SimulationData` from the live lists and marks the `SavedData` dirty. It copies nothing: `List.copyOf` on an already-immutable list returns the same instance. |
| Dirtiness | `SavedDataStorage.collectDirtyTagsToSave` encodes **every dirty document in full, on the calling thread** — the server thread — and clears the flag before the write starts. |
| File write | On NeoForge's I/O pool: a temporary file in the same directory, `channel.force(true)`, then `Files.move(..., ATOMIC_MOVE)` with a `REPLACE_EXISTING` fallback. |
| When | Vanilla autosave after ~300 s (6,000 ticks, or `ticksPerSecond × 300`), `/save-all [flush]`, and shutdown. The glue's 1,200-tick call only sets the dirty flag and does no I/O. |
| Load | Decode, migrate, restore; any failure starts an **empty simulation in memory** and forbids writing for the session, leaving the file exactly as it is. |
| Atomicity | One document, one file, one rename. There is no partial world inside the file, because everything is one compound. |
| Determinism | The encoded file is a pure function of the state: creation-ordered lists, no hash iteration in any written field, and encoding the same document twice is asserted byte-identical. |
| Not persisted | Derived views (food stress, demographic coverage), the routine's phase, `Persons`' indexes, projection ownership markers. |

Three of those are worth naming as what they are, because a design that assumes more will be wrong:

- **Tested guarantee:** load-save-reload preserves semantics; a corrupt or unknown document never
  overwrites itself; a migration manufactures no data; the codec is a pure function of state.
- **Implementation property:** the atomic rename. It is NeoForge's `atomicWrite`, and on a filesystem
  where `ATOMIC_MOVE` is unsupported it degrades to a replace — a crash in that window can leave a
  truncated file. Nothing in this project tests that path, and nothing can portably.
- **Assumption nobody wrote down until now:** that the *whole* document has to be re-encoded and
  rewritten per save. That is the premise this note measures.

## What was measured

Full tables and method are in
[PERFORMANCE.md](../PERFORMANCE.md#the-durability-pipeline-and-what-one-save-rewrites). All figures
are on this project's own realistic fixture — one in five identities dead, three quarters of the living
householded four to a household with a home, two thirds with a known birth and a birth fact, a third
with an occupation — at 10,000, 100,000 and 1,000,000 identities. The codec figures come from the real
codec and the real durable write; the counts come from the core driving the six production subsystems.

### One save, stage by stage

| identities | records | document | encode | raw bytes | compressed | durable write | read + decode | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 18,393 | 12.9–25.0 ms | 20.1–43.1 ms | 3.99 MB | 232 KB | 73–102 ms | 77–138 ms | 18–35 ms |
| 100,000 | 183,933 | 52–76 ms | 316–322 ms | 39.9 MB | 2.28 MB | 720–799 ms | 645–725 ms | 48–53 ms |
| 1,000,000 | 1,839,333 | 525 ms | 3,784 ms | **398.9 MB** | **22.78 MB** | **6,773 ms** | **9,584 ms** | 400 ms |

**398.9 raw bytes and 22.8 compressed bytes per represented identity**, linear across the range. A
save at a million identities is **11.08 s** of work, of which **4.31 s is on the server thread**
(document construction + validation + encode) and the remaining 6.77 s is compression, fsync and
rename on the I/O pool. One save also allocates **6.05 GiB of transient garbage** — fifteen times the
raw payload — because the document is materialised as an NBT tree and then compressed.

The server-thread half is the binding number, not the total: at 4.31 µs per identity **a single 50 ms
tick of stall is reached at about 11,600 identities**, and today's development world has 143.

### What one save rewrites, and what actually changed

The core harness drives the real subsystems and counts how many records are logically different
afterwards, by family.

| workload | 10,000 | 100,000 | 1,000,000 | share of records |
| --- | ---: | ---: | ---: | ---: |
| quiet interval (1,200 ticks, no boundary that touches a person) | 0 | 0 | **0** | 0% |
| routine boundary — the population goes to work | 84 | 834 | 8,334 | 0.45% |
| routine boundary — the population goes home | 583 | 5,833 | 58,333 | 3.16% |
| day boundary — population, production, consumption, food security | 2,125 | 21,250 | **212,500** | **11.51%** |
| birth | 3 | 3 | 3 | 0.0002% |
| death | 2 | 2 | 2 | |
| occupation change, location change, resource credit | 1 each | 1 each | 1 each | |

Two facts follow, and they are the whole case for a different format.

**A quiet interval changes nothing at all.** A whole-world rewrite for it is pure waste, and the
current format pays it — including, as the table shows, on every autosave of a world where the only
thing that moved was the clock. (The clock itself is a field in the document, so even that "nothing"
is a one-field difference.)

**A sparse event costs the entire file.** One changed person record occupies 188 raw / 4.97 compressed
bytes; a save rewrites 22.78 MB. **Arithmetic:** amplification ≈ **4.6 million times** the changed
bytes — a figure that is only expressible because both halves are measured. The same arithmetic at the
other end:

| at 1,000,000 identities | records changed | bytes the change occupies | bytes rewritten | amplification |
| --- | ---: | ---: | ---: | ---: |
| one occupation change | 1 | 5 B | 22.78 MB | ~4.6 × 10⁶ |
| a work-start boundary | 8,334 | 41 KB | 22.78 MB | ~550 × |
| a day boundary | 212,500 | 2.70 MB | 22.78 MB | ~8.4 × |
| a quiet interval | 0 | 0 B | 22.78 MB | undefined |

The amplification is bounded by the world size, which is exactly backwards: the bigger the world, the
more a single change costs. That is the property to fix, and it is not a compression problem — gzip is
already turning 398.9 bytes per identity into 22.8.

### What a dirty subset costs under bounded shards

The prototype shards the person family — real encoded records, real durable writes, a real manifest —
and measures what a save of a changed subset rewrites. The whole person payload is 112.9 KB compressed
for 10,000 records.

| records per shard | shards | files | payload bytes | one dirty record | 100 dirty | 1,000 dirty |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 100 | 101 | 163.6 KB | **2.2 KB, 52×** | 164 KB, 0.7× | 164 KB, 0.7× |
| 1,000 | 10 | 11 | 118.8 KB | 12.0 KB, 9.4× | 119 KB, 0.9× | 119 KB, 0.9× |
| 10,000 | 1 | 2 | 112.9 KB | 113 KB, 1.0× | 113 KB, 1.0× | 113 KB, 1.0× |

Three measured trade-offs fall out, and they choose the shard size:

- **Small shards cost bytes.** 100-record shards compress to 163.6 KB where the same records as one
  payload are 112.9 KB — **+45%**, because every shard pays its own gzip header and loses the shared
  dictionary. At 1,000 records per shard the loss is +5%.
- **Small shards cost wall time per touched shard, not per byte.** A durable write is ~4.5 ms of
  fsync-and-rename whatever its size; 100 touched shards is ~450 ms against ~50 ms for the same bytes
  as one file. At a day boundary, touching most shards is *worse* than the single file in both bytes
  and time.
- **A manifest is cheap.** 157 bytes for 10 shards, 548 for 100 — and it is the commit point.

So the useful region is a shard count high enough to bound what one dirty subset touches and low
enough that most saves touch one or two — and the measured answer is **thousands to tens of thousands
of records per shard**, not hundreds.

## Candidate architectures

### A — the current monolithic snapshot

One `simulation.dat`, one compound, one atomic rename.

- **For.** Simplest possible commit: one file, one generation, no index, no reconciliation, no garbage.
  Cross-record atomicity is free because there is exactly one object. Load is one decode. Migrations
  operate on one document. Every property in [PERSISTENCE.md](../PERSISTENCE.md) is true because there
  is nothing to keep consistent.
- **Against.** It rewrites and re-encodes the whole world for one changed record — measured, 4.6 × 10⁶
  times the changed bytes at a million identities — and the encode is on the server thread, measured at
  4.31 µs per identity. Both costs are linear in world size, so the format does not merely degrade: it
  gets *worse per change* the larger the world gets.

### B — deterministically sharded snapshots

Canonical state split into bounded shards by a deterministic key, each shard its own file, a small
manifest naming them.

- **For.** A save writes only the shards a change lands in. Measured: 52× less than the payload for one
  changed record at 100 records per shard, 9.4× at 1,000. Ownership is a pure function of the record's
  identity, so it needs no index and cannot disagree with itself. Shards load lazily, which the daily
  passes could exploit later (a day boundary touches households — a household shard family is exactly
  the set a day needs).
- **Against.** Every hard question in this document is a B question: cross-shard atomicity, the commit
  protocol, garbage from superseded shards, migration of a sharded world, and a manifest that becomes a
  single point of truth — and a single point of failure — that did not exist before.
- **Shard key.** The model already creates families in id order with contiguous ids and no reuse, and
  every cross-family reference is by id, so **contiguous id ranges per family** (persons, households,
  buildings, settlements, history) is the obvious key: deterministic, stable under restore, cheap to
  compute, and it keeps creation order — which the document's ordering rules depend on — inside a shard.
  Keying by settlement is *not* recommended: settlement ownership is mutable for a person (that is what
  migration between settlements will be), so a person would have to move between shard files, which
  turns every move into a two-shard rewrite and makes the key a second copy of the ownership relation.
  Hash buckets are rejected for the same reason determinism is enforced everywhere else in this project.

### C — base snapshot plus a bounded write-ahead log

A stable snapshot plus a log of mutations since it, replayed on load.

- **For.** A save can be an append of the change, which is the smallest possible write.
- **Against.** It makes the durable state a *function* — base plus log — so every reader has to
  reconcile, compaction has to be bounded and tested, duplicate application has to be impossible,
  replay cost grows with the interval, and old log records become a second thing migrations must
  understand. Rejected here for the reason the project rejected event sourcing: it is generalised
  machinery bought for a durability problem that has a cheaper answer. **And specifically: once the
  manifest swap exists (below), a log has no job.** The crash-consistency a WAL would buy is already
  provided by "write the new shards, then atomically replace the manifest".

### D — hybrid

Sharded snapshots + a manifest + a bounded WAL for crash consistency.

**D collapses into B once the manifest is the commit point.** The only reason to add a log is
per-operation durability, and the model does not have it: there is no requirement that a birth survives
a crash one tick later, only that the world on disk is *some* consistent committed state. What the
hybrid is usually trying to buy — "never a mixture of two states" — the manifest swap buys on its own.
So the recommendation below is **B with a commit protocol**, and it should not be described as D.

### The one cheap variant worth recording: A + an encode cache

Keeping one file but caching each record's encoded NBT would avoid re-encoding unchanged records,
which is 34% of a save and all of the server-thread stall. Measured basis: encode is 3,784 ms of the
11,081 ms save at a million identities, and the NBT tree is what makes a save allocate 6 GiB. It is a
real candidate for the *stall* specifically, and it is strictly smaller than sharding. It does not
touch the other 66% and it does not reduce a single byte written — so it is a mitigation for the
server-thread problem, not an answer to the amplification problem, and it should be considered only if
sharding turns out to be unjustifiable for another reason.

## Crash consistency and transaction boundaries

This is the question that decides whether sharding is safe, and it is also where the design is
smallest.

**The mechanism.** Shards are immutable once written and named by generation: `shard-<family>-<index>-<g>`
(or by content hash). A save writes new files for the shards it changed, fsyncs each, and then, last,
atomically replaces a single `manifest` naming the generation it belongs to and every shard file it
uses — including the unchanged ones, which are simply re-named in the new manifest and not rewritten.
The manifest is the only mutable thing in the format.

**Why that is enough.** A crash anywhere before the manifest rename leaves the previous manifest intact,
naming the previous generation's files — all of which are still present, because nothing was overwritten
in place. A crash after it leaves the new generation. There is no third state, and there is no replay.
That is the same guarantee the current single file gets from its one atomic rename, moved one level up:
one swap for the whole world, however many files the world is spread over.

**Half of one operation.** A logical operation can touch several records across several families — a
birth writes a person, a household's membership, and a history fact; a day boundary writes settlement
ledgers and hundreds of households' food security. Under this design they cannot be split across
commits, because *every* shard a save's operations touched is written before the single manifest swap,
and the swap commits them all at once. Multi-file does not mean multi-commit. What is *not* preserved
is sequencing: two saves in flight are two generations, and the second must not be committed before the
first, which is already true of the current format for the same reason (a `SavedData` write is a
sequence, and `flush` joins it).

**Garbage.** Superseded shard files are unreferenced by the new manifest and can be deleted at leisure —
the same unforced guarantee as today's leftover `*.neoforge-tmp` files. A crash between commit and
cleanup leaves disk space used, never a world broken.

**Recovery cost.** Loading a generation reads the manifest and every shard it names: measured 157 bytes
of manifest plus 118.8 KB across 11 files for 10,000 records, read back in 14 ms, against 11 ms for the
same payload in one file. Reading is not the problem; the format's whole risk is write-side complexity.

**What would be needed that does not exist.** Checksums per shard, a rule for a shard file that is
present but unreadable (refuse the generation, keep the manifest's previous one, do not repair), and a
manifest format that is itself versioned. Each is small and each is a new failure mode; none of it is
free.

## Schema migrations

The current migrations are a chain over one document, and the rule that keeps them honest — a step
stamps the version and invents nothing — is a rule about the *payload*, so it survives sharding
unchanged. The open questions are sharding-specific:

- **Global version, not per-shard.** A schema version belongs in the manifest, because the model's
  cross-references make a mixed-version world meaningless (a person referencing a household record
  decoded under another schema is not a world anyone can reason about). Per-shard versions would buy
  lazy migration and cost the ability to say what a world *is*.
- **Whole-world upgrade, atomically.** A migration loads every shard, migrates in memory and writes a
  fresh generation, then swaps the manifest. **This is the one place sharding is worse than today:** a
  21 MB world at a million identities becomes a full read-modify-write of a whole generation, where the
  monolithic format's migration is a load and one rewrite it was doing anyway. It happens once per
  schema change, not per save, and it is the price of the version being world-level.
- **What it must not do.** Lazy or partial migration would let a crash leave a generation that is half
  old schema and half new — the mixture this design exists to prevent. And an interrupted upgrade has
  exactly one safe outcome: the previous manifest, still naming the previous generation, which is why
  the new generation's files are written before the manifest that names them.
- **Windows and ordering.** Steps stay strictly sequential, one version at a time, deterministic and
  independent of shard order. Loading a shard family in a different order must not change the migrated
  result — the same rule the document's ordering already obeys.

## History

History is the family with the most different access pattern and the largest share of the payload: at a
million identities it is 537,500 facts — **29% of all records** — and every birth fact carries its own
person snapshot (measured: 250.89 raw / 5.51 compressed bytes each, plus the person record it
duplicates). It is append-only by construction: `record` refuses a fact dated before the newest one and
never rewrites one.

**Persistence ownership should eventually differ.** Facts are appended and old shards never change, so a
history family can be genuinely immutable: the append touches only the newest shard, and every earlier
shard file is byte-identical for the life of the world. That is not a redesign of history and not a
proposal to store it differently — the same records, in the same order, with the same validation — but
it does mean history should be a shard family of its own rather than one more list in a document that
is rewritten wholesale alongside people whose every field is expected to move.

Nothing about history semantics changes here, and the fact that a birth fact duplicates a person
snapshot stays exactly as it is: it is what makes a fact a fact rather than a reference, and its cost
is now measured rather than assumed.

## When the current cadence becomes unacceptable

The glue marks the state dirty every 1,200 ticks (60 s) and does no I/O; vanilla flushes dirty data at
autosave (~300 s), on `/save-all` and at shutdown. So the crash-loss window is bounded by the autosave
interval, and the cost of *not* losing more is the whole-world save. **Extrapolated** linearly from the
measured 11.08 µs per identity for a whole save and 4.31 µs per identity of server-thread stall — the
growth shape is linear across three measured scales, which is what justifies extending it and nothing
more:

| identity count | server-thread stall | whole save | share of a 300 s interval |
| ---: | ---: | ---: | ---: |
| 11,600 | 50 ms (one tick) | 129 ms | 0.04% |
| 270,000 | 1.16 s | 3.0 s | 1% |
| 1,000,000 | **4.31 s** | **11.08 s** | 3.7% |
| 1,350,000 | 5.8 s | 15 s | 5% |
| 2,700,000 | 11.6 s | 30 s | 10% |
| 5,400,000 | 23.3 s | 60 s (the glue's own interval) | 20% |
| 27,000,000 | 116 s | 300 s (the autosave interval) | 100% |

The table says something slightly different from ADR-0030's "millions": the *total* save is the
millions problem, but the **server-thread stall is already a problem at ten thousand identities**, and
it is the one that is felt. Saving less often is not a fix — it trades a measured cost for an unstated
crash-loss policy, and the whole point of the current cadence is that losing a few minutes of
simulation is acceptable, not that losing more would be.

## What not to optimise yet

Recorded, and deliberately left alone, because the measurement above says persistence binds first:
`Person` object layout, wrapper `PersonId`/`BuildingId`/`HouseholdId` records, `String` names,
`Optional` fields, the history snapshot representation, the collection implementations, and
copy-on-write identity creation. Each is a measured candidate in
[ADR-0030](0030-identity-scale-and-demographic-authority.md) and none of them changes what a save
rewrites by one byte.

## Recommendation

**Keep the current format, and adopt sharded immutable snapshots committed by a single atomic manifest
swap when — and only when — a measured threshold below is crossed.** Not now: the world has 143
identities and a save costs 0.6 ms of server thread.

The recommended shape, in the smallest form that satisfies everything measured here:

1. **Shard per family by contiguous identity range**, thousands to tens of thousands of records per
   shard — measured: small shards cost +45% payload in gzip overhead and ~4.5 ms of fsync each, and
   large ones stop bounding anything.
2. **Immutable shard files named by generation, plus one manifest** naming every shard, the schema
   version, the generation and each shard's record count and checksum.
3. **The manifest swap is the commit.** Write new shards, fsync, replace the manifest atomically. No
   WAL, no replay, no per-operation durability. Unchanged shards are re-named, not rewritten.
4. **Migrations stay whole-world and atomic**, at the cost of one full generation rewrite per schema
   change.
5. **History is its own family** from the start, because it is append-only and 29% of the payload.
6. **Trigger, not a date:** the server-thread stall exceeding one 50 ms tick, or the whole save
   exceeding 1% of the autosave interval. At today's measured cost that is ~11,600 and ~270,000
   identities respectively. Whichever arrives first decides when the work is worth doing, and both are
   far below where memory or the daily passes bind.

The boundary this keeps is the one the modules already draw: the **core** owns which record belongs to
which shard (a deterministic function of identity) and the document's ordering rules; the **glue** owns
files, the manifest, fsync and the swap. Persistence stays durability and never becomes business logic,
and the simulation stays authoritative while running. **No generic persistence framework, no plugin
registry of shard writers** — there is exactly one canonical document today, and the second one has not
been proposed.

**What is explicitly not decided here:** the shard key's final form, the manifest's encoding, the
checksum algorithm, whether the manifest is one file or a small ring, whether a save generations
shards lazily over several ticks, and whether an encode cache is worth having for the server-thread
stall independently of sharding. This note is evidence with a recommendation attached; it is not the
implementation.

## What would falsify or update this

- **A dirty-record version counter in the model.** If each collection could answer "what changed since
  generation *g*" in constant time, the sharding arithmetic changes and so does the encode-cache
  option — and this note's trigger becomes cheap to evaluate continuously rather than once.
- **A measured encode cache.** If cached per-record NBT removes the server-thread stall without
  sharding, the recommendation's *order* changes: the stall is the number that fires first.
- **A real world crossing a trigger.** The thresholds are extrapolated from one linear fixture on one
  machine; a world whose save is dominated by something this fixture does not model would move them.
- **A filesystem where fsync is cheap or expensive.** The per-shard cost is ~4.5 ms here and is what
  sets the shard-size floor. On storage with a different durability profile the useful shard size moves,
  and the measurements in
  [PERFORMANCE.md](../PERFORMANCE.md#the-durability-pipeline-and-what-one-save-rewrites) are the thing
  to re-take.
- **A kernel or JDK that makes `FileChannel.force` free.** Then sharded saves get much cheaper and the
  case for larger shards weakens.
