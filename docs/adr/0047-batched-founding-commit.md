# ADR-0047: A founding population is one transaction, and its references are local to the plan

Status: accepted (A6.2 — the mechanism is built, measured and tested). It creates no world, decides
no population, and is called by nothing. The two slices that will call it are named in
[§11](#11-what-this-is-not-two-deferred-dependencies).

**Overtaken in one respect by [ADR-0049](0049-founding-population-policy.md), and in no other.** Both
slices did call it: A6.3 built the epoch and the settlement, A6.4 built the population policy, and the
mechanism now has exactly one automatic caller — a genuinely new world's beginning — so "called by
nothing" describes the state this record was accepted in rather than the code today. Nothing else here
moved: the creation shape, the plan-local references, the id order, the no-fertility-check asymmetry,
the spouse-link orientation and the all-or-nothing publication are untouched.

## Context

[ADR-0046](0046-founding-population-research.md) decided what a founder is and measured what one
costs, and found that the mechanism to create one did not exist. Two creation shapes were available
and neither expresses a founding population:

| shape | birth time | parents | what it is for |
| --- | --- | --- | --- |
| `Persons.createCohort` | none at all — hard-coded `Optional.empty()` | none | engine fixtures and bulk insertion |
| `Persons.createBornBatch` | **one shared** time for the whole list | **required** | a fertility window's children |

A founding population needs **per-person** birth times so its members have different ages, and
**no** parents, because a founder's genealogy is unknown. That is a third shape, and A6.1 measured
that building it was worth the duplication: a loop of single creations costs 4.5× a batch at two
hundred founders and 27× at a thousand, because `Persons` is copy-on-write and every commit rebuilds
the lookup map and the creation-ordered list.

The second thing A6.1 found is that a founding population is not expressible as three unrelated
calls, because its parts validate **each other**: a household names founders who do not exist yet, a
spouse pair names two of them, and a founder's settlement has to agree with the household holding
them. All of that must be known before anything is written, or a plan can half-apply.

## 1. Founders are initial state, and history records what was recorded

A founding commit creates canonical people and writes **no history at all**. Not a `PersonBorn`,
because no birth was witnessed — and not a substitute under a different name, because
`FounderCreated`, `PersonIntroduced` or `GenesisPerson` would each be a claim about the past that
this model cannot make. A forty-year-old present at a world's first tick is not a birth that
happened there; writing one would make the save file claim the world began with forty simultaneous
births ([ADR-0006](0006-world-history.md)).

The consequence that will be misread later: **a founder's biography before the world's first tick is
empty, and that is a true statement, not a gap.** A founder has no `PersonBorn`, no parents, no
name unless the plan supplied one, and no fact of any kind. History before a founding commit and
history after it are equal, and a test asserts it.

## 2. Parentless means *unknown*, not *none*

Every founder begins with `parents = List.of()`, and the narrower contract is deliberate. A parent
link in this model is a witnessed biological claim: it is written by the birth transaction, which
saw the child arrive. Asserting one for a prehistory person would claim ancestry the simulation
never observed, and constructing founding families would additionally require the pairing and
kinship rules that are [Roadmap II / Campaign B](../ROADMAP-II.md)'s subject and not this one's.

**"No parent links" means the model does not know who their parents were.** It does not mean they
had none. Every parent link in a founded world is one the simulation watched being made.

## 3. Per-founder `birthAt`, and the one validation that belongs to it

`Persons.Founder` carries a known `birthAt` per person, where a `PersonDraft` carries none. Age is
then derived exactly as everywhere else — `currentTick - birthAt`, never stored
([ADR-0016](0016-temporal-identity.md)) — so a founder is age-dependent, fertile or mortal on the
same terms as anybody, with no field of its own.

Two bounds, and only two:

- `SimulationTime` already refuses a negative tick, so a birth time before a world's origin is
  **structurally impossible** rather than merely rejected. There is no epoch constant in this slice
  and no test needs one to be *validated*; a test needs one only to have a representable time to
  pass in, which is [§11](#11-what-this-is-not-two-deferred-dependencies)'s subject.
- A `birthAt` **later than the current clock** is refused outright. Not clamped forward, not
  rounded, and — the important one — not converted into an unknown age, which would turn a caller's
  bug into a person no demographic rule can reason about.

## 4. Founder references are plan-local, and the smallest possible thing

A plan must be able to say "these two are married" and "these four share a household" before anyone
has a `PersonId`. Three representations were available:

| | |
| --- | --- |
| reserve ids to seed the plan | rejected — a refused founding would burn identity and leave a gap a later batch reuses |
| a general temporary-entity reference framework | rejected — infrastructure for one caller, and the most-expensive kind to reverse |
| **an ordinal into the plan's own founder list** | **chosen** |

`Persons.FounderRef` is a `record FounderRef(int ordinal)` and nothing more. It is never persisted,
never appears on a `Person`, and is gone the moment the commit returns; the only reference to a
founder afterwards is their `PersonId`. A test builds the two expected `Person` records field by
field and asserts equality, so any extra component — a founder flag, a stored ordinal, a stored age
— would fail it.

An ordinal suffices because ids are allocated in founder order, so ordinal *n* **is** the *n*-th id
and resolution is an array lookup rather than a search.

## 5. Identity is allocated in founder order, and a refusal allocates none

Ids are contiguous from the previous next id in the order the founders were written, by the same
`max(existing) + 1` law as every other identity ([ADR-0004](0004-settlements.md)). **Nothing about a
household or a pair may influence that order**: the household loop runs after the identity staging
and only reads the ids it was given. A plan with the same founders and different groupings produces
the same ids.

`Persons.createFounders` computes the prospective ids into a local array, builds every final record,
and only then calls `commitNew` — the same commit every other creation path uses, so there is still
exactly one commit shape in the class. **A refusal consumes no identity**, which is the part that
makes a retry safe: a corrected plan allocates the ids the failed one would have.

## 6. The spouse link is stated, stored where it always is, and knows nothing about fertility

A pair is a relationship the plan states. It is not pair formation: nothing here seeks a partner,
considers kinship or co-residence, forms anything between people who already exist, or dissolves
anything.

**No fertility check.** Two people are recorded as married whether or not fertility would ever
consider them, because a canonical spouse relationship and a capacity to conceive are different
claims with different owners ([ADR-0043](0043-fertility-v1-policy.md)). A plan that wants fertile
pairs chooses them; the mechanism has no constants with which to want anything.

The link is stored **once, on the lower-id endpoint**, exactly as `establishSpouse` stores it, with
the higher endpoint answered from the derived index. Because ids are allocated in founder order, the
lower ordinal *is* the lower id, so the link is staged on the lower endpoint whichever way the pair
was written: `pair(2, 5)` and `pair(5, 2)` produce byte-identical people. The `Person` record's own
`canonicalSpouse > id` rule then confirms the placement rather than being worked around.

## 7. Households state co-residence, and only co-residence

A founding household is a claim that these people live at one address. It is not parentage, not
siblinghood, not partnership, not dependency — and not even a fertility claim, since
`FertilityV1Policy` refuses a pair that does not share a household and founding deliberately does not
make one imply the other. `Household.members` is a historical affiliation, which is why a person
who later dies keeps their place in it.

Two rules are enforced because the collection's own invariants need them and a founding plan could
otherwise violate them silently: **a founder may appear in at most one household** (a person is in
at most one household, and two claims would leave two records disagreeing), and **every member of a
household must belong to that household's settlement** (a household is a fact about one settlement's
people, and a member living elsewhere would be a settlement boundary nothing enforces).

A household that names no members is **refused**. It is a plan defect rather than an initial state:
an empty founding household is a record that says nothing and can never be filled by this plan.

## 8. The population projection is the ordinary one

Every founder is a living person, so each affected settlement's count moves by exactly the number
committed into it, grouped and applied in one `applyLivingPopulationChanges` — the same batch-shaped
projection every other demographic commit uses ([ADR-0035](0035-demographic-authority.md)). There is
no anonymous population, no founding-specific count, and nothing to reconcile afterwards: the stored
count and the authoritative living identities are equal by construction, and a save/restart produces
**zero population corrections**.

## 9. All-or-nothing, and the proof that publication cannot fail

Founding is not a recurring demographic window. It does not report per-founder outcomes, and it does
not commit the valid part of a malformed plan: *thirty-seven founders committed, founder thirty-eight
refused, thirty-nine to fifty skipped* is not a refusal, it is an accidental society built out of
bad initialization data, and a worse outcome than founding nothing.

**Phase 1 — validate, mutating nothing.** Every founder's name (through `Person`'s own
`validateProposedName`, so there is one set of name rules), birth time and settlement; every
household's settlement, non-emptiness and members; that no founder is claimed twice or by the wrong
settlement's household. No id is allocated and no snapshot is replaced.

