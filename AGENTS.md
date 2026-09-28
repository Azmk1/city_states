# AGENTS.md

Hard rules for coding agents working in this repository. These are the ones that are true **now**
and can be checked. For the reasoning behind them, and for what is explicitly *not* settled yet,
read the documents below rather than guessing.

| | |
| --- | --- |
| Which era we are in, what is current, what is authorized | [docs/ROADMAP-II.md](docs/ROADMAP-II.md) — the active era. [docs/ROADMAP.md](docs/ROADMAP.md) is the closed and frozen one. Campaign letters are era-qualified (`Roadmap II / Campaign C`), never bare. |
| Where to start on a task, and who owns a concept | [docs/README.md](docs/README.md) — the router, which takes one route from a task to the smallest set of documents that carry its truth. [docs/OWNERSHIP.md](docs/OWNERSHIP.md) — who owns what, and which boundary a change must not cross. [docs/adr/README.md](docs/adr/README.md) — which decision constrains it. |
| What the code is | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| The world model | [docs/SIMULATION.md](docs/SIMULATION.md) |
| Why an ADR exists | [docs/adr/](docs/adr/) |
| Physical projection | [docs/MATERIALIZATION.md](docs/MATERIALIZATION.md) (person V1 slice and remaining north star) |
| Measured performance | [docs/PERFORMANCE.md](docs/PERFORMANCE.md) |
| Save format and migrations | [docs/PERSISTENCE.md](docs/PERSISTENCE.md) |
| How things are verified | [docs/TESTING.md](docs/TESTING.md) |

If a rule here and an ADR appear to disagree, the ADR wins and this file is a bug. Fix it in the
same change.

## Module boundaries

- **No Minecraft, NeoForge or Mojang types anywhere in `:simulation`** — not in imports, not in
  signatures, not in the bytecode. `:simulation:checkNoMinecraftReferences` enforces this; it runs
  as part of `check`. The core has no `Codec`, no `ResourceLocation`, no `BlockPos`.
- **No simulation rules in `:neoforge`.** It holds adapters and wiring. The test: if a piece of
  logic could be tested without launching a game and it is not in `:simulation`, it is in the wrong
  module. See [ADR-0002](docs/adr/0002-module-boundaries.md).
- **No new third-party dependency** without a provenance entry in
  [docs/provenance.md](docs/provenance.md) naming source, licence and what was taken.

## Determinism

- **No outcome-affecting dependence on unordered collection iteration.** `Map.copyOf` and friends
  randomise iteration order per JVM. Enumeration order that can reach a result must be carried by a
  creation-ordered list, never rebuilt from a hash map's values. There is a test for this and it
  exists because it broke once.
- **No global or static mutable RNG stream** for any decision that reaches persisted state.
  Randomness goes through `SimulationRandom`, a stateless function of the persisted seed, the
  subsystem's stream, the tick and a subject's id. See
  [ADR-0010](docs/adr/0010-deterministic-randomness.md).
- **No wall clock, no `System.currentTimeMillis`, no `Math.random`, no thread-locals** in the core.
  A simulation's only clock is `SimulationTime`.
- **No identity derived from a clock, a hash of contents, or an RNG.** `SettlementId` is
  `max(existing) + 1`. See [ADR-0004](docs/adr/0004-settlements.md).

## Relationship to the Minecraft world

- **No logical progression may depend on chunks, players, entities, or render distance.** A
  settlement exists, moves and changes whether or not anyone is nearby.
- **Ordinary simulation never requests forced chunk loading.** `WorldView.isChunkLoaded` uses
  `hasChunk`, which never loads; keep it that way. There is no other way to ask about the world
  from the core, and the interface is deliberately collection-free so a global scan cannot be
  expressed.
- **No Minecraft world mutation from pure simulation code.** The core cannot express it: it holds no
  `ServerLevel`. Physical changes, when they exist, are the glue's job — see
  [docs/MATERIALIZATION.md](docs/MATERIALIZATION.md).
- **No Minecraft entity UUID as persistent civilization identity.** Logical ids are allocated by
  the core and are independent of any entity's UUID.
- **No whole physical-entity snapshot written back over a logical record.** A physical projection is
  at most an observation; it never replaces newer logical state. When this direction exists at all,
  it will be typed deltas — see [docs/MATERIALIZATION.md](docs/MATERIALIZATION.md).

## Scope discipline

- **Prefer the smallest feature-specific solution over generalized infrastructure.** No event bus,
  entity-component system, generic repository, general-purpose scheduler framework or
  materialization framework without a concrete second use case. This is the single most-repeated
  decision in the ADRs and the most expensive one to reverse.
- **No economic or resource side effects in materialization code.** A projection makes the world
  look like the model; it does not simulate. If a projection changes what a settlement can support,
  that belongs in the model, as a domain operation.
- **No unbounded physical world work in one server tick.** Bounded, resumable, server-authoritative
  — or not yet.
- **Ordinary state changes are not history facts.** History is an append-only record of what was
  recorded ([ADR-0006](docs/adr/0006-world-history.md)); only a handful of deliberate, significant
  events qualify. A fact per tick or per drift is a bug.
- **A schema change requires a version bump, a registered migration step, and tests in both the core
  and the codec.** A migration stamps the version and carries the payload forward; it never
  manufactures data, and it never derives a value from the clock or the file's contents. See
  [docs/PERSISTENCE.md](docs/PERSISTENCE.md).

## Performance and concurrency

- **No concurrency assumption.** The simulation is single-threaded and server-thread-only by design
  (`Settlements` is explicitly not synchronised). Do not add threads, locks, atomics or concurrent
  collections without a measured reason and a decision.
- **No dependency on a library or layout for performance** without measurement on this project's
  actual workload: no primitive collections, no structure-of-arrays, no worker pools, no timing
  wheels, no alternative GC. Follow the maturity rule in
  [docs/PERFORMANCE.md](docs/PERFORMANCE.md): measure, identify the bottleneck, then apply the
  smallest fix.
- **Never erase or overwrite a recorded measurement.** Add the new one beside it, with its date and
  environment.

## Changing things

- **A change to persistence, scheduling, ownership or determinism needs an invariant test**, not
  just a passing suite. State the invariant first, then write the test that would fail without the
  change.
- **Preserve ADRs.** They record why, including decisions that have since been superseded — mark
  them superseded rather than editing the reasoning away. Top-level documents summarise and link;
  they do not restate an ADR's argument.
- **Update the documents you invalidate in the same change.** Schema version, subsystem list and
  command surface appear in several places by design.
