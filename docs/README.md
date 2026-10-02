# Documentation

**This is the router.** It exists so that a task can be started from the smallest set of documents that
carry the truth for it, instead of by reading the repository. It does not summarise the project; it
points at whoever does.

If you are an agent: read root [AGENTS.md](../AGENTS.md) for the hard rules, then the roadmap of the
era you are working in for what is authorized, then come back here and take one route.

## The five kinds of document

These are kept apart deliberately. Mixing them is how a repository starts lying: a *decision* that gets
edited to match today's code stops recording why the code is the way it is, and a *current* document
that is never updated silently becomes history.

| Kind | What it is | How it changes | Where it lives |
| --- | --- | --- | --- |
| **LAW** | A project-wide invariant. Rarely changes, and never quietly. | By a decision that says so | [AGENTS.md](../AGENTS.md), [ARCHITECTURE.md](ARCHITECTURE.md) §Principles, [README.md](../README.md) §Invariants |
| **CONTRACT** | The boundary between two owners: who holds truth, what each side may observe and mutate, what neither owns. | By a decision, recorded | [OWNERSHIP.md](OWNERSHIP.md), [PERSISTENCE.md](PERSISTENCE.md) §Who owns what, [MATERIALIZATION.md](MATERIALIZATION.md) |
| **DECISION** | Why something is the way it is, as of the day it was decided. | Never edited. Superseded, with a note | [adr/](adr/) — see the [ADR index](adr/README.md) |
| **CURRENT IMPLEMENTATION** | What the code does today, subsystem by subsystem. | Every slice that changes it | [SIMULATION.md](SIMULATION.md), [PERFORMANCE.md](PERFORMANCE.md), [TESTING.md](TESTING.md), [PERSISTENCE.md](PERSISTENCE.md) |
| **ROADMAP** | What work is authorized, in what order, and what it must prove. | When a campaign or era moves | [ROADMAP-II.md](ROADMAP-II.md) — the active era; [ROADMAP.md](ROADMAP.md) — Roadmap I, `COMPLETE / FROZEN` |

Rule of thumb: **a document that answers "why" is a decision and is not edited; a document that answers
"what happens now" is current and *must* be edited when it stops being true.** When the two disagree,
the ADR wins and the current document is the bug.

## The era, always

| | |
| --- | --- |
| Roadmap I — Foundation of a Living World | `COMPLETE / FROZEN`; [ROADMAP.md](ROADMAP.md). Closed by default; reopening needs evidence of a defect, a broken invariant, a scalability failure, a persistence failure, or a later subsystem proving the abstraction insufficient. |
| Roadmap II — Living Civilization | `ACTIVE`; [ROADMAP-II.md](ROADMAP-II.md). **Which campaign and which slice are the frontier is said there and not here** — a status written in two places is a status that disagrees with itself eventually, and this line said `Campaign A` for two campaigns after that stopped being true. Work outside the active era's campaigns is `NOT AUTHORIZED`: check §9 and §11 of that file before designing anything. |

Campaign letters restart per era and are **always era-qualified**: `Roadmap II / Campaign C`, never a
bare "Campaign C".

## Routes

Each route names the smallest set that carries the truth for that work. Start at the top of the route
and stop when your question is answered.