**Phase 2 — allocate and stage.** `Persons.createFounders` computes prospective ids, validates the
pairs (a reference naming nobody, a self-pair, a founder already paired) and builds every final
record *and* the derived spouse index before replacing a snapshot. Its own refusals are therefore
still refusals, not partial commits.

**Phase 3 — publish**, in this order: the people, then the population counts, then the households,
then the membership. The demographic half goes first for the reason the single birth has always
given — a world that stopped between the two would hold a count claiming people who do not exist.

**Why nothing after phase 2 can decline**, which is the whole of the atomicity argument:

| step | the only ways it can refuse | why it cannot |
| --- | --- | --- |
| `applyLivingPopulationChanges` | a settlement that is not there; a count taken below zero | every named settlement was resolved in phase 1; the deltas are `+n` with `n ≥ 1` and counts are non-negative |
| `Households.createBatch` | a null settlement id | phase 1 already dereferenced each one |
| `Households.addMembers` | an unknown household; a member already in one | the households were just created; every founder is brand new and phase 1 forbids naming one twice |

So no rollback log, no compensating write, and **no transaction manager**. The batched birth commit
already needed exactly this argument ([ADR-0042](0042-batched-canonical-birth.md)), and building
general infrastructure for it a second time is the generalized machinery this model keeps refusing.

