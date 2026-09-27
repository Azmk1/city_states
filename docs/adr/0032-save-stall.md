# 0032 — The server-thread stall, and whether the file has to change to remove it

Status: accepted 2026-09-27. The recommendation is implemented by
[ADR-0033](0033-prepared-monolithic-persistence.md); one row of the table below was mislabelled and is
corrected in place under *Accounting correction: the capture was not in the row*, because the
measurement it reports is real and only its label was wrong.

## Why this exists

[ADR-0031](0031-persistence-scale.md) measured the save and found two problems with different
deadlines. The whole-save throughput problem — 11.08 s and 22.78 MB rewritten per save at a million
identities — arrives in the millions and is answered there by sharded immutable snapshots. But the
first problem to arrive is narrower: **at a million identities 4.31 s of that save is server-thread
work**, encoding the entire document before the write can even start, and at the measured 4.31 µs per
identity a single 50 ms tick of stall is reached at about **11,600 identities**. That is two orders of
magnitude below the throughput problem, and it is the one an operator feels.

ADR-0031 left one option explicitly open: *"whether an encode cache is worth having for the
server-thread stall independently of sharding"*, and listed a measured encode cache as a falsifier of
its own ordering. This note answers that question. It asks whether the encode can leave the server
thread while **the file stays exactly what it is** — one `simulation.dat`, one atomic rename, the same
bytes, the same migrations, the same crash semantics — and it measures the candidates rather than
arguing about them.

Nothing here is implemented. No schema change, no format change, no cadence change, no production
thread, no cache in a domain record, no optimisation.

## What was measured, and what it is measured against

Two harnesses, both committed, both in the existing measurement source sets.

- **The core's capture harness**
  (`simulation/src/performanceTest/.../MeasureSnapshotCaptureCostTest`). What it costs to freeze one
  complete canonical generation, whether that generation is *really* frozen, and what holding it while
  the world moves on retains. The second of those is the load-bearing one: an asynchronous design built
  on assumed immutability is built on nothing.
- **The adapter's candidate harness** (`neoforge/src/test/.../MeasurePreparedSaveCostTest`), with a
  prototype worker beside it. Every candidate is measured through the real codec, the real gzip and the
  real atomic write, at 10,000, 100,000 and 1,000,000 identities on the project's own realistic
  fixture — one in five identities dead, three quarters of the living householded four to a household
  with a home, two thirds with a known birth and a birth fact, a third with an occupation.

The candidate rows are re-measured here rather than copied from ADR-0031 so that every comparison is
between stages of the same fixture in the same run; the two sets agree, which is the point of doing it.

## Can one generation be captured cheaply and handed over safely?

This is the question everything else depends on, and the answer is yes, with one caveat that is worth
stating precisely.

**Capturing is free in the sense that matters.** A generation is the clock, the seed and the list
instances the world is holding — no record is copied, and no lock is needed, because the server thread
is the only writer and a read of an immutable field is not a race. Measured: **12–29 µs at 10,000,
146–275 µs at 100,000, 4.2–5.0 ms at 1,000,000** identities, against a full save's 43.7 ms / 393 ms /
4,126 ms at the same scales. Capturing the world costs about **one thousandth of encoding it**, and
roughly one hundredth of validating it (the `SimulationData` constructor, which is the other half of the
server-thread share and can move with the encode).

**The caveat: capture is not quite constant.** Every collection is handed over by reference except
history, whose `all()` is a defensive `List.copyOf` — so the one non-constant part of a capture is
copying the fact list, and at a million identities that copy is 4.2–5.0 ms — the whole capture. A read-only
view instead of a copy would make capture constant for a world of any size, and that is a change to a
core accessor rather than to any semantics, so it is recorded here and left alone.

**The frozen generation is blind to everything after it, and that is proved rather than asserted.** A
structural fingerprint over every reachable record is taken, then the world runs a full in-game day —
population, production, consumption, food security, the work routine — and then takes one of every
domain change the model has: a birth, a death, an occupation, a semantic location, a resource credit.
The captured generation's fingerprint is unchanged; a fresh capture's differs; the person born after
the capture is absent from it and present in the new one. The harness also asserts that the outer
lists, the nested parent and member lists, and a settlement's ledger all refuse mutation. A generation
is a value, and a value is safe to hand to another thread.

