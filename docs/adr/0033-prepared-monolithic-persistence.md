# 0033 — Prepared monolithic persistence: the encode leaves the server thread

Status: accepted (implemented 2026-09-27)

## Why this exists

[ADR-0032](0032-save-stall.md) measured two problems with different deadlines and recommended a
successor for the first of them: keep `simulation.dat` exactly as it is, and stop encoding it on the
server thread by preparing the next file in the background and committing it with one atomic rename.
This record is that implementation — what the ownership split actually is, what the generation model
guarantees, what a flush does at each of the three call sites, what a failure leaves behind, and what
is deliberately still deferred.

It changes **no schema, no bytes, no file format, no cadence and no gameplay**. The file is the same
file; the bytes are asserted to be the same bytes; the moments at which it becomes durable are the
game's, not this project's. What changes is *which thread* pays for the expensive half.

## First, a correction to ADR-0032's accounting

ADR-0032's candidate table reported the server-thread share of the prepared-file design as
**0.6 µs / 0.5 µs / 1.0 µs** at 10,000 / 100,000 / 1,000,000 identities, in a row labelled "capture +
hand a prepared tag". The row's label was wrong, and the error was in the direction that flatters the
design.

What was actually timed under that label was two things and not three:

- `PreparedSaveWorker.request` — a synchronised field assignment and a wake-up — measured with a
  **trivial encoder and a one-record fixture**, deliberately, so that the mutex and the handover were
  timed rather than the encode beside them;
- the handoff of an **already-encoded** tag into the game's wrapper compound.

The generation capture itself was not in the row at all. It had already happened: the harness built its
`SimulationData` before the request, and the capture it should have counted is the one measured in the
same ADR's earlier table — 12–29 µs at 10,000, 146–275 µs at 100,000, **4.2–5.0 ms at 1,000,000**
identities. So the honest server-thread share of that design was never one microsecond; it was the
capture, and at a million identities the row understated it by about **four thousand times**.

The conclusion survives the correction, and it is worth saying why rather than leaving it implied. At a
million identities the choice is not between 1 µs and 4.13 s; it is between **4.5 ms** and **4.13 s**,
and 4.5 ms is 9% of one 50 ms tick against 82 ticks of stall. The capture is also still about one
thousandth of the encode it replaces, and it is the one part of the save that cannot leave the
authoritative thread, because it is the act of reading the world that only that thread may do. What the
correction changes is the *ceiling* this design can reach: with the capture included, the server's share
of a non-flushing save is bounded below by the capture, and at a million identities that bound is 3.9 ms
— which is the argument for the deferred change in
[PERFORMANCE.md](../PERFORMANCE.md#what-the-production-path-costs-capture-included) (history's
defensive copy), not an argument against this design.

The same measurement is now taken on the **production** path by
`MeasurePreparedPersistenceCostTest`, so the numbers below are the real service's, not a prototype's.

## Ownership: four things, and exactly one owner each

| Thing | Owner | What the owner may not do |
| --- | --- | --- |
| **Snapshot request** | The server thread. The world decides when its state is worth persisting and calls `SimulationPersistenceService.request`. | Nothing else ever captures a generation, and no domain code knows the service exists. |
| **Preparation** | One dedicated worker thread (`citystates-persistence`). It validates, encodes, compresses, writes and forces a candidate file. | It may not touch the world, the clock, a domain index or a Minecraft type; it reads a frozen `SimulationSnapshot` and a path. |
| **Durable commit** | The server thread, inside a flush the game is already performing. `commitForFlush` promotes a prepared candidate or prepares one itself. | It never reports success for work that is merely queued, and never commits a world older than the one asked for. |
| **Dirty acknowledgement** | Nobody, because nothing is dirty. The `SavedData` record is deliberately kept clean, so vanilla never encodes or writes this file. | The game's own writer must never touch `simulation.dat` again — the old path is switched off, not left running in parallel. |

The last row is the one to be careful about, and it is the one [ADR-0031](0031-persistence-scale.md)
and ADR-0032 both warned about. Vanilla clears a `SavedData`'s dirty flag *before* its asynchronous
write completes, so a design that read "not dirty" as "durable" would be wrong. This design does not
read the flag as durability at all: the flag is cleared **by us**, on purpose, at startup and again
inside every flush, and the service's own `committed` generation is the only thing that means durable.
A record that is dirty at a flush is therefore a bug worth seeing, and it is logged as an error and
cleared rather than left for the game to act on. The consequence is stated plainly: the game's flush
**timing** still drives durability, through the `LevelEvent.Save` hook, but the bytes are ours.

