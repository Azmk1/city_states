# Ownership

Who owns what, and where the boundaries are. This is the repository's **CONTRACT** layer: for each
domain, the truth it holds; and for each pair of neighbours, who owns truth, what each side may observe,
what each side may mutate, and what neither owns.

It does not describe behaviour — that is [SIMULATION.md](SIMULATION.md) — and it does not argue a
decision — that is the [ADRs](adr/README.md). Where this file and an ADR disagree, the ADR wins and this
file is a bug.

Two things make the table below usable rather than decorative:

- **"Owns" names the one place a fact lives.** If you are about to store a second copy of something in
  that column, stop: the existing copy is the truth and the second one is the bug.
- **"Does not own" is not a wish list.** It is the precise direction a change must not drift in. Most
  real defects in this repository have been one column of this table being violated quietly.

## The domains

| Domain | Owns (canonical truth) | Does **not** own | Governing document | Decisions | Where it is proved |
| --- | --- | --- | --- | --- | --- |
| **Simulation kernel, clock and scheduling** | The tick counter, `SimulationTime` and the world's day length, the registered subsystem list, the cadence (`intervalTicks`) and ordering (`order()`) contract, `SimulationRandom` as a function of the persisted seed | Any domain rule; **what the clock means for a person** (that is the person domain's — `HumanTime`); any persistence or durability decision; anything Minecraft knows; any wall clock | [SIMULATION.md §The shape](SIMULATION.md#the-shape), [§The clock](SIMULATION.md#the-clock), [§Subsystems](SIMULATION.md#subsystems), [§Randomness](SIMULATION.md#randomness) | [0002](adr/0002-module-boundaries.md), [0010](adr/0010-deterministic-randomness.md) | `WorldSimulationTest`, `SimulationRandomTest`, `SimulationSnapshotTest`, `WorldCompositionTest` |
| **Settlements** | Settlement identity and id allocation (`max(existing) + 1`), an **optional** human display label, founding tick, `WorldPosition`, subsistence capacity, the resource ledger, the *storage* of the compatibility population field | Who exists (the identities own that); who lives where; what a place can sustain for a real reason; rename, move, merge or destruction (no owner exists); **a source of names** — a place's name is supplied by an operator, the model names nobody, and the world's own initial settlement is created unnamed rather than given a placeholder ([0048](adr/0048-fresh-world-bootstrap.md)) | [SIMULATION.md §Settlement](SIMULATION.md#settlement), [§`WorldPosition`](SIMULATION.md#worldposition) | [0004](adr/0004-settlements.md), [0005](adr/0005-dimension-aware-locations.md), [0009](adr/0009-subsistence-capacity.md), [0022](adr/0022-resource-ledger.md), [0035](adr/0035-demographic-authority.md), [0048](adr/0048-fresh-world-bootstrap.md) | `SettlementsTest`, `SettlementTest`, `SettlementFoundedTest`, `WorldPositionTest`, `WorldDimensionTest`, `FreshWorldTest` |
| **Persons and identity** | `Person`: id, **an optional human name**, settlement, liveness, projection epoch and flag, parents, canonical spouse, birth tick, semantic location, occupation, biological classification; `HumanTime`, the one reading of the clock as a life — a human day, a human year, and a derived age; `LifeStage`, the one reading of that age as `CHILD`/`ADULT`/`ELDER` with a derived age dependency; and `BiologicalSex`, the one reading of a body's development as `MALE`/`FEMALE`/`INTERSEX` **or unknown** | Whether anyone is born, dies, ages or moves (no policy exists); the settlement's count (derived); the entity (a projection); **what a stage may do** — reproductive, marital, occupational, military, legal, educational, health, retirement or leadership eligibility are policy that does not exist yet, and a stage grants none of them. **Age-based mortality is now policy and it is not this module's**: `MortalityV1Policy` reads an age and owns its own band edges at 1 / 15 / 45 / 60 / 75, so `ELDER` at 60 is not the mortality authority and a mortality band boundary cannot disagree with a life stage because neither was computed from the other; **what a classification may do** — it is descriptive, so fertility, pairing, work, health and eligibility are all policy over it rather than facts read off it; **a source of names** — a name is supplied by an operator or by a rule, the model names nobody, and no provision of one is authorized because none is needed. It also does not own **a display label**: the `Person #<id>` form a surface shows for somebody it cannot name is derived from the id at render time and stored nowhere ([0041](adr/0041-name-and-identity-label-semantics.md)) | [SIMULATION.md §Person](SIMULATION.md#person), [§Name and identity labels](SIMULATION.md#name-and-identity-labels), [§Reproductive identity](SIMULATION.md#reproductive-identity), [§Temporal identity](SIMULATION.md#temporal-identity), [§Kinship](SIMULATION.md#kinship), [§Birth](SIMULATION.md#birth), [§Logical death](SIMULATION.md#logical-death) | [0016](adr/0016-temporal-identity.md), [0017](adr/0017-birth-transaction.md), [0018](adr/0018-logical-death.md), [0036](adr/0036-human-time.md), [0037](adr/0037-life-stages.md), [0040](adr/0040-reproductive-identity.md), [0041](adr/0041-name-and-identity-label-semantics.md) | `PersonLifecycleTest`, `BirthTest`, `LogicalDeathTest`, `TemporalIdentityTest`, `HumanTimeTest`, `LifeStageTest`, `KinshipTest`, `PersonCohortTest`, `ReproductiveIdentityTest`, `OptionalPersonNameTest`, `PersonNameSemanticsTest`, `PersonNameRepresentationShapeTest` |
| **Demographics and population authority** | The invariant that a settlement's population *is* its living identities; the load-time reconciliation; the authoritative queries; the one commit shape that moves a count beside a person; **the batched birth commit** — one canonical rule with two entry shapes, staged publication, and one rebuild per owning collection per window; **the demographic seam** — the read-only view a rule observes through, the ephemeral proposal vocabulary, and the commit that runs each proposal through a canonical transaction | Any demographic *policy*: fertility and mortality are authorized and registered, but their candidates, eligibility, ages, spacing, hazards, bands and cadence belong to `FertilityV1Policy` and `MortalityV1Policy` and to their rules — **not to `LifeStage`, whose `ELDER` is descriptive and is not the mortality authority** — and migration and ageing are still unauthorized and unregistered; the compatibility field's codec representation; the coverage view's arithmetic; **batched death** (a death is one person commit and one O(1) fact append, and `mortality` is now the caller that batches them) | [SIMULATION.md §The authoritative population](SIMULATION.md#the-authoritative-population), [§Batched birth](SIMULATION.md#batched-birth), [§The seam, and what is registered on it](SIMULATION.md#the-seam-and-what-is-registered-on-it), [`§fertility`](SIMULATION.md#fertility--every-thirty-days) | [0029](adr/0029-demographic-coverage.md), [0030](adr/0030-identity-scale-and-demographic-authority.md), [0034](adr/0034-cohort-identity-creation.md), [0035](adr/0035-demographic-authority.md), [0038](adr/0038-demographic-seam.md), [0042](adr/0042-batched-canonical-birth.md), [0043](adr/0043-fertility-v1-policy.md) | `SettlementPopulationAuthorityTest`, `DemographicTransactionTest`, `PopulationReconciliationTest`, `DemographicCoverageTest`, `DemographicSeamTest`, `BatchedBirthCommitTest`, `BatchedDeathCommitTest`, `FertilityV1Test`, `FertilityLongRunTest`, `MortalityV1Test`, `MortalityV1CompositionTest` |
| **Founding and world origin** | The discriminator that says whether a world has ever been recorded, the positive epoch and its derivation, the initial settlement, and the founding population — the count, the age bands and their apportionment, the spread of `birthAt` inside a band, the recorded biology, the initial spouse pairs and the initial households (`FreshWorld`, `FoundingPolicy`) | The *mechanism* that commits a founding population (`Founding` and `WorldSimulation.commitFounding`, [ADR-0047](adr/0047-batched-founding-commit.md)); any history fact — a world's beginning and a founder both write none; settlement naming (the initial settlement is created unnamed); the clock's meaning anywhere else, because a migration never touches one; and every demographic parameter: the fertility window the pairs are chosen inside is read from `FertilityV1Policy`, and neither hazard, neither window nor settlement capacity was tuned | [SIMULATION.md §What a world begins with](SIMULATION.md#what-a-world-begins-with), [§The clock](SIMULATION.md#the-clock) | [0046](adr/0046-founding-population-research.md), [0047](adr/0047-batched-founding-commit.md), [0048](adr/0048-fresh-world-bootstrap.md), [0049](adr/0049-founding-population-policy.md) | `FreshWorldTest`, `FoundingPolicyTest`, `FreshWorldFoundingTest`, `CampaignATurnoverTest` |
| **Households** | Household identity, membership and exclusivity (one household per person, one settlement per household), an optional home building, food-security memory | Food (the settlement's ledger owns it); kinship links (the person owns them); formation, splitting and dissolution (no policy exists) | [SIMULATION.md §Household](SIMULATION.md#household), [§A household remembers](SIMULATION.md#a-household-remembers-what-it-was-given) | [0014](adr/0014-households.md), [0026](adr/0026-household-food-security.md), [0027](adr/0027-shortage-episodes.md) | `HouseholdsTest`, `HouseholdFoodSecurityTest`, `FoodSecurityTest`, `HouseholdSummaryTest` |
| **Kinship** | Parent links, and one canonical spouse per pair with a deterministic orientation (the lower id owns it); the current pair's meaning — *both members alive*; and the append-only store of **ended pairs** (`EndedPair`, `EndedPairs`), which a death maintains | Any lifecycle other than a death ending a pair — no divorce, no separation, no adoption, no third state, **and no way to end a pair by hand**; whether a survivor may pair again *and at what rate*, which is B1.4.3's and is deliberately unanswered here; household membership; history facts; and **who may pair**, because the candidate conditions are `PairingV1Policy`'s and no canonical invariant may absorb them | [SIMULATION.md §Kinship](SIMULATION.md#kinship) | [0015](adr/0015-kinship.md), [0054](adr/0054-relationship-lifecycle.md) | `KinshipTest`, `BirthTest`, `RelationshipLifecycleTest` |
| **Pairing policy** | `PairingV1Policy` — the candidate conditions (living, one settlement, no canonical spouse, a recorded age, `>= 16` with **no ceiling**, one `MALE` and one `FEMALE`, no recorded kinship within four generations), the cadence, the hazard, the stream, and the ancestor intersection itself; `PairingSubsystem` — the one-pass creation-order matcher per settlement, the addressed draw, and **one** call to the canonical pair commit | The canonical spouse link and its storage shape (`Persons`), and the ended-pair store the person/kinship domain owns; anything about a pair **after** it exists — the end of a pair, whether it is ever a fact, whether a widow may pair again **and at what rate** — which is the relationship-lifecycle decision's and, for the rate, B1.4.3's; household movement, creation or merging, and any requirement that a pair share one, which is B2's; the demographic seam, because a pair allocates no identity and changes no population; and every number another policy owns, including `LifeStage`'s thresholds and `FertilityV1Policy`'s window | [SIMULATION.md §`pairing`](SIMULATION.md#pairing--every-twelve-thirty-day-windows), [§Kinship](SIMULATION.md#kinship) | [0051](adr/0051-pairing-from-a-cause.md), [0052](adr/0052-batched-canonical-pair-commit.md), [0053](adr/0053-pairing-v1-policy.md) | `PairingV1Test`, `PairingV1CompositionTest`, `BatchedPairCommitTest`, `KinshipTest`, `RelationshipLifecycleTest` |
| **Semantic location** | The one closed location per person, and its resolution (`AT_SETTLEMENT`, `AT_HOME`, `AT_WORK`) | Physical position (a projection); travel or in-transit state (does not exist); height or extent | [SIMULATION.md §Person](SIMULATION.md#person) | [0019](adr/0019-semantic-person-location.md), [0021](adr/0021-work-routine.md) | `SemanticLocationTest`, `WorkRoutineTest` |
| **Occupation** | One role per person and an optional logical workplace | Labour totals (derived from people, never stored); who is assigned what (no rule exists); wages, skills, hiring, production | [SIMULATION.md §Person](SIMULATION.md#person) | [0020](adr/0020-occupation.md) | `OccupationTest` |
| **Routine** | The daily phases derived from the clock, and the whole-world cohort commit at a phase boundary | Shift patterns, commute duration, what happens at work, per-role differences | [SIMULATION.md §Subsystems](SIMULATION.md#subsystems) | [0021](adr/0021-work-routine.md) | `WorkRoutineTest`, `MeasureWorkRoutineCostTest` |
| **Buildings** | Building identity, kind, owning settlement, the logical construction state, and the projection's own state | The blocks themselves (a bounded projection); who lives there (a household's `home`); whether one should exist (no demand rule exists) | [SIMULATION.md §Building](SIMULATION.md#building), [§Construction](SIMULATION.md#construction) | [0011](adr/0011-building-projection.md), [0012](adr/0012-logical-construction.md), [0013](adr/0013-batched-projection-apply.md) | `BuildingsTest`, `BuildingConstructionTest`, `BuildingProjectionTest`, `BuildingProjectionBatchTest` |
| **Construction** | The hourly advance of construction on simulated time, and the gate that holds projection until it completes | Materials, labour, cost or demand (nothing consumes anything to build); the projection itself | [SIMULATION.md §Construction](SIMULATION.md#construction) | [0012](adr/0012-logical-construction.md) | `BuildingConstructionTest`, `BuildingConstructionGameTest` |
| **Resources** | The per-settlement ledger of integral quantities, its exact arithmetic, and its refusals that leave the world untouched | Who eats or spends (food and households own that); production (the harvest owns it); ownership below a settlement (does not exist); any physical item, stack or inventory | [SIMULATION.md §Resources](SIMULATION.md#resources) | [0022](adr/0022-resource-ledger.md) | `ResourceLedgerTest`, `ResourceAccountingTest` |
| **Food** | The daily harvest formula, the flat per-member daily demand, the allocation rule and its tie-break, household food-security memory, the food-stress view | Any **consequence** — nothing hungers, sickens, dies, grows or shrinks because of a shortage; population (a projection); what a place can really support | [SIMULATION.md §`food-production`](SIMULATION.md#food-production--every-in-game-day), [§`household-consumption`](SIMULATION.md#household-consumption--every-in-game-day), [§A settlement sees its own shortage](SIMULATION.md#a-settlement-sees-its-own-shortage) | [0023](adr/0023-food-production.md)–[0028](adr/0028-settlement-food-stress.md) | `FoodProductionTest`, `HouseholdConsumptionTest`, `HouseholdFoodAllocationTest`, `HouseholdFoodSecurityTest`, `SettlementFoodStressTest` |
| **History** | The append-only list of facts and the three fact types that exist | Ordinary state movement (a fact per tick or per drift is a bug); any state that can be *rebuilt* from history; reading history in parts (paging and an index are deferred) | [SIMULATION.md §History](SIMULATION.md#history) | [0006](adr/0006-world-history.md) | `WorldHistoryTest`, `SettlementFoundedTest` |
| **Persistence** | The file and its schema version, the migrations, the durability contract, the prepared-save pipeline, the generation fence, and the load path | Any domain rule or business logic; the decision *when* to flush (the server lifecycle calls it); any authority over logical truth | [PERSISTENCE.md](PERSISTENCE.md) | [0003](adr/0003-persistence.md), [0031](adr/0031-persistence-scale.md), [0032](adr/0032-save-stall.md), [0033](adr/0033-prepared-monolithic-persistence.md) | `SimulationDataCodecTest`, `SimulationDataMigrationsTest`, `SimulationDataRoundTripTest`, `SimulationPersistenceServiceTest`, `PreparedSaveFileTest` |
| **Projection and materialization** | Realising a logical object physically: projection epochs, block placement, conflict recording, and the player-interest policy that drives it | Any logical or demographic truth; whether an object exists; block removal beyond a declared projection; a position of record | [MATERIALIZATION.md](MATERIALIZATION.md) | [0011](adr/0011-building-projection.md), [0013](adr/0013-batched-projection-apply.md), [0019](adr/0019-semantic-person-location.md), [0021](adr/0021-work-routine.md) | `PersonInterestTest`, `PersonProjectionMetadataTest`, the [in-game tests](TESTING.md#in-game-tests-the-physical-person-death-boundary) |
| **Operator surface and diagnostics** | The gamemaster-gated command tree, and the read-only derived views it prints | Any state of its own; any mutation that is not a domain operation it calls; any rule the simulation does not already have | [README.md §Server commands](../README.md#server-commands) | [0008](adr/0008-admin-commands.md) | `SimulationCommandsTest`, `BuildingSummaryTest`, `HouseholdSummaryTest` |

## The contracts

A contract is a boundary between two owners. Each one below states only the durable semantics: who owns
truth, what each side may observe, what each side may mutate, and what neither owns.

### Simulation ↔ Minecraft

- **Truth is the core's.** `:simulation` holds the world model, the clock and every canonical record;
  `:neoforge` holds adapters and wiring, and no simulation rule lives in it.
- **The core may observe nothing physical.** `WorldView` is its only port, it is deliberately
  collection-free so a global scan cannot be expressed, and `isChunkLoaded` uses `hasChunk`, which never
  loads. No subsystem calls it at all today.
- **The glue may mutate physical state, and only physically.** It projects blocks and entities, commits
  the durable file, and translates a real entity death into one epoch-fenced logical death.
- **Neither owns the other's answer.** No logical progression may depend on chunks, players, entities or
  render distance, and no physical snapshot may be written back over a logical record.
- Checked by `:simulation:checkNoMinecraftReferences` on `check`, and by
  [ADR-0002](adr/0002-module-boundaries.md)'s rule that logic testable without a game lives in
  `:simulation` or is in the wrong module.

### People ↔ settlements and demographics

- **The identities own who exists.** A settlement's population is a *projection* of its living `Person`
  records; the stored count is compatibility storage, not authority.
- **A settlement may observe** the identities that belong to it, and derives its count from them.
- **Only three things may move a count**: the commits that create or kill a person, the cohort commit,
  and the load-time reconciliation. Nothing else — and a change that would take a count below zero is
  refused rather than clamped.
- **A person is created with an unknown birth time, and that is the creation contract rather than an
  oversight.** `PersonDraft` carries a name, a settlement and a biological classification and nothing
  else, because a birth time is a fact about a past the bulk path did not witness. **The consequence is
  that an operator-created person is inert to both autonomous demographic rules** — Fertility V1
  refuses an unknown age, and Mortality V1 gives it the documented fallback hazard — so "a world begins
  with people" is not a question about which policy to write but about how an identity comes to have an
  age at all. That is [ADR-0046](adr/0046-founding-population-research.md)'s subject, and it is
  **unimplemented**: no production code creates a dated person outside a birth transaction.
- **The reconciliation owns the one compatibility boundary**: a file whose stored count disagrees with
  its identities is corrected as it loads, reported per settlement, creating and deleting nobody.
- **Neither owns demographic policy.** A demographic rule decides and only a canonical transaction
  commits, so a cadence never moves a count on its own — `Roadmap II / Campaign A` owns that policy and
  it now has **two rules registered, `fertility` and `mortality`**
  ([ADR-0035](adr/0035-demographic-authority.md),
  [ADR-0043](adr/0043-fertility-v1-policy.md), [ADR-0044](adr/0044-mortality-v1-research.md)). Its first
  rule's research was blocked behind three prerequisites and **all three now exist**: a person's stored
  reproductive biology ([ADR-0040](adr/0040-reproductive-identity.md)), the fact that a person a rule
  creates may have no name ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)), and a batched
  birth commit ([ADR-0042](adr/0042-batched-canonical-birth.md)). Death has the matching mechanism
  ([ADR-0045](adr/0045-batched-canonical-death.md)) and **now the rule that calls it**, so the second
  half of generational turnover is closed: a world can gain a person and lose one on the same
  boundary.

### Demographic policy ↔ canonical person transactions

- **Policy decides; the canonical transactions mutate.** A demographic rule observes the world through
  `SimulationContext.demography()` and records `DemographicTransition` proposals; only
  `WorldSimulation` runs them, through `birthPerson` or `recordLogicalDeath`. There is no second way for
  anyone to create or end a person, and the seam is what makes that structural: it is handed immutable
  records, so a rule written against it has no collection to write into.
- **A window of births is one rule, and the seam batches only contiguous runs of the same kind.** The A3
  contract is that proposal order is the only ordering there is, so the seam commits a maximal contiguous
  run of births as one batch and a maximal contiguous run of deaths as another; a transition of the
  other type starts a new run. A death proposed before a birth still refuses that birth, and a birth
  proposed before a death is unaffected by it, because each run is judged against the state the earlier
  runs left ([ADR-0042](adr/0042-batched-canonical-birth.md),
  [ADR-0045](adr/0045-batched-canonical-death.md)).
- **A single death and a window of deaths are the same rule.** `recordLogicalDeath` delegates to
  `commitDeathBatch` rather than re-implementing it, so the refusal vocabulary, the preserved metadata
  and the population decrement have one owner. **A batch owns nothing the single death did not**: it
  allocates no identity, writes no household, spouse or parent record, and appends one `PersonDied` per
  accepted death rather than a summary. The only thing it owns that a single death could not is the
  *repeat* — a person accepted earlier in the same run is already dead when their second proposal is
  judged — and that is refused with the same message a repeat across separate calls receives.
- **Death is a terminal transition, not a deletion, and a rule may not clean up after it.** A dead
  identity keeps its id, name, settlement, birth time, **all kinship including the canonical spouse
  link**, location and last occupation; it keeps its place in `Household.members`, which is a
  historical affiliation rather than a roster. Only `HouseholdConsumptionSubsystem.livingMembers`
  filters by liveness, so a dead member consumes nothing. No mortality policy may clear a spouse link,
  remove a member, or revise a parent edge: those are Campaign B's and Campaign C's subjects, and a
  rule that tidied them would destroy facts the model keeps on purpose
  ([ADR-0044](adr/0044-mortality-v1-research.md)). **A batch of deaths writes none of them either**:
  `commitDeathBatch` touches `Persons`, `Settlements` and `WorldHistory`, and nothing else, so a
  hundred deaths rebuild the people once and leave every household, spouse edge and parent edge
  byte-identical ([ADR-0045](adr/0045-batched-canonical-death.md)).
- **A cause of death is owned by nothing, because no system knows one.** `PersonDied` carries a time
  and a retained person and **no cause**, and a background mortality rule records none. Age is an
  input to *risk* and never a cause: a person selected by a rising age hazard has not been established
  to have died of old age, and `OLD_AGE`, `DISEASE`, `NATURAL_CAUSES` and `STARVATION` are names a
  background rule is forbidden from using, because each names a system that does not exist yet and will
  need the name for itself.
- **A proposal is not state.** It is ephemeral, persisted nowhere, and changes nothing by itself; a
  proposal that is refused leaves no identity, no membership, no count change, no biological
  classification and no fact behind. A proposal **carries the newborn's stated classification**, because
  a rule that must assert it had nowhere else to assert it, and **carries the newborn's name or its
  absence**, because a rule cannot know what a person it has not yet created is called and must not
  invent one. The seam interprets neither, and the commit draws neither
  ([ADR-0040](adr/0040-reproductive-identity.md), [ADR-0041](adr/0041-name-and-identity-label-semantics.md)).
- **A founder is not a birth, and the difference is now made of three pieces that each own one thing.**
  A founding population is initial state: identities with a known `birthAt` and **no `PersonBorn` fact**,
  because a fact asserts a birth the simulation witnessed
  ([ADR-0017](adr/0017-birth-transaction.md)) and the world did not witness these. The creation shape is
  `Persons.createFounders`, a third shape beside `createCohort` (no birth time) and `createBornBatch`
  (one shared birth time, parents required); the host settlement a fresh world did not have is the
  bootstrap's ([ADR-0048](adr/0048-fresh-world-bootstrap.md)); and who the population *is* — how many,
  how old, what biology, who is paired, who shares a home — is the founding policy's
  ([ADR-0049](adr/0049-founding-population-policy.md)). See §*Founding ↔ the rest of the world* for the
  boundary between them.
- **The kernel owns when a rule runs and the rule owns what it decides.** Cadence is the ordinary
  `Subsystem` contract — one rule declares its own `intervalTicks()` and `order()` — so there is no
  demographic tick, no coordinator and no rule registry. **Three rules are registered, `pairing` then
  `fertility` then `mortality`**, and each is an ordinary subsystem: no coordinator, no registry and no
  policy DSL around any of them. The two demographic rules reach the world through the seam like any
  other rule would; `pairing` **does not use the seam**, because a pair is not a demographic identity
  transition and a second seam for relationships would be the generalized infrastructure this era
  forbids — it calls the canonical pair commit directly ([ADR-0053](adr/0053-pairing-v1-policy.md)). Randomness is the
  kernel's existing address, `draw(bound, stream, subjectId)` at the current tick, so a rule's decisions
  are reproducible and independent of the order it visits people in. **The order between them is
  enforced rather than documented**: the whole chain is derived rather than written —
  `PairingSubsystem.ORDER` from household consumption's, `FertilitySubsystem.ORDER` from pairing's,
  `MortalitySubsystem.ORDER` from fertility's — and `WorldSimulation` refuses a registration
  list that is not non-decreasing in it — so the tie-break that makes a pair formed at a shared boundary
  visible to fertility, and the one that keeps a same-window birth from being refused against a dead
  parent, cannot be reversed by a later editor.
- **Neither side may read the physical world.** The seam holds no `WorldView` and no `Buildings`, so a
  birth or a death cannot depend on a loaded chunk, an entity or a player being near
  ([ADR-0038](adr/0038-demographic-seam.md)).
- **The birth transaction records parentage; it does not judge compatibility.** "These are the two
  recorded parents of this person" is the transaction's claim and the whole of it, because the same
  transaction also serves a founding population, operator tooling and imported history, and only one of
  those four callers has a notion of biological compatibility. "These two people could biologically
  conceive under Fertility V1" is a **policy predicate** over two persons' stored biology and ages, owned
  by the fertility rule and by no one else. The two are separate invariants and a world may legitimately
  hold a birth that only the transaction accepts — from a founding, an import or a command — and that
  record is not a defect to be repaired
  ([ADR-0040](adr/0040-reproductive-identity.md)).
- **The fertility rule owns eligibility, and owns nothing else.** Who is a candidate, how old they must
  be, how long a pair must wait, how likely a conception is, what a child is called and what its
  biology is are **all** the fertility rule's, and none of them is anybody else's. Concretely, the
  following are the rule's alone and the transaction's to execute but not to decide: the age window
  `[16, 45)`, the 730-day spacing interval, the 30-day cadence, the flat base hazard, the even split of
  a newborn's classification, and the absence of a name. The rule reads the biology it needs and nothing
  else, and **its insufficiency verdict is about the model**: `BIOLOGY_INSUFFICIENT` means Fertility V1
  cannot establish natural-conception eligibility from what is recorded, and is never a claim that a
  person cannot reproduce ([ADR-0043](adr/0043-fertility-v1-policy.md)).
- **The rule owns no state at all.** No cooldown, no candidate list, no counter, no refusal reason, no
  fertility field on any record, no schema version. Every piece of state it appears to have is derived
  from the world — the most recent child from the parent links the birth transaction wrote, the window
  from the clock — and **the committed child is the memory** that makes a re-evaluated window harmless
  and a restart at a boundary safe. A demographic rule that persisted its own bookkeeping would own a
  second copy of something the world can already say.
- **Campaign boundaries the rule may not cross.** It forms **no pair** (household formation and
  splitting are Campaign B's), reads **no food security** (scarcity consequences are Campaign C's), has
  **no pregnancy** and no gestation, and models **no frequency** for a reproductive development outside
  the two typical ones. A world whose fixed pairs age out therefore stops producing children, and that
  end state is specified rather than repaired.
- **Reproductive biology is a person's own stored fact, and it is descriptive.** It belongs to the person
  record, it is unknown rather than absent-forever, it is never inferred from a name, a parent slot, a
  spouse position, a household role or an occupation, and it is **not** gender, not a social role and
  not a legal status — no rule may read eligibility of any kind off it, exactly as none may be read off a
  life stage. It is also **not a capability**: there is no `canPregnant()` and no stored "may conceive",
  because a capability is this value combined with an age, a health state and a window, all of which move,
  and persisting it would store a derived value free to disagree with its inputs. Whoever creates a person
  states the value or states that it is unknown; **the creation APIs never pick one**, and no value is
  derived from the parents either ([ADR-0040](adr/0040-reproductive-identity.md)).
- **One owner per fact, so no second copy can disagree.** The classification is stored once, on the person,
  and `PersonBorn` reaches it by snapshotting that person rather than by carrying a field of its own. A
  pair's compatibility is a *derivation over two person facts* and is therefore policy, which is why
  nothing persists it.

### Identity and labels

- **`PersonId` is the whole of machine identity; a name is a label, and the two are never confused.**
  Every collection that holds people is keyed by the id, `Person` is never a `Set` member or a map key, the
  physical projection's entire link back to a person is `(PersonId, projectionEpoch)`, and no operation
  derives an identity from a name, a hash of contents or the clock
  ([ADR-0010](adr/0010-deterministic-randomness.md), [0041](adr/0041-name-and-identity-label-semantics.md)).
- **Names are not unique, and no code path may make them so.** Two people may carry the same name — that is
  the normal case in a real world, and it is the same decision [ADR-0004](adr/0004-settlements.md) reached
  for settlements. Identity is the id, so a uniqueness rule would be a new invariant invented to solve a
  problem no caller has.
- **A name is never derived, and nothing is derived from it.** Not from a name, a parent slot, a spouse
  position, a household role, an occupation, a settlement or an age; and not into a capability, an
  eligibility, a relationship or an identity. A name is what somebody who knows the person supplies.
- **The model has no source of names, and owns no naming policy.** No generator, no list, no culture,
  language, religion or ethnicity, no given/family/lineage structure, no patronymic, matronymic, clan
  name, title, alias or nickname, no transliteration, and no rename operation. **A technical label is
  never written into a field whose contract says "name"**: a display label is *derived from the id at
  render time* and written nowhere
  ([ADR-0041](adr/0041-name-and-identity-label-semantics.md)).

### Founding ↔ the rest of the world

- **A founding plan is a request and owns nothing.** `Founding` carries the founders, their household
  groupings and their spouse pairs, and decides none of them: no founder count, no age
  distribution, no sex ratio, no pair fraction, no household size. Who the population *is* is the
  caller's assertion, and the model's job is to check that the assertions are coherent and commit them
  exactly as given ([ADR-0047](adr/0047-batched-founding-commit.md)).
- **Founding is not the seam, and a rule may not propose a founder.** A founder predates the record,
  so there is no observation to propose one from; `commitFounding` is a domain transaction on
  `WorldSimulation`, sitting beside `birthPerson` rather than on `SimulationContext.demography()`.
  Nothing in a demographic window may call it.
- **`Persons` owns the identity and the canonical spouse link; `Households` owns membership;
  `Settlements` owns the count; history owns nothing here.** The transaction publishes each of those
  in that order, and because the first is staged before any of them, no step after it can refuse.
  **There is no transaction manager** — the argument that publication cannot fail is written out per
  step, as it is for a batched birth, rather than generalized into infrastructure.
- **Founding is all-or-nothing, and that includes identity.** A refused plan consumes no
  `PersonId`, so a corrected one allocates the ids the failed one would have. This is what separates
  it from a demographic window, which commits what it can and reports the rest.
- **A founder reference is plan-local and is owned by nothing.** `Persons.FounderRef` is a position in
  the plan's own founder list; it is not a second identity, is never persisted, and never appears on
  a person. Ids are allocated in founder order, so ordinal <i>n</i> is the <i>n</i>-th id, and **no id
  is ever reserved to seed a plan**.
- **No owner records that a person is a founder.** Not `Persons`, not history, not the save file, and
  not the schema version. Being a founder is provenance of world initialization rather than a
  property of the person, so a committed founder is indistinguishable from anybody else under every
  contract on this page. **Whether and when a world is founded** — the epoch, the settlement that
  hosts the founders, and the create/load discriminator — belongs to the beginning and to nobody else,
  and that beginning exists ([ADR-0048](adr/0048-fresh-world-bootstrap.md),
  [0049](adr/0049-founding-population-policy.md)): `FreshWorld.begin` creates the epoch, the settlement
  and the founding population in one call, **with no save request inside it**, and it is this
  transaction's only automatic caller.
- **The commit refuses a world that already has people**, so it can never inject strangers into a
  living civilization. That is a safety invariant of the transaction, not the activation rule: the
  activation rule is whether this world has ever been recorded ([ADR-0048](adr/0048-fresh-world-bootstrap.md)),
  so a world with a document, a settlement and nobody in it is still not founded — and a rule, a
  command, a migration and a load path all call none of this.
- **A pair is a canonical relationship and not a fertility claim.** Founding establishes the stated
  link and applies no biological compatibility, because whether two people could conceive is fertility
  policy's predicate ([ADR-0043](adr/0043-fertility-v1-policy.md)). A household states co-residence
  and implies no kinship, and **"no parent links" means the parents are unknown, not that the person
  had none**.

### Households and kinship

- **A household owns membership; a person owns their links.** `Household.members` is the canonical
  membership list, and kinship (parents, one spouse) lives on the `Person` record with a deterministic
  orientation — the lower id owns the link.
- **Exclusivity is a contract, not a convention.** A person belongs to at most one household, and a
  household belongs to exactly one settlement; both are refused rather than reconciled.
- **A household may observe** its members and its home building; it may not move a person in or out,
  because no formation or dissolution rule exists.
- **`Persons` owns the canonical pair commit, and no rule writes a spouse link itself.** A window of
  pairs is established through `establishSpousesBatch`, which publishes every accepted link in one
  rebuild; `establishSpouse` is that operation with one request, so there is one validation rather than
  two. The transaction owns **existence and exclusivity** — both people exist, they are not one person,
  and neither already holds a canonical spouse, alive or dead — and it owns the storage shape: one link,
  on the lower id, with the reverse answer derived. It owns nothing else, deliberately: **age, known
  age, biological compatibility, settlement, household and kinship depth are a pairing rule's candidate
  conditions**, so no policy may push them into the commit and no commit may absorb them from a policy.
  The rule that proposes pairs through this operation is
  [`pairing`](SIMULATION.md#pairing--every-twelve-thirty-day-windows), and it decides **only** which pairs
  to state: it never writes a link itself, and it moves nobody, creates no household and records no fact
  ([ADR-0052](adr/0052-batched-canonical-pair-commit.md), [ADR-0053](adr/0053-pairing-v1-policy.md)).
- **A pair that has ended is the person/kinship domain's too, and it is not a new owner.** The contract
  could not previously say a pair is over: the commit's exclusivity clause read the field as *current*
  while nothing could clear it, so a survivor was refused forever. B1.4.2 built the decided direction —
  the current link unchanged, meaning *a pair whose members are both alive*, and an ended pair as one
  record in a narrow, append-only store the domain owns beside the people — so the exclusivity clause
  now refuses only a pair that is *currently* held, and a partner's death is the one operation that
  clears a link and archives it ([ADR-0054](adr/0054-relationship-lifecycle.md) §§4, 8). **No resource
  is registered to maintain the store**: an owner is not a scheduled pass, and the store is written only
  inside the death commit. What must not happen is fixed by the contract above: the ended store may not
  become a second copy of the current link, and it may not absorb a candidate condition from a policy.
- **Neither owns food.** A household has a demand and a food-security memory of what it was allocated;
  the settlement's ledger is what was actually spent.

### The clock ↔ human time

- **The clock owns ticks and the world's day length; the person domain owns what they mean for a life.**
  `HumanTime` reuses `SimulationTime.TICKS_PER_DAY` rather than restating it, so a human day and a
  simulation day cannot drift apart, and it adds only the units the world does not have: a year of 365
  days, and an age.
- **Nothing interpreted is stored.** A birth tick is stored; a day lived, a year lived and an age are
  derived on every read, so a change to the year length changes no persisted record and needs no
  migration.
- **Neither side may acquire a cadence.** Time passing ages nobody: there is no aging subsystem, no
  birthday queue and no cached age, and a rule that wants to act on an age asks for it when it runs
  ([ADR-0036](adr/0036-human-time.md)).
- **A stage is a reading of the age, and it belongs to the person domain too.** `LifeStage` derives
  `CHILD`, `ADULT` or `ELDER` from a `HumanTime.Age` and nothing else, so a stage cannot disagree with the
  age it came from, and the two constants that define it live beside the age rather than on the clock. Age
  dependency is that stage's one narrow reading — an unknown birth is an unknown dependency, never
  `false` — and no behaviour (fertility, work, health, retirement, eligibility of any kind) may be read off
  a stage ([ADR-0037](adr/0037-life-stages.md)).

### Occupation ↔ routine and location

- **Occupation owns one role and an optional workplace.** Labour is *derived* from living people and is
  never stored, so there is nothing to keep in sync.
- **Location owns one closed reference per person**, and the routine is what changes it: two phases
  derived from the clock, committed as one whole-world batch at the boundary.
- **A workplace is a building reference, and may never require that building to be loaded.** The work
  location is a home location one reference shorter, deliberately.
- **None of the three owns labour totals, shifts, commute time, or the physical person** — the last is
  the projection's.

### Food and resources

- **The ledger owns quantities; food owns the rules that move them.** The harvest credits, consumption
  debits, and both go through the same batched whole-world commit that is atomic as a whole.
- **Resource arithmetic is exact and refusing**: an insufficient debit leaves the world untouched rather
  than going negative, and that refusal is a contract every later economy-critical caller inherits.
- **The ledger does not know who ate.** Allocation is derived on demand and persisted nowhere; what a
  household keeps is its own memory of the result.
- **Nothing owns a physical resource**: no item, stack, container or inventory is behind any of it.

### Food ↔ households

- **A household's demand is per living member**, and the settlement's pool pays it; the household
  observes an allocation, never the ledger's internals.
- **The order is checked, not assumed.** Production and consumption share the daily boundary and declare
  consecutive `order()` values, so the world refuses to start if they are registered backwards rather
  than quietly eating yesterday's harvest.
- **A shortfall is not a failure.** It is recorded, summed over the episode and exposed as a view; no
  consequence follows from it yet, and that refusal is the boundary Campaign C of `Roadmap II` exists to
  change deliberately.

### Persistence ↔ simulation

- **The server thread owns canonical mutation; the file owns durability.** A capture is a frozen
  generation — the clock, the seed and the list instances the collections already hold — and a worker may
  only ever read one.
- **The worker never owns truth.** It validates, encodes, compresses and writes a candidate; the server
  thread promotes it at a flush, and an older candidate may never become authoritative over a newer
  committed generation.
- **Simulation rules never read the file.** Persistence is durability, not business logic: no gameplay
  outcome may be decided by what is on disk.
- **A whole logical operation is durable all-or-nothing**, and a save cannot capture a half-applied one,
  because a transaction publishes by replacing whole immutable snapshots in one commit.
- The full ownership table is [PERSISTENCE.md §Who owns what](PERSISTENCE.md#who-owns-what).

### Projection ↔ canonical logical state

- **Projection is one-way, additive and bounded.** It may make the world *look like* the model; it may
  never become the model.
- **A conflict is recorded, not resolved.** Whether a building's blocks and its logical record agree is a
  question the documents answer explicitly rather than a bug to be silently repaired.
- **An epoch fences every outcome.** A physical event applies to the projection it was observed in, or it
  does not apply, so a stale entity can never kill a person who has since been projected again.
- **No economic or resource side effect may live here.** If making the world look like the model changes
  what the model can support, that belongs in the model, as a domain operation.

## Why there are no per-module documents

This was evaluated rather than assumed, and the answer was **no module documents**, for two reasons: the
domain documentation above is *conceptual* and already covers every domain, and the one thing it does not
name — the glue's own classes — is already listed one line each in
[ARCHITECTURE.md §The shape of the thing](ARCHITECTURE.md#the-shape-of-the-thing), which is the right
place for it because their whole job is the boundary described above.

A module document would have to say something one of those two does not, and if it did, that would be a
sign the fact belongs in the domain documentation instead. **A directory does not earn a document by
existing.** If a real ownership boundary later becomes impossible to understand without reconstructing it
from code and ADRs, that is the point at which a module document is earned — and it should say what the
code cannot.
