# Roadmap II — Living Civilization

**Status: ACTIVE.** `Roadmap II / Campaign A` is `CURRENT`, and five of its slices are done: **A0** (the
repository knowledge architecture), **A1** (human time, [ADR-0036](adr/0036-human-time.md)), **A2**
(derived life stages, [ADR-0037](adr/0037-life-stages.md)), **A3** (the demographic seam,
[ADR-0038](adr/0038-demographic-seam.md)) and **A4.1** (fertility research, [ADR-0039](adr/0039-fertility-v1.md),
which decided a contract and implemented nothing). Everything
else this file describes is designed and **not built** — the era is authorized, its decisions are taken
one slice at a time, and none of the five that exist adds gameplay behaviour.

This is the canonical source of truth for **Roadmap II**. It records what this era exists to make
true, which campaigns compose it, what is current, what each campaign has to prove before it may be
called finished, and what it does not authorize. [ROADMAP.md](ROADMAP.md) remains the canonical source
of truth for Roadmap I, which is `COMPLETE / FROZEN` and is **not rewritten here or anywhere else**.

Two things follow from that split, and they are the reason this is a separate file rather than a new
section:

- **The frozen era stays intact.** Roadmap I's thesis, campaigns, laws, measurements and freeze record
  are the record of work that was done. This era builds on top of them and never edits them to look
  tidier. Where this file and an ADR disagree, the ADR wins and this file is a bug.