## The generation model

Every request takes the next number from one monotonic counter, and four are tracked: `requested`,
`preparing`, `prepared` (a candidate exists on disk for it) and `committed` (it is the content of the
authoritative file). They are **not persisted**, and that is a decision rather than an omission: a
candidate left behind by a crash is reclaimed at startup and is never authority, so nothing about a
generation needs to survive a restart, and the counters begin again at one every session.

The invariant they exist to hold:

> **A generation may never become authoritative over a newer one that is already committed.**

Three things enforce it, and all three are tested:

- **Stamped candidate paths.** A candidate for generation *n* is `simulation.dat.<n>.prepared`, and a
  flush that has to prepare for itself writes `simulation.dat.<n>.fallback`. A path is written by
  exactly one writer and promoted at most once, so a promotion can never race a worker overwriting the
  same path with a later generation.
- **Publication is conditional.** A completed preparation is published as "prepared" only if its
  generation is newer than what the file already holds; otherwise its candidate is deleted, because a
  file nobody may promote is not a file worth keeping.
- **Supersession deletes.** When a newer prepared candidate replaces an older one, the older candidate
  is removed — unless a flush is renaming it at that instant, which the service tracks explicitly.
  Without that cleanup a session whose worker keeps running ahead of its flushes would leave a full
  copy of the world on disk per superseded generation.

## Queue discipline

Exactly one preparation runs at a time, and at most one request waits behind it. A third request
*discards* the waiting one: if N is preparing and N+1, N+2 arrive, the worker holds N and N+2 and N+1
is gone. N+1 was never promised durability, no caller was told it was durable, and the newest state is
the only one anybody wants. There is no queue of every generation the server ever asked to save, so a
slow preparation cannot retain the history of its own lateness.

The retained memory is therefore bounded by two snapshots — two sets of references, plus at most one
extra copy of the history list, the only family a capture copies — and does not grow with how far
behind the worker is.

## What a flush does, at each call site

A flush is the same code at all three sites. `/save-all`, autosave and shutdown all reach it by the
same route, which is why none of them had to be remembered individually:

1. The game calls `ServerLevel.save` while flushing levels, which posts **`LevelEvent.Save`**.
2. `ServerSimulation.onLevelSave` calls `flushPersistence`, which first guarantees the record is clean
   and then calls `commitForFlush`.
3. `commitForFlush` makes the newest requested generation durable: `ALREADY_DURABLE` if the file
   already holds it, `PROMOTED` if a candidate for it is prepared, `SYNCHRONOUS` if it had to prepare
   the document on the calling thread, `NOTHING_REQUIRED` if nothing was ever requested, `FAILED` if a
   preparation failed.

**It never waits for the worker.** Waiting would turn an unlucky flush into a stall the length of a
preparation, which is exactly the cost this design removes; preparing on the calling thread costs what
a save used to cost and is bounded and predictable. So fan-outs differ in nothing but how many levels
there are — the second and later firings find the required generation already committed and do nothing.

- **Autosave** therefore reports success only after the file holds the newest requested generation, and
  the request that autosave commits is the one the world asked for at its 1,200-tick interval. The
  cadence is unchanged: the interval still only *asks*, and the game still decides when to write.
- **`/save-all`** cannot report success for queued work, because it returns from `saveAllChunks` only
  after the levels have flushed and therefore after this hook has run.
- **Shutdown** drains explicitly: requests stop being accepted, the worker finishes what it holds, the
  thread is joined, the newest required generation is committed, and every candidate is reclaimed. No
  sleeps, no polling, no daemon-thread reliance — the worker is not a daemon precisely so that the
  process cannot exit while a preparation is in flight.

## Failure and crash behaviour

| Failure or crash point | What is on disk | What happens next |
| --- | --- | --- |
| a background preparation throws | the previous file, untouched | the failure is counted, reported through the logger, and the next flush still prepares synchronously — one failure does not disable the fallback, and nothing about it reaches simulation state |
| the candidate write fails half-way | the previous file, untouched, plus a partial candidate | the partial candidate is never promoted (its generation is not published as prepared) and is reclaimed at shutdown or at the next startup |
| a flush's own preparation fails | the previous file, untouched | `FAILED` is returned, the failure is logged with the stale-file warning, and shutdown still writes nothing rather than committing an older world |
| crash while the worker encodes or writes | the previous file, plus a partial candidate | the candidate is deleted at the next startup and never read |
| crash during the rename | the old file or the new one, never a mixture | an atomic move where the filesystem supports one; where it does not, NeoForge's own `REPLACE_EXISTING` fallback applies and the window is the one that already existed — inherited, not introduced |
| crash after a successful commit | the new file | the next start reads exactly that generation |