**What holding one retains** is the superseded records, not the lists: a commit replaces a record and
the captured list keeps the old one alive until the capture is released. Counted by identity across a
full day: **2,209 superseded records at 10,000 identities and 22,084 at 100,000** — 12% of all records,
and the same day-boundary figure the dirty-state measurement reports. The byte cost of that set is
**only weakly resolvable** by the harness's process-level heap delta, and the attempt is recorded rather
than smoothed: the same day run twice without a held generation differs by ±64–73 KB, and the run with
one has come out as much as 995 KB *below* the baseline at ten thousand identities, which is impossible
and therefore says the method's error dominates there. At a hundred thousand the delta does clear the
band — 781 KB, 35.4 bytes per superseded record — and is reported as corroboration rather than as a
measurement, given the impossible sign at the smaller scale. Arithmetic on the per-record sizes measured in ADR-0030 (110–210 bytes
for the families a day touches) puts it in single-digit megabytes at 100,000 identities against a 40 MB
live model. An encoder one save behind therefore costs megabytes, not a second copy of the world.

## The candidates, measured

What the server thread pays, per save, in microseconds. Everything else is background work.

| | server-thread share at 10,000 | at 100,000 | at 1,000,000 | retained while a save is outstanding |
| --- | ---: | ---: | ---: | ---: |
| **A** — today: build + validate + encode | 43.7 ms | 393 ms | **4,126 ms** | — |
| **B** — hand a prepared tag *(handoff only: the fixture was already built, see the correction below)* | 0.6 µs | 0.5 µs | **1.0 µs** | 12.3 MiB / 124 MiB / **1,271 MiB** |
| **D** — hand a prepared file, promote by rename *(handoff + rename; capture excluded)* | 0.6 µs + **836 µs** | 0.5 µs + 1,029 µs | 1.0 µs + **1,096 µs** | ~0 (the tag is dropped once written) |
| **E** — encoded-record cache | 6.9 ms (scan + assemble) | 8.6 ms | **55 ms** | 6.6 MiB / 66 MiB / **674 MiB** |

Those two rows as originally labelled — and the same figure repeated in the recommendation — omitted
one stage, which the correction below states in full.

### Accounting correction: the capture was not in the row

The rows above originally read "capture + hand a prepared tag" and "capture + hand a prepared file".
The **handoff** was measured correctly — a synchronised field assignment and a wake-up, timed on a
trivial encoder and a one-record fixture so that the mutex and the handover were timed rather than the
encode beside them — but the **capture was not in the figure**. The harness had already built its
`SimulationData` before it requested anything, so the generation it handed over was pre-built, and the
one complete capture this ADR does measure is in the table above this one: **12–29 µs at 10,000,
146–275 µs at 100,000, 4.2–5.0 ms at 1,000,000 identities**. The honest server-thread share of
the design was therefore always the capture plus a microsecond of handoff, and at a million identities
the omitted stage is about **four thousand times** the number the row reported.

What the correction does and does not change:

- **It changes the ceiling, and the recommendation stands on the ceiling rather than on the label.** At
a million identities the choice is between **4.5 ms** of capture and 4.13 s of encode — 9% of one
50 ms tick against 82 ticks of stall — and the capture is still about a thousandth of the encode. A
record that chose this architecture on a four-thousand-times error still chooses it, which is why
the error is corrected rather than used to reopen the decision.
- **It sets the floor.** The capture is the one stage that cannot leave the authoritative thread,
because reading the world is what only that thread may do, so 3.9 ms at a million identities is a real
lower bound on a non-flushing save until history's defensive `List.copyOf` stops being the whole of a
capture. That is recorded as the first item under *What would falsify or update this* below.
- **It is measured again, properly, on the production path.** ADR-0033's harness
(`MeasurePreparedPersistenceCostTest`) times capture and handoff separately, through the real service,
and reports 15.8 µs / 157.7 µs / 4.47 ms for the complete request at the three scales.

The row that decides the checkpoint is D. At a million identities the server thread's share of a save
falls from **4.13 seconds to about 1.1 milliseconds of rename plus 4.5 ms of capture** — see the
correction above — and the rename is a bounded, predictable operation that does not grow with the world
at all. The worker does
what it did before: build, validate, encode, compress, `force`, write a candidate file (measured
6,575 ms at a million identities, entirely off the tick). The file that is promoted is asserted to be
**byte-identical** to what today's path writes, and to decode to the world that prepared it.

### Why the prepared *tag* is not the recommendation, though it is cheaper still

Retaining one encoded document costs **1,286 / 1,304 / 1,333 bytes per identity** — 12.3 MiB, 124 MiB,
and **1.27 GiB** at a million identities, on a fixture whose live records cost 421–433 bytes each and
whose raw document is 399 bytes each. The decoded NBT graph is three times the model and, being a tree
of 22.5 nodes per identity, it is exactly the shape a collector has to walk. A candidate that trades
4.13 s of CPU for 1.27 GB of retained heap is not a win; it is a different problem. The measurement
exists because the tempting version of this design is the one that keeps the tag.

