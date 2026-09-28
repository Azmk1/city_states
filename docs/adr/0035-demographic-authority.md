# 0035 — Demographic authority: the identities are the population

Status: accepted — **implemented** by E4.2 (2026-09-27) and **complete** as of E4.3 (2026-09-27). The
decision and its contract are unchanged below; what the implementation did with them is recorded in
[E4.2 as built](#e42-as-built) and [E4.3 as built](#e43-as-built).

This is Roadmap I / Campaign E, slice **E4.1**. It decides which of two statements about who is present
is authoritative, and it writes the implementation contract for the transition that follows. It changes
no production behaviour, no schema, no command and no test that the model already had.

## Why this exists

The model carries two statements about who is present and has never had to say which one is true. This
is the inventory as E4.1 found it, kept as written; what became of the first statement is
[E4.2](#e42-as-built) and [E4.3](#e43-as-built).

- `Settlement.population` — a `long` on the settlement record, moved by `PopulationSubsystem` one person
  per simulated day towards subsistence capacity;
- the persistent `Person` records — the identities that households, occupations, kinship, food demand,
  routines and projection actually use.

[ADR-0029](0029-demographic-coverage.md) made their disagreement visible, signed and unreconciled.
[ADR-0030](0030-identity-scale-and-demographic-authority.md) measured what an identity costs and
recommended universal persistent identity on three conditions. [ADR-0034](0034-cohort-identity-creation.md)
built condition 1's mechanism. What was never done is the decision itself: what is `Settlement.population`
*for*, and what happens to a live world whose two counts differ by a hundred people or more?

## What the audit found

Every production reader and writer of `Settlement.population`, by call site rather than by name.

**Writers — six, of which exactly one is an ongoing rule.**

| Site | What it does |
| --- | --- |
| `Settlement`'s canonical constructor | validates non-negative; the value arrives from the codec on load |
| `Settlement(id, name, foundedAt, location)` | founding: `INITIAL_POPULATION` = 100 |
| `Settlements.create` | founds through that constructor; the only other allocation site |
| `Settlement.withPopulation` | package-private replacement, reachable only from `Settlements` |
| `Settlements.applyDailyPopulationStep` | **the only ongoing writer**: ±1 per settlement per simulated day towards capacity |
| `SimulationDataCodec` | writes it always, tolerates it absent (schema < 4) and reads absence as `INITIAL_POPULATION` |

**Readers — four.**

| Site | What it does |
| --- | --- |
| `Settlements.nextPopulation` | the daily step comparing the count with capacity |
| `WorldSimulation.demographicCoverageOf` → `DemographicCoverage.derive` | reports it as `aggregatePopulation` and subtracts the living identities from it |
| `SimulationCommands` | display only: settlement list, settlement detail, status, the coverage block |
| the codec | round-trip |

**Non-readers — which is the finding.** The daily harvest reads laborers and `subsistenceCapacity`.
Household consumption reads the households' own member lists. Allocation, food-security memory, shortage
episodes and the settlement food-stress view read households and food. The work routine reads people and
buildings. Occupation, kinship, birth, death, projection and coverage's household buckets read people.
`WorldPosition` and the ledger read neither. **No production rule that decides an outcome reads
`Settlement.population` except the rule that moves it**, and that is pinned by test: two worlds with
identical identities and aggregates 194 apart produce identical harvests, demand, allocation, food
security, food-stress counts, labor and coverage buckets, and differ only in the number itself
(`SettlementPopulationAuthorityTest`).

Also pinned there: founding initializes it, the daily step moves it, and **creating an identity, a
household, a membership, a birth, a logical death and a resource movement each move it by zero**.

**Persistence depends on it only as a field.** No migration invents one
([ADR-0007](0007-population.md)); absence reads as the founding baseline, and `SimulationDataCodec`
neither validates it against the identities nor could — the codec's only cross-collection checks are
referential (a person's settlement must exist, a building's must exist, a household's members must share
a settlement).

**No test asserts it is demographic truth.** The tests around it assert its *dynamics* — the step
towards capacity, the bounds, the equilibrium — and `SettlementPopulationAuthorityTest` asserts the
absence of a relationship to identities.

**A mismatch cannot currently alter a gameplay outcome.** It changes one number that one rule reads,
plus three displays.

## The conservation cases

| Case | Aggregate | Living identities | Today | Under the decision |
| --- | ---: | ---: | --- | --- |
| Exact agreement | 100 | 100 | Nothing to see | The count is already right; nothing happens |
| Aggregate greater | 198 | 34 (+164) | Live in the dev world ([TESTING.md](../TESTING.md#cohort-identity-creation-on-a-real-server-2026-09-27)) | The count is stale. It is **recomputed**, and **no identity is created for the 164** |
| Persons greater | 100 | 120 (−20) | Reported as a negative gap, never clamped | The identities win. The count is recomputed upward; **no identity is deleted** |
| Dead identities | any | living excluded | `livingPersonRecords` excludes them, the aggregate never hears about them | Unchanged: the dead are retained identity and never living population, on either side |
| Person names a missing settlement | — | — | **Load refuses** (`SimulationData`'s referential validation) | Unchanged: a referential defect is not a demographic one, and the transition inherits the refusal rather than guessing |

## The distinction that decides the positive gap

> Is creating a persistent identity for a human the aggregate already asserts to exist legitimate, or is
> it fabrication?

**It is fabrication, and the code is the evidence.** `Settlement.population` is a primitive `long`. There
is no type, no id space, no name, no record, no fact and no query anywhere in the model that can refer to
one of those 164 humans. `WorldHistory` stores a person snapshot per recorded event, so an aggregate
movement records nothing at all. The model has never been able to say *which* people it was claiming —
past "there are 198 of them, and this number went up by one at noon".

So a cohort created to close that gap would be inventing 164 humans, each with an unknown birth, an
inferred settlement and no history, *from an arithmetic disagreement*. That is precisely the act
[ADR-0034](0034-cohort-identity-creation.md) forbids for its own mechanism and
[ADR-0006](0006-world-history.md) forbids for history — even though the created record would carry
nothing false, because the record itself would be the invention. **Unknown is better than fabricated:
the honest answer is that there were 34 people, and the 198 was a stale count of a number that never had
a referent.** The count is corrected; the humans are not manufactured.

Deliberate cohort creation by an operator is a different act with a different justification: a human is
asserting that people exist and choosing to represent them. It is not a reconciliation, it does not claim
to be one, and it must not be used as one.

Note also what correcting the count does **not** do: it does not change how many people are alive, because
under the decision the identities were always the population and the count was always derived. What
changes is that a stale derived value stopped being believed. `citystates info` already prints both
numbers side by side, because [ADR-0029](0029-demographic-coverage.md) refused to hide them.

## The models, and what each costs

### Model A — Persons authoritative

Every living human is a persistent `Person`; the settlement's count is derived from living identities, or
maintained only as a validated compatibility projection of them.

- **For.** One truth, so no conservation law to keep and no second ontology to define. Genealogy,
  kinship, households, labor, food demand and the food-stress view already read identities, so the *model
  already behaves this way*; A makes the count agree with the behaviour instead of the reverse. Nothing
  in the codebase has to be rewritten to read identities, because everything except the count's own step
  already does. The identity a person has never changes because the model learned more about them.
- **Against.** The aggregate's placeholder growth rule cannot survive it as written (below), so a world
  with nobody playing stops growing until a real demographic operation exists. Memory and save size stay
  linear in every human who ever lived, which [ADR-0030](0030-identity-scale-and-demographic-authority.md)
  measured at ~420 B per identity and showed to be mostly representation.
- **The cost it does not carry.** A transition at load, once, plus one invariant to keep afterwards.

### Model B — the aggregate authoritative

`Settlement.population` stays canonical; Persons represent a subset of humans.

- **For.** Nothing changes today; a settlement can hold a population no record has ever described.
- **Against.** It is [ADR-0030](0030-identity-scale-and-demographic-authority.md)'s Direction B, and that
  note's argument is not addressed by any evidence found since: unrepresented humans need a definition
  (id, settlement, age, food demand?), a promotion rule that must not invent a past, a conservation law
  between two representations, and a rule for which side a birth, a death and a migration land on. A war
  casualty becomes the first fact the file cannot attribute. And it makes the count authoritative over
  behaviour that ignores it: a settlement with 198 claimed people would feed, house and employ 34.
- **What the audit adds.** Under B the aggregate is a claim about 164 specific men, women and children
  and the model cannot name one of them, so B's population is a number the model asserts and cannot
  express. That is a *worse* place to stand than A, not a safer one.

### Model C — an explicit hybrid with different semantics

Both canonical, with the aggregate meaning something Persons do not, e.g. "the settlement's claimed
population including people nobody has recorded".

- **Against.** This *is* B with better vocabulary. The only coherent version of C is the one
  [ADR-0030](0030-identity-scale-and-demographic-authority.md) already named as "Direction A with a sparse
  detail tier" — one ontology, two levels of detail — which is A, not a third authority. A genuine third
  authority would reintroduce exactly the divergence the task exists to resolve, and it is not adopted to
  avoid making a decision.

## Recommendation: Model A

**The living persistent identities are the population. `Settlement.population` becomes a derived count —
a compatibility projection of them — and stops being an input.**

It is chosen over B and C on the audit rather than on taste: every outcome-deciding rule in the model
already reads identities and none reads the aggregate, so A makes the recorded number tell the truth about
behaviour that already exists, while B and C require a second ontology the code cannot express and a
promotion rule that would have to invent history to work. It also satisfies the era's exit criterion 1 —
"one authoritative human-population model exists" — by construction rather than by convention.

Two consequences are accepted rather than hidden:

1. **`PopulationSubsystem`'s ±1 step becomes incoherent and must be dealt with** (E4.3). Under A it moves
   a derived count with no backing identity change, which is the one remaining way the two can diverge.
   It is either retired — an unattended world's population is exactly its identities, and nothing invents
   people — or replaced by an explicit operation that *creates* identities and records what it knows. Not
   decided here; both need their own evidence, and the second is close to the fertility policy
   [§11 of the roadmap](../ROADMAP.md#11-what-roadmap-i-does-not-authorize) does not authorize.
   *(E4.3 decided it: retired, for the reason the audit gives. See [E4.3 as built](#e43-as-built).)*
2. **A live world's count will visibly change at the transition** and its settlements will stop growing on
   their own. Both must be reported, not silent.

## The legacy-world transition (designed, not implemented)

Constraints from [AGENTS.md](../../AGENTS.md) and the era's laws shape this more than the code does.

- **No schema change, and no migration invents or derives a value.** A migration "stamps the version and
  carries the payload forward; it never manufactures data, and it never derives a value from the file's
  contents". Recomputing the count from the identities in the same file is *exactly* a value derived from
  the file's contents, so **the transition may not be hidden in a migration step.** It happens in the
  model's ordinary load path, where a derived value being recomputed is not an invention but the
  definition of a derived value.
- **Every existing identity is preserved.** No `Person` is created, deleted or modified by the transition.
  It changes one number per disagreeing settlement and nothing else.
- **No births, no deaths, no rewriting of facts.** The transition writes no history fact. Ordinary state
  changes are not history facts, and this one is less than that — it is a cache refresh.
- **Deterministic.** One pass over the creation-ordered settlement list; one pass over the
  creation-ordered person list counting living identities per settlement id; no hash-map iteration order
  reaching a result, no RNG, no clock, no chunk, no entity. The same file produces the same result on
  every load, on any machine.
- **All-or-nothing, at the logical level.** The pass either completes for every settlement or the load
  fails as it does today (the read-only session that keeps the bad file). A half-recomputed world is
  never adopted.
- **Visible.** Each settlement whose stored value changed is named with both numbers, at load and in the
  operator surface, together with the reason. The change must never be silent.
- **It is idempotent.** A second load of the reloaded world finds the counts already agreeing and reports
  nothing.

**What it may not do, restated as a checklist a reviewer can hold it to:** erase a Person · duplicate a
human (one identity per human, and the transition creates none) · invent a birth or a death · rewrite a
historical fact · change the number of living humans (it changes a stale count *to* that number) · depend
on loaded chunks · depend on Minecraft entities · depend on hash iteration or the clock · leave the world
half-transitioned.

**The transition is also the only reconciliation.** No ongoing automatic reconciliation is designed or
authorized: after it, the count has no writer that decides an outcome — with exactly one exception, and
naming it is the point. `PopulationSubsystem`'s daily step would still move it with no identity behind the
movement, so the transition alone does not close the divergence path; it narrows it to one caller, and
that caller is E4.3 ([Falsification pass](#falsification-pass), item 7).

## Ongoing simulation semantics, under Model A

- **Birth** — unchanged in every respect ([ADR-0017](0017-birth-transaction.md)). One transaction over
  person, parents, household and fact, plus the settlement's count, which is a byproduct of the same
  commit rather than a second mutation. There is never an increment that can succeed while the record
  fails, because there is no separate increment: the count is recomputed from the records the commit
  already holds.
- **Death** — unchanged ([ADR-0018](0018-logical-death.md)). One terminal state, identity retained,
  living counts fall. Physical death and logical death keep their current separation; only logical death
  is demographic.
- **Migration between settlements** — **not expressible today**: `Person.settlementId` is set at
  creation and no operation changes it. When it exists, moving one person is one commit that changes two
  settlements' counts at once, which is precisely the shape that must not be two mutations. Recorded as
  a constraint on that future operation, not built here.
- **Settlement founding** — founding creates no people. The new settlement's count is derived, and for a
  settlement with no identities that is zero, so `INITIAL_POPULATION` stops being an interpretation of
  people: a newly founded settlement reads 0 until identities are created in it, and a legacy save's
  absent-population default reads the same way. Founding is not a demographic act and must not become one.
- **Settlement abandonment** — no operation exists. When one does, it may not delete identities; the
  identities outlive their settlement's activity, and a person whose settlement stopped existing is a
  referential question the load path already refuses to guess at.
- **Household formation** — unchanged; households hold identities and their own counts are already
  derived from member lists, which is the same pattern one level down and a useful precedent.
- **Future fertility, mortality, migration systems** — each must arrive as **one demographic transaction
  per human transition**, which is the invariant this decision makes enforceable: the shape
  `birth → Person created → population incremented separately` is a bug under A by construction, because
  the second step cannot exist.

**Storage versus ontology.** The decision is about identity, not layout. A sparse or packed record, a
columnar identity store or a cheaper `Optional` is a storage evolution that preserves universal identity
and is welcome when a measurement earns it; it is not evidence for Model B, and adopting B because a
million Java objects are bulky would trade a storage problem for an ontology problem — the conclusion
[ADR-0030](0030-identity-scale-and-demographic-authority.md) reached, unchanged.

## Roadmap I's target-scale contract

The era's exit criterion 7 ("no unacceptable server-thread stall **at the era's target scale**") had no
referent, so it could not be evaluated. It has one now. Three numbers, none of them new, all measured on
the recorded environment (Intel i5-10500H, 15.8 GiB, JDK 25, Windows 11) before this document:

| | Value | Basis |
| --- | --- | --- |
| **Capacity target** — persistent identities | **1,000,000** in one world, living and dead together, in a world shaped like the recorded fixture (≈0.84 non-person records per identity: households, buildings, facts) | measured end-to-end by E2, E3, F3 and F4 |
| **Server-thread stall budget** | **≤ 50 ms of server-thread work for one flush**, and **≤ 1% (600 ms) of the 60 s autosave interval** for a whole save's server-thread share | both figures are the already-named triggers in [ADR-0031](0031-persistence-scale.md); this document adopts them rather than inventing a third |
| **Physical embodiment target** | **none declared**; a world with **zero** embodied humans must be correct and complete | exit criteria 8 and 9 are properties of absence; a physical ceiling is a projection policy from the player-interest rule, not a foundation claim |

At the capacity target, measured: restore every collection 457–568 ms · one in-game day 1,450–1,613 ms
(65 µs amortized per tick) · a quiet tick 0.09 µs · one cohort of a million identities 383 / 246 ms in two
runs · capture 3.9–4.5 ms · a flush's server-thread share (capture + handoff) **4.47 ms**, and one
promotion 1.03 ms. **4.47 ms is 9% of the tick budget and 0.7% of the interval**, so the stall criterion
is met at the declared target with roughly an order of magnitude of headroom, and the work that scales
with the world (validate + encode 14.7 s at a million identities, durable write 6.6 s) is off the thread
by construction ([ADR-0033](0033-prepared-monolithic-persistence.md)).

**The one server-thread path that does scale is named rather than hidden.** The synchronous fallback —
taken when a flush finds no fresh generation prepared, and priced at 10,932.9 ms of preparation on the
calling thread plus a 3,715.9 µs rename at a million identities — is a *degraded* path, not the operating
one: it exists so a flush never commits a stale world by accident, and its frequency is reported
(`/citystates status` prints `fallbacks`) rather than assumed to be zero. An implementation at the
capacity target whose fallbacks grow without bound is not meeting the criterion, and that is visible
without a benchmark.

**What the contract does not claim.** Not 1,000,000 *simultaneously physical or pathfinding* humans —
nothing measures that and nothing needs it. Not 1,000,000 identities with unbounded history: the fixture's
record count is part of the target. Not a guarantee on weaker hardware: the figures come from one machine,
one JVM and one fixture, and each bounds the conclusion. Not that the *physical* world at that scale is
cheap — chunk and entity cost is Minecraft's, and projection is demand-driven.

**What the contract exposes.** The prepared candidate's *transient* encoded document is 1,271 MiB at a
million identities (22.5 NBT nodes per identity), so the recorded million-identity prepared runs needed a
6 GB heap even though the world itself retains ~402 MiB. That is not a server-thread stall and does not
block the criterion; it is a real, measured memory cost of the world at its declared target, and it is
F5's input rather than a reason to lower the target.

## Cost shapes, and the one index that is still not earned

Measured rather than reasoned: `MeasurePopulationDerivationCostTest`, over the realistic mixture restored
through the real load path, two runs, and recorded in
[PERFORMANCE.md](../PERFORMANCE.md#deriving-a-settlements-population-two-ways).

| identities | settlements | **grouped** — one walk | **per-settlement** — one walk each | ratio |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 42 | 117 / 89 µs | 1.4 / 2.0 ms | 12–22× |
| 100,000 | 417 | 3.5 / 2.0 ms | 812 / 543 ms | **232–272×** |
| 1,000,000 | 4,167 | **32.1 / 19.7 ms** | ~92 / ~40 s *(extrapolated)* | ~2,000–2,900× |

- **Deriving the count by scanning per settlement** — what the only query that exists today does, applied
to every settlement. At the declared capacity target it is tens of seconds against the grouped shape's
tens of milliseconds, so it stays exactly where it is: an operator command that asks about one settlement.
It is not a rule of any cadence.
- **One grouped pass, at load** — walk the identities once, look up each one's settlement, increment that
  count. 20–32 ns per identity, ~20–32 ms at the target, one position index over *settlements* rather than
  people. **It belongs at load and not in the save path**: added to the flush it would be four to six times
  the 4.47 ms capture and would eat 40–64% of the declared 50 ms budget for a number the flush already
  carries inside the identities it captured.
- **A maintained count, recomputed inside the commits that change identities** — O(affected settlements)
  per commit, no scan at all, and it is where the change belongs once the world is running, because the
  commit is the only thing that knows which identities changed.
- **An incrementally maintained settlement-to-person index** — still not earned, and the measurement above
  is why it is not needed for this. It would need invalidation on every person commit, create, restore and
  membership change to save a query no subsystem makes. The trigger stays as recorded: **a real per-day
  whole-world demographic pass, or a second feature needing the same query.** The transition does not fire
  it: it is one pass at load, not a per-day workload.

## The E4.2 implementation contract

What the transition must satisfy, so the next slice has a specification and not a direction:

1. **No schema change and no migration step.** The stored field keeps its name, its position and its
   meaning as a count; what changes is that it is derived. The file stays byte-compatible and readable by
   an older build. `SimulationData.CURRENT_VERSION` does not move.
2. **The count is never an input.** Nothing decides anything from the stored value; where a value is
   needed, the living identities are counted. The stored field is a projection of them, written so older
   readers and the operator surface keep working.
3. **One ground-truth accessor.** A derived reading of "living identities belonging to this settlement"
   exists on the world model — the grouped pass above, never a per-settlement scan — and the invariant
   `stored == derived` holds for every settlement after every commit, asserted by an invariant test over
   every identity-changing operation (create, cohort, birth, death, relocation, restore). Where the count
   changes, it is recomputed inside the commit that changed the identities, and nowhere else.
4. **The transition runs at load, once, deterministically, all-or-nothing**, exactly as designed above,
   and is logged per changed settlement with both numbers.
5. **Nothing is created, deleted or modified** in the identity, household, building or history
   collections; a test asserts the collections are equal before and after a transition over a mismatched
   world.
6. **Wrong-way cases are specified, not clamped**: a negative stored gap recomputes upward, a positive one
   recomputes downward, and a person naming a missing settlement still refuses the load.
7. **The existing evidence must survive.** `SettlementPopulationAuthorityTest`'s *claim* — no
   outcome-deciding rule reads the aggregate — must still hold afterwards, with the two worlds now
   distinguished by stored-versus-derived state rather than by two stored numbers; and the test should be
   strengthened into a demonstration that both worlds converge on the same derived count.
8. **`PopulationSubsystem`'s fate is E4.3, not smuggled into E4.2.** If E4.2 finds that the transition
   cannot leave a rule that moves a derived count, the step is retired explicitly and named, or E4.3 does
   it — either way by decision, with the behavioural consequence (`a world with nobody playing no longer
   grows`) stated in the checkpoint and in the operator surface.
9. **Diagnostics stay honest.** The coverage view keeps its two numbers and its signed gap after the
   transition, because a derived count can still be *stale* — a world that has not been loaded since a
   change should be able to show it.

## Falsification pass

Seven worlds were constructed against the recommendation, because a model that has not been attacked is
a preference. Six are answered by the design; the seventh is real, and it is what makes E4.3 compulsory
rather than tidy.

1. **Double-counting a human.** Two `Person` records for one person is representable, and under A it is
   now a visible `+2` population where the aggregate would not have noticed. It is not introduced by this
   decision and not fixable by B or C: the model has no notion of two records being one human, under any
   of the three models, and `Persons` refuses duplicate *ids*, not duplicate humans. A makes the claim
   match the records; it does not create the ambiguity.
2. **Losing a human.** The transition corrects a dev world's 198 down to 34. Nothing that exists is lost:
   no id, name, relation, household or fact stops existing, and there was never a record of a 165th person
   to lose. What does change is a number an operator may have read, which is why the transition must name
   every settlement it changed rather than do it quietly.
3. **Inventing biography.** The transition creates no record, so it cannot. Cohort creation deliberately
   creates records with empty biography, but that is a separate explicit act by a caller asserting that
   people exist — it is not the transition pretending to be a reconciliation.
4. **Changing population across a restart.** The transition is idempotent, so a second load finds the
   counts agreeing and changes nothing; and it is all-or-nothing, so a load that fails part-way adopts
   nothing and the existing read-only session keeps the file. **One ordering requirement follows and is
   added to the contract:** the transition must complete before any save can be requested, or a candidate
   prepared from a half-transitioned world would carry the stale count to disk.
5. **Depending on chunk loadedness.** The pass reads two collections and no `WorldView`; the test's
   `WorldView` throws from both methods, so a version that consulted the world would fail rather than
   quietly load a chunk.
6. **Making the transition ambiguous.** It is not a migration, so it cannot be reordered relative to one;
   it is per settlement, so a world where some agree and some do not is handled settlement by settlement;
   it is deterministic, so the same file gives the same answer on every machine; and a person naming a
   settlement that is not in the file is refused by `SimulationData` before the transition runs, so the
   transition never has to guess.
7. **Letting the two diverge again — this one lands.** After the transition the count is not independently
   writable *except by `PopulationSubsystem`*, which would move it one person per settlement per day with
   no identity behind the movement. Six attacks out of seven are answered; this is the seventh, and the
   honest reading is that the authority decision is sound but **incomplete without E4.3**: the exit
   criterion "one authoritative human-population model exists" cannot be `MET` while any rule moves the
   aggregate without an identity. E4.3 is therefore compulsory, not optional, and E4.2 must either retire
   the step itself or say in its checkpoint that it did not. *(E4.3 answered it: the step is retired, so
   no production path can drive the two apart any more. See [E4.3 as built](#e43-as-built).)*

The first six are recorded above in the design; the seventh is recorded here so that no later reader can
mistake "decided" for "done".

## E4.2 as built

What the transition actually is, contract point by contract point. Everything here is in the code and
asserted; the decision above is not restated or revised by it.

- **The transition is in the model's constructor, not at a call site.**
  `new WorldSimulation(context, subsystems)` reconciles every settlement against its living identities
  before anything can hold a reference to the world. That placement is the enforcement of point 4: a
  `WorldSimulation` that exists is already reconciled, so no subsystem can observe a stale count and no
  save can be prepared from one — there is no ordering for a caller to get wrong, because the window in
  which a stale count is visible is not observable from outside the constructor.
- **It reports what it did.** `WorldSimulation.populationCorrections()` holds one entry per settlement
  whose count changed, in creation order, with both numbers (`PopulationCorrection`); `ServerSimulation`
  logs a sentence per settlement at startup and `/citystates status` prints the count of them. A
  correction an operator cannot see is the failure mode point 4 exists to prevent, so it is a record and
  not a log line buried in a restart.
- **The authoritative query is `WorldSimulation.livingPopulationOf`**, one grouped pass over the
  identities with no allocation for a single settlement, beside
  `livingPopulationsBySettlement()` for the whole-world form. Nothing was built for a caller that does
  not exist: no index, no cache, no persisted count. The measurement below is why the per-settlement
  scan is *not* the shape to reach for at scale.
- **Point 2 holds by ownership rather than by discipline.** `Settlement.withPopulation` stays
  package-private and the one ongoing writer was left where it was; every *other* way the count used to
  move now moves it inside the commit that also moved the identities. Cohort creation, `createPerson`,
  birth, logical death and the fenced physical-death handoff each apply their own delta in
  `Settlements.applyLivingPopulationChanges`, which rebuilds both snapshots once. There is still exactly
  one commit shape for all of them, and `PopulationSubsystem` is the single writer outside it. *(That
  last clause is the E4.2 record: the subsystem was retired in E4.3 — see [E4.3 as built](#e43-as-built).)*
- **Wrong-way cases recompute rather than clamp** (point 6): a positive gap is lowered and creates
  nobody, a negative one is raised and deletes nobody, and an identity naming an absent settlement
  throws before any count is touched. On a real save this was observed in **both directions at once**:
  198 → 34, 104 → 20, 102 → 0 and 102 → **108**.
- **Founding creates nobody.** `new Settlement(id, name, foundedAt, location)` now starts at zero, so a
  settlement holds exactly the identities that belong to it and a world with a thousand settlements and
  no people has a population of zero. `INITIAL_POPULATION` survives only as what a file with no
  population field decodes to, and the load immediately replaces it. Manufacture a hundred founding
  identities was rejected as the alternative: it would have been a demographic policy chosen by a
  constructor.
- **Point 8 is *not* done, and this is the checkpoint saying so** *(kept as the E4.2 record; E4.3 then
  did it — see [E4.3 as built](#e43-as-built))*. `PopulationSubsystem` is untouched:
  its daily ±1 step still moves the count with no identity behind the movement. E4.2 did not need to
  retire it to be coherent — everything else that could diverge is closed — so retiring it stays E4.3's
  decision, and the falsification pass's item 7 stands exactly as written. The exit criterion it blocks
  is recorded as blocked in [ROADMAP.md](../ROADMAP.md#9-the-roadmap-i-exit-gate).

**What it costs at the era's declared target.** `MeasurePopulationReconciliationCostTest`, 4 GB heap,
best of three rounds on the realistic mixture with **every** settlement's count stale:

| identities | settlements | grouping | per identity | settlements reconcile | transition |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 42 | 0.15–0.17 ms | 14.9–16.7 ns | 0.05 ms | 0.20–0.22 ms |
| 100,000 | 417 | 2.13–2.20 ms | 21.3–22.0 ns | 0.44–0.46 ms | 2.58–2.63 ms |
| 1,000,000 | 4,167 | 21.0–23.2 ms | 21.0–23.2 ns | 1.65–3.12 ms | 22.7–26.2 ms |

The shape is confirmed by allocation where the clock is too noisy to state it: the grouping pass
allocates **+1,578 / +1,616 / +1,615 B per settlement** and the settlement rebuild **+506 / +500 /
+446 B per settlement** across the three scales — flat in the identity count, so the cost is one record
per settlement touched rather than one per person, which is the acceptance property the slice was given.
At the target the whole transition is 22.7–26.2 ms inside a 617–671 ms load, on the load path and not
in the flush budget.

**The load-time design point 9 predicted is now measured, and it is why no maintained index was
built.** The transition is one grouped pass at load and not a per-day workload, so it does not fire the
recorded trigger for a settlement-to-person index; the trigger stands unchanged in
[ROADMAP.md](../ROADMAP.md#11-what-roadmap-i-does-not-authorize).

## E4.3 as built

Contract point 8 — `PopulationSubsystem`'s fate — is the whole of this slice, and the E4.2 audit above
says what it should be: the subsystem had no remaining legitimate outcome-authoritative role, so it is
**retired**, not preserved.

- **The subsystem, the daily step and its rule are gone.** `PopulationSubsystem`,
  `Settlements.applyDailyPopulationStep()` and `Settlements.nextPopulation(...)` no longer exist, and
  nothing registers a demographic subsystem on the server. A settlement with no demographic event now
  has no population change at all: time passing cannot manufacture or erase a human, because the only
  writer left is a Person transition inside the commit that moves it.
- **The behavioural consequence is stated, not hidden.** An unattended world no longer grows. That is
  the honest reading of the authority decision, which already said a world with nobody playing has
  exactly its identities. Growth and decline need a real demographic policy — fertility, mortality,
  migration — and Roadmap I does not authorize one; it would arrive as one transaction per human
  transition, which the commit shape below already enforces.
- **The clamp became a refusal.** `applyLivingPopulationChanges` used to clamp a change at zero,
  because the legacy step could already have walked a count below the identities living there. With
  that writer gone, a negative result can only mean a caller is decrementing a settlement that holds
  nobody — an invariant violation, not a state to repair. It now throws `IllegalStateException`
  instead of clamping. The load-time reconciliation stays the one explicit compatibility boundary and
  is unchanged: a stale stored count is still recomputed, nobody is created or deleted, a gap in
  either direction is handled, a missing settlement refuses, and a corrected world reloads with no
  correction at all.
- **The commit boundary is documented and pinned.** A demographic transaction is one of `createPerson`,
  `createPeople`, `birthPerson`, `recordLogicalDeath` and the fenced physical-death handoff. Each
  publishes by replacing whole collection snapshots, and each moves the count inside the same
  operation that moved the identity, through one `applyLivingPopulationChanges` call. There is no
  separate increment to half-succeed, so no exception or refusal can leave a Person added with an old
  count, a count moved without a Person, or half a cohort reflected. `DemographicTransactionTest` now
  pins the failure half of that contract beside the success half: a refused single creation, birth and
  death each leave both truths exactly as they were, consuming no identity and appending no fact.
- **The no-drift invariant is tested directly.** `SettlementPopulationAuthorityTest` runs seven living
  identities through a whole simulated year of logical days with no demographic event, asserts the
  count is still exactly seven and the identities unchanged, then saves and reloads and asserts the
  load reports no correction at all. `SimulationDataRoundTripTest` pins the same property through a
  real projection, and the suite that used to assert the contradiction — that the step *did* move the
  count — is gone, replaced by the test that proves the opposite.
- **`Settlement.population` is a compatibility projection and nothing else.** Its remaining readers
  are the codec (field compatibility), the operator commands and the `DemographicCoverage` view
  (diagnostics and invariant verification), and the load reconciliation. No gameplay rule reads it:
  the harvest, demand, allocation, food security, labor and coverage buckets are unchanged by a stored
  count that disagrees, which `SettlementPopulationAuthorityTest` still proves by injecting a
  divergence through the only writer left and comparing every outcome.
- **What did not change.** The reconciliation, the schema (`CURRENT_VERSION` did not move and no
  migration step was added or needed), the founded settlement (nobody), the compatibility field and
  its codec, the coverage view, and the operator surface are all as E4.2 left them. No new index was
  built and its trigger is unchanged: this slice removed a per-day whole-world pass rather than adding
  one.

**Cost: the slice removes work rather than adding it.** The daily pass it deletes is the
O(settlements) rebuild `MeasureResourceLedgerCostTest` and the E2 measurements describe, and nothing
replaces it; the reconciliation remains the one grouped pass at load measured in
[E4.2 as built](#e42-as-built). No new benchmark was run because nothing new runs, and this note says
that rather than dressing a microbenchmark up as evidence.

## What is explicitly deferred

None of these is authorized by this decision: reconciling population beyond the one load-time transition ·
backfilling identities · any automatic filling of representation gaps · a demographic initialization or
growth policy · age distribution, sex or gender · household or family generation · marriage · fertility ·
mortality · migration · cohort compression · anonymous or unrepresented population · Person storage
compaction · sharding · optimizing `WorldHistory.all()`'s defensive copy · deleting `Settlement.population`.

The last one is worth two lines: the field is *retained* deliberately, as a compatibility projection. A
decision to remove it is a schema question with no caller asking, and removing it would make even the
operator surface unable to show what the file holds.

## What would falsify or update this

- **A caller that needs the aggregate to mean "including people nobody has recorded"** — a real system
  whose behaviour depends on unbounded population, e.g. a levy or a market sized by total population
  rather than by known people. That would reopen the decision, and it would arrive with its own evidence.
- **A transition that cannot be made idempotent or all-or-nothing** on a real mismatched world — that would
  make the load-time design wrong rather than the model.
- **A measurement showing the load-time pass is not affordable** at the declared capacity target.
- **Evidence that retiring the growth rule removes something the vision needs** — which would make the
  honest answer for E4.3 an explicit identity-creating operation rather than retirement, i.e. a real
  demographic policy with its own ADR.
- **A real world whose counts disagree in a way the recompute cannot explain** — e.g. a stored count below
  zero identities in a settlement nothing ever moved away from, which would mean something else writes the
  number and the ownership map above is incomplete.

## Evidence

- `SettlementPopulationAuthorityTest` — the ownership map executed: who moves the aggregate, every
  conservation case, and the assertion that a 194-wide gap changes no gameplay outcome on a world whose
  `WorldView` throws from both methods.
- `MeasurePopulationDerivationCostTest` — the two derivation shapes, measured at 1,000 to 1,000,000
  identities, agreeing settlement by settlement and equal to the stored populations.
- `MeasurePopulationReconciliationCostTest` — the transition as the production constructor runs it, at
  10,000 to 1,000,000 identities with every settlement's count stale: the grouped pass, the settlement
  rebuild, the whole load beside the same load with nothing to correct, and the allocation that proves
  the per-settlement shape.
- `PopulationReconciliationTest`, `DemographicTransactionTest` — the load's conservation cases,
  idempotence, order-independence, refusal of a missing settlement, and the equality of count, query
  and coverage view after every operation that creates or kills a person.
- [PERFORMANCE.md](../PERFORMANCE.md#the-load-time-population-reconciliation),
  [#deriving-a-settlements-population-two-ways](../PERFORMANCE.md#deriving-a-settlements-population-two-ways),
  [#identity-scale-what-one-identity-costs](../PERFORMANCE.md#identity-scale-what-one-identity-costs),
  [#the-demographic-coverage-view](../PERFORMANCE.md#measured-the-demographic-coverage-view-and-the-two-indexes-it-did-not-earn),
  [#what-the-production-path-costs-capture-included](../PERFORMANCE.md#what-the-production-path-costs-capture-included).
- [ADR-0029](0029-demographic-coverage.md), [0030](0030-identity-scale-and-demographic-authority.md),
  [0031](0031-persistence-scale.md), [0033](0033-prepared-monolithic-persistence.md),
  [0034](0034-cohort-identity-creation.md).
