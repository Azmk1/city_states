# ADR-0040: A person's reproductive biology is one honestly-unknown stored fact, and whether two people can conceive is fertility's rule

Date: 2026-09-28
Status: accepted (Roadmap II / Campaign A / A4.2; the ontology is decided, and **implemented** by A4.3 —
see [A4.3 as built](#a43-as-built)). **No generation and no fertility policy exist**, and nothing below is
restated or revised by that implementation.

## Context

ADR-0039 answered Roadmap II's standing question — "whether the model needs a biological distinction it does
not currently have" — with **no, not for that contract**. A birth is an event of a pair, Fertility V1 models no
gestation, has no maternal state and no maternal consequence, and a binary field invented for a slice that models
none of those would be an ontology decision nobody had earned. It wrote the cost of that answer down rather than
leaving it implied: V1 cannot distinguish a pair that could not biologically reproduce, cannot say who gestated,
and has no maternal identity.

That reasoning is sound about *V1*, and the challenge this slice records is about something V1's reasoning was
not about. **Deferring an ontology decision because today's slice does not read it is not a reason, and the
deferral is not free.** The `Person` record is a Roadmap I frozen surface
([ADR-0015](0015-kinship.md), [ADR-0016](0016-temporal-identity.md), [ADR-0020](0020-occupation.md)), so the
question is not "should fertility have a sex field" but "is the smallest durable human ontology the project
wants to keep able to say a natural birth was biologically coherent, without already containing the answer".
For a grounded human-life simulator, a person with no recorded reproductive biology is a person the model can
create a child with and cannot afterwards describe, and that is a truthfulness defect in the *world model*, not
a missing feature in a rule.

The repository had already predicted this exact moment. `ROADMAP.md` §15 lists, as a thing that would falsify
Roadmap I: "**A real demographic caller that needs detail on a cohort member** — an age, a sex, a household —
would change the draft's shape and reopen E3". A1 answered the *age* half by deriving age from a stored birth
tick rather than storing it. A4.1 is the caller for the *sex* half, and this is the first time that entry has
fired. The reopening is therefore not implied, it is recorded — which is what `ROADMAP.md` §8 requires, on its
fifth ground: "a later subsystem proving the earlier abstraction insufficient — a real caller that the frozen
shape cannot express without contortion."

What the audit found the model can truthfully know today, and what it cannot:

| The model has | The model does not have |
| --- | --- |
| a frozen `Person` record: id, name, settlement, liveness, projection epoch and flag, parents, canonical spouse, birth tick, semantic location, occupation | any **biological sex or reproductive role** on a person |
| a canonical birth transaction that records two parents, a birth time, a membership and one fact, and whose ADR states it records "that two ids are the parents of a third and nothing else" ([ADR-0017](0017-birth-transaction.md)) | any statement of **why** those two — no compatibility rule, and deliberately none |
| parent links whose two slots are in assignment order, so a parent is already *distinguishable from* the other parent even though nothing says which is which | which parent **gestated**; no pregnancy, no duration, no maternal state |
| a whole-population pass available to a rule ([ADR-0039](0039-fertility-v1.md)) and a candidate shape that reads two people at a time | any **pair-level** biological record, and no need for one |

Two further facts shaped the answer and are easy to miss. First, **the child's own history record would carry the
answer for free**: `PersonBorn` snapshots the whole newborn `Person`, so a new person field reaches history with no
new fact type and no new cost. Second, **`Person` already stores two `Optional` fields** — `birthAt` and
`canonicalSpouse` — and `birthAt` is the field whose whole lesson is that **absence is not a default**: a person
whose birth time the file cannot say has an unknown birth *permanently*, because "the world's start, a settlement's
founding and the person's creation tick" would all be inventions. The same reading is available here, and nothing
else is.

## Decision

**Reproductive biology becomes canonical `Person` truth: one `Optional<BiologicalSex>` whose absence means
unknown, over a three-value vocabulary. Whether two specific people could naturally conceive is a predicate
fertility owns, and the canonical birth transaction records parentage without judging it.**

1. **Direction A — a per-person classification stored on `Person` — over B, C and D.** The four directions
   were compared on every axis the slice was asked to consider; the reasoning that decided it is points 2–6.

2. **Direction B (a stored fertility-specific capability) is rejected, and the reason is the repository's own:
   derived truth must not be duplicated as stored truth.** A capability such as "may conceive" is not a biological
   fact about a person — it is that person's biology *combined with* an age, a health state and a policy window, all
   of which move. A stored capability is therefore a second copy of a derived value that can silently disagree with
   its inputs, which is the class of defect `AGENTS.md` names when it forbids a second value competing to say the
   same thing (the same reasoning `Occupation` records about not duplicating a settlement id). It is also the shape
   that cannot answer the question a pregnancy slice will ask, and the shape that cannot represent a person whose
   reproductive development is not the typical one — it collapses variation into a yes or a no. And it would place
   Campaign A *fertility vocabulary* inside the person record, where Campaign B's pairing, Campaign C's health and
   a later culture slice would each either misuse it or need a second field beside it.

3. **Direction C (keep `Person` sexless and model compatibility elsewhere) is rejected because it saves nothing
   and costs a migration.** A pair-level or fertility-level compatibility record does not answer the question a
   pregnancy slice asks — *which person gestates* is a property of a person, and if the model's only home for
   reproductive biology is a relation, then pregnancy has to attach its subject somewhere that is not the people
   it is about. Deferring also does not avoid the schema change; it only moves it. Whenever it happens, the
   migration's only truthful reading of every legacy person is unknown, so the cost is identical and arrives with
   the extra handicap of a world that has meanwhile been founded, paired and aged. And the compatibility record
   itself would be the *second* copy of a relation `ADR-0015` deliberately stores once.

4. **A pair-level record is also a second copy of a pair that already exists.** The canonical spouse link is one
   link on the lower id, and the A4.1 candidate is identified by that id. A reproductive record keyed on the same
   pair would be exactly the duplicate `ADR-0015` rejected for kinship — a second fact that can disagree with the
   first after a re-pairing, which `ADR-0015` deliberately has no operation for. Two people's biology is two person
   facts; what a *pair* has is a derived reading of them, and the reading is where the policy belongs.

5. **The vocabulary is three values — `MALE`, `FEMALE`, `INTERSEX` — and not a binary and not a boolean.** A
   binary cannot represent a person whose reproductive development is not the typical one, so a binary has to
   record such a person as one of the other two or as unknown, and both are false: the model would be asserting
   something it does not know. The question this slice was asked is not "how much biology do we model" but "would
   today's representation trap us later", and a closed enum persisted as a string admits a third value later
   without touching a single stored record — the same one-line-plus-a-schema-decision cost `OccupationKind`
   documents for itself. Choosing the vocabulary *now* while no slice can produce an atypical newborn costs one
   constant and buys two things: the pair question is answerable without a lie for any person, and a world founded
   later is not born into a vocabulary that has to be widened underneath it. What is deliberately **not** here:
   chromosomes, karyotypes, hormones, genital anatomy, genotype, inheritance of anything, and any medical coding.
   Three developmental classes are a classification, not medicine. **No rule may produce the third value until a
   slice decides its frequency**, and that slice is not this one.

6. **Unknown is the absence of the field, exactly as it is for a birth tick.** `Optional<BiologicalSex>` rather
   than a value named `UNKNOWN`, because the two existing optional person fields set the convention and because
   the difference between "this schema predates the field" and "this person's biology is unknown" is already
   recorded by the schema version. The consequences are the ones `ADR-0016` states and they bind here: unknown is
   **structurally distinct from every value**, it is never a default, it is never filled in later, and it is never
   inferred from a name, a parent slot, a spouse position, a household role, an occupation, a settlement, a
   creation order or the clock. **Unknown > fabricated** is the whole of the rule.

7. **Nothing may be read off it as a social fact.** This is biological classification and it is not gender, not a
   social role, not a legal status, not a legal majority, and not a claim about any individual. No slice may derive
   a social or legal attribute from it, and no future slice may use it as a shortcut to anything a person *is* in
   a society. This is the same separation `ADR-0037` draws for a life stage, stated for the same reason: a
   descriptive biological fact that quietly becomes a permission is how a model acquires a policy it never
   decided.

8. **Reproductive compatibility belongs to fertility policy, and the canonical birth transaction must not enforce
   it.** The birth transaction is a low-level identity transaction with four kinds of caller — a natural
   conception, a founding population, operator and debug tooling, and imported historical state — and only the
   first of them has a notion of biological compatibility. If the transaction required it, the other three would
   become unexpressible and a Campaign A policy would be written into a frozen Roadmap I decision that explicitly
   refused to have one ("A birth that quietly required a marriage, a shared home or a shared settlement would be
   smuggling in a family rule nobody decided", [ADR-0017](0017-birth-transaction.md)). So the two concepts stay
   separate and are named separately:
   - **"these two people could biologically conceive under Fertility V1"** — a *policy predicate* over two
     persons' biology, two ages and whatever a later decision adds. It belongs to the slice that writes fertility.
   - **"these are the two recorded parents of this person"** — the transaction's claim, and all it claims.

   The consequence is recorded so that a future reader does not "fix" it: a world will be able to hold a child
   whose two recorded parents are not a pair fertility would have chosen — from a founding population, an import,
   or a debug command — and that record is **correct under the transaction and is not a bug**. The rule that
   fertility never proposes such a birth is the policy's own invariant, and the two are not the same invariant.

9. **A newborn receives its value as an argument the caller states, and the transaction records what it cannot
   know.** The birth time is the transaction's tick because the clock is the one thing it does know
   ([ADR-0017](0017-birth-transaction.md) point 2); reproductive biology is not derivable from the clock, so it
   comes from the caller, and the call must state it — as a present value or as a deliberate unknown, which is what
   a founding or an import needs. It is emphatically **not** drawn inside the transaction: a low-level identity
   operation that draws is an operation whose atomicity now depends on a policy decision, and a refused birth
   would have consumed a draw. It is **not** derived from the parents either, which would be genetics, would make
   the child's value a derived fact, and would silently encode a claim that some pairs cannot have a child at all.
   The *distribution* over the vocabulary is a policy decision and this slice makes none: no frequency, no draw,
   no stream, no `SimulationRandom` call, nothing implemented. When that decision is taken it will use A3's
   addressed draw, so it will be a pure function of the persisted seed, one stream constant, the commit tick and
   a **pre-birth address** — independent of traversal order, loadedness, name and any mutable RNG state.
   *Amended by A4.3, 2026-09-28:* this paragraph originally named **the newborn's own id** as that address,
   which is not a possible one — the id does not exist until the transaction allocates it, and a refused
   birth allocates none, so a draw addressed by it would make the number depend on whether a proposal
   succeeded. A4.3 found that in the API and fixed the record: the address is **the canonical pair id, the
   window's boundary tick, and the pair's birth ordinal within that window** — three inputs that all exist
   before the transaction is called. The rest of this point stands unchanged. See
   [A4.3 as built](#a43-as-built).

10. **The field is immutable, and that is stated so a later slice does not add a setter by drift.** No operation
    revises a person's biology, exactly as none revises a birth tick, a name or a parent link. A recorded value
    that is wrong is wrong in the file, and the repair for that is a decision with a caller, not a mutable field
    that lets two answers exist.

11. **Pregnancy later needs no replacement of this ontology, but it may not *derive* from it.** A pregnancy has
    one gestating person, so it must **store that person's id** rather than infer it from the stored biology of a
    parent — inference would couple a person's biological fact to a later transition, and the two can come apart
    the moment any correction to either is ever needed. Storing it also means the two parents' slots keep meaning
    exactly what they mean today, so **no parent identity is redefined** and no person record is rewritten. A
    pregnancy slice will need a duration, an interruption rule, save/restart behaviour and health coupling; none of
    that is a reason to hold this field back, and all of it is a reason to be explicit that the *subject* of a
    pregnancy is recorded rather than computed.

12. **This is a reopening of a frozen surface, and it is recorded as one.** `Person` is Roadmap I's
    ([`ROADMAP.md` §8](../ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) is the rule, and §15
    named this caller in advance). The grounds are §8's fifth — a real caller the frozen shape cannot express — and
    §8 requires that a reopening be recorded rather than implied. What it does **not** claim: it is not a
    scalability failure and it is not a persistence failure, and the measurement below shows it is not close to
    being either.

13. **The cost is measured, and it is small — but not free, and the shape of the field is worth 3× the field.**
    `MeasureReproductiveIdentityCostTest` prices the attribute by reproducing `Person`'s component list exactly and
    varying only the one component ([PERFORMANCE.md](../PERFORMANCE.md#measured-one-persistent-reproductive-attribute-on-person)). Retained
    heap, at 10,000 / 100,000 / 1,000,000 identities: a **bare reference adds 7.6–8.7 B per identity** and a
    **stored `Optional` whose value is present adds 23.4–24.7 B**, because `Optional` is a class and a present
    value is a second object for every person. At a million that is **+8.3 MiB** or **+23.6 MiB** against the
    1,271 MiB prepared candidate and the ≈420 B per identity ADR-0030 records — so **1.9% or 5.7% of per-identity
    storage, 0.7% or 1.9% of the candidate at the target scale.** The `Optional` shape is recommended anyway:
    it matches the two optional fields already in the record, it makes the unknown reading the same one the model
    already has, and 15 MiB out of 1,271 MiB is not worth introducing the first nullable component in a frozen
    record. The alternative is recorded with its number so that a later decision can revisit it rather than
    rediscover it. **ADR-0030's sparse-storage trigger does not fire**: that trigger is sparse *detail* becoming
    necessary, and a field every person carries is the opposite of sparse — which is also why this does not make
    `ROADMAP-II.md` §10's "the representation is deliberately unchanged" cell true any more, and that cell is
    corrected in this change rather than left to be read as a claim about the current record. The on-disk cost is
    **not** measured: the file is written compressed, so the uncompressed arithmetic (a 3-character key plus a 5-to-
    11-character value per person) is not the figure that reaches a disk, and a guess is recorded as a guess.

14. **Nothing is implemented by this record — as of A4.2.** No production field, no `BiologicalSex` type, no
    codec, no schema bump, no migration, no transaction change, no operator line, no test that asserts
    behaviour, and no fertility policy. The one artefact is a committed measurement harness. A4.3 implemented
    every item on that list except the fertility policy, which was never this record's to implement; what it
    built, and the one correction it had to make above, are in [A4.3 as built](#a43-as-built).

## Consequences

- **The ontology gap is closed and the policy gap is not.** After this decision the model can state, truthfully
  and for every person, either a recorded reproductive class or the fact that it does not know one — so the
  question "can these two conceive" stops being unanswerable and becomes a rule somebody is entitled to write. The
  rule itself is A4.6's, and until A4.6 exists **Fertility V1 can still create a natural child from a pair its own
  eligibility would have refused**, because eligibility has the facts and no predicate. That is the honest state of
  the work, and it is the state A4.1's contract was already in.
- **The A4.1 candidate contract gains one condition and keeps its shape.** The candidate was "a canonical pair,
  both alive, both with a known birth inside A4's own 16-to-45 window, both in the same household, no child inside
  730 days". It becomes that **plus** a condition over the two stored biological values — and the condition's
  content belongs to A4.6, not here. Everything else survives unchanged: the candidate is still the pair and not
  the person or the household, the cadence is still 30 days, the draw is still one addressed value per pair per
  window, spacing is still derived from the children, and there is still no cohort abstraction and no index.
  **ADR-0039's point 3 limitation is superseded in exactly one respect** — the sentence "V1 cannot distinguish a
  pair that could not biologically reproduce" — and stands in every other respect, including its decision that the
  *rule* is not A4.2's to write.
- **The falsification pass, and what it changed.** Can fertility create a natural child from incompatible
  parents — the facts exist now and the predicate is deliberately not written here, recorded above rather than
  glossed. Did sex become inferred from a name, a parent slot or a spouse position — forbidden four times over, in
  the enum's own documentation, in the unknown rule, in the immutability rule and here. Did `UNKNOWN` get silently
  converted to a value — it is an absence, and a migration may only stamp the version. Did biology become a social
  flag — point 7. Would pregnancy require replacing the ontology — point 11, with the gestational parent stored
  rather than derived. Would an atypical development become impossible without a destructive migration — no, it is
  a constant from the first schema, and the harness asserts the whole vocabulary is reachable and shared. Did the
  low-level transaction absorb fertility policy — point 8, and the transaction's own ADR is unchanged. Does
  save/restart change the value — it is a persisted string with a closed vocabulary and an unknown name is a decode
  failure, exactly as `OccupationKind`. Does generation depend on traversal order, name or loadedness — nothing is
  generated, and point 9 states the address the generator will use. Did this add medical state A4 does not need —
  three developmental classes and nothing else. Was the blocker used as an excuse to redesign `Person` storage — the
  measurement is the opposite: the shape is unchanged and one field is added, because the harness measured that
  changing the shape would cost far more than the decision.
- **The cost that is paid immediately, and it is call-site churn.** Making the birth transaction take a stated
  value is the honest design and it is not free: every existing call site — `BirthTest`, `DemographicSeamTest`,
  `SimulationCommandsTest`, the batch harnesses, the two gametests, `SimulationCommands` — has to *say* what the
  newborn's biology is, and `createPerson` and `person cohort` need an operator-supplied argument with unknown as
  its default so the developer path keeps inventing nothing. That churn is recorded here as a cost of the decision
  rather than discovered later as an argument against it. A `PersonBorn` fact carries the newborn's value for free
  because it already snapshots the whole record.
- **A6 is unaffected, and should stay where it is.** A6's subject is how a world begins with people, and a
  founding population that states its members' biology is a *smaller* problem than one that has to retrofit it.
  The reason A4.1 gave for not moving A6 earlier — the development world's 177 identities of which 176 have no
  birth time — is unaffected by this decision, and synthetic truthful fixtures remain acceptable for A4
  verification. What this changes is only that A6 will have a field to fill, not that A6 must move.
- **What stays undecided, on purpose.** The compatibility rule itself; any frequency, distribution or draw; whether
  pregnancy is modelled and when; anything about gender, culture, language, health or mortality; and whether a
  person's biology is ever revisable. Each is a slice with a caller, and none is smuggled in by a plausible-looking
  constant.

## A4.3 as built

The decision above is implemented exactly as written, and nothing below revises it. What a
**research** record is not, this section is: it says what the code now does, so a reader does not have to
infer it. The one place the code could not follow the record is [point 9](#decision)'s address, and the
correction is marked there.

| | |
| --- | --- |
| **The value** | `BiologicalSex` — `MALE`, `FEMALE`, `INTERSEX`, persisted as `male`, `female`, `intersex`. `byPersistedId` throws on a name it does not know, so a file carrying one is unreadable rather than read as something else. There is no `UNKNOWN` constant and no capability method: no `canPregnant()`, no `canFertilize()`, no `isFertile()` |
| **The field** | `Person`'s twelfth component, `Optional<BiologicalSex> biologicalSex`. Absence is unknown. It is immutable — no setter, no mutator revises it — and every existing mutator (`die`, `beginMaterialization`, `endMaterialization`, `withParent`, `withCanonicalSpouse`, `atLocation`, `withOccupation`) carries it through unchanged. An eleventh-argument compatibility constructor builds a schema-20 person as unknown, so nothing had to invent a value to keep compiling |
| **Persistence** | schema **21**; `people[].sex`, an `optionalFieldOf` over a named-enum codec. A file without the field decodes to unknown; a file with an unrecognised name fails to decode. The 20 → 21 step is `stampAs(21, data)` and nothing else: it stamps the version, manufactures no value, and derives nothing from the clock or the file's contents |
| **Creation** | every path that asserts a new person now takes the value explicitly: `Persons.create`, `createCohort` (through `PersonDraft`), `createBorn`, `WorldSimulation.createPerson`, `createPeople`, and `birthPerson`. **No overload picks a value and no default exists** — a caller that has nothing to say passes `Optional.empty()`, and that is a statement, not a fallback |
| **The seam** | `DemographicTransition.Birth` carries the stated value, because A3's four-field vocabulary could not express the decision its own transaction now requires. This is the one change to another record's contract and it is recorded in the [index's supersession table](README.md#who-superseded-whom) |
| **The operator surface** | `person create <name> <settlement> <sex>`, `person cohort <name> <settlement> <count> <sex>` and `person birth <name> <sex> <firstParent> <secondParent> <household>`, where `<sex>` is one of `male`, `female`, `intersex` or the explicit keyword `unknown`. A missing or misspelled argument is a parse error, not a guess. `person info` prints `biological sex: male` or `biological sex: unknown` — never "gender", and unknown is printed as unknown |
| **History** | `PersonBorn` is unchanged and still has exactly two components: it snapshots the whole newborn `Person`, so the value rides along inside the snapshot that already exists. There is no second copy of the value in the fact, and no historical sex is invented for a fact written before the field existed |
| **The birth transaction** | otherwise untouched, and it still enforces only its own universal parent invariants. **It does not judge a parent pair by their biological classification** — two `FEMALE` parents and a `MALE` newborn commit, because founding, import and tooling call the same transaction and only one of those four callers has a notion of compatibility. A refused birth consumes no id, no assignment, no fact, no membership and no count |
| **The addressing for A4.6** | fixed at (canonical pair id, window boundary tick, pair's birth ordinal within that window), drawn through `SimulationContext.demography().draw(...)` and passed into `birthPerson`. The newborn's prospective `PersonId` is deliberately **not** the address, and **no id-reservation mechanism was added** to make it one — the transaction allocates ids and a refusal allocates none, so an id-addressed draw would make the number depend on the proposal's fate |

**What it did not do.** No frequency, no distribution, no draw, no stream, no `SimulationRandom` call and no
registered policy. No capability, no gender, no social or legal reading, in either direction. No
compatibility predicate. No pregnancy, no genetics, no naming, no batch commit, no health, no Campaign B
behaviour. `INTERSEX` is not a fertility class and nothing reads one off it. `:simulation` remains
Minecraft-free.

**The evidence.** 916 tests, zero failures, `checkNoMinecraftReferences` green; the new
`ReproductiveIdentityTest` plus migration and codec cases; and a real dedicated server that loaded a
schema-20 world, reported **all 177 existing persons as `biological sex: unknown`** with **no population
correction and no new history**, was given deliberate known and unknown fixtures, saved as schema 21 and
restarted into the same values with **no second upgrade line**. The memory figures in point 13 were
measured before the field existed and are re-confirmed against the built record; ADR-0030's sparse-storage
trigger still does not fire.

**The cost of the decision, paid in the place the record predicted it.** 302 call sites across 34 test,
gametest and harness files had to *say* what biology each person has rather than inherit a default, and
the operator's three creation commands grew a required argument. That is the churn [Consequences](#consequences)
recorded in advance, and it is the price of a caller that may not be able to say so.