### Why the encoded-record cache is rejected on evidence

E is the idea ADR-0031 left open, and the numbers are now in. Its invalidation scan is genuinely cheap
— the core's collections are copy-on-write, so an unchanged record is the *same instance* and a changed
one is a different one, which makes invalidation a reference comparison per identity at **0.021–0.116 µs
each** — and assembling the document from cached tags is cheap too (34 ms at a million). But it still
retains **674 MiB** at a million identities, for a save whose compressed file is 22.78 MB, and it does
not remove the pass over everybody: scan, assemble and the re-encode of changed records are all
proportional to the world. It saves the encoding of unchanged records and pays for it with a second
copy of the world in memory. **A cache here moves the problem rather than solving it**, and the
prepared-file candidate removes the same stall while retaining nothing.

## Generation fencing, queue discipline and shutdown

A background encoder is only safe with explicit rules about which generation may become authoritative.
The prototype implements three, and the harness asserts all three.

**One encode at a time, one pending generation, newest wins.** Fifty generations were fired at a worker
holding its first encode open. It retained **two** — the one it was encoding and the newest request —
and every one of the 48 requests in between was coalesced away rather than queued: two encodes happened,
not fifty. An autosave that falls behind must not retain the history of its own lateness.

**A completion may only become authoritative over a strictly older generation.** With one encoder and
coalescing the completion order is already the request order, so this rule can never fire today; it is
asserted directly (7 over 5 allowed, 5 over 5 refused, 4 over 5 refused) because a design with more than
one encoder would need it and a rule nobody can test is a comment.

**Shutdown cannot lose the newest generation.** The three policies for a newest generation that is not
ready are not equivalent, and all three were measured:

| policy | cost | what it commits |
| --- | --- | --- |
| commit what is ready | 0 µs | a world **one generation older** than the one the server was asked to save |
| wait for the worker | 222 ms (one background encode plus wake-up) | the newest generation |
| encode the newest on the caller's thread | 29–42 ms at 10,000 identities; a full encode, so the measured 3,557 ms at a million | the newest generation, at the cost of one stall |

The prototype takes the third, and reports when it had to. A drain with nothing outstanding costs
**0.07 ms** — a stop and a thread join — which is why the cheap case is measured: a design that stalled
on every stop would be a design that saves slowly at exactly the moment nobody is watching.

**A manual `/save-all` must not report success for data that has not reached its durability point.**
Under this design that means the drain is part of `/save-all`: promote what is prepared if it is the
newest state, encode synchronously if it is not, and only then report. The freshness policy is a
decision to make explicitly rather than discover by losing a world.

## Crash semantics, walked through

The prepared file does not weaken ADR-0031's atomicity contract, and the walk-through is short because
the commit is still one rename.

| crash point | what is on disk | on restart |
| --- | --- | --- |
| before capture | the previous committed file | the previous committed world |
| during capture | unchanged | unchanged |
| while the worker encodes | unchanged | unchanged |
| while the worker writes the candidate | unchanged; a partial candidate exists | the candidate is ignored and **deleted**; the previous world |
| after the candidate is forced, before promotion | the old file plus a complete candidate | either recovery is legitimate; the design must pick one and say so |
| during promotion | one rename, so either the old or the new file | the old world or the new one, never a mixture |
| after promotion | the new file | the new world |

