# ADR-0051: A pair forms in the settlement, once a life, and the model cannot yet say a pair has ended

Status: accepted (R&D by B1.1 — the rule is a hypothesis in the performance source set, no production
subsystem is registered, no spouse link is mutated by any policy, and no schema, constant or cadence of a
frozen slice changes). It decides B1's shape and names the three slices B1 becomes; it implements none of
them.

## 1. Why this record exists

Campaign A ended with a measured cliff, and this record is the response to it. A founded world's pairs are
initial state: the founding policy builds them ([ADR-0049](0049-founding-population-policy.md)), no rule
forms any, and the population therefore goes reproductively inert when the founding cohort leaves the
fertility window. Campaign A's own century measurement put it precisely — the last pair is gone by year 50,
and 100 dated founders are **2 living people at year 100**, from 77 births against 175 deaths.

Campaign B exists to move that. Its first slice, B1 — *pairing from a cause*, asks what can truthfully
cause two living people to become a canonical pair, and the roadmap already anticipated the hard half of the
question in its own words: B1 must decide "whether pairing is a fact, and the lifecycle of an existing pair
(**which today cannot change at all**)".

The research answer has two parts, and the second one is not the answer anyone would have guessed from the
prompt. **The rule is easy to state and cheap to run. What the model cannot do is say that a pair has
ended** — and that, not the hazard, is what limits how much continuity a pairing rule can restore on its
own. Two further measurements decide the rest: a pair commit costs the whole world once (so a policy needs a
mechanism first), and a pair that does not share a household cannot conceive (so a pairing rule restores
relationship formation, and Campaign B's B2 is what turns pairs into descendants).

## 2. What the model can say today — the ontology audit

Established by reading the frozen surfaces rather than by assuming the prompt's vocabulary.

| Question | Answer, and where it is decided |
| --- | --- |
| Is `canonicalSpouse` a marriage? | **No — it is kinship.** [ADR-0015](0015-kinship.md) stores it as one of the two family relations, beside parentage, and says so explicitly: no ceremony, no dowry, no divorce, and "kinship is state, not history". [SIMULATION.md](../SIMULATION.md) lists it with parentage as "the one family fact that exists". |
| What exactly is stored? | One id, **on the lower-id endpoint only**, and `establishSpouse` refuses a canonical spouse whose id is not greater than its own. The other endpoint is answered from a derived `spouseOwnerById` index, which is not persisted. |
| Symmetric? | Semantically yes, one pair; `spouseOf` answers both endpoints from the single link. |
| One at a time? | **Yes, at most one**, enforced by refusal rather than by a conflict check: `establishSpouse` throws if either person already has one, naming what each already holds. |
| Can it be cleared or replaced? | **No.** No operation removes a relationship, and the operator surface has `person spouse <first> <second>` and no counterpart. There is deliberately no divorce. |
| What happens at death? | **The link survives.** `die()` carries `canonicalSpouse` forward, a dead person remains a spouse, and [SIMULATION.md](../SIMULATION.md) records that the canonical link is not cleared because it is kinship of the same kind as parentage. |
| Who reads it in production? | **Exactly one rule**: `FertilitySubsystem` asks for a person's pair. Household membership neither requires nor implies it, and it neither requires nor implies a shared household. |
| Does it record a fact? | **No.** No `PairFormed`-shaped fact exists and no fact is written when a pair is established or when a pair's partner dies. |
| Is it required for a household? | No. `PersonLocation` and `Household` are independent of it, and two paired people may live in different households — which the continuity measurement below shows is the common case late in a world. |

**What this means.** The field is a *pair link*, not a marriage and not a licence. It is also, unavoidably,
two things at once: while both partners live it is a current pair, and after one of them dies it is the only
trace that the pair ever existed. It cannot be one without the other, because there is nothing else to carry
the second meaning and nothing removes it.

## 3. The finding that decides the decomposition

> **The model cannot distinguish "this person is paired" from "this person's pair has ended".**

A survivor holds a link to a dead partner, and `spouseOf` answers it. So a pairing rule that reads the
existing surface for *availability* reads every widow and widower as unavailable, permanently. That is not a
detail of one predicate; it is the shape of the ontology.

Measured at the end of a century, in the founded world the continuity harness runs (hazard 50 in 1,000 per
window, one settlement):

| Living people at year 100 (hazard 50 in 1,000) | Count |
| --- | --- |
| in a pair whose partner is alive | 32 |
| carrying a pair whose partner has died | **9** |
| carrying no pair at all — the only people this rule can consider | **4** |

The three states are disjoint and add to the 45 living people. At year 100 in the 100-in-1,000 run the
ratio is worse: 14 in live pairs, **16 widowed**, 9 unpaired. In a
world that has run a century, **most living adults have already had their pair**.

Two honest ways out, and the decision:

1. **Keep the ontology and state the semantics.** Pairing V1 means *a person's one pair*: eligibility is
   "has never been paired", and a pair that ends never re-opens. This is self-consistent with the frozen
   field, needs no schema change, preserves every existing relationship, and is measured to work — it
   restores pair formation and roughly doubles the century's births (§9). It permanently strands the
   widowed, and §3's table is the price.
2. **Give the model a relationship state** — "paired", "pair ended", and the pair's own record — so a
   second pair is representable without erasing the first. This is a persisted-surface decision with a
   schema bump, and it is what a *second* pair in a life requires.

**Decision: (1) is B1's V1, and (2) becomes its own slice.** V1 must not hack around the gap — in
particular, `if the partner is dead, overwrite the link` is refused outright: it would destroy the only
trace of the first relationship, and history that a later slice needs to read. The lifecycle question the
roadmap assigned to B1 is therefore *decided* by this record (one pair a life, for now) and *implemented* by
[§13](#13-the-decomposition-and-the-next-slice)'s B1.4, which is where widowhood, a second pair and the
question of whether a pair formation is ever a fact all belong.

## 4. What the world truthfully holds, and therefore what a rule may read

The candidate inputs that actually exist: **settlement**, **household**, **semantic location**, **age**
(derived from a stored birth tick, or unknown), **biological classification**, **liveness**, **parent
links**, **the existing pair**, **occupation**, and the **work routine** that moves a person between
settlement and home. Everything else — attraction, preference, courtship, consent, status, wealth, beauty,
personality, religion, custom — does not exist in the model and is therefore not read and not claimed.

**The rule, in one sentence.** Two living, never-paired adults who share a settlement, are not known kin,
and are one male and one female in the model's own classification *may* form the one canonical pair the
model can hold, and whether they do is a draw addressed by the window and the pair's own identity.

**What it claims about the process: nothing.** City States models no interpersonal process, so the rule
states a *formed social pair* as the coarse outcome of compatible conditions. It is not an arranged
marriage, a chosen marriage or a courtship success in the model's vocabulary, because none of those
distinctions is represented. The record says so here rather than in a `//` comment.

## 5. The causal boundary: the settlement, not the household

Both shapes were built and measured, and the numbers rather than the intuition decide.

| | Settlement pool | Household pool |
| --- | --- | --- |
| What it is | the whole of a person's represented social environment | co-residence, which [ADR-0015](0015-kinship.md) says implies no relationship |
| Candidate pairs in the founded world | 17 at year 0, 4 / 2 / 1 / 0 at years 25 / 50 / 75 / 100 (hazard 50) | 17 at year 0, 0 / 2 / 0 / 0 at the same years |
| Can it carry a second generation? | yes — 82 of the century's 112 pairs joined two people born after the world began | **no**: a newborn joins its parents' household, so a household of descendants is a household of siblings, and sibling exclusion empties it |

The household pool is never larger and usually smaller, and it is the pool that empties first, for the
reason that will matter to B2: **a household is not a courtship pool, it is a family.** Co-residence is a
consequence of how people live, not a claim about who they might pair with.

**Decision: the pool is the settlement.** But the measurement refuses the comfortable version of this
conclusion in the same breath:

| At year 100, hazard 50 | Pairs whose partner is alive | Of those, sharing a household | Pairs Fertility V1 can conceive for |
| --- | --- | --- | --- |
| 100-in-1,000 | 16 | **0** | **0** |

Formed pairs that share a household peak at 25 in year 25 and fall to none by year 100 in every hazard
measured, because **the rule moves nobody** and late-century pairs are cross-household by construction. So
a settlement-local pairing rule raises the pair count, raises the number of people with a partner, roughly
doubles the century's births — and produces no conceiving pair at all in the last years of a century.
Fertility V1 requires a shared household ([ADR-0043](0043-fertility-v1-policy.md), [ADR-0044](0044-mortality-v1-research.md)'s
research), and nothing in B1 is authorized to create or move a household. That dependency is real,
measured, and belongs to **B2 — Formation and splitting**, which is already the roadmap's "first real bulk
caller".

## 6. Age policy: adulthood, and no ceiling

**`16 <= age`, with no upper bound**, where 16 is `LifeStage.ADULTHOOD_YEARS` and not Fertility V1's window
copied by accident. The two constants meet at the lower end by the model's own design and diverge
everywhere else: pairing is a social fact about adults, reproduction is a biological one, and **an elder is
entitled to a pair and is never fertile**. Introducing a maximum pairing age because fertility has one
would import a reproductive limit into a relationship.

Unknown age is **ineligible**, and that is a policy choice rather than a biological inevitability: pairing
is not inevitable in the way death is, so no fallback hazard is invented for a person the model cannot
date. Consequence, stated: a legacy or operator-created identity with no `birthAt` can never be paired by
this rule. Every founder and every descendant is dated, so no normal world is affected.

## 7. Biology: one male and one female, because the model has one pair concept

`BiologicalSex` must be known for both, and must be one `MALE` and one `FEMALE`; `INTERSEX` and unknown are
both refusals. The reason is on the record and is a limitation rather than a claim about people: the
canonical pair is the relation **Fertility V1 reads as a reproductive pair**, and the model has no second,
purely social pair concept for a rule to be broader in. A future ontology that separates a partnership from
a reproductive pair would admit more; that ontology does not exist, and this record does not pretend it
does. No `INTERSEX` frequency is invented, because [ADR-0040](0040-reproductive-identity.md) refused to
invent one and no later record has authorized one.

## 8. Kinship: the ancestors the model recorded, and nothing it did not

Stateable independently, and the rule asks the model rather than assuming a family:

**Two people are known kin when the sets of their ancestors within four recorded generations intersect.**
Each person contributes themselves and everyone reachable by walking up `parents()`, at most four hops, in
both directions. That one test excludes, by construction:

| Relationship | Excluded? | Why |
| --- | --- | --- |
| self | yes | same id |
| parent and child | yes | the parent is in the child's set |
| siblings and half-siblings | yes | a shared parent id |
| grandparent and grandchild | yes | one hop through the middle generation |
| great-grandparent and great-grandchild | yes | two hops |
| aunt or uncle and niece or nephew | yes | the shared grandparent |
| **first cousins** | **yes** | the shared grandparent, one generation out from each |
| strangers with no recorded parents | no | nothing to intersect |

**Cost is bounded by the hop budget, not by the population**: two small lists of ids and a containment
test, no index, no lineage cache, no graph, and no child lists — the model persists none of them and
[ADR-0015](0015-kinship.md) refused to build a genealogy engine.

**What it cannot see, it does not exclude.** Every founder has no parents at all, so two founders are
indistinguishable from strangers; a shared ancestor further up than four recorded generations is likewise
invisible. The rule neither invents the knowledge nor reads its absence as permission — it has nothing to
read, and says so. Founders keep the initial pairs the founding policy gave them, and nothing here revisits
them.

**Two wrong formulations, caught by the harness rather than by review.** The first walked only the second
person's parents, so the answer depended on which way round the rule asked; the second asked both ways but
still climbed only one side's ancestry, and first cousins were then permitted in one direction and refused
in the other. The characterization row that caught both is the cousin row, and the formulation that
survived — an ancestry intersection — is symmetric by construction rather than by being called twice. A
kinship rule whose answer depends on argument order would make a pair's eligibility an artefact of pool
order, which is the class of defect this repository keeps paying for.

## 9. Continuity: what a century of it actually does

The real founded world (100 dated founders, the production fertility and mortality rules, one settlement,
one deterministic seed, pairing after each demographic window), measured at years 25 / 50 / 75 / 100:

| Living / births / deaths — year 25 | year 50 | year 75 | year 100 |
| --- | --- | --- | --- |
| **no pairing**: 138 / 75 / 37 | 95 / 77 / 82 | 34 / 77 / 143 | **2 / 77 / 175** |
| **0.02**: 160 / 98 / 38 | 161 / 148 / 87 | 89 / 150 / 161 | 32 / 153 / 221 |
| **0.05**: 171 / 110 / 39 | 173 / 161 / 88 | 115 / 182 / 167 | **45 / 182 / 237** |
| **0.10**: 177 / 120 / 43 | 192 / 186 / 94 | 121 / 199 / 178 | 39 / 199 / 260 |
| **0.05, once a year**: 146 / 83 / 37 | 116 / 100 / 84 | 47 / 100 / 153 | 12 / 101 / 189 |

Read honestly:

- **The cliff moves.** The last pair goes at year 50 without pairing; with it, pairs whose partner is alive
  still exist at year 100 in every hazard (2–16) and the century holds 12–45 living people instead of 2.
  Births roughly double (77 → 182 at 0.05).
- **Second-generation pairs exist.** 82 of the 0.05 run's 112 pairs joined two people born after the world
  began, so descendants do pair and do reproduce. `pairs formed` and `pairs that can conceive` are reported
  separately and **come apart**: formed pairs sharing a household reach 0 by year 100.
- **No equilibrium, and none is claimed.** Every run peaks around year 50 and declines after it. The model
  still has no second-generation *household* mechanism, which §5 names as the reason.
- **The rate is not the binding constraint.** 0.02 / 0.05 / 0.10 produce 153 / 182 / 199 births across a
  century — a spread far smaller than the cliff they all move. No figure here should be presented as tuned.
- **Eligibility is the binding constraint**, and §3 is why: at year 100 in the 0.10 run, 16 of 39 living
  people carry a pair whose partner has died.
- **The cadence is a parameter, not a formality.** The same 0.05 hazard evaluated every twelfth window (one
  logical year) forms 53 pairs instead of 112 and produces 101 births instead of 182. A per-evaluation
  probability is not a per-year one, and a policy that means "about one in twenty a year" must say which it
  is stating.
- **A hundred-year claim is still not available.** Nothing here shows self-sustainment, and Campaign B's
  B4 is where continuity across a generation is decided.

## 10. Candidate discovery: one pass, and what it costs

The shape is a scan and a forward pass, both linear in the living population:

| Identities | Living | Settlements | Largest pool | Candidates considered | Scan | Pass | Exhaustive pairs |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 10,000 | 8,000 | 42 | 192 | 934 | 2.2–3.9 ms | 2.6–7.0 ms | 3.2 × 10⁷ |
| 100,000 | 80,000 | 417 | 192 | 9,334 | 4.1–12.5 ms | 10.6–19.1 ms | 3.2 × 10⁹ |
| 1,000,000 | 800,000 | 4,167 | 192 | 93,334 | 35.5–47.9 ms | 45.7–69.4 ms | 3.2 × 10¹¹ |

**One pass over every identity, grouped by settlement in creation order, then one forward pass per pool
holding each person once.** Within a pool a person is held pending; the next eligible person either
completes a candidate with them or replaces them. That is O(pool) with constant work per step, and the
exhaustive alternative — every pair in the pool, or worse, every pair in the world — is five to nine orders
of magnitude more work, which is why it is computed as a number and never enumerated.

The costs of the choice are stated rather than hidden: **the order is creation order, not a social claim**,
so a person whose immediate neighbour in creation order is incompatible is passed over even when a later
person would have suited. And **no index was added**: a scan plus a grouping is 47.9 ms at the target scale,
which does not obviously earn a maintained per-settlement index — a decision B2's formation work will test
again when it needs the reverse lookup anyway.

## 11. The commit cost: the reason B1 needs a mechanism before a policy

One pair is one canonical link, and the existing operation that writes it replaces the people collection,
its lookup and the derived spouse index — the same k × N shape births and deaths had before they were
batched ([ADR-0042](0042-batched-canonical-birth.md), [ADR-0045](0045-batched-canonical-death.md)).

| Identities | Pairs | Per pair, one at a time | Total | One-pass staged | Speed-up |
| --- | --- | --- | --- | --- | --- |
| 1,000,000 | 100 | 223.9–224.4 ms | **22.4 s** | 322–457 ms | **49–70×** |
| 100,000 | 1,000 | 19.1–19.8 ms | **19.1–19.8 s** | 32–89 ms | **214–617×** |
| 10,000 | 1,000 | 0.84–0.98 ms | 0.84–0.98 s | 6.2–6.6 ms | 127–158× |

Allocation follows the same shape: a hundred links at the target scale allocate 14,131 MiB, which is
the collection rewritten once per pair. The one-pass column is a harness-local stand-in that stages the same canonical
links and takes the real restore path once — a lower bound on the commit B1.2 would build rather than an
implementation of one; what it settles is the **shape**. A rule that forms dozens of pairs in a window
cannot pay k × N for them, so **batching is earned and is a prerequisite of the policy**, exactly as
A6.2 preceded A6.4 and A5.2 preceded A5.3.

## 12. Determinism, history and cadence, decided

- **Randomness**: one new stream dedicated to pairing, so a pairing draw is not a function of the mortality
  or fertility streams' state, and a draw addressed by `(stream, boundaryTick, pairAddress)`. The pair's
  address is its lower id, which works *because* this rule never gives anybody a second pair — a consequence
  recorded as one, since a later slice that allows a second pair in a life cannot address a draw this way.
- **No mutable RNG, no map-order dependence, no wall clock, no loadedness.** Traversal is creation order,
  which is persisted and cannot be rebuilt from a hash map.
- **History: nothing in V1.** No fact is written when a pair forms, and none for a failed attempt. That is
  the existing model's own answer — kinship is state, not history — and Campaign law 9 requires the *choice*
  to be made rather than inherited: this record makes it, and leaves the `PairFormed` question to B1.4
  beside the relationship-state decision, where "did a pair end" is also decided.
- **Cadence: once a logical year** (every twelfth demographic window), with the rate stated per year, for
  the reasons in §9: the phenomenon is slow social change, and at the target scale one evaluation costs
  117 ms of discovery on top of a demographic boundary already measured at about 700 ms, so a yearly cadence
  amortises to about 10 ms per window instead of adding a second boundary-sized pass to every one.
- **Cadence and rate are one parameter twice.** A policy must state the rate per logical year and evaluate
  it at a stated cadence, or the same constant means two different worlds. The measured difference is 182
  births against 101 across a century.

## 13. The decomposition, and the next slice

| Slice | What it is | Status after this record |
| --- | --- | --- |
| **B1.1 — Pairing from a cause (R&D)** | this record: the ontology audit, the cause, the pool, the kinship rule, the cadence, the cost, the continuity evidence | **`COMPLETE / FROZEN`** |
| **B1.2 — Batched pair commit** | the mechanism: a window of pairs in **one** rebuild of the people, all-or-nothing, ids and links as they are today, no policy | **`CURRENT NEXT`** — earned by §11 |
| **B1.3 — Pairing V1 policy** | the registered rule: settlement pool, adult and never-paired, one male one female, kin-excluded, annual cadence, one stated rate per year, `no history`; and the mechanism only it may call | `NOT BEGUN` — needs B1.2 |
| **B1.4 — Relationship state** | the lifecycle the roadmap assigned to B1: what "this pair has ended" is, whether a second pair is representable, whether a pair formation is ever a fact, and the schema decision that follows | `NOT BEGUN` — earned by §3's table |

**Co-residence is not in that list on purpose.** A pair that does not share a household cannot conceive,
and neither B1.2 nor B1.3 may move anybody into anybody's household: that is **B2 — Formation and
splitting**, the roadmap's own first bulk caller. §5's zero co-resident pairs at year 100 is B2's
requirement, measured before B2 starts, and it is the number that says B1 alone does not restore
continuity.

## 14. Falsifications, and what each one changed

| Attack | Outcome |
| --- | --- |
| Can a parent pair with their child? Can siblings pair? | No — §8, asserted relationship by relationship. |
| Can known close kin bypass the rule? | First cousins were **permitted** by two early formulations; the harness's cousin row caught both and the ancestry intersection fixed it. |
| Does unknown genealogy get called unrelated? | It is called *unknown*: nothing is excluded and nothing is invented. Founders are the standing example, asserted. |
| Does a dead person form a new pair? | No: liveness is checked first. |
| Does a survivor lose their dead spouse's record? | No operation in the research rule rewrites an existing link, and it refuses to. |
| Can a second lifetime partner be represented? | **No — this is the finding of §3**, not a hidden behaviour. |
| Does pairing get equated with Fertility V1 eligibility? | Only the biology is shared; the age ceiling, the household and the spacing interval are not. |
| Does pairing require a shared household because fertility does? | No — and the measurement in §5 is what that costs. |
| Does candidate discovery become O(N²)? | No: measured linear, with the exhaustive figure beside it as a number. |
| Does settlement grouping need a new index? | Not demonstrably; 47.9 ms at the target scale, and no index was added. |
| Can traversal order change who pairs? | Only through creation order, which is persisted and canonical. |
| Can a failed relationship decision mutate state? | No: eligibility is a pure predicate and a refused draw forms nothing. |
| Does pair formation rebuild the whole collection per pair? | **Yes** — 22.4 s for a hundred pairs at the target scale, which is why B1.2 precedes B1.3. |
| Does founder pairing get re-emitted as an event? | No: an existing pair is skipped, and nothing revisits it. |
| Does this fabricate culture, attraction or marriage norms? | No — §4 says what is read and what is not. |
| Does it pair somebody from an unknown age? | No. |
| Does it implement household formation by accident? | No — §13 puts co-residence in B2. |
| Does it claim an equilibrium? | No — §9 states the opposite and shows the peak-and-decline. |

## 15. What this slice did not do

No production pairing: no subsystem, no registration, no policy, no schedule. No spouse link mutated by
anything outside a measurement. No new persisted field, no schema change, no history fact, no household
move, no household creation, no change to `FertilityV1Policy`, `MortalityV1Policy`, `FoundingPolicy`, the
founding count or the demographic cadence. No Campaign B2+ work, no culture, no economy, no migration.
The rule lives in the performance source set beside the measurements that decide it, and the only thing
that makes it real is an authorization this record asks for rather than assumes.
