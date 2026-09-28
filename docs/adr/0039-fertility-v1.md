# ADR-0039: Fertility V1 is a rule about a pair, and it is not implementable yet

Date: 2026-09-28
Status: accepted (R&D — the contract is decided; **no policy is implemented and no rule is registered**)

## Context

A3 left a demographic rule one thing it could not answer for it: how a rule finds the few subjects it is
about without being handed every person, and whether the window it produces can be committed. A4 was
authorized as `R&D FIRST` precisely because those answers decide whether fertility is a slice or a
prerequisite chain, and because the roadmap recorded that the model may need "a biological distinction it
does not have".

The audit this R&D started with established what the model can truthfully know today:

| The model has | The model does not have |
| --- | --- |
| persistent identity, liveness, an optional **birth tick** ([ADR-0016](0016-temporal-identity.md)), a derived **age** ([ADR-0036](0036-human-time.md)) and a derived **stage** ([ADR-0037](0037-life-stages.md)) | any **sex or reproductive role** |
| one canonical **spouse link** per person, stored on the lower id ([ADR-0015](0015-kinship.md)) | any pairing *rule*: a link is established by an operator or a test ([Campaign B](../ROADMAP-II.md) B1) |
| up to two **parent links** and a way to ask for a person's children — `childrenOf`, which **scans every person per call** | any reverse child list, any child count, any last-birth memory |
| **household** membership, one household per person, and an optional home ([ADR-0014](0014-households.md)) | any formation, splitting or dissolution rule (B2/B3) |
| a settlement, an occupation, a semantic location, food security per household, a ledger | **health, pregnancy, birth spacing, nutrition**, and any effect of a shortage on a person |
| the **birth transaction**: identity, both parents, a household membership, the count and one fact, committed together ([ADR-0017](0017-birth-transaction.md)) | any **source of names**: names are typed by an operator or invented by an adapter, and a name is persisted with no rename operation |
| the **A3 seam**: a rule observes, proposes and lets the canonical transaction commit ([ADR-0038](0038-demographic-seam.md)) | any registered demographic rule, any batch operation for a window of births |

Two figures decided most of what follows, and both are measured rather than argued. A fertility rule's
candidate discovery — whatever shape it takes — has to touch the living population once per window, and a
window's births have to be committed through a transaction that rebuilds an immutable structure per
child.

## Decision

**Fertility V1 is a rule about an existing canonical pair, evaluated on a multi-day window, drawing one
addressed value per pair per window, and committing births through the canonical birth transaction — and
it cannot be implemented until two prerequisites exist: a name source and a batched birth commit.**

1. **The candidate is the canonical pair, and neither the person nor the household is.** A birth names
   two parents and joins one household ([ADR-0017](0017-birth-transaction.md)), so the thing that
   reproduces is the pair; a household is not the unit because it can hold more than one pair and does not
   reproduce, and a person is not the unit because half of the predicate is about their partner. The
   pair's identity is the **lower endpoint's `PersonId`** — the id that already owns the canonical link —
   so no new id, no registry and no second copy of the relation exists, and a pair cannot be evaluated
   twice because the link is stored exactly once.

2. **A4 forms no pairs, and the population will not sustain itself without Campaign B.** V1 evaluates only
   canonical pairs that already exist — created by an operator command or an adapter, never by this rule.
   A4 must not establish a pairing to make its own birth rate look plausible: that is B1's decision. The
   consequence is stated rather than hidden: a world with fixed pairs ages and can exhaust them, and the
   roadmap's own Campaign A gate already says so — self-sustainment is what the era's A **and** B deliver
   together, and A4 alone owes turnover, not continuity.