- **Campaign letters restart, so they are always era-qualified.** `Roadmap I / Campaign D` and
  `Roadmap II / Campaign D` are different concerns, and a bare "Campaign D" is ambiguous from this
  commit onward ([ROADMAP.md §3](ROADMAP.md#3-the-chain-and-the-status-vocabulary) already states the
  rule; this document obeys it everywhere, including in its own headings).

## 1. What Roadmap II is

### The thesis

> **Turn a world whose people are logically real into a civilization whose people live.**

Roadmap I proved that civilization exists without chunks, entities or players, that every human in it
is a named persistent identity, that births and deaths and history can be truthful, and that the whole
thing survives a restart and a million identities. What it deliberately did **not** build is anything
that *happens* to those people. Nothing is born, nothing dies, nobody grows up, no household forms or
breaks, nobody chooses a trade, nothing is scarce in any way that matters, nobody moves, nothing is
traded and nothing is built unless an operator says so.

Roadmap II makes the population do something — through rules that interact, not through scripts. A
settlement's people should be able to have children because they are of an age and paired, lose
members because a shortage or an age took them, take up the work their settlement needs, leave when
their settlement cannot keep them, arrive where something better is, exchange what they have too much
of for what they lack, and build what they need — with every one of those outcomes reaching the model
as a real `Person` transition or a conserved quantity, and none of them requiring a chunk to be
loaded or a player to be watching.

### The architectural problem it exists to solve

Roadmap I's foundation is *inert*. Its laws are about existence, truth and cost; they say nothing about
what makes a state change. That is a strength — nothing in Roadmap I had to be corrected to build on it
— but it means this era introduces something Roadmap I mostly avoided: **policy**. Rules that decide
what happens to a person, a household or a settlement.

Policy is where a simulation like this one dies, in three specific ways:

- **Policy leaks into the kernel.** A fertility rule written into the clock, a migration rule written
  into `Persons`, an economic rule written into the ledger. The kernel becomes a place where every
  later decision has to be made twice.
- **Policy scans the population.** Every rule that has to ask a question about a person is a reason to
  visit a million of them. "Existence is cheap, attention is expensive" is only a slogan until the
  first rule that reads every identity once a day.
- **Policy becomes the second ontology.** A rule that adjusts an aggregate because adjusting the
  aggregate is easier than moving a person — the exact mistake
  [ADR-0035](adr/0035-demographic-authority.md) removed from Roadmap I — is more tempting the moment
  the aggregate has a *reason* to move.

So the problem this era must disprove is:

> Can a civilization of persistent people gain births, deaths, ageing, households, labour, production,
> scarcity, movement, exchange and growth — as rules that interact rather than as scripts — while every
> human that exists in canonical truth remains a persistent `Person`, nothing anonymous reappears, no
> ordinary workload degrades into a scan over a million identities, and the world stays as durable and
> as player-independent as Roadmap I proved it was?

### What this era is not

Roadmap II is not a content pass and not a promise that anything in [§11](#11-not-authorized-by-roadmap-ii-absent-evidence)
will happen. It is a sequence of causal claims with verification attached, plus a gate. It also does
not redesign Roadmap I: every frozen surface is a constraint this era builds around
([§4.3](#43-inherited-constraints)), and reopening one is an event with evidence, not a design choice
([ROADMAP.md §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens)).

## 2. What this document is, and what it is not

- It **is** the era/governance layer for Roadmap II: campaigns, provisional slices, statuses, the exit
  gate, the research boundary and the reopening law.
- It **is** the second era layer, alongside [ROADMAP.md](ROADMAP.md). A coding agent starting work
  should read `AGENTS.md`, then the roadmap of the era it is working in, and stop there unless it needs
  a specific argument.
- It **is not** a second copy of the other documents. It links: [ARCHITECTURE.md](ARCHITECTURE.md) for
  principles and status labels, [SIMULATION.md](SIMULATION.md) for the model as it exists,
  [MATERIALIZATION.md](MATERIALIZATION.md) for the projection north star,
  [PERFORMANCE.md](PERFORMANCE.md) for measured results, [PERSISTENCE.md](PERSISTENCE.md) for the
  schema and runbook, [TESTING.md](TESTING.md) for the verification layers, [adr/](adr/) for every
  *why*.
- It **does not** restate an ADR's reasoning and must never be used to settle a question an ADR
  settles. **If this file and an ADR disagree, the ADR wins and this file is a bug.**
- It **does not** fix APIs. Ownership *direction* is stated so two campaigns cannot both claim the same
  truth; no interface is specified.
- It **does not** restate Roadmap I. Its starting position is described in
  [§4](#4-where-this-era-starts) only as capability and gap, with the detailed argument living in the
  ADR that owns it.
- It **does not** replace the itemized open-decision lists in
  [README.md §Open decisions](../README.md#open-decisions) and
  [SIMULATION.md §Open questions](SIMULATION.md#open-questions). Those hold the granular undecided
  items; this file classifies which of them this era must decide and which belong to a later one.

## 3. The chain and the status vocabulary

The chain is Roadmap I's, unchanged:

```
Roadmap era  →  Campaign  →  Slice  →  Task  →  verified checkpoint  →  freeze
```

**Statuses are words, not percentages.** `COMPLETE / FROZEN` · `COMPLETE` · `ACTIVE` · `NOT BEGUN` ·
`DEFERRED` · `REOPENED BY EVIDENCE`.

Four vocabulary rules are specific to this era, because it is the first one that has to coexist with
another:

- **Era qualification is mandatory** wherever a campaign letter is not obviously local:
  `Roadmap II / Campaign C`, never "Campaign C" alone.
- **Slices in this document are provisional until their campaign begins.** Roadmap I could number its
  slices with the benefit of having built them; Roadmap II numbers them to make a campaign's shape
  arguable. A campaign's opening task re-reads its own slices and may rewrite them.
- **`R&D FIRST` is a status, not a delay.** A slice carrying it may not be implemented before a
  recorded decision exists for the question under [§9](#9-research-what-must-not-be-implemented-before-rd).
  Every other slice in this document is `KNOWN ENOUGH TO IMPLEMENT` and does not need one.
- **A campaign is a causal concern, never a feature name.** "Fertility" is a slice;
  "what makes a household continue across a generation" is a campaign. Any campaign in this document
  that can be renamed to a single feature is a bug
  ([§13](#13-what-would-falsify-this-roadmap) attacks every one of them on exactly that charge).

## 4. Where this era starts

### 4.1 What Roadmap I left, by domain

Stated as capability, not as class names, with the ADR that owns the truth. A system is listed as
present only where the repository can be held to it.

| Domain | What is actually true today | Owned by |
| --- | --- | --- |
| **Identity** | Every human is a persistent `Person` with an id, a name, a settlement, a liveness flag, a fenced projection epoch, up to two parents, one canonical spouse, an optional birth tick, one semantic location and one occupation. Nothing creates or ends one on a cadence. | [ADR-0007](adr/0007-population.md) superseded by [0035](adr/0035-demographic-authority.md); [0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md), [0018](adr/0018-logical-death.md), [0034](adr/0034-cohort-identity-creation.md) |
| **Time** | Ticks are stored; nothing gives them a human meaning. An age is derivable from `birthAt` and the clock and nothing reads it to make a decision. | [ADR-0016](adr/0016-temporal-identity.md) |
| **Population** | A settlement's population is a projection of its living identities, moved only inside the commits that create or kill one, or by the load reconciliation. The last rule that moved a count with no identity behind it was deleted. | [ADR-0035](adr/0035-demographic-authority.md) |
| **Settlement** | Ids allocated `max(existing) + 1`, a name, a founding tick, a dimension + (x, z) anchor, a population projection, a subsistence capacity, and a ledger. Rename, move, merge and destruction have no owner; nothing ever ceases to exist. | [ADR-0004](adr/0004-settlements.md), [0005](adr/0005-dimension-aware-locations.md) |
| **Household** | A household is persistent membership, exclusivity (one household per person), a settlement it belongs to, an optional home building and food-security memory. Nothing forms, splits, dissolves or restructures one; no person ever changes household except by an operator. | [ADR-0014](adr/0014-households.md) |
| **Kinship** | Parent links and one current spouse, canonically oriented, plus the ended-pair store **B1.4.2** added: a partner's death clears the current link and archives one record, and the survivor is an ordinary candidate again through Pairing V1 — **no separate remarriage policy, no cooldown and no delay** (**B1.4.3** re-validated that rate and kept it). There is still no divorce, no separation, no adoption and no way to end a pair by hand. | [ADR-0015](adr/0015-kinship.md), [0054](adr/0054-relationship-lifecycle.md), [0053 §20](adr/0053-pairing-v1-policy.md#20-b143-the-rate-re-validated-on-a-world-where-a-pair-can-end) |
| **Occupation and routine** | One role per person from a small vocabulary, an optional workplace, labour derived as a scan of living people rather than a stored total, and a two-phase daily routine derived from the clock and committed as one whole-world batch. Nothing assigns a role; nothing produces. | [ADR-0020](adr/0020-occupation.md), [0021](adr/0021-work-routine.md) |
| **Buildings** | A building is a logical fact that may be declared before it has blocks, advances on simulated time alone, and projects additively, boundedly and one-way. Nothing decides to build; every building is declared by an operator. | [ADR-0011](adr/0011-building-projection.md), [0012](adr/0012-logical-construction.md), [0013](adr/0013-batched-projection-apply.md) |
| **Resources** | A per-settlement ledger of integral quantities with exact arithmetic and refusals that leave the world untouched, holding `FOOD` and `TIMBER`. `TIMBER` has no producer. The settlement is the only owner that exists. | [ADR-0022](adr/0022-resource-ledger.md) |
| **Food** | A daily harvest of `min(2 × living labourers, capacity)` `FOOD`, flat consumption of one unit per living household member per day from the settlement's pool, proportional allocation with a stated tie-break, per-household shortage memory, and a per-settlement food-stress view that counts affected people. | [ADR-0023](adr/0023-food-production.md), [0024](adr/0024-household-consumption.md), [0025](adr/0025-household-food-allocation.md), [0026](adr/0026-household-food-security.md), [0027](adr/0027-shortage-episodes.md), [0028](adr/0028-settlement-food-stress.md) |
| **Capacity** | A stored number per settlement, moved only by a seeded random walk every ten days. It is a placeholder, not a cause. | [ADR-0009](adr/0009-subsistence-capacity.md) |
| **History** | An append-only list of three fact types (`SettlementFounded`, `PersonBorn`, `PersonDied`), never pruned, read by copying it. Ordinary state movement records nothing. | [ADR-0006](adr/0006-world-history.md) |
| **Projection** | Player-interest automation with hysteresis, an exact-epoch physical death observation, and a rule that physical state never writes back over a logical record. | [MATERIALIZATION.md](MATERIALIZATION.md), [ADR-0019](adr/0019-semantic-person-location.md) |
| **Persistence** | A compound document, prepared on a bounded worker from a frozen generation, committed by atomic rename, with an explicit degraded synchronous fallback. | [ADR-0031](adr/0031-persistence-scale.md), [0032](adr/0032-save-stall.md), [0033](adr/0033-prepared-monolithic-persistence.md) |

### 4.2 The causal links that are missing

This is the actual subject of Roadmap II. Each item is a thing the model **cannot currently do**,
stated as a fact about the repository rather than a wish, and each is a dependency in
[§6](#6-the-campaigns)'s campaign order.

1. **Nothing makes a person.** A birth is one deliberate transaction; nothing calls it on a cadence
   ([ADR-0017](adr/0017-birth-transaction.md)).
2. **Nothing ends a life.** A death is one deliberate operation; no lifespan, age, health or cause is
   consulted ([ADR-0018](adr/0018-logical-death.md)).
3. **Time has no human meaning.** Whether a tick is a second and whether an age band exists at all is
   undecided, and it is undecided *cheaply* — only ticks are stored, so deciding it later rewrites no
   person ([ADR-0016](adr/0016-temporal-identity.md), [README](../README.md#open-decisions)).
4. **A household cannot do anything but exist.** It cannot form, split, dissolve, take in, lose a
   member or survive a death.
5. **Nobody can change settlement.** A person's settlement is effectively final; a household, an
   occupation's workplace and a location all name one; and no transaction exists that would move a
   person coherently, because there is no scenario in the model today that needs one.
6. **Nothing produces anything but food.** `TIMBER` exists as a second kind with no producer at all,
   production is one formula, and no chain exists.
7. **Nothing assigns work.** Labour is *derived* — `min(2 × living labourers, capacity)` — but no rule
   decides who works, at what, or how many of a settlement's people should be doing it.
8. **A shortage has no consequence.** This is Campaign D's deliberate refusal and the reason its
   successor was not authorized: a settlement can report how many households and how many living
   people went short, and nothing follows from it
   ([ADR-0022](adr/0022-resource-ledger.md), [0028](adr/0028-settlement-food-stress.md)). So scarcity
   cannot cause a death, a move, or a building.
9. **Nothing decides to build.** Construction advances; demand does not exist.
10. **Nothing is exchanged, and nothing is owned below a settlement.** One quantity has exactly one
    owner, and it is the settlement.
11. **There is no distance and no travel.** A settlement has a dimension and a horizontal anchor;
    nothing computes a route, and no person can be between two places.
12. **No settlement comes into being or ceases to exist from a cause.** Founding is a `WorldSimulation`
    operation, ids are `max(existing) + 1`, and deletion does not exist — so the id high-water-mark
    question is still open ([README §Open decisions](../README.md#open-decisions)).
13. **Capacity is not about anywhere.** It drifts randomly rather than describing land, so it cannot be
    a constraint a person could observe and respond to.

Read as a graph, those thirteen gaps have a clear shape: **1, 2 and 3 gate everything** (a pressure
only matters if it can change who exists), **4 and 5 are the unit-level gaps**, and **8 gates movement,
production and building** (a need with no consequence causes nothing). That shape, not a feature
wishlist, is why the campaigns in [§6](#6-the-campaigns) are ordered the way they are.

### 4.3 Inherited constraints

Roadmap II is bound by Roadmap I. None of the following is negotiable by this era's design; where one
of them becomes an obstacle, the reopening rule
([ROADMAP.md §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens)) is the only route,
and it requires evidence.

- **Frozen surfaces** — the module boundary, the clock and schema commitment, the single-writer rule,
  what a `Person` *is*, that projection is optional, bounded and never authoritative, that a whole-world
  pass commits in batches, that nothing follows from a shortage *yet*, and the four-stage persistence
  ownership split with its generation fence.
- **Binding laws** — no Minecraft types in `:simulation`; the logical world is authoritative and
  correct with nothing loaded; loadedness changes fidelity, not existence; stable logical identity is
  independent of any entity UUID; unknown history is better than fabricated history; aggregate the
  computation, preserve the individual meaning; ordinary state changes are not history facts; measure
  before architecture; no infrastructure without a caller; never erase a recorded measurement.
- **The demographic law** — any human who exists in canonical runtime truth exists as a persistent
  `Person` identity. This era may not reintroduce anonymous aggregate people in any form, including
  "temporarily", including for a system that only needs a count.
- **The target-scale contract** — a million persistent identities, a 50 ms server-thread budget on the
  *prepared* path, an explicit degraded synchronous fallback, and no declared physical-embodiment
  target ([ROADMAP.md §9a](ROADMAP.md#9a-the-target-scale-contract)).
- **Determinism** — single-threaded, `SimulationRandom` as a stateless function of a persisted seed,
  creation-ordered lists, no wall clock, no hash-order dependence.

### 4.4 What Roadmap I's limitations cost this era

The freeze record's limitations are not background; four of them are this era's design constraints and
the rest become triggers ([§10](#10-roadmap-i-limitations-and-the-trigger-each-becomes)). The four that
shape campaigns directly:

- **One million is a capacity target, not a processing budget.** Every rule this era adds must be
  cohort-, household- or settlement-granular by default, and a Person-level rule must justify itself and
  be measured. This is the single strongest constraint on the campaign designs below.
- **A whole-world pass is the only cheap shape for bulk work.** The batched commit that Roadmap I earned
  five times ([ROADMAP.md §7](ROADMAP.md#7-the-central-laws-of-roadmap-i) law 15) is the pattern a
  demographic or construction rule has to reuse rather than invent around.
- **Household creation and founding are quadratic** (204 ms per 1,000 and 8.1 s per 10,000 households;
  ≈5.5 s for 16,000 settlements), deferred in Roadmap I on a named trigger: *a real bulk caller.*
  Campaign B is that caller.
- **The file is monolithic and every save rewrites all of it**, with a 1,271 MiB transient prepared
  document at the target. Any campaign that multiplies state per person (history, ownership, in-transit
  cargo) is growing the thing the freeze named as the binding resource.

## 5. The cross-cutting laws of Roadmap II

Collected for this era the same way Roadmap I collected its own: from the foundation it inherits plus
the failure modes its new subject matter introduces. **Binding law** may not be broken; **current
policy** is a decision evidence may reverse.

| | Law | Class | Why it exists, and where it is enforced |
| --- | --- | --- | --- |
| 1 | **Mechanism stays in the kernel; policy stays in a domain.** A rule about *what happens to a person* never enters the clock, `Persons`, `Settlements` or persistence. | binding | [ADR-0002](adr/0002-module-boundaries.md) and the "state is not a system" split; enforced by review and by module tests |
| 2 | **Existence is cheap; attention is expensive.** A new rule must state its cadence and its granularity before it is written, and must not scan all identities unless it is a measured, batched, boundary-cadenced pass. | binding | [ROADMAP.md §10a](ROADMAP.md#known-limitations-carried-into-the-freeze); [PERFORMANCE.md](PERFORMANCE.md) |
| 3 | **No anonymous humans, ever.** A rule that wants population to change moves a `Person`. A rule that wants to know a count derives it. There is no third option, and no temporary one. | binding | [ADR-0035](adr/0035-demographic-authority.md); [AGENTS.md](../AGENTS.md) |
| 4 | **Quantities are conserved.** Anything that moves a quantity between owners states what it took from where and what it gave to where, in one commit, and refuses rather than going negative. | binding | [ADR-0022](adr/0022-resource-ledger.md); Campaign D's refusals |
| 5 | **Every rule is a deterministic function of persisted state.** A new random behaviour declares its stream and its convention before it is added; a rule that needs randomness and cannot say which stream it is on is not ready. | binding | [ADR-0010](adr/0010-deterministic-randomness.md), and the open "second random behaviour" decision |
| 6 | **A domain exposes observations; it does not act on another domain's subjects.** Food may say who went short; Food does not decide that a person dies. Health may say a body is failing; Health does not decide that a household moves. | binding | Campaign D's refusal to have consequences; the ownership column in [Appendix A](#appendix-a--the-campaigns-at-a-glance) |
| 7 | **Observation never changes the rate.** No policy may read chunk loadedness, entity presence, player proximity or render distance — not to decide a birth, a death, a move, a price or a build. | binding | [ARCHITECTURE.md](ARCHITECTURE.md#chunk-loading-changes-fidelity-not-existence); [MATERIALIZATION.md](MATERIALIZATION.md) |
| 8 | **A rule is bounded and resumable, or it is not shipped.** No campaign adds unbounded work to one server tick; work that scales with a world is spread, batched or scheduled. | binding | [MATERIALIZATION.md](MATERIALIZATION.md); the batched-commit law |
| 9 | **A life-shaping event may be a fact; ordinary state movement may not.** Deciding *which* new occurrences are history is a per-slice decision with a reason, made explicitly, and never inherited by default. | binding | [ADR-0006](adr/0006-world-history.md), [AGENTS.md](../AGENTS.md) |
| 10 | **Build around a frozen surface, never bypass it.** A new system may depend on a frozen meaning and may not reach into its internals, write its state, or invent a parallel mechanism for something it already does. | binding | [ROADMAP.md §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) |
| 11 | **Measure before architecture, and re-measure a rule that touches a locked path.** A campaign that adds work to the day boundary, capture, or a whole-world pass re-runs the affected harness and records the figure beside the old one. | binding | [PERFORMANCE.md](PERFORMANCE.md#the-maturity-rule); [AGENTS.md](../AGENTS.md) |
| 12 | **A new subsystem is not the answer by default.** Cadence, batching and a derived query are cheaper than a system, and Roadmap I earned the "state is not a system" split repeatedly. | current policy | [ROADMAP.md §7](ROADMAP.md#7-the-central-laws-of-roadmap-i) law 12 |

*Implementation detail, recorded so it is not mistaken for law:* a policy's cadence number, its
`order()` value, and whether a derived value is recomputed per read or cached are all slice-level
choices. Only the requirement that they are *stated* is law.

## 6. The campaigns

Seven campaigns, derived in [§4.2](#42-the-causal-links-that-are-missing) from the dependency
structure rather than from feature names. Each states its architectural purpose, why it belongs in this
era, its prerequisites, its provisional slices, what it has to prove, what it deliberately does not do,
its scale risk, the frozen surfaces it depends on, and what evidence could move it.

Status of every campaign in this era: `Roadmap II / Campaign A` is **`COMPLETE / FROZEN`**,
`Roadmap II / Campaign B` is **`CURRENT`** — its **B1 is `COMPLETE / FROZEN`** (B1.1, B1.2, B1.3,
B1.4.1, B1.4.2 and B1.4.3, [gate table](#b1-exit-gate)) and its **B2 is `CURRENT NEXT`** — and every
later campaign is **`NOT BEGUN`**.

### Roadmap II / Campaign A — The Demographic Turn

**Status: `COMPLETE / FROZEN`.** Every slice from A0 to A6.5 is `COMPLETE / FROZEN`, so **A5**, **A6** and **Campaign A itself** are `COMPLETE / FROZEN`, and **Campaign B — Kin, Household and Continuity is `CURRENT NEXT`**. The exit gate was evaluated twice rather than assumed: A6.4 found four clauses met and the fifth — a decade of unattended running **at the target scale** — unmeasured, and A6.5 measured it, five executions of a decade at a million identities with the worst demographic boundary at 933.6 ms against the transaction's own recorded 1 s trigger ([A6.5 as built](#a65-as-built), [ADR-0050](adr/0050-target-scale-decade-gate.md)):** *Thesis:* a civilization that
cannot add or lose a person on its own is a diorama. This campaign gives the model the two things a birth-and-death
rule needs that it does not have — a human meaning for time and a substrate for a life — and then makes
birth and death *rules* instead of operator acts.

**Why it is in Roadmap II, and first.** Everything else in this era is a *pressure*, and a pressure that
cannot change who exists is only a number. Scarcity that cannot kill or displace anyone
([§4.2](#42-the-causal-links-that-are-missing) item 8) cannot cause migration, and migration is
Campaign E. Opportunity that cannot draw a person cannot cause movement. So the demographic turn is the
first thing this era owes, and it is also the only campaign whose prerequisites are entirely Roadmap I.
It is **not** "fertility": it is the seam a fertility rule, a mortality rule and an ageing rule all
need, and the substrate they all read.

| Slice | Purpose | Status |
| --- | --- | --- |
| A0 — Repository Knowledge Architecture V1 | Make the repository loadable as targeted context before it grows again — see [§12](#12-repository-knowledge-architecture-v1) | `COMPLETE / FROZEN` — documentation only; [§12](#12-repository-knowledge-architecture-v1) records what it built and what it refused to |
| A1 — Human time | Decide what a tick, a day and a year mean for a person, as one recorded decision, and expose the conversion the rest of this era reads | `COMPLETE / FROZEN` — [ADR-0036](adr/0036-human-time.md) |
| A2 — Life stages as derived state | Child, adult, elder as predicates over `birthAt` and the clock; dependency as a derived predicate; the direction is **derived rather than stored**, since only ticks are stored today and a derived stage needs no migration. If a slice later proves it genuinely needs a stored stage, that is a schema change with a version bump and a migration, decided then — not assumed now | `COMPLETE / FROZEN` — [ADR-0037](adr/0037-life-stages.md) |
| A3 — The demographic seam | Where a demographic rule lives, its cadence, its granularity, its stream, its batch shape, and the invariant that it may only change who exists by calling the existing atomic transactions — never a count | `COMPLETE / FROZEN` — [ADR-0038](adr/0038-demographic-seam.md) |
| A4 — Fertility V1 | Who may have a child, how often, and what eligibility reads; including whether the model needs a biological distinction it does not have | **decomposed three times by its own research** — see below; **A4 is `COMPLETE / FROZEN`** (A4.1 through A4.6), and the campaign is **not** frozen with it |
| A5 — Mortality V1 | What ends a life by rule, and what a *cause* means when it is recorded; honest, deterministic, bounded, and never a scripted cull | **`COMPLETE / FROZEN`** — decomposed by its own research into A5.1, A5.2 and A5.3, all three now frozen: the research, the batch, and the policy that reproduces the researched curve exactly and reads three fields of a person |
| A6 — How a world begins with people | Decide whether a world starts populated, and if so whether that is a deliberate operator act, a founding policy or an initial condition — the question Roadmap I left honest and open | `COMPLETE / FROZEN`; **A6.1, A6.2, A6.3, A6.4 and A6.5 are all `COMPLETE / FROZEN`** — [ADR-0046](adr/0046-founding-population-research.md) [as researched](#a61-as-researched), [ADR-0047](adr/0047-batched-founding-commit.md) [as built](#a62-as-built), [ADR-0048](adr/0048-fresh-world-bootstrap.md) [as built](#a63-as-built), [ADR-0049](adr/0049-founding-population-policy.md) [as built](#a64-as-built) and [ADR-0050](adr/0050-target-scale-decade-gate.md) [as measured](#a65-as-built): a world cannot now begin any other way, and a decade of one at the target scale is measured. **Campaign A is `COMPLETE / FROZEN`** |

### A1 as built

`COMPLETE / FROZEN`. **What it delivered is one definition and one query**, and both are small on
purpose: this slice exists so that no later rule can invent its own idea of how long a year is.

| | |
| --- | --- |
| **The decision** | [ADR-0036](adr/0036-human-time.md) — a human day *is* the clock's day, a human year is 365 of them, and an age is derived on demand. Roadmap II's first record, and the one [ADR-0016](adr/0016-temporal-identity.md) said would eventually have to be written |
| **The contract** | `HumanTime`: `DAYS_PER_YEAR`, `TICKS_PER_YEAR`, `daysLived`, `yearsLived`, `ageIn`, and an `Age(days, years)` that refuses to describe a duration that does not exist |
| **The query** | `WorldSimulation.ageAt(id, at)` and `ageOf(id)`, both returning `Optional<Age>` — empty for an unknown birth, refused before a known one, derived from the existing `lifetimeAt` so there is one subtraction and one refusal rule |
| **The operator line** | `person info` still prints the stored tick and the elapsed ticks, and now prints the derived age beside them, because ticks are what the file holds and an age is what a person would say |
| **What it did not add** | no life stages, no thresholds, no dependency, no fertility, no mortality, no health, no seasons, no calendar, no birthday, no `HumanTimeSubsystem`, no cached or stored age, no schema change, and no new persisted field |

**The properties it was judged on.** The conversion is exact at its boundaries (one tick short of a
birthday is the previous year, the birthday itself is the next one); an unknown birth has no age and is
never zero; a time before a known birth is refused through every entry point; a shuffled restore order
changes nobody's age; a save and reload produce an identical age; and advancing a world across year *and*
day boundaries replaces no person record — every record is still the same object — and records no
historical fact. The scale property is the one A0 and A1 share: **time passing does no per-person work**,
so a million identities age for free, and no cadence exists that could change that
(`HumanTimeTest`, `TemporalIdentityTest`, `MeasureTemporalCostTest`).

**It was routed, not researched.** A1 was the first slice to be built by starting at
[docs/README.md](README.md) and following the demographic/lifecycle route, and it reached everything it
needed without reading the repository: the law that time has one clock, [ADR-0016](adr/0016-temporal-identity.md)
for the stored birth tick and the refusal ADR-0036 reuses, the `birthAt` field, the birth and death
transactions, and the tests that already asserted time passing rewrites nobody. The route failed in one
place and the router was fixed rather than worked around: it named the documents that discuss age but not
where the world's own day length lives, so the day-length fact is now stated on that route. That is the
whole of the routing defect A0's first real customer found.

**What it deliberately did not repair.** A birth later than the clock is impossible in a file (the load
path refuses it) and reachable at runtime only through the record-construction seams that knowingly have
no clock. The query refuses and the operator line reports it; no storage-layer validation was added,
because a storage layer that knew the clock would be the defect. This is characterized in ADR-0036
rather than patched.

### A2 as built

`COMPLETE / FROZEN`. **What it delivered is one enum, two derived queries and no new stored byte**: a
coarse stage a rule can name, so that no later rule has to decide for itself who is a child.

| | |
| --- | --- |
| **The decision** | [ADR-0037](adr/0037-life-stages.md) — a stage is a reading of A1's age: `CHILD`/`ADULT`/`ELDER` with exact whole-year boundaries at 16 and 60, unknown is never a child, and age dependency means only "not yet an adult" |
| **The contract** | `LifeStage`: `CHILD`, `ADULT`, `ELDER`, `ADULTHOOD_YEARS`, `ELDERHOOD_YEARS`, `at(Age)` and `isAgeDependent()` |
| **The query** | `WorldSimulation.lifeStageAt(id, at)` / `lifeStageOf(id)`, and `isAgeDependentAt(id, at)` / `isAgeDependent(id)` derived from the first pair, so the model has one meaning of dependency and one path from `birthAt` to a stage |
| **The operator line** | `person info` prints the derived stage beside the derived age it already printed; an unknown birth still prints `elapsed lifetime: unknown` with no age and no stage |
| **What it did not add** | no stored stage, no dependency flag, no next-birthday field, no stage subsystem, no age bucket, no cache, no schema change, and no behavioural meaning of a stage |

**The properties it was judged on.** The two boundaries are exact (one tick short of the sixteenth or the
sixtieth birthday is the previous stage, and the birthday itself is the next); an unknown birth has no
stage and is never `CHILD`; a time before a known birth is refused rather than answered; a shuffled
restore order changes nobody's stage; a save and reload at the same tick return the identical stage; and
advancing across a boundary replaces no person record, appends no historical fact, dirties no saved byte
because of a stage, and registers no subsystem (`LifeStageTest`).

**The audit it started with found nothing to unify.** No production rule and no test compared an age — the
only day/year arithmetic outside `HumanTime` is a handful of subsystem cadences measured in the clock's
own days — so A2 needed no migration and reopened no Roadmap I behaviour: it added a reading where none
existed. This is the first slice in the era whose contract is a *meaning* rather than a mechanism, and it
is deliberately the smallest possible one: two constants, three names and two predicates.

**What a stage deliberately does not mean.** Nothing may be read off it. Reproductive, marital,
occupational, military, legal, educational, health, retirement and leadership eligibility and age-based
mortality are the policy of the slices that own them, and `ADULT` is not a permission flag
([ADR-0037](adr/0037-life-stages.md)).

### A3 as built

`COMPLETE / FROZEN`. **What it delivered is a channel and no policy**: a rule can look at the world and
ask for a birth or a death, and only the canonical transactions can carry one out. No demographic rule
was registered, so a world that runs today behaves exactly as it did before this slice.

| | |
| --- | --- |
| **The decision** | [ADR-0038](adr/0038-demographic-seam.md) — a demographic rule decides; a canonical transaction commits. Policy is separated from mutation structurally, not by convention |
| **The seam** | `SimulationContext.demography()` — `DemographicSeam`, which exposes the world only as immutable records, plus the current time, one addressed draw and `propose`. No `Persons`, no `Settlements`, no `Households`, no `WorldHistory`, no `WorldView`, no `WorldSimulation`, so a rule written against it cannot edit a person, a count, a household or the history |
| **The vocabulary** | `DemographicTransition` (`Birth(name, firstParentId, secondParentId, householdId)` or `Death(personId)`) — the canonical transactions' own arguments and nothing else — and `DemographicOutcome` (`Committed` or `Refused` with the transaction's own reason). Both are ephemeral values; neither is persisted |
| **The commit** | `WorldSimulation.commitDemographicTransitions(list)`, plus a drain of the proposals a tick's passes made, committed at the end of that tick in proposal order. Each entry goes through `birthPerson` or `recordLogicalDeath`; there is no second way to change who exists |
| **The randomness** | `DemographicSeam.draw(bound, stream, subjectId)` at the current tick — `SimulationRandom`'s existing stateless address, so no cursor, no global stream and no dependence on visit order. `SimulationRandom` itself was not extended |
| **What it did not add** | no registered subsystem, no `DemographicSubsystem`, no coordinator, no rule engine or registry, no batch primitive, no index or cohort, no persisted proposal or outcome, no history for an evaluation or a refusal, no thread, and no schema change |

**The properties it was judged on.** A proposed transition changes nothing until a tick commits it; a
committed birth or death is exactly the canonical transaction and nothing else; a refused proposal
leaves no identity allocated, no count moved, no membership changed and no fact appended; two
proposals that conflict are settled by proposal order and never double-applied, and reversing the order
commits both; the commit order is the proposal order rather than any hash order; a draw depends on the
subject and not on the order the subjects were visited; a reload at the same tick draws the same
numbers; facts are appended only for committed transitions; the count never moves without an identity
behind it; a world runs with no subsystem registered at all; and the seam asks the physical world
nothing (`DemographicSeamTest`).

**The audit it started with answered the two questions the slice existed to ask.** Does demographic
policy fit the existing subsystem abstraction? Yes — cadence, `order()`, the shared boundary, the
stateless randomness and the atomic transactions all already exist, so the missing mechanism was one
channel rather than a framework. And is a batch primitive already required? No — a window of *k*
transitions costs *k* canonical transactions (8.7 ms a birth, 7.9 ms a death at 100,000 identities),
which is affordable for the rules A4 and A5 are authorized to be, so no bulk operation was invented and
the trigger that would earn one is recorded in the ADR instead.

**Routed, not researched.** A3 was the second slice to start at [docs/README.md](README.md) and follow
the demographic/lifecycle route. The route carried it: the execution model, the five subsystems, the
birth and death transactions, the demographic-authority contract and the randomness law were all named
where it sent the reader, and no route defect was found.

**One thing this slice deliberately does not close.** A subsystem can still reach `context.persons()`
and write through it — that is Roadmap I's contract for the five subsystems whose job is to write, and
A3 did not reopen it. What A3 did is make the demographic path structurally narrow and give the
canonical one a name, so that a demographic rule mutating people directly is visible in a diff rather
than a count that quietly drifts.

### A4.4 as decomposed by its research

A4.4 was roadmapped as *a name for a person a rule creates*, and A4.4.1 exists because that framing was
asking the wrong question. The blocker was never "the model cannot generate a name"; it was "the birth
transaction requires one, and a grounded simulator must not invent a culturally meaningful one". Those are
different problems, and only the second is real — and it is answered by **not requiring the name at all**
rather than by generating one.

`COMPLETE / FROZEN` for the research ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)). **What it
delivered is a definition, a rejection, and a measured number** — and no naming behaviour whatsoever.

| | |
| --- | --- |
| **The audit** | Every production site that reads `Person.name` was located and there are only the obvious ones: it is stored at creation, printed in a duplicate-**id** message, quoted in four command replies, printed on one `person info` line and one `household info` line, written to an entity's custom name and never read back, and written to the file as a mandatory string. **No index, no lookup, no uniqueness rule, no hash key, no read-back, and no gametest asserts on one** |
| **What it found** | A name is **metadata**. `PersonId` is the whole of machine identity. `PersonProjectionMetadata` carries only an id and an epoch, so the physical layer never needed a name either. And the repository had **already decided this** — [ADR-0004](adr/0004-settlements.md) point 4 says "names are not identity… two settlements may share a name", and its rejected alternatives give the reason. That reasoning was never generalised to `Person`, which has satisfied it by accident rather than by decision |
| **Where the requirement came from** | [`ROADMAP.md` §10a](ROADMAP.md#10a-the-roadmap-i-freeze-record) criterion 2: "the model cannot assert a human it cannot name". Read exactly, that is a claim about *reference* — and the pointer is the `PersonId` the transaction allocates, not a string |
| **Direction A — a technical label in `name`** | **Rejected.** It is the smallest change, which is why it is dangerous: it puts a fabricated human name into the field 186 real people hold real names in, in `PersonBorn` snapshots that outlive the era, with no rename operation to undo it. A4.1's proposal to derive the label from an already-allocated id is **withdrawn** |
| **Direction B — `Optional<String> name`** | **The decision.** Absence means unknown, permanently, exactly as an unknown birth tick is an absent tick. It matches the three optional fields already in the record |
| **Direction C — a separate stored display label** | **Rejected as a field, kept as a rendering.** A technical label is derivable from `PersonId` at display time, so storing one would be a second value competing to say the same thing — the defect this repository already refuses twice. No `label` field exists or is planned; a renderer with no name shows `Person #186` and writes it nowhere |
| **Direction D — a provisional name plus a rename** | **Rejected as direction A plus debt.** It is the option that looks most careful and is least truthful: the file would *temporarily* hold a fabricated human name, history would capture it, and nothing could tell a placeholder from a name. Unknown is cheaper and more honest than a placeholder |
| **The allocation circularity dissolves** | A4.1's blocker was that a label needs an id that does not exist until the commit, while a refused birth must consume none. **No label is stored, so no label has to exist before the commit** — the caller states a name or states there is none, and the fallback is derived *after* the commit. No id reservation, no prospective id, no second allocator. A strictly better answer than A4.3 had to reach for the same class of problem, and the reason is that there a value had to be *drawn* and here it is either known or absent |
| **The reopening** | **`ROADMAP I SURFACE REOPENED BY EVIDENCE`.** The smallest required change is the **type of one argument**: `birthPerson`'s name becomes `Optional<String>`. Every condition, the atomicity, the single fact, the refusal behaviour and the transaction's shape are untouched, and the invariant the requirement protected is carried by the id the transaction allocates. Nothing broader reopens |
| **Uniqueness** | Names are **not** unique and never were — no code refused a duplicate. That is now written down for `Person` in the words [ADR-0004](adr/0004-settlements.md) used for `Settlement`, and **no unique-name generation is introduced** |
| **Immutability** | Preserved, and the reservation recorded rather than acted on: a rename may be earned later, it would be safe by construction because a `Person` is never a `Set` member or a map key, and it would still need its own decision on a frozen record |
| **What it did not do** | no generator, no name list, no culture, language, religion or ethnicity, no given/family/lineage structure, no patronymic, matronymic, clan name, title, alias or nickname, no transliteration, no rename, no rendering change and no schema change |

**The number that settles the objection.** The obvious reason to keep the name mandatory is cost, and it does
not survive measurement. `MeasureOptionalPersonNameCostTest` reproduces `Person`'s component list and varies
only the name: a **present** `Optional<String>` adds **+15.9 / +18.8 / +16.1 B** at 10k / 100k / 1M, and an
**empty** one **removes 48.1 / 47.9 / 48.9 B** — the string a nameless person does not carry. Against the recorded
≈420 B per identity and the 1,271 MiB prepared candidate, the named case is **3.8% and 1.2%** and the unnamed
case is **−11.6% and −3.7%**. **A world in which nobody has a name is cheaper than today's world.** The decision
was therefore never "is absence affordable" but "is a fabricated name affordable", and that has no price.
The full figures are in [PERFORMANCE.md](PERFORMANCE.md#measured-what-a-persons-name-costs-and-what-its-absence-saves).

**The properties it was judged on.** Two people may carry the same name and remain two people; no two distinct
people are equal records, so collecting them cannot collapse one into another; nothing addresses a person by a
name; a name is never derived from the id, the settlement, the sex or the clock; every transition a person
undergoes — a parent link, a spouse link, an occupation, a death — returns the same name; the model accepts a
string that is not a human name at all, which is exactly why a generator cannot honestly supply one;
`PersonBorn` still has two components and reaches the name only through the newborn's own snapshot; `PersonId` is
`max(existing) + 1` and the only identity allocated; and a blank name is refused before anything is written.
Nine cases in `PersonNameSemanticsTest`, all of which pass against the code **as it stands** — the class asserts
nothing new, and exists so that the next change cannot reverse the audit by accident.

**The fertility consequence, which is the point.** A4.6 can now write the rule. A fertility window knows that two
people had a child; it does not know, and cannot know, what anybody is called. So the rule draws the newborn's
biology from the pair it already has and passes an absent name. The child exists with an id, a birth time, two
parents, a household, a count and one fact — **and no name**, which is the honest state rather than a gap to be
filled later by a generator. **No cultural naming system is required for A4.6 and none is authorized by this
record.**

**A note on the route, because the slice found one.** A reader sent to [docs/README.md](README.md) by the
demographic/lifecycle route had no way to learn that a person's name is metadata, that it is not unique, or that
`PersonId` is the whole of identity — the route named the person, the birth transaction and the identity
authority, and nothing about the label. The route now says it, and the naming question is on it.

### A4 as decomposed by its research

`A4.1` is `COMPLETE / FROZEN` ([ADR-0039](adr/0039-fertility-v1.md)). It was authorized `R&D FIRST` — "who
may have a child, how often, and what eligibility reads; including whether the model needs a biological
distinction it does not have" — and it answered all of that without writing a line of policy, because the
measurements it took earned **prerequisites instead of a slice**.

| Slice | Purpose | Status |
| --- | --- | --- |
| A4.1 — Fertility V1 research | Decide the contract: who is even a candidate, how often fertility is evaluated, what deterministic inputs decide a birth, and whether the resulting volume can be committed | `COMPLETE / FROZEN` — [ADR-0039](adr/0039-fertility-v1.md); two harnesses committed, no production code |
| A4.2 — Reproductive identity | The ontology A4.1's own record named as missing: whether the durable human record must state a person's reproductive biology for a later natural birth to be biologically coherent, and if so in what representation, with what unknown, and at what cost | `COMPLETE / FROZEN` — [ADR-0040](adr/0040-reproductive-identity.md); one harness committed, no production state |
| A4.3 — Reproductive identity, implemented | The decided field: `Optional<BiologicalSex>` on `Person`, the `sex` codec field, schema 21 with absence read as unknown, a stated value at birth and at operator-created identities, and the operator line | `COMPLETE / FROZEN` — [ADR-0040](adr/0040-reproductive-identity.md) [as built](adr/0040-reproductive-identity.md#a43-as-built); the era's first implemented reopening of a frozen Roadmap I surface |
| A4.4 — A name for a person a rule creates | **Reframed by its own research, 2026-09-28** — see [A4.4.1](#a44-as-decomposed-by-its-research) below. The roadmapped subject was a model-owned *provision* of a name; the premise behind it turned out to be false, because a name is a label and a label is not required to identify or to refer to anybody | **decomposed into A4.4.1 and A4.4.2**; the name *provision* it asked for is recorded as not needed |
| A4.4.1 — Name and identity-label semantics | The question the framing was hiding: what does `Person.name` actually mean, is it identity or metadata, and may it be honestly absent for a person a rule creates | `COMPLETE / FROZEN` — [ADR-0041](adr/0041-name-and-identity-label-semantics.md); one harness and one characterization test committed, no production change |
| A4.4.2 — A person a rule creates may have no name | Implement ADR-0041: `Optional<String> name`, `people[].name` optional at schema 22 with a stamp-only step, `birthPerson`'s name argument optional, `person info` printing an honest `name: unknown` | `COMPLETE / FROZEN` — [ADR-0041](adr/0041-name-and-identity-label-semantics.md) [as built](adr/0041-name-and-identity-label-semantics.md#a442-as-built); the era's second implemented reopening of a frozen Roadmap I surface |
| A4.5 — The batched birth commit | The batch A3 recorded a trigger for, now earned by measurement: one commit for a window of births — identities, memberships, each affected settlement's count and one fact per child — with a committed-or-refused outcome per proposal | `COMPLETE / FROZEN` — [ADR-0042](adr/0042-batched-canonical-birth.md) [as built](#a45-as-built); one rule with two entry shapes, staged publication, and a measured 870× at the window A4.1 called a prerequisite |
| A4.6 — Fertility V1 policy | The rule itself: an existing canonical pair, compatible biology, its own age window, one addressable draw per window, spacing derived from the pair's children | `COMPLETE / FROZEN` — [ADR-0043](adr/0043-fertility-v1-policy.md) [as built](#a46-as-built); the first registered demographic rule, a hazard chosen by a four-build sweep, 398 real children in one window at a million identities for 0.27–0.53 s every ten real hours, and a named trigger for reopening the snapshot rebuild |
| A5.1 — Mortality V1 R&D | What a background mortality rule may mean, what a cause is when nobody knows one, what age risk may be without `LifeStage` owning it, what an unknown age does, and what a death costs | `COMPLETE / FROZEN` — [ADR-0044](adr/0044-mortality-v1-research.md) [as researched](#a51-as-researched), checkpoint `188b3b1`; no policy, no subsystem, no autonomous death, two harnesses, and a measured reason the batch must come first |
| A5.2 — Batched canonical death commit | The batch ADR-0044 measured the need for: one commit for a window of deaths, one rebuild per owning collection, a refused death consuming neither an identity nor a count | `COMPLETE / FROZEN` — [ADR-0045](adr/0045-batched-canonical-death.md) [as built](#a52-as-built), checkpoint `1f8af52`; one rule with two entry shapes, a sequential duplicate refused as a duplicate, **zero household, spouse and parent writes**, and 100 deaths at a million identities from ~24–31 s to **174–563 ms** across three runs |
| A5.3 — Mortality V1 policy | The rule on the shapes A5.1 decided, with its own calibration sweep and boundary tests | `COMPLETE / FROZEN` — [ADR-0044](adr/0044-mortality-v1-research.md) [§12](adr/0044-mortality-v1-research.md#12-a53-as-built) and [as built](#a53-as-built); the production table **reproduces the researched curve exactly**, the unknown-age constant A5.1 left unwritten is now **8,000 ppm** by [§11](adr/0044-mortality-v1-research.md#11-amendment-the-unknown-age-constant), and the measured boundary changed the A4.6 snapshot-debt decision to **B** |

**The four answers.** *Who is a candidate?* An existing **canonical pair** — not a person and not a
household — identified by the lower endpoint's id, with both members alive, both with a known birth inside
A4's own 16-to-45-year window, and both in the **same household**, since one household has to receive the
child and the model has no tie-break between two. *How often?* A **30-day window**; the discovery pass costs
37–77 ms at a million identities and the day boundary it is compared against costs 973–1,113 ms **every
day**, so the cadence is what makes a whole-population pass affordable, not the traversal. *What decides?*
One addressed draw per pair per window through A3's seam, plus a derived spacing rule — the pair's most
recent child, assembled in the same pass — and no other input at all: no scarcity, no occupation, no
crowding. *Can the volume be committed?* **No.** A million identities hold ~25,000 eligible pairs, any rate
that produces a living population yields hundreds of births per window, and one canonical transaction per
birth costs 194–452 ms at a million — so a 500-birth window is ~150–225 seconds in one tick against a 50 ms
budget, where one batched commit is the 246–383 ms the existing cohort path already demonstrates.

**Two prerequisites fell out, and one finding about A6.** A4.5 is the batch, which is a mechanism and no
policy. A4.4 is naming, which the era has deliberately not authorized — a position **A4.4.1 has since found
unnecessary rather than merely unauthorized**, because a name turned out to be a label rather than a
requirement (see below). And because a
fertility candidate needs a **known birth**, every identity created by `person create` or `person cohort`
can never be one: the development world holds 177 identities of which 176 have no birth time, so V1 would
find **zero** candidates there. A dated, paired population has to come from births and spouse links, which
is what A6's subject — how a world begins with people — is about, and this research recommends the era
reconsider that ordering rather than assume the live-world check will show something.

**A third prerequisite, found by attacking the first two.** A4.2 was authorized to ask whether the name
provision is the right next slice, and in answering it found the deeper gap underneath: **the durable human
record states no reproductive biology at all**, so a world can create a child from any two living people and
cannot afterwards say whether that birth was biologically coherent. For a grounded human-life simulator that
is a truthfulness defect in the model, not a missing feature in a rule, and it does not go away because
pregnancy is deferred. The research decided it rather than deferring it again
([ADR-0040](adr/0040-reproductive-identity.md)): one `Optional<BiologicalSex>` on `Person` whose **absence is
unknown**, over a three-value vocabulary that admits an atypical development so the representation is not a
trap; and — the part the fertility contract cares about — **whether two specific people could conceive is
fertility's predicate, not an invariant of the birth transaction**, because that transaction also serves a
founding population, operator tooling and imported history, and only one of those four has a notion of
biological compatibility. The measured cost is 23.4–24.7 B per identity, or **+23.6 MiB at a million** against
the 1,271 MiB prepared candidate, so ADR-0030's sparse-storage trigger does not fire and this is not the
storage redesign the blocker must not be used to smuggle in. It is, however, the **first reopening of a
frozen Roadmap I surface by this era**, on the fifth ground in [`ROADMAP.md` §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens)
— a ground §15 had predicted in advance by naming "a sex" as the cohort detail a real demographic caller
would eventually need. A4.3 is that decision implemented; nothing is implemented by the research itself
— see [A4.3 as built](#a43-as-built) below.

**The campaign's scale-risk sentence, measured.** This campaign's *Scale risks* paragraph says
demographic rules "must be
cohort-, household- or age-band-granular, boundary-cadenced and measured against the recorded day-boundary
figure". A4.1 measured both traversals: a household-first walk at a million identities costs 37.6 ms and
finds **8,334** of the 25,002 pairs — never cheaper than the 36.5–77.1 ms ordered pass, and narrower, because
sharing a household is an extra condition. What the measurement forces is the *boundary* part: the cadence
is the constraint, a whole-population pass is affordable exactly because it is rare, and a rule that
wanted to run it daily would have to index instead ([ADR-0039](adr/0039-fertility-v1.md) point 13).

**One authorization this research asked for, and A4.4.1 has since found unnecessary.** The non-goals below
say "no naming or surname policy", and that remains true of *policy*. But A4.1 read a rule that creates a
person as having to supply a name: the canonical birth transaction refuses without one, names are persisted
with no rename operation, and the core has no source for a name — so A4.4's subject became the *provision* of
one, and the authorization was recommended in [ADR-0039](adr/0039-fertility-v1.md) point 11 with its narrow
scope and its accepted cost. **A4.4.1 attacked that premise and found it false**, and the finding is worth more
than the authorization would have been
([ADR-0041](adr/0041-name-and-identity-label-semantics.md)): a name is a label, the model already refers to every
person it asserts by `PersonId`, and nothing in the codebase — no index, no lookup, no uniqueness rule, no
projection, no history fact — depends on a name being there. So a rule may create a person **whose name is
unknown**, the transaction is changed to let it say so, and **the authorization is recorded as not taken *and not
needed* rather than merely deferred.** The non-goals are left exactly as written. What remains is not a naming
law but a type and a schema change, which is A4.4.2.

**Exit gate.** With no operator, no player and nothing loaded: a settlement's population changes over
simulated years, every change reaches the model as a `Person` transition through the existing
transactions, the compatibility count stays a projection of them, the same seed and the same world
produce the same lives in the same order, and a decade of unattended running at the target scale stays
inside the recorded budgets.

**One dependency this gate deliberately does not claim, found by attacking it.** "Sustains multiple
generations" reads as though a *second* generation can reproduce, and that requires a pairing to be
able to form — which is `Roadmap II / Campaign B`'s B1, not this campaign's. A population that turns
over because its people age, bear children and die is Campaign A's; a family that continues because
its children pair is Campaign B's, and the **era's** criterion 1 ([§8](#8-the-roadmap-ii-exit-gate))
is what requires both. A's gate above is therefore satisfiable without B, and it is written that way
rather than asserting a generational outcome A cannot produce alone.

**Explicit non-goals.** No politics, culture, religion, disease or health state. No migration
(`Roadmap II / Campaign E` owns movement). No economy (`Roadmap II / Campaign F`). No household
formation (`Roadmap II / Campaign B`). No player-facing UI, no naming or surname policy, no
inheritance, no funerals or graves.

**Scale risks.** The obvious wrong implementation of fertility and mortality is a daily pass over every
identity, which at a million identities is exactly the ordinary path Roadmap I refused to create. Both
rules must be cohort-, household- or age-band-granular, boundary-cadenced and measured against the
recorded day-boundary figure. Second: a birth or death over decades makes history grow in a way
Roadmap I has never had to carry (the file is monolithic and history is not paged), which is the first
time [§10](#10-roadmap-i-limitations-and-the-trigger-each-becomes)'s history trigger comes close to
firing. Third: a death is the first event that must restructure *other* records (a spouse, a household,
an occupation) and therefore the first multi-subject transaction in the model.

**Roadmap I surfaces it depends on.** The `Person` record and its identity/liveness semantics
(frozen); the birth and logical-death transactions
([ADR-0017](adr/0017-birth-transaction.md), [0018](adr/0018-logical-death.md)); the demographic
authority contract ([ADR-0035](adr/0035-demographic-authority.md)); `SimulationRandom`
([ADR-0010](adr/0010-deterministic-randomness.md)); the batched whole-world commit shape; the
day-boundary and capture measurements.

**Evidence that could reorder it.** If B, C or E turns out to need a representation A has not decided
(a health state, a pairing state, an age band with semantics), that need is real evidence and reorders
A's remaining slices. If A1's decision turns out to change the meaning of an existing measurement,
that is a reopening candidate for a frozen surface and must go through
[ROADMAP.md §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens).

### A4.3 as built

`COMPLETE / FROZEN`. **What it delivered is one optional field, its persistence, and a stated value at every
place a person is created** — and one correction, which is the most useful thing in the slice. A person now
says, truthfully, what the model knows about their biology or that it does not know it; a birth records that
along with identity, parents, household, count and fact in the same transaction; and a saved world keeps it.

| | |
| --- | --- |
| **The decision** | [ADR-0040](adr/0040-reproductive-identity.md) remains governing — nothing in the implementation went past it, so there is no implementation ADR. The [as-built section](adr/0040-reproductive-identity.md#a43-as-built) is the record of what the code does |
| **The value** | `BiologicalSex` — `MALE`, `FEMALE`, `INTERSEX`, persisted `male` / `female` / `intersex`. **Unknown is the absence of the field and is never a fourth constant.** `INTERSEX` exists so a person whose development is not one of the two typical ones is recorded rather than filed under one of them or as unknown, both of which would be false — and **no rule may read a single capability off it** |
| **The field** | `Optional<BiologicalSex> biologicalSex`, the twelfth component of `Person`, immutable with no setter, carried through every existing mutator. It is a coarse biological classification and **nothing else**: not gender identity, not a social gender role, not legal sex, not fertility eligibility, not gestational capability, not health |
| **The schema** | **21**, with `people[].sex` omitted when unknown. The 20 → 21 step is a pure `stampAs(21, data)` — it stamps the version, invents no value, and derives nothing from the clock or the file's contents. An unknown name in the file is a decode failure, so a value this build does not know cannot be quietly read as a different one |
| **The creation APIs** | every path that asserts a new person now takes the value explicitly — `Persons.create`, `createCohort` (via `PersonDraft`), `createBorn`, `createPerson`, `createPeople`, `birthPerson` — and **no overload picks one**. A caller with nothing to say passes an explicit unknown, which is a statement, not a fallback. `person create`, `person cohort` and `person birth` all take a required `<sex>` argument with an explicit `unknown` keyword, and a missing or misspelled argument is a parse error |
| **The birth transaction** | unchanged except for the new argument, and still enforcing only its own parent invariants. **It does not judge a parent pair's biological classification**, because it also serves a founding population, an import and operator tooling, and only one of those four callers has a notion of compatibility. A refused birth consumes no id, no assignment, no membership, no count and no fact |
| **The history** | `PersonBorn` is unchanged and still has two components: it already snapshots the whole newborn `Person`, so the value rides along inside a snapshot that was always there. No second representation, and no sex invented for a fact that predates the field |
| **The correction, and it is the reason this section exists** | [ADR-0040](adr/0040-reproductive-identity.md) point 9 said the future draw would be addressed by **the newborn's own id**. That is impossible, and the API said so: the id does not exist until the transaction allocates it, and a refused birth allocates none — so an id-addressed draw would make a newborn's biology depend on whether its own proposal was accepted. A4.3 adopted **direction A**: the address is **(canonical pair id, window boundary tick, the pair's birth ordinal within that window)**, three inputs that exist before `birthPerson` is called. No id-reservation mechanism was added to obtain a convenient address, and the ADR's text is marked where it was wrong rather than quietly rewritten |
| **What it did not do** | no frequency, distribution, draw or stream; no compatibility predicate; no pregnancy, genetics, naming, batch commit or health; no social or legal reading in either direction; no Campaign B behaviour |

**The properties it was judged on.** Each concrete value is creatable and birthable; unknown is creatable and
birthable and is never a default; a cohort mixes known and unknown without inventing a distribution; the value
survives occupation, placement, death and save/restart unchanged; **a name, a parent slot, a spouse position,
a household role, an occupation, a settlement, an age and a creation order each fail to produce one**; a refused
creation and a refused birth each consume no id, no assignment, no fact and no count; two `FEMALE` parents and
a `MALE` newborn commit, because the transaction does not own compatibility; a schema-20 world loads with every
legacy person unknown and produces no population correction, no identity and no fact; a schema-21 world
round-trips all three values *and* unknown, and re-reading its people in any order changes nothing; the
vocabulary has three members, `byPersistedId` refuses `unknown`, `MALE` and the empty string, and no `Persons`
method contains the word "sex". 916 tests, no failures, `:simulation` still Minecraft-free
([`ReproductiveIdentityTest`](TESTING.md#core-unit-tests)).

**The real server, because persistence and operator output both changed.** A schema-20 world was started on a
dedicated server, upgraded once, and reported **all 177 pre-existing persons as `biological sex: unknown`** with
**zero population corrections and no new history** — the legacy identities were not rewritten to make the world
look populated with values. Deliberate fixtures were then created by command: known male, female and intersex,
and an explicit `unknown`; a birth with a female newborn, a birth with an unknown one, and a birth whose two
recorded parents are both male — all committed. `save-all` promoted one candidate, the restart reported
**schema v21 with 186 persons and no second upgrade line**, and every value came back exactly, unknown still
unknown.

#### Roadmap I Person/persistence surface REOPENED BY EVIDENCE

Recorded here rather than implied, because [`ROADMAP.md` §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens)
requires a reopening to be written down and §15 had named this caller in advance. **Roadmap I's history is not
rewritten**: nothing below changes a Roadmap I decision, and `Person`'s identity, kinship, temporal, location,
occupation and death semantics are exactly as that era left them.

- **Evidence.** `ROADMAP.md` §15 lists, as a thing that would falsify Roadmap I, "a real demographic caller that
  needs detail on a cohort member — an age, a sex, a household — would change the draft's shape and reopen E3".
  A1 answered the *age* half by deriving an age from a stored birth tick. **A4.1 is the caller for the *sex* half**,
  and it is the first time that entry has fired: a fertility rule that must decide whether a pair could conceive
  has no fact to read, and a world that can create a child from any two living people and cannot afterwards say
  whether that birth was coherent is a truthfulness defect in the model, not a missing feature in a rule.
- **Smallest change.** **One optional immutable field on a frozen record, plus its persistence plumbing.** A
  three-value enum, one `Optional` component carried through the mutators that already existed, one optional
  codec field, one version stamp, a required argument on three commands, and the argument the birth transaction
  and the A3 seam already needed a place for. **No new capability, no second field, no derived copy, no index,
  no new record shape, no new operation, no thread and no framework.**
- **Re-verification.** The four things a reopening of a frozen surface has to earn back, each checked rather than
  asserted. **Identity**: a person is still `max(existing) + 1`, still independent of any entity UUID, still the
  same record the persistence authority means. **Persistence**: schema 20 loads, every legacy person is unknown,
  the migration is a pure stamp, schema 21 round-trips known *and* unknown, restore order is irrelevant, and a
  restart on a real server changed no value. **Demographic authority**: the count is still a projection of the
  identities, and the upgrade produced **no population correction** — the check the whole reopening could
  most easily have broken. **Scale boundary**: the measured +7.6–8.7 B bare and +23.4–24.7 B stored per
  identity stands, 0.7%–1.9% of the 1,271 MiB prepared candidate at a million, and **ADR-0030's sparse-storage
  trigger still does not fire** — a field every person carries is the opposite of sparse detail, so this is not
  the storage redesign the blocker must not be used to smuggle in.

### A4.4.2 as built

`COMPLETE / FROZEN`. **What it delivered is one field becoming optional, and the removal of an invariant that
existed for no reason the model could still name.** A person may now be created, born and saved with no
human name at all, and the world says so honestly rather than inventing one. Nothing else about identity,
birth, history or projection moved.

| | |
| --- | --- |
| **The decision** | [ADR-0041](adr/0041-name-and-identity-label-semantics.md) remains governing — the implementation went no further than the research specified, so there is no second ADR. The [as-built section](adr/0041-name-and-identity-label-semantics.md#a442-as-built) is the record of what the code does |
| **The representation** | `Optional<String> name` on `Person`, and **no second field of any kind**: not a technical label, not a display label, not an `UNKNOWN` string, not a placeholder. The `Person #186` form a surface shows for somebody it cannot name is **derived from `PersonId` at render time and written nowhere** |
| **The validation** | unchanged for a name that is present — strip, refuse blank, refuse over 64 characters, refuse control characters — and the distinction is load-bearing: `Optional.of("")` is **refused**, not quietly read as unknown. Unknown is stated structurally by the caller. A null `Optional` is refused like any other record component |
| **The schema** | **22**, with `people[].name` omitted when there is none. The 21 → 22 step is a pure `stampAs(22, data)`: it stamps the version and **touches no person at all**. A schema-21 world was one in which nobody was ever unnamed, so every name stays known and exactly as written, and a name that is present but malformed still fails rather than decoding as unknown |
| **The creation APIs** | `PersonDraft` and `DemographicTransition.Birth` take `Optional<String>` and have no convenience form. `Persons.create`, `createBorn`, `WorldSimulation.createPerson` and `birthPerson` each keep a `String` overload that is the **operator-assertion** path — it wraps what the caller supplied and invents nothing — and the `Optional` form beside it |
| **The birth transaction** | unchanged but for the argument's type. An unnamed birth commits identity, biological sex, parents, household, population and `PersonBorn` in the same atomic transaction a named one does, and **no birth condition requires a known name**. A refused unnamed birth consumes no id, no membership, no count and no fact, and a blank name is refused rather than becoming an unnamed birth |
| **The history** | `PersonBorn` is unchanged at `(at, newborn)`. The name rides inside the newborn snapshot that was always there, an unnamed newborn's history contains no human name at all, and **no derived label reaches a record or a fact** |
| **The projection** | a named person is labelled with their name unchanged; an unnamed one gets `Person #<id>`, computed in the adapter at materialisation time. It is never read back — the only entity-to-person link is `PersonProjectionMetadata`, which holds an id and an epoch — so **the projection stays one-way reconciliation and a label can never become canonical truth** |
| **The operator surface** | deliberately **unchanged in ergonomics**: `person create`, `person cohort` and `person birth` still require a `<name>`, because an operator creating somebody is asserting that name. The difference is that a simulation-created person is no longer forced into the same shape. `person info` prints `name: unknown`, and a sentence that needs to refer to somebody prints `Person #<id> (name unknown)` |
| **Uniqueness** | none, and none introduced. The dev world ends this slice with 99 people called `Settler`, five called `Extra` and two called `A4Male`; `PersonId` is the identity, and a name was never a key |
| **What it did not do** | no generator, no cultural or ethnic content, no surname, patronymic, title, alias or language system, no rename — there is still no `withName`, no `rename` and no `assignName`, and a known name is as immutable as it was — and no batch commit, fertility policy, pregnancy, genetics or health |

**The properties it was judged on.** A known and an unknown person are both creatable; a present name is
trimmed exactly as before; **`Optional.of("")`, `Optional.of(" ")`, an over-long name and a
control-character name are each refused rather than downgraded**; a refused creation consumes no identity and
leaves no half-made person behind; a cohort mixes known and unknown with no distribution invented, and one
invalid draft fails the whole batch; a named and an unnamed birth each commit the same transaction; a refused
unnamed birth consumes nothing; a blank named birth is refused rather than becoming an unnamed one; two people
may share a name and stay two people; no transition revises a name or fills in an absent one; a shuffled
restore changes nobody's name and keeps the absent absent; **no `Person #id` string appears in a record or in
history**; the A3 seam proposes and commits a real unnamed child, and refuses the same births for the same
reasons; `Person`'s name component is `Optional<String>` exactly as the A4.4.1 harness priced it. 958 tests,
no failures, `:simulation` still Minecraft-free.

**The real server, because schema, persistence and presentation all changed.** The dedicated dev world was a
genuine schema-21 file with 186 people and 18 facts, and it loaded and upgraded **once**
(`Upgraded simulation data from schema v21 to v22`) reporting **data schema v22, 186 person(s), 18 historical
fact(s), `population correction(s)=0`** — no identity added, none removed, no count moved. **Every one of the
186 identities was then read back over RCON and none was unknown**: 80 distinct names, with the duplicates
intact. `save-all` promoted the prepared file, the restart reported **schema v22 with 186 persons and 18 facts
and no second upgrade line**, and the same 186 names came back with the same 80 distinct values and the same
duplicate counts. No person was rewritten to make the world look better named.

### Roadmap I Person/persistence surface REOPENED BY EVIDENCE — second occurrence

Recorded for the same reason as A4.3's, and **narrower than that one**: A4.3 added a field, this removed an
invariant. [`ROADMAP.md` §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) requires it to
be written down. **Roadmap I's history is not rewritten.**

- **Evidence.** A4.6 is a rule, and a rule that creates a person must supply that person's data before the
  canonical transaction commits. `birthPerson` required a `String` name, so the first autonomous
  Person-creating caller would have had to **invent a culturally meaningful human name** to satisfy a
  signature — in a simulator that has no naming culture, and whose own law is that unknown beats fabricated.
  The requirement was a **Roadmap I §10a artefact**: "the model cannot assert a human it cannot name", read
  literally as a claim about a name, when the pointer the model actually uses has always been the `PersonId`
  the transaction allocates. **A4.4.1 established this by audit**, finding no index, no lookup, no uniqueness
  rule and no reader of the name anywhere in production.
- **Smallest change.** **One required `String` becomes optional metadata; no identity model changes.** No new
  field, no new record shape, no new operation, no rename, no index, no thread, no framework. The `String`
  convenience overloads on the four creation methods are the operator-assertion path and are not a second
  representation — they wrap what the caller supplied.
- **Re-verification.** **Identity**: `PersonId` is unchanged and remains the whole of machine identity; no
  collection, lookup, equality or projection link reads a name. **Persistence**: schema 21 loads, every legacy
  name is identical, the step is a pure stamp, schema 22 round-trips known *and* absent, a malformed present name
  is a decode failure, and a real restart changed nothing. **Person history**: `PersonBorn` still has two
  components and snapshots the newborn, so an unnamed birth is recorded as unnamed and no fallback enters
  history. **Demographic authority**: the count is still a projection of the identities and the upgrade
  produced **no population correction**. **Projection authority**: the label is computed in the adapter, never
  read back, and `PersonProjectionMetadata` still carries only `(PersonId, epoch)`. **Million-identity
  envelope**: the A4.4.1 measurement stands unchanged — **+16 B** for the present `Optional` wrapper and
  **−48.9 B** for an unnamed person against today's world — and **ADR-0030's sparse-storage trigger still does
  not fire**.

### A4.5 as built

`COMPLETE / FROZEN`. **What it delivered is one rule with two entry shapes, and a measurement that
makes the next slice decidable.** A window of births is now committed once instead of *k* times, and
what the window contains is exactly what the same births one at a time would have contained.

| | |
| --- | --- |
| **The decision** | [ADR-0042](adr/0042-batched-canonical-birth.md) is new, and is the era's first mechanism record — it does not re-decide what a birth is ([ADR-0017](adr/0017-birth-transaction.md) still governs that) but how many may commit at once. [ADR-0039](adr/0039-fertility-v1.md) point 10 specified the batch and implemented nothing |
| **One rule, two entry shapes** | `commitBirthBatch(List<Birth>)` is the rule; **`birthPerson` is that method with a list of one**, re-raising a refusal as the `IllegalArgumentException` its callers already catch. There is no second copy of any birth condition, so the two cannot drift. The batch returns **one outcome per proposal in proposal order** |
| **Validation** | every universal canonical birth condition, unchanged, and nothing added: the household exists, both parents exist, they are distinct, both are alive, a supplied name is one the model accepts, history can take a fact dated now. **It still does not judge a parent pair by their biology** — two recorded male parents and a female newborn commit, exactly as before |
| **Pre-batch state, decided and defended** | every proposal is judged against the state as it was when the call began, and for a run of births that is *provably* what one-at-a-time commits would give: a birth kills nobody; a newborn's id is allocated inside the run, so **no proposal can name a parent who does not yet exist** — the same circularity that made ADR-0040's proposed draw address impossible; each newborn belongs to no household until the commit; and every fact in the run is dated at the same tick |
| **Ids** | contiguous over the **accepted subset**, in accepted-input order. A refused proposal consumes no identity, so one refusal between two acceptances leaves no gap |
| **Staged publication** | three phases: judge every proposal, build every record and delta, then replace the four collections. **Nothing is published until every fallible step has already succeeded**, so a refused proposal — or a structural failure anywhere in the window — leaves the world exactly as it was rather than half a window applied. Publication order is unchanged from the single birth's: the demographic half first, so no intermediate state holds a count claiming a person who does not exist |
| **Households** | accepted births are grouped by the household they join, and `Households.addMembers` builds each affected household's **final** record and replaces the ordered list, the id map and the member index **once**. Member order is the existing contract, unchanged |
| **Settlements** | accepted births are summed per settlement and applied as **one delta map**. This needed no new method: `applyLivingPopulationChanges(Map)` was already the batch-shaped call, and the k×N was entirely in the caller passing a one-entry map per child |
| **History** | **one `PersonBorn` per committed child, in committed order.** A window is never collapsed into an aggregate fact. No history primitive was added and none was needed — `WorldHistory`'s backing list is mutable, so an append is an O(1) `ArrayList.add` and was already measured flat at single-digit microseconds. **That is a finding, not an assumption**: "immutable structures make k facts cost k×H" is exactly the reasoning that would have justified building one |
| **A3 ordering** | the seam batches **maximal contiguous runs of births** and commits a death as its own run, so ADR-0038's frozen contract is preserved exactly: a death proposed before a birth still refuses that birth, a birth proposed before a death is unaffected by it, and a death between two runs decides the second run and not the first. Staging a whole mixed window was considered and rejected — it would have bought a constant-factor saving on a window fertility does not produce, at the cost of the one ordering guarantee the seam exists to hold |
| **Single birth** | kept, and it is a delegation rather than a copy. The measured cost of that choice is a window of one being ~0.7–0.8× the one-at-a-time path at all three sizes — there is nothing to batch in a window of one, so it is the same work plus the harness's own variance — and it is worth paying for having one implementation |
| **What it did not do** | no fertility subsystem, no cadence, no rate, no eligibility, no compatibility, no spacing, no probability; **no batched death** (a death is one person commit and one O(1) append, and no caller batches them); no generic transaction framework; no worker-thread commit; no storage redesign |

**The measurement, which is the reason the slice exists.** The A4.1 harness now measures the *same
window twice on the same fixture* and asserts both produce the same world, so the comparison is
semantics-checked rather than timing-compared:

| identities | births | one at a time | batched | speedup | allocated one at a time | batched |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1 / 10 / 100 / 1,000 | 5.2 ms / 48.6 ms / 282.6 ms / 2,270.7 ms | 7.8 / 3.4 / 3.6 / 14.6 ms | 0.7× / 14.2× / 77.5× / 155.7× | 1.8 MiB / 17.8 / 178.6 / 1,913.6 | 1.8 / 1.8 / 2.0 / 3.6 MiB |
| 100,000 | 1 / 10 / 100 / 1,000 | 24.0 ms / 311.5 ms / 4,787.3 ms / 44,370.5 ms | 31.0 / 32.0 / 53.1 / **51.0 ms** | 0.8× / 9.7× / 90.2× / **870×** | 19.0 MiB / 189.6 / 1,896.7 / 19,041.2 | 19.0 / 19.0 / 19.1 / 20.7 MiB |
| 1,000,000 | 1 / 10 / 100 | 392.8 ms / 5,257.5 ms / 48,937.1 ms | 587.1 / 471.5 / **650.0 ms** | 0.7× / 11.2× / **75.3×** | 183.0 MiB / 1,830.4 / 18,305.0 | 183.0 / 183.1 / 183.2 MiB |

**A4.1 projected 150–225 seconds for a realistic fertility window at a million identities. The batched
cost of a hundred births there is 650 ms.** The allocation ratios — 9.9, 91.6, 533.6, 10.0, 99.2, 921.3
and 99.9 against *k* — are the structural proof that one rebuild per owning collection is what the
batch now pays, and **the harness fails below *k*/2**, so a future refactor returning to a per-child
rebuild breaks a measurement instead of passing silently. No production counter was added for this.

**The remaining bottleneck, stated rather than hidden.** A batched window at a million identities costs
**roughly half a second regardless of *k*** and allocates 183 MiB, because the single person and
household rebuild is irreducible under the current immutable snapshot design. **That is the number A4.6
has to size a fertility rate and cadence against**, and this slice does not claim it is good enough —
it claims the decision must be made against it rather than against A4.1's projection. Roadmap I's 50 ms
persistence budget is explicitly not the budget for a demographic transaction and is not invoked here.

### A4.6 as built

`COMPLETE / FROZEN`. **What it delivered is the first rule in this world that invents people, and a
measurement that says what that costs.** A4.5 built the commit; this built the caller, the constants and
the evidence that the constants are not taste.

**One flat hazard over a pair that already exists.** The candidate is a canonical spouse pair, its
identity is the endpoint carrying the link, and A4 **forms no pairs**. Eligible means: both alive, both
aged `16..44` on A4's own constants rather than `LifeStage.ADULT`, biology the model can read as one
`MALE` and one `FEMALE` in either order, one shared household, and no child inside 730 days. The
biology refusal is `BIOLOGY_INSUFFICIENT` — *the model cannot say*, never *a person cannot reproduce* —
and the age window deliberately coincides with adulthood at sixteen while differing from it everywhere
else, so the two cannot be silently coupled.

**The number was measured, not chosen.** A four-build sweep of the **production rule** at 50, 75, 100
and 125 per thousand produced 6.77, 7.95, 8.66 and 9.25 children per continuously-eligible pair over 24
years. The sweep's real finding is that **the hazard barely moves the output** — a 2.5× change gives 37%,
because the 730-day spacing is what binds — so the constant was chosen on headroom rather than
magnitude, and the lowest value that still produces visible births won.

**One window at the capacity target.** 398 real children, 69 ms of discovery and decision, 196 ms of
commit, **265 ms total**, every ten real hours — 720,000 ticks, one window per 30 logical days. Two
further runs of the same harness the same day gave 490 ms and 530 ms, with the counts and allocations
identical and only the timings different, so the honest figure is **0.27–0.53 s** and the decision
below is taken on the slowest one. A world with nothing to
decide costs 19.8 ms; a world where every pair is refused costs 89.6 ms. The snapshot rebuild is
**acceptable Roadmap II debt with a named trigger** — over 1 s at the target, or more than one
non-empty demographic commit in a single 30-day window, which is the shape that would actually waste
it.

**Three limits stated rather than papered over.** The newborn has **no name**; the newborn's
classification is an even split, so `INTERSEX` is never generated because V1 has not modelled its
frequency; and **a world whose fixed pairs age out stops producing children** — the sixty-year cohort
runs out in year 44 and the long-run harness asserts the empty decade. That is Campaign A behaving as
specified, and it is what A5, Campaign B and A6 exist to end.

**The falsification pass found a lie in a measurement, not in the rule.** Registering a sixth subsystem
left two measurement harnesses and one composition test still asserting a five-entry "production
subsystem list" that had quietly stopped being the production list — and **nothing failed**, because
each assertion compared a stale list with itself. The harnesses were corrected to the production set
rather than the assertion weakened, the day was re-measured with the sixth subsystem in it, and the
new figures sit beside the old ones. [ADR-0043](adr/0043-fertility-v1-policy.md) records why a shared
registration source was rejected instead — the assertion that was supposed to catch this could not
have caught it by construction, and neither could a constant.

**A4 is complete; Campaign A is not.** Fertility is one half of generational turnover. Mortality is the
other, and without it a living population cannot die and a world's growth is unbounded. See
[ADR-0043](adr/0043-fertility-v1-policy.md).

### A5.1 as researched

`COMPLETE / FROZEN` at `188b3b1`. **What it delivered is a decision about what mortality may mean, a measured reason it cannot be written yet, and no mortality at all.**

**No cause is recorded, and that is the decision rather than a gap.** A background hazard abstracts over illness, infection, accident, frailty and exposure, none of which this model simulates. A 74-year-old selected by a rising age hazard has not been established to have died *of old age*: **age is an input to risk, and a rule that recorded it as a cause would be reporting its own arithmetic as a finding about a person.** `PersonDied` gains nothing, and the names `OLD_AGE`, `DISEASE`, `NATURAL_CAUSES` and `STARVATION` are forbidden for exactly the reason a future disease or scarcity system will need them for itself.

**An unknown age gets its own hazard rather than immunity.** Direction A — excluding undated people — would make every operator-created identity **immortal, silently, forever**, because `person create` and `person cohort` store no birth time. That is a falsehood in a world that claims to be a living civilization, so an undated person instead faces one low age-independent rate. The compromise is stated rather than smoothed: an undated person faces *less* risk than a known-age infant, and it disappears as worlds are born rather than founded.

**Six age bands, and one of them exists because the measurement demanded it.** Bands are mortality's own, not `LifeStage`'s: `ELDER` is a description, not a mortality authority. The harness that chose them ran five candidate curves over 20,000 synthetic people for 95 years with the production addressed draw, and the finding that decided the shape was that **bands without an early-life region produce literally zero deaths under age one** — not few, none — which would make childhood a deathless zone in a grounded human-life simulator. A flat hazard was worse: mean age at death 39.5, a quarter of everyone dead before 15. The chosen curve survives to 1 at 0.988 and to 45 at 0.861, with a mean age at death of 58.4. All six numbers are **City States baseline model parameters**, not life tables.

**Cadence is 30 days, and the reason is what a cadence can express.** A window of *W* days can only express an annual hazard of at least `1/W`: yearly cannot express anything below certain death, 90 days cannot express childhood risk at all, and 30 days is the coarsest cadence that reaches down to 8.3%/yr. Age risk changes over years, so a coarse window is right on the phenomenon's own terms too. A pair is offered **12 opportunities a year**.

**The research found the next slice, and it was not the policy.** Candidate discovery is a plain read pass — **2.0 / 4.8 / 50.4 ms** at 10k / 100k / 1M, allocating nothing — so **no age index is earned**: 50 ms once per thirty days is not a hot path, and an index would be a second structure maintained on every birth and death. The commit is the problem. Production `recordLogicalDeath` costs a **flat ~0.2 / 20 / 190 ms per death** at the three sizes, flat in k, so a window is linear in deaths with a ruinous constant: **100 deaths at a million identities is a 19-second stall** and a thousand is over three minutes. A4 measured 398 births per window at that scale, and a mortality curve with a mean age at death of 58 applies to a world of that size — so a window of this order is already a scale a living civilization reaches, without assuming any balance between births and deaths, which Campaign A has not established — and **every plausible mortality policy needs the batch first**, and the cadence cannot help, because a rarer window has the same stall.

**So A5 decomposes as the measurement ordered it: A5.2, the batched canonical death commit, then A5.3, the policy.** No snapshot representation work is authorised — the batch removes the k, not the per-window rebuild, and the named trigger from ADR-0043 is unchanged. See [ADR-0044](adr/0044-mortality-v1-research.md).

### A5.2 as built

`COMPLETE / FROZEN` at `1f8af52`. **What it delivered is the same shape A4.5 delivered for births, on the one mechanism the previous slice measured to be unfit — and no mortality at all.** A window of deaths is now committed once instead of *k* times, and what the window contains is exactly what the same deaths one at a time would have contained.

| | |
| --- | --- |
| **The decision** | [ADR-0045](adr/0045-batched-canonical-death.md) is new, and mirrors [ADR-0042](adr/0042-batched-canonical-birth.md)'s law rather than re-deciding what a death is — [ADR-0018](adr/0018-logical-death.md) still governs that. ADR-0044 measured the need and specified the shape |
| **One rule, two entry shapes** | `commitDeathBatch(List<Death>)` is the rule; **`recordLogicalDeath` is that method with a list of one**, restoring `true` / `false` / `IllegalArgumentException` from the batch's own refusal reason rather than a second copy of the rule. There is no duplicated death validation anywhere, so the two shapes cannot drift |
| **The one thing a death batch does that a birth batch does not** | a death's validity depends on **earlier accepted deaths in the same run**, so a repeated id is refused with the same message a repeat across separate calls receives. `Death(10), Death(10), Death(11)` answers **Committed, Refused, Committed** — net `-2`, two facts, no duplicate history. Judging every proposal against pre-batch liveness would have killed one person twice, and that is the bug class batching creates here |
| **Validation** | unknown person refused, already-dead person refused, living person accepted, in every case carrying the transaction's own message; **the exception-catching scope did not widen**, so an `IllegalStateException` from the population contract still propagates rather than becoming a harmless refusal |
| **Ids** | **none are allocated.** Death creates no person, so there is no id, no gap, and a refused death consumes no identity, no count, no fact and no state. The contiguity question A4.5 has to answer does not arise |
| **Staged publication** | three phases: judge every proposal, build every dead record, per-settlement delta and fact, then publish. **The history guard is now consulted once before the first mutation, which closes a real hole the old path had**: `WorldHistory.record` *throws* on a backward-dated fact, and the previous single-death path had already killed the person and decremented the settlement before calling it |
| **Persons** | one new primitive, `recordDeathsBatch` — a narrow death-shaped batch, not a generic record-replacement framework. It resolves and checks every id, builds every dead record, and only then copies the index and rebuilds the creation-ordered list **once**. The dead records enter the index *before* the list is rebuilt from it, because the reverse order is a split-brain world; that bug was written and caught inside this slice |
| **Settlements** | accepted deaths grouped into a `SettlementId -> -count` map and applied through the existing `applyLivingPopulationChanges`, so **each affected settlement moves once** however many of its people died, and a settlement nobody died in does not move. No clamp, no reconciliation, no anonymous population |
| **Households, spouses, kinship** | **zero writes.** A dead person keeps their place in `Household.members` because that collection is a historical affiliation, and the one place a household is counted already asks `livingMembers`. The canonical spouse link and parent links are untouched — widowhood, dissolution and remarriage are Campaign B's and C's subjects |
| **History** | **one `PersonDied` per accepted death, in accepted-input order.** A hundred people who died are a hundred facts, never a summary. `PersonDied` still has exactly two components and a test asserts the count, so a future slice cannot quietly add a cause. `WorldHistory` was already O(1) to append and is unmodified |
| **A3 ordering** | the seam batches **maximal contiguous runs of deaths** exactly as it does births; a transition of the other type splits the run, and **the window is not partitioned by type**. `Birth, Death` commits both in order; `Death, Birth` has the birth refuse for a dead parent; `Death, Death, Birth, Death` batches the first two, gives the birth its own run judged against the state the deaths left, and starts a new run for the last |
| **Single death** | kept, and it is a delegation rather than a copy |
| **Persistence** | **no schema change.** A death was already fully representable, so save, restart and reconcile read **zero** population corrections after a batched multi-death commit, and the tests assert the corrections map is empty rather than inferring it |
| **What it did not do** | no mortality subsystem, no hazard, no cadence, no age band, no cause or killer, no household cleanup, no schema change, no generic transaction framework, no threading, and no change to the projection-fenced `recordPersonDeath` |

**The measurement, which is the reason the slice exists.** The A5.1 harness measures the *same window twice on the same fixture* — once one death at a time through the old path, once as one batch — so the comparison is semantics-checked rather than timing-compared. 80% of identities living, production path, best figures from the same task run.

| identities | deaths | one at a time | batched | speedup |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1 / 10 / 100 / 1,000 | 2.4 / 26.9 / 177 / 2,029 ms | 1.0 / 1.0 / 0.8 / 2.9 ms | 2.4× / 26.9× / 221× / 700× |
| 100,000 | 1 / 10 / 100 / 1,000 | 20.8 / 270 / 2,950 / 22,113 ms | 29.1 / 15.3 / 23.8 / 23.9 ms | 0.7× / 17.6× / 124× / 925× |
| 1,000,000 | 1 / 10 / 100 / 500 / 1,000 | 153 / 2,453 / **23,718** ms / ≈237 s / ≈2,370 s (derived) | 168 / 143 / **174** / **368** / **213** ms | 0.9× / 17.2× / **136×** / 644× / ≈1,100× |

(One run, and the run-to-run spread of the 1M row is set out immediately below it.)

**The structural result is that cost stopped tracking the identity count.** At a million identities the
batched window is 143–368 ms for 1 to 1,000 deaths — one rebuild, so the figure barely moves — where
the old path grew linearly with a constant of ~190 ms. **The k = 1 regression is reported rather than
hidden**: a single death through the batch measured 168 ms against 153 ms for the old path, a ~10%
difference that is within this document's recorded run-to-run spread. Both are one rebuild of the
people, and a faster one-death path is not worth a second implementation of a terminal transition. The
k = 500 row is absent at the two smaller sizes because the window is *cheaper* than a single death
there and the measurement is dominated by the fixture's own noise, not by the commit.

**The ratio is a range, and the range is recorded rather than hidden.** The harness was run three
times on the same shared Windows host before this slice froze, and the two figures that decide it
moved with the machine rather than with the code:

| 1M identities | run 1 | run 2 | run 3 |
| --- | ---: | ---: | ---: |
| one at a time, 100 deaths | 23,718 ms | 31,357 ms | 29,536 ms |
| batched, 100 deaths | 174 ms | 563 ms | 235 ms |
| speedup | 136× | 56× | 126× |

The honest claim is therefore **roughly 60–140× at a hundred deaths**, and what is invariant across
all three runs — the only thing the decision rests on — is the shape: one rebuild per window instead
of *k*. Quoting the best run alone would have measured the host.

**And the shape is asserted with an instrument the host cannot move.** The same harness measures
per-thread allocation for a hundred deaths on a hundred-thousand identity world and **fails** below a
`k/2` ratio, exactly as A4.5 does for births: measured **1,234.75 MiB one at a time against 12.40 MiB
in one batch, a ratio of 99.6**. A refactor back to per-death `replace` cannot pass a ratio of 100
against a threshold of 50 on any machine, so the claim this slice makes is one a future change has to
break deliberately.

**The cost envelope A5.3 may calibrate inside**, at a million identities per 30-day window: candidate
discovery **22.8 ms** (A5.1 recorded 2.0 / 4.8 / 50.4 ms at 10k / 100k / 1M and the discovery pass was
re-measured here at 2.2 / 5.5 / 22.8 ms, then at 2.2 / 8.6 / 32.9 ms on a third run — the 1M figure is
between 23 and 49 ms across three runs and **all are kept**, because a fertility window is a
multi-second cost and thirty milliseconds of discovery is not the number that decides anything), plus a
batched commit of 143 ms for ten deaths, **174 ms for a hundred**, 368 ms for five hundred and 213 ms
for a thousand — all from run 1, with the hundred-death window measuring 174 / 563 / 235 ms across the
three. Every one of those is a single measured rebuild, and **none of them is a per-death cost** — so a
mortality policy is now bounded by *how many people a window kills* rather than by what each death
costs.

**The remaining bottleneck is unchanged and is not addressed here.** The per-window rebuild still copies
the whole people index once, which is why a single death at a million identities is still ~150 ms
rather than instant. The batch removes the *k*; it does not remove the rebuild, the named trigger from
ADR-0043 stands, and this slice does not authorise touching it.

### A5.3 as built

`COMPLETE / FROZEN` at `d4f870d`. **What it delivered is the first rule in this world that can end a
person without being told to, and it delivers it as the residual rather than as an explanation.** The
decisions are
ADR-0044's; the constants are in one constants-only class; the calibration was verified rather than
re-researched; and the measured boundary changed a debt decision A4.6 had left open.

| | |
| --- | --- |
| **The policy surface** | `MortalityV1Policy` holds the cadence, six bands, the fallback, the stream and the denominator, and answers exactly three questions: which band, what is its annual hazard, what is its per-window hazard. **Every field is `static` and a test asserts it** — a policy that could hold state is a policy a crash could leave half-written. The private constructor throws, because this is a surface and not a thing |
| **The table is read, never restated** | the survival harness pulls the band table out of the policy through package-private accessors that return copies. A harness holding its own six numbers would look identical and prove nothing — it would keep reporting a beautiful curve for a policy the world no longer has. That is the A4.6 composition-drift bug in a new hat, and it is closed by construction rather than by vigilance |
| **Calibration verified, exactly** | production selects **the same people in the same windows as the researched candidate C** — same death list, same ages, same order, no tolerance anywhere. Survival 0.988 / 0.983 / 0.968 / 0.861 / 0.633 / 0.155 / 0.004 at ages 1 / 5 / 15 / 45 / 60 / 75 / 90, mean 58.4, median 62.0, 244 deaths under one |
| **The missing constant is now written** | ADR-0044 §3 decided that an undated person faces its own hazard and bounded it, but never wrote the number. A5.3 stopped, measured three candidates, and amended the record: **8,000 ppm/yr**, the highest value §3's own bound permits, chosen because the lower two make undated people effectively immortal in the long-lived development world. It is **not** justified by calling an undated person an average adult — nothing infers an age |
| **One band off-by-one, caught by its own test** | `bandFor` walks the edges downward so the open-ended 75+ band is reached before the one below can claim the age. It was written the other way first; the boundary test found that 75 was unreachable. Two characters, one whole band |
| **The rule reads three fields of a person** | `alive()`, `id()`, `birthAt()`. Not the name, the biological classification, the household, the spouse, the children, the occupation, the settlement's food or capacity, and not `LifeStage`. That is checkable by reading two classes rather than by trusting a comment, and it is what "background mortality" means here |
| **Cadence** | 30 logical days, derived as `30 * SimulationTime.TICKS_PER_DAY` rather than written as 720,000, on the same boundary as fertility deliberately. At 20 TPS that is 36,000 real seconds — **10 real hours** between windows — and both rules fire together by design |
| **Randomness** | one addressed draw at (seed, `0x6d6f7274_616c6974`, boundary tick, `PersonId`), in parts per million of a million, at the whole-parts division the curve was measured at. No cursor, no ordinal, no traversal position: walking the population backwards produces the same decision for the same person |
| **Order** | `ORDER = FertilitySubsystem.ORDER + 1`, and **the dispatcher refuses any other order** — a list that cannot be constructed cannot lose a birth to a tie-break. The parent-becomes-a-parent-and-dies-in-one-window case is pinned by a seed search for the *first* such window, which is what makes the reversed-order comparison sound |
| **Cause-less** | `PersonDied` still has exactly two components and a test counts them, so a later slice cannot quietly add a cause. The band enum contains a constant called `OLD_AGE`, and it is a hazard band that reaches no record: age is an input to risk, never a cause |
| **Household, spouse, kinship** | untouched. A dead person keeps their place in the household, their spouse link and their parent links. No widowhood, no dissolution, no reparenting — Campaign B's and C's subjects |
| **Loadedness** | zero players, zero embodied persons, all chunks unloaded. The seam it is handed cannot express a chunk, an entity or a distance, and the tests' `WorldView` throws from both methods |
| **Ids** | none allocated. A hundred and fifty windows of deaths move no identity and leave the next id exactly where it was |
| **No new index** | one pass in creation order, no age index, no living set, no bucket, no candidate cache. Per-identity cost is flat at ~0.4 µs across 10k / 100k / 1M, so the traversal is linear and there is nothing in it to fix |

**The measured boundary, phase by phase** (milliseconds, fastest of three runs, world constructed
outside every measured region; band spread 20% undated / 80% dated across all six bands).

| identities | scan | classify | draws | evaluate | A5.2 commit | whole tick | deaths |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1.2 | 2.1 | 4.2 | 1.4 | 3.6 | 5.9 | 17 |
| 100,000 | 4.1 | 13.6 | 15.3 | 15.2 | 28.8 | 35.0 | 158 |
| 1,000,000 | 7.7 | 32.1 | 87.0 | 133.5 | 341.4 | 434.5 | 1,451 |

**The commit is the boundary, and the draws are not.** At a million identities the addressed draws are
87 ms against a 341 ms commit: the randomness this slice exists to get right is a fifth of the cost,
and the cost is the rebuild A5.2 already knew about. A zero-death window is reported separately and
honestly: at 10,000 identities a window commits 17 deaths and at a million 1,451, so a quiet window at
those sizes is not rare but arithmetically unreachable. The zero-death and nonempty cases are measured
at 200 identities, where both occur, and the gap between them is the entire commit.

**A shared boundary is now two rebuilds, and the snapshot-debt decision changes.** A boundary carrying
both rules commits 1,453 births and 1,451 deaths at a million identities and costs **957 ms** against
372 ms for mortality alone. The 585 ms difference is the **birth** batch, not the death batch. A4.6
declared the rebuild acceptable debt with a named trigger; the measurement moves it to **B — a named
trigger for a future unified `Person` mutation batch, and not a blocker.** It is not A, because 957 ms
on the server thread against a 50 ms tick budget is not a fair price however rarely it happens; it is
not C, because no world here is near a million identities and the stall is bounded, periodic and
recovered. Amortised over 36,000 real seconds the shared boundary is twelve hundredths of a microsecond
per second, and **that figure is quoted only to be dismissed**: it is the number that would hide a
one-second stall if it were the only one. Merging birth and death into one transaction would reopen
A3, A4.5 and A5.2 semantics and is not authorised here. The full argument is ADR-0044
[§12.1](adr/0044-mortality-v1-research.md#121-the-snapshot-debt-decision).

**What it does not claim.** It does not claim births and deaths balance, and nothing in the model makes
them: the two rules are independently parameterised and the fixture is a synthetic identity population,
not a demography. It builds no age index, no living set and no candidate cache; A5.1's measurement
predicted one scan every thirty days would be cheap and A5.3's confirms it rather than contradicting it.

**The falsification pass found two more stale composition claims.** `DemographicSeamTest` and
`LifeStageTest` each owned a method called `productionSubsystems()` that had been true when written
and stopped being true when fertility and mortality were registered — the A4.6 bug, live, in two more
places. The seam test's list is now named for what it is (the five subsystems that predate the seam),
and `LifeStageTest`'s live claim is now made against all seven. A third finding: `LifeStageTest` forbade
the substrings "fertility" and "mortal" in a subsystem id, which was sound while no such subsystem
existed and became nonsense the moment both were — a name is not evidence of what a rule writes.

### A6.1 as researched

`COMPLETE / FROZEN` at `4d67768`. **What it delivered is the smallest truthful founding model, three
prerequisites that do not exist, and no founder at all.** The decisions are
[ADR-0046](adr/0046-founding-population-research.md); the numbers come from
`MeasureFoundingPopulationTest`, which runs the **production** fertility and mortality rules over
candidate populations and changes no production code.

**A founder is an identity that predates the record.** A known `birthAt`, and **no `PersonBorn` fact**:
a forty-year-old arriving at world-start is not a birth the simulation witnessed, and a fact claiming
forty simultaneous births at tick 0 would be a false statement about the past rather than a neutral
simplification. Founders therefore begin with no history, no parents and no names — and the
distinctions matter, because **"parent unknown" is not "had no parents"** and every parent link in a
founded world is one the simulation witnessed being made.

**The finding that stopped the slice is the clock.** A fresh world begins at `SimulationTime.ZERO`,
`SimulationTime` refuses a negative tick, and so a forty-year-old founder would need a birth time of
`-350,400,000`. **Every age in the founding table is currently unrepresentable.** The answer is a
positive world epoch, rounded up to a whole 30-day window so the cadence modulus still divides:
**974 windows = 701,280,000 ticks = 80.1 logical years**. It is rejected alternatives B (negative
ticks, a frozen invariant), C (a second age field, the duplication [ADR-0016](adr/0016-temporal-identity.md)
exists to prevent) and D (a second age representation, which is C). The cost is prose, not
correctness — and it is why the epoch is its own slice.

**The obvious idempotence guard was falsified, and the way it fails is worth recording.** "Found if
`Persons` is empty" is sound for extinction: nothing in this repository deletes a person, there is no
command and no migration that removes one, so an empty `Persons` really does mean no human has ever
existed. It fails on **legacy worlds** — a schema-22 world with a settlement and nobody in it is *by
content* identical to a fresh empty one, and the brief forbids seeding it. It also cannot be hung on
the code, because `onServerStarting` handles creation and loading through **one** path and
`SavedSimulationState` has no `isNew`. So the discriminator must be introduced, and the cheapest sound
form is a **stamp-only schema bump**: a file written at the current version was written by code that
knows about founding. **No new persisted field.** A persisted `founded` flag is the shape that goes
stale, and it is not needed.

**A fresh world also has no settlement**, and `createPerson` refuses a person whose settlement does not
exist, so "a world with humans and no operator" is currently impossible. A6 does not paper over it with
a hardcoded id; it states the dependency and leaves settlement founding to
[ADR-0004](adr/0004-settlements.md).

**The population model, chosen on measurement rather than taste.** Three age shapes were built and
compared on modelling properties, because this era has no standing to say what human populations look
like:

| shape | parameters | distinct ages | reproductive (16..44) | fertile pairs | synchrony |
| --- | ---: | ---: | ---: | ---: | --- |
| A uniform 0..80 | 2 | 81 | 32 | 12 | low |
| B weighted, by formula | 3 | 80 | 37 | 14 | low |
| **D stratified bands** | 7 | 69 | **44** | **17** | **none** |

D wins for two properties, not for its shape: the proportions are **exact at every size**, so twenty
founders contain the same distribution as two hundred, and the within-band spread gives no two founders
the same age, so nothing ages, reproduces or dies in lockstep. A household-template shape was **not
measured**, because a template is a family structure and family structure is Campaign B's. The weights
are **City States baseline model parameters and nothing else**.

**Determinism is stronger than seeded, and costs no stream.** Every field is a function of the
founder's **ordinal**, so two fresh worlds of the same size have the same demographic structure and the
size study compares models rather than seeds. An addressed draw keyed on the world seed would be needed
only if worlds were to vary structurally, and nothing requires that today. Ids are allocated afterwards
by the ordinary `max(existing) + 1` rule, and **none is reserved to seed anything**.

**The characterization, and the finding that is not the one expected.** Thirty-two seeds, production
rules, no Campaign B. A founded world **grows for about twenty-five years, becomes demographically
inert at about forty-five, and may or may not empty out by a century**:

| size | living at 25 | living at 45 | fertile pairs at 45 | extinct at year 100 |
| ---: | ---: | ---: | ---: | ---: |
| 20 | 28.1 | 20.7 | 0.0 | 27/32 (84%) |
| 50 | 68.2 | 51.9 | 0.0 | 17/32 (53%) |
| 100 | 140.0 | 107.5 | 0.0 | 7/32 (22%) |
| 200 | 282.8 | 216.3 | 0.0 | 1/32 (3%) |

**Fertile pairs reach zero at about year forty-five at every size, and that is a hard bound rather than
an observation**: Fertility V1 accepts ages 16..44, the youngest founding reproductive age is fifteen,
and so the last founding pair ages out thirty years later *whatever the population is*. A larger
founding population buys more pairs, not more time. Nothing in A6 can move that number, and any slice
that tried would be adding a pairing rule — which is Campaign B's, and which A6.1 explicitly refuses to
smuggle in. Extinction, by contrast, *is* size-dependent and arrives around year seventy-five.

So the honest description of a founded world is neither "it dies out" nor "it sustains itself": **a world
full of living, fertile-aged people who cannot reproduce** is a different condition from an empty one,
and it is the one that actually occurs. That is the strongest argument in the slice for why Campaign B
is not optional rather than merely next, and it is why the [Campaign A exit gate](#6-the-campaigns) is
written to ask for turnover and not for self-sustainment.

**Cost, measured at 20 / 50 / 100 / 200 / 1,000.** One commit versus the existing single-creation loop:
0.22 vs 0.84 ms, 0.23 vs 1.22, 0.39 vs 2.75, 0.82 vs 2.64, 3.04 vs 39.95 — a ratio of 3.2× at 20
founders rising to **13.1× at 1,000**. Household creation, membership and spouse wiring are all
sub-millisecond at 200 founders, so **only the identity commit is worth batching**; founding is a
one-time event and nothing else here is authorised on performance grounds. `Settlement.MAX_CAPACITY` is
500, so 1,000 founders is measured as the cost of the mechanism and not as a proposed world.

**A6 is four slices, because three prerequisites are exposed** — this was the brief's Direction 5:

| slice | what | why separate |
| --- | --- | --- |
| **A6.2** | a batched founding commit: one `Persons` primitive creating a population with **per-person** `birthAt` and no parents | `createCohort` carries no birth time and `createBornBatch` carries **one shared** time and requires parents; neither expresses a per-person-aged, parentless population |
| **A6.3** | fresh world bootstrap: the epoch, a settlement host, and the create/load discriminator | it reopens a frozen statement, it touches persistence, and it is the only slice that can re-found a world if the guard is wrong |
| **A6.4** | the founding population policy, committed on the create path | policy over a mechanism, and the smallest thing that can be deleted without breaking the world |

### A6.2 as built

`COMPLETE / FROZEN` — [ADR-0047](adr/0047-batched-founding-commit.md). The mechanism exists, is
measured, and **is called by nothing.**

A6.1's finding was that a founding population is a third creation shape, not a variation on the
second: a cohort invents no birth time, a born batch shares one time across the list and requires
parents, and a population needs **per-person** ages and **no** genealogy. `Persons.createFounders` is
that shape, and it is the third method to share one `commitNew` rather than a generalization of the
other two.

**What it decided, and what it deliberately did not.**

| | |
| --- | --- |
| founders are **initial state, not births** | a founding commit writes **no history at all** — no `PersonBorn` and no substitute under another name, because a founder predates the record and a fact about their arrival would be a claim the model cannot make |
| **parentless means *unknown*** | `parents = List.of()` says the model does not know who their parents were, **not** that they had none. Every parent link in a founded world is one the simulation watched being made |
| **per-founder `birthAt`**, validated only where it can be wrong | `0 ≤ birthAt` is structural (`SimulationTime` refuses a negative tick); `birthAt > now` is refused outright — not clamped, and not turned into an unknown age |
| **references are plan-local** | `Persons.FounderRef(int ordinal)` — a position in the plan's own list, never persisted, never on a `Person`. Ordinal *n* **is** the *n*-th id, because ids are allocated in founder order |
| **ids in founder order, none on refusal** | contiguous by the ordinary `max(existing) + 1` law, unaffected by household or pair ordering; a refused plan allocates nothing, so a corrected one gets the ids the failed one would have |
| **pairs are stated, not found** | the plan says who is married; the link is stored once on the lower id, so `pair(2, 5)` and `pair(5, 2)` persist identically. **No fertility check** — a relationship is not a capacity to conceive |
| **households state co-residence** | never parentage, kinship or dependency. A founder may be in at most one household, must belong to that household's settlement, and a household that names nobody is a plan defect |
| **population is the ordinary projection** | `+n` per affected settlement through the existing batched API. No anonymous population and **zero corrections** after a save/restart |
| **all-or-nothing, identity included** | one initialization transaction, not a window that reports per-founder outcomes. "37 committed, 38 refused, 39–50 skipped" is an accidental society, and a worse outcome than founding nothing |
| **nothing persisted about being a founder** | no flag, no ordinal, no plan, no marker, **no schema change**. A committed founder is an ordinary person under the same ageing, fertility, mortality, household, kinship and persistence contracts |

**The one safety invariant this slice owns.** `commitFounding` refuses a world that already has
people, so the transaction can never inject strangers into a living civilization. That is *not* the
activation rule: **A6.3 still owns whether and when a world is founded**, the epoch, the settlement
to host the founders, and the create/load discriminator. Nothing calls this method automatically, and
a world with a settlement and nobody in it is still not founded.

**What it cost.** 2.72 ms for 1,000 founders against 74.26 ms for the per-founder loop it replaces,
allocating **1.2 MiB against 62.4 MiB** — a 53.9× allocation ratio, which is the harness's assertion
rather than a printed number, because it is the robust form of "k founders rebuild the people
collection once, not k times". Households and spouse links were **not** batched for speed: A6.1
measured them as cheap and that verdict stands. The one new method on `Households`,
`createBatch`, exists because a loop of `create` is only *individually* atomic — correctness, not
latency, and the measurement is the evidence that it was not smuggled in as an optimization.

### A6.3 as built

`COMPLETE / FROZEN` — [ADR-0048](adr/0048-fresh-world-bootstrap.md). **A world can now begin.** It
begins at a positive epoch, with one settlement to host whoever it begins with, exactly once, and
**still without a single founder**.

**A6.1's discriminator did not survive, and the way it failed is the finding.** A6.1 proposed a
**stamp-only schema bump**: a file at the current version was written by code that knows about
founding. But the mandatory scenario is a *legacy* empty world, and it is stamped with the current
version **by the migration step that does not know about founding yet** — so on its second restart it
carries the same version a bootstrapped world would, and the stamp cannot tell them apart. A version
says which build wrote a payload; the question was whether a world has begun. A6.1's *conclusion* —
**no new persisted field** — survived and is what was built: a world's own simulation document is the
record that its simulation began, and it is asked about directly. A stamp-only mechanism that cannot
distinguish two worlds is not preserved because it was already written down.

**The epoch, derived rather than chosen.** `FreshWorld` computes `974 × 30 days × 24,000 ticks` from
`HumanTime.DAYS_PER_YEAR`, the oldest founding age A6.1 authorised (eighty years) and fertility's own
window constant — **701,280,000 ticks** — and asserts the three properties as relationships: it is
non-negative, it is an exact multiple of the window both demographic rules dispatch on, and it is the
*smallest* whole window that contains an eighty-year-old's life. `SimulationData.fresh()` still
returns tick zero, deliberately: it is also what a session that could not read its save gets, and a
fallback that jumped the clock forward eighty years would report a world age nobody recorded.

**The first tick is not a demographics tick.** An epoch that is a multiple of the window plus a
dispatch rule that reads the clock *after* advancing it means the first tick a fresh world processes is
the boundary plus one, so **founders get a full 30-day window before their first fertility or
mortality opportunity**, and the tick that creates them is not an opportunity itself. Nothing
special-cases a subsystem; a recorder declaring the same cadence observes exactly what the rules do.

**The substrate, and two things invented by nobody.** A settlement is created by the ordinary
allocator — it is id 1 because `max(existing) + 1` of an empty world is 1, not because 1 is written
anywhere — with **no history fact**, because a world's initial state is not an event it recorded, and
with **no name**. That last one reopened a frozen Roadmap I surface by the rule that permits one:
`Settlement.name` is now `Optional<String>` at **schema 23**, by exactly the step A4.4.2 took for
`Person` at schema 22 — a stamp-only migration, absence meaning *the model has no name for that
place*, blank still refused, and every legacy name carried forward byte for byte. The anchor is the
world's own spawn position, read from level data, because inventing coordinates would be a fabricated
geography in the same way a placeholder name would be a fabricated label.

**What it deliberately does not do.** It creates no person, calls no founding commit, writes no
founding policy constant, adds no subsystem and changes no hazard. `commitFounding` remains called by
nothing. The snapshot debt A4.6→A5.3 left open is untouched. The A6.2 checkpoint stall is untouched.

**The seam A6.4 works behind**, and the one gap this slice leaves: the world is at the epoch, one
settlement is addressable by its canonical id, and the first tick is not a demographic boundary — so
A6.4 creates its founding population inside that settlement and decides whether the two steps must
become one atomic startup transaction. The glue's half of the discriminator — the question asked of
the world's own file in `ServerSimulation` — is exercised by the core suite's law tests but **not by a
real-server run in this slice**, which is the first thing A6.4 should close.

### A6.4 as built

`COMPLETE / FROZEN`. **What it delivered is the population itself, one caller for it, and the
end-to-end evidence A6.3 could not produce** — and one defect found by that evidence, in persistence
rather than in founding. A genuinely new City States world now begins with no operator: one unnamed
settlement and one hundred people who each carry a birth time, a recorded biology and nothing else,
committed inside the same operation that establishes the epoch, and recorded by a first save that
happens after all of it exists. The decision is [ADR-0049](adr/0049-founding-population-policy.md).

**One hundred, and the count is evidence rather than preference.** The three candidates ADR-0046
retained were built by the production policy and run through the production rules, sixteen seeds each:
200 founders reach ~305 living and cross the settlement's own founding capacity in **every** seed, and
50 leaves 0.9 eligible pairs at year 25 against this size's 2.5. One hundred peaks at 148 — inside a
capacity of 200 — and it is the size ADR-0046 measured, so the research's generational table is about
this world rather than an interpolation of it. Century extinction was deliberately **not** an input: a
bigger founding population buys more people, not more generations.

| | |
| --- | --- |
| **The population at year 0** | 100 people — 32 children, 44 inside the fertility window, 12 aged 45–59, 8 aged 60–74 and 4 aged 75–80 — in 25 households, with **17 eligible pairs**, every one of them one male and one female sharing a household |
| **Every founder is dated** | the oldest is 78.75 years of the epoch's 80, so no birth time is negative and none is clamped, and a plan that would need one is refused instead. **No founded world uses mortality's unknown-age fallback** — that stays the legacy compromise for an identity an operator created or an import carried in |
| **The ages** | six bands with A6.1's weights, apportioned by largest remainder so the counts sum exactly at every size, and spread **in ticks** across each band's whole width: no two founders share a `birthAt`, so nothing ages, reproduces or dies in lockstep |
| **The epoch contract** | `FreshWorld` now reads its oldest authorised founding age **from the policy** instead of restating it, and the epoch is derived from the same number — so "this policy fits inside this clock" is one constant rather than an agreement between two, and the two diverging is a test failure rather than a quiet little world |
| **The pairs** | 80% of reproductive-age founders, built by **corresponding positions in two age-ordered lists** — a 238-day age gap in every pair, because pairing input order is how a founding world marries sixteen to forty-four. Initial state, never a search: no partner selection, no preference, no kinship, no age-gap rule, and a pair that dies is not replaced |
| **Households** | four where four fit, three where a pair would otherwise be split, because **a pair always wins over the size target** — `FertilityV1Policy` refuses a pair that shares no household, so a tidier accommodation would be a world that cannot reproduce for a reason no rule states. Membership is co-residence and nothing else |
| **Nothing invented** | no name, no parent, no occupation and **no history at all**: a founder is not a birth and a world's initial settlement is not an event. Immediately after a world begins, history is empty and the first fact is the first thing the simulation actually observed |
| **The beginning is one write** | `FreshWorld.begin` does the epoch, the settlement and the people, and there is no `requestSave()` between them. The discriminator is *whether a document exists*, so a world recorded with its epoch and its settlement but not its people would be one no later boot could ever populate; a refusal from the founding commit aborts startup with nothing written, and the next boot re-runs the identical operation |
| **The defect the server found** | the first flush of every genuinely new world was failing `NoSuchFileException` — nothing creates the namespace directory when the design deliberately keeps the game's own record clean — so a fresh world was silently never recorded. `SimulationPersistenceService` now ensures its own directory before every write, with the invariant pinned by a test |

**The real dedicated server, and it is now two boots rather than one — which is the half A6.3 said it
could not produce.** A disposable dedicated-server universe of its own (not the development world) was
booted four times, and the in-game test server three times. The first dedicated boot had no simulation
document at all and logged the beginning — epoch tick 701,280,000, one unnamed settlement at the
level's own spawn point, 100 founders — with `data schema v23, 1 settlement(s), 100 person(s),
0 building(s), 25 household(s), 0 historical fact(s), 7 subsystem(s), population correction(s)=0, fresh
bootstrap=true`, and committed **generation 1 after the founding population existed**. Every later boot
read the document that one left behind: **`fresh bootstrap=false`** at the saved tick, the same 100
persons, the same 25 households, zero historical facts, zero population corrections, no second
settlement and no second founding — and `/citystates status` over RCON on one of them read
`settlements: 1`, `people: 100`, `households: 25 (0 with a home, 25 without, 100 member(s))`,
`historical facts: 0` at tick 701,280,030. That closes the `Files.exists(...)` provenance half
end-to-end, on the same document, which the in-game harness structurally cannot do because it generates
a fresh universe on every run.

**One defect, found by the server rather than by a test.** The first flush of every genuinely new world
was failing `NoSuchFileException` — nothing creates the namespace directory when the design deliberately
keeps the game's own record clean — so a fresh world was silently never recorded. `SimulationPersistenceService`
now ensures its own directory before every write, with the invariant pinned by a test. Two of the
dedicated boots stopped cleanly and two were terminated after the harness's own timeout (leaving one
abandoned prepared candidate beside the document in a universe that is outside the repository); one of
the three in-game runs had the unrelated physical-projection test `person_home_anchor_materialization`
fail on a surface resolution while the other two passed all ten.

**The Campaign A exit gate, evaluated rather than assumed.** Every clause below is quoted from
[§6](#6-the-campaigns)' own gate text:

| Campaign A's clause | evidence | |
| --- | --- | --- |
| population changes over simulated years, with no operator, no player and nothing loaded | `CampaignATurnoverTest`: a world begun by `FreshWorld.begin` and driven only by the production subsystems records an autonomous birth **and** an autonomous death while its `WorldView` throws on any physical read | **MET** |
| every change reaches the model as a `Person` transition through the existing transactions | the same test asserts identities: persons = founders + births, dead identities = death facts, and no fact type other than `PersonBorn`/`PersonDied` exists | **MET** |
| the compatibility count stays a projection of the identities | `livingPopulationOf` equals the stored count and `populationCorrections()` is empty on the founded path — and the real server reported `population correction(s)=0` on the fresh boot and on every reload | **MET** |
| the same seed and the same world produce the same lives in the same order | `FoundingPolicyTest` (a plan is a pure function of size and epoch), `twoIdenticalSimulationRunsEncodeToIdenticalBytes`, and a reloaded world that ends byte-identical to an uninterrupted one | **MET** |
| a decade of unattended running **at the target scale** stays inside the recorded budgets | **run, five times**: 122 windows = 3,660 days = 87,840,000 ticks at 1,000,000 persistent identities, unattended, no world view and no operator. Worst demographic boundary **933.6 ms** (714–934 ms across runs) against the demographic transaction's own recorded 1 s trigger, which is the applicable instrument — [§9a](ROADMAP.md#9a-the-target-scale-contract)'s 50 ms is a *prepared-path persistence* budget by its own text, and Roadmap II's own A4.6 record says it is not invoked for a demographic transaction. Identical structure in every run: 93,420 births, 101,385 deaths, living 800,000 → 792,035, history 644,167 → 838,972 facts, no population correction at any of the 122 boundaries; and the same decade interrupted halfway by a save and a real load ends **byte-identical**. The daily share is measured for 30 production days rather than run for 3,660 and is labelled as such ([ADR-0050](adr/0050-target-scale-decade-gate.md)) | **MET** |

**A6.4 closed A6 and left Campaign A open on purpose**, and A6.5 closed it on evidence rather than on a
formality: the clause was scale and cost rather than behaviour, and the fix was to measure it rather
than to argue it. The applicable budget was the one thing the gate left ambiguous — [ADR-0050](adr/0050-target-scale-decade-gate.md)
decides it, quoting the instruments rather than choosing among them, and records that nothing was
loosened: the 1 s threshold was in the file before this slice ran anything, the second recorded trigger
(more than one non-empty demographic commit per window) stays crossed and stays owned by
[ADR-0044 §12.1](adr/0044-mortality-v1-research.md#121-the-snapshot-debt-decision), and the snapshot
debt is still exactly where A5.3 left it. **Campaign A is `COMPLETE / FROZEN`**, and Campaign B is
`CURRENT NEXT`.

**What A6.4 deliberately does not do.** No second-generation pairing, household formation or kinship
(that is Campaign B's B1). No change to either hazard, either window, or settlement capacity. No new
subsystem, no new cadence, **no schema change** — the schema stays 23 and a founded person is an
ordinary person with no founder flag, ordinal or marker. No generic initialization framework. And no
attempt at the 957 ms snapshot debt, which remains owned by its own trigger.

### A6.5 as built

`COMPLETE / FROZEN`. **This slice added no production behaviour at all.** It is a measurement and a
definition: one committed harness in `:simulation`'s performance source set, one ADR deciding which
recorded instrument Campaign A's scale clause is judged against, and the gate table above re-evaluated on
what the harness found. No policy, no constant, no cadence, no subsystem, no schema and no persistence
path changed; the only production file touched anywhere in the slice is the measurement that was already
there.

**The definition, decided by quotation rather than preference.** Four recorded instruments bear on the
clause, and reading them in order settles it: [§9a](ROADMAP.md#9a-the-target-scale-contract)'s 50 ms is a
*prepared-path persistence* budget that says so about itself; Roadmap II's own A4.6 record says explicitly
that it "is not the budget for a demographic transaction and is not invoked here"; the demographic
snapshot debt's own trigger is **over 1 s at the target, or more than one non-empty demographic commit in
a single 30-day window**; and A5.3 already measured the combined boundary against both and accepted the
second as named debt. So the gate is judged on the demographic transaction's 1 s trigger, the second
trigger stays crossed and owned, and the persistence budgets are left uninvoked because Campaign A changed
no persistence path. [ADR-0050](adr/0050-target-scale-decade-gate.md) is that decision, and it records
explicitly that nothing was loosened — the threshold was in the file before the measurement existed.

**The measurement.** `MeasureDecadeAtTargetScaleTest` builds the committed fixture at 1,000,000
persistent identities and runs **122 windows = 3,660 days = 87,840,000 ticks = 10.03 logical years**, with
the horizon derived from the policies' own cadence and both policies asserted to agree on it. Every tick
is attributed to one of three kinds — a quiet tick, an ordinary day boundary, or a demographic boundary —
so the worst stall is never averaged into a mean. Five executions, one of them the harness's first run:

| | |
| --- | --- |
| **Worst demographic boundary** | **933.6 ms** (714.2–933.6 ms across the five runs, a 1.31× spread), against the trigger's 1,000 ms — and that is the *whole* boundary, so the commit the trigger names is smaller than the number compared to it |
| **Decade totals** | 69.2–83.3 s of server-thread time over 87,840,000 ticks (0.79–0.95 µs per tick); quiet tick **14.0–24.6 ns**, which is what two `isDue` checks cost against the 0.09–0.12 µs recorded with six and seven |
| **Identical in every run** | 93,420 births, 101,385 deaths, living 800,000 → 792,035, identities 1,000,000 → 1,093,420, history 644,167 → 838,972 facts, pairs 200,000 → 200,000, eligible pairs 30,000 → 46,821, 58,748–58,752 MiB allocated, heap 474 → 513 MiB |
| **The stall does not grow with the decade** | the run that reports where its worst fell puts it in **window 113 of 122** — where the decade's largest birth cohort is committing, not where the population is largest — with the last quarter of the horizon averaging 616.2 ms against the first quarter's 582.8 ms |
| **The restart half** | the same decade run twice, once straight through and once interrupted halfway by a capture and a real load, ends **byte-identical** — 1,093,420 identities, 838,972 facts and 4,167 settlements agreeing record for record — with **zero** population corrections, a 683.3 ms capture and a 788.1 ms load at 1.05 million identities |
| **Every boundary's invariants** | per settlement, stored population still equals the living identities beside it; per window, identities grew by exactly the births committed, living moved by exactly births minus deaths, and nothing but `PersonBorn` and `PersonDied` was written. **No correction anywhere, in 122 boundaries and 194,805 facts** |

The full figures, the run-to-run table and the allocation record are on
[the performance page](PERFORMANCE.md#measured-a-decade-at-the-target-scale-and-what-the-exit-gates-clause-costs).

**The daily share was measured for thirty days and is labelled as arithmetic, not as a decade.** At the
target scale a full production in-game day is recorded at 1,450–1,872 ms, so a decade of the *whole*
composition is roughly ninety minutes of server-thread work per run, and the gate needs several runs plus
a save/restart run. The demographic horizon is measured end to end; the seven-subsystem production
composition — its ids asserted against the server's own registration — is measured for one 30-day window,
where it costs a mean day of 327.3–339.0 ms and a shared boundary of 980.8–1,185.5 ms against 494.5–592.5 ms
for the two demographic rules alone, committing the *same* 1,453 births and 1,451 deaths either way. The
decade's daily share is then that measured day multiplied by 3,660 — **20.0–20.7 minutes** on this
harness's day and **88.5–114.2 minutes** on the recorded one — and every place it appears says it is
arithmetic. A gate closed on a substituted workload would be the fifth time this repository measured
something other than what it claimed; this one says which half was measured and which half was not.

**The debt is unchanged, and saying so is part of the result.** The shared boundary still commits twice
per window, the snapshot representation is still the immutable whole-people rebuild A4.6 and A5.3 named,
and the trigger that would reopen it is still the one they recorded — now measured rather than asserted,
at 933.6 ms against 1 s, once per ten real hours, in a world at the target scale. **What A6.5 does not do:**
no change to Fertility V1, Mortality V1, [FoundingPolicy](adr/0049-founding-population-policy.md), the
settlement capacity, the cadence, or any birth, death or snapshot semantic; no new subsystem; no schema
change; no performance slice, because the measurement named none. A reader looking for the deferred
unified `Person` mutation batch will find it where it was — [ADR-0044 §12.1](adr/0044-mortality-v1-research.md#121-the-snapshot-debt-decision)
— with a decade of evidence beside it rather than an assumption.

**What the decade says about the next campaign.** Pairs begin at 200,000 and end at 200,000. The frozen
loop forms none, so 93,420 children are born into pairs that already existed, the 200,000 people aged
seven become eligible without anyone to pair with, the eligible count rises from 30,000 to 46,821, and the
original cohort then ages out — the ~45-year cliff [ADR-0046](adr/0046-founding-population-research.md)
characterized. That is the case for **Campaign B**, whose first slice is **B1 — Pairing from a cause**:
what makes two people a couple in the model, whether pairing is a fact, and the lifecycle of an existing
pair, which today cannot change at all. No part of B1 is implemented here.

### Roadmap II / Campaign B — Kin, Household and Continuity

**Status: `CURRENT`; B1 is `COMPLETE / FROZEN` (B1.1–B1.4.3), and B2 is `CURRENT NEXT`.** *Thesis:* the unit that continues across a generation is not the settlement and
not the person — it is the household. This campaign makes pairing, household formation, splitting,
dissolution and continuity *rules*, so that a family can outlive its founders without an operator
reassembling it. Its first slice was researched before it was implemented, and the research split it:
[ADR-0051](adr/0051-pairing-from-a-cause.md) decides what causes a pair and finds that the model cannot
yet say that a pair has *ended*, so B1 becomes a mechanism, a policy and a relationship-state decision
rather than one slice ([B1.1 as researched](#b11-as-researched)).

**Why it is in Roadmap II.** A birth (Campaign A) needs a household to be born into and a pairing to be
plausible; a death needs somewhere for the survivors to go; a shortage (Campaign C) is experienced by a
household; a move (Campaign E) takes a household or leaves one. Households are the unit that makes all
of those coherent, and today they can do nothing but exist.

**Prerequisites.** Campaign A's lifecycle substrate — specifically the mortality rule, because
widowhood, orphanhood and dissolution are its consequences.

| Slice | Purpose | Status |
| --- | --- | --- |
| B1 — Pairing from a cause | What makes two people a couple in the model: the eligibility rule, whether pairing is a fact, and the lifecycle of an existing pair (now: a partner's death ends it) | **decomposed by its own research, twice** — **B1.1 `COMPLETE / FROZEN`** ([ADR-0051](adr/0051-pairing-from-a-cause.md), [as researched](#b11-as-researched)), **B1.2 `COMPLETE / FROZEN`** ([ADR-0052](adr/0052-batched-canonical-pair-commit.md), [as built](#b12-as-built)), **B1.3 `COMPLETE / FROZEN`** ([ADR-0053](adr/0053-pairing-v1-policy.md), [as built](#b13-as-built)) and **B1.4.1 `COMPLETE / FROZEN`** ([ADR-0054](adr/0054-relationship-lifecycle.md), [as researched](#b141-as-researched)) and **B1.4.2 `COMPLETE / FROZEN`** ([ADR-0054](adr/0054-relationship-lifecycle.md), [as built](#b142-as-built)) and **B1.4.3 `COMPLETE / FROZEN`** ([ADR-0053](adr/0053-pairing-v1-policy.md) §20, [as built](#b143-as-built)) — **B1 is `COMPLETE / FROZEN`**, every clause of its own outcome met ([the gate table](#b1-exit-gate)), and **B2 — Formation and splitting (`CURRENT NEXT`)** is next |
| B2 — Formation and splitting | A household created from existing people, a person leaving one, and a household splitting into two — the first real **bulk caller**, which fires Roadmap I's recorded trigger for a batched household operation | KNOWN ENOUGH TO IMPLEMENT |
| B3 — Dissolution and dependency | What happens to a household when a member dies: widowhood, dependency, orphaned members, and the refusal to silently move a person into someone else's household | KNOWN ENOUGH TO IMPLEMENT |
| B4 — Continuity across a generation | What a household passes on — deliberately *not* wealth, which is unearned until Campaign F — and what "the same household" means once its founders are dead | KNOWN ENOUGH TO IMPLEMENT (a modelling decision) |
| B5 — What a household becomes | Re-read the `Household` shape against real usage: does it need a stage, a role or a lifecycle, and does the reverse lookup stay a scan now that rules use it? | KNOWN ENOUGH TO IMPLEMENT |

**Exit gate.** Households form, split and dissolve from causes rather than commands; a household can
persist across a generation of its members; no person is ever moved between households implicitly; each
of those transitions commits once and records only facts this era deliberately chose; and a decade of
unattended running does not grow the household set without bound or degrade the hour boundary.

**Explicit non-goals.** No marriage law, ceremony, dowry, surname or naming policy; no adoption unless
B3 genuinely requires it; no inheritance of property or wealth; no household-level economy (Campaign
F); no household AI.

**Scale risks.** Household reverse lookups are scans by design (measured at 39 µs / 104 µs / 1.4 ms for
1,000 / 10,000 / 100,000 households), and a formation rule that asks "which household is this person
in" once per living person per day turns that into the exact quadratic Roadmap I declined to build an
index for. Household creation is itself quadratic (204 ms per 1,000, 8.1 s per 10,000) — so B2 is the
campaign where the deferred batched operation is either earned or a rule is designed not to need it.

**Roadmap I surfaces it depends on.** `Household` and its exclusivity/home/food-security semantics
([ADR-0014](adr/0014-households.md), frozen); kinship's one-spouse canonical link
([ADR-0015](adr/0015-kinship.md), frozen); the food-security memory Campaign D left per household;
`Persons.livingCountsBySettlement` and the batched-commit shape.

**Evidence that could reorder it.** B4's "what a household passes on" is the first place this era will
want a second owner of a quantity; if it turns out to need sub-settlement ownership, Campaign F's first
slice moves earlier, which is allowed and recorded rather than resisted.

### B1.1 as researched

`COMPLETE / FROZEN`, frozen at `34fc1cc`. **What it delivered is a decided shape and a measured cost, not a rule.** The
candidate rule existed as a hypothesis in the performance source set — `PairingResearch`, with
`MeasurePairingCostTest` and `MeasurePairingContinuityTest` beside it — and **no production type mentioned
it**: no subsystem, no registration, no policy, no scheduled work, no schema change, no fact, and no
spouse link mutated by anything outside a measurement. (`PairingResearch` **no longer exists**: B1.3 built
the rule as `PairingSubsystem`, and a harness-only copy of a policy a world now runs would be a second
semantics wearing a measurement's name.)

| | |
| --- | --- |
| **The decision** | [ADR-0051](adr/0051-pairing-from-a-cause.md) — a pair forms among the living, never-paired, compatible strangers of **one settlement**, once a logical year, on a draw addressed by the pair's own identity; and the model **cannot yet say that a pair has ended**, which is what limits how much continuity one rule can restore |
| **The cause** | the facts the model actually holds — settlement, household, semantic location, age, biology, liveness, parents, the existing pair, occupation, routine. No attraction, courtship, consent, status or custom is read, because none exists, and the rule is stated as a formed pair rather than as any of those |
| **The pool, measured** | **settlement**, not household: the household pool is never larger and empties first, because a household of descendants is a household of siblings and sibling exclusion leaves it nothing. But a settlement-wide rule moves nobody, so of the 16 surviving pairs at year 100 in the middle hazard, **0 share a household** — which means a pairing rule restores relationship formation and **B2 is what restores descendants** |
| **Age and biology** | adulthood (16) with **no ceiling** — an elder may pair and is never fertile — and one `MALE` and one `FEMALE`, because the model has one pair concept and it is the one Fertility V1 reads; unknown age is ineligible, and no `INTERSEX` frequency is invented |
| **Kinship** | the intersection of the two ancestor sets within four recorded generations: parent, child, sibling, half-sibling, grandparent, great-grandparent, aunt or uncle and **first cousins** — one bounded predicate, no index, no genealogy engine, and no invented knowledge for people whose ancestry predates the record |
| **The lifecycle** | decided, not implemented: a pair that ends does not re-open in V1, `overwrite the dead partner` is refused outright, and 9 of 45 living people at year 100 (16 of 39 in the fastest hazard) are carriers of a pair whose partner has died — **B1.4's requirement**, measured before it starts |
| **The mechanism cost** | one pair rewrites the people collection: 223.9–224.4 ms per pair at a million identities, so **100 pairs would be 22.4 s**, against 322–457 ms for the same links staged into one restore — **49× to 617× cheaper** across the measured sizes, since the one-at-a-time column is k × the world and the staged column is one world. B1.2 is earned before B1.3 |
| **The discovery cost** | one scan and one pass, **linear**: 81–117 ms at 800,000 living people, considering 93,334 candidate pairs against the 3.2 × 10¹¹ an exhaustive world-wide rule would walk. The candidate counts are identical in every execution; only the timings vary |
| **The cadence** | once a logical year, with the rate stated **per year** — because the same per-evaluation hazard at a twelfth of the cadence produces 101 births instead of 182 across a century, and because a boundary-sized discovery pass belongs on one boundary in twelve rather than on all of them |
| **The continuity evidence** | the cliff the campaign exists to move: **2 living people at year 100 without pairing, 32–45 with it**; century births 77 → 153 / 182 / 199 at three hazards; 82 of the 112 formed pairs joined two people born after the world began; no equilibrium in any run, and none claimed |
| **What it did not do** | no production pairing, no subsystem, no history fact, no household move or creation, no schema change, no change to `FertilityV1Policy`, `MortalityV1Policy`, `FoundingPolicy`, the founder count or the demographic cadence |

**The decomposition, and why in that order.** **B1.2 — Batched pair commit** (`COMPLETE / FROZEN`,
[as built](#b12-as-built)): a window of pairs in one rebuild, all-or-nothing, mechanism only — earned by
the k × N measurement above, exactly as A6.2 preceded A6.4 and A5.2 preceded A5.3. **B1.3 — Pairing V1
policy** (`COMPLETE / FROZEN`, [as built](#b13-as-built)): the registered rule and its one stated rate,
calling B1.2. **B1.4 — Relationship state** (`CURRENT NEXT`): what "this pair has ended" is, whether a
second pair is representable, whether a pair formation is ever a fact, and the schema decision that
follows — earned by the measured stranding of the widowed, which B1.3's century curve shows growing and
not shrinking. **Co-residence is not in that list**: it is B2's formation and splitting, and the
measurement above is what says B1 alone does not restore continuity.

**Why the pool is not the household, in one sentence.** Co-residence is what a household records, and
[ADR-0015](adr/0015-kinship.md) says in as many words that it implies no relationship — so a rule that
paired inside one would be pairing families rather than strangers, and would empty itself of candidates.

### B1.2 as built

`COMPLETE / FROZEN`, frozen at `b8a73f7`. **What it delivered is one canonical pair commit with two entry shapes**, and the
one that was already there did not change: `establishSpouse` states one request, takes the batch's
single outcome and unwraps it, so the existing exception, message and return value survive
([ADR-0052](adr/0052-batched-canonical-pair-commit.md)).

| | |
| --- | --- |
| **The mechanism** | `Persons.establishSpousesBatch` — a window of `PairFormation` requests, one outcome per request in input order, staged and published in **one** rebuild of the people, their lookup and the derived spouse index. `WorldSimulation.establishSpousesBatch` is the domain entry point and adds no rule |
| **One semantics** | the single pair *is* a batch of one; the test asserts the two produce field-for-field identical people lists, and the pre-existing `KinshipTest` expectations still hold |
| **Orientation** | `PairFormation` canonicalises the lower id in its own constructor, so orientation cannot reach storage — asserted as byte-identical people lists |
| **Conflicts** | judged **sequentially in input order** against the world plus what the call has already accepted: `(A,B),(A,B)` and `(A,B),(B,A)` commit once then refuse, `(A,B),(A,C)` refuses the second, and `(A,B),(B,C),(C,D)` commits, refuses, **commits** — a refusal consumes nobody |
| **Defects** | an unknown person or a self-pair throws the single-pair path's own exception and commits **none** of the window; a conflict is reported and the rest commits |
| **What it refuses to know** | age, known age, biology, settlement, household and kinship — six pairings a V1 policy would never propose, including **a parent with their child** and **two people sharing a recorded parent**, are asserted to commit, because a canonical pair is a stated relationship and not a reproductive capacity |
| **What it does not touch** | no identity allocated, no household written or moved, no settlement write, no history fact, no projection change, no schema change |
| **The measurement** | 19.8–22.7 s → **18.5–21.9 ms** for 1,000 pairs at 100,000 identities (1,037–1,070×; 14,428 MiB → **14.9 MiB**) and 23.4–24.1 s → **177–190 ms** for 100 pairs at a million (127–132×) against the loop it replaced; at the target scale the envelope is flat — **10,000 pairs cost 5 MiB and about 50 ms more than one pair** — and the harness fails if a batch of ten or more ever allocates as much as the loop, which is the clock-independent form of the claim |
| **The real server** | a disposable world twice, fourteen checks over three RCON transcripts: fresh boot pairs two founders, refuses a second pair with the existing message, writes **no fact** and moves **no household**; after a restart the pair is still there, still binding, and the load corrects nothing. An operator command has no policy, so the run paired two **children** — which is the boundary working rather than failing |

**What it did not do.** No subsystem, no registration, no cadence, no rate, no candidate discovery, no
history fact, no household or settlement write, no schema change, no `restore` used as a production
shortcut, and no second relationship semantics. Remarriage and "this pair has ended" stay in B1.4, and
### B1.3 as built

`COMPLETE / FROZEN`, frozen at `0e70775`. **What it delivered is the first rule in this model that can form a relationship
without being told to**, and it decides while the canonical transaction of B1.2 mutates: every pair the
rule chooses leaves it as a `PairFormation` handed to `establishSpousesBatch`, which remains the only
operation that writes a canonical spouse link
([ADR-0053](adr/0053-pairing-v1-policy.md)).

| | |
| --- | --- |
| **The rule** | `PairingSubsystem`, registered as `pairing`; `PairingV1Policy` owns every constant and the eligibility predicate, and the subsystem owns the traversal — the policy is the rule, the pass is a shape |
| **The causal boundary** | **the settlement**, and it is a claim about the model's knowledge rather than about people: a formed social pair is the coarse outcome of compatible conditions in one represented social environment. No household, no distance, no chunk, no entity, no player is read, and the rule is documented as *not* a courtship, a choice, a consent or a custom |
| **Eligibility** | living, same settlement, no canonical spouse, a recorded birth time, **age ≥ 16 with no ceiling**, one `MALE` and one `FEMALE`, and no recorded kinship within four generations. Nothing else |
| **Dead spouse** | a survivor is **still paired**, is not available, and has no branch that frees them — B1.4's question, deliberately not answered here |
| **Kinship** | ADR-0051's intersection of two bounded ancestor lists, kept exactly, including **first cousins**; symmetric over every pair in a fixture; unknown ancestry means *no prohibited recorded kinship found*, never "unrelated" |
| **The matcher** | one pass per settlement in **creation order** with one pending person: `(pool)`, not `(pool²)`, no settlement index, no living set, no age bucket, no candidate list, nothing iterated from a hash map. Its limitations are stated: creation order is not a social claim, and a person whose neighbour is incompatible is passed over rather than searching on |
| **Randomness** | one dedicated stream, addressed by the boundary tick and the pair's own lower id, so orientation cannot reach the draw and a restart cannot shift one; no cursor, no traversal position |
| **Cadence** | one **year**, derived as twelve 30-day windows — pairing's year is 360 model days, not the 365 `HumanTime` defines, stated rather than hidden |
| **The rate** | `50/1,000` per candidate pair per year, selected by a sweep of the **production rule** over a century: at 2% the last live pair is gone by year 75 and the century ends with none; at 5% it survives and it is the **lowest rate that does**; at 10% the century is visibly larger and is **not** selected, because that is a figure the acceptance criterion does not ask about |
| **Subsystem order** | `household-consumption → pairing → fertility → mortality`, so a pair formed at a shared boundary is visible to the rule that reads pairs thirty days earlier than it otherwise would be, and mortality stays last as Campaign A froze it |
| **The window at scale** | one annual window, warm: **280–292 ms** and 195–199 MiB at a million identities (800,000 visited, 200,000 eligible, 93,334 candidates, 4,648 pairs committed, **no canonical refusal**); 48 ms at 100,000; 5–10 ms at 10,000. The window is bounded by work linear in the population — one scan (~36 ms), one eligibility filter (~44 ms) and **one** canonical rebuild (~255–374 ms) — not by the candidates, and the kinship walk is the smallest named part, so no index is earned |
| **The shared boundary** | attributed by **isolation rather than by subtraction**, because four runs of the difference method gave −164, −8, +107 and +113 ms — a difference whose sign moves is not a measurement. Registering one rule at a time at a million identities: **pairing alone 322.0 ms and 193.6 MiB** (0 facts), fertility alone 674.1 ms, mortality alone 429.5 ms, fertility + mortality 639.1 ms, **all three 1,326.1 ms and 633.5 MiB**; on a running world the annual boundary is 993–1,030 ms against a thirty-day boundary of 881–1,004 ms. So pairing is a fifth to a quarter of the boundary, not nothing and not the whole of it |
| **The 1 s trigger, scoped by quotation** | [ADR-0043](adr/0043-fertility-v1-policy.md) §B wrote it about **the demographic commit**; [ADR-0044](adr/0044-mortality-v1-research.md) §12.1 measured the **shared boundary** against it (957 ms) and decided it was "a named trigger for a future unified `Person` mutation batch, **and not a blocker**"; [ADR-0050](adr/0050-target-scale-decade-gate.md) settled that the 50 ms prepared-persistence budget **is not applied to a demographic boundary**. **By its literal subject B1.3 cannot cross it** — it changes no birth, no death, no seam and no batch, and its own annual window is 358–542 ms, inside it. By the conservative instrument the *shared* boundary is at the line (993–1,030 ms) and was before this slice (714–934 ms in A6.5, 957 ms in ADR-0044 §12.1) |
| **The decade, with the rule registered** | the run nothing had made: 122 windows and 87,840,000 ticks at a million identities. **10 annual boundaries crossed, 39,108 pairs formed**, living 800,000 → **800,000**, identities unchanged, history **644,167 → 644,167 facts** — pairing killed nobody, created nobody and wrote no history over a decade. A warm annual boundary is p95 **358.6 ms**, max **541.5 ms** (a thirty-day boundary costs 0.006 ms because the rule is not due), and the whole decade costs **11.4 s of server-thread time, 0.130 µs per tick**. Its first annual boundary through the whole production composition committed **4,549 pairs from 93,334 candidates** over 800,000 visited and 200,000 eligible |
| **Classification** | **Accepted debt, not a blocker** — the trigger applies at the conservative reading and is crossed, and the doctrine for that was already written. The debt's shape is now named: the annual window holds **three** publications (pair commit, birth run, death run) instead of two, and this slice **does not merge them**, because merging is a mechanism change nothing authorized. Its worst case and its amortised weight are both stated: **~1.3 s once per 360 model days = 8,640,000 ticks ≈ one stall per five real days of uptime**, about 3 µs per real second. No rate, cadence, kinship, pool or target-scale number was moved to make it smaller, and the smallest known fix is named for a later slice. **Decision: B1.3 freezes and B1.4 comes next**, because the debt's own reopening condition is a world where a stall this size matters and this is not one |
| **The century** | the control's live pairs never leave the founding cohort's 17 and its last survivor dies alone (**1 living person at year 100**); with the rule every seed ends the century holding live pairs whose partners were both born after the world began — 63, 45 and 70 pairs formed across three seeds, some of them producing descendants — and **no equilibrium is claimed**: every run peaks mid-century and falls, because the pairs it forms are cross-household |
| **Co-residence** | **not restored, and not restorable here.** Fertility-eligible pairs fall to zero while live pairs stay in the dozens, because this rule moves nobody and Fertility V1 needs a shared household. Relationship continuity is what B1.3 restores; co-residential reproductive continuity is **B2's** |
| **History** | **none.** No `PairFormed`, no `Marriage`, no `RelationshipStarted`: asserted zero at every boundary of every long run. Temporary model scope, explicitly not a claim that relationships are historically meaningless |
| **What it did not do** | no remarriage, no divorce or separation, no clearing of a spouse link, no relationship-history ontology, no household movement, creation or merging, no identity allocation, no schema change, no change to `FertilityV1Policy`, `MortalityV1Policy`, `FoundingPolicy` or the founder count, and no `Person.withCanonicalSpouse` call outside the canonical transaction |

### B1.4.1 as researched

`COMPLETE / FROZEN`, frozen at `588e6cd`. **What it delivered is a decided representation and a
measured cost, not a rule**: [ADR-0054](adr/0054-relationship-lifecycle.md) decides what "this pair has
ended" is, and **no production code changed at all** — no schema step, no new operation, no fact, no
subsystem, no registration, and not one line of `src/main`. The model lives in the performance source
set as `RelationshipLifecycleResearch`, with its invariants in `RelationshipLifecycleResearchTest` and
its measurements in `MeasureRelationshipLifecycleTest`.

| | |
| --- | --- |
| **The problem, stated** | `Person.canonicalSpouse` is an **overloaded mixture**: both production readers want the *current* pair and are right, and because **nothing in the model removes a link** ([ADR-0015](adr/0015-kinship.md) §6) the field has drifted into meaning *the only pair this person will ever have*. The audit found exactly six readers and writers, and no intended future meaning hiding among them |
| **The cost of that drift** | a survivor of a pair is permanently unavailable to the registered rule, and the projection counts them: **4–27 living people per checkpoint, 7–20% of the living**, carrying a link to a dead partner that no operation can clear |
| **The decision** | one pair concept, **two states**: the current pair stays `Person.canonicalSpouse` (meaning *a pair whose two members are alive*, so neither reader changes), and an ended pair is **one record in an append-only canonical store** — endpoints in canonical order and the tick the end was witnessed at, **or no tick at all** |
| **What the record refuses to hold** | no start time (nothing reads one and a founder's pair predates the record), no end reason (the only cause is a death the model can already see), no `RelationshipId` (a relationship allocates no identity), no status flag, and no second copy at the other endpoint |
| **Why not the bigger shapes** | a symmetric record costs **269.86 MiB** where this costs **28.89 MiB** at a million ends, a container on every `Person` costs **49.38 MiB** for a field nothing reads, history-only would make canonical relationship state depend on replaying an append-only log, and a ledger owning both states changes both readers, the codec and the validation for no reader's benefit |
| **The transition** | a pair ends when an endpoint dies, and the clear rides **inside the death batch's single publication** — including the *surviving* owner's record, a shape the batch has never rewritten. Measured: **1.4–2.9 µs and ~386 B per end, flat from one end to ten thousand** (O(k), never a scan), against a death batch of a hundred at a million identities at **250.9–357.9 ms** |
| **The payoff needs no policy change** | an ended link leaves no current link, so the survivor is available at the next annual boundary **through the existing rule**, asserted against the real predicate rather than described. No remarriage rate, no cooldown, no `if spouse dead` branch, and no same-boundary remarriage because pairing runs before mortality |
| **The draw still works, and now it is an invariant** | the address is `(boundary, lower id)` and it identifies a pair only while a person forms one pair per boundary — so the premise is **asserted at every boundary** (no person in two draws in a window) rather than assumed |
| **Migration, schema 23 → 24** | both endpoints alive → **nothing written**, it is still current; a dead endpoint → the link is cleared and one **undated** record is appended. The audit found the blocking fact: **`Person` carries no death tick**, so a migrated end says the model knows the pair is over and **does not know when**, rather than inventing one from the clock, the younger endpoint's adulthood, the first child or the file. Cost: 5.4 / 28.7 / **174.1 ms** at 10k / 100k / 1M identities, 57.5 B/identity |
| **History** | **none, decided not deferred**: the end's occurrence is already `PersonDied`, a second fact about one occurrence is the duplication ADR-0006 prevents, and no surface asks *when a modelled pair began*. The reopen trigger is named: the first reader that must answer that question |
| **The century, as a projection** | the production composition at three seeds, with the counterfactual asked at every annual boundary and **never committed**: 29–38 second pairs projected per century against the 45–70 the real rule formed, and 0–1 of them sharing a household. Stated with its limits — a shared addressed draw and a fixed world, so it is an **availability** measurement and not a simulated century |
| **Two methodology findings** | a duplicate guard that **scanned before every append** made the append path quadratic (5.6 → 26.9 µs per end) and moved to a store-level check; and a first footprint table read **−9.17 MiB** for one shape from collector noise with a mismatched record count, which is why every shape is now warmed up and holds the same number of records |
| **What it did not do** | no remarriage rate or cooldown, no divorce or separation, no re-formation of a pair, no history fact, no household write or move, no change to Pairing V1, Fertility V1, Mortality V1 or the canonical transaction, **no schema bump**, and no optimization of the accepted annual snapshot debt |

**The decomposition it earned: two slices, not five.** **B1.4.2 — the canonical end of a pair, and its
migration** (`COMPLETE / FROZEN`, [as built](#b142-as-built)): the store, the death transition inside the
batch's one publication, the `Person` operation that clears a link, schema 24 with the migration above,
and the acceptance evidence that came with it — a formed pair, a death that ends it, a survivor available
at the next boundary, a second pair, a restart that keeps both, and a migrated legacy world. **B1.4.3 — remarriage evidence and
the rate's own re-validation**: not a policy slice, because the rule is untouched, but **B1.3 selected
`50/1000` against a world in which nobody remarries**, and freeing the widowed changes the century that
selection was made on — so it re-runs the calibrated century with the lifecycle registered and reports
pairs per lifetime and the episode distribution, which is degenerate today (at most one ended record per
person) and stops being so the moment a second pair exists.

**B1.4 — Relationship state** was what B1.3 left next, and what it turned out to be is the two slices
above: what "this pair has ended" is, and whether a widow can pair again. B1.4.1 answered the first and
measured the second without building it.

### B1.4.2 as built

`COMPLETE / FROZEN`, frozen at `7c2e614`. **What it delivered is the transition itself, and it is smaller
than the ontology it implements.** A death now ends the pair its subject is in, inside the death's own commit, and the
relationship is kept as one record in a canonical store beside the people.

| | |
| --- | --- |
| **The record** | `EndedPair(first, second, Optional<endedAt>)` — canonically oriented in its own constructor, no `RelationshipId`, no start time, no end reason. |
| **The store** | `EndedPairs`: an append-only creation-ordered list on the `SimulationData` document, owned by the person/kinship domain, **not a subsystem** and read by nothing on a hot path. Two cold scans (`of`, `holds`) are the whole query surface. |
| **The transition** | `Persons.recordDeathsBatch(ids, at)` now returns a `DeathBatch`: the corpses **and** the ended records the window produced, one immutable value because they are one publication. The link lives on the lower id, so the endpoint a death window rewrites may be the **survivor** — a living person's record, a shape the batch never had. |
| **The cleared link** | `Person.withoutCurrentPair()`, the same identity with the pair gone, used by exactly two callers: the death transition and the migration. There is **no unpair operation**, no operator surface and no rule that can end a pair by hand — a death is the only cause in V1. |
| **Schema 24** | 23 → 24 in one pass: a live-live link is left **exactly as it is**, a link with a dead endpoint is **archived undated and cleared**, and no history, identity, household, settlement, name or projection is written. 4.1 / 36.2 / **468.4 ms** at 10k / 100k / 1M identities. |
| **Three rules the R&D record had not decided** | a document may not hold one pair **both current and ended**; at schema 24 a current link must have **two living endpoints** (checked only at 24+, so a legacy file is read in its own vocabulary and then migrated); and one person may hold **several ended pairs** while a pair may not end twice. |
| **The measured cost of a record, by what it owns** | **29.7–32.4 B/record** for the migration's shape over ids the world already holds — the R&D figure reproduced — **68.9–72.4 B** for a runtime record that also carries its end tick, and **116.9–120.5 B** only in the counterfactual where the store allocates its own ids, against **357–376 B** for the rejected container-on-every-`Person` shape. At a million ended pairs that is **~32 MiB migrated / ~72 MiB committed**, not 29 and not 120. |
| **Ending pairs inside a death window** | **~0.014 ms and ~15.7 KiB per end by the ten-thousandth end** at a million identities, whichever endpoint carries the link: the window's total does not grow with the number of ends, and it is invisible beside the publication it rides in. A5.2's own death numbers did not move. |
| **The century, now simulated** | three seeds, the registered production composition for 100 years: at year 100 **91 / 70 / 96 ended relationships**, **3 / 3 / 3 available widows**, **1 / 0 / 0 living people on a second pair** (and 5 / 0 / 4 at year 75, so pairing twice is exercised rather than merely representable), **0 stale links everywhere**, 6 / 1 / 3 live pairs whose partners were both born after the world began, and **zero relationship facts**. |
| **What it did not do** | no remarriage policy, no rate change (the hazard, cadence, pool, matcher, kinship rule, draw address and subsystem order are byte-for-byte B1.3's), no `PairFormed` or `PairEnded` fact, no divorce or separation, no household movement, no optimization of the accepted annual snapshot debt, and no B2. |

**What it earned is the next question, and not an implementation.** The widowed now return to the same
candidate pool at the next annual boundary, which changes the population B1.3's `50/1000` was selected
against. That is **B1.4.3 — remarriage evidence and the rate's own re-validation** (`CURRENT NEXT`): not a
policy slice, because the rule is untouched, but a re-run of the calibrated century with the lifecycle
registered, reporting pairs per lifetime and the episode distribution — degenerate today at most one ended
record per person, and no longer so the moment a second pair exists. **Campaign B stays `CURRENT`, and
B2 does not start until B1.4.3 has answered that.**

### B1.4.3 as built

`COMPLETE / FROZEN`, frozen at this checkpoint. **What it delivered is the rate's own re-validation, and no
production change**: the hazard, the cadence, the settlement pool, the matcher, the four-generation kinship
check, the draw's address and the subsystem order are exactly B1.3's, and a survivor faces no delay, no
cooldown and no previous-spouse term. The full evidence is [ADR-0053](adr/0053-pairing-v1-policy.md) §20.

| | |
| --- | --- |
| **The question** | B1.3 selected `50/1000` in a world where a pair lasted a life even after a partner died, so the pool shrank; B1.4.2 freed the widowed, so the century the selection stood on was **stale evidence, not a wrong rate** |
| **The candidates at year 100** | 2% keeps one live pair in one seed and none in the other two, and no descendant pair in two of three; **5% stays the lowest candidate whose year 100 holds descendant-descendant pairs** — 6 / 1 / 3 current, 51 / 28 / 49 episodes ever; 10% is larger in every column and reaches a **sixth** lifetime pair in one seed, not selected for a figure the criterion does not ask about |
| **The pool is now reusable** | second-or-later pairs in **25 / 14 / 30 people** of 166 / 127 / 167 who ever paired; the lifetime distribution at 5% is 74 / 141 / 22 / 3 over 0 / 1 / 2 / 3+ with maximum **3** — where the old ontology's maximum was structurally 1 |
| **No separate rule** | a second pair uses the same predicate and the same `(boundary, lower id)` draw; survivors re-pair within 3 years in 37 / 21 / 17% and within 5 years in 56 / 43 / 40%, median 5–8 years, beside first-pair medians of 9–15 years — those are waits the rule produces, not waits a mechanism inserts |
| **The invariant** | at every boundary of every run, `ended pairs about a person + (current link) = their lifetime pair count`; zero violations, zero stale links, zero same-boundary end-and-reform, one pair per person per boundary, zero relationship facts |
| **A century, not an equilibrium** | seed 1 living at 25 / 50 / 75 / 100 years is 149 / 151 / 92 / 23 against B1.3's 150 / 151 / 92 / 23 (§14 of the ADR): the population curve is essentially B1.3's, and what moved is episodes — 97 ever formed at 5%, 80 of them by the rule, against the 63 the same seed formed under the old ontology |
| **The household limitation, quantified** | at year 100 only 2 / 1 / 1 of the 6 / 1 / 3 current pairs share a household and **zero** pairs are Fertility-V1-eligible; **no rate was raised to compensate**, because that would tune one subsystem around another's missing behaviour — co-residence is B2's, and this table is what B2 inherits |
| **The control** | the same world and clock with the rule left out (the lifecycle still runs): 1 living person at year 100 and the last current pair gone by year 75 — Campaign A's cliff, with the ended store accumulating on the way down |
| **Target scale** | one annual window on a lifecycle-shaped million-identity state — every second current pair archived undated, the migration's shape: **538–624 ms / 202 MiB** in two recorded runs, 800,000 visited, 300,000 eligible (95,322 carrying ended history), 133,333 candidates, 6,620 commits; the static fixture in the same runs measured 626–701 ms / 194 MiB with 4,648 commits, and the shared three-rule boundary **1,524–1,637 ms** against 1,331–1,345 ms static in the same runs — same shape, ~0.2–0.3 s larger because the pool and the batch are, and still the accepted debt |
| **Correctness** | `PairingAfterEndingTest`: repeat-pair eligibility with one or many ended pairs and no current link, refusal while paired or dead, a same-boundary death that cannot re-pair until the next annual boundary, a migrated schema-23 widow who pairs again with her archived end still undated, and a 120-year run whose save/restart is asserted document-for-document across 24 windows. The same-boundary case chooses a boundary whose addressed draw would pair the survivor at **both** that boundary and the next, so "the window formed nothing" is an order fact and not a failed roll |
| **What it did not do** | no remarriage policy, hazard or cooldown; no household write or move; no relationship fact; no change to the rate, cadence, pool, matcher, kinship rule, draw or order; no B2; no optimization of the accepted annual snapshot debt |

### B1 exit gate

B1 has no separate gate paragraph. The roadmap states B1's outcome in its own slice row — the eligibility
rule, whether pairing is a fact, and the lifecycle of an existing pair — and the criteria it must not fail
are [§8](#8-the-roadmap-ii-exit-gate)'s. The table reads both against the repository's actual evidence.

| B1's stated outcome, and the §8 criteria in its scope | Evidence | Verdict |
| --- | --- | --- |
| **The eligibility rule** (B1 row) | `PairingV1Policy`: living, same settlement, no current pair, a known age of at least 16 with **no ceiling**, one `MALE` and one `FEMALE`, no recorded kin within four generations — and after a pair ends it is the same predicate, unchanged | **MET** |
| **Whether pairing is a fact** (B1 row) | Decided, not deferred: no `PairFormed`, no `PairEnded`, no relationship fact in V1, asserted zero at every boundary of every long run, with the reopen trigger named in [ADR-0054](adr/0054-relationship-lifecycle.md) | **MET** |
| **The lifecycle of an existing pair** (B1 row) | A partner's death ends the current pair inside the death's own commit and archives one record — schema 24, the 23 → 24 migration, and the three document rules, all [measured](adr/0054-relationship-lifecycle.md#b142-as-built) | **MET** |
| **Descendants can autonomously form pairs** (B1.3's acceptance criterion; §8 criterion 1's B-half) | Every seed ends year 100 holding current pairs whose partners were both born after the world began: **6 / 1 / 3** at 5% from 51 / 28 / 49 descendant-descendant episodes ever — and no equilibrium is claimed | **MET** |
| **Known close kin are excluded** | ADR-0051's intersection of two bounded ancestor lists, symmetric in every fixture, first cousins refused both ways; the lifecycle changes nothing in it, and a historical spouse never becomes an ancestor edge | **MET** |
| **Relationships end without erasing history** (B1 row; §8 criteria 9–10) | The end is archived and never overwritten; a migrated end is **undated rather than invented**; a death window that kills both endpoints ends the pair once; no pair can be both current and ended | **MET** |
| **Survivors can later form another current pair** (Campaign B's continuity, in B1's pairing scope) | Asserted against the real predicate, then lived: 25 / 14 / 30 people ever hold a second-or-later pair at 5%, and `PairingAfterEndingTest` takes a survivor through first pair, end and second pair into the 120-year restart | **MET** |
| **Persistence and restart remain deterministic** (§8 criterion 10) | `(boundary, lower id)` unmoved by restart, orientation or relationship ordinal; two identical runs compared row-for-row and summary-for-summary; the uninterrupted world and its save/restart compared document-for-document | **MET** |
| **Measured at the target scale, cadence and granularity stated** (§8 criterion 11) | One annual window at a million identities on a lifecycle-shaped state: **538–624 ms / 202 MiB** in two recorded runs, bounded by one scan, one eligibility filter and one canonical rebuild; no ordinary tick, day boundary or flush gained a scan. The shared annual boundary's crossing is [ADR-0044](adr/0044-mortality-v1-research.md) §12.1's **pre-existing, separately-owned accepted debt** and did not move its owner | **MET** |
| **No frozen surface bypassed** (§8 criterion 12) | The module boundary holds (`checkNoMinecraftReferences` runs in `check`); persistence still owns durability, and B1's one schema change was a registered migration with core and codec tests; B1.4.3 changes no schema and no production code | **MET** |

**Decision: B1 is `COMPLETE / FROZEN`.** Campaign B stays `CURRENT`, and **B2 — Formation and splitting is
`CURRENT NEXT`**. The campaign's own gate is not closed here and is not claimed: households forming,
splitting, dissolving and persisting across a generation is B2–B4's work, and B1 closes what the roadmap
asked B1 for.

### What B2 inherits

The roadmap names B2 exactly: *"A household created from existing people, a person leaving one, and a
household splitting into two — the first real bulk caller, which fires Roadmap I's recorded trigger for a
batched household operation"*. What B1 leaves it is measured rather than predicted:

- **Pairing V1 is settlement-local, not household-local.** The cause is one represented social
  environment, and the rule creates no household — so many formed pairs are **cross-household** by
  construction.
- **New pairs frequently live apart, and the number falls late in the century.** At year 100 only 2 / 1 / 1
  of 6 / 1 / 3 current pairs share a household at 5%, and of the 80 pairs the rule formed on seed 1, **2**
  are co-resident at year 100 against **7** and **9** at years 25 and 50.
- **Fertility V1 requires a shared household**, and the measure is stark: **zero** current pairs are
  Fertility-V1-eligible at year 100 in all three seeds, while current pairs remain — so co-residence, not
  the hazard, is the binding constraint on reproduction, exactly as B1.1 measured and B1.3 restated.
- **Descendants remain in their birth households.** Nothing in B1 moves a person: pairing writes no
  household, and a death's end transition writes no household either.
- **Household composition does not reorganize when a pair forms or ends.** There is no formation, split,
  leave or dissolve operation in the model at all; B2 is the first caller that will need one.

B2 does not begin here. B1 is closed, its rate was re-validated under the lifecycle rather than assumed,
and the household problem it inherits is named above with the numbers a B2 slice can be judged against.

### Roadmap II / Campaign C — Need, Scarcity and Consequence

**Status: `NOT BEGUN`.** *Thesis:* a shortage that does nothing is a report, not a pressure. This
campaign gives a need a consequence and gives capacity a cause, which is what makes scarcity able to
move a person, kill one, or make a settlement build.

**Why it is in Roadmap II.** Campaign D of Roadmap I deliberately stopped at observation and named its
own successor in [§11 of the Roadmap I document](ROADMAP.md#11-what-roadmap-i-does-not-authorize). This
is that successor, and it is a prerequisite for movement and construction rather than a cosmetic
addition: until a shortage can change what a person does, there is nothing for Campaign E or G to be
caused by.

**Prerequisites.** Campaign A (a consequence must be able to be a death), Campaign B (the household is
the unit that needs and goes short).

| Slice | Purpose | Status |
| --- | --- | --- |
| C1 — What a household needs | The need vocabulary beyond the existing one unit of food per living member per day, including whether housing is a need and what "provisioned" means | KNOWN ENOUGH TO IMPLEMENT |
| C2 — What an unmet need does | The effect, owned here and stated as a bounded deterministic consequence on the subjects the model already has — with a severity vocabulary a rule can justify, and no storytelling | **R&D FIRST** |
| C3 — What capacity is | Replace the random walk with a cause: what a settlement's land can support and why one place differs from another, as a narrow operation with a stated owner | **R&D FIRST** |
| C4 — Viability as an observation | A settlement can report that its conditions cannot sustain its people, with coverage stated — the *observation*, so that Campaign A's mortality and Campaign E's movement can consume it | KNOWN ENOUGH TO IMPLEMENT |

**Exit gate.** A shortage has a stated, bounded, deterministic effect on the subjects the model names;
a settlement whose land cannot support its people measurably loses them through causes that can be
named individually; capacity describes somewhere real enough that a person's decision could cite it;
and none of it fabricates a history fact about a person or a household.

**Explicit non-goals.** No disease or epidemiology; no nutrition model beyond what C1–C2 can express;
no famine storytelling, migration (`Roadmap II / Campaign E`), trade (`Roadmap II / Campaign F`) or
construction (`Roadmap II / Campaign G`); no re-tuning of the harvest formula beyond what C3 needs.

**Scale risks.** A per-person per-day consequence is the most likely place in this era for the model to
become O(identities); C2 must act on households or age-bands and be measured. C3 changes a value
Roadmap I's recorded day-boundary work reads, so it owes a re-measurement of that boundary.

**Roadmap I surfaces it depends on.** The ledger's arithmetic and refusals
([ADR-0022](adr/0022-resource-ledger.md), frozen); the harvest formula and its single capacity read
([ADR-0023](adr/0023-food-production.md), frozen); household food-security memory and episodes
([ADR-0026](adr/0026-household-food-security.md), [0027](adr/0027-shortage-episodes.md)); the food-stress
view ([ADR-0028](adr/0028-settlement-food-stress.md)); the capacity drift subsystem and the open
question about capacity's real cause ([ADR-0009](adr/0009-subsistence-capacity.md)).

**Evidence that could reorder it.** C3 is the campaign's one direct assault on a frozen behaviour
(capacity's drift), and it is a *replacement of a placeholder the ADR itself calls a placeholder*, not a
reopen for aesthetics. If the replacement cannot be done inside the existing "one narrow operation, one
explicit owner" shape, that is a real reopening and must be recorded as one.

### Roadmap II / Campaign D — Work, Production and Provisioning

**Status: `NOT BEGUN`.** *Thesis:* what gets produced should follow from who is present and what they
need. This campaign turns labour from a derived number into an allocation, and production from a
single formula into something the model decides.

**Why it is in Roadmap II.** Today labour is *counted*, never *assigned*, and one formula turns it into
one good. A civilization with one producible good has no reason for exchange, no reason to specialize,
and no way for a person's circumstances to depend on what they do.

**Prerequisites.** Campaign B (households as the provisioning unit), Campaign C (needs, and a capacity
that means something).

| Slice | Purpose | Status |
| --- | --- | --- |
| D1 — Who works, at what | The allocation rule: how a settlement's roles get filled from its living adults, deterministically, without a per-person decision at volume | **R&D FIRST** |
| D2 — Production beyond subsistence | A second and third producible good, `TIMBER` finally produced, and the first production chain where two goods are related by a rule rather than a constant | KNOWN ENOUGH TO IMPLEMENT |
| D3 — Workplaces as demand | A workplace that needs workers and a building that needs an operator, as an observation the allocation rule consumes rather than a second authority over occupation | KNOWN ENOUGH TO IMPLEMENT |
| D4 — Provisioning | How a settlement's production responds to its own population and needs — the rule that connects C's needs and D's output without becoming an economy | KNOWN ENOUGH TO IMPLEMENT |

**Exit gate.** With no operator: a settlement's people take up the roles its conditions require, it
produces more than one thing, its output responds to its population and its needs, and no rule reads a
stored total it could have derived from the people the model already records.

**Explicit non-goals.** No wages, prices, currency or markets (`Roadmap II / Campaign F` owns
exchange, and this campaign deliberately does not create a value model); no skills or progression; no
workplace AI; no profession taxonomy beyond what D1 genuinely needs.

**Scale risks.** Allocation is a matching problem over people and workplaces, and the naive
implementation is a scan of all living persons per settlement per day. It must be a bounded, batched,
boundary-cadenced pass over a settlement's own people and measured like Campaign D of Roadmap I was.

**Roadmap I surfaces it depends on.** `Occupation`'s one-role-plus-optional-workplace shape
([ADR-0020](adr/0020-occupation.md), frozen); labour-as-scan (the derived-total discipline); the
ledger ([ADR-0022](adr/0022-resource-ledger.md)); the batched `applyResourceChanges` shape; the
building record's type vocabulary ([ADR-0011](adr/0011-building-projection.md)).

**Evidence that could reorder it.** If D2's second good has no consumer without ownership below a
settlement, Campaign F's ownership slice moves earlier — the same directional exception B4 can create.

### Roadmap II / Campaign E — Mobility: Relocation and Logical Routes

**Status: `NOT BEGUN`.** *Thesis:* people move, and travel is logic. This campaign builds the first
operation that changes a person's settlement, the first state in which a person is between places, and
the first representation of distance — all without pathfinding, without a loaded chunk and without
making a physical entity's presence a condition of anyone arriving.

**Why it is in Roadmap II.** It is the bridge that turns every static difference between settlements
into a cause. Without it, scarcity has nowhere to push anyone and opportunity can draw nobody, and the
civilization stays a set of settlements that never interact.

**Prerequisites.** Campaign B (a household must be able to stay intact or split), Campaign C (a
pressure to leave), Campaign D (an opportunity to arrive for).

| Slice | Purpose | Status |
| --- | --- | --- |
| E1 — Moving a person | The first transaction that changes a `Person`'s settlement, and everything that must move with it or be revalidated: the demographic projection of two settlements, household membership, occupation and workplace, location, and any fact worth recording | KNOWN ENOUGH TO IMPLEMENT |
| E2 — Logical distance and routes | What "far away" means between settlements: a logical link or distance, owned explicitly, with no physical pathfinding and no dependence on terrain | KNOWN ENOUGH TO IMPLEMENT |
| E3 — In transit | A person who has left and not arrived, as a real, persistable, deterministic state — including what happens if the world reloads mid-journey | KNOWN ENOUGH TO IMPLEMENT |
| E4 — Why a person leaves | The decision rule: who leaves, when, and where they choose to go; a policy over observations C, D and B expose | **R&D FIRST** |
| E5 — Arrival, entry and exit | A settlement's population changing because people arrive or leave, recorded coherently in history where a slice decides it should be | KNOWN ENOUGH TO IMPLEMENT |

**Exit gate.** People relocate between settlements for reasons the model can state; identity, kinship,
household membership, occupation and the demographic projection stay coherent across a move; a reload
in the middle of a journey changes nothing about the outcome; and no chunk, entity, path or chunk-loading
participates in any part of it.

**Explicit non-goals.** No physical travel, caravans, roads as world state, navigation, ships or
armies; no refugee or immigration policy beyond what E4 needs; no second movement ontology for
projected entities.

**Scale risks.** E1 is the first slice in this era that must keep a frozen invariant across *two*
subjects at once (both settlements' counts, in one commit) and the first that touches the demographic
authority contract from outside its original callers — it must reuse `applyLivingPopulationChanges`,
never write a count. E3 adds a new persisted state per in-transit person, which grows the monolithic
document the freeze named as the binding resource. E2 and E4 must not become per-tick work.

**Roadmap I surfaces it depends on.** The demographic authority contract
([ADR-0035](adr/0035-demographic-authority.md), frozen); semantic location states
([ADR-0019](adr/0019-semantic-person-location.md), [0021](adr/0021-work-routine.md), frozen); the
routine's batch-commit shape; `WorldPosition` and its open extent question
([ADR-0005](adr/0005-dimension-aware-locations.md)); the projection law that a projected entity is an
observation of a logical person and never their position of record.

**Evidence that could reorder it.** E1 could be pulled forward if B3 (a household dying) or C2 (a
consequence) needs a person to change settlement to stay coherent. If it is, it arrives early *with*
its own invariant work, not as a shortcut.

### Roadmap II / Campaign F — Ownership and Exchange

**Status: `NOT BEGUN`.** *Thesis:* resources should be able to move between people, households and
settlements without being duplicated or destroyed, and the model should be able to say who owns what
before it ever says what it costs.

**Why it is in Roadmap II.** Today one quantity has exactly one owner — the settlement — which makes
production a settlement-level total and exchange structurally impossible. That is not a missing
feature; it is a missing level of the model, and it is the prerequisite for anything that resembles an
economy.

**Prerequisites.** Campaign D (things worth exchanging, produced by someone), Campaign C (needs that
differ), Campaign B (a household as an owner), Campaign E for the inter-settlement half only.

| Slice | Purpose | Status |
| --- | --- | --- |
| F1 — Who owns what | Sub-settlement ownership: whether a household or a person can hold a quantity, and how that relates to the settlement's pool — a shape decision, recorded before it is implemented | KNOWN ENOUGH TO IMPLEMENT |
| F2 — Transfer and conservation | A transfer between two owners in one commit that conserves the total, refuses rather than going negative, and cannot half-apply | KNOWN ENOUGH TO IMPLEMENT |
| F3 — Exchange within a settlement | Household-to-household exchange, and the answer to whether anything is exchanged for it — deliberately *not* a price model unless F4 earns one | **R&D FIRST** |
| F4 — Exchange between settlements | A quantity that is in transit and exists exactly once, its arrival, and the accounting of a shipment that fails | KNOWN ENOUGH TO IMPLEMENT |
| F5 — Why anyone trades | Differentiation: what makes two settlements' situations different enough that moving a quantity is worth doing, citing C's capacity and D's production rather than inventing a preference | **R&D FIRST** |

**Exit gate.** A quantity can move between two owners and is conserved; a shipment in transit exists
exactly once, survives a restart, and is deterministic; a failed shipment loses exactly what it says it
lost and records that; and the model has not acquired a second, incompatible notion of value.

**Explicit non-goals.** No currency, prices, markets, merchants, taxation or trade routes as world
state; no caravans or any physical transport; no stock markets, contracts or credit.

**Scale risks.** Ownership below the settlement multiplies the number of owners and therefore the
document's size and the batch operations' cost — the same growth the freeze named as the binding
resource. F4's in-transit quantities are new persisted state per shipment. Neither may be implemented as
a per-tick scan.

**Roadmap I surfaces it depends on.** The ledger's exact arithmetic and refusal semantics
([ADR-0022](adr/0022-resource-ledger.md), frozen); `applyResourceChanges` as the batched commit shape;
the harvest and consumption rules that currently assume a single pool.

**Evidence that could reorder it.** *This campaign's first slice does not depend on Campaign E at all*
— local ownership and local exchange need no routes. If the era reaches F with E incomplete, F1–F3 may
run first; that is the clearest case in this era of the order being directional rather than a queue.

### Roadmap II / Campaign G — Growth, Formation and the Built Response

**Status: `NOT BEGUN`.** *Thesis:* settlements should grow, contract and come into being because the
people in and around them need somewhere to be — and buildings should arise from that need rather than
from a command.

**Why it is in Roadmap II.** It is the campaign where the era's outcomes become visible in the world
the player can actually see: a settlement's building stock, its size, and its existence follow from its
people instead of from an operator, which is the difference between a simulation and a diorama. It is
last because it consumes nearly everything before it and because it is the campaign most likely to
multiply physical projection work.

**Prerequisites.** Campaigns B, C, D and E — housing demand needs households, pressure needs need,
buildings need production and labour, and founding needs movement.

| Slice | Purpose | Status |
| --- | --- | --- |
| G1 — Demand-driven construction | A settlement can observe that its households need a dwelling (or its work needs a workplace), owned by the construction side, and realise it through the existing bounded, resumable, projected path | KNOWN ENOUGH TO IMPLEMENT |
| G2 — Housing as a real constraint | What it means for a household to have no home, and how that interacts with B's formation rules rather than contradicting them | KNOWN ENOUGH TO IMPLEMENT |
| G3 — Founding from a cause | A settlement coming into existence because a group of people settled somewhere: the first founding that is not an operator act, and the answer to what a new settlement starts with | **R&D FIRST** |
| G4 — Abandonment | A settlement ceasing to exist, which forces the id high-water-mark question and gives the settlement-mutation owner its first real job | **R&D FIRST** |
| G5 — Growth as an observation | A settlement's trajectory, offered as a derived view with its coverage stated, so a later era's politics or the player can read it without it becoming an authority | KNOWN ENOUGH TO IMPLEMENT |

**Exit gate.** A settlement's building stock and its population respond to each other through rules
that can be stated; a new settlement can come into being and an existing one can cease to exist without
an operator, with its people accounted for as `Person` transitions and its records coherent; the id
allocation question has an answer; and none of it projects unbounded physical work into one tick.

**Explicit non-goals.** No city planning, zoning, infrastructure networks, districts, territory,
architecture generation, or settlement-level AI. No politics or governance (that is a later era). No
destruction or siege.

**Scale risks.** G1's demand pass must be the batched whole-world shape, not a per-settlement scan.
Founding is quadratic in the settlement count (recorded: ≈5.5 s for 16,000) — today that is safe
because only an operator founds a settlement, and G3 makes it a routine occurrence, so G3 is the
campaign where the deferred batched founding operation is earned. G4 gives the world its first deletion,
which the id scheme cannot survive unchanged. Physical projection volume becomes a policy question
G1 must answer explicitly rather than assume.

**Roadmap I surfaces it depends on.** The building record and its bounded, additive, one-way projection
([ADR-0011](adr/0011-building-projection.md), [0012](adr/0012-logical-construction.md),
[0013](adr/0013-batched-projection-apply.md), frozen); settlement id allocation and the open
high-water-mark question ([ADR-0004](adr/0004-settlements.md)); the "what owns settlement mutation"
open decision; `SettlementFounded` as the one history fact this era's founding path can reuse.

**Evidence that could reorder it.** G1 and G2 could move earlier if C's housing need lands before D is
complete. G4 is the slice most likely to be deferred past the era if deletion turns out to require a
schema decision heavier than the capability is worth — recorded honestly as a deferred trigger rather
than force-fitted.

## 7. Chronology: why the campaigns are directional, not a queue

The intended order is **A → B → C → D → E → F → G**, and it is an order of *dependencies*, not a
schedule. Two things about it are deliberate:

- **Two exceptions are already visible in the design, and they are recorded rather than smoothed out.**
  Campaign F's first three slices do not depend on Campaign E; Campaign B's fourth slice may force
  Campaign F's first slice earlier than "F". Both are consequences of real dependencies, not of
  preference.
- **A later campaign may reopen an earlier one.** Roadmap I's record shows exactly this happening and
  it worked ([ROADMAP.md §6](ROADMAP.md#6-chronology-why-the-campaigns-are-not-a-queue)). The same
  permission applies inside this era, and it does not require ceremony — a campaign inside an active era
  is not a frozen surface.

What a later campaign **may not** do is force a frozen Roadmap I surface open. That has its own rule,
its own evidence requirement, and its own record.

**Therefore, for future work in this era:**

- campaigns have an intended order, and evidence may justify entering a later campaign early;
- campaigns may narrow, expand, split into more slices, or be abandoned when evidence justifies it;
- a slice may be re-derived when its campaign opens — the slices above are provisional by design;
- **task numbering must never force architecture**, and neither must this document's numbering.

## 8. The Roadmap II exit gate

This era becomes `COMPLETE / FROZEN` only when every criterion below is `MET`, and a criterion is `MET`
only when the repository **proves** it — a mechanism existing is not proof that the property holds, and
a campaign being closed is not proof of its outcome. The gate describes observable civilization
capability, which is why it is stated as outcomes rather than as features.

| # | Criterion | Covers |
| --- | --- | --- |
| 1 | A settlement can sustain multiple generations with no operator-created people: births and deaths arrive from rules, and the settlement's composition changes because of them | A, B |
| 2 | A human population can change only through real `Person` transitions — no rule, system, shortcut or migration view can move a count, and the demographic invariant holds after every operation | A, and Roadmap I's law 3, re-proved at this era's scale |
| 3 | Households form, split, dissolve and persist across a generation coherently, with no person implicitly moved, and their number stays bounded by the population that supports them | B |
| 4 | A need that goes unmet has a stated, bounded, deterministic consequence, and a settlement whose land cannot support its people measurably loses them through nameable causes | C |
| 5 | Labour and production respond to population and conditions: roles are filled by a rule, more than one good is produced, and output follows from need rather than from a constant | C, D |
| 6 | Resources move between owners and settlements without duplication or loss, conserved across a transfer, an in-transit shipment and a failed shipment | F |
| 7 | People relocate between settlements for reasons the model can state, with identity, kinship, household and occupation coherent across the move and a reload mid-journey changing nothing | E |
| 8 | A settlement's growth, contraction and built stock follow from its people and its conditions, and a settlement can come into being and cease to exist from causes rather than commands | G |
| 9 | The world continues coherently over decades of simulated time with nobody observing it: no anonymous people appear, no rule degrades, no state grows without bound, and no outcome depends on loadedness | all |
| 10 | Save and restart preserve the same civilization truth: no migration that invents a value, no demographic correction needed in a world that was already correct, and no rule's outcome changed by the restart | all |
| 11 | The era's new workloads are measured at the declared target scale and stay inside Roadmap I's contracts: no ordinary tick, day boundary or flush acquires a scan over a million identities, and every new rule states its cadence and granularity | all, against [ROADMAP.md §9a](ROADMAP.md#9a-the-target-scale-contract) |
| 12 | No frozen Roadmap I surface was bypassed: projection still never owns truth, the module boundary holds, persistence still owns durability and nothing else, and any reopening that did occur is recorded with its evidence | all |

**Not criteria, deliberately:** a specific number of people, a growth rate, a balance between births and
deaths, any particular economic outcome, or any gameplay "feel". This is an engine era. A world where
every settlement slowly empties because the mortality rule is harsh is a *correct* Roadmap II world; a
world where that cannot be explained is not.

**Criteria 9–12 are era-level properties, not campaign deliverables.** No campaign owns "nothing grows
without bound" or "no frozen surface was bypassed"; they are checked at the freeze against the whole
era's evidence, exactly as Roadmap I's navigability and build-modesty criteria were. A campaign that
cannot name the criterion it closes is not a campaign ([§3](#3-the-chain-and-the-status-vocabulary)).

## 9. Research: what must not be implemented before R&D

The distinction the era needs is not "hard versus easy" — it is **whether the repository can already
say what the answer should be.** A slice may be implemented when the decision it embodies is a decision
the implementation can state; a slice marked `R&D FIRST` may not be implemented until a recorded
decision exists, and that decision belongs in an ADR like every other one.

**`R&D FIRST` — do not implement before a decision is recorded:**

| Area | The question that must be answered first |
| --- | --- |
| Fertility | Who may have a child, how often, what eligibility reads, and whether the model needs a biological distinction it does not currently have |
| Mortality | What ends a life, what a *cause* means when it is recorded, and how a rule can be honest about this without becoming a scripted cull |
| Allocation of labour | The matching rule between a settlement's living adults and its roles — both the policy and the bounded shape that keeps it off the per-person path |
| Migration decision | Who leaves, when, and how a destination is chosen, without a preference model nobody has justified |
| Local exchange | Whether anything is exchanged *for* a transfer, and if so what a "price" is in a model with no value system |
| Trade viability | What makes two settlements' situations different enough that moving a quantity is worth doing |
| Founding from a cause | What a new settlement starts with, who is there, and how the id allocation scheme survives creation and deletion |
| Abandonment | What ceasing to exist means for a settlement's records, its people and its id |
| Capacity's cause | What a settlement's land *is* in a purely logical world, and whether capacity changes in steps or continuously |

**`KNOWN ENOUGH TO IMPLEMENT`** — these are decisions and mechanisms, not research, and they may not be
parked behind an R&D label to avoid doing them: the human meaning of time; life stages derived from
`birthAt`; the demographic seam and its invariants; the person-reassignment transaction; logical
distance between settlements; in-transit state; demand as an observation; the transfer-and-conservation
shape; sub-settlement ownership as a shape; housing as a constraint; growth as a derived view.

**The rule against research as an excuse.** A campaign may not defer a slice that is `KNOWN ENOUGH TO
IMPLEMENT` because a neighbouring slice is `R&D FIRST`. The known slice gets built, and the research
slice is either decided or the campaign is narrowed and says so.

## 10. Roadmap I limitations, and the trigger each becomes

Roadmap I's freeze record names its own limitations. This era inherits them; none of them is proactively
fixed here, and each is listed with the campaign that could actually make it fire. **A trigger firing is
evidence, and evidence is the only thing that reopens a frozen surface.**

| Roadmap I limitation | Becomes a trigger when | First campaign that could fire it |
| --- | --- | --- |
| The file is monolithic and every save rewrites all of it | per-person state multiplies (history from real lives, ownership below a settlement, in-transit cargo) enough that the whole-document write stops being acceptable | B, F (state growth); A (history growth) |
| Background preparation is expensive at the target (17.2 s per generation) | a campaign's new state grows the document enough that a shortened autosave interval becomes necessary | A, F |
| The synchronous fallback is very expensive (≈12 s) | a campaign makes the fallback common rather than exceptional — for example a rule that forces a flush at a boundary | any, but only via measurement |
| Prepared-candidate transient memory (1,271 MiB at 1M) | a campaign raises the per-person byte cost enough to change the required heap at the declared target | F, E (in-transit state) |
| `WorldHistory.all()` copy is the capture's whole non-constant part (3.9 ms of 4.47 ms) | a real rule makes history grow per life event until the capture is the binding cost | A (a birth and a death per life, over decades) |
| Person storage is object-heavy (≈420 B) | sparse detail becomes necessary — ADR-0030 already records this as the second condition for universal identity | none in this era. The **record shape is unchanged** — A4.3 adds one field to every person, decided by A4.2 and measured at 23.4–24.7 B, and A4.4.2 makes an existing one optional, measured by A4.4.1 at +16 B when a name is present and **−48.9 B** when it is not. Neither is sparse detail and neither fires the trigger; this cell's "deliberately unchanged" now reads as "unchanged in shape, and extended once and relaxed once by recorded decisions" |
| One million is a capacity target, not a processing budget | a new rule scans all identities on an ordinary path | A, D, E — the three campaigns whose rules are the most natural per-person loops |
| Physical embodiment scale is unspecified | a campaign makes projection volume a decision rather than a consequence | G |
| Household creation and founding are quadratic — deferred on "a real bulk caller" | a rule creates households or settlements at volume | B (households), G (settlements) |
| The settlement→`Person` index is deferred on "a real per-day whole-world demographic pass" | a demographic rule genuinely needs the reverse query every day | A — the most likely firing in this era, and the measurement must come first |
| No demographic policy exists | **already fired** — this era exists to answer it | A |
| History paging / an index is deferred on "a caller that needs history in parts" | an era-level system reads history rather than appending to it | not this era; recorded as a future trigger |

## 11. Not authorized by Roadmap II absent evidence

Roadmap II is a foundation era. The following are not in it, and a future era may adopt any of them —
but the adoption arrives with its own era, its own evidence and its own gate:

> **NOT AUTHORIZED BY ROADMAP II ABSENT EVIDENCE.**

Formal political systems · diplomacy · warfare · armies · territory and borders · religion · culture ·
art · music · language and naming law · knowledge propagation and education · technology diffusion and
research · detailed ecology · full animal simulation · weather and climate as systems · a grounded
Minecraft mythos replacement · player-survival redesign · custom NPC runtime · custom navigation ·
custom rendering · supernatural systems · a standalone engine or body · deep Watcher or
history-information systems · romantic, social or emotional simulation beyond what pairing requires.

Three repo-specific items sit in the same class, because they are *named* and therefore tempting:

- **Health and disease.** They read like the natural companion to Campaign C's scarcity, and they are
  not in this era. A disease model needs a biological substrate this era does not build, and it would be
  a second layer of policy on top of a mortality policy that does not exist yet. This is the deferred
  item most likely to be genuinely earned by Roadmap II, which is a reason to leave it explicitly
  deferred rather than to smuggle in a health state "while we are here".
- **The MATERIALIZATION north star** — abstract caravans and armies, progressive world projection, typed
  deltas. Its constraints remain recorded so Campaign E's travel, Campaign F's shipments and Campaign G's
  projection cannot make them impossible; still not authorized as work.
- **Sparse or packed `Person` storage, persistence sharding, and a history index.** Each has a named
  trigger ([§10](#10-roadmap-i-limitations-and-the-trigger-each-becomes)); none is authorized by this era.

## 12. Repository Knowledge Architecture V1

**Decision: authorized, as `Roadmap II / Campaign A / A0` — a bounded documentation checkpoint, not a
campaign and not an era.** Roadmap I deferred the wider reorganization to "its own era"
([ROADMAP.md §12](ROADMAP.md#12-deferred-by-measurement-or-threshold),
[§2](ROADMAP.md#2-what-this-document-is-and-what-it-is-not)); this era is where that trigger fires, and
the audit behind this document is the evidence that it fires for a reason rather than by preference:

- The repository now has **two era documents** where it had one, and an agent can no longer learn what
  is authorized from a single file. This very document is the first artefact of that problem.
- Roadmap I's exit criterion 15 — "navigable by a future coding agent" — was met *for one era with one
  era document* and explicitly deferred the rest.
- **35 ADRs, ~9,000 lines of documentation, and 220 tracked files (160 of them Java)** already make
  "what owns this?" a question that is answered by reading across several documents — README,
  ARCHITECTURE, SIMULATION, PERFORMANCE, the ADR index and an era roadmap — and the cost of that only
  grows from here.

**Purpose.** Let a future agent — human or not — load *targeted context* instead of rediscovering the
repository: given a task, find the era, the campaign, the owning ADR, the affected document and the
verification layer without reading everything. Concretely: a durable entry point that answers "where
does truth live for X", an ADR index with one line per decision, a map from subsystem to owning ADR to
governing document, and an explicit statement of what is deferred and what a future era may assume.

**Boundary — what A0 must not do.** No package or source restructuring. No doc generation, no new doc
tooling, no wiki, no metadata format that has to be maintained. No rewriting of any ADR's reasoning and
no editing of Roadmap I's record. No new documentation *content*: A0 reorganizes, indexes and
cross-references what exists, and where it finds a stale claim it fixes only navigation.

**Why it is first rather than a campaign.** It is not architecture and it does not produce behaviour, so
it does not deserve a campaign. It is also not blocking A1: if A0 has not run when A1 begins, A1 still
begins. Its place is "do this before the repository grows again", which is now.

### A0 as built

`COMPLETE / FROZEN`. Three artefacts and two refusals, and the refusals are the part worth recording,
because a knowledge architecture fails by growing rather than by being wrong:

| Artefact | What it is | Why it is not a new source of truth |
| --- | --- | --- |
| [docs/README.md](README.md) | The router: the five kinds of document kept apart, one task-shaped route per kind of work, the intended reading order, and one line per document in the repository | It links and never restates; where it named the same fact twice, that would be the defect it is meant to catch |
| [docs/adr/README.md](adr/README.md) | The ADR index: one routing line per decision, all 35 present exactly once, plus a supersession map | It quotes each record's own title and status and settles nothing; the ADR remains the authority |
| [docs/OWNERSHIP.md](OWNERSHIP.md) | The contract layer: 17 domains with what each owns and does not own, and nine cross-domain boundaries | It states ownership, not behaviour. Behaviour stays in [SIMULATION.md](SIMULATION.md) |

**Refused, with reasons rather than silence.** No per-module documents: the domains in `OWNERSHIP.md`
already cover every domain, and the glue's own classes are listed one line each in
[ARCHITECTURE.md](ARCHITECTURE.md#the-shape-of-the-thing) — a directory does not earn a document by
existing. No local `AGENTS.md` files either: the root file's laws are global and checkable, and no
directory has invariants that are both unique to it and not already recorded in its owning ADR. If one
later does, that is when it earns one.

**Deliberately not built**, and this is the falsification test A0 set itself: no YAML or JSON manifests,
no machine-readable dependency graph, no doc parser, no validation tooling, and no physical
reorganization — no packages moved, no modules split, no Markdown relocated, no ADR renamed. Markdown is
enough until a real machine consumer earns something more structured, and a directory is not a machine
consumer.

**What it corrected.** Two claims that directly contradicted frozen truth, both in
[ARCHITECTURE.md](ARCHITECTURE.md): the assertion that the population pass still rebuilt its snapshots
in a fixed order, and the assertion that nothing reconciled the aggregate with the identities and that
which one is authoritative was still undecided. Both had been true before E4.3 and were false after it.
No ADR conclusion was rewritten; the affected records already carry their own E4.3 notes.

**How the routing was tested rather than asserted.** Six representative tasks — change birth semantics,
work on household formation, change food allocation, investigate save latency, modify projection, add a
migration rule — were walked starting only from the router. Five gaps came out of it and all five were
then fixed in the router: the demographic route did not say the history rule constrains which occurrences
may become facts; the household route did not say that formation is unauthorized until this era's
Campaign B exists; the latency route did not name the durability contract whose two operating modes have
completely different costs; the frozen-surface warning was implicit instead of stated once for all
routes; and the "adding a new rule" route did not require establishing that a rule is authorized before
designing it. **A route that needs a document it does not name is a defect, not a user error** — which is
the property that makes this section testable at all, and why it is recorded here rather than in the
router.

## 13. What would falsify this roadmap

Recorded so a later reader can check whether this document was *right* rather than merely confident, and
because each of these was actually run against the design above.

| Attack | Result |
| --- | --- |
| **Does the campaign order follow real dependencies?** | Yes, and this question changed the order before it was written down. The first shape considered was a feature sequence ("food, then economy, then mobility"); reading the gaps as dependencies showed scarcity is *causally inert* today ([§4.2](#42-the-causal-links-that-are-missing) item 8), so a consequence campaign must precede movement and construction rather than follow them — which is why C is a campaign about consequences and not about food. |
| **Does any campaign require a capability scheduled after it?** | No campaign does. Two *slices* do, and both are recorded as directional exceptions rather than hidden: B4 may need F1's ownership, and F's local half needs no E. |
| **Are two campaigns claiming the same truth?** | Checked against the ownership column in [Appendix A](#appendix-a--the-campaigns-at-a-glance). The one real risk is occupation: Campaign D allocates roles while Roadmap I's `Occupation` already *records* one, so D owns the rule and the record stays Roadmap I's (frozen) shape. Campaign C owns capacity's cause, and Campaign D must not infer capacity from output. |
| **Are politics, war or culture smuggled in?** | No. Every one is in [§11](#11-not-authorized-by-roadmap-ii-absent-evidence), and no campaign's exit gate can be satisfied by them. |
| **Are anonymous humans reintroduced anywhere?** | The one place this could happen is a campaign that wants a population count to move without moving a person — G5's growth *view*, C4's viability *observation* and A's rules are all explicitly observations or `Person` transitions. Law 3 makes this an attack that fails structurally, not by discipline. |
| **Is any proposed system likely to scan all million identities?** | Three are named as scale risks with the exact wrong implementation and the bounded shape required: A's fertility/mortality, D's allocation, E's movement decision. The attack did not find a campaign that can *only* be built as a scan. |
| **Are Roadmap I's limitations being ignored?** | Each is carried into [§10](#10-roadmap-i-limitations-and-the-trigger-each-becomes) with the campaign that could fire it. The one that is already fired is the absence of demographic policy, which is this era's whole subject. |
| **Is a future implementation choice frozen before evidence exists?** | Checked hard, and it changed the design: the first cut of Campaign C included a *health state*, which would have frozen an age/life-stage representation before A2 exists; it was moved to [§11](#11-not-authorized-by-roadmap-ii-absent-evidence). No campaign in this document specifies an API, a schema version, a cadence number, an `order()` value or a storage layout. |
| **Are obvious prerequisites missing?** | Two were added by this attack: A6 (how a world begins with people — Roadmap I left founding empty and honest, *someone* has to decide it), and B5 (re-reading the `Household` shape against rules that finally use the reverse lookup, which Roadmap I measured as a scan by design). |
| **Is a campaign merely a feature bucket?** | Every campaign was re-tested by asking whether it can be renamed to one feature. Campaign A survived because the demographic *seam* is not fertility; D survived because allocation and production are separable problems; the one that failed the test was a single "Economy" campaign, which split into C (need and consequence), D (work and production) and F (ownership and exchange) precisely because "economy" named nothing causal. |
| **Could a future agent determine what is and is not authorized?** | That is what [§11](#11-not-authorized-by-roadmap-ii-absent-evidence), [§9](#9-research-what-must-not-be-implemented-before-rd) and the per-campaign non-goals are for, and it is the reason A0 exists. It is also the attack most likely to **fail later** rather than now: as the repository grows, the per-campaign non-goals have no index, which is a concrete input to A0. |

**Unresolved, recorded honestly rather than papered over:**

- Whether Campaign A's rules can stay cohort-granular once a death must restructure a household, an
  occupation and a pairing at once is **not known** — it is a design question A's opening owes an
  answer to, and its answer may add a slice.
- Whether Campaign F's ownership level belongs at the household or at the person is **not decided**; F1
  exists to decide it.
- Whether Campaign G is wholly achievable inside this era is **not certain**. G4 in particular may be
  deferred past the era's freeze on its own recorded trigger, which would narrow criterion 8 rather than
  weaken it — the roadmap is allowed to end smaller than it started, as long as it says so.

## Appendix A — the campaigns at a glance

| Campaign | Architectural purpose | Owns | Prerequisites | Scale risk that must be measured | Status |
| --- | --- | --- | --- | --- | --- |
| A — The Demographic Turn | Give time a human meaning and life a substrate, then make birth and death rules | Whether anyone is born, ages or dies | Roadmap I only | A demographic rule over all identities | ACTIVE / CURRENT |
| B — Kin, Household and Continuity | Make the household the unit that outlives its founders | Formation, pairing, splitting, dissolution, continuity | A | Household creation and reverse lookups | **CURRENT** — B1 frozen (B1.1–B1.4.3), B2 next |
| C — Need, Scarcity and Consequence | Give an unmet need a consequence and give capacity a cause | Needs, their effects, what land supports | A, B | A per-person per-day consequence | NOT BEGUN |
| D — Work, Production and Provisioning | Make what is produced follow from who is present | Who works at what, and what is produced | B, C | Allocation as a matching scan | NOT BEGUN |
| E — Mobility | Let people move, as logic | Relocation, logical distance, in-transit state, the decision to leave | B, C, D | Two-settlement invariant in one commit; in-transit persistence | NOT BEGUN |
| F — Ownership and Exchange | Let a quantity move between owners without duplication | Who owns what, transfer, conservation, shipments | D, C, B (E for the inter-settlement half) | Owner count growth in a monolithic document | NOT BEGUN |
| G — Growth, Formation and the Built Response | Make settlements and their buildings follow from need | Demand-driven construction, founding, abandonment, growth observation | B, C, D, E | Founding at volume; first deletion; projection volume | NOT BEGUN |

## Appendix B — where the frozen evidence lives

This era leans on Roadmap I constantly, and the point of this appendix is that it never has to guess
where the argument is. **Roadmap I is not restated here; it is cited.**

| What this era depends on | Read |
| --- | --- |
| Why the eras exist at all, and the era/status vocabulary | [ROADMAP.md §1–3](ROADMAP.md#1-what-roadmap-i-is) |
| Where this era's own checkpoints are recorded | [Appendix C](#appendix-c--checkpoints-in-this-era) |
| The frozen campaigns, their slices and their frozen surfaces | [ROADMAP.md §5](ROADMAP.md#5-campaigns), [Appendix B](ROADMAP.md#appendix-b--what-each-campaign-owns-in-one-line) |
| The binding laws of the foundation | [ROADMAP.md §7](ROADMAP.md#7-the-central-laws-of-roadmap-i) |
| The only reasons a frozen surface reopens | [ROADMAP.md §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) |
| The declared target scale this era's new workloads are judged against | [ROADMAP.md §9a](ROADMAP.md#9a-the-target-scale-contract) |
| The freeze record, its measured guarantees, its known limitations and the attacks it survived | [ROADMAP.md §10a](ROADMAP.md#10a-the-roadmap-i-freeze-record) |
| What Roadmap I refused to authorize, and the deferred triggers with their thresholds | [ROADMAP.md §11–12](ROADMAP.md#11-what-roadmap-i-does-not-authorize) |
| The demographic law this era must not weaken | [ADR-0035](adr/0035-demographic-authority.md), [ADR-0007](adr/0007-population.md) |
| What a `Person` is | [ADR-0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md), [0018](adr/0018-logical-death.md), [0019](adr/0019-semantic-person-location.md), [0020](adr/0020-occupation.md), [0021](adr/0021-work-routine.md) |
| What a settlement, a household and a resource are | [ADR-0004](adr/0004-settlements.md), [0014](adr/0014-households.md), [0015](adr/0015-kinship.md), [0022](adr/0022-resource-ledger.md) |
| What food currently does, and what it deliberately does not | [ADR-0023](adr/0023-food-production.md), [0024](adr/0024-household-consumption.md), [0026](adr/0026-household-food-security.md), [0028](adr/0028-settlement-food-stress.md) |
| The measured costs this era must not regress | [PERFORMANCE.md](PERFORMANCE.md) |
| How anything in this era would be verified | [TESTING.md](TESTING.md) |
| The durability and schema rules a campaign changing persisted state must obey | [PERSISTENCE.md](PERSISTENCE.md) |
| The projection constraints Campaign E, F and G may not make impossible | [MATERIALIZATION.md](MATERIALIZATION.md) |

---

## Appendix C — checkpoints in this era

Roadmap I's appendix is a commit ledger because that era's work was recorded as commits before it was
recorded as campaigns. This era starts with a campaign design, so its checkpoint ledger begins here and
stays short: one row per verified checkpoint, in the order they land. **A slice cannot stamp its own
hash into the tree it is committing**, so each row is written by the checkpoint that follows it — the
ledger is therefore one row behind the working tree by construction, and the newest checkpoint appears
here when the next one lands.

| # | Commit | Delivered | Slice |
| ---: | --- | --- | --- |
| 1 | `6a9ba4a` | This document: the Roadmap II thesis, the capability audit and missing causal links it starts from, seven campaigns derived from those dependencies, the era's exit gate, the research boundary, the carried-forward limits and the non-authorization | — (documentation only; the era's authoring checkpoint) |
| 2 | `e5a7a03` | Repository Knowledge Architecture V1: the router, the ADR index and the contract map, with no new source of truth and no reorganization | A0 |
| 3 | `a914949` | Human time: the one definition of a human day, year and age, plus the derived query every later life rule reads — Roadmap II's first ADR | A1 |
| 4 | `106bbfd` | Life stages: `CHILD`/`ADULT`/`ELDER` as a derived reading of an age, with the model's one age dependency — no stored stage, no subsystem, no schema change | A2 |
| 5 | `c036f8f` | The demographic seam: a rule decides and a canonical transaction commits, with no rule registered, no batch primitive, no index and no schema change | A3 |
| 6 | `7363ee1` | Fertility V1 research: the candidate is an existing canonical pair on a 30-day window, and the measurement earned two prerequisites — a batched birth commit and an authorized source of names — instead of a policy | A4.1 |
| 7 | `f7de6f5` | Reproductive identity research: the durable record states no reproductive biology, so a natural birth's coherence is unanswerable; one honestly-unknown stored fact is decided, and compatibility is left to fertility rather than the birth transaction — the era's first reopening of a frozen Roadmap I surface, decided before it was taken | A4.2 |
| 8 | `4654a0d` | Reproductive identity, implemented: the field, the schema-21 field and stamp-only migration, a stated value at every creation path, the operator argument, the history snapshot that needed no change — and one correction, because the record's proposed randomness address was a newborn id that cannot exist before the transaction that would draw for it commits | A4.3 |
| 9 | `8734641` | Name and identity-label semantics: an audit finds a name is metadata and `PersonId` is the whole of identity, so a person a rule creates may have **no name**, no technical label is stored, no id is reserved to build one, and the roadmapped "name provision" is recorded as not needed — with the unnamed case measured as **cheaper** than today's world | A4.4.1 |
| 10 | `ffdbe2d` | Make a person's human name optional, so a rule can create someone it cannot name: `Optional<String> name` at schema 22 with a stamp-only step, a birth that requires no name, and no stored label anywhere | A4.4.2 |
| 11 | `9346629` | Commit a fertility window's births once, so the rule that will propose them can be sized: one rule with two entry shapes, staged publication, contiguous ids over the accepted subset, and a measured 870× at the window A4.1 called a prerequisite | A4.5 |
| 12 | `25be2f7` | Let an existing pair have a child on its own: the first registered demographic rule, a hazard chosen by a four-build sweep, and a 30-day window — **the candidate checkpoint, superseded by the correction that follows it**, which found that its own documentation claimed a 7,200-tick cadence while the code ran on 720,000, and that two harnesses had stopped measuring the production subsystem set | A4.6 (candidate) |
| 13 | `256b77f` | Correct the cadence claim the code never made, re-measure the day with the sixth subsystem actually in it, and declare the snapshot rebuild acceptable debt with a named trigger: **A4.6 frozen** | A4.6 |
| 14 | `188b3b1` | Find that mortality has no cause to record and cannot be written yet: age is an input to risk and never a cause, an unknown age gets its own hazard rather than immortality, six bands chosen by a measured sweep, and a **190 ms death** that makes a hundred deaths in a window a nineteen-second stall — research only, with no policy, no subsystem and no autonomous death | A5.1 |
| 15 | `1f8af52` | Commit a mortality window's deaths once: one rule with two entry shapes, a repeated id inside a batch refused as a repeat rather than killing twice, the history guard consulted before the first mutation so a backward-dated fact can no longer follow an already-applied death, and **zero household, spouse and parent writes** — 100 deaths at a million identities from ~24–31 s to 174–563 ms, with the ~10% single-death regression reported rather than hidden | A5.2 |
| 16 | `d4f870d` | Let a person die on the rule's own authority: the six frozen bands, a 30-day window, one addressed draw, and **no cause** — the production table verified to select *exactly* the same people in the same windows as the researched curve, an unknown age given its own 8,000 ppm fallback, and a measured boundary that turned the A4.6 snapshot debt from acceptable into a named trigger (a 1M shared boundary costs **957 ms**, and the *birth* batch is the larger half) | A5.3 |
| 17 | `4d67768` | Founding population research: **a founder is an identity that predates the record** and gets no `PersonBorn` fact; the age model needs no randomness because every field is a function of an ordinal; a 32-seed characterization finds the loop grows for ~25 years, goes demographically inert at ~45, and empties at year 100 in 84/53/22/3% of runs at 20/50/100/200 — and it finds that **the clock cannot represent a founder at all**, so the epoch, a settlement host and a create/load discriminator are named as prerequisites. Research only: no founder is created by any code | A6.1 |

| 18 | `b925ba8` | Found a world's initial population in one transaction, not one founder at a time: a third creation shape with per-person `birthAt` and no parents at all, plan-local ordinal references, ids in founder order with none consumed on refusal, the canonical spouse link staged on the lower id, **no fertility check**, and all-or-nothing publication with the per-step proof it cannot fail — 1,000 founders in 2.72 ms against 74.26 ms for the loop, allocating 53.9× less. **Called by nothing** | A6.2 |
| 19 | `164777c` | Begin a genuinely new world at its epoch, with one settlement, exactly once: the durable create/load discriminator is the simulation document's existence rather than a schema stamp — because a migrated empty world carries the current version exactly as a bootstrapped one does, which falsified A6.1's proposal — and the epoch (974 whole 30-day windows = 701,280,000 ticks) is derived from the oldest authorised founder age. One settlement from the ordinary allocator, unnamed and unrecorded; `Settlement.name` optional at schema 23; no person and no founding commit. **The seam A6.4 works behind** | A6.3 |
| 21 | *(stamped when the next checkpoint lands)* | Measure Campaign A's last clause instead of arguing it: a decade of unattended logical time at the target scale, **122 windows = 3,660 days = 87,840,000 ticks at 1,000,000 persistent identities**, with every tick attributed to a quiet tick, an ordinary day boundary or a demographic boundary. Five executions: worst demographic boundary **933.6 ms** against the demographic transaction's own recorded 1 s trigger (714–934 ms across runs), 69.2–83.3 s of server-thread time for the whole horizon, quiet ticks 14.0–24.6 ns, and identical structure in every run — 93,420 births, 101,385 deaths, history 644,167 → 838,972 facts and **no population correction at any of the 122 boundaries**. The same decade interrupted halfway by a capture and a real load ends **byte-identical**, and the production composition's own day is measured at one 30-day window rather than run for 3,660 days, with that arithmetic labelled wherever it appears. The applicable budget is decided by quotation — the 50 ms is a prepared-path persistence budget by its own text, so the gate is judged on the transaction's 1 s trigger and the crossed second trigger stays owned debt. **No production behaviour changed; Campaign A's gate is `MET` and the campaign is `COMPLETE / FROZEN`** | A6.5 |
| 20 | `ed631db` | A world begins with **one hundred dated people**, and the beginning is **one indivisible write**: the production founding policy (six bands apportioned by largest remainder, ages spread **in ticks** so no two founders share a birthday, recorded biology alternating with no invented `INTERSEX` frequency, 80% of reproductive-age founders paired by corresponding positions in two age-ordered lists, four per household with a pair never split to fit), one automatic caller for the founding transaction with **no save requested between the settlement and the people**, every founder dated so the unknown-age fallback carries none of them, and the schema unchanged at 23. A disposable dedicated server booted four times closed the discriminator's file-existence half end-to-end — fresh once, `fresh bootstrap=false` three times on the same document — and exposed that a brand-new world's first flush was failing `NoSuchFileException` because nothing created its own data directory, now fixed and pinned. **Campaign A's gate is evaluated rather than assumed: four clauses `MET`, the target-scale clause `NOT MET`** | A6.4 |

**This ledger trails by one row, on purpose, and the reason is Roadmap I's.** A row carries its
commit's hash, and a commit's hash cannot be written into a file that commit contains, so a row is
stamped by the revision after it — exactly as Roadmap I's [row 41](ROADMAP.md#appendix-a--the-reconstruction-every-checkpoint-by-campaign-and-slice)
was stamped by the revision after the freeze. A reader looking for the newest checkpoint's hash before
then finds it in the repository's history.

---

*Era vocabulary, campaign purpose, the dependency order, the exit gate, the research boundary and the
non-authorization are the parts of this document a later era must respect. Everything else — slice
numbering, cadence, representation and API — is provisional, and provisional things are corrected by
evidence, never by preference.*