### The one new collection method, and why it is not an optimization

`Households.createBatch` exists because a loop of `Households.create` is only *individually* atomic:
a later failure would leave the households created before it already published, so a plan naming a
settlement that does not exist would leave a world containing part of its initial households. That
is a correctness requirement. It is **not** a performance change, and the measurements below say so
— the method costs 0.23 ms at a thousand founders and would be uncontroversial at any speed. "Batch
for speed" and "stage for all-or-nothing" are different questions that happen to share a method, and
only the second one is a reason this method exists.

## 10. Nothing is persisted about being a founder

**No `founder` flag. No founding ordinal. No plan. No initialization marker. No schema change.**
Once committed, a founder is an ordinary schema-22 `Person` in an ordinary `Household` in an ordinary
`Settlement`, and is indistinguishable from anybody else: the same ageing, fertility, mortality,
household, kinship and persistence contracts, and the same save and reload.

Being a founder is provenance of world initialization, not an intrinsic property of the person. A
persisted flag would be a second thing to keep true forever, and it would be wrong the moment a
later system grew real provenance. The discriminator that A6.1 identified — how a create path tells
itself from a load path — is not a founder property at all, and belongs to the bootstrap.

This is why the slice introduces **no schema bump**, and why the persistence test is an ordinary
round trip rather than a new migration.

## 11. What this is not: two deferred dependencies

Nothing in this record decides either of the following, and both are named so the next slice does
not mistake them for settled:

- **The world epoch.** A6.1 chose a positive starting epoch because `SimulationTime` refuses a
  negative tick, and A6.2 does not touch it. The mechanism's contract is only that its caller supply
  representable birth times relative to the current clock; the tests place a synthetic world far
  enough along to have any, using A6.1's measured number as a fixture. No production constant
  exists here.
