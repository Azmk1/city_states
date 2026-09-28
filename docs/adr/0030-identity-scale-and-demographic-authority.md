# 0030 — Identity scale, and the demographic authority question

Status: proposed (research note; nothing here is implemented). Its central question was answered by
[ADR-0035](0035-demographic-authority.md), which adopted Direction A — the identities are the
population — and E4.3 completed it by retiring the legacy aggregate writer.

One prerequisite of the recommendation below now exists: [ADR-0034](0034-cohort-identity-creation.md)
adds the cohort identity-creation operation that condition 1 asks for. That is the mechanism, not the
policy — no demographic model, no growth pass and no reconciliation was decided by it, and the
recommendation and open questions here are unchanged.

## Why this exists

The model carried two statements about who is present. `Settlement.population` was an aggregate count
that `PopulationSubsystem` moved; `Person` records are the identities households, occupations, food
demand, kinship and routines actually use. *(The subsystem is retired; the aggregate is now a
projection of the identities — see [ADR-0035](0035-demographic-authority.md).)* [ADR-0029](0029-demographic-coverage.md) made the
difference between them visible and deliberately did not reconcile it. Before deciding what to do
about it, there is a question that should be answered with numbers rather than intuition:

> Can the persistent-person representation plausibly carry one identity per human at the scale City
> States wants?

Two directions are on the table, and the answer decides which is even a candidate:

- **Direction A — universal persistent identities.** Every living human has a stable `PersonId` and a
  `Person` record, and `Settlement.population` eventually becomes derived from, or reconciled with,
  them. Expensive behaviour stays aggregate and multi-rate.
- **Direction B — aggregate population plus represented identities.** Only some humans have records.
  The rest are an explicit low-resolution population, and the model needs semantics for what an
  unrepresented human is, how one becomes represented, and what conservation law holds between the
  two.

This note measures the current representation, and recommends. It implements neither.

## What was measured

