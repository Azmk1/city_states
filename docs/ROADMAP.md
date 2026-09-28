# Roadmap I — Foundation of a Living World

**Status: ACTIVE.** Thirteen of the fifteen exit-gate criteria are met and two are not, so this era
may not freeze ([§9](#9-the-roadmap-i-exit-gate)). The current position is
[Roadmap I / Campaign E](#campaign-e--demographic-truth-and-scale): E4.1 and E4.2 are complete,
**E4.3 is open**, and the next architectural question is at
[§10](#10-current-position-2026-09-27). The era's **target scale is now declared**
([§9](#9-the-roadmap-i-exit-gate)): a million persistent identities, a 50 ms flush budget, and no
physical-embodiment target.

This file is the canonical source of truth for **roadmap eras**. It records what the era exists to
solve, which campaigns compose it, what is already frozen, what is current, what remains before it may
close, and what it does not authorize. Everything else in `docs/` describes the system; this describes
the *order the system is being built in* and the *gate it has to pass to be called finished*.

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

Six campaigns below are the evidence that it can. The exit gate is the evidence that has not arrived
yet.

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

**Status: ACTIVE — this is the current campaign.** *Thesis:* the model carries two statements about who
is present, and it must be able to say which one is authoritative without inventing history to make
them agree. E1–E3 made the disagreement visible, measured what an identity costs, and built the one
mechanism a demographic model will need. E4.1 decided which statement is authoritative, E4.2 made that
true in the model, and one rule — the growth step — is left as the slice that has to decide the
foundation's demographic policy.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| E1 — Two counts, made visible | `DemographicCoverage`: aggregate population beside living and dead identities, household coverage from the households' own member lists, and a signed `representationGap` that is never clamped and never reconciled | [ADR-0029](adr/0029-demographic-coverage.md); `5b951da` | COMPLETE / FROZEN |
| E2 — What an identity costs | Measured footprint, per-tick cost, daily cost, create-versus-restore cost and persistence cost at 10k/100k/1M, and the authority fork they decide | [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md); `3d391ee` | COMPLETE (research; its recommendation is not implemented) |
| E3 — Identities at scale, now rather than later | `createPeople` / `Persons.createCohort`: one commit for a cohort, identities allocated in request order, all-or-none, and no invented history | [ADR-0034](adr/0034-cohort-identity-creation.md); `c60d355` | COMPLETE / FROZEN |
| E4.1 — Demographic authority R&D | The audit of who reads and writes `Settlement.population` (six writers, four readers, and no outcome-deciding rule among them); the three conservation cases; models A, B and C compared; **Model A decided** — the living identities are the population and the aggregate becomes a derived count; the positive-gap distinction (creating identities for the 164 is fabrication, because no type, id or fact can refer to one); the load-time transition design that is deliberately not a migration; the era's declared target scale; and the E4.2 contract | [ADR-0035](adr/0035-demographic-authority.md); `SettlementPopulationAuthorityTest` | COMPLETE (research and decision) |
| E4.2 — The authority transition | **The identities are the population in code.** `WorldSimulation.livingPopulationOf` is the authoritative query; cohort, `createPerson`, birth, logical death and the fenced physical-death handoff each move the settlement's count in the same commit; founding holds nobody (`population` reads 0); and `new WorldSimulation(...)` reconciles every count against its living identities before anything can observe the world, reporting each correction by settlement with both numbers — logged at startup and printed by `citystates status`. No schema change, no migration step, nothing created or deleted, idempotent, and one pass at load measured at 14.9–23.2 ns per identity (21 ns at the million-identity target) with the settlement side flat at ~1.6 kB per settlement touched | [ADR-0035](adr/0035-demographic-authority.md) §E4.2 as built; `PopulationReconciliationTest`, `DemographicTransactionTest`, `SettlementPopulationAuthorityTest`; [PERFORMANCE.md](PERFORMANCE.md#the-load-time-population-reconciliation) | COMPLETE |
| E4.3 — The growth rule's fate | **Nothing yet, and compulsory — this is the next slice.** `PopulationSubsystem`'s ±1 step is the one remaining rule that moves the count with no identity behind it, so it is either retired — an unattended world's population is exactly its identities, and nothing invents people — or replaced by an explicit operation that creates identities and records what it knows, which is a demographic policy with its own ADR. It is now the *only* such writer: E4.2 closed every other divergence path, and a real save was observed being corrected in both directions | [ADR-0035](adr/0035-demographic-authority.md) §Falsification pass, item 7; `DemographicTransactionTest`; [TESTING.md](TESTING.md#the-population-reconciliation-on-a-real-server-2026-09-27) | NOT BEGUN — the era's current slice |

**Not frozen, and deliberately so.** E4.3 is the era's remaining question and it gates two exit
criteria; the campaign may not close while the growth step can still move the count on its own.

### Campaign F — Engine Scale and Durability

**Status: ACTIVE.** *Thesis:* the file and the measurements are engineering surfaces with the same
standing as the model. A save that stalls the server thread, a benchmark that lives on the correctness
path, or a format nobody has costed at scale is a foundation defect — and this campaign is where each
was measured before it was fixed, and where the next one is named before it is needed.

| Slice | Delivered | Evidence | Status |
| --- | --- | --- | --- |
| F1 — Measurement off the build path | A `performanceTest` source set and task with its own heap, and an audit proving no correctness invariant lived only in a harness | `42e75cc`, `565d954`; [TESTING.md](TESTING.md#the-harnesses-assertions-audited) | COMPLETE / FROZEN |
| F2 — The durability contract, stated | What a save actually rewrites, what changed per interval, the crash table, and the measured thresholds at which the whole-file format stops being acceptable | [ADR-0031](adr/0031-persistence-scale.md); `1c7a683` | COMPLETE (research; its successor format is not implemented) |
| F3 — Can the stall leave the server thread? | A frozen generation, a bounded worker and an atomic-rename commit, measured before being adopted | [ADR-0032](adr/0032-save-stall.md); `e32926d` | COMPLETE |
| F4 — Prepared monolithic persistence | The production pipeline: capture on the server thread, preparation on one bounded worker, promotion at the flush, synchronous fallback when nothing fresh exists, and one owner per stage | [ADR-0033](adr/0033-prepared-monolithic-persistence.md); `3cd1c35`; [PERSISTENCE.md](PERSISTENCE.md#the-durability-contract) | COMPLETE |
| F5 — Durability at the era's target scale | **Nothing yet.** Deterministic sharding is recommended and deferred by a named threshold, and the era's target scale is now declared ([§9a](#9a-the-target-scale-contract)), which is the parameter the threshold was missing | [ADR-0031](adr/0031-persistence-scale.md) §What bounded shards cost and buy | NOT BEGUN — DEFERRED BY THRESHOLD |

## 6. Chronology: why the campaigns are not a queue

The intended order is A → B → C → D → E → F, and **the record shows it was not followed literally**:

```
A1 A2 A3 A4   B1 B2   C1 C2 C3   B3 B4 B5 B6   C4 C5   D1 D2 D3 D4 (F1) D5 D6 D7   E1 E2 (F2) (F3) (F4) E3 E4.1 E4.2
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
| 1 | One authoritative human-population model exists | **NOT MET** | The model is decided *and implemented*: the living identities are the population, the count is a projection of them, and every operation that creates or kills a person moves it ([ADR-0035](adr/0035-demographic-authority.md)). What remains is one writer: the legacy daily `population` step still moves the count with no identity behind it, so a running world can disagree with its own records until the next load recomputes it. Everything else that could diverge has been closed, and a real save was observed being corrected **in both directions**. **Blocking: E4.3, and nothing else.** |
| 2 | Every persistent human has stable logical identity | **NOT MET — blocked by the same rule** | Identity rules are proven and scalable (E3), and a *file* can no longer assert humans without identities: a load recomputes every count, verified on a real save whose four settlements disagreed by +164, +84, +102 and −6 ([TESTING.md](TESTING.md#the-population-reconciliation-on-a-real-server-2026-09-27)). The running case is not closed, because between loads the growth step can still claim people no record stands behind. **Blocking: E4.3.** |
| 3 | Bulk identity creation is scalable | MET | 1,000,000 identities in one commit, 383 / 246 ms in two runs, per-identity cost flat as the world grows; correctness and harness assertions; real-server cohort ([ADR-0034](adr/0034-cohort-identity-creation.md)) |
| 4 | Birth, death and history semantics remain truthful | MET | [ADR-0006](adr/0006-world-history.md), [0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md), [0018](adr/0018-logical-death.md), [0034](adr/0034-cohort-identity-creation.md); a cohort-created identity cannot carry a birth fact |
| 5 | Demographic representation cannot **silently** diverge | MET | Two mechanisms, and neither is silent. Every operation that creates or kills a person moves the settlement's count in the same commit, so the count cannot drift from the identities unnoticed; and any count that is stale anyway — written by an older build, or moved by the reserved legacy step — is recomputed from the identities at the next load and reported per settlement, with both numbers, at startup and in `/citystates status` ([ADR-0035](adr/0035-demographic-authority.md), [ADR-0029](adr/0029-demographic-coverage.md)). What this criterion deliberately does **not** claim is that the two can never differ at all: the legacy step can still move the count between loads, which is criterion 1's open half and E4.3's question |
| 6 | Persistence preserves whole logical operations | MET | one compound file, one atomic rename, all-or-nothing reload tests including a birth and a day boundary; crash table in [PERSISTENCE.md](PERSISTENCE.md); prepared path is byte-compatible ([ADR-0033](adr/0033-prepared-monolithic-persistence.md)) |
| 7 | Persistence creates no unacceptable server-thread stall **at the era's target scale** | **MET** | The target is declared ([§9a](#9a-the-target-scale-contract)): 1,000,000 persistent identities, a 50 ms server-thread flush budget. Measured at the target: 4.47 ms per flush (capture + handoff), 1.03 ms per promotion, write amplification off the thread by construction — 9% of the budget ([ADR-0035](adr/0035-demographic-authority.md), [0033](adr/0033-prepared-monolithic-persistence.md)). The one server-thread path that scales is the synchronous fallback, 10.9 s at the target, a degraded path whose frequency `/citystates status` reports rather than assumes away. Sharding stays deferred by its named trigger |
| 8 | The simulation is correct with no chunks or entities present | MET | `WorldView` is collection-free and never loads; the harvest, consumption and allocation passes run on a server that loads nothing; the real-server runs in [TESTING.md](TESTING.md#dev-server-verification) |
| 9 | Physical projection never owns logical truth | MET | [ADR-0011](adr/0011-building-projection.md), [0013](adr/0013-batched-projection-apply.md), [0019](adr/0019-semantic-person-location.md), [0021](adr/0021-work-routine.md), [MATERIALIZATION.md](MATERIALIZATION.md) §Typed observations; the required in-game set — 10 tests as of its last recorded run on 2026-09-26 — covers materialization, home projection, one poll over two buildings and construction in an unloaded chunk |
| 10 | The ordinary build stays modest | MET | `build` runs the correctness suite at Gradle's default heap; the harnesses were moved out *because* they were not ([TESTING.md](TESTING.md#correctness-and-measurement-are-different-tasks)) |
| 11 | Scale and performance harnesses remain separate from the build | MET | `simulation/src/performanceTest` + the `performanceTest` task at 4 GB, no timing threshold; 22 harnesses, ~5 minutes, green, and the audit records the one assertion on that path with no small-form counterpart and why |
| 12 | Schema migration behaviour is documented and tested | MET | 20 schema versions, 19 forward steps, each inventing nothing; [PERSISTENCE.md](PERSISTENCE.md#schema-history); tests in both the core and the codec |
| 13 | Deterministic replay and ordering guarantees stay explicit | MET | [ADR-0010](adr/0010-deterministic-randomness.md); creation-ordered lists and the no-hash-order rule in [AGENTS.md](../AGENTS.md) with a test that exists because it once broke |
| 14 | Foundation modules have clear ownership boundaries | MET | [ADR-0002](adr/0002-module-boundaries.md) enforced by the build; the persistence ownership table in [PERSISTENCE.md](PERSISTENCE.md#who-owns-what); "state is not a system" |
| 15 | The foundation is navigable by a future coding agent | MET | the document hierarchy, the ADR index, and this roadmap with its index entries; the wider knowledge-architecture reorganisation remains deferred ([§12](#12-deferred-by-measurement-or-threshold)) |

**Thirteen met, two open.** Declaring the target scale is what closed criterion 7 — the measurement was
already recorded, and only the parameter it is judged against was missing. The two open criteria are now
one question at two depths: E4.2 made the identities authoritative and closed every divergence path but
one, and E4.3 has to decide what happens to the legacy growth rule that can still move the count without
them. The era may not freeze, and it is closer than the count suggests: one slice, one rule, one
behavioural consequence.

## 9a. The target-scale contract

Declared by [ADR-0035](adr/0035-demographic-authority.md); recorded here as the era's own parameter,
because three exit criteria and Campaign F's remaining slice are all judged against it.

| | Value | Why |
| --- | --- | --- |
| **Capacity target** — persistent identities | **1,000,000** living and dead in one world, in a world shaped like the recorded fixture (≈0.84 non-person records per identity) | measured end-to-end by E2, E3, F3 and F4: restore 457–568 ms, a whole in-game day 1,450–1,613 ms, a quiet tick 0.09 µs, a million-identity cohort 383 / 246 ms, capture 3.9–4.5 ms, a flush 4.47 ms |
| **Server-thread stall budget** | **≤ 50 ms** of server-thread work per flush, and **≤ 1%** (600 ms) of the 60 s autosave interval for a whole save's server-thread share | the already-named triggers in [ADR-0031](adr/0031-persistence-scale.md), adopted rather than replaced; at the capacity target the measured figure is 4.47 ms, or 9% of the budget |
| **Physical embodiment target** | **none declared.** Zero embodied humans must be a correct and complete world | criteria 8 and 9 are properties of absence; a physical ceiling is a projection policy from the player-interest rule, not a foundation claim |

The contract explicitly does **not** claim a million simultaneously physical or pathfinding humans, a
million identities with unbounded history, or the same figures on weaker hardware. One measured
consequence of declaring it: the prepared candidate's transient encoded document is 1,271 MiB at a
million identities, so that world needs a multi-gigabyte heap even though the world itself retains
~402 MiB. That is F5's input, not a reason to lower the target.

## 10. Current position (2026-09-27)

| | |
| --- | --- |
| **Roadmap** | Roadmap I — Foundation of a Living World (`ACTIVE`) |
| **Campaign** | Roadmap I / Campaign E — Demographic Truth and Scale (`ACTIVE`) |
| **Slice** | E4.2 — the authority transition: `COMPLETE` |
| **Next slice** | E4.3 — the growth rule's fate: `NOT BEGUN`, and compulsory |
| **Also open** | Roadmap I / Campaign F, slice F5 — durability at the era's target scale: `NOT BEGUN`, deferred by threshold, its declared target now in [§9a](#9a-the-target-scale-contract) |
| **Last checkpoint** | `c455adf` — "Decide who is authoritative for population, and write the transition as a contract.", with this checkpoint's transition, tests, measurement and real-server record uncommitted at the time of writing |

**The question E4.1 answered, and E4.2 has now made true:**

> What relationship should remain between `Settlement.population` and universal persistent Persons?

The answer is [ADR-0035](adr/0035-demographic-authority.md): **the living persistent identities are the
population, and the aggregate becomes a derived compatibility count of them.** It was decided on the
audit rather than on preference — six writers, four readers, and not one outcome-deciding rule among the
readers — and the positive gap was settled by the fact that no type, id, name or fact in the model can
refer to one of those humans, so creating identities for them would be fabrication rather than
reconciliation. E4.2 then implemented it without a schema change: the count moved into the commits that
create and kill people, founding stopped handing out a hundred people it had no records for, and the load
reconciles every count from the identities beside it before anything can observe the world.

**The exact next architectural question, and it is E4.3's:**

> Now that the identities are the population everywhere else, what happens to the one rule that still
> moves a settlement's count without an identity behind it — is the legacy growth step retired, so that
> an unattended world's population is exactly its identities and nothing invents people, or is it
> replaced by an explicit operation that creates identities and records what it knows?

That is a demographic policy rather than a mechanism, and a policy needs its own ADR — see
[§11](#11-what-roadmap-i-does-not-authorize). Its consequence is already visible and measurable in
`DemographicTransactionTest`, which asserts the step's behaviour today so that removing it is a decision
with a failing test to update rather than a quiet deletion.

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
| A settlement-to-person index | a real **per-day** whole-world demographic pass, or a second feature needing the same query — E4.2's one-pass-at-load transition does **not** fire it | [ADR-0029](adr/0029-demographic-coverage.md), [0030](adr/0030-identity-scale-and-demographic-authority.md), [0035](adr/0035-demographic-authority.md) |
| Streaming the save instead of building a whole NBT tree: `CodecSavePreparer` currently assembles the document, encodes it to a `CompoundTag` and then compresses it | a world at or near the declared capacity target. **Already true** at a million identities, where one prepared document is a transient **1,271 MiB** beside a ~402 MiB world, which is why the recorded prepared runs needed a 6 GB heap | [PERFORMANCE.md](PERFORMANCE.md#the-server-thread-stall-and-what-removing-it-costs), [ADR-0035](adr/0035-demographic-authority.md) §Roadmap I's target-scale contract |
| A batched founding or household operation | a real bulk caller — founding and household creation are quadratic by the same copy-on-write shape as identity creation was | [README.md §Open decisions](../README.md#open-decisions), [PERFORMANCE.md](PERFORMANCE.md) |
| A cheaper history read: `WorldHistory.all()` handing out the live immutable list instead of a defensive copy | the server-thread capture being the binding cost at the era's declared target scale — the copy is already measured at 3.9 ms of a 4.47 ms capture at a million facts, and it is the first recorded item that would update ADR-0033 | [PERFORMANCE.md](PERFORMANCE.md#what-the-production-path-costs-capture-included), [ADR-0033](adr/0033-prepared-monolithic-persistence.md) |
| History paging or an index | a caller that needs history read in parts — the file's history is not a measured problem today | [README.md §Open decisions](../README.md#open-decisions) |
| A second RNG consumer or stream | a second random behaviour that must be persisted and reproducible | [ADR-0010](adr/0010-deterministic-randomness.md) |
| The knowledge-architecture reorganisation | its own era; this document adds only the roadmap pointer and index entries | [§2](#2-what-this-document-is-and-what-it-is-not) |

## 13. Open decisions tracked elsewhere

This roadmap does not duplicate the granular lists. For the itemized undecided work — location states,
what a routine or an occupation becomes, capacity's real cause, settlement deletion and the id
high-water mark, `WorldPosition`'s extent, licence, package namespace and porting policy — read
[README.md §Open decisions](../README.md#open-decisions) and
[SIMULATION.md §Open questions](SIMULATION.md#open-questions). Their relationship to this era is one
line each: **an open decision becomes roadmap work only when it gates an exit criterion, or when a
campaign is opened for it.**

## 14. Roadmap II

**Roadmap II — Living Civilization.** Its destination is a world where the population Roadmap I made
logically real *does* something: households form and split, people grow, age and are born into families
without an operator, shortages have consequences, and settlements interact — still with Minecraft as one
projection of that world rather than its owner.

Its campaign lettering resets to A when it begins, so `Roadmap II / Campaign A` is a different thing
from `Roadmap I / Campaign A`. Its sequence, APIs, slices and gate are **not** specified here: Roadmap
II is designed after Roadmap I's closing evidence exists, and designing it now would be exactly the
"tomorrow's bottleneck" mistake the laws forbid. The most likely first input to it is whatever E4
decides.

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
| 39 | *(stamped by the next appendix revision)* | The population authority transition | E4.2 |

Row 38 added **this document**, which is documentation only: no production behaviour, no schema, no
command and no test. A checkpoint whose work is a decision or an audit rather than a mechanism may have no
row of its own — E4.1 is one — and is then recorded in its ADR
([ADR-0035](adr/0035-demographic-authority.md)) with the slice table above and
[§10](#10-current-position-2026-09-27) saying where the era stands. A missing row is a reason to look in
the ADR, not evidence that nothing happened.

**The appendix trails by one checkpoint, and row 39 is why it has to.** A row carries its commit's hash,
and a commit's hash cannot be written into a file that commit contains — so the row for a checkpoint is
stamped by the revision that follows it, exactly as row 38 was stamped by the revision after it. Row 39
therefore names E4.2 and will carry its hash from the next documentation change onward. A reader looking
for this checkpoint's hash before then finds it in the repository's history, not here.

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
