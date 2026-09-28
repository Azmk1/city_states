# Roadmap I — Foundation of a Living World

**Status: COMPLETE / FROZEN.** All six campaigns are closed and all fifteen exit-gate criteria are
`MET` ([§9](#9-the-roadmap-i-exit-gate)); the era was frozen against its own declared target scale by
F5, and the record of that act is [§10a](#10a-the-roadmap-i-freeze-record).

**Roadmap II — Living Civilization is designed and `ACTIVE`**, in [ROADMAP-II.md](ROADMAP-II.md).
At the moment this era was frozen it was not designed and not authorized, and the record below says so;
that prediction was superseded by the Roadmap II authoring checkpoint, which is a separate act on a
separate document. Nothing in this file was edited to accommodate it.

This era's job was to make civilization logically real and independently alive, and it stops there. The
era's **target scale** — a million persistent identities against a 50 ms server-thread flush budget,
with no physical-embodiment target — is declared in [§9a](#9a-the-target-scale-contract), and what it
does and does not guarantee is stated in the freeze record rather than left to be inferred from a
benchmark.

This file is the canonical source of truth for **Roadmap I**. It records what the era existed to solve,
which campaigns composed it, what is frozen, what it did not authorize, and the gate it passed — and it
is closed: `Roadmap I` is not being edited again except to correct a claim against its own evidence.
Everything else in `docs/` describes the system; the two roadmaps describe the *order the system is
being built in* and the *gate each era has to pass to be called finished*.

## 1. What Roadmap I is

### The thesis

> **Make civilization logically real and independently alive before making it big.**

The world the project wants is one where settlements, economies and history evolve on their own and
the player is an ordinary participant. That world cannot be built on top of foundations that are
guesses about who exists, what a save file means, or how much work a day costs. Roadmap I builds the
smallest complete civilization substrate that is *true with nothing loaded*, *durable without
inventing anything*, and *measured at scale before scale is needed* — and it stops there. Politics,
war, trade, culture and the rest of the long-term vision are deliberately outside it
([§11](#11-what-roadmap-i-does-not-authorize)).

### The architectural problem it exists to solve

A civilization simulation fails in two ways that look opposite and are the same mistake: by letting
the Minecraft world own truth (blocks, chunks, entities deciding what exists), and by admitting that
nothing exists until a chunk is loaded. Both make the model's answers depend on a rendering budget and
on who happens to be online.

The problem, stated as the thing this era must disprove:

> Can a persistent human population with births, deaths, families, households, work, food, history and a
> durable save exist and stay truthful while no chunk, entity or player is present — and can that
> population, the settlements around it and the file it lives in survive being scaled to the sizes the
> vision implies without the server thread stalling or two quantities quietly contradicting each other?

Six campaigns below were the evidence that it can, and the exit gate was the evidence that had not
arrived yet. It has now: all six campaigns are closed, all fifteen criteria are met, and
[§10a](#10a-the-roadmap-i-freeze-record) records the freeze that followed.

### What this era is not

Roadmap I is not a content roadmap, a feature list, or a promise that anything in §11 will happen. It
is a sequence of architectural claims with verification attached, and a gate.

## 2. What this document is, and what it is not

- It **is** the era/governance layer: eras, campaigns, slices, statuses, the exit gate and the
  reopening law.
- It **does** sit above the other documents as the era layer: a coding agent starting work should be
  able to read this file, learn which campaign is current, what is authorized and what would count as
  evidence — and stop there unless it needs a specific argument.
- It **is not** a second copy of the other documents. Where an argument lives somewhere authoritative,
  this file links to it: [ARCHITECTURE.md](ARCHITECTURE.md) for principles and status labels,
  [SIMULATION.md](SIMULATION.md) for the model as it exists, [MATERIALIZATION.md](MATERIALIZATION.md)
  for the projection north star, [PERFORMANCE.md](PERFORMANCE.md) for measured results,
  [PERSISTENCE.md](PERSISTENCE.md) for the schema and runbook, [TESTING.md](TESTING.md) for the
  verification layers, [adr/](adr/) for every *why*.
- It **does not** restate an ADR's reasoning, and it must never be used to settle a question an ADR
  settles. If this file and an ADR disagree, the ADR wins and this file is a bug.
- It **does not** replace the itemized open-decision lists in
  [README.md §Open decisions](../README.md#open-decisions) and
  [SIMULATION.md §Open questions](SIMULATION.md#open-questions). Those hold the granular undecided
  items; this file classifies which of them gate the era.

## 3. The chain and the status vocabulary

```
Roadmap era  →  Campaign  →  Slice  →  Task  →  verified checkpoint  →  freeze
```

| Level | What it is | Where it is recorded |
| --- | --- | --- |
| Roadmap era | A named, gated body of architectural work with a thesis and an exit gate | This document |
| Campaign | A coherent architectural concern (a letter) | This document, with links to the ADRs |
| Slice | One deliverable inside a campaign, usually one feature with an invariant | This document and the ADR it links |
| Task | One unit of work an agent is given | The prompt that commissioned the checkpoint; not persisted in the repository |
| Verified checkpoint | One commit whose claims were verified before commit | Git history, and the campaign's evidence column |
| Freeze | The campaign/slice is closed by default | [§8](#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) |

**Statuses are words, not percentages.** `COMPLETE / FROZEN` · `COMPLETE` · `ACTIVE` · `NOT BEGUN` ·
`DEFERRED` · `REOPENED BY EVIDENCE`. No progress bar is meaningful on a slice whose remaining work is
one undecided question.

**Eras are named, and campaigns are era-qualified.** Campaign letters restart in each era, so a bare
"Campaign E" is ambiguous the moment Roadmap II exists. Refer to `Roadmap I / Campaign E`, exactly as
the campaign headings below are written.

## 4. Reconstruction notes

This roadmap was reconstructed from the repository, not from memory or from a plan document that never
existed: the 37 commits in the history, `AGENTS.md`, the documents indexed in `ARCHITECTURE.md`,
`provenance.md`, all 34 ADRs, the README and the schema history. Every commit appears exactly once in
[Appendix A](#appendix-a--the-reconstruction-every-checkpoint-by-campaign-and-slice), in the order it
landed — the table was checked against `git log --reverse` rather than assembled by hand, and it is a
dated snapshot rather than a live index. Four things about that reconstruction are worth recording,
because they are the parts a later reader would otherwise assume wrongly.

1. **The campaign layer is introduced by this document.** The work was recorded as ADRs and commits
   with descriptive messages; nothing earlier divided it into campaigns. The letters below are a
   *reading* of that record, retro-fitted for navigation. No ADR conclusion was edited to match this
   vocabulary, and none should be.
2. **The campaigns were not built in order, and this document says so** rather than smoothing it out.
   The record shows B → C → B → C → D → E/F interleaved; [§6](#6-chronology-why-the-campaigns-are-not-a-queue)
   states the real sequence.
3. **Tasks are barely recorded, and checkpoints are.** The repository contains three surviving task
   numbers (Task 22, Task 32, Task 33 in `PERFORMANCE.md` and `TESTING.md`). Everything else is a
   commit. For that reason every slice below is evidenced by commits and ADRs, and this roadmap does
   not invent a task numbering scheme.
4. **One correction was made, and it is the only edit to an existing document this task made beyond
   pointers.** `README.md`'s Layout section enumerated ADRs "0001 … 0023" and had been stale since
   0024; it now names the range and links the directory, which cannot go stale in the same way. No
   conclusion anywhere was changed, and no historical claim was rewritten.

## 5. Campaigns

Each campaign states its thesis, what it froze, and its slices. Full arguments are in the linked ADRs;
implementation is in the linked documents.

### Campaign A — Simulation Kernel and Authority

**Status: COMPLETE / FROZEN.** *Thesis:* a world worth simulating has to be one whose rules are
testable without the game, whose clock is the only clock, and whose file is versioned from the first
release. This is the campaign that makes every later claim checkable.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| A1 — The Minecraft-free kernel | `:simulation` with no Minecraft type reachable, a deterministic tick, settlements that record their own founding, append-only history, daily population growth, versioned persistence (schema 1–4) | [ADR-0002](adr/0002-module-boundaries.md), [0003](adr/0003-persistence.md), [0004](adr/0004-settlements.md), [0005](adr/0005-dimension-aware-locations.md), [0006](adr/0006-world-history.md), [0007](adr/0007-population.md); `1e542b5` | COMPLETE / FROZEN |
| A2 — The operator surface, and one writer | A gamemaster-gated command tree that reads and calls domain operations, with `WorldSimulation` as the only writer of canonical state | [ADR-0008](adr/0008-admin-commands.md); `121fee9` | COMPLETE / FROZEN |
| A3 — Cadence, bounds and deterministic randomness | Subsistence capacity as the reason population stops (schema 5), and `SimulationRandom` as a stateless function of a persisted seed (schema 6) | [ADR-0009](adr/0009-subsistence-capacity.md), [0010](adr/0010-deterministic-randomness.md); `ac942ce`, `fca9bb1` | COMPLETE / FROZEN |
| A4 — The document hierarchy and its status labels | ARCHITECTURE / SIMULATION / MATERIALIZATION / PERFORMANCE / PERSISTENCE / TESTING / AGENTS as one navigable set, each claim labelled current, north star or research | `d2ef981`, `be9fccd` | COMPLETE / FROZEN |

**Frozen surface:** the module boundary, the schema commitment, the clock, the cadence model and the
single-writer rule. Reopening any of them is an event, not an edit
([§8](#8-freeze-and-the-only-reasons-a-frozen-surface-reopens)).

### Campaign B — Persistent Humanity

**Status: COMPLETE / FROZEN.** *Thesis:* a person is a logical identity with a life, a family and a
history, and the Minecraft entity is one optional projection of them. Six slices prove the identity
survives every way the world can be absent — unloaded, unprojected, unobserved, restarted, killed.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| B1 — A person who exists without an entity | A persistent `Person` with a logical id, a fenced projection epoch, and explicit materialize/dematerialize (schema 7) | [MATERIALIZATION.md](MATERIALIZATION.md) §Current V1, §Projection epochs; `d379e08` | COMPLETE / FROZEN |
| B2 — The projection lifecycle in a real world | Player-interest automation with hysteresis, and the one physical observation that ends a life — an exact-epoch entity death, never a chunk unload (schema 8) | [MATERIALIZATION.md](MATERIALIZATION.md) §Single outcome ownership; `8f44ccb`, `faca1bb` | COMPLETE / FROZEN |
| B3 — Relations between persistent things | `Household` as persistent membership and residence (schema 11), and kinship as one canonical link per relation owned by the lower id (schema 12) | [ADR-0014](adr/0014-households.md), [0015](adr/0015-kinship.md); `d681dac`, `06593c7` | COMPLETE / FROZEN |
| B4 — A person with a history | A stored birth tick with an age derived from it (schema 13), and a birth as one transaction over identity, both parents, a household and one fact (schema 14) | [ADR-0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md); `5019275`, `b563d41`, `1844c05` | COMPLETE / FROZEN |
| B5 — Logical death | One terminal state with two authorities: the fenced projection-death path and the unfenced logical one, both appending one `PersonDied` | [ADR-0018](adr/0018-logical-death.md); `1d8bd0d` | COMPLETE / FROZEN |
| B6 — Where a person is | One closed semantic location — the settlement, or a household home — persisted, resolved logically, and terminal at death; the third variant, a workplace, is added by C5 (schema 15) | [ADR-0019](adr/0019-semantic-person-location.md); `5e3237f`, `837ec81` | COMPLETE / FROZEN |

**Frozen surface:** the `Person` record's identity, kinship, liveness and location semantics, and the
rule that nothing physical may write back over a logical record. *This is the surface ADR-0030's
second condition — sparse rather than universal detail — would reopen, and it would reopen it through
[§8](#8-freeze-and-the-only-reasons-a-frozen-surface-reopens), not around it.*

### Campaign C — The Built World

**Status: COMPLETE / FROZEN.** *Thesis:* a building is a logical fact whose blocks are optional,
bounded, resumable work — and once that pattern exists, the person gains state that names a building
(a workplace, and a routine phase resolved through it) without ever depending on one being loaded.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| C1 — A building, and bounded projection | A declared building with no blocks, and a projection that only adds, skips unloaded chunks, records conflicts and never destroys (schema 9) | [ADR-0011](adr/0011-building-projection.md); `b01cf22` | COMPLETE / FROZEN |
| C2 — Construction on simulated time | Construction advanced by an hourly subsystem that reads nothing at all, with projection gated on it (schema 10) | [ADR-0012](adr/0012-logical-construction.md); `1eb3824` | COMPLETE / FROZEN |
| C3 — One poll, one commit | A projection poll that decides every building and applies them together, removing the per-call index rebuild that made a city cost the world | [ADR-0013](adr/0013-batched-projection-apply.md); `abd3117` | COMPLETE / FROZEN |
| C4 — A role, and labor derived from people | One occupation per person with an optional logical workplace, and labor as scans of people rather than a stored total (schema 16) | [ADR-0020](adr/0020-occupation.md); `90467d9` | COMPLETE / FROZEN |
| C5 — The daily routine | Two logical phases derived from the tick, an `AT_WORK` location that names no second reference, and a cohort commit for the whole-world move (schema 17) | [ADR-0021](adr/0021-work-routine.md); `c59b0fb` | COMPLETE / FROZEN |

**Frozen surface:** projection is bounded, resumable, additive and never authoritative; person state
may reference a building but may never depend on it being loaded.

### Campaign D — A Living Settlement Economy

**Status: COMPLETE / FROZEN.** *Thesis:* a settlement can hold, produce, spend and divide an accounted
quantity, exactly, with nothing loaded — and the model must be able to say *who* went without without
deciding what happens to them. That last refusal is the campaign's discipline and the reason its
successor is not authorized yet.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| D1 — What a settlement holds | A ledger of integral quantities with exact credit/debit, refusals that leave the world untouched, and an empty ledger for every legacy save (schema 18) | [ADR-0022](adr/0022-resource-ledger.md); `d8871f3` | COMPLETE / FROZEN |
| D2 — Food from capacity and labor | A daily harvest of `min(2 × living laborers, capacity)`, credited to the ledger by one whole-world batch that is atomic as a whole | [ADR-0023](adr/0023-food-production.md); `592aadd` | COMPLETE / FROZEN |
| D3 — A reader for the store | One unit per living household member per day, paid from the pooled ledger, never negative, with production-before-consumption made a checked subsystem order | [ADR-0024](adr/0024-household-consumption.md); `e6a452e` | COMPLETE / FROZEN |
| D4 — Who went without | Proportional allocation with a stated largest-remainder tie-break, exact in `long` arithmetic, persisted nowhere | [ADR-0025](adr/0025-household-food-allocation.md); `c24ea87` | COMPLETE / FROZEN |
| D5 — What a household remembers | The last day's demand and allocation, a consecutive shortage streak, and derived shortfall/severity reading (schema 19) | [ADR-0026](adr/0026-household-food-security.md); `45abca2` | COMPLETE / FROZEN |
| D6 — How deep a shortage has been | Demand and allocation summed over the current shortage episode, so severity is knowable rather than invented (schema 20) | [ADR-0027](adr/0027-shortage-episodes.md); `8696ebe` | COMPLETE / FROZEN |
| D7 — A settlement's own view | Food stress: how many households are short, how many living people that is, and the known-episode depth with its coverage stated | [ADR-0028](adr/0028-settlement-food-stress.md); `854cc9e` | COMPLETE / FROZEN |

**Frozen surface:** the ledger's arithmetic and refusals, the `min(labor, capacity)` harvest, the flat
one-unit demand, and the rule that nothing follows from a shortage. *The successor that would reopen
D5–D7 is Food / Subsistence V1, which is not authorized by this era
([§11](#11-what-roadmap-i-does-not-authorize)).*

### Campaign E — Demographic Truth and Scale

**Status: COMPLETE / FROZEN.** *Thesis:* the model carries two statements about who
is present, and it must be able to say which one is authoritative without inventing history to make
them agree. E1–E3 made the disagreement visible, measured what an identity costs, and built the one
mechanism a demographic model will need. E4.1 decided which statement is authoritative, E4.2 made that
true in the model, and E4.3 retired the last rule — the legacy daily growth step — that could move a
count with no identity behind it. A settlement's population is now a projection of its living people,
and nothing else moves it.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| E1 — Two counts, made visible | `DemographicCoverage`: aggregate population beside living and dead identities, household coverage from the households' own member lists, and a signed `representationGap` that is never clamped and never reconciled | [ADR-0029](adr/0029-demographic-coverage.md); `5b951da` | COMPLETE / FROZEN |
| E2 — What an identity costs | Measured footprint, per-tick cost, daily cost, create-versus-restore cost and persistence cost at 10k/100k/1M, and the authority fork they decide | [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md); `3d391ee` | COMPLETE (research; its recommendation is not implemented) |
| E3 — Identities at scale, now rather than later | `createPeople` / `Persons.createCohort`: one commit for a cohort, identities allocated in request order, all-or-none, and no invented history | [ADR-0034](adr/0034-cohort-identity-creation.md); `c60d355` | COMPLETE / FROZEN |
| E4.1 — Demographic authority R&D | The audit of who reads and writes `Settlement.population` (six writers, four readers, and no outcome-deciding rule among them); the three conservation cases; models A, B and C compared; **Model A decided** — the living identities are the population and the aggregate becomes a derived count; the positive-gap distinction (creating identities for the 164 is fabrication, because no type, id or fact can refer to one); the load-time transition design that is deliberately not a migration; the era's declared target scale; and the E4.2 contract | [ADR-0035](adr/0035-demographic-authority.md); `SettlementPopulationAuthorityTest` | COMPLETE (research and decision) |
| E4.2 — The authority transition | **The identities are the population in code.** `WorldSimulation.livingPopulationOf` is the authoritative query; cohort, `createPerson`, birth, logical death and the fenced physical-death handoff each move the settlement's count in the same commit; founding holds nobody (`population` reads 0); and `new WorldSimulation(...)` reconciles every count against its living identities before anything can observe the world, reporting each correction by settlement with both numbers — logged at startup and printed by `citystates status`. No schema change, no migration step, nothing created or deleted, idempotent, and one pass at load measured at 14.9–23.2 ns per identity (21 ns at the million-identity target) with the settlement side flat at ~1.6 kB per settlement touched | [ADR-0035](adr/0035-demographic-authority.md) §E4.2 as built; `PopulationReconciliationTest`, `DemographicTransactionTest`, `SettlementPopulationAuthorityTest`; [PERFORMANCE.md](PERFORMANCE.md#the-load-time-population-reconciliation) | COMPLETE |
| E4.3 — The growth rule's fate | **The legacy writer is gone.** `PopulationSubsystem`, `Settlements.applyDailyPopulationStep()` and `Settlements.nextPopulation(...)` were deleted, the server registers no demographic subsystem, and `applyLivingPopulationChanges` now **refuses** a change that would take a count below zero instead of clamping it. Founding still holds nobody, the load reconciliation is unchanged and the schema did not move. The consequence is stated rather than hidden: an unattended world no longer grows, because growth needs a demographic policy this era does not authorize. Pinned by a seven-identity, one-simulated-year no-drift test whose save/reload needs zero correction, by failure tests for creation, cohort, birth and death, and on a real dedicated server | [ADR-0035](adr/0035-demographic-authority.md) §E4.3 as built; `SettlementPopulationAuthorityTest`, `DemographicTransactionTest`, `SimulationDataRoundTripTest`; [TESTING.md](TESTING.md#campaign-e-freeze-on-a-real-server-2026-09-27) | COMPLETE |

**Frozen, on the evidence.** Every slice is complete and the invariants hold: no production path can
move a settlement's count without a Person moving with it, a year of logical days changes nothing, a
save and restart need no demographic correction, and a refused demographic operation leaves both truths
exactly as they were. Growth and decline are explicitly not authorized by this era; when they arrive
they arrive as one transaction per human transition, which the commit shape already enforces.

### Campaign F — Engine Scale and Durability

**Status: COMPLETE / FROZEN.** *Thesis:* the file and the measurements are engineering surfaces with the same
standing as the model. A save that stalls the server thread, a benchmark that lives on the correctness
path, or a format nobody has costed at scale is a foundation defect — and this campaign is where each
was measured before it was fixed, and where the next one is named before it is needed.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| F1 — Measurement off the build path | A `performanceTest` source set and task with its own heap, and an audit proving no correctness invariant lived only in a harness | `42e75cc`, `565d954`; [TESTING.md](TESTING.md#the-harnesses-assertions-audited) | COMPLETE / FROZEN |
| F2 — The durability contract, stated | What a save actually rewrites, what changed per interval, the crash table, and the measured thresholds at which the whole-file format stops being acceptable | [ADR-0031](adr/0031-persistence-scale.md); `1c7a683` | COMPLETE (research; its successor format is not implemented) |
| F3 — Can the stall leave the server thread? | A frozen generation, a bounded worker and an atomic-rename commit, measured before being adopted | [ADR-0032](adr/0032-save-stall.md); `e32926d` | COMPLETE |
| F4 — Prepared monolithic persistence | The production pipeline: capture on the server thread, preparation on one bounded worker, promotion at the flush, synchronous fallback when nothing fresh exists, and one owner per stage | [ADR-0033](adr/0033-prepared-monolithic-persistence.md); `3cd1c35`; [PERSISTENCE.md](PERSISTENCE.md#the-durability-contract) | COMPLETE |
| F5 — Durability at the era's target scale | **The era closed against its own numbers.** The production persistence path was re-measured at the declared target *after* every campaign had landed: 5.40 ms of authoritative-thread request and 994 µs of promotion at a million identities — 11% of the 50 ms budget — with the ≈12 s synchronous fallback still a named, counted, degraded mode rather than the target; the five production subsystems were composed for thirty logical days with the count equal to the living identities after every one of them and a save-and-restart invisible; and a real server loaded, advanced a day, persisted on the prepared path, took the degraded path where the contract says it does, and restarted with zero corrections | [PERFORMANCE.md](PERFORMANCE.md#the-roadmap-i-freeze-re-run-f5), [PERSISTENCE.md](PERSISTENCE.md#the-two-operating-modes-and-only-one-of-them-is-the-target), [TESTING.md](TESTING.md#the-roadmap-i-freeze-pass-on-a-real-server-2026-09-27); `WorldCompositionTest` | COMPLETE / FROZEN |

**Frozen surface:** the four-stage ownership split (request, prepare, commit, dirty), the generation
rule that an older candidate may never become authoritative over a newer committed one, the queue
discipline, the distinction between the prepared path and the synchronous fallback, and the named
triggers that would start deterministic sharding. F1's split — measurement off the build path, at its
own heap, never gating on a clock — is frozen with it.

## 6. Chronology: why the campaigns are not a queue

The intended order is A → B → C → D → E → F, and **the record shows it was not followed literally**:

```
A1 A2 A3 A4   B1 B2   C1 C2 C3   B3 B4 B5 B6   C4 C5   D1 D2 D3 D4 (F1) D5 D6 D7   E1 E2 (F2) (F3) (F4) E3 E4.1 E4.2 E4.3
```

Read left to right; a bracketed slice is one that landed out of its campaign's intended order. Two
interleavings are real, and recording them is the point:

- **B → C → B → C.** The person's relations (household, kinship, birth, death, location) were built
  after the physical projection seam had been proven with buildings, and the two person states that
  *name a building* (occupation, routine) were built after that. Each step needed the previous one's
  mechanism; the campaign is the concern, not the order.
- **F interleaved with E and D.** The harness split landed inside Campaign D because a test executor
  died of `OutOfMemoryError`, and the persistence research and implementation landed between E2 and E3
  because ADR-0030's conclusion — persistence is the first thing to break — was a claim that could be
  tested immediately. Measurement infrastructure answering a question the moment it is asked is the
  intended behaviour, not a deviation.

**Therefore, for future work in this era:**

- campaigns have an intended order, and evidence may justify entering a later campaign early;
- a later campaign may expose a defect that requires an earlier campaign to be reopened;
- campaigns may narrow, expand, split into sub-slices, or be abandoned when evidence justifies it;
- **task numbering must never force architecture.** The engineering controls the roadmap; the roadmap
  does not control the engineering.

## 7. The central laws of Roadmap I

Collected from the implementation, not invented for this document. **Binding law** is a rule that a
change may not break; **current policy** is a decision that evidence may reverse; the third class
below is *implementation detail* and is named only where a reader would otherwise mistake it for law.
Nothing here may be restated more strongly than the document it comes from.

| | Law | Class | Where it is enforced |
| --- | --- | --- | --- |
| 1 | Minecraft is projection, not simulation | binding | [ARCHITECTURE.md](ARCHITECTURE.md) principles; `:simulation:checkNoMinecraftReferences` fails the build |
| 2 | The logical world is authoritative, and correct, with nothing loaded | binding | [PERSISTENCE.md](PERSISTENCE.md), [ADR-0024](adr/0024-household-consumption.md); every D-pass runs on a server that has loaded nothing |
| 3 | Loadedness changes fidelity, not existence | binding | [ARCHITECTURE.md](ARCHITECTURE.md#chunk-loading-changes-fidelity-not-existence), [MATERIALIZATION.md](MATERIALIZATION.md) |
| 4 | Stable logical identity is independent of a Minecraft entity UUID | binding | [ADR-0004](adr/0004-settlements.md); README invariants |
| 5 | Exactly one fidelity level owns an outcome at a time | binding | [ARCHITECTURE.md](ARCHITECTURE.md#exactly-one-fidelity-level-owns-any-gameplay-outcome-at-a-time); projection epochs |
| 6 | The server thread owns canonical mutation | binding | README invariants; [ADR-0033](adr/0033-prepared-monolithic-persistence.md) ownership table |
| 7 | Workers compute from a frozen generation and never own truth | binding | [ADR-0033](adr/0033-prepared-monolithic-persistence.md); `SimulationSnapshot` |
| 8 | Unknown history is better than fabricated history | binding | every migration invents nothing ([PERSISTENCE.md](PERSISTENCE.md#what-a-migration-does-to-the-file)); [ADR-0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md), [0034](adr/0034-cohort-identity-creation.md) |
| 9 | Aggregate the computation; preserve the individual meaning | binding | [ADR-0024](adr/0024-household-consumption.md), [0025](adr/0025-household-food-allocation.md), [0029](adr/0029-demographic-coverage.md) — "affected people" is members of short households, never a proxy for who ate |
| 10 | Persistence is durability, not business logic | binding | [ADR-0003](adr/0003-persistence.md), [0033](adr/0033-prepared-monolithic-persistence.md); no rule reads the file |
| 11 | Measure before architecture; no dependency on a layout or library for performance without measurement on this workload | binding | [PERFORMANCE.md](PERFORMANCE.md#the-maturity-rule), AGENTS.md |
| 12 | No infrastructure without a caller — a benchmark is not a caller | binding | [ADR-0022](adr/0022-resource-ledger.md) declining a batch operation, [0028](adr/0028-settlement-food-stress.md), [0029](adr/0029-demographic-coverage.md) and [0030](adr/0030-identity-scale-and-demographic-authority.md) each declining an index |
| 13 | Correctness never depends on machine speed | binding | no timing threshold gates the build; determinism is structural ([ADR-0010](adr/0010-deterministic-randomness.md)); heap ceilings are recorded failure points |
| 14 | Never erase or overwrite a recorded measurement | binding | AGENTS.md; superseded figures kept beside their replacement |
| 15 | A whole-world pass commits in batches; single-record commits are for single requests | current policy, earned five times | [ADR-0013](adr/0013-batched-projection-apply.md), [0017](adr/0017-birth-transaction.md), [0021](adr/0021-work-routine.md), [0023](adr/0023-food-production.md), [0034](adr/0034-cohort-identity-creation.md) |
| 16 | Ordinary state changes are not history facts | binding | [ADR-0006](adr/0006-world-history.md); a fact per tick or per drift would be a bug |
| 17 | Do not solve tomorrow's bottleneck before today's — but understand it well enough that today's fix does not trap the project | binding | [ADR-0022](adr/0022-resource-ledger.md) reported its quadratic instead of fixing it; [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md) measured the future before choosing; [ADR-0031](adr/0031-persistence-scale.md) named the successor format *and* its trigger before it was needed |

*Implementation detail, recorded so it is not mistaken for law:* copy-on-write immutable collections,
`Optional`-carrying records, `Map.copyOf`-backed indexes, and the specific byte costs of a `Person`
(≈420 B in the realistic mixture). [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md)
shows these are storage layout, not ontology, and none of them is a commitment of this era.

## 8. Freeze, and the only reasons a frozen surface reopens

**A frozen campaign or slice is closed by default, not immutable forever.** Closing means: it has an
owner, its invariants have tests on the build path, its measurements are recorded, and a change to it
must justify itself as a change *to a frozen surface* rather than as ordinary work.

A frozen surface may be reopened **only** when there is concrete evidence of one of these:

1. a **correctness defect** — a test or a real-server run shows a wrong answer;
2. a **broken invariant** — something the slice claimed can no longer be shown to hold;
3. a **scalability failure** — a measured workload at the era's target scale exceeds a documented
   budget ([PERFORMANCE.md](PERFORMANCE.md) records the budgets);
4. a **persistence or migration issue** — data loss, an unreadable file, or a migration that would
   have to invent a value;
5. a **later subsystem proving the earlier abstraction insufficient** — a real caller that the frozen
   shape cannot express without contortion.

Reopening is recorded, not implied: the slice's status becomes `REOPENED BY EVIDENCE`, the evidence is
named, and the change carries an ADR if it changes a decision rather than a detail.

**Not reasons to reopen:** a newer design that looks cleaner, a pattern that has become fashionable, a
benchmark with no target scale, or a wish to unify two things that are working. Reopening a frozen
surface for aesthetics is the most expensive mistake available in this repository, and
[AGENTS.md](../AGENTS.md) already says so in the scope-discipline rule.

**How a future era builds on a frozen foundation:** a new era may add *around* a frozen surface freely,
may depend on its published meanings, and may not bypass a frozen boundary — an adapter may not write
canonical state, a worker may not own truth, a projection may not write back over a logical record, and
a new persistence mechanism must reuse the capture → prepare → commit boundary in
[ADR-0033](adr/0033-prepared-monolithic-persistence.md) rather than inventing a parallel one.

## 9. The Roadmap I exit gate

The era becomes `COMPLETE / FROZEN` only when every criterion below is `MET`, and a criterion is `MET`
only when the repository *proves* it — a mechanism existing is not proof that the property holds.

| # | Criterion | Status | Evidence, or the blocking question |
| --- | --- | --- | --- |
| 1 | One authoritative human-population model exists | **MET** | The living identities are the population and the count is a projection of them, everywhere: `WorldSimulation.livingPopulationOf` is the authoritative query, every transaction that creates or kills a person moves the count in the same commit, the load recomputes it, and — since E4.3 — no other writer exists at all. The legacy daily step was retired, so no production path can move a count with no identity behind it; a stored count can only be stale in a file that has not been loaded, and the load fixes it ([ADR-0035](adr/0035-demographic-authority.md)). |
| 2 | Any human who exists in canonical runtime truth exists as a persistent `Person` identity | **MET** | The invariant is that the model cannot assert a human it cannot name: identities are created only by the operations that create them (E3), the count is their projection, and E4.3 removed the last rule that could increment it without a record. What this does **not** claim is that historical aggregate-only counts were ever people — [ADR-0035](adr/0035-demographic-authority.md) established that those unnamed arithmetic gaps were stale aggregate claims, not Persons to backfill, so a *file* is corrected rather than populated and nothing is invented to close a gap (verified on a real save whose settlements disagreed by +164, +84, +102 and −6, and again on the E4.3 freeze run in [TESTING.md](TESTING.md#campaign-e-freeze-on-a-real-server-2026-09-27)). |
| 3 | Bulk identity creation is scalable | MET | 1,000,000 identities in one commit, 383 / 246 ms in two runs, per-identity cost flat as the world grows; correctness and harness assertions; real-server cohort ([ADR-0034](adr/0034-cohort-identity-creation.md)) |
| 4 | Birth, death and history semantics remain truthful | MET | [ADR-0006](adr/0006-world-history.md), [0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md), [0018](adr/0018-logical-death.md), [0034](adr/0034-cohort-identity-creation.md); a cohort-created identity cannot carry a birth fact |
| 5 | Demographic representation cannot **silently** diverge | MET | Two mechanisms, and neither is silent. Every operation that creates or kills a person moves the settlement's count in the same commit, so the count cannot drift from the identities unnoticed; and any count that is stale anyway — written by an older build, before E4.3 retired the last autonomous writer — is recomputed from the identities at the next load and reported per settlement, with both numbers, at startup and in `/citystates status` ([ADR-0035](adr/0035-demographic-authority.md), [ADR-0029](adr/0029-demographic-coverage.md)). What this criterion deliberately does **not** claim is that the two can never differ at all: a count can still be stale *in a file that has not been loaded*, and a change with no identity behind it is refused rather than clamped. Since E4.3 no legitimate runtime operation can produce the divergence in the first place |
| 6 | Persistence preserves whole logical operations | MET | one compound file, one atomic rename, all-or-nothing reload tests including a birth and a day boundary; crash table in [PERSISTENCE.md](PERSISTENCE.md); prepared path is byte-compatible ([ADR-0033](adr/0033-prepared-monolithic-persistence.md)) |
| 7 | Persistence creates no unacceptable server-thread stall **at the era's target scale** | **MET** | The target is declared ([§9a](#9a-the-target-scale-contract)): 1,000,000 persistent identities, a 50 ms server-thread flush budget. Measured at the target, and re-measured at the close against the finished code: **4.47–5.40 ms per request** (capture + handoff) and **994–1,026 µs per promotion** across the two recorded runs — 9–11% of the budget — with write amplification off the thread by construction ([ADR-0035](adr/0035-demographic-authority.md), [0033](adr/0033-prepared-monolithic-persistence.md), [PERFORMANCE.md](PERFORMANCE.md#the-roadmap-i-freeze-re-run-f5)). The one server-thread path that scales is the synchronous fallback, ≈11–12 s at the target: a **different operating mode**, entered only when a flush has nothing fresh prepared, whose frequency `/citystates status` reports rather than assumes away ([PERSISTENCE.md](PERSISTENCE.md#the-two-operating-modes-and-only-one-of-them-is-the-target)). Roadmap I therefore does **not** claim a ≤ 50 ms synchronous full-file save; sharding stays deferred by its named trigger |
| 8 | The simulation is correct with no chunks or entities present | MET | `WorldView` is collection-free and never loads; the harvest, consumption and allocation passes run on a server that loads nothing; the real-server runs in [TESTING.md](TESTING.md#dev-server-verification) |
| 9 | Physical projection never owns logical truth | MET | [ADR-0011](adr/0011-building-projection.md), [0013](adr/0013-batched-projection-apply.md), [0019](adr/0019-semantic-person-location.md), [0021](adr/0021-work-routine.md), [MATERIALIZATION.md](MATERIALIZATION.md) §Typed observations; the required in-game set — 10 tests as of its last recorded run on 2026-09-26 — covers materialization, home projection, one poll over two buildings and construction in an unloaded chunk |
| 10 | The ordinary build stays modest | MET | `build` runs the correctness suite at Gradle's default heap; the harnesses were moved out *because* they were not ([TESTING.md](TESTING.md#correctness-and-measurement-are-different-tasks)) |
| 11 | Scale and performance harnesses remain separate from the build | MET | `simulation/src/performanceTest` + the `performanceTest` task at 4 GB, no timing threshold; 22 harnesses, ~5 minutes, green, and the audit records the one assertion on that path with no small-form counterpart and why |
| 12 | Schema migration behaviour is documented and tested | MET | 20 schema versions, 19 forward steps, each inventing nothing; [PERSISTENCE.md](PERSISTENCE.md#schema-history); tests in both the core and the codec |
| 13 | Deterministic replay and ordering guarantees stay explicit | MET | [ADR-0010](adr/0010-deterministic-randomness.md); creation-ordered lists and the no-hash-order rule in [AGENTS.md](../AGENTS.md) with a test that exists because it once broke |
| 14 | Foundation modules have clear ownership boundaries | MET | [ADR-0002](adr/0002-module-boundaries.md) enforced by the build; the persistence ownership table in [PERSISTENCE.md](PERSISTENCE.md#who-owns-what); "state is not a system" |
| 15 | The foundation is navigable by a future coding agent | MET | the document hierarchy, the ADR index, and this roadmap with its index entries; the wider knowledge-architecture reorganisation remains deferred ([§12](#12-deferred-by-measurement-or-threshold)) |

**Fifteen met, none open.** Declaring the target scale closed criterion 7 — the measurement was already
recorded, and only the parameter it is judged against was missing. E4.3 closed the two demographic
criteria that were the era's last question: with no rule left that moves a count without an identity,
criteria 1 and 2 are properties of the code rather than of the load path. F5 then re-checked all
fifteen against the finished code and the era's own declared target rather than accepting them from the
slices that earned them, and the era was frozen: see [§10a](#10a-the-roadmap-i-freeze-record).

## 9a. The target-scale contract

Declared by [ADR-0035](adr/0035-demographic-authority.md); recorded here as the era's own parameter,
because three exit criteria and Campaign F's remaining slice are all judged against it. F5 closed that
slice by measuring the finished code against these numbers, and
[§10a](#10a-the-roadmap-i-freeze-record) states what they do and do not guarantee.

| | Value | Why |
| --- | --- | --- |
| **Capacity target** — persistent identities | **1,000,000** living and dead in one world, in a world shaped like the recorded fixture (≈0.84 non-person records per identity) | measured end-to-end by E2, E3, F3 and F4: restore 457–568 ms, a whole in-game day 1,450–1,613 ms, a quiet tick 0.09 µs, a million-identity cohort 383 / 246 ms, capture 3.9–4.5 ms, a flush 4.47 ms |
| **Server-thread stall budget** | **≤ 50 ms** of server-thread work per flush, and **≤ 1%** (600 ms) of the 60 s autosave interval for a whole save's server-thread share | the already-named triggers in [ADR-0031](adr/0031-persistence-scale.md), adopted rather than replaced; at the capacity target the two recorded runs measure 4.47 ms and 5.40 ms, or 9% and 11% of it — and it is a budget on the **prepared** path, not on the synchronous fallback ([§10a](#10a-the-roadmap-i-freeze-record)) |
| **Physical embodiment target** | **none declared.** Zero embodied humans must be a correct and complete world | criteria 8 and 9 are properties of absence; a physical ceiling is a projection policy from the player-interest rule, not a foundation claim |

The contract explicitly does **not** claim a million simultaneously physical or pathfinding humans, a
million identities with unbounded history, or the same figures on weaker hardware. One measured
consequence of declaring it: the prepared candidate's transient encoded document is 1,271 MiB at a
million identities, so that world needs a multi-gigabyte heap even though the world itself retains
~402 MiB. That is F5's input, not a reason to lower the target.

## 10. Current position (2026-09-27)

| | |
| --- | --- |
| **Roadmap** | Roadmap I — Foundation of a Living World (`COMPLETE / FROZEN`; see [§10a](#10a-the-roadmap-i-freeze-record)) |
| **Campaign** | Roadmap I / Campaign F — Engine Scale and Durability (`COMPLETE / FROZEN`) |
| **Slice** | F5 — durability at the era's target scale: `COMPLETE / FROZEN` |
| **Next slice** | **none.** Roadmap I has no open slice. Its successor era is designed and active in [ROADMAP-II.md](ROADMAP-II.md), where the next slice lives |
| **Also open** | nothing. Every campaign is closed and the era's exit gate is fully satisfied ([§9](#9-the-roadmap-i-exit-gate)) |
| **Last checkpoint** | `79bc268` — "Freeze Roadmap I against its own declared target, and say what it does not guarantee." (F5), which froze this era |

**The question E4.1 answered, E4.2 made true, and E4.3 completed:**

> What relationship should remain between `Settlement.population` and universal persistent Persons?

The answer is [ADR-0035](adr/0035-demographic-authority.md): **the living persistent identities are the
population, and the aggregate becomes a derived compatibility count of them.** It was decided on the
audit rather than on preference — six writers, four readers, and not one outcome-deciding rule among the
readers — and the positive gap was settled by the fact that no type, id, name or fact in the model can
refer to one of those humans, so creating identities for them would be fabrication rather than
reconciliation. E4.2 then implemented it without a schema change: the count moved into the commits that
create and kill people, founding stopped handing out a hundred people it had no records for, and the load
reconciles every count from the identities beside it before anything can observe the world.

**The question E4.3 answered:**

> Now that the identities are the population everywhere else, what happens to the one rule that still
> moves a settlement's count without an identity behind it — is the legacy growth step retired, so that
> an unattended world's population is exactly its identities and nothing invents people, or is it
> replaced by an explicit operation that creates identities and records what it knows?

The audit answered it: the step had no remaining legitimate outcome-authoritative role, so it was
**retired**, not replaced. An unattended world's population is now exactly its identities, and growth
would need a demographic policy this era does not authorize — see [§11](#11-what-roadmap-i-does-not-authorize).
The consequence is pinned rather than assumed: `SettlementPopulationAuthorityTest` runs seven identities
through a simulated year and proves the count does not move, `DemographicTransactionTest` proves every
refusal leaves both truths unchanged, and the schema did not move.

**The question F5 answered** was not a design question at all — it was whether the foundation the six
campaigns built is still the foundation the era claimed, measured against the era's own declared target
scale after every one of them landed. It is, and the record of that act is [§10a](#10a-the-roadmap-i-freeze-record).

## 10a. The Roadmap I freeze record

**Status: COMPLETE / FROZEN, as of the checkpoint below.** A roadmap that ends by ceasing to be edited
is indistinguishable from one that was abandoned, so the closing act is recorded rather than implied.
F5 was a *verification and governance* slice: it added no feature, changed no subsystem, cadence, index
or schema, and its whole output is the evidence that the claims already made are still true of the code
the era closes with — plus this record of them, caveats included.

| | |
| --- | --- |
| **Era** | Roadmap I — Foundation of a Living World |
| **Thesis** | Make civilization logically real and independently alive before making it big |
| **Exit gate** | fifteen of fifteen criteria `MET` ([§9](#9-the-roadmap-i-exit-gate)), re-checked at the close rather than assumed from the slices |
| **Closed by** | F5 — durability at the era's target scale: the target-scale claims re-measured and the whole foundation composed, after every campaign had landed |
| **Last stamped checkpoint** | `2cef9e2` (E4.3). This checkpoint's own hash is stamped into [Appendix A](#appendix-a--the-reconstruction-every-checkpoint-by-campaign-and-slice) by the revision *after* it, because a commit cannot contain its own hash |

### The campaigns, finally

| Campaign | Thesis in one line | Slices | Final status |
| --- | --- | --- | --- |
| A — Simulation Kernel and Authority | rules testable without the game, one clock, one writer, a file versioned from the first release | A1–A4 | COMPLETE / FROZEN |
| B — Persistent Humanity | a person is a logical identity, and the entity is one optional projection of them | B1–B6 | COMPLETE / FROZEN |
| C — The Built World | a building is a logical fact whose blocks are optional, bounded, resumable work | C1–C5 | COMPLETE / FROZEN |
| D — A Living Settlement Economy | a settlement can hold, produce, spend and divide an accounted quantity exactly, with nothing loaded | D1–D7 | COMPLETE / FROZEN |
| E — Demographic Truth and Scale | which of two statements about who is present is authoritative, and how identities scale | E1–E3, E4.1–E4.3 | COMPLETE / FROZEN |
| F — Engine Scale and Durability | the file and the measurements are engineering surfaces with the same standing as the model | F1–F5 | COMPLETE / FROZEN |

Each campaign's **frozen surface** is stated beside it in [§5](#5-campaigns), and this table only closes
them: no frozen surface was reopened to reach this freeze, and every slice above arrived as a decision
with a test rather than as a detail.

### The declared target, and what it is a claim about

[§9a](#9a-the-target-scale-contract) declares it and this record does not restate the numbers. Three
things about it are worth repeating, because they are the ways it gets misread:

- It is a claim about **persistent logical identity** — a million `Person` records in one world — and
  about the workloads Roadmap I actually measured. It is **not** a claim about a million simultaneously
  physical, pathfinding or fully-detailed humans, and physical embodiment has no declared target at all:
  a world with zero embodied humans is correct and complete.
- It is a claim about **normal prepared persistence** keeping the authoritative thread inside the 50 ms
  budget: 5.40 ms of request and 994 µs of promotion at the target, 11% of the budget, with the
  preparation itself on a bounded worker ([PERFORMANCE.md](PERFORMANCE.md#the-roadmap-i-freeze-re-run-f5)).
- It is **not** a claim of a ≤ 50 ms synchronous full-file save. The synchronous fallback is a
  different operating mode, costs ≈ 12 s at the target, and exists so that a flush with nothing fresh
  prepared commits the *current* world rather than a stale one. Correctness over latency, chosen
  explicitly, counted on the status line, and stated in
  [PERSISTENCE.md](PERSISTENCE.md#the-two-operating-modes-and-only-one-of-them-is-the-target).

### Measured guarantees

What the era can be held to, each with the evidence that establishes it rather than with a mechanism
that exists. The full list is the fifteen criteria ([§9](#9-the-roadmap-i-exit-gate)); these are the
ones a future era is most likely to lean on:

| Guarantee | Established by |
| --- | --- |
| The logical world is authoritative and correct with nothing loaded | criteria 2, 8; every D-pass and every freeze run on a server that loaded nothing |
| One authoritative human-population model: no time, drift, capacity or shortage moves a count without a `Person` moving with it | criteria 1, 2, 5; `SettlementPopulationAuthorityTest`, `DemographicTransactionTest`, `PopulationReconciliationTest` |
| A whole logical operation is durable all-or-nothing, and a save cannot capture a partially applied one | criterion 6; one compound file, one atomic rename, the crash table in [PERSISTENCE.md](PERSISTENCE.md#what-a-crash-leaves) |
| The authoritative thread's work per flush stays inside its declared budget at the target | criterion 7; the F5 re-run, 5.40 ms + 994 µs against 50 ms |
| An older prepared generation can never become authoritative over a newer committed one | [ADR-0033](adr/0033-prepared-monolithic-persistence.md); four pinned tests in `SimulationPersistenceServiceTest` |
| A failed preparation leaves the previous file valid and does not disable the fallback | `SimulationPersistenceServiceTest`, `CodecSavePreparer` failure cases |
| Bulk identity creation is linear at the target, and invents nothing | criterion 3; the million-identity cohort, 383 / 246 ms |
| The foundation composes: the five production subsystems, thirty days, no drift, and a restart that is invisible | `WorldCompositionTest`; the F5 real-server pass in [TESTING.md](TESTING.md#the-roadmap-i-freeze-pass-on-a-real-server-2026-09-27) |

### Known limitations carried into the freeze

Named here so that a future reader inherits them rather than rediscovering them, and so nobody reads a
frozen contract as a promise it never made:

- **The file is monolithic and every save rewrites all of it.** Write amplification grows with the
  world: one occupation change rewrites a 22.78 MB document at a million identities. Deterministic
  sharding is researched, recommended, and **not implemented**; it is deferred on a recorded trigger
  ([§12](#12-deferred-by-measurement-or-threshold), [ADR-0031](adr/0031-persistence-scale.md)).
- **The background preparation is expensive at the target** — 17.2 s of validation, encode, gzip and
  forced write per generation, on a worker rather than on the server thread. That is the design working;
  it is also why an autosave interval cannot be shortened arbitrarily.
- **The synchronous fallback is very expensive at the target** — ≈ 12 s, one full preparation on the
  calling thread — and it is the price of never committing a stale world. Its frequency is reported, so
  a world living in it is visible.
- **Prepared candidate memory is the binding resource.** A prepared document is a transient 1,271 MiB
  beside a ~402 MiB world at a million identities, which is why the recorded prepared runs need a
  multi-gigabyte heap. Streaming the save instead of building a whole NBT tree is deferred on exactly
  this trigger.
- **`WorldHistory.all()` is still a defensive copy and is the capture's whole non-constant part** —
  3.9 ms of the 4.47 ms request at a million facts. It is the first recorded item that would update
  [ADR-0033](adr/0033-prepared-monolithic-persistence.md), and it was deliberately not optimized here.
- **Person storage is object-heavy at million scale** — ≈ 420 B per identity in the realistic mixture,
  402 MiB retained for a million. Sparse or packed storage is deferred, and ADR-0030 shows the layout is
  not the ontology.
- **One million is a capacity target, not an instruction.** It is not a licence to run every future
  subsystem over all million `Person` records; the era's own finding is that a day scales with
  households, settlement structure and living members, not with identity count, and that "state is not
  a system" is what keeps an ordinary tick free. **Future systems must preserve the multi-rate,
  hierarchical shape** — coarse cadences, derived indexes, batched whole-world commits, and no per-tick
  scan over the population.
- **Physical embodiment scale is intentionally unspecified**, and no loaded chunk, entity or player is
  required for any logical truth.
- **No demographic policy exists.** Nothing is born, dies, ages, migrates or founds people on its own:
  every demographic change is an operator or a future era's deliberate transaction, and a settlement
  founded empty stays empty until someone creates a `Person`.
- **The settlement→`Person` index, a batched founding operation and history paging are all deferred on
  recorded triggers** ([§12](#12-deferred-by-measurement-or-threshold)), not forgotten.

### What the freeze pass attacked

Recorded because a freeze that was never attacked is a preference. Each of these was tried against the
repository's evidence, and each failed to produce a counterexample:

| Attack | Why it fails |
| --- | --- |
| Can a human exist without a `Person`? | The count is a projection of the living identities, its only two writers are the identity commits and the load reconciliation, and a change with no identity behind it is refused rather than clamped. E4.1 also established that the historical unnamed gaps were stale aggregate claims, not people to backfill (`SettlementPopulationAuthorityTest`, `DemographicTransactionTest`). |
| Can population change without a `Person` transition? | No production path moves it: a year of logical days changes nothing, a real server crossed a day boundary with the count unchanged, and the retired daily step is gone from the build. |
| Can an unloaded region stop being real? | No subsystem calls `WorldView` at all; the composed soak runs every production subsystem on a view that throws from both methods. |
| Can physical state overwrite canonical logical truth? | Projection is additive, conflict-preserving and one-way ([ADR-0011](adr/0011-building-projection.md), [0013](adr/0013-batched-projection-apply.md), [0019](adr/0019-semantic-person-location.md)); no writeback path exists. |
| Can persistence publish an older generation over a newer one? | Stamped candidate paths, conditional publication and supersession-by-deletion, each pinned in `SimulationPersistenceServiceTest` ([ADR-0033](adr/0033-prepared-monolithic-persistence.md)). |
| Can `/save-all` return success without the intended durability? | The hook runs inside `ServerLevel.save`, so `saveAllChunks` cannot return before the commit; observed on a real server with `1 promoted, 0 prepared on the flushing thread, 0 failed`. |
| Can ordinary preparation stall the server thread past the budget? | It runs on a bounded worker, and the authoritative thread's share is the capture: 5.40 ms at the declared target against 50 ms. |
| Can a million identities introduce an unmeasured quadratic ordinary path? | The measured ordinary paths at the target are a 0.09 µs quiet tick, a 1,059.8 ms day boundary and a 4.47 ms capture; the two quadratic shapes that exist are named, measured and deferred rather than hidden ([§12](#12-deferred-by-measurement-or-threshold)). |
| Can an old schema fabricate history? | Migrations stamp a version and carry the payload forward; every step invents nothing, and the load-time population reconciliation recomputes a derived value rather than recording an event (`SimulationDataMigrationsTest`, `PopulationReconciliationTest`). |
| Can a failed transaction partially become canonical? | Each demographic transaction publishes by replacing whole immutable snapshots in one commit, and the refusal tests assert that creation, cohort, birth and death each leave both truths exactly as they were. |
| Do the documents claim more than the evidence establishes? | The freeze re-read every claim in this file, [PERFORMANCE.md](PERFORMANCE.md), [PERSISTENCE.md](PERSISTENCE.md) and [TESTING.md](TESTING.md) against the measurement or test behind it, corrected the ones that had drifted (the criterion 5 caveat, the retired growth step's surviving mentions, `ResourceAccountingTest`'s stale test name) and stated the two operating modes and the documented limits rather than leaving them to be inferred. |

### The reopening rule, restated for this era

**Roadmap I is closed by default.** A frozen campaign or slice reopens only on concrete evidence of one
of the five conditions in [§8](#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) — a correctness
defect, a broken invariant, a scalability failure against an applicable declared contract, a
persistence or migration failure, or a later subsystem proving the abstraction insufficient. A cleaner
looking design is not evidence. Any reopening must name the affected campaign and slice, the evidence,
the smallest change that resolves it, and what re-verification it owes.

This applies to the era as a whole as well, and a future era inherits the corresponding permissions: it
may build *around* the frozen surfaces freely, may depend on their published meanings, and may not
bypass them — an adapter may not write canonical state, a worker may not own truth, a projection may not
write back over a logical record, and a new persistence mechanism must reuse the capture → prepare →
commit boundary rather than inventing a parallel one.

### The final checkpoint, and what happens next

**Roadmap II — Living Civilization — is NOT YET DESIGNED and NOT AUTHORIZED.** Its destination is
sketched in [§14](#14-roadmap-ii) and nothing else about it is decided: not its sequence, not its
slices, not its gate. Designing it here would be exactly the "solve tomorrow's bottleneck" mistake
[§7](#7-the-central-laws-of-roadmap-i) law 17 forbids, and it would be designed against assumptions
this era's evidence has not tested. Its first input is whatever the evidence of a living world demands.

**The next governance step after this freeze is to design Roadmap II**, and the first thing that
design owes is a reading of this record's known limitations rather than a feature list.

> **Status of the paragraph above: superseded, as a statement about the world; preserved, as part of
> this record.** At the moment this era was frozen, Roadmap II was not designed. It was designed at the
> checkpoint that followed — as a separate document, in a separate act, with the limitations above as
> its first input exactly as this record asked. That design is [ROADMAP-II.md](ROADMAP-II.md), and the
> prediction above is left standing because it is what the freeze asserted, not because it is still
> true.

## 11. What Roadmap I does not authorize

Roadmap I builds a foundation for the world the project wants. It does **not** authorize the world
itself, and a long-term vision is not a plan. Everything below is:

> **NOT AUTHORIZED BY ROADMAP I ABSENT EVIDENCE.**

That is not "never" and it is not "no". It means: a future era may adopt any of it, and the adoption
must arrive with its own era, its own evidence and its own gate — not as a side effect of this one.

Deep fertility · disease · nutrition and health consequences · mortality cadence · migration ·
regional trade · markets · currency · taxation · states and politics · diplomacy · warfare · knowledge
propagation · culture · technology diffusion · animals and ecology · a grounded Minecraft mythos
replacement · a custom NPC runtime · custom navigation · custom rendering · supernatural systems · a
standalone game engine.

Two repo-specific items sit in the same class, because they are *named* and therefore tempting:

- **Food / Subsistence V1** — the consequence of running out (what a shortage does to a person, a
  household or a settlement's growth). Named in
  [ADR-0022](adr/0022-resource-ledger.md) and [0023](adr/0023-food-production.md) as the successor to
  Campaign D. It reopens D5–D7 if it is built, and it depends on E4 for how many people a settlement
  actually has.
- **The MATERIALIZATION north star** — abstract caravans and armies, progressive world projection,
  typed deltas instead of whole-record writeback beyond what V1 does. Recorded as constraints in
  [MATERIALIZATION.md](MATERIALIZATION.md) so a first projection could not make them impossible; not
  authorized as work.

## 12. Deferred by measurement or threshold

Distinct from §11: these are *recommended*, with a named trigger, and they arrive when the trigger
fires rather than when someone finds them attractive.

| Deferred thing | Trigger that starts it | Where it is recorded |
| --- | --- | --- |
| Deterministic sharding of persistence | a 50 ms server-thread stall, or a whole save exceeding 1% of the autosave interval — at the pre-prepared contract, ≈11,600 and ≈270,000 identities | [ADR-0031](adr/0031-persistence-scale.md), [0033](adr/0033-prepared-monolithic-persistence.md) |
| Sparse rather than universal detail on an identity | compaction measured against the identity fixture — **now triggered in principle**: E4.1 chose universal identity (E4.2/E4.3) | [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md), [0035](adr/0035-demographic-authority.md) |
| A settlement-to-person index | a real **per-day** whole-world demographic pass, or a second feature needing the same query — E4.2's one-pass-at-load transition and E4.3's removal of the only per-day demographic pass both **do not** fire it | [ADR-0029](adr/0029-demographic-coverage.md), [0030](adr/0030-identity-scale-and-demographic-authority.md), [0035](adr/0035-demographic-authority.md) |
| Streaming the save instead of building a whole NBT tree: `CodecSavePreparer` currently assembles the document, encodes it to a `CompoundTag` and then compresses it | a world at or near the declared capacity target. **Already true** at a million identities, where one prepared document is a transient **1,271 MiB** beside a ~402 MiB world, which is why the recorded prepared runs needed a 6 GB heap | [PERFORMANCE.md](PERFORMANCE.md#the-server-thread-stall-and-what-removing-it-costs), [ADR-0035](adr/0035-demographic-authority.md) §Roadmap I's target-scale contract |
| A batched founding or household operation | a real bulk caller — founding and household creation are quadratic by the same copy-on-write shape as identity creation was | [README.md §Open decisions](../README.md#open-decisions), [PERFORMANCE.md](PERFORMANCE.md) |
| A cheaper history read: `WorldHistory.all()` handing out the live immutable list instead of a defensive copy | the server-thread capture being the binding cost at the era's declared target scale — the copy is already measured at 3.9 ms of a 4.47 ms capture at a million facts, and it is the first recorded item that would update ADR-0033 | [PERFORMANCE.md](PERFORMANCE.md#what-the-production-path-costs-capture-included), [ADR-0033](adr/0033-prepared-monolithic-persistence.md) |
| History paging or an index | a caller that needs history read in parts — the file's history is not a measured problem today | [README.md §Open decisions](../README.md#open-decisions) |
| A second RNG consumer or stream | a second random behaviour that must be persisted and reproducible | [ADR-0010](adr/0010-deterministic-randomness.md) |
| The knowledge-architecture reorganisation | **its own era has arrived — the trigger has fired.** Authorized as a bounded documentation checkpoint, `Roadmap II / Campaign A / A0`, with its purpose and boundary stated there | [ROADMAP-II.md §12](ROADMAP-II.md#12-repository-knowledge-architecture-v1), [§2](#2-what-this-document-is-and-what-it-is-not) |

## 13. Open decisions tracked elsewhere

This roadmap does not duplicate the granular lists. For the itemized undecided work — location states,
what a routine or an occupation becomes, capacity's real cause, settlement deletion and the id
high-water mark, `WorldPosition`'s extent, licence, package namespace and porting policy — read
[README.md §Open decisions](../README.md#open-decisions) and
[SIMULATION.md §Open questions](SIMULATION.md#open-questions). Their relationship to this era is one
line each: **an open decision becomes roadmap work only when it gates an exit criterion, or when a
campaign is opened for it.**

## 14. Roadmap II

**Roadmap II — Living Civilization — is designed, authorized and `ACTIVE`, and it lives in
[ROADMAP-II.md](ROADMAP-II.md), which is now the canonical source of truth for it.** Its destination is
a world where the population Roadmap I made logically real *does* something: households form and split,
people grow, age and are born into families without an operator, shortages have consequences, and
settlements interact — still with Minecraft as one projection of that world rather than its owner.

Its campaign lettering resets to A, so `Roadmap II / Campaign A` is a different thing from
`Roadmap I / Campaign A`. Nothing about its sequence, slices, ownership or exit gate is specified in
*this* file: those question an era this one does not govern, and this era's record is closed.

Two things this file does owe the successor, and both are honoured there rather than restated here:
this era's **known limitations** are its design constraints, and this era's **reopening rule** is the
only route by which it may be revisited ([§8](#8-freeze-and-the-only-reasons-a-frozen-surface-reopens)).

## 15. What would falsify this roadmap

Recorded so that a later reader can check whether this document was right rather than merely
confident:

- **A real demographic caller that needs detail on a cohort member** — an age, a sex, a household —
  would change the draft's shape and reopen E3. That would not falsify the roadmap; it would prove the
  reopening law was needed.
- **A decided target scale that sharding cannot reach** would move F5 from deferred to blocking, and
  would make criterion 7 the era's last question instead of E4. The target was declared against the
  *stall* budget and sharding is not required to meet it; what the declaration did move is the
  prepared candidate's memory cost, which fires F5's newly recorded trigger at the target itself.
- **Evidence that the aggregate must stay authoritative** (because the vision needs unrepresented
  people as a real thing) would make E4 a different decision than the one this document anticipates,
  and would turn criterion 2 into a policy question rather than a completeness question.
- **A whole-world workload the frozen shapes cannot express** — a genuine second caller — would reopen
  a campaign above E, which is the case this roadmap's campaign order explicitly allows.

## Appendix A — the reconstruction: every checkpoint, by campaign and slice

The evidence chain, in the order the checkpoints landed. This table *is* the reconstruction: if a
slice's claim and this table disagree, the table is the record and the claim is a bug.

| # | Commit | Delivered | Campaign / slice |
| ---: | --- | --- | --- |
| 1 | `1e542b5` | The Minecraft-free kernel, versioned persistence, settlements, history, population | A1 |
| 2 | `121fee9` | The gamemaster-gated operator surface, with one writer | A2 |
| 3 | `ac942ce` | Subsistence capacity bounds population | A3 |
| 4 | `fca9bb1` | `SimulationRandom` and seeded subsistence drift | A3 |
| 5 | `d2ef981` | The document hierarchy and the current/north-star/research labels | A4 |
| 6 | `be9fccd` | Sparse scheduling kept earned rather than categorically rejected | A4 |
| 7 | `d379e08` | A persistent logical person with fenced projection | B1 |
| 8 | `8f44ccb` | Person projection automated from player interest | B2 |
| 9 | `faca1bb` | The physical death observation, fenced to the exact epoch | B2 |
| 10 | `b01cf22` | A building declared before it has blocks; bounded projection | C1 |
| 11 | `1eb3824` | Construction finished on simulated time alone | C2 |
| 12 | `abd3117` | One projection poll decides every building and commits once | C3 |
| 13 | `d681dac` | Household membership and residence, persisted independently of the world | B3 |
| 14 | `06593c7` | Parentage and one spouse, canonically oriented | B3 |
| 15 | `5019275` | A stored birth tick with a derived age | B4 |
| 16 | `b563d41` | Birth as one transaction over person, parents, household and fact | B4 |
| 17 | `1844c05` | The birth path's single person rebuild | B4 |
| 18 | `1d8bd0d` | Logical death: one terminal state, two authorities | B5 |
| 19 | `5e3237f` | One closed semantic location per person | B6 |
| 20 | `90467d9` | One occupation, and labor derived from people | C4 |
| 21 | `837ec81` | Every placement refused for a dead person, including their current one | B6 |
| 22 | `c59b0fb` | The daily routine, derived from the clock | C5 |
| 23 | `d8871f3` | The resource ledger | D1 |
| 24 | `592aadd` | The daily harvest from capacity and living labor | D2 |
| 25 | `e6a452e` | Household consumption, and a checked production-before-consumption order | D3 |
| 26 | `c24ea87` | Proportional allocation with a stated tie-break | D4 |
| 27 | `45abca2` | Household food-security memory | D5 |
| 28 | `42e75cc` | The measurement harnesses moved off the build path | F1 |
| 29 | `565d954` | The harness assertions audited against the build path | F1 |
| 30 | `8696ebe` | Cumulative shortage episodes | D6 |
| 31 | `854cc9e` | The settlement food-stress view | D7 |
| 32 | `5b951da` | Demographic coverage, unreconciled | E1 |
| 33 | `3d391ee` | What an identity costs, and the authority fork | E2 |
| 34 | `1c7a683` | What a save rewrites, and the durability contract | F2 |
| 35 | `e32926d` | Whether the save stall can leave the server thread | F3 |
| 36 | `3cd1c35` | Prepared monolithic persistence | F4 |
| 37 | `c60d355` | Cohort identity creation | E3 |
| 38 | `0b8ca76` | Roadmap I itself, reconstructed from the record | — (documentation only) |
| 39 | `aaba705` | The population authority transition | E4.2 |
| 40 | `2cef9e2` | Demographic authority hardening and the Campaign E freeze | E4.3 |
| 41 | `79bc268` | The Roadmap I freeze: the foundation composed, the target re-measured, and the era closed | F5 |

Row 38 added **this document**, which is documentation only: no production behaviour, no schema, no
command and no test. A checkpoint whose work is a decision or an audit rather than a mechanism may have no
row of its own — E4.1 is one — and is then recorded in its ADR
([ADR-0035](adr/0035-demographic-authority.md)) with the slice table above and
[§10](#10-current-position-2026-09-27) saying where the era stands. A missing row is a reason to look in
the ADR, not evidence that nothing happened.

**The appendix trails by one checkpoint, and row 41 was the last row it had to stamp.** A row carries
its commit's hash, and a commit's hash cannot be written into a file that commit contains — so the row
for a checkpoint is stamped by the revision that follows it, exactly as row 40 was stamped by the
revision after it. Row 41 named F5, the checkpoint that froze this era, and the Roadmap II authoring
revision — the one that wrote [ROADMAP-II.md](ROADMAP-II.md) — is the revision that stamped it.

**The table is therefore complete, and it ends where this era does.** Roadmap I has no open slice and
there is no row 42 to anticipate: later checkpoints belong to Roadmap II and are recorded in
[its checkpoint ledger](ROADMAP-II.md#appendix-c--checkpoints-in-this-era), which starts at the
checkpoint that designed that era.

## Appendix B — what each campaign owns, in one line

| Campaign | Owns | Frozen surface |
| --- | --- | --- |
| A / Simulation Kernel and Authority | The module boundary, the clock, the schema commitment, the cadence model, the single writer | Everything a later campaign cannot change without an ADR |
| B / Persistent Humanity | Identity, liveness, kinship, birth, location, projection epochs | What a `Person` *is* |
| C / The Built World | Logical buildings, bounded construction and projection, occupation, routine | That physical work is optional, bounded and never authoritative |
| D / A Living Settlement Economy | The ledger, harvest, demand, allocation, food-security memory and views | What a settlement *holds* and what follows from holding it (nothing, yet) |
| E / Demographic Truth and Scale | Which count is authoritative, and how identities are created at scale | The cohort commit; the coverage view's refusal to reconcile |
| F / Engine Scale and Durability | Measurement infrastructure, the durability contract, the prepared save, the next format | Who owns each persistence stage, and the measured triggers |

---

*Era vocabulary, freeze law, exit gate and non-authorization are the parts of this document that
later eras must respect. Everything else in it is a reconstruction, and a reconstruction can be
corrected by evidence — but not by preference.*