3. **No sex, no reproductive role, and V1 models no gestation.** The model has no such field, and this
   R&D answers the roadmap's question — "whether the model needs a biological distinction it does not
   have" — with **no, not for this contract**: a birth is an event of a pair, V1 has no pregnancy, no
   maternal state and no maternal consequence, and a binary field invented for a slice that models none of
   those would be a schema change and an ontology decision nobody has earned. Adding a **binary** is
   therefore explicitly rejected here, and so is inferring one: **no role may ever be derived from a name,
   a parent slot, a spouse position or a household role.** What this costs is written down: V1 cannot
   distinguish a pair that could not biologically reproduce, cannot say who gestated, and has no maternal
   identity. The slice that models pregnancy, reproductive health or maternal mortality owns the ontology
   decision, and it will have to take it.

   **Amended in one respect (2026-09-28).** The sentence "V1 cannot distinguish a pair that could not
   biologically reproduce" is **superseded** by [ADR-0040](0040-reproductive-identity.md): reproductive
   biology is now decided as canonical `Person` truth, one `Optional` whose absence is unknown, so the
   information exists and only the *predicate* over it is still missing. The reasoning above was not wrong
   about this contract — a field the contract never reads would still have been a decision this slice did
   not have to make — but "the slice that models pregnancy owns the ontology decision" is no longer true of
   the *existence* of that decision. A4.2's research took it, for a reason this record had already named:
   the absence was a truthfulness defect in the world model, not a missing feature in a rule. Everything
   else in point 3 stands, and is now the reason the value is **unknown for every legacy person** — no
   binary is inferred, and none is invented for a migrated world.

4. **A4 owns its reproductive-age policy, it reads an age, and it never reads `LifeStage`.** The window is
   in completed A1 years: **at least 16 and under 45**. They are City States model parameters, not claims
   of biological, legal or historical truth, and deliberately not the numbers of legal majority or of a
   pension age. The floor coincides with A2's adulthood boundary *by choice and not by reference*: A4's
   constant is its own, so changing one policy cannot silently move the other, and `ADULT` is never read
   as an eligibility flag ([ADR-0037](0037-life-stages.md)). **An unknown birth is never a candidate** — it
   is not inferred from a household, an occupation, a child, a spouse, creation order, a settlement, a name
   or the tick. The consequence for legacy people is quantified rather than wished away: every identity
   created by `person create` or `person cohort` has no birth time, so it can **never** become a fertility
   candidate, and a world built that way produces no fertility at all. That is a finding about A6, whose
   subject is how a world begins with people — not a defect in A4, and not a reason to backfill an age.

5. **Hard eligibility is a short list, and nothing else is read.** Both endpoints exist and are alive; both
   have a known birth tick inside A4's window; the link is the canonical, reciprocal one; **both are
   members of the same household** (one household has to receive the child, and the model has no tie-break
   between two); and no child of the pair was born inside the spacing interval. Not read: occupation,
   location, projection state, capacity, food, buildings, chunk loadedness, entity presence, player
   proximity, or any other person's opinion. The shared-household condition is a *hard* condition rather
   than a preference, and it is what makes the birth's household a fact of the rule instead of a choice
   among two arbitrary answers; a pair living apart is a household question, and household formation and
   splitting are B1/B2's.