Two things follow that a real implementation must decide and this note only names. **Recovery must
delete a stale candidate** rather than trusting it, or a crash between forcing and promoting leaves a
file whose generation nobody can verify — the safe rule is that the live file is authoritative and a
candidate is only ever promoted by the process that created it. And the **non-atomic fallback already
exists** in production: on a filesystem where `ATOMIC_MOVE` is unsupported, NeoForge's atomic write
degrades to a replace, and a crash in that window can leave a truncated file. This candidate neither
improves nor worsens that; it is recorded in [PERSISTENCE.md](../PERSISTENCE.md#the-durability-contract)
as an implementation property rather than a tested guarantee.

The measured `commitAtomic=true` at every scale means the promotion was a real atomic move on the
recorded machine, not the fallback.

## What the file owner has to do, and what that costs

This is the honest part, and it is the reason the recommendation is stated as an architecture rather
than as a patch.

Today the flush is vanilla's: `ServerSimulation.save` builds the document and marks the `SavedData`
dirty; `SavedDataStorage` encodes every dirty document on the server thread and hands the bytes to
NeoForge's atomic write on the I/O pool. Nothing about *when* the file is written is this project's
decision, and that is a safety property: `/save-all`, autosave and shutdown all work because none of
them had to be remembered.

Handing vanilla the prepared **tag** (candidate B) fits that shape — the codec returns a tag, and the
tag can be one the server thread already has — but it keeps the tag in memory, which the retained
measurement says no to. Promoting a prepared **file** means owning the flush: the `SavedData` still has
to be marked dirty (so vanilla flushes at the right moments), but the write becomes *promote the newest
prepared candidate*, with a synchronous encode as the fallback when there is none. That is one place
where the project would take over a decision vanilla currently makes, and it has to be right at all
three call sites — autosave, `/save-all`, shutdown — or the world silently stops being written while
everything appears to work.

Counted against the alternatives: it is smaller than sharding (no manifest, no shard families, no
generation directories), it changes no schema and no bytes, and it is reversible — the fallback path
*is* today's path.

## Migrations and sharding

Migrations are unaffected: the document is the same document, and a prepared file is what today's
codec would have produced, byte for byte (asserted, not assumed — the harness compares the promoted
file against a fresh gzip of the same document). A load of an old schema still migrates in memory and
is rewritten at the next flush, whichever path performs it.

**This removes the stall, not the throughput problem.** At a million identities the worker still spends
6.5 s writing and compressing, and the file is still 22.78 MB rewritten in full for a change that may
be one record. ADR-0031's sharded immutable snapshots remain the answer to that half, and they remain
the right answer *later*: nothing measured here changes the analysis of write amplification, and the
two are independent — a sharded format with a server-thread encode would still stall, and a prepared
single file with a whole-world rewrite is still write amplification.

## Recommendation

**Keep the monolithic `simulation.dat`, and move the encode off the server thread by preparing the next
file ahead of the flush and committing it with one atomic rename.**

1. **Server thread:** capture one frozen generation and hand it over. Measured at **4.5 ms at a million
   identities, of which the handoff is about 1 µs** — the capture dominates, and it is one thousandth
   of the cost of encoding the same generation.
2. **One bounded persistence worker:** one active encode, one pending generation, newest wins, a
   monotonic published generation. No unbounded queue, no global pool, no daemon thread.
3. **Prepare the file, retain nothing:** encode, compress, `force` and write a candidate beside the
   live file; drop the tag. Retaining the encoded document costs 1.27 GB at a million identities and is
   the reason the prepared *tag* is not the recommendation.
4. **Commit by atomic rename** at flush time: 1.1 ms at a million identities, independent of the world's
   size.
5. **Fall back to a synchronous encode whenever nothing prepared is newer than the state being saved**,
   so `/save-all`, shutdown and autosave keep today's guarantee; and **drain on shutdown** rather than
   committing an older generation.
6. **Take over the flush deliberately**, at all three call sites, with the fallback path being the
   current one. Persistence stays durability: the worker may observe a frozen generation and must never
   call a domain operation, read live Minecraft state, or feed anything back into simulation semantics.
7. **Trigger, not a date:** the server-thread stall exceeding one 50 ms tick — about 11,600 identities
   today, measured at three scales and linear between them. The development world has 143 identities and
   a save whose server-thread share is under a millisecond, so this is not urgent; it is the next
   persistence work when the stall is crossed, and it comes *before* sharding.

**Explicitly not decided here:** whether the worker is one thread or a small pool, where the prepared
file lives and how a stale candidate is named and reclaimed, whether the promotion is driven by a
flush listener or by a `SavedData` that owns its write, and whether the history copy that makes capture
non-constant is removed. This note is evidence with a recommendation attached; it is not the
implementation.

## What would falsify or update this

- **A core accessor that makes capture constant.** History's `all()` is the one non-constant part of a
  capture (4.6 ms at a million identities). Removing the copy makes the server-thread share of a save
  independent of the world, and strengthens the case for capturing later rather than earlier.
- **A filesystem where `force` is cheap, or where `ATOMIC_MOVE` is unsupported.** The prepare stage is
  6.5 s at a million identities and is dominated by writing and forcing; the commit is 1.1 ms *because*
  the move is atomic here. Both measurements are what the recommendation rests on.
- **A world whose saves are larger than its identity count suggests** — more history per identity, or
  larger per-record content — which would push the prepare time up without changing the stall argument,
  and would move the sharding trigger closer.
- **A vanilla or NeoForge change to `collectDirtyTagsToSave`** that lets a document declare its own
  write path. That would remove most of the ownership cost in the recommendation, and it is the single
  thing most likely to make this note's step 6 unnecessary.
- **A measured case where the tag is not retained**, for example a flush that consumes it within the
  same tick. Then candidate B becomes competitive again, and the retained measurement above is the thing
  to re-take.
