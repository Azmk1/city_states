# ADR-0054: A pair that has ended, and the smallest way to say so

Date: 2026-09-29
Status: accepted, and **built** by B1.4.2 (schema 24, the end transition inside the death batch, and the
23 → 24 migration — see [B1.4.2 as built](#b142-as-built)). B1.4.1 wrote this record as research with no
production change at all; the implementation that followed is in the same record rather than in a second
one, because it decided nothing this record had not already decided and differed from it in three
narrow, stated ways (the document-level rules that make the two states mutually exclusive, the shape the
death batch returns, and the measured cost of a record the store *owns*). Reference calibration —
whether the 50-in-1,000 hazard is still the right rate now that the widowed return to the candidate pool
— was **B1.4.3**, and it kept the hazard: the re-validation on a lifecycle world is
[ADR-0053 §20](0053-pairing-v1-policy.md#20-b143-the-rate-re-validated-on-a-world-where-a-pair-can-end),
and this record's ["What B1.4.3 owns"](#what-b143-owns-explicitly) is answered there.

## 1. Why this exists

[ADR-0051](0051-pairing-from-a-cause.md) closed with a limitation rather than a design: **the model
cannot say that a pair has ended.** [ADR-0053](0053-pairing-v1-policy.md) then built the rule that
makes the limitation expensive. Pairing V1's availability test is *living, no canonical spouse, a
recorded age of at least sixteen*, and nothing in this model removes a canonical spouse link. So a
survivor whose partner dies is **permanently unavailable** to the rule — not because anything decided
that, but because a field that means "current pair" is also, in effect, a field that means "the only
pair this person will ever have".

B1.3 measured the stranded population and left it standing:

| Checkpoint (three seeds, 25/50/75/100 years) | living | live pairs | living people carrying a dead partner's link |
| --- | --- | --- | --- |
| seed 1 | 149 / 150 / 89 / 23 | 19 / 26 / 21 / 5 | **19 / 26 / 21 / 5** |
| seed 7 | 138 / 117 / 54 / 13 | 22 / 21 / 8 / 1 | **22 / 21 / 8 / 1** |
| seed 20260929 | 170 / 144 / 75 / 19 | 27 / 23 / 17 / 2 | **27 / 23 / 17 / 2** |

Those columns are the same numbers because in this model every live pair is a pair that will end, and
every end strands the survivor. At year 25 of seed 1, **11 of 149 living people are permanently out of
the pool**, and the ratio does not improve: B1.1's own century put it at 9 of 45 at year 100 in the
middle hazard and 16 of 39 in the fastest.

The model's acceptance requirement follows directly, and it is what this R&D is judged against:

> A pairs with B; B dies; A remains alive and later may pair with C — **without B being overwritten out
> of existence, without A pretending never to have been paired, and without parentage, history or
> household changing.**

## 2. What `canonicalSpouse` actually means today

Established by reading every reader and writer, not by assuming an intended future meaning. There are
six of them, and no more:

| Site | What it reads the field as |
| --- | --- |
| `Persons.spouseOf` / the derived `spouseOwnerById` index | the pair, from either endpoint (O(1) on both) |
| `FertilitySubsystem.findPairs` | **the pair, read off the persisted record itself** — the endpoint that carries the link *is* the pair owner, so no id comparison is needed |
| `PairingV1Policy.available` | "this person already has one", refused |
| `PairingV1Policy.whyNotEligible` | the same, as `ALREADY_PAIRED` |
| `WorldSimulation.establishSpousesBatch` / `establishSpouse` | the write path; checks existence and exclusivity and nothing else |
| the codec, `SimulationData.validateKinship`, the operator command | one optional id on one endpoint, absent when there is no pair |

**So the field is an overloaded mixture, and the mixture is the finding.** Both readers need the
*current* pair and are correct today. What the model lacks is any way to say a pair *was*. Because
nothing removes a link ([ADR-0015](0015-kinship.md) §6 made removal a feature with no owner), the field
has drifted into being the *only* pair a person will ever have — and that was never decided; it was
what happened.

## 3. What the model must be able to answer, and what it need not

Required, independently: is this person in a pair now; who with; has this person had previous pairs;
who with; is a previous partner dead; when did a modelled pair begin, if the model witnessed it; when
did it end, if the model witnessed it; may this person pair again now.

Not required by B1.4 V1: any end cause other than death. Divorce, separation, annulment, abandonment
and re-formation of one pair are explicitly out of scope, and the representation is judged on whether it
can carry them later rather than on whether it models them now.

## 4. The decision: one pair concept, two states

**A current pair is `Person.canonicalSpouse`, unchanged. A pair that has ended is one record in a new,
narrow, append-only canonical store.**

1. **Current** — the same one canonical link on the lower-id endpoint, with the same constructor
   invariant (`canonicalSpouse > id`) and the same derived index rebuilt on restore. Its meaning is
   tightened rather than changed: **a pair whose two members are alive.** Both existing readers want
   exactly that, so neither changes, and no persisted field is added to `Person`.
2. **Ended** — one `EndedPair` in an append-only, creation-ordered list: the two endpoints in canonical
   order and, **when the model witnessed it, the tick the pair ended at.** One record per ended pair,
   never two, never one per endpoint, never re-created (under V1 the same two people cannot pair again,
   because one of them is dead).
3. **The transition is the only thing that moves a pair between the two states**, and it exists for one
   cause: a partner died.

**Why this and not a relationship ledger that owns both states.** Because the current pair is mutated
and looked up on paths every living person walks, while an ended pair is written once and read by
nothing yet. Giving them one owner means changing `FertilitySubsystem`, `PairingV1Policy`, the operator
command, the codec and the whole-document validation in the same slice that adds a store nobody reads —
and §7 shows the shape that would replace them costs *ten times* the memory of this one, at the target
scale, for no reader's benefit.

## 5. The record, and the two fields it deliberately does not have

```
EndedPair(PersonId first, PersonId second, Optional<SimulationTime> endedAt)
```

- **Both endpoints are stored**, canonically oriented by the constructor. Symmetric duplication is
  refused: a record at each endpoint is two copies of one fact, free to disagree after a partial write,
  which is the failure [ADR-0015](0015-kinship.md) exists to prevent. Read from either side by scanning,
  and *that is enough* because nothing reads it yet.
- **`endedAt` is optional, and its absence is a real answer.** An end the simulation commits is dated —
  the death commit is holding the tick — and an end a migration finds already over is not. See §12.
- **No start time.** Nothing reads one, a founder's pair began before the record existed, and a field
  written for a reader that does not exist is the decision `Persons.PairFormation` already refuses to
  smuggle ([ADR-0052](0052-batched-canonical-pair-commit.md) §2). The reopen trigger is named in §13.
- **No end reason.** V1's only end cause is a partner's death, and the model can already see it: the
  endpoint is not alive. An enum with one used constant and four unauthorized ones is a field nothing
  reads, and the future cause that needs it can add it in the migration that introduces it.
- **No `RelationshipId`.** A relationship allocates no identity, exactly as a pair commit allocates none
  ([ADR-0052](0052-batched-canonical-pair-commit.md) §7): the endpoint pair identifies the record, and
  under V1 that is unique because the pair can never reform. This is the decision that has to be
  revisited the day a pair may end for another reason, and the store's own validation is where it would
  fail first.
- **No status flag.** "Current" and "ended" are two shapes in two places, not a boolean; a boolean
  beside a link would be a second copy of the same fact.

## 6. What this does not create

No relationship engine, no event bus, no lifecycle state machine, no generalized temporal
representation, and no **subsystem**: an owner is not a scheduled pass. The stored surface is one list
of small records on the `SimulationData` document beside the people, plus one operation that ends a
window of pairs. The in-memory index §7 rejects is not created at all.

## 7. The alternatives this rejects, and the measurements that rejected them

All three columns are measured by `MeasureRelationshipLifecycleTest`, in the performance source set,
with the ids built outside the measured region so the columns differ by shape and not by identity:

| Shape | 100,000 ends | 500,000 ends | 1,000,000 ends | Bytes |
| --- | --- | --- | --- | --- |
| **the chosen flat store** | 2.74 MiB | 15.33 MiB | **28.89 MiB** | **29–32 B/record** |
| a symmetric record at both endpoints | 29.04 MiB | 135.91 MiB | 269.86 MiB | 283–305 B/endpoint |
| one container per identity (what a `pastSpouses` component on `Person` costs) | 8.50 MiB | 26.72 MiB | 49.38 MiB | a container on all *n*, plus records |

- **A — current on `Person` plus a `pastSpouses` list on `Person`.** Rejected. Every identity pays a
  container whether or not it ever held a pair (49.38 MiB against 28.89 MiB at a million ends), it
  reopens the `Person` record component set for a field nothing reads, and the list is *per person*, so
  one pair is a record on two people or an orientation rule that has to be re-derived on every read.
- **B — current on `Person`, history facts only.** Rejected. History is an append-only record of what was
  *recorded* ([ADR-0006](0006-world-history.md)); answering "has this person had a previous pair" would
  mean replaying it, founder pairs have no recorded beginning to replay, and canonical relationship
  state would then depend on the history owner — a worse version of the mixing §2 exists to remove.
  §13 keeps the *facts* question open and separate.
- **C — one ledger of episodes owning current truth, with the current pair derived.** Rejected for now,
  not because it is wrong but because it is bigger than the thing it serves: it changes both readers,
  the operator command, the codec and the whole-document validation, and needs a maintained
  participant-to-current map where the chosen shape keeps the current pair exactly as it is. It is the
  shape to revisit if a pair ever ends for a reason other than death, which is the one case the chosen
  shape's identity argument does not cover (§5).
- **D — no mutation on death; "current" derived from the partner's liveness.** Rejected. It leaves the
  canonical record claiming a pair that is over — the model would read "A is paired to B" while B is
  dead and answer *no* to "is A currently paired", which is exactly the overload this slice removes. It
  also cannot represent A's *second* pair at all, because "current" would then have to mean two things at
  once.

## 8. Ownership

| | |
| --- | --- |
| **Current pair** | `Persons`, as today. The lower-id endpoint carries it, the higher answers from the derived index, and the ownership rule is unchanged. |
| **Ended pairs** | The **person/kinship domain**, beside the people rather than inside them: one `SimulationData` collection, validated with the document, restored with the world. |
| **Not an owner** | No new domain, no new subsystem, no scheduled pass. Nothing reads an ended pair on a hot path, so nothing is registered to maintain one. |

## 9. The ending transition: death, atomically, in the publication that already exists

**One cause.** A pair ends when one of its endpoints dies — the death the model already models, records
and dates ([ADR-0045](0045-batched-canonical-death.md)). There is no other way for one to end in V1, and
no operation exists for a caller to end one by hand.

**What the transition writes, per ended pair.** The owner endpoint's record stops carrying the link, and
one ended record is appended with the death tick. Which endpoint is rewritten follows from where the
link is: if the *lower* id died, its own record is already in the death batch and the clear is free; if
the *lower* id is the survivor, a **living person's** record is rewritten — a shape the death batch does
not have today, and the one structural change B1.4.2 must make. It is still **one publication**: the
survivor record is one more staged record in the same rebuild, not a second commit.

**What it costs, measured.** Ending <i>k</i> pairs at a million identities stages in **1.4–2.9 µs per
end and about 386 bytes per end, flat from one end to ten thousand** — the store's whole append path is
O(<i>k</i>), and the store's uniqueness check is a whole-store `validate()`, never a scan before an
append. The publication the ends ride inside is the death batch, measured at the same scale at
**250.9–357.9 ms for a hundred deaths** (2.5–3.6 ms per death, one rebuild of the people).

> **A measurement that changed the design.** The first version of this store refused a duplicate pair
> with a scan before every append, and the harness showed exactly what that is: **5.6 µs per end at a
> hundred ends against 26.9 µs at a thousand**, because each record paid for every record before it.
> That is the quadratic commit shape three slices have now refused, moved into a new collection, so the
> guard was replaced by a store-level check the restore and save paths run.

**What it does not touch.** No household, no settlement, no identity, no projection and no history —
death already writes the one fact its own occurrence earns, and §13 explains why an ended pair does not
get a second one.

## 10. Availability: the payoff needs no policy change, and that is the point

Pairing V1's availability test is unchanged, and it does not need to change: `spouseOf` answers about the
*current* link, an ended pair leaves none, so a survivor becomes available at the **next annual
boundary** through the rule exactly as it is written. This is asserted against the real rule rather than
described: with the link in place `PairingV1Policy.whyNotEligible` returns `ALREADY_PAIRED`, and with the
state a committed end leaves it returns empty — the same rule, no policy edit, no `if spouse dead`
branch anywhere.

Consequences that follow, and are decisions rather than omissions:

- **No remarriage rate and no cooldown.** A survivor returns to the same settlement pool and the same
  `50/1000` annual hazard decides. One pairing policy, not two.
- **No same-boundary remarriage.** The order is `household-consumption → pairing → fertility →
  mortality` ([ADR-0053](0053-pairing-v1-policy.md)): at a shared boundary pairing runs *before*
  mortality, so a pair ending at that boundary is available only from the next one. Coherent, and
  stated rather than engineered around.
- **The draw's address survives, and it is an invariant now.** Pairing V1 addresses each draw by the
  boundary tick and the pair's lower id, which identifies a pair only because a person forms at most one
  pair — an argument ADR-0053 recorded as one that "the slice that allows a second pair in a life cannot
  borrow". It turns out it can, narrowly: a person's two pairs are judged at **different boundaries**
  (the matcher gives one opportunity per settlement pass, and pairing runs once a window), so
  `(boundary, lower id)` still names each decision exactly once. The projection therefore also asserts
  the premise it depends on: **no person appears in two draws in one window**, which the harness checks
  at every boundary rather than trusting.

## 11. Fertility and parentage

- **Fertility V1 reads the current pair only**, and needs no change: it discovers candidates by walking
  the persisted links, and an ended pair has none. A historical partner can therefore never be a
  fertility candidate — asserted rather than argued.
- **An ended pair is not an ancestry edge.** Pairing V1's kinship rule walks `parents`; an ended record
  is never consulted, so "was paired to" can never become an incest inference. Asserted by measuring
  `PairingV1Policy.knownKin` before and after a record is written.
- **Parentage is untouched**: A and B's child keeps A and B as parents when A later pairs with C. No
  step-parent, no adoption, no reparenting. Nothing here writes a parent.
- **Households are untouched.** A widow stays where they are and a new pair may span two households, so
  a newly formed second pair may still not be able to conceive — B2's problem, unchanged by this slice
  and not to be fixed here.

## 12. Migration, schema 23 → 24

One pass over the people, no invention, and one deliberate behaviour change.

| A link's endpoints | What the migration does |
| --- | --- |
| both alive | **nothing.** It is still a current pair; no record is written, no field is touched. |
| one or both dead | the link is **cleared** and **one ended record** is appended, with **no end tick**. |

**Why no end tick, and why that is not laziness.** The audit this slice ran first found the blocking
fact: **`Person` carries no death tick.** Death sets `alive` to false and writes a `PersonDied` fact at
the tick it happened ([ADR-0045](0045-batched-canonical-death.md)); the tick lives in *history*, not in
the person, and this model does not replay history to reconstruct canonical relationship state. The
alternatives were all worse than saying so: inventing the tick from the current clock, from the younger
endpoint's adulthood, from the first child's birth, or from the file's own metadata. So migrated ends
say **the model knows the pair is over and does not know when it ended**, and every end the simulation
commits from here on is dated. Unknown is not "unknown forever": the fact that dates a death is a fact,
and a later reader that must join the two may.

**And the archived link is cleared, which frees the survivor.** That is the representation change
*being* the behaviour change: the moment a migrated world loads, its widows are available to the rule at
the next annual boundary. It cannot be separated from the representation — "ended" and "no current
link" are the same statement — so B1.4.2 must ship the acceptance evidence with it rather than present
it as a side effect later.

**What it costs, measured** (one pass over a people snapshot, in the harness):

| Identities | links | left current | archived | dated | probe |
| --- | --- | --- | --- | --- | --- |
| 10,000 | 2,000 | 1,800 | 200 | **0** | 5.4 ms |
| 100,000 | 20,000 | 18,000 | 2,000 | **0** | 28.7 ms |
| 1,000,000 | 200,000 | 180,000 | 20,000 | **0** | 174.1 ms (57.5 B/identity) |

The migration writes **no fact, no household, no settlement and no identity**, and it does not touch the
people it reads: the harness asserts the list it was handed is unchanged afterwards.

## 13. History, decided rather than deferred quietly

**B1.4 V1 writes no relationship fact.** No `PairFormed`, no `PairEnded`, no `Marriage`, no
`RelationshipStarted`. Three reasons, none of them aesthetic:

1. A pair's *end* is caused by a death, and that death already has exactly one fact,
   `PersonDied`. A second fact about the same occurrence is the duplication
   [ADR-0006](0006-world-history.md) exists to prevent, and a fact that says *why* the pair ended would
   be a reason the model can read from the record itself (§5).
2. A pair's *formation* is an occurrence nothing else records, which is what makes it the interesting
   candidate — and it is deferred because **no surface asks when a modelled pair began**, and the ended
   record deliberately does not carry a beginning either (§5).
3. Canonical relationship state must not depend on history, and it does not: the ledger answers
   "who has this person been paired with" without replaying anything, which is what
   [ADR-0053](0053-pairing-v1-policy.md)'s ordering of the two owners was for.

**The reopen trigger, named exactly:** the first surface that must answer *when did a modelled pair
begin* — a human-history view, an inheritance rule, or a rule that needs pair duration. That slice adds
the fact, and if the ledger must answer the same question it adds the optional tick this record
deliberately omits. Nothing about relationships is thereby declared historically meaningless.

## 14. The century, measured, with its methodology and its limits

`MeasureRelationshipLifecycleTest` runs the **production composition** — the founding policy, the three
Campaign A rules and the registered pairing rule — for a century at three seeds, and at every annual
boundary, after the real rule has committed, asks the counterfactual question: *if this person's ended
link were already cleared, would this pair be a candidate, and would the same addressed draw form it?*

| Seed 1 | living | live pairs | widows | of them available | candidates (this boundary / cumulative) | projected second pairs (cumulative) |
| --- | --- | --- | --- | --- | --- | --- |
| year 25 | 149 | 19 | 11 | 11 | 24 / 402 | 6 |
| year 50 | 150 | 26 | 5 | 5 | 26 / 985 | 14 |
| year 75 | 89 | 21 | 11 | 11 | 17 / 1,548 | 25 |
| year 100 | 23 | 5 | 4 | 4 | 3 / 1,760 | 36 |

Seeds 7 and 20260929 behave the same way: 4–27 widows at every checkpoint, every one of them available
under the cleared link, and **29 and 38 projected second pairs over their centuries** against the 45 and
70 pairs the real rule formed. The candidates that share a household are **0 or 1**: a second pair is
cross-household like every pair this rule forms, which is B2's business and not a defect here.

**Its limits, stated because the numbers look like a simulation and are not one.** Nothing the
projection forms is committed, so the next boundary is projected against the world as it is rather than
against a world plus this pass's pairs; and because the frozen draw is addressed by the boundary and the
pair, a candidate pair the real rule considered at the same boundary gets the *same* verdict in the
projection — so what the projection adds is what the enlarged pool actually changes, and its effective
rate (~2%) is not the 5% hazard applied to a bigger pool. **The real century under a lifecycle is
B1.4.3's evidence to produce, in a world where the ends are committed.**

What the projection *does* establish, and what B1.3 could not: the stranded population is not a small
tail. It is 7–20% of the living at these checkpoints, every one of them refused for one reason — a link
to a dead partner that no operation can remove.

## 15. What this does not do

No remarriage rate, no waiting period, no divorce, separation, annulment or abandonment; no
re-formation of one pair; no clearing of a link outside the death transition; no relationship-history
ontology and no history fact; no household creation, movement, splitting or merging; no change to
Pairing V1, Fertility V1, Mortality V1, FoundingPolicy, the cadence, the rate, the kinship rule or the
canonical pair transaction; no schema bump in this checkpoint; no production code at all.

And explicitly: **this R&D does not touch the accepted annual snapshot debt.**
[ADR-0053](0053-pairing-v1-policy.md) classified the ~1 s shared boundary as named debt whose reopening
condition is a world where a stall that size matters, and nothing here changes it: the store adds no
publication of its own (§9), and the consolidation it would have to join is a `Person`-storage rewrite
this slice is not authorized to start.

## 16. The decomposition this evidence earns

Two slices, not five, and the second is earned by a measurement rather than by tidiness.

- **B1.4.2 — the canonical end of a pair, and its migration.** The ended-pair store, the two whole-store
  invariants, the death transition staged inside the death batch's one publication (including the
  *surviving owner's* record, which the batch has never rewritten), the `Person` operation that clears a
  link, schema 24 with the migration above, and the acceptance evidence that comes with it: an operator
  or a rule that forms a pair, a death that ends it, a survivor available at the next boundary, a second
  pair, a restart that preserves both pairs, and the migration of a legacy live-dead world.
- **B1.4.3 — remarriage evidence and the rate's own re-validation.** Not a policy slice: the rule is
  untouched. It exists because **B1.3 selected `50/1000` against a world in which nobody remarries**, and
  freeing the widowed changes the century that selection was made on. The slice re-runs the calibrated
  century with the lifecycle registered, reports pairs *per lifetime* and the episode distribution (which
  is degenerate today — at most one ended record per person — and stops being so the moment a second pair
  exists), and states honestly whether the rate still satisfies its own criterion. It is where
  "population growth" is explicitly *not* the criterion, again. **Delivered**: the rate was kept, and the
  evidence is [ADR-0053 §20](0053-pairing-v1-policy.md#20-b143-the-rate-re-validated-on-a-world-where-a-pair-can-end).

Not created: a representation slice, a batching slice and a history slice. The batching question is one
staged record inside a publication that already happens (§9); the history question has no reader (§13).

## 17. Falsification: the attacks, and what answered them

| Attack | What answers it |
| --- | --- |
| Can a person pair twice *at once*? | No: one current link per person is structural, and the matcher gives one opportunity per window. |
| Can a widow stay permanently unavailable? | Not after a committed end — asserted against the real rule, with no policy branch. |
| Does an ended pair give a person a second chance in the *same* window? | No: pairing runs before mortality at a shared boundary, and the projection asserts no person appears in two draws in a window. |
| Can a dead person be "current"? | No: the transition clears the owner's link, and the migration clears every link with a dead endpoint. |
| Can a migrated save invent a pair's time? | No: every migrated record is undated, and the harness asserts the count of undated records equals the count of records. |
| Is a founder's pre-record pair forced to have a start? | No: no record and no field carries a start at all. |
| Does the store duplicate one fact symmetrically? | No: one record per pair, canonically oriented, and `validate()` refuses a second. |
| Does `Person` accumulate unbounded history? | No: no field is added to `Person`, and the measured alternative costs more at every scale. |
| Does ending <i>k</i> pairs rebuild the world <i>k</i> times? | No: 1.4–2.9 µs and ~386 B per end, flat to ten thousand, inside the death batch's single publication. |
| Did the scan-for-duplicates guard make appending quadratic? | **It did** (5.6 → 26.9 µs per end). The guard moved to the store-level check. |
| Is memory measured on a shape that cannot mean anything? | The first table was not (a per-person column of −9.17 MiB was collector noise and a mismatched record count). The shapes are now warmed up and hold equal record counts. |
| Can Fertility read a historical spouse? | No: it walks the persisted links, and an ended pair has none. |
| Can a historical spouse become an ancestor? | No: the kinship walk reads parents, asserted before and after a record is written. |
| Does household movement sneak in, or a divorce command? | No: nothing here writes a household, and no operation ends a pair by hand. |
| Does a new subsystem appear because a new collection did? | No: an owner is not a scheduled pass, and nothing reads an ended pair on a hot path. |
| Did this slice optimise the accepted annual snapshot debt? | No: it adds no publication, and says so in §15. |
| Is the projected century presented as a simulated one? | No: §14 states the shared-draw and fixed-world limits and names B1.4.3 as the slice that commits the ends and measures the real century. |

## B1.4.2 as built

`COMPLETE / FROZEN`, checkpoint `588e6cd`'s successor (the commit that carries this section). **What it delivered is the transition itself:** a death now ends the pair its subject is in, inside the death's own commit; a pair that ends is kept as one record in a canonical store beside the people; and a schema 23 world's dead-endpoint links are archived, undated, when it loads. The ontology §4 decided is implemented exactly — no `RelationshipId`, no start time, no end reason, no history fact, no household write, no new subsystem — and this section records only where the implementation had to decide something this record had not, and what it measured.

### What exists now

| | |
| --- | --- |
| **`EndedPair`** | `record EndedPair(PersonId first, PersonId second, Optional<SimulationTime> endedAt)`, canonically oriented in its own constructor, refusing a self-pair. Two small queries (`involves`, `otherThan`) and nothing else; no reader on a hot path uses either. |
| **`EndedPairs`** | The store: `empty()`, `restore(List)`, `record(List)` (windows append, no scan), `all()` (immutable copy), `of(PersonId)` and `holds(a, b)` (both linear scans, both cold-path). `restore` is where the uniqueness rule lives. |
| **`Person.withoutCurrentPair()`** | The one lifecycle transition on the record: the same identity with the link gone, returning `this` when there was nothing to clear. It is public because the death transition and the migration live in different packages, and it is deliberately **not** a general unpairing operation: nothing but those two callers exists, and no operator surface, command or rule can end a pair by hand. |
| **`Persons.DeathBatch`** | What `recordDeathsBatch(ids, at)` returns: the published corpses **and** the ended records the window produced, in one immutable value. One value because they are one publication — a caller able to see the corpses without the endings would be looking at a world holding a dead man as somebody's current partner. |
| **`SimulationData.endedPairs`** | The persisted list, schema 24. Written last in the document, tolerated as absent on read, restored with the world. |

### The three places it decided something this record had not

1. **A document may not hold one pair in both states.** `SimulationData`'s constructor refuses a file where a current link and an ended record name the same pair — a world that cannot answer "is A paired to B" is the overload schema 24 exists to remove, and it is refused rather than resolved in one direction. It also refuses an ended pair that names a person the file does not hold, one pair ended twice over (either orientation), and an end dated after the document's own clock.
2. **At schema 24 and above, a current link must have two living endpoints.** This is the rule that makes §4's meaning a fact rather than a convention: without it a writer that forgot to archive an end could put the overload back, and the pairing rule would again refuse a survivor for a partner in the ground. It is checked **only at 24 and above** on purpose — at 23 and below the same field meant the wider thing this schema replaces, so a legacy file is read with the old meaning and then migrated, and holding it to the new rule while it is still in the old vocabulary would refuse the very files the migration exists to carry forward.
3. **A pair ended for one person may be ended for another later, and validation must allow that.** §7's alternative to a container on every `Person` is one record per pair; after a death frees a survivor and they pair again, the same person holds two ended records. What uniqueness forbids is a second record for the *same* pair, never a second record for the same person. The representation this slice ships therefore already holds the shape §15 called "a feature, not a shortcut" — three pairs in one life, two of them over, are asserted in `RelationshipLifecycleTest` and survive a save/restart — while the *policy* that would choose a second pair remains B1.4.3's question.

**Documentation the implementation invalidated, corrected in the same change.** `PairingV1Policy` said in three places that a canonical link outlives its partner and that a widow is therefore unavailable; the code never said that, and it does not say it now, so only the prose changed: the rule reads "no **current** pair", and the sentence forbidding an `if the partner is dead` branch stays, with a sharper reason — the ontology answers "is this pair over" once, and a liveness test here would be a second, competing owner of that answer. `Person` and `Persons.spouseOf` say the same thing from their own side: the spouse id means a pair whose members are both alive, a parent id is a fact about the past and is never cleared.

### What was measured

**The store, by what a record owns** (`MeasureRelationshipLifecycleTest`, 2026-09-29, same JVM and heap, one record per ended pair, every shape warmed up and held together). §7's table and this one measure *different things*, and the difference is the point:

| Identities | Ends | migration shape (ids the world holds, undated) | runtime shape (ids the world holds, dated) | counterfactual (the store owns its ids, dated) | one container per identity |
| --- | --- | --- | --- | --- | --- |
| 100,000 | 50,000 | **29.7 B** (1.42 MiB) | 68.9 B (3.28 MiB) | 116.9 B (5.58 MiB) | 375.8 B (17.92 MiB) |
| 500,000 | 250,000 | **32.4 B** (7.72 MiB) | 72.4 B (17.27 MiB) | 120.4 B (28.72 MiB) | 361.4 B (86.15 MiB) |
| 1,000,000 | 500,000 | **32.4 B** (15.45 MiB) | 72.4 B (34.53 MiB) | 120.5 B (57.44 MiB) | 357.2 B (170.31 MiB) |

- **The R&D figure reproduces, and the two production shapes cost more for a stated reason.** §7 measured 29–32 B/record on ids built *outside* the measured region with every end undated; the migration shape measures 29.7 / 32.4 / 32.4 B/record the same way (27.3 at 100,000 in an earlier run of the same harness). A record the simulation commits also carries a `SimulationTime` (68.9–72.4 B/record), and a fixture that allocates a fresh `PersonId` per endpoint pays for two more objects (116.9–120.5 B/record). The first version of the B1.4.2 harness measured only the third column and read the delta as a regression; all three are now recorded, because the honest cost of the slice at a million ends is **~32 MiB migrated / ~72 MiB committed**, not 29 MiB and not 120 MiB.
- **Migration 23 → 24 at scale** (500,000 links and 10% dead endpoints at a million identities): 4.1 ms at 10k, 36.2 ms at 100k, **468.4 ms at 1M**, one record per cleared link and **none dated** (an earlier run of the same harness read 2.8 / 31.7 / 443.2 ms). Slower than §12's probe (174.1 ms) because the production step builds the whole people list and validates a new document where the probe only archived, and because the fixture is 2.5× as large; both numbers stay on the record rather than one replacing the other.
- **A death window that ends pairs, at a million identities**: 100 deaths ending no pair 141.0 ms; 100 deaths ending 100 pairs **149.7 ms** with the survivor carrying the link and 141.5 ms with the corpse carrying it; 1,000 deaths and 1,000 pairs 147.6 / 142.2 ms; 10,000 pairs 137.2 ms. **The window's total does not grow with the number of ends**, and by the ten-thousandth end the marginal cost is **~0.014 ms and ~15.7 KiB per end.** Ending pairs is not visible in the publication, which is what "one more staged record, not a second commit" was supposed to mean. A5.2's own harness on its own fixture still reads 258.8 / 272.1 / 381.9 ms for 100 / 500 / 1,000 deaths, inside the 250.9–357.9 ms §9 recorded, so the death batch's own cost did not move. These are single-run figures on one machine and an earlier run read the window totals ~10–20 ms lower (128.9 / 126.1 / 129.5 / 124.0 / 121.8 / 132.2 ms); the shape is the claim, not the millisecond.
- **Load, at a million identities with 300,000 current links and 100,000 ended pairs**: `Persons.restore` 298.7 ms, the whole-document validation 292.7 ms, `EndedPairs.restore(100,000)` 6.9 ms. The store's restore is the one part of a load that grows faster than its record count — 6.9 / 47.6 / **177.7 ms** at 100k / 500k / 1M — because its uniqueness set is a hash set of boxed keys; it is paid once per boot and is recorded rather than optimised, on the maturity rule.
- **The century, now simulated rather than projected** (three deterministic seeds, the registered composition — founding, subsistence, construction, work, food, consumption, pairing, fertility, mortality — for 100 years): at year 100 the seeds end with **23 / 13 / 12 living**, 240 / 208 / 227 identities, **91 / 70 / 96 ended relationships**, 3 / 3 / 3 widows **all of whom are available to the pairing rule**, 1 / 0 / 0 living people **paired again after an earlier pair ended** (none holding two ended pairs), **0 / 0 / 0 living people whose link names a dead partner**, 6 / 1 / 3 live pairs whose partners were both born after the world began, and **zero relationship facts** of any kind. People do pair twice in these centuries rather than merely being able to: 5 / 0 / 4 are on a second pair at year 75. Every one of those numbers is upstream of B1.4.3's rate question, and none of them is a criterion: the end column and the population column both moved when the widowed stopped being locked out, which is exactly why the rate is re-validated there and not here.
- **The falsifications the implementation earned rather than inherited.** Two arose from the new document rules and were caught by them, not by review: a harness fixture whose recorded births were dated after its own document clock, and one whose ended pairs named people who were already in current pairs. A third was a *measurement* error of exactly the kind §7 already confessed to — a footprint that included objects the runtime shape does not own — and it is now a table column instead of a wrong conclusion.

### What B1.4.3 owns, explicitly

Whether 50-in-1,000 is still the right hazard, and whether a survivor should face any delay at all. Nothing in this slice re-tunes it: the rate, the cadence, the settlement pool, the matcher, the four-generation kinship check, the draw's address and the subsystem order are byte-for-byte what B1.3 froze. The drawn address `(boundary, lower id)` stays valid for the same reason §15 gives — pairing runs before mortality, so a pair ended at one boundary cannot make its survivor eligible at that same boundary — and the century above shows the consequence rather than predicting it. Co-residence is still untouched and still B2's: newly formed pairs still span households, and nothing here moves anybody.

**Answered by B1.4.3**, and answered "no change" on both halves: the hazard stays 50-in-1,000 and a
survivor gets **no delay** — the same predicate and the same addressed draw as a first pair, with the
repeat waits the rule happens to produce (median 5–8 years) recorded as an outcome rather than a
mechanism. The sweep re-ran 20 / 50 / 100 per thousand on the registered composition for 150 annual
boundaries and three seeds, **no rate was raised to compensate for co-residence**, and the full evidence —
candidates, lifetime-pair distribution, waits, descendant continuity, the household limitation and the
target-scale window — is [ADR-0053 §20](0053-pairing-v1-policy.md#20-b143-the-rate-re-validated-on-a-world-where-a-pair-can-end).

## Consequences

- **The model gains a truth it could not state, and loses an accident.** "A is paired to B" stops being
  a claim that outlives B, and a survivor stops being permanently unavailable for a reason nobody chose.
- **`canonicalSpouse` keeps its two readers, its index, its constructor invariant and its one-write-path
  rule**, and its meaning is now narrow enough to write down: a pair whose members are both alive.
- **A second canonical store appears, and it is deliberately the smallest one that is truthful**: an
  append-only list of pairs that ended, read by nothing yet, indexed by nothing, alive to no cadence.
- **Two invariants are new and must be pinned where they live**: a pair is either current or ended and
  never both, and a person forms at most one pair per boundary — the second one is what keeps the
  frozen draw's address valid, and it is a fact about the matcher rather than about the store.
- **What would make this bigger is a feature, not a shortcut**: a pair ending for a reason other than
  death, two people pairing twice, a surface that asks when a pair began, or a query that must answer
  "everything this person was ever paired to" without scanning — each is a concrete second use case with
  a named shape here, and each earns its own decision rather than being anticipated now.