6. **Cadence is a 30-day window, and the window boundary is the opportunity.** A cadence number — the
   model has no calendar, no month and no season, so 30 days is arithmetic and not a date. The evidence is
   the   discovery pass: 36.5–77.1 ms at 1,000,000 identities for the plain pass and 58.7–71.1 ms with the
   spacing
   aggregation, **once per window**, against a day boundary measured at **973–1,113 ms at the same scale,
   every day** ([PERFORMANCE.md](../PERFORMANCE.md#measured-a-fertility-window-and-what-it-costs)). At a
   one-day cadence the same pass would cost roughly thirty times as much per day and would become the
   second most expensive daily pass in the model for no fidelity anyone could observe: a person's
   reproductive age changes over years, not days. A window is when the rule asks, and it implies nothing
   about how long anything takes.

7. **The random identity is the pair, the window, and one declared stream.** The draw is
   `draw(1000, FERTILITY_STREAM, pairId)` through the A3 seam, which fills in the current tick — so the
   address is the persisted seed, one stream constant, the window's boundary tick and the pair's canonical
   id, with no cursor, no global stream and no dependence on the order pairs are visited in. Restart
   behaviour is a property and not a hope: `restoreTick(t)` means the next processed tick is `t + 1`, so a
   boundary fires once in a world's life, and **even a re-evaluation of the same window cannot double-apply
   a birth**, because a committed child changes the pair's own eligibility (point 8). Two questions about
   one pair in one window need two streams, exactly as A3 states.

8. **Birth spacing is derived from the children, and nothing about it is stored.** The pair's most recent
   child birth tick is produced by the same ordered pass that finds the candidates: each person with two
   parents credits the pair. It is deliberately **not** `childrenOf`, which scans every person per call and
   would make the window quadratic in the population, and deliberately not a history scan, which grows for
   the life of a world. The interval is **730 days** — two years, a model parameter — and it is not only
   plausibility: the persisted child is what makes a re-evaluation of the same window harmless, so the rule
   needs no memory of its own to be idempotent. There is no cooldown field, no conception record and no
   "last attempt" state, because a successful attempt already leaves a persisted fact.

9. **V1's probability is one flat base rate and nothing else.** One draw in a thousand against a single
   constant per eligible pair per window. No age curve, no scarcity modifier, no household modifier, and no
   existing-child-count modifier: each of those needs a caller and a decision, and a modifier fed by an
   input nobody measured is how a model comes to look calibrated when it is not. The constants are model
   parameters and are tunable without a migration, because nothing derived here is persisted. **Food and
   scarcity are deliberately not read**: a shortage that reduces births is a *consequence*, and Campaign C
   owns consequences — reading it here would smuggle C into A4 through the back door.

10. **A window's births are hundreds, so the batch A3 deferred is earned, and it comes first.** The
    arithmetic is measured and it is not close. In the realistic fixture a million identities hold
    **25,002 eligible pairs**; one birth at that scale costs **194–452 ms** and ten cost **3.1–3.6 s**
    (~310–450 ms
    each) because every canonical birth rebuilds the person index and the creation-ordered list, and at
    100,000 identities a hundred births cost **3.5–5.2 s** in a single tick. Any base rate that produces a
    living population produces hundreds of births per window at the target scale:
    at one child per pair per four fertile years, 25,002 pairs produce ~500 births in a thirty-day window,
    which one transaction at a time costs **~150–225 seconds in one tick**; the same 500 as one batched
    commit
    costs what the existing cohort path already demonstrates — **246–383 ms for a million identities in one
    commit** — and a hundred births commit in 16–42 ms at a hundred thousand identities. The tick budget is 50 ms. So the trigger ADR-0038 recorded has fired, and it fired at the
    smallest scale at which the rule is believable. **The batched birth commit is therefore a
    prerequisite slice of its own** — the roadmap's `A4.3`, after `A4.2`'s name source — specified here so
    implementation does not guess: it is the canonical birth transaction extended, never a second path
    beside it. Validate every proposal with the birth transaction's own conditions before any write, then
    commit the accepted subset in **one** commit — identities, household memberships, each affected
    settlement's count and **one `PersonBorn` fact per child** — reporting a committed-or-refused outcome
    per proposal exactly as A3 does. All-or-none per child; one commit per window; no count moved without
    its identity.

11. **Naming is a missing authorization, not a detail, and this R&D will not fill it in code.** The
    canonical birth transaction requires a name, the core has no name source, names are persisted and there
    is no rename operation, and naming *policy* is explicitly **not authorized** in Campaign A, in Campaign
    B and in [Roadmap II §11](../ROADMAP-II.md#11-not-authorized-by-roadmap-ii-absent-evidence). The
    operator commands supply names and invent only a numeric suffix over one. A simulation rule that
    created a person would therefore have to invent a naming law, or fabricate a culturally meaningful name
    — and a placeholder technical identity is not automatically a human name either, so it cannot simply be
    assumed. **The recommendation is a narrow, explicitly authorized prerequisite slice** — the roadmap's
    `A4.2`, which A6 needs for the same reason: a model-owned
    *provision* mechanism whose product is a valid model name — deterministic, replay-stable, unique,
    derived only from identity the model has already allocated, explicitly documented as a label rather than
    a cultural claim, and replaceable when a language-and-naming slice exists. Its accepted cost is that
    names already written stay written. **Until that decision is taken, no fertility policy may be
    written**, and this record does not create one.

12. **Nothing is persisted and no subsystem is registered by this R&D.** No fertility state, no cooldown,
    no candidate index, no last-birth field, no conception record, no schema change, no migration, no
    subsystem, and no production code. The two harnesses this record rests on are committed measurements
    and nothing else.

13. **Discovery is one ordered pass over the people, and the index is not earned.** Measured at a million
    identities, in two runs: the plain ordered pass 36.5–77.1 ms, the same pass with the spacing
    aggregation 58.7–71.1 ms and
    +9.3 MiB, the household-first traversal 37.6–84.7 ms — **never cheaper, and it finds only 8,334 of the
    25,002 pairs**, because sharing a household is an extra condition. So the recommended shape is a single pass
    that produces an ordered candidate list in creation order and a lookup-only map keyed by the pair; the
    map is never iterated for an outcome, so hash order cannot reach one. This is also the answer to A3's
    open cohort question: A4 needs **no** cohort abstraction, no `settlement → person` index and no
    life-stage bucket — it needs the ordered people it is already allowed to read, and its cost is the
    population it walks rather than the few subjects it is about. Reconsidering that needs one of two
    things, both recorded: a rule that needs several such passes per window, or a measured bottleneck at the
    era's target scale on a pass whose candidate fraction has collapsed.

## Consequences

- **The next slice is a prerequisite, not a policy.** The evidence earns three, in this order: a
  name-provision decision (point 11, the roadmap's `A4.2`, shared with A6), the batched birth commit
  (point 10, `A4.3`), and only then fertility policy V1 (points 1–9, `A4.4`). Fertility policy is genuinely blocked behind the first of
  them, and a slice that starts from policy will have to invent a naming law to write a line of it.
- **A4's live value depends on A6 more than the roadmap's slice order suggests.** In the development world
  176 of 177 identities have no birth time, so V1 finds **zero** candidates there and would birth nobody;
  a dated, paired population can only be produced by births and spouse links, and there is no operation
  that gives an existing person a birth time. That is A6's subject, and this R&D recommends the era
  reconsider whether a founding slice moves ahead of fertility policy rather than pretending the live-world
  check would show something.
- **What the falsification pass found, and what it changed.** Guessing a sex from a name, a parent slot or a
  spouse position — rejected in point 3 and forbidden in the record. A pair producing two births in one
  window — impossible, because only the canonical endpoint proposes and the loop visits a pair once.
  Traversal order reaching a draw — impossible, the draw is addressed by the pair. A restart at a boundary
  producing a second opportunity — impossible by `restoreTick` and harmless by spacing. Scanning a million
  people too often — measured, and bounded by the window. O(*k* × *N*) commits at realistic volume — real,
  measured, and the reason point 10 exists. Persisting state that could be derived — avoided: spacing is
  derived and the child is the memory. Smuggling B or C in — avoided: no pairing is formed and no scarcity
  is read. `ADULT` as fertile — avoided: A4 reads an age and owns its own constant. Unknown age becoming an
  invented age — avoided: an unknown birth is never a candidate. Naming fabricating culture — avoided by
  refusing to write it (point 11). Pregnancy as an unacknowledged instantaneous birth — avoided: the record
  says V1 has no pregnancy, and that a successful draw is a birth dated at the commit's tick, which is the
  only tick a birth can be dated at because a proposal carries no birth time ([ADR-0038](0038-demographic-seam.md)).
  A birth bypassing the canonical transaction — impossible: the rule proposes and `WorldSimulation`
  commits.
- **One artifact is deliberately accepted.** Every birth in a window carries the same birth tick, so all
  the children of one window share an age. Nothing in the model can observe it — ages are derived, the
  stage is coarse and there is no calendar — and buying it away would mean letting a proposal choose its own
  birth time, which is the decision A3 explicitly refused.
- **What stays undecided, on purpose.** Age-specific fertility, a scarcity or household modifier, pregnancy
  and its duration, a reproductive role and the ontology that would carry it, pairing eligibility,
  migration, and everything about how a world begins: each is a slice with a caller, and none is smuggled
  into V1 by a plausible-looking constant.