A candidate left behind by a crash is not merely ignored: `reclaimAbandonedCandidates` deletes every
`simulation.dat.*.prepared` and `.fallback` in the directory when a session starts. **Only
`simulation.dat` is authoritative in V0.** The temporary files the write itself creates
(`*.neoforge-tmp`) need no new cleanup: NeoForge already deletes them at load, and their names begin
with the file name, so the game's own recovery covers ours.

## Compatibility

- **The bytes are unchanged** *(tested)*. `CodecSavePreparer` builds the wrapper the game's own writer
  builds — the document under `data`, plus `NbtUtils.addCurrentDataVersion` — and writes it with the
  same `IOUtilities.writeNbtCompressed`. A test asserts byte-for-byte equality with a file built that
  way, and that the game's own reader shape decodes it back to the world that prepared it.
- **The schema is untouched.** `SimulationData.CURRENT_VERSION` stays 20; migrations are unaffected
  because the document is the same document and the migration chain runs on load exactly as before.
- **A restart reads one generation, whole** *(tested)*. A committed file reloads as the captured world,
  with all five families equal to the capture, including a birth's person, household membership and
  fact, and a day boundary's several changed collections.
- **The core gained one type and no Minecraft type.** `SimulationSnapshot` lives in `:simulation`, is
  a record of the clock, the seed and five lists, and turns into a document on demand. It has no
  codec, no version and no Minecraft reference, and `checkNoMinecraftReferences` still passes.

## What this does not fix

**Write amplification is untouched.** The worker still encodes, compresses and writes the whole world
for a change that may be one record; the file is still one 22.78 MB document at a million identities.
This record removes the *stall*, which is the problem that arrives first (about 11,600 identities),
and deliberately does not touch the *throughput* problem that arrives later
([ADR-0031](0031-persistence-scale.md)). Saving less often is still not on the table: it trades a
measured cost for an unstated crash-loss policy.

## Measured: what the production path costs

Recorded 2026-09-27 by `MeasurePreparedPersistenceCostTest` on the project's realistic fixture, at the
same three scales, with the production service and the production preparer. Capture is separate from
handoff on purpose — that distinction is the correction at the top of this record.

| identities | capture | capture + validate | request (capture + handoff) | handoff alone | prepare (validate + encode + gzip + force + write) | promote (rename) | fallback (prepare here + rename) |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 10.9 µs | 18.4 ms | 15.8 µs | 4.9 µs | 123.5 ms | 922 µs | 132.3 ms |
| 100,000 | 175.4 µs | 38.4 ms | 157.7 µs | −17.7 µs | 1,170.2 ms | 1,034.5 µs | 981.7 ms |
| 1,000,000 | **3,927 µs** | 350.9 ms | **4,467.5 µs** | 540.3 µs | **14,676.4 ms** | **1,025.8 µs** | 10,932.9 ms + 3,715.9 µs |

Three things to read off it. The **server thread's share of a non-flushing request is 15.8 µs at ten
thousand and 4.5 ms at a million** — all of it capture, with the handoff itself in the noise at the
small scales (the negative entry at 100,000 is two independent microsecond-scale measurements
subtracted, and is evidence about the fixture, not about the code). The **flush's share is about 1 ms
at every scale**, because it is one rename and does not grow with the world. And the **fallback costs
one full preparation**, which is the price of never committing a stale world by accident; it happens
only when a flush arrives with nothing fresh prepared.

## What would falsify or update this

- **A core accessor that makes capture constant.** History's `List.copyOf` is the entire non-constant
  part of a capture, and at a million identities it is essentially all of it. Removing that copy would
  make the server's share of a request independent of the world, which is the next real improvement
  available. It is a change to a core accessor and its tests, not to any semantics, and nothing about
  this design depends on it being done in this checkpoint.
- **A change in NeoForge's `SavedData`/`IOUtilities` behaviour** — a document that could declare its
  own write path, or an atomic write that stopped needing a rename — which would remove part of the
  ownership cost recorded here.
- **A world whose flush is always *late* rather than early** — the fallback's frequency is the thing to
  watch in production, and `state()` exposes it (`promotions`, `fallbacks`, `failures`) on the status
  line precisely so that a world where every flush pays the fallback is visible rather than inferred.
- **Sharding.** If a sharded format arrives, it should reuse this boundary — capture, prepare, commit —
  and replace the *document* that is prepared and the *file* that is promoted, rather than bypass the
  generation model, the queue discipline or the flush semantics recorded here.
