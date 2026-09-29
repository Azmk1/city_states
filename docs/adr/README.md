# Architecture decision records

Why this repository is the way it is, as of the day each decision was made. **An ADR is not edited.**
When a decision is overturned or narrowed, the record stays and gains a note saying who superseded it and
when — because the *reasoning that was wrong* is as valuable as the reasoning that survived.

This index exists for routing: find the decision that constrains the thing you are about to change,
without reading 50 records. It does not restate any of them.

**Where an ADR sits next to the other documents.** An ADR answers *why*, and as of *when*. It is not a
description of current behaviour — that is [SIMULATION.md](../SIMULATION.md) — and it is not the boundary
between two owners — that is [OWNERSHIP.md](../OWNERSHIP.md). If current behaviour and an ADR disagree
about *what the code does*, the current document is wrong; if they disagree about *what should happen*,
the ADR is authoritative and the code is wrong.

## The index

| ADR | The decision, in one line | Status | Domain | Era |
| --- | --- | --- | --- | --- |
| [0001](0001-target-platform.md) | Target Minecraft 26.2 on NeoForge: exactly one version, and moving is a deliberate port rather than an automatic upgrade | accepted | Platform | I / A |
| [0002](0002-module-boundaries.md) | A Minecraft-free simulation core with a thin glue module, enforced by a build check that scans the compiled core | accepted | Kernel | I / A |
| [0003](0003-persistence.md) | Versioned, forward-only persistence from the first schema: every file names its version, and every migration invents nothing | accepted | Persistence | I / A |
| [0004](0004-settlements.md) | A settlement is identity, name, founding time and place — and nothing else; ids are `max(existing) + 1` | accepted | Settlements | I / A |
| [0005](0005-dimension-aware-locations.md) | A location carries its dimension, added as soon as a system cared | accepted | Settlements | I / A |
| [0006](0006-world-history.md) | World history is a record of facts, not a log to rebuild state from; ordinary state changes are not facts | accepted (one decision superseded in part, 2026-09-25) | History | I / A |
| [0007](0007-population.md) | Population is a settlement field grown by a daily subsystem | **superseded in part** — the growth rule by [0009](0009-subsistence-capacity.md), and the field's authority by [0035](0035-demographic-authority.md) | Demographics | I / A, closed by I / E |
| [0008](0008-admin-commands.md) | Operator commands are glue over the simulation, and nothing else: gamemaster-gated, read-and-call, never a second writer | accepted | Operator surface | I / A |
| [0009](0009-subsistence-capacity.md) | Subsistence capacity is an abstract settlement field that bounds population at the daily step | accepted; **the bounding superseded in part (E4.3)** — the field, its bounds, its drift and its ownership stand | Settlements | I / A |
| [0010](0010-deterministic-randomness.md) | Randomness is a stateless function of the persisted seed, a stream, the tick and a subject's id — no cursor, no static state, no clock | accepted | Kernel | I / A |
| [0011](0011-building-projection.md) | A building is a logical fact; its blocks are a bounded, conservative, additive projection that never destroys | accepted | Buildings | I / C |
| [0012](0012-logical-construction.md) | A building is finished when the simulation says so, not when its blocks appear | accepted | Construction | I / C |
| [0013](0013-batched-projection-apply.md) | One poll decides every building and commits once, so a projection's cost is flat in the world's size | accepted | Buildings | I / C, F |
| [0014](0014-households.md) | A household is a persisted relation — membership and residence — not a place: one household per person, one settlement per household | accepted | Households | I / B |
| [0015](0015-kinship.md) | Kinship is one canonical link per relation, owned by the lower id, with no lifecycle | accepted | Kinship | I / B |
| [0016](0016-temporal-identity.md) | A birth is a stored tick and an age is a subtraction: only ticks are stored, so giving time a human meaning later rewrites nobody | accepted (one consequence superseded in part, 2026-09-25) | Persons | I / B |
| [0017](0017-birth-transaction.md) | A birth is one transaction that writes a person, two parents, a household and one historical fact | accepted | Persons | I / B, E |
| [0018](0018-logical-death.md) | Logical death is a domain operation with nothing to fence: one terminal dead record, one fact, and a fenced physical path that can only match it | accepted | Persons | I / B, E |
| [0019](0019-semantic-person-location.md) | A person's semantic location is one closed logical reference, resolvable with nothing loaded, and terminal at death | accepted | Location | I / B |
| [0020](0020-occupation.md) | A person holds one occupation with an optional logical workplace, and labor is derived from people rather than stored | accepted | Occupation | I / C |
| [0021](0021-work-routine.md) | A person follows a daily routine derived from the clock, committed as one whole-world batch at the phase boundary | accepted | Routine | I / C |
| [0022](0022-resource-ledger.md) | A settlement owns a ledger of integral quantities with exact arithmetic and refusals that leave the world untouched | accepted | Resources | I / D |
| [0023](0023-food-production.md) | A settlement harvests food autonomously, from living labor bounded by capacity, as one whole-world batch | accepted | Food | I / D |
| [0024](0024-household-consumption.md) | One unit of food per living household member per day, paid from the settlement's pool, never negative | accepted | Food | I / D |
| [0025](0025-household-food-allocation.md) | Who went without: proportional allocation with a stated largest-remainder tie-break, exact in `long` arithmetic, persisted nowhere | accepted | Food | I / D |
| [0026](0026-household-food-security.md) | A household remembers the last day's demand and allocation and its consecutive shortage streak | accepted | Households | I / D |
| [0027](0027-shortage-episodes.md) | A shortage's depth is knowable: demand and allocation summed over the current episode, and unknown where it is unknown | accepted | Households | I / D |
| [0028](0028-settlement-food-stress.md) | A settlement can report how many households are short and how many living people that reached, derived on demand | accepted | Food | I / D |
| [0029](0029-demographic-coverage.md) | The two statements about who is present are reported beside each other with their exact signed gap, never clamped and never reconciled | accepted; **the premise it exposed was resolved by [0035](0035-demographic-authority.md)** | Demographics | I / E |
| [0030](0030-identity-scale-and-demographic-authority.md) | What one identity costs at 10k/100k/1M, and the conditions under which universal identity is affordable | proposed — research note; **its central question was answered by [0035](0035-demographic-authority.md)** | Demographics | I / E |
| [0031](0031-persistence-scale.md) | What one save actually rewrites, the thresholds at which the whole-file format stops being acceptable, and the successor format's trigger | proposed — research note (the successor format is not implemented) | Persistence | I / F |
| [0032](0032-save-stall.md) | The save stall can leave the server thread: a frozen generation, a bounded worker and an atomic-rename commit | accepted; implemented by [0033](0033-prepared-monolithic-persistence.md) | Persistence | I / F |
| [0033](0033-prepared-monolithic-persistence.md) | Prepared monolithic persistence: capture on the server thread, prepare on one worker, promote at the flush, with a reported synchronous fallback | accepted (implemented 2026-09-27) | Persistence | I / F |
| [0034](0034-cohort-identity-creation.md) | Cohort identity creation: one commit for a cohort, all-or-none, and no history invented for the identities it creates | accepted (engine infrastructure; the demographic policy that will use it is not decided) | Demographics | I / E |
| [0035](0035-demographic-authority.md) | **The living identities are the population**, and the aggregate is a derived compatibility count of them — with the era's declared target scale | accepted, **implemented** (E4.2) and **complete** (E4.3) | Demographics | I / E |
| [0036](0036-human-time.md) | A human day is the clock's own day, a human year is 365 days, and an age is derived on demand — never stored, never aged by a cadence, and never a calendar | accepted (implemented) | Persons and time | **II / A** |
| [0037](0037-life-stages.md) | A life stage is `CHILD`/`ADULT`/`ELDER` read from that age on demand — three stages, exact whole-year boundaries, unknown is never `CHILD`, and age dependency means only "not yet an adult", never an elder | accepted (implemented) | Persons and time | **II / A** |
| [0038](0038-demographic-seam.md) | A demographic rule decides and only a canonical transaction commits: a read-only seam, ephemeral proposals, a committed-or-refused outcome, addressed randomness, no batch, no index and no registered rule | accepted (implemented; one field added to `DemographicTransition.Birth` by A4.3) | Demographics | **II / A** |
| [0039](0039-fertility-v1.md) | Fertility V1 is a rule about an existing canonical pair on a 30-day window, reading its own age window and never `LifeStage` — and it is **not implementable yet**: the measured window needs a batched birth commit, and no slice has authorized a source of names | accepted (R&D — contract decided, no policy implemented) | Demographics | **II / A** |
| [0040](0040-reproductive-identity.md) | Reproductive biology is canonical `Person` truth as one `Optional` whose absence is unknown, over a three-value vocabulary that admits an atypical development — and whether two people can conceive is fertility's predicate, not an invariant of the birth transaction | accepted (implemented by A4.3; no generation, no policy) | Persons and identity | **II / A** |
| [0041](0041-name-and-identity-label-semantics.md) | A person's name is a human label that may be **unknown** and `PersonId` is the whole of machine identity — so no technical label is stored, no id is reserved to build one, and canonical birth accepts a person nobody can name | accepted (R&D + implemented) — semantics decided, then built as `Optional<String> name` at schema 22; no generator, no stored label, no rename. See [A4.4.2 as built](0041-name-and-identity-label-semantics.md#a442-as-built) | Persons and identity | **II / A** |
| [0042](0042-batched-canonical-birth.md) | A window of births is **one** canonical commit, not *k*: one rule with two entry shapes, staged then all-or-nothing publication, ids contiguous over the accepted subset, one rebuild per owning collection, and A3's proposal-order contract preserved by batching only contiguous birth runs | accepted (implemented by A4.5; mechanism only — no fertility policy, no subsystem) | Demographics | **II / A** |
| [0043](0043-fertility-v1-policy.md) | Fertility V1 is one flat 50-in-1,000 hazard over an existing canonical pair on a 30-day window: the pair is the candidate and forms none, biology incompatibility means *the model cannot say*, spacing is derived from the children, the newborn has no name and its own draw, and the whole window costs 0.27–0.53 s at a million identities | accepted (implemented by A4.6 — the first registered demographic rule, frozen at `256b77f`; hazard measured by a four-build sweep, and the snapshot rebuild judged acceptable debt with a named trigger) | Demographics | **II / A** |
| [0044](0044-mortality-v1-research.md) | Mortality V1 is a six-band background hazard over every living person that records **no cause** — age is a risk input, never a cause — gives unknown-age people their own hazard rather than immunity, and cannot be written until death is batched: 190 ms per death makes a hundred deaths in a window a nineteen-second stall | accepted (R&D by A5.1, **governing the policy as built by A5.3** — see [§12](0044-mortality-v1-research.md#12-a53-as-built); the unknown-age constant §3 left unwritten was chosen and recorded by [§11](0044-mortality-v1-research.md#11-amendment-the-unknown-age-constant), and the measured boundary moved the A4.6 snapshot-debt decision to **B**) | Demographics | **II / A** |
| [0045](0045-batched-canonical-death.md) | A death is one rule and a window of them is **one** rebuild of the people: a single death is a batch of one, a repeat inside a run is refused as a repeat, a batch allocates no identity and writes no household, spouse or parent, one `PersonDied` per accepted death in proposal order, and only contiguous Death runs are batched | accepted (implemented by A5.2, frozen at `1f8af52`; mechanism only — the policy that proposes into it is [ADR-0044](0044-mortality-v1-research.md)) | Demographics | **II / A** |
| [0046](0046-founding-population-research.md) | A founder is an identity that **predates the record** and gets no `PersonBorn` fact; the age model is a stated stratified distribution with no randomness at all, because ordinals are a stronger determinism than a seed; and **the clock cannot represent a founder yet** — a fresh world begins at tick 0, `SimulationTime` refuses a negative tick, and every founding age is therefore currently unrepresentable. Three prerequisites are named rather than worked around, so A6 is four slices. **§3's stamp-only bootstrap discriminator was falsified and superseded by [0048](0048-fresh-world-bootstrap.md)**, whose no-new-persisted-field conclusion is the half that survived; the rest of the research stands | accepted (research by A6.1 — the model is decided and frozen; **no founder is created by any code**) | Demographics | **II / A** |
| [0047](0047-batched-founding-commit.md) | A founding population is a **third creation shape**, not a variation on a batch: per-person `birthAt`, no parents, and no history at all. Plan-local ordinal references so a plan can name relationships before anyone has an id, ids allocated in founder order with **none consumed on refusal**, the canonical spouse link staged on the lower id so a pair's orientation cannot change what is stored, and **no fertility check** — a relationship is not a capacity to conceive. All-or-nothing, with the per-step proof that publication cannot fail; a world with people is refused; **no founder flag, no plan, no schema change**; 1,000 founders in 2.72 ms against 74.26 ms for the loop, allocating 53.9× less | accepted (A6.2 — the mechanism is built, measured and tested; **called by nothing** at the time, which [0049](0049-founding-population-policy.md) overtook by building its one caller. The epoch and the create/load discriminator were A6.3's [0048](0048-fresh-world-bootstrap.md)) | Demographics | **II / A** |

| [0048](0048-fresh-world-bootstrap.md) | **A fresh world is a world with no record**: the durable create/load discriminator is the simulation document's existence, not a schema stamp, because a migrated empty world carries the current version exactly as a bootstrapped one does. A new world begins at a **derived** positive epoch — the smallest whole 30-day window containing the oldest authorised founder age, 974 windows = 701,280,000 ticks — its first tick is not a demographic boundary, and it begins with one settlement created by the ordinary allocator, **with no name, no history and no people**. `Settlement.name` becomes optional at **schema 23** by the same step A4.4.2 took for `Person`; `SimulationData.fresh()` still returns tick 0 because it is also the unreadable-file fallback | accepted (A6.3 — implemented and tested; **supersedes ADR-0046 §3's stamp-only proposal**; created no person and called no founding commit, which [0049](0049-founding-population-policy.md) subsequently joined into the same beginning) | Demographics | **II / A** |
| [0049](0049-founding-population-policy.md) | **A world begins with one hundred dated people, and the beginning is one indivisible write.** The count is selected from a measured set (200 is excluded because it crosses the settlement's own capacity in every seed; 50 because its eligible pairs fall to 0.9 by year 25), the ages are spread across the bands **in ticks** so nothing crosses an age boundary together, every founder has known biology with **no invented `INTERSEX` frequency**, and 80% of the reproductive-age founders begin in compatible pairs built by **corresponding positions in two age-ordered lists** — a 238-day gap, not a marriage of sixteen to forty-four. Nobody is named, parented, employed or recorded. The epoch now reads its own oldest age from the policy; the first tick of a world is not a boundary and producing the founders ticks nothing; and **the first save happens after epoch, settlement and people exist**, so a world cannot be recorded as begun and empty. The real server found that a new world's first flush was failing `NoSuchFileException` because nothing created its own data directory, which is fixed and pinned. **Campaign A's gate is evaluated and its target-scale clause is `NOT MET`** | accepted (A6.4 — implemented, tested and the only automatic caller of the founding transaction; evaluates Campaign A's exit gate in §12 and does not find it fully met) | Demographics | **II / A** |
| [0050](0050-target-scale-decade-gate.md) | **A target-scale decade is judged against the demographic transaction's own recorded trigger — 1 s at a million identities — and it stays inside it.** The 50 ms figure is a *prepared-path persistence* budget by its own text and by Roadmap II's, so it is not invoked for a demographic boundary; the second recorded trigger (more than one non-empty demographic commit per window) is crossed by construction and remains ADR-0044 §12.1's owned debt. Five executions of 122 windows = 3,660 days = 87,840,000 ticks at 1,000,000 persistent identities: worst boundary 933.6 ms, 69.2–83.3 s of server-thread time, quiet ticks 14.0–24.6 ns, identical births/deaths/pairs/history in every run, no population correction at any boundary, and the same decade interrupted by a capture and a real load ending **byte-identical**. The daily share was measured for 30 production days rather than run for 3,660 and is labelled as arithmetic everywhere it appears. **Nothing was loosened**: the threshold was in the file before the measurement, and Campaign A's gate is `MET` | accepted (A6.5 — measurement and closure; adds no production behaviour, changes no policy, constant, cadence or schema, and leaves the snapshot debt where ADR-0044 §12.1 put it. Corrects an amortised arithmetic slip in that record's §12.1 beside the figure rather than in place) | Demographics | **II / A** |

| [0051](0051-pairing-from-a-cause.md) | **A pair forms in the settlement, once a life, and the model cannot yet say a pair has ended.** The cause is what the model actually holds — one settlement, adulthood with no age ceiling, one male and one female, no known kin — and nothing else; the kinship rule is the intersection of two ancestor sets within four recorded generations, which excludes first cousins and invents nothing for unknown ancestry; the pool is the settlement, because a household of descendants is a household of siblings; a pair is one persisted link on the lower id, so a window of them would cost the world once per pair (**224 ms per pair, 22.4 s for a hundred at the target scale; 49–617× cheaper staged into one rebuild**), which earns a batched commit before any policy; and a pair that does not share a household **cannot conceive**, which is what the measured century shows — 2 living people at year 100 without pairing, 12–45 with it, and **zero co-resident formed pairs at year 100**. B1 therefore becomes B1.2 (mechanism), B1.3 (policy) and B1.4 (relationship state, earned by the 9 of 45 living people who carry a dead partner's pair) | accepted (R&D by B1.1 — the rule is a harness-only hypothesis, no subsystem is registered, no spouse link is mutated by any policy, and no schema, constant or cadence of a frozen slice changes) | Households and kinship | **II / B** |

| [0052](0052-batched-canonical-pair-commit.md) | **A window of pairs is one canonical commit, and the single pair is a batch of one.** One relationship semantics, not two: `establishSpouse` states its request, takes the batch's single outcome and unwraps it, so the existing exception and the existing return value survive untouched; `PairFormation` canonicalises orientation in its own constructor, so `(10,20)` and `(20,10)` are the same request; conflicts are judged **sequentially in input order** against the world plus what the call has already accepted, so a refused request consumes nobody and a duplicate is refused rather than formed twice; a caller's defect (unknown person, self-pair) throws and commits **none** of the window, because a defect is not a conflict. It enforces existence and exclusivity and **nothing else** — six policy-refused pairings, including a parent with their child, are asserted to commit — and it writes no history, no household, no settlement and no identity. Measured: 22.71 s → **21.90 ms** for a thousand pairs at 100,000 identities (1,037×; 14,428 MiB → **14.9 MiB**), 24.14 s → **190 ms** for a hundred at a million, and a flat envelope at the target scale where ten thousand pairs cost 5 MiB more than one | accepted (B1.2 — implemented, tested and measured; called only by the operator command's single-pair path and the harnesses, because the rule that will call it is B1.3) | Households and kinship | **II / B** |

**All 52 are listed exactly once**, and none is summarised beyond what its own title and status say.
Nothing here may be used to settle a question the ADR itself settles: open the record.

## Who superseded whom

Read this before trusting an older record's present tense. A superseded ADR is not deleted — it is
narrowed, and this is where that is recorded.

| Record | What changed | By |
| --- | --- | --- |
| [0006](0006-world-history.md) | One decision superseded in part (2026-09-25) | a later history decision |
| [0007](0007-population.md) | Its unconditional `+1` per day | [0009](0009-subsistence-capacity.md) |
| [0007](0007-population.md) | The field's authority: a count is now a projection of the identities | [0035](0035-demographic-authority.md) |
| [0009](0009-subsistence-capacity.md) | Capacity no longer bounds population at a daily step; the field, bounds, drift and ownership stand | [0035](0035-demographic-authority.md) (E4.3) |
| [0016](0016-temporal-identity.md) | The "a birth is not yet history" consequence — a birth now records one fact | [0017](0017-birth-transaction.md) |
| [0038](0038-demographic-seam.md) | The `DemographicTransition.Birth` vocabulary gains one field — the newborn's stated biological classification — because a rule that must state it had nowhere to state it. The seam's shape, its guarantees and its "a proposal is not state" invariant are unchanged | [0040](0040-reproductive-identity.md) (A4.3) |
| [0016](0016-temporal-identity.md) | Its refusal to give elapsed ticks a human meaning — there is now one definition of a day, a year and an age | [0036](0036-human-time.md) |
| [0029](0029-demographic-coverage.md) | The two-statement premise it made visible was decided, not left open | [0035](0035-demographic-authority.md) |
| [0030](0030-identity-scale-and-demographic-authority.md) | Its central question | [0035](0035-demographic-authority.md) |
| [0031](0031-persistence-scale.md) | Its named successor format is still deferred; the stall it measured was removed instead | [0032](0032-save-stall.md), [0033](0033-prepared-monolithic-persistence.md) |
| [0032](0032-save-stall.md) | Its recommendation | [0033](0033-prepared-monolithic-persistence.md) |
| [0039](0039-fertility-v1.md) | One limitation only — the sentence that Fertility V1 cannot distinguish a pair that could not biologically reproduce. Its decision that *no* biological field belongs to that contract, and every other point, stand | [0040](0040-reproductive-identity.md) |
| [0017](0017-birth-transaction.md) | Its `birthPerson(name, …)` signature: the name argument becomes optional, because the invariant it stood for — the model can refer to every human it asserts — is carried by the `PersonId` the transaction allocates. Every condition, the atomicity, the single fact, the refusal behaviour and the fact's shape are unchanged | [0041](0041-name-and-identity-label-semantics.md) (A4.4.2 implements it — `Optional<String> name`, no birth condition requires one) |
| [0039](0039-fertility-v1.md) | Point 11's **authorization request** for a model-owned name provision is recorded as not taken and not needed: a fertility rule may create a child whose name is unknown. The candidate contract, the cadence, the window and the spacing rule stand | [0041](0041-name-and-identity-label-semantics.md) |
| [0046](0046-founding-population-research.md) | §3's proposed **stamp-only bootstrap discriminator** — a schema stamp cannot tell a migrated empty world from a new one, so the durable marker is the simulation document's existence. Its conclusion that no new persisted field is needed, and everything else in the research, stand | [0048](0048-fresh-world-bootstrap.md) (A6.3) |
| [0047](0047-batched-founding-commit.md) | Its **"called by nothing"** present tense: the mechanism now has exactly one automatic caller, a genuinely new world's beginning. The creation shape, the references, the id order, the spouse-link orientation, the absent fertility check and the all-or-nothing publication are all unchanged | [0049](0049-founding-population-policy.md) (A6.4) |
| [0048](0048-fresh-world-bootstrap.md) | Its **"creates no people"** statements: the beginning it defines also commits the founding population now, in the same call, and `FreshWorld.begin` is what the startup path calls. The epoch and its derivation, the file-existence discriminator, the first-tick cadence and the unnamed settlement stand | [0049](0049-founding-population-policy.md) (A6.4) |

Also in the same class, and easy to misread as live: several records describe `PopulationSubsystem` and
`Settlements.applyDailyPopulationStep()` in the present tense, because they were written while it
existed. **It was retired in E4.3** ([0035](0035-demographic-authority.md)); each affected record carries
its own later note.

## When a new ADR is written

When a decision is architectural in the sense that matters here: it changes an ownership boundary, a
persisted shape, a determinism or scheduling rule, a contract in [OWNERSHIP.md](../OWNERSHIP.md), or it
would be expensive to reverse. A decision that is a detail of an existing decision belongs in that
record's consequences, not in a new file.

**Roadmap II's first six records are [ADR-0036](0036-human-time.md), [ADR-0037](0037-life-stages.md),
[ADR-0038](0038-demographic-seam.md), [ADR-0039](0039-fertility-v1.md), [ADR-0040](0040-reproductive-identity.md)
and [ADR-0041](0041-name-and-identity-label-semantics.md)**,
written by its first three decision slices and three research slices (`Roadmap II / Campaign A` A1, A2, A3, A4.1,
A4.2 and A4.4.1).
ADR-0039 is the era's first record of the *research* shape: it decides a contract and refuses to implement
it, because the measurements it rests on earned two prerequisites instead of a policy. ADR-0040 is the second,
and it is the first record to **reopen a frozen Roadmap I surface** — on the fifth ground in
[`ROADMAP.md` §8](../ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens), which §15 had predicted
in advance by naming "a sex" as the detail a real demographic caller would eventually need. That reopening was
**recorded before it was taken**: A4.2 decided the ontology and refused to build it, and A4.3 built it as
[the record's own as-built section](0040-reproductive-identity.md#a43-as-built) — including one correction to
[point 9](0040-reproductive-identity.md#decision), whose proposed randomness address was a newborn id that cannot
exist before the transaction that would draw for it commits. No new record was needed, because nothing beyond
that decision changed. **A4.5 is the first slice this era whose mechanism needed a record of its own**:
[ADR-0042](0042-batched-canonical-birth.md) is not a re-decision of what a birth is but a decision about how
many may commit at once, and it carries the measurement that chose it — a 1,000-birth window at a
hundred-thousand identities from 44.4 seconds to 51.0 milliseconds, and a hundred births at a million
from 48.9 seconds to 650. **A4.6 is the first slice this era whose <i>policy</i> needed a record**, and it
needed one for the reason the mechanism did not: [ADR-0043](0043-fertility-v1-policy.md) is a set of
constants, and a set of constants chosen by taste is indistinguishable from a set of constants chosen by
reasoning until the reasoning is written down. It carries the four-build hazard sweep that chose the number,
the window cost that the next campaign has to design around, and — recorded rather than overwritten — a
re-measurement of A4.5's own figure that came out faster on the same machine, with the note that no
conclusion in either record turns on the difference. **A5.1 and A5.2 are the era's first pair of
research-then-mechanism slices, and the pairing is the pattern**: [ADR-0044](0044-mortality-v1-research.md)
measured the mechanism a mortality rule would have to call and refused to implement the rule, and
[ADR-0045](0045-batched-canonical-death.md) then built the batch that measurement demanded — 100 deaths
at a million identities from 23,718 ms to 174 ms — without touching what a death *means*. The era's
remaining slices owe a decision each in the same way — labour allocation and migration are both
authorized but undecided — so a reader looking for how Roadmap II does something should expect the
answer to be in [ROADMAP-II.md](../ROADMAP-II.md) and not yet in an ADR. A6.2 closed the first of
those: a founding population now has a mechanism, with **founders as initial state and no recorded
arrival**, **plan-local references** so relationships can be stated before anyone has an id, and
**all-or-nothing publication**. A6.3 and A6.4 closed the rest: a world begins at a derived epoch with
one unnamed settlement, and one hundred dated people are committed into it as part of the same
operation — so *how a world gets founded* is a question the ADRs answer now, and the open one is
**what happens after that**, which is Campaign B's.
The template is the shape every record here already uses: **Status · Date · Context · Decision ·
Consequences**, with an explicit note when it supersedes or is superseded by another.
