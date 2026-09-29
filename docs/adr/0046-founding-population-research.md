# ADR-0046: A founder is an identity that predates the record, and the clock cannot yet say so

Status: accepted (research by A6.1 — the founding model is decided and frozen, and **no founding
population is created by any code**). **It also names three prerequisites, none of which existed**, so
A6 was decomposed into four slices rather than one — see [§8](#8-the-decomposition-a6-earned). All
three now exist: the mechanism is [ADR-0047](0047-batched-founding-commit.md), and the epoch, the
settlement host and the create/load discriminator are [ADR-0048](0048-fresh-world-bootstrap.md).
**One narrow decision here was falsified and is superseded:** [§3](#3-one-time-activation-and-the-guard-that-is-not-a-content-test)'s
proposal that a **stamp-only schema bump** is a sufficient one-time-activation discriminator — a
migrated empty world carries the current version exactly as a bootstrapped one does. Its conclusion,
**no new persisted field**, survived and is what ADR-0048 implements, with the world's own simulation
document as the durable record. The reasoning below is left as it was written; the replacement is
[ADR-0048 §2–3](0048-fresh-world-bootstrap.md#2-a61s-stamp-only-discriminator-is-falsified-and-superseded).

## Context

Campaign A is the demographic turn, and it is nearly closed. Fertility V1 can add a person,
[ADR-0043](0043-fertility-v1-policy.md). Mortality V1 can end one, [ADR-0044](0044-mortality-v1-research.md).
Between them a population grows, ages and dies on its own. What neither can do is *begin*: a world
starts with no people at all, and the only way to put a person in one is an operator command, which
creates a person the model cannot date.

That last clause is the whole of A6's difficulty, and it is easy to miss because it is a single
`Optional.empty()`. `PersonDraft` carries a name, a settlement and a biological classification, and
`Persons.createCohort` hard-codes an unknown birth time — deliberately, and for a good reason recorded
in [ADR-0043](0043-fertility-v1-policy.md) and the draft's own javadoc: a bulk insert that invented
a plausible birth time would be fabricating history under the cover of a convenience. The consequence
was accepted at the time as "how a world begins being a separate slice's subject", and that slice is
this one.

So a world cannot currently hold a person that either autonomous rule can do anything with.
Fertility V1 refuses an unknown age as `AGE_UNKNOWN`. Mortality V1 gives such a person the fallback
hazard of [ADR-0044 §11](0044-mortality-v1-research.md#11-amendment-the-unknown-age-constant), which
is a compromise for legacy identities, not a life. **A world of operator-created people is a world
where the demographic loop does not run.**

## What this record decides, and what it does not

It decides what a founder *is*, and it measures what one costs. It creates no founder, registers no
subsystem, and changes no production code. Three things it found are **absent from the repository**
and are named as prerequisites rather than worked around, because working around any of them would
have meant shipping something false.

## 1. What a founder is

**A founder is an identity that existed before the world's recorded history began.** It is created as
a person with a known `birthAt`, and it is given **no `PersonBorn` fact**.

This is Option A of the three the brief offers, and the reason is not preference. A `PersonBorn` fact
carries a newborn the model observed being born ([ADR-0017](0017-birth-transaction.md)); its
constructor refuses a dead newborn and cross-checks the fact's time against the person's own birth
time. A forty-year-old arriving at world-start is not a birth the simulation witnessed, and writing
one would make the history file claim that the world began with forty simultaneous births at its
first tick. That is not a neutral simplification; it is a false statement about the past, and
[ADR-0006](0006-world-history.md)'s law is that history records what was recorded.

The consequence is worth stating because it is the part that will be misread later: **founders begin
with no history at all**, and that is not a gap. A founding population is initial state, and a fact
about it would be a fact the model does not have. The Watcher, when it exists, can say "these are the
earliest people this world represents" without claiming to have seen them arrive.

## 2. The clock cannot represent a founder, and this is a prerequisite

**This is the finding that stopped the slice, and it is not a design preference.**

`SimulationTime` refuses a negative tick in its compact constructor. A fresh world begins at
`SimulationTime.ZERO` — `ServerSimulation.onServerStarting` builds its context at `SimulationTime.ZERO`
and `SimulationData.fresh()` carries tick 0. A founder of forty therefore needs a birth time of
`0 - 40 × 8,760,000 = -350,400,000`, and the model refuses the record rather than clamping it.

So **every age in the founding table is currently unrepresentable**, and the honest options are:

| | |
| --- | --- |
| **A — start the clock at a positive epoch** | **chosen.** The world's tick origin is placed far enough back that a founder's whole life fits below it. Nothing else changes: `day()` and `ticksIntoDay()` still work, and ages are still derived from `birthAt` exactly as [ADR-0036](0036-human-time.md) requires |
| B — permit negative ticks | rejected. `SimulationTime`'s non-negativity is a load-bearing invariant of the persistence format, the codec and every cadence modulus, and relaxing it to serve one slice would reopen frozen surfaces for no gain |
| C — encode age by another provenance field | rejected. It duplicates age instead of deriving it, and [ADR-0016](0016-temporal-identity.md) makes `birthAt` the whole of it. `ageAtFounding` is exactly the field A1 exists not to have |
| D — a separate representation | nothing in the repository suggests one, and a second age representation is the duplication C is |

**The epoch must be a whole number of 30-day windows.** Both demographic rules fire on
`currentTick % interval == 0`, so an epoch that is not a multiple of 720,000 would leave the world's
first mortality window part-way through a month, permanently and invisibly. With a maximum founding age
of eighty years, the smallest such epoch is **974 windows = 701,280,000 ticks = 80.1 logical years**,
derived in the harness rather than chosen.

The cost of this decision is prose, not correctness: "a fresh world begins at tick 0" becomes false in
several documents, and `SimulationData.fresh()` begins returning a non-zero tick. That is a real
reopening of a frozen statement and it is why the epoch is a slice of its own rather than a detail.

## 3. One-time activation, and the guard that is *not* a content test

The law is that **extinction must never trigger a second Genesis**, and the obvious guard is
`if (persons().size() == 0) then found`. It was falsified.

The guard is sound for the thing it is usually worried about. Nothing in this repository deletes a
person: there is no command, no collection method and no migration that removes one, so a person who
has existed is a permanent identity whether living or dead, and an empty `Persons` really does mean no
human has ever existed. That much survives.

It fails on **legacy worlds**, which is the case the brief singles out. A schema-22 world that contains
a settlement and no people — because an operator founded a settlement by command and added nobody —
is *by content* indistinguishable from a brand-new empty world. Both would be seeded. The brief says
explicitly that A6 must not retroactively seed every existing world, and a content test cannot honour
that, because the content is the same.

It also fails on the other side of the same coin. `SavedSimulationState` has no `isNew` flag, and
`onServerStarting` handles creation and loading through **one** path: a missing file yields
`SimulationData.fresh()` and succeeds, exactly as a real file does. There is no create/load branch in
the code to hang founding on.

**So the discriminator has to be introduced, and A6.3 owns it.** The cheapest sound option is a
**stamp-only schema bump**: a file written at the current version was written by code that knows about
founding, and a file from an earlier version was not. That needs no new persisted field, and the
repository already has the mechanism. The alternatives — an explicit `isNew` on the saved state, or a
persisted `founded` flag — are both more state for the same discrimination, and a flag is the shape
that goes stale. A third option, founding on the create path and never on the load path, is the same
decision expressed in control flow and is what the version stamp buys.

Whatever is chosen, two properties are required and are not negotiable: founding commits **before the
first snapshot is written**, so there is no window in which a saved world exists without its founders;
and a failed founding publishes nothing, so the create path is free to retry.

## 4. Settlement is a prerequisite, and it is stated rather than assumed

A fresh world has **no settlement at all**: `SimulationData.fresh()` carries empty lists, and
`WorldSimulation.createPerson` refuses a person whose settlement does not exist. Settlement creation is
operator-driven today, through a command.

So "a fresh world with humans and no operator" is currently impossible, and A6 must not paper over it
by hardcoding settlement id 1. A6.3 therefore either founds a settlement as part of bootstrap, or
requires one to exist and states that dependency. The record does not pretend to have chosen: the
settlement's own founding rules are [ADR-0004](0004-settlements.md)'s and [ADR-0007](0007-population.md)'s,
not Campaign A's, and A6's only claim on the question is that it needs a host.

## 5. The founding population, measured rather than picked

Three age shapes were built and compared, at 100 founders each. **The comparison is on modelling
properties, not on realism** — this record has no standing to say what human populations look like,
and does not.

| shape | parameters | distinct ages | reproductive (16..44) | fertile pairs | synchrony |
| --- | ---: | ---: | ---: | ---: | --- |
| A uniform 0..80 | 2 | 81 | 32 | 12 | low |
| B weighted, by formula | 3 | 80 | 37 | 14 | low |
| **D stratified bands** | 7 | 69 | **44** | **17** | **none** |

**D is chosen, for two properties and not for its shape.** First, the proportions are *exact at every
size*: twenty founders contain the same distribution as two hundred, so the size study below compares
models rather than sampling. Second, the within-band spread gives no two founders the same age, so
nothing in the population ages, reproduces or dies in lockstep. A and B both have a *shape* and
neither has a guarantee, and at twenty founders a weight is a rounding.

A fourth shape — household-template ages — was considered and **not measured**, because a template is a
family structure, and family structure is Campaign B's subject. Building one here would be the
smuggling this campaign refuses.

The band weights (8% aged 0, 22% at 1–14, 46% at 15–44, 12% at 45–59, 8% at 60–74, 4% at 75+) are
**City States baseline model parameters and nothing else.** They are not a historical age
distribution and may not be reported as one. They are chosen to be *structural*: children so the
population is recognisably human rather than a cohort of adults, a large reproductive majority
because Fertility V1 needs candidates at the first window, and a quarter of the population old enough
that mortality has something to act on.

**The remaining three decisions are each the smallest one that satisfies a hard constraint:**

- **Biological sex.** Every constructed pair is one `MALE` and one `FEMALE`, which makes it fertile by
  construction rather than by luck, and makes a sex ratio a *consequence* of the pairing structure
  rather than a free parameter. Unpaired adults are split by ordinal. **`INTERSEX` founding frequency
  is deferred, not invented** — [ADR-0040](0040-reproductive-identity.md) deliberately refused to
  generate one, and A6.1 is not the slice that earns that parameter. The limitation is stated: a founded
  world contains no `INTERSEX` person, which is a property of this slice and not a claim that such a
  person cannot exist.
- **Spouse pairs.** Eighty per cent of reproductive-age adults begin paired, and a partner is forced
  into the lower ordinal's household because Fertility V1 refuses a pair that does not share one — a
  pair split across two households would be inert and the study would report fertile pairs no window
  could use. This is **initial state, not a pairing rule**: it runs once over a population that did
  not exist a moment earlier, forms no new pair, dissolves none, and has no opinion about courtship,
  age gaps, kinship or remarriage. A pair that dies is not replaced.
- **Households.** Four people each, a co-residence claim. `Household.members` is a historical
  affiliation and a dead person keeps their place, so membership is deliberately **not** read as
  kinship.

**Parent links: none.** Every founder begins parentless, and this is the truthful minimum rather than a
shortcut. A parent link is a historical biological claim; a founding population that asserted one would
be claiming pre-simulation ancestry the model never witnessed, and constructing full founding families
would additionally require the pairing and kinship rules that are Campaign B's. The distinction is worth
stating because it is the one that will be misread: **"parent unknown" is not "this person literally
had no parents"**, and every parent link in a founded world is one the simulation witnessed being made.

**Names: none.** Founders have `Optional.empty()` names. [ADR-0041](0041-name-and-identity-label-semantics.md)
settled that an unnamed person is a person the world has no name for, and A6 invents no naming system:
no `Founder-1`, no generated fantasy names. The display fallback stays derived from `PersonId` at
render time.

**History: none.** See §1.

## 6. Determinism, and the answer is no randomness at all

Every field of a founder is determined by the founder's **ordinal**: band membership, age within band,
classification, household, partner. Two fresh worlds of the same size therefore have the same
demographic structure, and the size study is a comparison of models rather than of seeds.

This is a **strictly stronger** property than seeding, and it costs no stream, no cursor and no
address. An addressed draw at `(world seed, stream, ordinal)` would be needed only if worlds were to
vary in demographic structure, which nothing requires today; adding such a stream now would be
infrastructure for a requirement that does not exist.

Identifiers are allocated afterwards, in ordinal order, by the same `max(existing) + 1` rule as every
other identity ([ADR-0004](0004-settlements.md)), and **no id is reserved to seed anything**. The
canonical order is band-major and then index-within-band, which is why the household rule above
depends on ordinals rather than on a map: nothing here reads a `HashMap`'s iteration order.

## 7. What the loop then does, and the characterization that matters

Thirty-two deterministic seeds, the **production** `FertilitySubsystem` and `MortalitySubsystem`
through the real seam and the real commits, no Campaign B. Mean values.

| size | year | living | children | fertile pairs | founder pairs alive | extinct runs |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 0 | 100.0 | 32.0 | 17.0 | 17.0 | 0/32 |
| 100 | 10 | 129.9 | 63.4 | 13.8 | 15.6 | 0/32 |
| 100 | 25 | 140.0 | 37.6 | 3.4 | 11.0 | 0/32 |
| 100 | 45 | 107.5 | 0.1 | **0.0** | 1.8 | 0/32 |
| 100 | 50 | 97.5 | 0.0 | 0.0 | 0.6 | 0/32 |
| 100 | 75 | 37.0 | 0.0 | 0.0 | 0.0 | 0/32 |
| 100 | 100 | 1.5 | 0.0 | 0.0 | 0.0 | **7/32** |

The same shape at every size, with one number changing:

| size | extinct at year 100 |
| ---: | --- |
| 20 | 27/32 (84%) |
| 50 | 17/32 (53%) |
| 100 | 7/32 (22%) |
| 200 | 1/32 (3%) |

**Two findings, and they are not the same failure.**

*Fertile pairs reach zero at about year forty-five at every size.* This is a hard bound, not an
empirical observation: Fertility V1 accepts ages 16..44, the youngest founder in the reproductive band
is fifteen, and so the last founding pair ages out thirty years later **whatever the population is**.
A larger founding population buys more pairs, not more time. A6 cannot move this number, and any slice
that tried would be adding a pairing rule — which is Campaign B's, and which this record explicitly
refuses to smuggle in.

*Extinction is real, and it is size-dependent.* It does not arrive until roughly year seventy-five, and
then it arrives at 84%, 53%, 22% and 3% for the four sizes. So the honest description of a founded
world is neither "it dies out" nor "it sustains itself": it **grows for about twenty-five years, becomes
demographically inert at about forty-five, and may or may not empty out by a century.** A world full of
living, fertile-aged people who cannot reproduce is a different condition from an empty one, and it is
the condition that actually occurs. That is the strongest argument in this record for why Campaign B
is not optional rather than merely next.

**This is a characterization, not a defect, and nothing was tuned to hide it.** A6's job is a coherent
starting state, and the question the study answers is "does Campaign B inherit a coherent world" — it
does, for roughly forty-five years, with a live population and a documented inertness after that.
`Settlement.MAX_CAPACITY` is 500, so all four sizes fit one settlement; 1,000 founders do not and are
measured only as the cost of the mechanism.

## 8. The decomposition A6 earned

The brief offers five outcomes. **This is Direction 5: more than one prerequisite is exposed**, so A6
is not one slice.

| slice | what it is | why it is separate |
| --- | --- | --- |
| **A6.2 — Batched founding commit** | one `Persons` primitive that creates a population with a **per-person** known `birthAt` and no parents, in one commit | `createCohort` cannot carry a birth time and `createBornBatch` carries **one shared** time for the whole list and requires parents. A population with per-person ages and no parents is a shape neither expresses. It is a mechanism slice and the policy does not exist until it does |
| **A6.3 — Fresh world bootstrap** | the epoch, a settlement to host the founders, and the create/load discriminator of §3 | it reopens a frozen statement ("a fresh world begins at tick 0"), it touches persistence, and it is the only slice that can get the activation guard wrong in a way that re-founders a world |
| **A6.4 — Founding population policy** | the stratified generator of §5, committed on the create path | it is policy over a mechanism, and it is the smallest thing that can be deleted without breaking the world |

Household and spouse-link batching were measured and **not** authorised: at 200 founders, creating 50
households costs 0.11 ms, adding 200 members 3.21 ms, and wiring 35 pairs 0.50 ms. Only the identity
commit is worth batching, and only because a loop of single creations is 3.2× its cost at 20 founders
and 13.1× at 1,000.

## What this record does not do

No founding population is created by any code. No world generation behaviour changes. No campaign B
rule is introduced. No fertility or mortality constant is touched. No naming, cultural or pairing
system is built. The 957 ms demographic boundary that A5.3 measured is **not** addressed here and is
still owned by the snapshot-debt trigger.

## See also

- [ADR-0016](0016-temporal-identity.md) — `birthAt` is the whole of an age; the reason there is no
  `ageAtFounding`.
- [ADR-0017](0017-birth-transaction.md) — what a `PersonBorn` fact asserts, and why a founder may not
  carry one.
- [ADR-0006](0006-world-history.md) — history records what was recorded, which is why founding writes
  none.
- [ADR-0036](0036-human-time.md) — a year, an age, and the arithmetic the epoch has to fit.
- [ADR-0034](0034-cohort-identity-creation.md) — the cohort primitive founding must extend.
- [ADR-0040](0040-reproductive-identity.md) — stored biology whose absence is unknown, and why
  `INTERSEX` generation was refused.
- [ADR-0041](0041-name-and-identity-label-semantics.md) — an unknown name is a real state, and no
  placeholder is ever stored.
- [ADR-0043](0043-fertility-v1-policy.md) — the rule a founded population must give candidates to, and
  why `AGE_UNKNOWN` refuses an undated person.
- [ADR-0044](0044-mortality-v1-research.md) — the unknown-age fallback a founded population must *not*
  depend on.