- **The activation guard.** Whether and when a world is founded — the create/load discriminator, the
  settlement to host the founders, and the schema stamp that tells a new world from an old empty one
  — is [ADR-0046 §3](0046-founding-population-research.md#3-one-time-activation-and-the-guard-that-is-not-a-content-test)'s
  finding and belongs to the bootstrap slice. **This mechanism was called by nothing**, and no world
  generation path invoked it; *overtaken by [ADR-0049](0049-founding-population-policy.md)*, which built
  that policy and is this mechanism's one caller.

And the population itself — how many, how old, what biology, who paired with whom, how households
group — is **not decided here**. `Founding` holds no constants of that kind, so there is nothing in
it that can drift into policy by accident.

### The one safety invariant this slice does own

`commitFounding` **refuses a world that already has people.** Founding means initial population;
allowing it against a populated world would let a duplicated or malformed bootstrap inject strangers
into a living civilization, each carrying an asserted age the model never witnessed and a history
with a hole where an arrival should be.

This is deliberately *not* the activation rule. A6.3 still owns *whether* and *when* a world is
founded, and a world with a settlement and nobody in it is still not founded automatically. What this
invariant does is make the transaction itself unable to augment a civilization — so even a caller
that gets the discriminator wrong fails loudly instead of producing a second society inside the first.

## 12. What it costs

`MeasureFoundingCommitCostTest`, best of five, on the development machine. The loop is the shape this
mechanism replaces: one single-person commit per founder.

| founders | one commit | a loop | ratio | one commit allocates | a loop allocates |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 20 | 0.18 ms | 0.94 ms | 5.2× | 0.03 MiB | 0.1 MiB |
| 50 | 0.34 ms | 1.56 ms | 4.6× | 0.05 MiB | 0.2 MiB |
| 100 | 0.45 ms | 2.58 ms | 5.7× | 0.06 MiB | 0.8 MiB |
| 200 | 0.84 ms | 3.78 ms | 4.5× | 0.2 MiB | 2.7 MiB |
| 1 000 | 2.72 ms | 74.26 ms | 27.3× | 1.2 MiB | 62.4 MiB |

**At a thousand founders the loop allocates 53.9× what one commit does**, and that ratio is the
harness's assertion rather than a printed number: it is the robust form of "k founders rebuild the
people collection once, not k times", and it does not depend on the machine's clock. The small sizes
show the shape clearly too — one commit's allocation is dominated by the single map copy, so it grows
linearly where the loop's grows quadratically.

Each owning domain, on its own:

| founders | people | households | membership | spouse links | population |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 20 | 0.09 ms | 0.04 ms | 0.18 ms | 0.09 ms | 0.06 ms |
| 100 | 0.23 ms | 0.06 ms | 0.54 ms | 0.30 ms | 0.05 ms |
| 200 | 0.44 ms | 0.08 ms | 0.79 ms | 0.34 ms | 0.05 ms |
| 1 000 | 1.37 ms | 0.23 ms | 2.56 ms | 1.46 ms | 0.03 ms |

**Only the people were worth batching, and only people would have been quadratic.** A6.1's verdict
on households and spouse links — measured, cheap, not worth a new API for latency — stands unchanged.
The one method this slice added to `Households` is there for atomicity ([§9](#9-all-or-nothing-and-the-proof-that-publication-cannot-fail)),
and the table is the evidence that it was not smuggled in as an optimization.

A third figure is worth recording because it is the one a reader would otherwise assume was the
problem: **assembling the plan costs 0.66 ms at a thousand founders against 5.94 ms to commit it.**
A request is not free, and it is worth knowing that the request is the cheaper half.

Nothing here is a budget and nothing is tuned. Founding is a one-time event on a population that
`Settlement.MAX_CAPACITY` caps at 500, and these numbers are recorded to make the shape legible and
to keep the quadratic path from returning unnoticed.

## What this record does not do

It creates no world, no settlement and no clock. It registers no subsystem, no command and no
automatic caller. It changes no schema version and persists nothing about founding. It decides no
population, no age, no sex, no pairing and no household composition. It applies no fertility,
mortality or Campaign B rule. And it does not address the 957 ms demographic snapshot debt A5.3
measured, which is still owned by the snapshot-debt trigger.

## See also

- [ADR-0046](0046-founding-population-research.md) — what a founder is, the founding model this
  mechanism exists to serve, and the two prerequisites it did not solve.
- [ADR-0016](0016-temporal-identity.md) — `birthAt` is the whole of an age.
- [ADR-0017](0017-birth-transaction.md) — what a `PersonBorn` fact asserts, and why a founder cannot
  carry one.
- [ADR-0006](0006-world-history.md) — history records what was recorded, which is why founding
  writes none.
- [ADR-0041](0041-name-and-identity-label-semantics.md) — an unknown name is a real state, and no
  label is ever stored or derived from an id.
- [ADR-0040](0040-reproductive-identity.md) — stored biology whose absence is unknown, recorded
  exactly as supplied.
- [ADR-0042](0042-batched-canonical-birth.md) — the staged-publication shape this transaction reuses
  and does not reinvent.
- [ADR-0043](0043-fertility-v1-policy.md) — why a canonical relationship is not a biological
  eligibility.
- [ADR-0034](0034-cohort-identity-creation.md) — the cohort primitive founding sits beside.
- [ADR-0035](0035-demographic-authority.md) — why the population count is a projection of the
  identities, not a second truth.
- [ADR-0004](0004-settlements.md) — the `max(existing) + 1` identity law founder ids follow.