**One warning that applies to all of them.** Most of this system is a `COMPLETE / FROZEN` Roadmap I
surface — population authority, the ledger's arithmetic, the harvest and allocation rules, projection,
the persistence pipeline. A change to one of those is a *reopening*, and
[ROADMAP.md §8](ROADMAP.md#8-freeze-and-the-only-reasons-a-frozen-surface-reopens) lists the only five
things that justify one. Find out whether your change is a reopening before you start, not after the
tests pass.

**Working on demographic lifecycle — who exists, births, deaths, ageing, population.**
→ [ROADMAP-II.md](ROADMAP-II.md) Campaign A (this is where such work is authorized) ·
[SIMULATION.md](SIMULATION.md#the-authoritative-population) · [SIMULATION.md](SIMULATION.md#person) ·
[§Reproductive identity](SIMULATION.md#reproductive-identity) ·
[§Birth](SIMULATION.md#birth) · [§Logical death](SIMULATION.md#logical-death) ·
[§Temporal identity](SIMULATION.md#temporal-identity) ·
[§Identity and labels](OWNERSHIP.md#identity-and-labels) (**a name is a label, not identity** — it is
not unique, nothing looks a person up by one, and the model has no source of names) ·
[§The seam, and what is registered on it](SIMULATION.md#the-seam-and-what-is-registered-on-it) (where a
rule decides without owning mutation, and what is on the seam today) · [§Founding](SIMULATION.md#founding)
(people who predate the record: a per-person `birthAt`, no parents, **no history at all**, and a
transaction that is all-or-nothing) · [§What a world begins with](SIMULATION.md#what-a-world-begins-with)
(the population a genuinely new world starts with, why the beginning is one write with no flush inside
it, and why producing the founders ticks nothing) · contracts in
[OWNERSHIP.md](OWNERSHIP.md#people--settlements-and-demographics) and
[demographic policy ↔ canonical transactions](OWNERSHIP.md#demographic-policy--canonical-person-transactions) ·
[§Founding ↔ the rest of the world](OWNERSHIP.md#founding--the-rest-of-the-world) (who may found,
what a plan may contain, and why no owner records that a person is a founder) ·
[ADR-0006](adr/0006-world-history.md) (which occurrences may be facts),
[0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md),
[0018](adr/0018-logical-death.md), [0030](adr/0030-identity-scale-and-demographic-authority.md),
[0034](adr/0034-cohort-identity-creation.md), [0035](adr/0035-demographic-authority.md),
[0036](adr/0036-human-time.md) (what a day, a year and an age are),
[0037](adr/0037-life-stages.md) (what an age means — a stage, and what a stage does not mean),
[0038](adr/0038-demographic-seam.md) (how a rule decides a birth or a death without owning mutation),
[0039](adr/0039-fertility-v1.md) (what fertility V1 would be, and the two prerequisites its own research
earned — **both now built**),
[0040](adr/0040-reproductive-identity.md) (why a person's reproductive biology is stored truth whose
absence is unknown, and why whether two people can conceive is fertility's predicate rather than an
invariant of the birth transaction — **decided and implemented; nothing generates one yet**),
[0041](adr/0041-name-and-identity-label-semantics.md) (why a person's name is a label that may be
**unknown**, why `PersonId` is the whole of machine identity, and why no technical label is ever stored
or reserved — **decided and implemented; a rule-created person's name may be unknown today**),
[0042](adr/0042-batched-canonical-birth.md) (why a window of births is **one** canonical commit with
staged publication and one rebuild per owning collection, and how A3's proposal-order contract survives
it — **implemented**) ·
[0043](adr/0043-fertility-v1-policy.md) (**the first autonomous demographic rule**: the candidate is an
existing canonical pair, the biology refusal means *the model cannot say* rather than *a person cannot
reproduce*, the age window is A4's own constant, spacing is derived from the children, a rule-created
child has **no name**, and the whole window costs 265 ms at a million identities — **implemented and
registered**) ·
[0044](adr/0044-mortality-v1-research.md) (what a background mortality rule may mean, why it records
**no cause** — age is an input to risk, never a cause — and why it could not be written before death
was batched: 190 ms a death made a hundred deaths in a window a nineteen-second stall — **decided and
registered by A5.3: the six bands, the 30-day window, the addressed draw, the 8,000 ppm unknown-age
fallback, and the snapshot-debt decision**) ·
[0045](adr/0045-batched-canonical-death.md) (why a death is **one** rule and a window of them is
**one** rebuild of the people, why a single death is that rule with a list of one, why a repeat inside
a run is refused exactly as a repeat across calls is, and why a batch writes no household, spouse,
parent or identity — **implemented**) ·
[0046](adr/0046-founding-population-research.md) (**why a founder is an identity that predates the
record** and gets no `PersonBorn` fact, why the age model needs no randomness at all, and the three
prerequisites its research named — an epoch a birth time can live inside, a settlement to host the
population and a create/load discriminator, **all three now built**; its §3 stamp-only discriminator
was falsified by [0048](adr/0048-fresh-world-bootstrap.md), whose no-new-persisted-field conclusion is
the half that survived — **research; the model it decided is implemented by [0049](adr/0049-founding-population-policy.md)**) ·
[0047](adr/0047-batched-founding-commit.md) (**a founding population is one transaction**: a third
creation shape with a per-person `birthAt` and no parents, plan-local ordinal references so
relationships can be stated before anyone has an id, ids allocated in founder order with **none
consumed on refusal**, the canonical spouse link staged on the lower id, **no fertility check**,
co-residence-only households, **all-or-nothing publication** with the per-step proof that it cannot
fail, a world that already has people refused, and **no founder flag, no plan and no schema change**
— **implemented, measured, and called by exactly one thing: a genuinely new world's beginning**) ·
[0048](adr/0048-fresh-world-bootstrap.md) (**a fresh world is a world with no record**: the durable
create/load discriminator is the simulation document's existence rather than a schema stamp, because
a migrated empty world carries the current version exactly as a bootstrapped one does; a new world
begins at a derived positive epoch of 974 whole 30-day windows and its first tick is not a demographic
boundary; and it begins with one settlement from the ordinary allocator, **unnamed and unrecorded** —
`Settlement.name` optional at schema 23, **implemented**) ·
[0049](adr/0049-founding-population-policy.md) (**a world begins with one hundred dated people, and the
beginning is one indivisible write**: the count selected from a measured candidate set rather than
preferred, six age bands apportioned by largest remainder and spread **in ticks** so no two founders
share a birthday, recorded biology for everyone with no invented `INTERSEX` frequency, 80% of
reproductive-age founders paired by corresponding positions in two age-ordered lists, four per
household with **a pair never split to fit**, no name, no parent, no occupation and **no history at
all**, no randomness anywhere — and **no save request between the settlement and the people**, so a
world cannot be recorded as begun and empty. **Implemented and called only by the startup path; the
Campaign A gate it evaluated left its target-scale clause unmeasured, which
[0050](adr/0050-target-scale-decade-gate.md) then measured and closed**) ·
[0050](adr/0050-target-scale-decade-gate.md) (**a target-scale decade is judged against the demographic
transaction's own recorded trigger of 1 s at a million identities, and it stays inside it**: the 50 ms
figure is a prepared-path *persistence* budget by its own text, so it is not invoked for a demographic
boundary; the second recorded trigger — more than one non-empty demographic commit per window — stays
crossed and stays [0044](adr/0044-mortality-v1-research.md) §12.1's owned debt. Five executions of a
decade at the target scale, the same decade interrupted by a save and a real load ending
**byte-identical**, and the daily share measured for thirty production days rather than run for 3,660 —
**implemented; nothing was loosened, and no production behaviour changed**) ·
[0051](adr/0051-pairing-from-a-cause.md) (**a pair forms in the settlement, once a life, and the model
cannot yet say a pair has ended**: the cause is the facts the model actually holds — a shared
settlement, adulthood with **no age ceiling**, one male and one female, no known kin — and nothing
else, so no attraction, courtship, consent or custom is claimed; the kinship rule is the intersection
of two ancestor sets within four recorded generations, which excludes parent, child, sibling,
grandparent, aunt or uncle and **first cousins**, and invents nothing for people whose ancestry
predates the record; the pool is the settlement rather than the household because a household of
descendants is a household of siblings; and the two measurements that shape the campaign are that one
pair costs the world once (**22.4 s for a hundred links at the target scale**) and that a formed pair
which does not share a household **cannot conceive** — **research; no production rule, subsystem,
schema change or history fact, and the rule that decided it was a harness-only hypothesis when the
record was written** — the rule [0053](adr/0053-pairing-v1-policy.md) built keeps every one of these
decisions) ·
[0052](adr/0052-batched-canonical-pair-commit.md) (**a window of pairs is one canonical commit, and the
single pair is a batch of one**: one relationship semantics rather than two, so the existing exception,
message and return value survive; `PairFormation` canonicalises orientation in its own constructor;
conflicts are judged sequentially in input order, so a refused request consumes nobody and a duplicate
is refused rather than formed twice; a caller's defect throws and commits **none** of the window; the
commit enforces existence and exclusivity and **nothing else** — six policy-refused pairings, a parent
with their child among them, are asserted to commit — and it writes no history, no household, no
settlement and no identity; 22.71 s → **21.90 ms** for a thousand pairs at 100,000 identities and
24.14 s → **190 ms** for a hundred at a million, with a flat envelope at the target scale —
**implemented and measured, called by the pairing rule below and the operator command**) ·
[0053](adr/0053-pairing-v1-policy.md) (**Pairing V1 is one flat 50-in-1,000 annual hazard per
candidate pair in one settlement, and it decides while B1.2's transaction mutates**: the pool is the
settlement, because a household of descendants is a household of siblings; eligibility is living, same
settlement, no **current** canonical spouse — a pair that ended is archived and its survivor is free —
a recorded age of at least sixteen with **no ceiling**, one `MALE` and one `FEMALE`, and no recorded
kinship within four generations, including **first cousins** both ways round; the matcher is one pass
per settlement in creation order with one pending person, nothing iterated from a hash map and one
chance a window, and the draw is addressed by the boundary and the pair's own identity, so orientation
and restart cannot reach it, while a life may hold several pairs at different boundaries; the rate is
the **lowest measured rate that keeps a pair alive to year 100**, 10% is rejected for a figure the
criterion does not ask about, and B1.4.3 **re-validated it on the lifecycle world and kept it**
([§20](adr/0053-pairing-v1-policy.md#20-b143-the-rate-re-validated-on-a-world-where-a-pair-can-end));
one annual window costs **280.3 ms** at a million identities and the shared demographic boundary is
~0.9–1.0 s with or without it (538 ms / 202 MiB on a lifecycle-shaped state, measured by B1.4.3); and
every seed ends a century holding pairs **whose partners were both born after the world began**, with no
equilibrium claimed and co-residence left to B2 — **implemented, tested, measured and registered**) · the
clock's own day length is
`SimulationTime.TICKS_PER_DAY`, and the contract for reading it as a life is
[the clock ↔ human time](OWNERSHIP.md#the-clock--human-time) ·
`SettlementPopulationAuthorityTest`, `DemographicTransactionTest`, `PopulationReconciliationTest`,
`PersonLifecycleTest`, `BirthTest`, `LogicalDeathTest`, `TemporalIdentityTest`, `HumanTimeTest`,
`LifeStageTest`, `PersonCohortTest`, `DemographicSeamTest`, `BatchedBirthCommitTest`, `BatchedDeathCommitTest`, `FertilityV1Test`,
`FertilityLongRunTest`, `ReproductiveIdentityTest`, `OptionalPersonNameTest`, `PersonNameSemanticsTest`,
`MortalityV1Test`, `MortalityV1CompositionTest`, `FoundingCommitTest`, `FreshWorldTest`,
`MeasureDecadeAtTargetScaleTest` (the exit-gate decade),
`FoundingPolicyTest`, `FreshWorldFoundingTest`, `CampaignATurnoverTest`;
the fertility window's cost is `MeasureFertilityCandidateCostTest`, `MeasureFertilityHazardTest` and
`MeasureFertilityWindowCostTest`, the birth window's is `MeasureBirthWindowCostTest`, the death
window's is `MeasureDeathVolumeCostTest`, a founding commit's is `MeasureFoundingCommitCostTest`, the
founding **policy** and the candidate sizes it selected from are
`MeasureFoundingPopulationPolicyTest`,
and the two
per-identity attribute costs are `MeasureReproductiveIdentityCostTest` and
`MeasureOptionalPersonNameCostTest`
(harnesses, not correctness tests — they run under `:simulation:performanceTest`).

**Working on households, families and kinship.**
→ [ROADMAP-II.md](ROADMAP-II.md) Campaign B, [B1.1 as researched](ROADMAP-II.md#b11-as-researched),
[B1.2 as built](ROADMAP-II.md#b12-as-built), [B1.3 as built](ROADMAP-II.md#b13-as-built),
[B1.4.1 as researched](ROADMAP-II.md#b141-as-researched), [B1.4.2 as built](ROADMAP-II.md#b142-as-built),
[B1.4.3 as built](ROADMAP-II.md#b143-as-built) and the [B1 exit gate](ROADMAP-II.md#b1-exit-gate) — pairing
**was researched first, its mechanism was built second, the rule is registered third, the lifecycle was
researched fourth and the lifecycle is now built, with B1 closed**:
[ADR-0051](adr/0051-pairing-from-a-cause.md) decides what may cause a pair and finds the model cannot yet
say that a pair has *ended*; [ADR-0052](adr/0052-batched-canonical-pair-commit.md) is the commit that
forms a whole window of them in one rebuild; [ADR-0053](adr/0053-pairing-v1-policy.md) is the annual
rule that chooses them; and [ADR-0054](adr/0054-relationship-lifecycle.md) audits `canonicalSpouse` and
builds what "ended" means — **a pair may form autonomously now, in one settlement, and a death ends
that pair**, clearing the link and keeping the relationship as one ended record inside the death's own
commit, with schema 24 archiving a legacy world's dead-endpoint links **undated**, so a survivor is an
ordinary candidate again at the next annual boundary through the same rule at the same rate.
**B1.4.3 re-validated that 50/1000 rate on the lifecycle world and kept it** — no remarriage rule, no
cooldown, no delay — and B1 is `COMPLETE / FROZEN`. Household formation, splitting
and dissolution are still B2's and still **not authorized**, and a pair formed by the rule is
cross-household and therefore not yet able to conceive ·
[SIMULATION.md §`pairing`](SIMULATION.md#pairing--every-twelve-thirty-day-windows) ·
[§Household](SIMULATION.md#household) · [§Kinship](SIMULATION.md#kinship) ·
[OWNERSHIP.md](OWNERSHIP.md#households-and-kinship) ·
[ADR-0014](adr/0014-households.md), [0015](adr/0015-kinship.md), [0051](adr/0051-pairing-from-a-cause.md),
[0052](adr/0052-batched-canonical-pair-commit.md), [0053](adr/0053-pairing-v1-policy.md) ·
`HouseholdsTest`, `KinshipTest`, `BirthTest`, `BatchedPairCommitTest`, `PairingV1Test`,
`PairingV1CompositionTest`, `RelationshipLifecycleTest`, `PairingAfterEndingTest`;
`MeasureKinshipCostTest`, and for the pairing work `MeasurePairingCostTest`, `MeasurePairingRateTest`,
`MeasurePairingPolicyCostTest`, `MeasurePairingContinuityTest` and `MeasureRelationshipLifecycleTest`.

**Working on food, resources, shortage or food security.**
→ [SIMULATION.md §Settlement](SIMULATION.md#settlement) [§Resources](SIMULATION.md#resources) ·
[§`food-production`](SIMULATION.md#food-production--every-in-game-day) ·
[§`household-consumption`](SIMULATION.md#household-consumption--every-in-game-day) ·
[OWNERSHIP.md](OWNERSHIP.md#food-and-resources) · [MATERIALIZATION.md](MATERIALIZATION.md) for what is
deliberately not physical · [ADR-0022](adr/0022-resource-ledger.md)–[0028](adr/0028-settlement-food-stress.md) ·
`FoodProductionTest`, `HouseholdConsumptionTest`, `HouseholdFoodAllocationTest`,
`HouseholdFoodSecurityTest`, `FoodSecurityTest`, `ResourceLedgerTest`, `ResourceAccountingTest`,
`SettlementFoodStressTest`; `MeasureFoodProductionCostTest` and the four harnesses beside it.

**Working on buildings, construction, occupation or routine.**
→ [SIMULATION.md §Building](SIMULATION.md#building) [§Construction](SIMULATION.md#construction) ·
[ADR-0011](adr/0011-building-projection.md), [0012](adr/0012-logical-construction.md),
[0013](adr/0013-batched-projection-apply.md), [0020](adr/0020-occupation.md),
[0021](adr/0021-work-routine.md) · `BuildingConstructionTest`, `BuildingProjectionTest`,
`BuildingProjectionBatchTest`, `BuildingsTest`, `OccupationTest`, `WorkRoutineTest`,
`MeasureWorkRoutineCostTest`.

**Working on persistence — the save file, load path, schema, or save latency.**
→ [PERSISTENCE.md](PERSISTENCE.md) end to end (it is the runbook, not background reading) ·
[ADR-0003](adr/0003-persistence.md), [0031](adr/0031-persistence-scale.md),
[0032](adr/0032-save-stall.md), [0033](adr/0033-prepared-monolithic-persistence.md) ·
`SimulationDataCodecTest`, `SimulationDataMigrationsTest`, `SimulationDataRoundTripTest`,
`SimulationPersistenceServiceTest`, `PreparedSaveFileTest` ·
[TESTING.md §Scale measurements](TESTING.md#scale-measurements) and the five `Measure*` persistence
harnesses in `neoforge/src/test/java/com/citystates/neoforge/persistence/`.

**Investigating a slow server tick, a stall, or a benchmark.**
→ [PERFORMANCE.md](PERFORMANCE.md) §The maturity rule first — no optimization without a measurement on
this workload · [§Running the harnesses](PERFORMANCE.md#running-the-harnesses) ·
the target-scale decade and the demographic boundary's own trigger are
[§a decade at the target scale](PERFORMANCE.md#measured-a-decade-at-the-target-scale-and-what-the-exit-gates-clause-costs)
and [ADR-0050](adr/0050-target-scale-decade-gate.md); the snapshot debt's decision and its trigger are
[ADR-0044 §12.1](adr/0044-mortality-v1-research.md#121-the-snapshot-debt-decision) ·
[TESTING.md §Scale measurements](TESTING.md#scale-measurements) ·
[ROADMAP.md §9a](ROADMAP.md#9a-the-target-scale-contract) for the budget a number is judged against ·
[PERSISTENCE.md §The durability contract](PERSISTENCE.md#the-durability-contract) if the stall is on the
flush path, because its two operating modes have very different costs and only one of them is the
target.

**Working on Minecraft projection, materialization, or the core↔glue boundary.**
→ [MATERIALIZATION.md](MATERIALIZATION.md) · [ARCHITECTURE.md](ARCHITECTURE.md) §The shape of the thing ·
[OWNERSHIP.md](OWNERSHIP.md#simulation--minecraft) ·
[ADR-0002](adr/0002-module-boundaries.md), [0011](adr/0011-building-projection.md),
[0019](adr/0019-semantic-person-location.md) · `PersonInterestTest`,
`PersonProjectionMetadataTest`, `BuildingSummaryTest`, `HouseholdSummaryTest` ·
[TESTING.md §In-game tests](TESTING.md#in-game-tests-the-physical-person-death-boundary) ·
[PERSISTENCE.md](PERSISTENCE.md) if a projection touches storage.

**Working on the simulation kernel — the clock, ticks, cadence, subsystem registration, randomness.**
→ [SIMULATION.md §The shape](SIMULATION.md#the-shape) [§The clock](SIMULATION.md#the-clock)
[§Subsystems](SIMULATION.md#subsystems) [§Randomness](SIMULATION.md#randomness) ·
`Subsystem` in `simulation/src/main/java/com/citystates/simulation/Subsystem.java` ·
[ADR-0010](adr/0010-deterministic-randomness.md), [0013](adr/0013-batched-projection-apply.md) ·
`WorldSimulationTest`, `SimulationRandomTest`, `SimulationSnapshotTest`, `WorldCompositionTest`.

**Adding a new rule, subsystem or scheduled pass.**
→ first establish that a rule may exist at all: [ROADMAP-II.md](ROADMAP-II.md) Campaign A owns births,
deaths and ageing, B households, C needs and their consequences, D work and production, E movement,
F ownership and exchange, G growth and construction — and a rule outside them, or marked `R&D FIRST`, is
`NOT AUTHORIZED` ([§9](ROADMAP-II.md#9-research-what-must-not-be-implemented-before-rd),
[§11](ROADMAP-II.md#11-not-authorized-by-roadmap-ii-absent-evidence)) · then
[ROADMAP-II.md](ROADMAP-II.md) §5 laws 2, 8 and 11 — a new rule states its cadence and granularity
before it is written, and must not scan all identities · the existing subsystems as the pattern
(a coarse `intervalTicks()`, a declared `order()` on a shared boundary, one batched commit) · **if the rule decides a birth or a death**, [ADR-0038](adr/0038-demographic-seam.md): it observes and proposes
through `SimulationContext.demography()` and the canonical transaction commits, so it never touches a
person, a count, a household or the history directly — and if it is a **fertility** rule,
[ADR-0043](adr/0043-fertility-v1-policy.md) is the one to read, because `fertility` is the only such
rule that exists and it is an ordinary subsystem with no coordinator or registry around it — and if it
proposes **deaths**, [ADR-0045](adr/0045-batched-canonical-death.md) is the one, because a window of
them commits as one batch through the same seam and a single death is that batch of one ·
[PERFORMANCE.md](PERFORMANCE.md) ·
[TESTING.md](TESTING.md#the-harnesses-assertions-audited).

**Working on history.**
→ [SIMULATION.md §History](SIMULATION.md#history) · [ADR-0006](adr/0006-world-history.md) · the
"ordinary state changes are not history facts" law in [AGENTS.md](../AGENTS.md) ·
`WorldHistoryTest`, `SettlementFoundedTest`.

**Working on settlements or world positions.**
→ [SIMULATION.md §Settlement](SIMULATION.md#settlement) [§`WorldPosition`](SIMULATION.md#worldposition) ·
[ADR-0004](adr/0004-settlements.md), [0005](adr/0005-dimension-aware-locations.md) ·
**how a world's first settlement comes to exist, and whether one exists at all** is
[0048](adr/0048-fresh-world-bootstrap.md) — a name is a label the model may not have, and a world's own
initial settlement has none ·
`SettlementsTest`, `SettlementTest`, `WorldPositionTest`, `WorldDimensionTest`, `FreshWorldTest`.

**Working on operator commands, diagnostics, or running a server.**
→ [README.md §Server commands](../README.md#server-commands) for the surface and §Build, test, run for
the workflow · [ADR-0008](adr/0008-admin-commands.md) · `SimulationCommandsTest` ·
`neoforge/src/gametest/` for the in-game layer.

**Designing, freezing or reopening roadmap work.**
→ [ROADMAP-II.md](ROADMAP-II.md) for the active era · [ROADMAP.md](ROADMAP.md) §8 for the only reasons a
frozen surface reopens · [AGENTS.md](../AGENTS.md) · and, before proposing a new campaign, this file's
own rule that a campaign is a causal concern and never a feature name.

**I have a concept, not a task** — "who may mutate this?", "what owns this?" — go to
[OWNERSHIP.md](OWNERSHIP.md), the domain and contract map.

## The agent context workflow

The intended reading order for any task in this repository is:

```
AGENTS.md                     global laws, short and checkable
      ↓
the active era's roadmap      what is authorized right now, and what would falsify it
      ↓
one route above               the domain's current documentation
      ↓
OWNERSHIP.md                  the contract that domain sits in — what it may and may not mutate
      ↓
the ADRs the route names      why, for the parts you are about to change
      ↓
the tests and harnesses       what will tell you that you were wrong
```

That is deliberately five steps and not one file. The thing to avoid is the other direction: reading
the whole repository, or reading an ADR's reasoning to answer a question about current behaviour. If a
step's document does not answer your question, the gap is a documentation defect worth fixing in the
same change — that is what this file is for.

## The documents, one line each

| Document | Kind | What it is for |
| --- | --- | --- |
| [AGENTS.md](../AGENTS.md) | LAW | The hard rules, as a table, short enough to hold in mind. The root authority for invariants. |
| [ROADMAP-II.md](ROADMAP-II.md) | ROADMAP | The active era: thesis, the capability audit it starts from, campaigns, exit gate, research boundary, non-authorization. |
| [ROADMAP.md](ROADMAP.md) | ROADMAP | Roadmap I, frozen: campaigns, slices, laws, exit gate, freeze record, and the reopening rule every later era inherits. |
| [ARCHITECTURE.md](ARCHITECTURE.md) | LAW | Principles and status labels: what is current, what is north star, what is deliberately absent. |
| [SIMULATION.md](SIMULATION.md) | CURRENT IMPLEMENTATION | The world model as it exists, subsystem by subsystem. |
| [OWNERSHIP.md](OWNERSHIP.md) | CONTRACT | The domains, what each owns and does not own, and the cross-domain boundaries. |
| [MATERIALIZATION.md](MATERIALIZATION.md) | CONTRACT | What may be physical, how projection works, and the north star's constraints. |
| [PERSISTENCE.md](PERSISTENCE.md) | CONTRACT + CURRENT | The schema, the durability contract, the runbook and the failure policy. |
| [PERFORMANCE.md](PERFORMANCE.md) | CURRENT IMPLEMENTATION | What has been measured, on what, and the rule that keeps it honest. |
| [TESTING.md](TESTING.md) | CURRENT IMPLEMENTATION | The verification layers, the invariants they defend, and what they have caught. |
| [adr/README.md](adr/README.md) | DECISION | The ADR index: one routing line per decision, so the right one can be found. |
| [provenance.md](provenance.md) | LAW | Where any copied idea or code came from, with its licence. |
| [research/large-scale-simulation.md](research/large-scale-simulation.md) | (research) | Candidate techniques. Not policy, and not a commitment. |

## What this file is not

- Not a summary of the project — [README.md](../README.md) is the front door and
  [ARCHITECTURE.md](ARCHITECTURE.md) is the map.
- Not a second copy of anything. Every route links; none restates.
- **Not in competition with the two other places a document is listed.** Each list answers a different
  question and none of them is a copy of another: the [root README](../README.md#layout) shows *where a
  file lives on disk*, [ARCHITECTURE.md](ARCHITECTURE.md#how-the-documents-relate) says what each
  document's *scope* is, and the table above says what *kind* of document it is and what it is for. If
  the same fact ever appears in two of them as a fact rather than a facet, one of them is a bug and this
  file is where that gets reported.
- Not a manifest, a generator or a validation tool. Markdown is enough until a real machine consumer
  earns something more structured.