Full tables, methodology and limitations are in [PERFORMANCE.md](../PERFORMANCE.md#identity-scale-what-one-identity-costs).
Everything below is measured on this project's own fixtures unless marked **derived** or
**extrapolated**. The fixture is a realistic mixture — one in five dead, three quarters of the living
householded four to a household, two thirds with a known birth and a birth fact for the living among
them, a third with an occupation, a fifth of those at a workplace — built through the real restore
path, at 10,000, 100,000 and 1,000,000 identities.

| | 10,000 | 100,000 | 1,000,000 |
| --- | ---: | ---: | ---: |
| retained heap | 3.8–4.0 MiB | 40.4–41.3 MiB | **402.0–402.3 MiB** |
| bytes per identity | 401–417 B | 424–433 B | 421–422 B |
| of which indexes over the records | 21–22% | 24–25% | 24% |
| document build + validation | 1.8–1.9 ms | 36–42 ms | 431–505 ms |
| restore every collection | 2.1–2.9 ms | 32–39 ms | 457–568 ms |
| one in-game day | 8–11 ms | 86–139 ms | **1,450–1,613 ms** |
| one quiet tick | 0.09 µs | 0.09 µs | **0.09 µs** |
| save + restore, core side | 3.6–7.7 ms | 62–105 ms | 1,005–1,034 ms |
| raw NBT per identity (codec) | — | — | 202 B |
| compressed bytes per identity (codec) | — | — | 8.5–11 B |

Two of those rows are the whole argument.

**`0.09 µs` at every scale.** A tick on which no subsystem is due costs the same at a million
identities as at ten thousand. Nothing in the model advances a person because they exist; the daily
work is charged to households, settlements and members, not to identities. The architectural
principle the fork depends on — *identity must not imply per-person work every tick* — holds today,
by measurement, and it is the reason Direction A is not automatically out of reach.

**About `420 B` per identity, of which `~196 B` is content.** The same identity count with nothing in
the records but an id and a name costs 211 B each; the realistic mixture costs 398–433 B. So an
identity is roughly half skeleton and half the state hanging off it. The census says where the objects are: at
100,000 identities, `Persons` holds 675,015 objects — one `Person` and one `String` each, 1.45
`PersonId`s each (records do not share by value, so parents and spouses create more), an `Optional`
for 93% of them, a `SimulationTime` for two thirds, an `Occupation` for a quarter. The record itself
is the smallest part of what an identity costs; the wrappers, the references and the index nodes are
the rest.

## The four things the numbers actually say

**1. Identity is cheap to hold and cheap to ignore, and expensive to create one at a time.** At 1,000
identities a single `create` costs 27 µs and at 8,000 it costs 240 µs, growing by 1.7×–2.4× per
doubling: the collection is copy-on-write, so every single-record commit rebuilds the lookup map and
the creation-ordered list. Creating a million identities that way is **extrapolated** at hours, not
seconds. This is not a new finding — it is why `createBorn`, `relocateForRoutine` and
`recordDailyFoodResults` became batched cohort commits
([ADR-0017](0017-birth-transaction.md), [ADR-0021](0021-work-routine.md), [ADR-0026](0026-household-food-security.md)) —
but it now has a size attached: restore of a million identities is 0.5 seconds, and the same work done
one call at a time is three orders of magnitude slower. **Any future demographic model must create
identities in cohorts, never one at a time.**

**2. Persistence, not memory, is the first thing that breaks.** 402 MiB of heap for a million
identities is comfortable: the fixture fits 4,000,000 identities in a 2 GiB heap and fails at
5,000,000, linearly, at ~415 B each. But the save path writes the whole world into one document every
1,200 ticks — once a minute — and the codec costs about 5.5 µs to encode and 11.4 µs to decode an
identity. **Extrapolated**, a million identities is a save of several seconds and a load of a few
more. A several-second stall on a one-minute timer is the kind of thing
[AGENTS.md](../../AGENTS.md) rules out for physical work and should rule out here too. Direction A at
scale needs incremental or dirty-region persistence, and that is a bigger piece of work than any of
the record representation.

**3. The daily cost is charged to settlement structure, not to identity count.** At a fixed 100,000
identities, removing households halves the day boundary (65.8–93.7 → 43.0–64.1 ms) and cuts the
work-routine pass by a factor of eight (13.4–17.1 → 1.7–2.8 ms), and removing occupations as well
takes a whole in-game day from 86–139 ms to 20–31 ms. Households, settlement structure and living
members are what a day scales with. A demographic model that adds identities but no households adds
no daily cost at all.

**4. The cost is representation, not ontology.** A `Person` is 1 of ~6.75 objects an identity holds;
the rest are value wrappers, boxed references, strings and index nodes. Ids are records over a
primitive `long`, so a parent list, a spouse link, a birth time and a workplace each allocate their
own small object for a number. None of that is a fact about humans; it is a fact about how this
codebase is currently written. **A storage-layout problem is not automatically an ontology problem**,
and this one is measurably mostly storage layout.

## Direction A versus Direction B

### Direction A — universal persistent identities

Every human has a stable `PersonId`; every record is retained, living or dead; expensive behaviour
stays aggregate and multi-rate.

- **For.** Historical fidelity, genealogy, kinship and family continuity are all direct readings of
  the records; a death in war, a migration and a birth are the same kinds of event the model already
  has, with no promotion rule to invent. Nothing needs a second ontology of "unrepresented people",
  no conservation law is needed between two representations, and the identity a person has never
  changes because the model learned more about them.
- **Against.** Memory and save size grow linearly with every human who ever existed, and the current
  record is not compact. The 422 B/identity is measured, not inherent: it is the same record shape
  with boxed-free ids, fewer wrapper objects and denser indexes would be materially smaller — but
  that work has not been done and its size is not measured here.
- **Indexing.** Already today, per-settlement and per-household queries are world-wide scans
  ([ADR-0029](0029-demographic-coverage.md), and the food-stress view before it). A million identities
  makes several of those scans tens of milliseconds each. A whole-world demographic pass would earn a
  settlement-to-person index; nothing has earned one yet, and a benchmark is not a caller.

### Direction B — aggregate population plus represented identities

Only some humans have records; the rest are a low-resolution population. That is a coherent design,
but it is not free semantically, and the model would have to answer all of the following:

- **What is an unrepresented human?** Not a missing record — a complete entity with a legal
  definition: an id? a settlement? age or sex? food demand? If it can be born, does it have parents?
  If it can die, does the aggregate record the death, or the history?
- **How do births and deaths move between the two representations?** Today `Person` creation is the
  only birth, and it records a fact. With two populations, every birth and death needs a rule for
  which side it lands on and what is recorded — and a conservation law that a future reader can check.
- **How does a cohort member become a Person?** Promotion must not invent history. A promoted person
  has to arrive with a birth time, a settlement and a kinship answer that are consistent with what
  the aggregate already claimed — or the model has to admit the aggregate never claimed anything.
- **Does promotion invent history?** It does if it fabricates a birth tick, a parent or a
  household. It does not if promotion is only a rendering decision — but then the two representations
  are one model with two views, which is Direction A with a sparse detail tier.
- **War casualties.** An aggregate population makes "the settlement lost 300 people" expressible and
  "which 300" unanswerable. Because history in this model keeps a person snapshot per fact
  ([ADR-0006](0006-world-history.md)), unrepresented deaths would be the first facts in the file that
  the file cannot attribute — a real loss of fidelity in exactly the place the project has spent the
  most effort.
- **Demotion, and the conservation law.** Either representation may be authoritative for a given
  human, and two authorisations for one quantity is the pattern this codebase avoids everywhere else.

None of those are impossible. All of them are new rules the model does not have, and they are the cost
side of B that a memory figure never appears on.

### Direction A does not require universal high detail

The most promising shape the evidence supports is a split that is already partly present in the
record:

```
PersonId + the few facts that make an identity an identity
        (name, settlement, life state, kinship, known birth)
    + detail that is sparse or absent where it means nothing
        (projection epoch and flag, semantic location, occupation)
```

Measured, the first tier is 211 B per identity and the second adds 196 B for the share of identities
that have it. `UNASSIGNED`, `Optional.empty()` and the shared location values are already the
"nothing here yet" encodings, and the daily cost is already charged to households rather than to
detail per person. So a world can hold one identity per human while most of them carry almost nothing
— which is Direction A's fidelity with something like Direction B's economy, and without B's
promotion semantics, because a sparse record is still a record.

Do not implement this split yet. The evidence says it is worth designing; it does not say the current
record shape is the shape that split should have.

## Recommendation

**Direction A — universal persistent identity — is the right long-term authority model, and the
measurements say it is affordable, on three conditions that are not optional.**

1. **Create identities in cohorts.** The single-record commit is quadratic by construction; restore is
   three orders of magnitude faster at a million identities. Any demographic growth pass must build
   its identities as a batch, which is the pattern the model already reached for three times.
2. **Treat detail as sparse, not universal.** An identity should carry identity; location, occupation
   and projection state should be absent rather than default-filled wherever they mean nothing, and
   the "one identity per human" decision must not be read as "one fully detailed record per human".
3. **Make persistence incremental before the identity count reaches the millions.** The whole-world
   save every minute is the first thing that breaks, and it breaks before memory does.

**Direction B is not recommended**, and specifically not because the current Java objects are bulky.
The measurements put the bulk in representation — value wrappers, per-number objects, index nodes —
which compaction can address, and they show the daily cost already scales with settlement structure
rather than with identities. Choosing B would trade a storage problem for an ontology: two
representations of who is present, a promotion rule that must not invent history, unattributable
history facts, and a conservation law to keep. That is a much more expensive thing to get right than
a denser record, and it is exactly the kind of generalised machinery
[AGENTS.md](../../AGENTS.md) asks to be earned by a concrete need rather than assumed.

**What is explicitly not decided here:** whether `Settlement.population` becomes derived, what the
compacted representation looks like, how incremental persistence works, and when any of it is worth
building. This note is evidence, and the decision it supports is still open.

## What would falsify or update this

- A **compaction prototype** measured against the same fixture — if a person-plus-identity tier can be
  brought near 64 B, the memory argument stops being interesting at all.
- A **whole-world demographic pass** with a real caller, which is what would earn a
  settlement-to-person index and give the scan costs a reason to exist.
- An **incremental save** measured at a million identities, which is the number that decides when
  Direction A stops being affordable in practice.
- Any **real world** whose identity count approaches the median ceiling of the heap it runs on — the
  figures here are one machine, one JVM and one fixture, and each of them bounds the conclusion.
