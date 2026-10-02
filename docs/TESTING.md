# Testing

Five layers, deliberately separated by cost. The cheap ones run on every change; the expensive ones
exist to catch the class of mistake the cheap ones cannot see.

This document is about **invariants, not implementation details**. A test that pins how a class is
written will fail on a harmless refactor and pass through a behaviour change; a test that pins an
invariant catches the change that matters. Every group of tests below is therefore headed by the
property it defends, and the properties are what the suite is for. The model they describe is in
[SIMULATION.md](SIMULATION.md); the policy they serve is in [ARCHITECTURE.md](ARCHITECTURE.md).

| Layer | Where | Cost | Catches |
| --- | --- | --- | --- |
| Core unit tests | `:simulation:test` | ~45 s, no game | world model, validation, identity, chronology, migrations, projection, determinism |
| Glue integration tests | `:neoforge:test` | seconds, Minecraft on the classpath, no game | the real codec/NBT/migrations, command surface, and pure person-interest policy/ownership decisions |
| Measurement harnesses | `:simulation:performanceTest` | ~4 min and 4 GB, plus ~5 min for the A6.5 target-scale decade | the *numbers* in [PERFORMANCE.md](PERFORMANCE.md), and the correctness of what they measure |
| In-game tests (GameTest) | `:neoforge:runGameTestServer` | minutes, a server in a world | the real entity-death event, adapter boundary and logical result in a loaded world |
| Dev-server verification | `:neoforge:runServer` + RCON | minutes, manual | the whole thing: mod loads, ticks, persists, reloads |

```bash
./gradlew :simulation:test            # fast lane; run this constantly
./gradlew :neoforge:test              # persistence, commands and interest policy
./gradlew build                       # correctness, glue, boundary check. No large fixtures.
./gradlew performanceTest             # the committed measurement harnesses; slow, needs 4 GB
./gradlew :neoforge:runGameTestServer  # actual Minecraft entity death in a world
```

## Correctness and measurement are different tasks

The measurement harnesses — the `Measure*CostTest` classes that build 100,000-settlement and
million-person fixtures — live in their own source set, `simulation/src/performanceTest/java`, and
run under `performanceTest`. They are **not** part of `build` and **not** part of `check`.

They are not a separate *kind of assertion*; several of them assert real correctness properties of
what they measure, and a failure fails `performanceTest` and nothing else. What separates them is
what they need in order to run at all:

| | `:simulation:test` | `:simulation:performanceTest` |
| --- | --- | --- |
| Source set | `src/test/java` | `src/performanceTest/java` |
| Test cases | 1,172 (945 in `:simulation:test`, 227 in `:neoforge:test`) | 80, across 37 harness classes |
| Worker heap | Gradle default, `-Xmx512m` | `-Xmx4g` |
| Runs on `build` | yes | no |
| Duration from clean | ~45 s | ~4 min |

**Why a source set rather than a heap setting.** The harnesses lived in `src/test` until the fourth
of them exhausted the ordinary test executor, and the symptom was an `OutOfMemoryError` reported as
a *dead test executor* — not a failing test, and not even a named one. The first fix was to raise
`maxHeapSize` on `test` to 4g. That was the wrong fix, and the reason is worth keeping: it made
every ordinary build reserve 4 GB to run assertions that never allocated a gigabyte, and it left the
harnesses' own appetite as an unstated property of a task whose name says "correctness". Moving them
puts the requirement where it is visible — on the task that needs it — and makes the split
structural, so it cannot rot one class at a time the way a filter, a tag or a per-class `exclude`
can.

The 4 GB is *measured*, not assumed: with the line removed, every harness dies with
`OutOfMemoryError: Java heap space` at 512 MB. That is a real requirement of the committed
fixtures, not a guess, and it is stated on the task that has it.

GameTest behaviour is unchanged: `neoforge/src/gametest` and the `neoForge.unitTest` wiring were
not touched by this split, and GameTest never ran on `build` — it still requires
`./gradlew :neoforge:runGameTestServer`. The Minecraft-reference boundary check also still runs on
`check`; it scans `build/classes/java/main`, which the split does not affect.

## The harnesses' assertions, audited

Splitting the harnesses out would have quietly weakened `build` if any of them had been the *only*
place a correctness invariant was checked. They are not, and the audit below is the evidence rather
than the claim: every harness was read, every assertion classified, and every correctness claim
traced to a small-form test that runs on `build`.

**The classification rule used.** An assertion is a *correctness invariant* if it states behaviour
that must hold at any scale — a refusal that must be refused, a record that must be written, a
result that must equal its sequential equivalent. It is *measurement sanity* if it only establishes
that the benchmark measured what it claims: that the fixture really held 100,000 records, that the
harness's own re-derivation of a formula actually walked the whole world, that an allocation sample
was nonzero.

| Harness | Correctness invariants it asserts | Already covered on `build` by |
| --- | --- | --- |
| `MeasureKinshipCostTest` | a deep ancestry cycle is rejected, without mutating the candidate parent | `KinshipTest.rejectsSelfDuplicateMissingThirdParentAndDirectAncestryCyclesWithoutMutation` |
| `MeasureBirthCostTest` | a refused birth creates no person and appends no fact; the born person really has its parents, birth time, household and `PersonBorn` fact, in memory and after a reload | `BirthTest.aDeadPersonCannotBeRecordedAsAParent`, and the round-trip assertions in `BirthTest` |
| `MeasureLogicalDeathCostTest` | a repeated death is refused and appends no second fact; a death retains the identity, stamps the fact at the current tick and leaves an unknown birth time empty | `LogicalDeathTest.repeatedLogicalDeathAppendsNoSecondFact` |
| `MeasureOccupationCostTest` | `workersIn`, `workersOfKind` and `workersAtWorkplace` return exactly the right people; an unassigned person is in no labor query; an unknown workplace has none | `OccupationTest.aDeadWorkerIsExcludedFromEveryLaborQueryButKeepsTheirRecord` |
| `MeasureSemanticLocationCostTest` | an `at_home` location resolves to the home's logical anchor, an `at_settlement` one to the settlement's, and both survive abstraction and reload | `SemanticLocationTest.settlementAndHomeLocationsSurviveAbstractionAndSaveReloadWithoutInferringResidence` |
| `MeasureTemporalCostTest` | advancing time replaces no person record and changes no person | `TemporalIdentityTest.temporalIdentityLeavesKinshipHouseholdsAndProjectionStateUntouched` |
| `MeasureWorkRoutineCostTest` | every member of a cohort is actually moved, the cohort commit preserves creation order, and every worker resolves to their workplace's anchor | `WorkRoutineTest.theBatchCommitMovesACohortAndPreservesCreationOrder` |
| `MeasureResourceLedgerCostTest` | a refused debit leaves the whole settlement record identical, not merely the number; a credit is an exact addition | `ResourceAccountingTest.anOverdraftIsRefusedAndLeavesTheLedgerExactlyAsItWas` |
| `MeasureFoodProductionCostTest` | production is `min(laborers x rate, capacity)`, and the yield reaches the ledger | `FoodProductionTest.theFormulaIsTheMinimumOfALaborTermAndACapacityTerm` |
| `MeasureHouseholdConsumptionCostTest` | demand is one unit per living household member, the debited amount is `min(demand, available)`, and a settlement never goes negative | `HouseholdConsumptionTest.sufficientFoodIsDebitedExactlyAndExactStockReachesZero` |
| `MeasureHouseholdFoodAllocationCostTest` | an abundant store fulfils every household with no shortfall; a scarce one divides proportionally; the allocations sum to what was consumed | `HouseholdFoodAllocationTest.aStoreThatCoversTheDemandGivesEveryHouseholdAllOfIt` and the invariant cases beside it |
| `MeasureFoodSecurityCostTest` | the batch and the single-record loop leave identical households; every household is written a result; a first short day starts a streak at one and a known one-day episode, a fed day at zero and no episode; and a second day accumulates both totals rather than restarting them | `HouseholdFoodSecurityTest.theBatchEqualsTheSameResultsAppliedOneAtATime` and the first-day cases beside it |
| `MeasureSettlementFoodStressCostTest` | both derivation shapes produce the same view; the fixture's one short household of two has two affected living members, an exact known episode, and a three-day streak | `SettlementFoodStressTest` and the world-level cases beside it |
| `MeasureDemographicCoverageCostTest` | both derivation shapes produce the same view; the fixture's per-settlement mixture reads four living identities (three householded, one not) and two retained dead identities, and its aggregate is the identity count rather than the stale hundred the file holds, so the gap is zero | `DemographicCoverageTest` — the fixture used to assert a gap of 96 against an aggregate of 100, which is what an unreconciled file reads; after E4.2 the world reconciles as it loads, so the harness asserts the reconciled shape and [PERFORMANCE.md](PERFORMANCE.md#measured-the-demographic-coverage-view-and-the-two-indexes-it-did-not-earn) records the run that changed under the old one |
| `MeasureIdentityFootprintCostTest` | every scale really built the identities, households, buildings and facts it reports, and the realistic mixture really is more than the bare one it is compared against | `SimulationDataRoundTripTest`, `HouseholdsTest` — the fixture is restored through the same constructors, so an inconsistent mixture throws at construction |
| `MeasureIdentityPersistenceCostTest` | the document shares the live model's immutable people list rather than copying it, and it holds every identity it was given | `SimulationDataRoundTripTest.theSameDocumentReloadsIntoTheSameWorld` |
| `MeasureCohortCreationCostTest` | every identity of every measured cohort exists, in request order, with contiguous ids above the population that was already there, in the settlement it was drafted for and with no birth time | `PersonCohortTest` — order, uniqueness, refusal and non-fabrication are asserted in the correctness suite, and the harness asserts the same shape on the larger fixture it times |
| `MeasurePopulationDerivationCostTest` | the two derivation shapes agree settlement by settlement, their counts equal the settlements' own stored populations, and the living identities are all accounted for with none of the dead counted | `PopulationReconciliationTest`, `SettlementPopulationAuthorityTest` — the production pass is the grouped shape this harness prices, and both suites assert the count it produces equals the living identities |
| `MeasurePopulationReconciliationCostTest` | the loaded world's stored population equals its living identities settlement by settlement, exactly one correction is reported per settlement that disagreed with both numbers, no identity is created or removed and every record comes back in order with its own id, and the corrected world retains the same number of settlement, person, household and history records as the one that needed no correction | `PopulationReconciliationTest`, `DemographicTransactionTest`, `SettlementPopulationAuthorityTest` — the harness runs the production constructor, so it cannot drift from what it claims to measure |
| `MeasureIdentityDailyCostTest` | **the production subsystem set is registered by id and no subset is measured** — eight since B1.3, and the assertion is what stops that from drifting into a lie; a quiet round advances exactly the ticks it was given; a day boundary lands exactly on the boundary tick | `WorldSimulationTest`, `SubsistenceDriftSubsystemTest`, `FoodProductionTest`, `HouseholdConsumptionTest`, `WorldCompositionTest` |
| `MeasureFertilityCandidateCostTest` | every shape's candidate is a live person with a known age inside the window and a live paired partner; the spacing aggregation changes who is a candidate not at all; household-first finds a **subset** of the person pass's pairs, because sharing a household is an extra condition; and a pair is proposed at most once in a window | characterization only — it was written when **no production code implemented a fertility rule**, and the assertions here are what stopped it measuring an empty candidate list. A4.6 has since written the rule, and its behaviour is checked by `FertilityV1Test` and `FertilityLongRunTest`; what remains this harness's own is the pricing of the traversal shapes ([ADR-0039](adr/0039-fertility-v1.md), [ADR-0043](adr/0043-fertility-v1-policy.md)) |
| `MeasureFertilityHazardTest` | every candidate hazard produces children over a 24-year in-window span, and a lifetime-spanning cohort both **produces** births and then **stops** producing them, with the last ten years empty — so the sweep cannot quietly measure a rule that never fires, nor a run that never ends | characterization only — it runs the **production** `FertilitySubsystem` over the real collections and the real commit, one build per candidate hazard, so there is no mirrored traversal that could drift from the rule. `FertilityLongRunTest` owns the same end state as a correctness assertion ([ADR-0043](adr/0043-fertility-v1-policy.md)) |
| `MeasureFertilityWindowCostTest` | the no-pairs world holds no pairs and proposes nothing; the intersex world holds pairs and **none** of them is eligible, so the biology condition is exercised rather than skipped; the realistic world holds eligible pairs and the frozen hazard conceives at all three scales; **every proposal commits** — a rule proposing something the canonical transaction refuses fails here; and the count moves by exactly the number of committed children and then equals the living identities | the rule's own behaviour is `FertilityV1Test`'s and the commit's is `BirthTest`'s and `BatchedBirthCommitTest`'s. This harness exists because **a number assembled from two earlier measurements is not a measurement**: it prices one whole window, and the count-equals-the-identities assertion is what makes that number mean anything |
| `MeasureFoundingPopulationTest` | the three age shapes are compared on modelling properties rather than on taste; the size study reports band composition and the **fertile** pair count, counted by asking `FertilityV1Policy.whyNotEligible` rather than restating it; the generational table runs the **production** rules over 32 seeds and reads out to year 100, past the point at which the last fertile pair is gone; and a separate test asks the mortality rule what it actually reads about the founders, so "they are all dated" is measured rather than assumed. Its cost tables time one commit against the existing single-creation loop, and households and spouse links separately, so the batched decision is made on numbers | characterization only, and it is the evidence that decided A6.1. It creates **no founder in production** and changes no production code. Two of its own bugs are recorded here because they are the kind this harness exists for: a founding population whose spouse links were never wired measured a world with **zero** fertile pairs and reported it as pure ageing, and a fertility counter that read the canonical link off the *higher* endpoint found none at all, because the model stores it on the lower one ([ADR-0046](adr/0046-founding-population-research.md)) |
| `MeasureFoundingCommitCostTest` | `commitFounding` end to end against the per-founder loop it replaces, at A6.1's five sizes, with **allocations** for both; each owning domain priced on its own so the total is attributable; and the cost of assembling a plan measured beside the cost of committing it. **The structural claim is asserted, not printed**: a per-founder loop must allocate more than four times what one commit does, which is the clock-independent form of "k founders rebuild the people collection once, not k times" — measured at **53.9×** | the mechanism's cost, and the evidence that the identity commit was the only batching A6.2 earned. Its household column is the point of the whole section: `Households.createBatch` was added for **atomicity**, not latency, and at 0.23 ms for a thousand households the measurement is what shows it was not smuggled in as an optimization ([ADR-0047](adr/0047-batched-founding-commit.md)) |
| `MeasureFoundingPopulationPolicyTest` | the candidates ADR-0046 retained are built by the **production** `FoundingPolicy.plan` and committed through the **production** founding transaction, then run through the **production** fertility and mortality rules: what each size contains at year 0 (children, the fertility window, three older bands, pairs, **fertile pairs asked of `FertilityV1Policy` itself with the shared household included**, households), what the frozen loop does to it at years 0 / 10 / 25 / 50 over 16 seeds on every registered demographic row — birth and death **facts**, children, fertile pairs, peak — capacity headroom and whether any seed passes the settlement's own capacity, the cost of the whole fresh-world operation including the settlement and the founding commit, and century extinction reported for the record only | the evidence that selected 100 founders, and it decides nothing itself. Two hundred crosses the settlement's own capacity in **16/16** seeds at ~305 living, and fifty falls to **0.9** eligible pairs by year 25 against this size's 2.5, so the smallest size that leaves the frozen loop comfortable is the one already measured by the research. Its read grid and seed set differ from A6.1's, which is why its figures differ slightly from that harness's — sampling, not a changed model ([ADR-0049](adr/0049-founding-population-policy.md)) |
| `MeasureMortalitySurvivalTest` | every candidate curve **produces** deaths, and two runs of the same curve at the same seed die in the same windows, so the harness is a measurement rather than a sample. Since A5.3 it also runs the **production** `MortalityV1Policy` table — read out of the policy through package-private accessors, never transcribed — and asserts the shipped policy selects **exactly the same people in the same windows** as the researched candidate C, with no tolerance anywhere in the comparison, plus the frozen survival fractions, mean 58.4, median 62.0 and 244 deaths under one | characterization only, but the A5.3 half of it is a **calibration gate rather than a measurement**: a harness holding its own copy of six numbers would look identical and prove nothing, keeping a beautiful curve for a policy the world no longer has. The rule's own behaviour is `MortalityV1Test`'s ([ADR-0044](adr/0044-mortality-v1-research.md)) |
| `MeasureMortalityWindowCostTest` | the phases are measured over the same people, and the world is built **outside** every measured region, so a figure cannot include fixture construction. It reports the traversal, the classification, the addressed draws, the production evaluate, the A5.2 commit and the whole tick separately at 10k / 100k / 1M, allocations per phase, a zero-death window against a nonempty one, and a **combined fertility + mortality boundary** through the real dispatcher. Two of its own bugs are the reason it says what it says: it counted the fixture's pre-existing dead people and its pre-existing birth facts as the window's work, and it measured a world whose people had no biological classification, where fertility cannot conceive — so a combined boundary reported a scan and no births, and the reader would have concluded the birth batch was free | characterization only. It changes no production code and adds no counter to the rule, because the simulation carries no bookkeeping for its own diagnosis; the phase columns are attributed by subtraction from re-runs of the same public policy functions, and that is stated in the harness rather than left to look like a decomposition ([ADR-0044](adr/0044-mortality-v1-research.md), [PERFORMANCE.md](PERFORMANCE.md#measured-a-mortality-window-and-what-it-costs)) |
| `MeasureDeathVolumeCostTest` | every death requested was recorded — the fixture holds that many living people — and the window is timed as one operation rather than per call, so the reported per-death figure carries the per-window constant instead of hiding it; the one-at-a-time 1,000-death row at a million identities is **derived** from the measured per-death cost and labelled as derived rather than quietly run or quietly dropped, while the **batched** rows at every size are measured — the k = 1,000 batch is no longer derived, because the batch is what made it affordable to run. Since A5.2 the harness measures the **same window twice on the same fixture** and asserts both leave the same world, so the before/after comparison is semantics-checked rather than two different things being timed | characterization only, and it is the evidence that decided A5.2 and then measured what A5.2 built. It calls the production `recordLogicalDeath` and `commitDeathBatch` on real collections and registers no subsystem, so it measures the mechanism a rule would have to call rather than any policy | [ADR-0044](adr/0044-mortality-v1-research.md), [ADR-0045](adr/0045-batched-canonical-death.md) |
| `MeasureBirthWindowCostTest` | every proposal in a window commits, each newborn carries the window's own birth tick, both parents in the proposal's order and the household the proposal named; one `PersonBorn` fact is appended per birth and none for a window that only decided; and every settlement still counts exactly its living identities afterwards | the transaction's own correctness is `BirthTest`'s and the seam's is `DemographicSeamTest`'s — this harness changes no production code and times the unchanged canonical transaction, so it cannot weaken either |
| `MeasureDecadeAtTargetScaleTest` | the **target-scale decade**: a fixture census asserted to contain eligible pairs, dated living people and 1,000,000 persistent identities; the horizon derived from the two policies' cadence, which are asserted to agree; per settlement, the stored population still equal to the living identities beside it at **every** one of the 122 boundaries; per window, identities grew by exactly the births committed, living moved by exactly births minus deaths, and nothing but `PersonBorn` and `PersonDied` was written; the run fails if it committed no birth or no death at all; every identity a birth fact names exists, is dated when its fact says and is born once; and the production composition is asserted by id **before** anything is timed — **now including `pairing`**, so a decade measured on a world the server does not run fails before it prints — with the shared boundary asserted to commit the same 1,453 births and 1,451 deaths with the whole world registered as with the two rules alone. **B1.3 added the run this harness did not have**: a decade with the pairing rule registered, which asserts the fixture presented the rule with **candidates**, that the rule **committed pairs** (39,108 over the decade), and that a decade of it moved no count, changed nobody's liveness and appended **no fact** — because a decade reported as "pairing registered, no cost" is otherwise indistinguishable from a decade in which nobody was ever eligible. The decade runs the rule alone, deliberately: the full composition pays a 412 ms day 3,660 times, which is twenty-five minutes of wall clock for a cost that belongs to the daily rules | the evidence Campaign A's exit gate was closed on, and the harness that would fail if the decade were measured on a world with no demographic candidates, on a horizon that is not a decade, on a substituted subsystem set, or on a decade whose population moved without a `Person` behind it. It changes no production code — the slice is a measurement and a definition of which recorded instrument the gate is judged on, not a behaviour ([ADR-0050](adr/0050-target-scale-decade-gate.md), [PERFORMANCE.md](PERFORMANCE.md#measured-a-decade-at-the-target-scale-and-what-the-exit-gates-clause-costs)) |
| `BatchedPairCommitTest` | **one relationship semantics, and a window that cannot disagree with it**: a one-element batch and the single operation produce field-for-field identical people lists; orientation reversed produces byte-identical truth; every conflict table the ADR states is asserted in order (exact duplicate, reversed duplicate, shared endpoint, chain, pre-existing pair — while the *assertions* also pin what the first draft got wrong, that a refused request consumes nobody, so `(A,B),(B,C),(C,D)` commits its third link); a dead spouse still occupies the link and is not overwritten; a request naming nobody, or a self-pair, throws and commits **none** of the window; and **six pairings a V1 policy would never propose** — across settlements, with no recorded biology, with the same classification, with no birth date at all, a parent with their child, and two people sharing a recorded parent — are asserted to commit, so a policy rule leaking into the transaction fails here. Every unrelated field of a paired person is compared before and after, people in no pair are asserted to be the **same objects**, no identity is allocated, no history fact appears, no household moves, and a saved world reloads with the same pairs, the same derived answers and the same refusals | the correctness suite for `Persons.establishSpousesBatch`; the single path's existing expectations stay in `KinshipTest`, which this slice left untouched, and the pair command's operator behaviour is unchanged ([ADR-0052](adr/0052-batched-canonical-pair-commit.md)) |
| `MeasurePairingCostTest` | **both halves of B1's decomposition, on numbers rather than on shape**: every one of the k links is asserted to answer on both endpoints and after the batch commits, so the two timing columns are comparable objects; **the structural assertion is allocation, not time** — for ten pairs or more the batch must allocate strictly less than the loop for the same window, which fails if production ever regresses to one rebuild per pair — and a separate envelope test measures 1 / 10 / 100 / 1,000 / 10,000 pairs at the target scale, labelled hypothetical when it was taken and no longer — B1.3's real window at that scale is 4,648 pairs, between the 1,000 and 10,000 rows, and the figures for it are `MeasurePairingPolicyCostTest`'s; the staged column must allocate less than the per-pair loop, which is the clock-independent form of "k pairs cost k worlds"; the discovery pass must **find at least one candidate pair at every scale**, which is the assertion that caught this harness measuring a world whose people had no recorded biology at all; and the kinship characterization asks the predicate itself, relationship by relationship — self, parent and child, half-siblings, grandparent, aunt or uncle, **first cousins**, and strangers — so a biology or age refusal cannot hide a kinship answer | characterization only, and the rule it measures **used to be** a hypothesis in the performance source set: `PairingResearch` was deleted when B1.3 shipped, because a harness-only copy of a policy is the A4.6 composition-drift defect wearing a different hat, and what this harness measures now is the production `Persons.establishSpousesBatch` against the production single-pair operation. Two of its own failures are recorded because of the class they belong to: the discovery fixture had no biology, the same defect the mortality and fertility harnesses each hit, and the kinship predicate was asymmetric twice, so first cousins came back permitted one way round and refused the other until the formulation became an ancestry intersection. It is also what took the pairing figures ([PERFORMANCE.md](PERFORMANCE.md#measured-what-a-pairing-window-would-cost-and-what-a-century-of-one-does)) ([ADR-0051](adr/0051-pairing-from-a-cause.md)) |
| `PairingV1Test` | the **policy**, condition by condition: fifteen is refused and sixteen, forty-four, forty-five, sixty and seventy-five are all eligible with **no ceiling**; an unknown age is refused and no fallback hazard is invented; biology is one `MALE` and one `FEMALE` in either order, with `INTERSEX` and unknown both *insufficient* about the model rather than about a person; the pool is the settlement and household is neither read nor required; a self-pair is refused; a dead person is never a candidate; **the rule reads a link's presence and never the partner's liveness** — the hand-built pre-24 shape of a live link to a dead partner still refuses its holder, because there is no `if the partner is dead` branch to free them; the whole four-generation kinship table is refused — parent and child, full and half siblings, grandparent, great-grandparent, aunt or uncle, and **first cousins** — the recorded-kinship predicate is asserted **symmetric over every pair of people in a fixture**, and unknown genealogy is asserted **not** to be called unrelated; one window forms exactly the candidates its draws select, a person receives at most one chance per window, re-evaluating the same boundary forms nothing new, orientation cannot reach the draw, and the draw is addressed rather than sequential. **No assertion anywhere in this class asks age, biology, settlement, household or kinship of the canonical commit**, which is what keeps the policy out of the kernel | the correctness suite for the rule. The commit's own behaviour is `BatchedPairCommitTest`'s, including the six **policy-refused** pairings it asserts must commit, so a policy rule leaking into the transaction fails there and a transaction invariant leaking into policy fails here ([ADR-0051](adr/0051-pairing-from-a-cause.md), [ADR-0053](adr/0053-pairing-v1-policy.md)) |
| `PairingAfterEndingTest` | **the lifecycle and the rule together, on the questions B1.4.3 exists to answer**: a person whose pairs have all ended is an ordinary candidate again — one ended pair and no current link is eligible, several ended pairs are still eligible, a current link refuses, and a dead person refuses however many pairs ended; **a death at the shared boundary cannot remarry its survivor in the same window**, with the boundary chosen so the addressed draw *would* succeed at that boundary and at the next, so the assertion fails if pairing ever runs after mortality, while the next annual boundary does pair them; a schema-23 widow loaded through the real migration pairs again and her archived end's `endedAt` is still absent afterwards; and a 120-year run containing a second pair is compared **document-for-document** with its own save/restart across all 24 windows — people, links, ended records, parentage, households, settlements, history and tick | the correctness complement to `RelationshipLifecycleTest`: where that suite pins the transition, this one pins what the transition **means for eligibility, draws, timing, migration and restart** after it. It adds no production code, and its same-boundary case is the only place pairing-before-mortality is asserted with a death that actually frees somebody ([ADR-0053](adr/0053-pairing-v1-policy.md) §20, [ADR-0054](adr/0054-relationship-lifecycle.md)) |
| `RelationshipLifecycleTest` | the **production lifecycle**, and the first change in this project that can make a canonical fact stop being true: an `EndedPair` is canonically oriented and refuses a self-pair; recording keeps creation order, refuses the same pair twice in **either** orientation, and lets one person hold several ends; `withoutCurrentPair()` returns `this` when there is nothing to clear; **both death orientations** end the pair — the corpse carrying the link and the **survivor** carrying it — a window that kills both endpoints ends it **once** whatever the input order, an unpaired death writes nothing, and a refused death changes nothing; the survivor is **available** to the real `PairingV1Policy` and `PairingSubsystem.evaluate` afterwards with no policy edit, fertility sees the ended pair as no current pair, and parentage and kinship are unaffected (`knownKin` false for an ended pair); three pairs in one life survive a save and a restart; and the document's new refusals are asserted against the real constructor — one pair **both current and ended**, a duplicate end, a missing person, an end after the tick, and a schema-24 dead-endpoint link refused while the same shape at schema 23 is read in the old vocabulary and migrated | the falsification targets §17 named — an invented end time, a pair recorded twice because it is symmetric, a historical spouse that becomes an incest inference, and a person given two draws in one window — as correctness tests in `src/test`, which is exactly what §17 said they become the day a production operation ends a pair. It supersedes and replaced the research model, which was deleted with it ([ADR-0054](adr/0054-relationship-lifecycle.md)) |
| `MeasureRelationshipLifecycleTest` | **the production lifecycle's cost, by what a record owns**, with ids the world already holds so the columns differ by shape and not by identity: the store's footprint as the migration's undated shape, a runtime record that also carries its end tick, the counterfactual where the store allocates its own ids, and the rejected container-on-every-`Person` shape, all at equal record counts; the 23 → 24 migration at 10,000 / 100,000 / 1,000,000 identities, asserting every link is either left current or archived, **one record per archived link**, and that the count of **undated** records equals the count of records; a death window ending pairs at a million identities with the link on the corpse and on the survivor, asserting **one record per pair** and measuring `~0.014 ms` and `~15.7 KiB` per end by the ten-thousandth end, the window's total not growing with the number of ends, beside the death batch it rides in; the store's own `restore` at three sizes; and a **simulated** century of the registered production composition at three seeds, reporting ended relationships, **stale links (asserted zero at every checkpoint)**, available widows, people holding a second pair and relationship facts | characterization only, and it measures **production** now rather than a model kept in the harness. It keeps two defects on the record rather than hiding them: the first version measured only the counterfactual column and read the delta as a regression, and its 1M migration row is slower than the research probe because the production step builds the whole people list and validates a new document ([PERFORMANCE.md](PERFORMANCE.md#measured-what-both-steps-that-end-a-pair-cost)) ([ADR-0054](adr/0054-relationship-lifecycle.md)) |
| `PairingV1CompositionTest` | the rule in a **registered world**: it runs on its annual boundary and on no ordinary window; one window writes **no** history, no population, no household, no identity and no settlement; a pair formed at a boundary is visible to the rule that reads pairs; the demographic chain is asserted to be `pairing → fertility → mortality`; and a restart beside the boundary continues into the same future. The pair formed in the fixture is deliberately one a policy would never propose, because the world's operator surface is the other caller and this slice cannot make it stricter | the rule's scheduling and side-effect boundary. It is one of the three places the production subsystem list is asserted, and it was written because Campaign A repeatedly caught stale "production subsystems" fixtures ([ADR-0053](adr/0053-pairing-v1-policy.md)) |
| `MeasurePairingRateTest` | a founded world run for 150 annual boundaries at each candidate hazard **through the production matcher and the production commit**, now with **the schema-24 production lifecycle registered** — a stated-hazard subsystem carrying the production rule's own id, interval and order, so production ordering applies rather than a duplicate probability model. Each boundary asserts the lifetime-pair identity (`ended records about a person + their current link = their lifetime pair count`), zero same-boundary end-and-reform, zero stale links and zero relationship facts, and two identical runs are compared row-for-row and summary-for-summary with the timings excluded. It reports living people, identities, births, deaths, current pairs, ended records, episodes ever, rule-formed pairs, descendant-descendant pairs, widows and available people, the 0 / 1 / 2 / 3+ lifetime-pair distribution and maximum, people ever on a second-or-later pair, first-pair and repeat-pair waits (1 / 3 / 5 years, mean, median), the ended store's size and per-identity ratio, household co-residence and the control arm, at years 0 / 1 / 3 / 5 / 25 / 50 / 75 / 100 / 125 / 150. It states the hazard instead of reading `PAIRING_HAZARD_NUMERATOR`, which is the only reason a sweep can compare candidates at all | characterization only, and it is the evidence for **B1.4.3**: on the lifecycle world, 2% keeps one live pair in one seed and none in the other two, 5% keeps descendant-descendant pairs current at year 100 in every seed, and 10% is larger and reaches a sixth lifetime pair — so the production `50/1,000` was **kept**, with the population curve essentially B1.3's and the difference in episodes rather than in people. It is also the harness that walks every person at **every one of 1,500 annual boundaries** (nine candidate runs and the control) to assert the lifetime-pair identity and its cross-checks, so a lifecycle that stranded somebody, double-ended a pair or wrote a relationship fact fails the sweep rather than being averaged into it ([ADR-0053](adr/0053-pairing-v1-policy.md) §20) |
| `MeasurePairingPolicyCostTest` | **the shipped rule's own window, at three scales**: the window is run twice and the discarded run's counts are asserted **identical** to the measured one, so the warm sample is the same deterministic window rather than a different world; the window must find candidates at every scale, must never consume an endpoint twice, and must satisfy `committed + refused == draws`; a second test walks one world forward across an ordinary tick, a thirty-day boundary, an annual boundary and the rule's own window; and a third registers **one rule at a time** — nothing, fertility, mortality, pairing, the two demographic rules, then all three — each on its own fixture, which is the attribution the difference method could not give. **B1.4.3 added a fourth**: one annual window and one shared boundary on a **lifecycle-shaped** million-identity state — every second current pair archived as one undated record, the migration's shape — which asserts the shaped fixture's eligible pool actually carries ended history (a shaped state with nobody freed would measure nothing) and the discarded warm run's counts equal the measured one's | characterization only, and it is where B1.3's cost figures come from and where B1.4.3's lifecycle-shaped delta is measured: the shaped window commits 6,620 pairs from 133,333 candidates in **538–624 ms / 202 MiB** across two recorded runs, against the static fixture's 626–701 ms / 194 MiB in the same runs, and the shared three-rule boundary is 1,524–1,637 ms against 1,331–1,345 ms — the same shape and the accepted debt, ~0.2–0.3 s larger because the pool and the batch are. It **adds no timer to production code**: the boundary rows are read by difference from the real dispatcher, which is why their difference is reported as unresolved rather than decomposed ([PERFORMANCE.md](PERFORMANCE.md#measured-the-rate-re-validated-on-a-lifecycle-world-b143)) ([ADR-0053](adr/0053-pairing-v1-policy.md)) |
| `MeasurePairingContinuityTest` | a **real founded world** — the production founding policy, Pairing V1, Fertility V1 and Mortality V1, no operator pair — run to year 100 on four deterministic seeds, three of them with the rule and one **control with no pairing rule at all**, reporting living people, identities, births, deaths, current pairs, **pairs whose partners were both born after the world began**, pairs formed by the rule, fertility-eligible pairs, **co-resident pairs**, widows — **living people whose pair ended and who hold no current link** — people this rule could pair at that boundary, and **relationship facts**, at years 0 / 25 / 50 / 75 / 100. Every boundary asserts **zero facts about relationships** and a **stale count of zero** (a living person holding a link to a dead partner fails the run), and the founding pairs are compared by **canonical key** rather than by list position. Both arms now run the B1.4.2 lifecycle, so the widows it counts are genuinely free and the second pairs in it are formed by the same rule at the same rate — the corrected prose is why the numbers here and in `MeasurePairingRateTest` agree instead of counting different things | characterization only, and it is the acceptance evidence: the control's live pairs never leave the founding cohort's 17 and the century ends with **one living person**, while every seed with the rule ends holding live pairs whose partners were both born after the world began, some of them producing descendants. It also reports the limit rather than hiding it — fertility-eligible pairs fall to zero while live pairs stay in the dozens, because the pairs this rule forms are cross-household — and **claims no equilibrium**, because every run peaks mid-century and falls ([ADR-0053](adr/0053-pairing-v1-policy.md)) |
| `MeasureReproductiveIdentityCostTest` | the vocabulary a record reaches is a constant pool rather than a per-person copy — a million records may reach the three shared constants and never a copy of one — and each shape reaches exactly the part of the vocabulary its own generator produces, so a class that could not be represented at all, or a value that was lost, fails the run | characterization only — it varies a **synthetic** record that reproduces `Person`'s component list rather than driving the real one, so it is not the only check of the production field; that is `ReproductiveIdentityTest`. It prices a representation [ADR-0040](adr/0040-reproductive-identity.md) decided and A4.3 built, and the record-shape anchor it varies from is `Person`'s own component list, so a change to that list has to be reflected here or the increment stops meaning the attribute |
| `MeasureOptionalPersonNameCostTest` | each row reaches **exactly** the number of distinct name objects it claims — one per person for the two per-name rows, none for the unnamed row, one for the shared row — so a generator that started interning, a value that was lost, or a row that stopped paying for a string fails the run instead of quietly under-reporting what a name costs | characterization only — it prices a representation [ADR-0041](adr/0041-name-and-identity-label-semantics.md) decided, and **A4.4.2 has since built it**, so the real field is exercised elsewhere: `OptionalPersonNameTest` for behaviour and `PersonNameRepresentationShapeTest` for the shape correspondence this harness's figures depend on. It anchors on `Person`'s component list, so a change to that list has to be reflected here or the increment stops meaning the name |
| `MeasurePersonSaveSizeTest` (adapter) | the measured document round-trips equal through the real codec before any size is reported, and both encodings grow with the identity count | `SimulationDataCodecTest.aMinimalDocumentRoundTrips`, and the codec's own round-trip cases |
| `MeasureDirtyStateCostTest` | the quiet 1,200-tick interval changes nothing at all, every other workload dirties at least one record of the family it exists to exercise, and history is append-only — a changed fact fails the run rather than being counted | `WorldSimulationTest`, `SubsistenceDriftSubsystemTest`, `FoodProductionTest`, `HouseholdConsumptionTest` — the harness drives the same five production subsystems by id |
| `MeasureSavePipelineCostTest` (adapter) | the file that was written decodes back to the world that wrote it, encoding the same document twice produces byte-identical output, and each marginal pair differs by exactly a thousand records of the family it measures and nothing else | `SimulationDataCodecTest.aMinimalDocumentRoundTrips`, `SimulationDataRoundTripTest` |
| `MeasureShardedSnapshotCostTest` (adapter) | every record comes back out of the shard files, and sharding rewrites strictly less than the whole payload whenever any shard is untouched — the degenerate one-shard case is asserted to be the only exception | `SimulationDataCodecTest` — the shard payloads are the codec's own encoded output, so a meaningless shard cannot be written |
| `MeasureSnapshotCaptureCostTest` | a capture hands over the very list instances the world holds rather than copies; a full day plus one of every domain change leaves the captured generation's fingerprint unchanged while a fresh capture differs and the person born after it is absent; the outer lists, nested parent and member lists and a settlement ledger all refuse mutation | `WorldSimulationTest`, `BirthTest`, `LogicalDeathTest`, `OccupationTest`, `SemanticLocationTest`, `ResourceAccountingTest` — the harness drives the same domain operations, so an unmodifiable container that could be written would fail here |
| `MeasurePreparedSaveCostTest` (adapter) | the prepared document encodes byte-identically to the synchronous one and the promoted file decodes to the world that prepared it and equals what the current path writes; a held-open encoder retains exactly two of fifty generations, coalesces 48 and publishes the newest; the fencing rule allows a newer completion, refuses an equal one and refuses an older one; a drain produces the newest generation and says when it had to encode it on the caller's thread | `SimulationDataCodecTest.aMinimalDocumentRoundTrips`, `SimulationDataRoundTripTest` — the candidate's bytes are the production codec's bytes, so a prepared file that differed would fail here |
| `MeasurePreparedPersistenceCostTest` (adapter) | the measured path is the production path: the capture hands over the list the world holds, the promoted file decodes to the document that prepared it, and a second flush for the same generation writes nothing | `SimulationSnapshotTest.capturingCopiesNothingTheWorldIsHolding`, `PreparedSaveFileTest`, `SimulationPersistenceServiceTest.aFlushThatHasNothingNewToDoCommitsNothing` |

**Nothing was promoted, because nothing needed to be.** Every correctness claim above already had a
small-form test on `build`, so promoting a copy would have been the duplication this file's rules
forbid. The harnesses keep their assertions: at scale they are the same invariants, and running them
at 100,000 households is a real check that a small-form test cannot make.

**What is left behind is genuinely scale-dependent or genuinely about the benchmark.** The
assertions that stay are:

- fixture size — "the fixture is the size under test", "2,000 households at 1,000 settlements";
- the harness's own re-derivations — `laborerCounts` and `demandBySettlement` are the *harness's*
  copies of the production formulas, and their bucket-count assertions check that the benchmark
  walked the whole world rather than that production does;
- scale-shaped arithmetic — 1,000 short and 1,000 fed across the world, 200,000 households, the
  remainder ranking at 128 households per settlement;
- sanity of the sample — a nonzero allocation, a timing that actually ran, a batch/naive
  comparison that is only meaningful at a size where both are affordable.

**One oddity, recorded rather than quietly fixed.**
`MeasureResourceLedgerCostTest.aRefusedCreditChangesNothing` is not a benchmark at all: it builds
four settlements and takes no measurement, and it is duplicated by
`ResourceAccountingTest.anOverdraftIsRefusedAndLeavesTheLedgerExactlyAsItWas`. It is left in place
because deleting it is a change to a harness and out of scope here, but it is redundant, and the
next person to touch that file should remove it.

## Invariants: what this suite defends

Two lists, and the distinction between them is the point.

### Enforced now

Each of these has at least one test that fails if the property is broken.

| Invariant | Where |
| --- | --- |
| Same starting state + same seed + same ordered operations ⇒ same canonical state | `SimulationRandomTest`, `SubsistenceDriftSubsystemTest`, `SimulationDataRoundTripTest`, `PersonLifecycleTest` |
| Person identity survives save/reload and materialization generations without an entity UUID | `PersonLifecycleTest`, `SimulationDataCodecTest`, `PersonProjectionMetadataTest` |
| A person's semantic location is explicit: home requires membership and a valid home chain; old saves default only to settlement; physical readiness never changes it | `SemanticLocationTest`, `SimulationDataMigrationsTest`, `SimulationDataRoundTripTest`, `SimulationDataCodecTest` |
| An `AT_WORK` person holds an occupation that names a workplace, the document rejects one that does not, and the workplace cannot be taken away while they are there | `WorkRoutineTest`, `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| The routine moves an eligible, abstract worker home to work and back on the exact phase boundaries, one tick either side of which changes nothing | `WorkRoutineTest` |
| A missing occupation, a missing workplace, a missing home and a missing household each mean no routine, and the routine creates none of them | `WorkRoutineTest` |
| The phase is derived from the tick, so the same time and state give the same result, a reload mid-phase needs no repair, and no person stores a schedule or a next-transition time | `WorkRoutineTest`, `MeasureWorkRoutineCostTest` |
| Death freezes a work location, and a worker who loses their home is moved to the settlement rather than left at work | `WorkRoutineTest` |
| A routine relocation ends the person's physical projection in the same commit, and no entity, chunk or game clock is consulted by any of it | `WorkRoutineTest`, `PersonLocationGameTest` |
| A work location resolves to the workplace building's anchor, materializes there when observed, and neither an unloaded workplace nor an incomplete one force-loads a chunk or rewrite the location | `WorkRoutineTest`, `PersonLocationGameTest` |
| A resource quantity is a non-negative `long`; a credit is overflow-safe; a debit larger than what is held is refused rather than clamped; zero is valid and a movement of zero or less is refused | `ResourceLedgerTest`, `ResourceAccountingTest` |
| A refused credit, debit, overflow or unknown settlement leaves the settlement record byte-for-byte unchanged, and the only writers are the two `Settlements` operations | `ResourceAccountingTest` |
| Resource accounting consults no world: a `WorldView` whose every method throws still supports a full credit/debit/read cycle, and no chunk, entity or clock is reachable from it | `ResourceAccountingTest` |
| Quantities survive save/reload exactly, `entries()` follows the vocabulary's declaration order rather than the write order, and two ledgers holding the same amounts are equal | `SimulationDataRoundTripTest`, `SimulationDataCodecTest`, `ResourceLedgerTest` |
| A settlement that predates resource accounting migrates with an empty ledger, and no population, capacity, building, occupation, age or founding tick is used to infer a stockpile | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| An unknown resource name, a negative quantity and a repeated kind each make the file unreadable rather than being repaired | `SimulationDataCodecTest` |
| Nothing but a resource operation moves a resource: births, deaths, households, occupations, placements, the work routine, population and drift leave a ledger untouched and record no history fact | `ResourceAccountingTest` |
| Food neither feeds nor grows anybody: a settlement holding a million food and one holding none are identical after five days — neither has gained a person — and nothing spends food | `ResourceAccountingTest` |
| Food production is `min(laborTerm, capacityTerm)` in whole numbers, overflow is refused rather than saturated, and the result is never negative | `FoodProductionTest` |
| A productive worker exists, is alive, belongs to the settlement and holds `LABORER` — and needs no `AT_WORK` location, no materialization and no loaded chunk | `FoodProductionTest` |
| A craftsman is not a producer and a dead laborer contributes nothing, under a rule stated rather than implied by the formula | `FoodProductionTest` |
| Production runs only on the day boundary, the other 23,999 ticks harvest nothing, and food accumulates exactly one day's worth per boundary | `FoodProductionTest` |
| Two identical worlds produce identical food, and a save/reload — including one halfway through a day — changes nothing about the next harvest | `FoodProductionTest` |
| Production spends no food, leaves `TIMBER` alone, and records no history fact; the daily routine and materialization move no quantity | `FoodProductionTest` |
| A batched credit equals the same credits applied one at a time, preserves the creation order, and leaves an untouched settlement identical by identity | `FoodProductionTest` |
| A batch is whole-batch atomic: one refused credit, or one overflow, mutates **no** settlement, while the single operation stays per-operation atomic | `FoodProductionTest` |
| The production pass consults no `WorldView` at all: a world whose every method throws still harvests | `FoodProductionTest` |
| One living household member demands one food unit per day, and members of several households in one settlement aggregate exactly; households in different settlements share neither demand nor food | `HouseholdConsumptionTest` |
| A dead household member demands nothing and **stays a member** — consumption never edits a household, and death is a retained identity rather than a removal | `HouseholdConsumptionTest` |
| A living person in no household is excluded under the stated V0 rule, so a settlement's demand is a lower bound and the command says so | `HouseholdConsumptionTest` |
| Semantic location and occupation change nothing about demand: a person at home, at work, at the settlement and employed are all one unit | `HouseholdConsumptionTest` |
| Sufficient food is debited exactly and an exact stock reaches zero; insufficient food is spent completely and the ledger never goes negative; an empty store is a successful pass that consumed nothing | `HouseholdConsumptionTest` |
| `TIMBER` is untouched, ordinary ticks eat nothing, and one day boundary consumes exactly once | `HouseholdConsumptionTest` |
| Production runs before consumption at the shared boundary, so newly produced food is eaten the same day and the day ends on the mathematically expected remainder | `HouseholdConsumptionTest` |
| A world **refuses to construct** when its subsystems are registered out of the declared order, so production-before-consumption is checked rather than assumed | `HouseholdConsumptionTest` |
| A batched debit equals the same debits applied one at a time, a shortage across a whole world does not fail the batch, and a refused or impossible debit mutates nothing while creation order and untouched-record identity survive | `HouseholdConsumptionTest` |
| The demand query and the pass that spends it cannot disagree; the subsystem declares its identity, daily cadence and its position immediately after production | `HouseholdConsumptionTest` |
| Consumption consults no `WorldView` at all, records no history fact, and two identical worlds eat identically | `HouseholdConsumptionTest` |
| A save/reload preserves the remainder exactly, neither replays a consumed day mid-day nor needs any marker to avoid it, and the boundary it next reaches consumes one more day | `HouseholdConsumptionTest` |
| A store that covers the demand gives every household all of it, an empty store gives everybody nothing, one household is trivially all-or-nothing, and a household with nobody in it is listed owing and receiving zero | `HouseholdFoodAllocationTest` |
| A shortage is shared in proportion to demand, and a household with more living members is never given strictly less than one with fewer | `HouseholdFoodAllocationTest` |
| `sum(allocated) == consumable` and `sum(shortfall) == totalDemand - consumable` for every shape of shortage, with `0 <= allocated <= demand` per household, checked in 500 randomized shapes | `HouseholdFoodAllocationTest` |
| The leftover units go to the largest remainders, and a tie is broken on `HouseholdId` — not on which household was listed first, last, or visited by a hash table | `HouseholdFoodAllocationTest` |
| The order the demands arrive in cannot change the answer, through shuffled lists and through `HashMap` iteration: 200 randomized settlements each compared as whole records, not just totals | `HouseholdFoodAllocationTest` |
| The result is ordered by `HouseholdId` whatever the input, so two equal allocations are equal records | `HouseholdFoodAllocationTest` |
| The proportional product is exact at `floor(sqrt(Long.MAX_VALUE))`, a demand that cannot be summed refuses rather than wraps, a total past the exact-arithmetic bound **refuses rather than rounding or switching algorithms**, and a negative demand, a repeated household or a result that does not balance are all refused | `HouseholdFoodAllocationTest` |
| The allocation reaches no person: nobody is created, killed, moved or re-occupied, no household gains or loses a member, no history fact is recorded, and population is unaffected | `HouseholdConsumptionTest` |
| A household's last demand, last allocation, consecutive shortage days and current episode totals are persistent state, written by the daily pass and absent until its first boundary | `HouseholdFoodSecurityTest` |
| A household is **unobserved** rather than fed when it has no daily allocation, and a reload never invents one | `HouseholdFoodSecurityTest` |
| The four first-day shapes each record exactly: full and streak 0, partial with the exact pair and streak 1, zero-allocation with streak 1, and zero-demand with 0/0 and streak **0** — a household wanting nothing is not going without | `HouseholdFoodSecurityTest`, `FoodSecurityTest` |
| The streak increments exactly once per boundary, and `PARTIAL` followed by `NONE` and `NONE` followed by `PARTIAL` continue the *same* streak, so severity lives in the pair and not in the count | `HouseholdFoodSecurityTest` |
| Any fully supplied demanded day resets the streak to zero, and a zero-demand day clears a streak the household was carrying | `HouseholdFoodSecurityTest`, `FoodSecurityTest` |
| The recorded allocations sum to **exactly** what the ledger was debited, and two households under one shortage each hold the exact share the allocation gave them — the record cannot be a second opinion | `HouseholdFoodSecurityTest` |
| Two households under one shortage record different shares, and the tie-break on ascending `HouseholdId` is visible in which one got the leftover unit | `HouseholdFoodSecurityTest` |
| One boundary advances each household's streak at most once, an ordinary tick records nothing, and a day of eating records no history fact | `HouseholdFoodSecurityTest` |
| A death reduces *future* demand and leaves the member on the list forever without rewriting yesterday's record; a new member affects the next pass only; occupation and location change nothing | `HouseholdFoodSecurityTest` |
| Save and reload preserves the pair and the streak exactly, a mid-day restart does not advance it, and the day before the restart is not consumed again | `HouseholdFoodSecurityTest` |
| Two identical worlds, and two worlds whose households were created in the opposite order, reach the same experience; and a fed household and a starving one are identical everywhere outside the record | `HouseholdFoodSecurityTest` |
| A household at `NONE` for a hundred consecutive days is still alive, employed and counted, with unchanged population and no fact recorded — the deliberate absence of a consequence | `HouseholdFoodSecurityTest` |
| The batch leaves every household untouched when any one result is refused, refuses an unknown household and a household named twice, equals the same results applied one at a time, keeps creation order and untouched identity, and an empty batch is a no-op | `HouseholdFoodSecurityTest` |
| Every impossible persisted state is refused rather than repaired: half an observation, an allocation above the demand, a negative demand, a negative streak, a streak with no day to end it on, and a streak ending on a fully supplied day | `FoodSecurityTest`, `SimulationDataCodecTest` |
| A known food-security record round-trips exactly, including a wholly supplied day whose streak of zero must not be dropped; a household with no observation writes no food fields at all | `SimulationDataCodecTest` |
| A schema 18 file loads as unobserved rather than as a fed day, and the migration 18 → 19 invents no demand, no allocation and no streak even for a stocked settlement that would "explain" one | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| The streak increment refuses to overflow rather than wrapping, and a fulfilled day after an enormous streak resets without overflowing | `FoodSecurityTest` |
| A first shortage day creates a one-day episode with the day's exact demand and allocation, and consecutive partial days accumulate both totals | `HouseholdFoodSecurityTest`, `FoodSecurityTest` |
| `partial → none` and `none → partial` each accumulate both of their days into the same episode, and an episode accumulates the days' **actual** values rather than a baseline: a household of two, then four, then six members totals twelve, not three times the last day | `HouseholdFoodSecurityTest`, `FoodSecurityTest` |
| A fully supplied day and a zero-demand day each clear the streak **and** the episode, and an ended episode is not kept — the next shortage starts from zero again | `HouseholdFoodSecurityTest`, `FoodSecurityTest` |
| A member arriving or dying mid-episode leaves the earlier totals exactly as recorded and sizes only the days after; a household of four then five accumulates `4/2` then `5/3`, and a household of three then two accumulates `3/1` then `2/1` | `HouseholdFoodSecurityTest` |
| An overflow in either episode total is refused **before** a record is returned, so the household's stored totals are untouched by the refusal | `FoodSecurityTest` |
| Contradictory episode state is refused rather than repaired: a negative total, an episode at or above its own demand, and an episode recorded beside a zero streak | `FoodSecurityTest`, `SimulationDataCodecTest` |
| A nonzero streak with an empty episode is a shortage whose depth is **not known**, and it stays unknown — the streak and the known last day keep advancing, and the totals are not quietly grown from the days seen since the load | `FoodSecurityTest` |
| Two episodes that are each ten units short are told apart by their totals (a 50% and a 95% episode), which is the whole reason the shortfall is not stored | `FoodSecurityTest` |
| The command prints the episode's two totals, its derived shortfall and a formatted ratio, prints `earlier episode severity unknown` for a migrated shortage, and prints **nothing** about an episode when none is running | `SimulationCommandsTest` |
| A real server, driven by RCON on a world migrated v14 → v20, accumulated `2/4` then `2/8` then `5/13` across a **partial → none → changed-demand partial** run, printed `full - 5 / 5` with **no episode clause** when a full day ended it, started the next shortage at `0 / 5` from zero, survived a mid-day restart without gaining a day, and left people alive with the fact count unchanged across five boundaries | recorded in the real-server section above |
| Save and reload preserves an exact active episode, and a mid-day restart adds exactly one day to it rather than a second copy of the day it restarted in | `HouseholdFoodSecurityTest` |
| An exact active episode round-trips, a household with no shortage writes no episode fields at all, and half an episode is refused as a corrupt document | `SimulationDataCodecTest` |
| An **inactive** schema 19 household migrates to a known empty episode; an **active** one keeps its streak and last day and receives no cumulative severity — specifically neither 18 nor 10, the two figures a `lastDay × streak` fabrication would have produced; and after a reset the next episode is fully known from its first day | `SimulationDataMigrationsTest` |
| A settlement with no households, no observations, all-fed households, or all-zero-demand households reads zero shortage in every column | `SettlementFoodStressTest` |
| One short household is counted exactly once, `PARTIAL` and `NONE` households both count, a zero-demand household counts in neither column of the shortage, and a full day removes the household from the settlement's shortage on the next view | `SettlementFoodStressTest` |
| Affected people are the **living members of short households** — dead members never count, four members short two units affect **four** people and not two, and the two numbers are never conflated | `SettlementFoodStressTest` |
| Households aggregate demand and allocation exactly, settlements never mix, and the longest streak is the longest rather than an average | `SettlementFoodStressTest` |
| A known episode feeds the known totals; a migrated unknown-depth episode counts as short and as unknown but contributes nothing to totals; a mixed settlement's known total **names its own coverage** and the type offers no whole-settlement episode ratio, no severity, no label and no score — checked reflectively, so a later "handy" constant fails a test rather than shipping | `SettlementFoodStressTest` |
| Two worlds whose households were restored in opposite orders produce equal views, a save-and-reload produces an identical view, and deriving the view five times rewrites no household, person, population or fact | `SettlementFoodStressTest` |
| The command prints the settlement's short count, affected people with the not-necessarily-without-food caveat, today's totals, the longest streak, the drill-down ids, the episode depth naming its coverage, and never the word famine | `SimulationCommandsTest` |
| A settlement with no identities reads zero counts and a gap equal to its whole aggregate; an aggregate larger than the living identities reads a positive gap, a smaller one a negative gap and equal counts zero — the value is never clamped | `DemographicCoverageTest`, `SimulationCommandsTest` |
| A living person raises the represented count; a dead person leaves it; a dead record remains a retained identity whether or not it is householded; householded plus unhouseholded equals the living identities, and a dead household member is never living coverage or a food consumer | `DemographicCoverageTest` |
| Household membership is the households' own member lists: a living identity is householded exactly when one of the settlement's households lists them, and never because of a home, a location or kinship | `DemographicCoverageTest` |
| The modelled household FOOD consumers equal the living householded identities and exactly the V0 demand population, and food stress's `affectedPeople` keeps its living-members-of-short-households meaning — strictly below the aggregate population when the two differ, and unchanged by deriving the coverage | `DemographicCoverageTest` |
| A count that has drifted away from the identities is **observed and not reconciled by the query**: a stored count of 100 against seven living identities — the shape a pre-E4.3 file has — reads a gap of `+93` with both canonical values untouched, and neither is clamped | `DemographicCoverageTest` |
| **The identities are the population**: after every operation that creates or kills a person — a single creation, a cohort into one or two settlements, a birth, a logical death, the fenced physical-death handoff — the settlement's count, `livingPopulationOf` and the coverage view's living count are the same number and the gap is zero; a repeated death subtracts nothing a second time | `DemographicTransactionTest`, `SettlementPopulationAuthorityTest` |
| **Nothing else moves the count**: a household, a membership, a home, an occupation, a location, a projection generation, a kinship link, a building and a resource movement each leave it exactly as it was, and a death touches only its own settlement | `SettlementPopulationAuthorityTest` |
| **The load reconciles**: a stored count larger than the identities is recomputed downward and creates nobody, a smaller one upward and deletes nobody, the dead are never living population, an agreeing world is not even rebuilt (the snapshot instance is the one that was restored), and each settlement is corrected on its own in creation order while the others keep their records | `PopulationReconciliationTest` |
| **The transition is idempotent, deterministic, order-independent and consumes no logical time or identity**: the same file gives the same corrections twice, a shuffled persisted order gives the same result, a corrected world's next load reports nothing, the tick and the next allocated id are exactly what the file implies, and an identity naming a settlement that is not in the file refuses the load rather than guessing a count for it | `PopulationReconciliationTest` |
| **A save cannot capture a stale count**: the count in the document built from a loaded world is the recomputed one, and the transition runs inside the construction of `WorldSimulation`, before anything can hold a reference to the world | `PopulationReconciliationTest.persistenceCannotCaptureTheStaleCount` |
| **Gameplay is independent of count drift**: two worlds with identical identities and counts 195 apart — injected through the reconciliation API, because no production path can produce a divergence any more — produce identical harvests, demand, allocation, food security, food-stress counts, labor and coverage buckets, and only the number and the gap differ | `SettlementPopulationAuthorityTest.twoWorldsWithDifferentCountsProduceIdenticalOutcomes` |
| **Founding is not a demographic act**: a founded settlement holds nobody and reads a population of zero, and the founding fact records the same; `INITIAL_POPULATION` survives only as what a file with no population field decodes to, and the load replaces it | `SettlementTest`, `DemographicTransactionTest`, `SimulationDataRoundTripTest` |
| **The legacy growth step is gone, and the count cannot move without a Person**: a year of logical days with no demographic event leaves `Settlement.population` exactly where it was and the identities unchanged, a save/reload of that world needs zero correction, and a change that would take a count below zero is refused rather than clamped | `SettlementPopulationAuthorityTest`, `DemographicTransactionTest`, `SimulationDataRoundTripTest` |
| **The eight production subsystems compose**: thirty logical days with all of them registered leave every settlement's count equal to its living identities and its gap at zero after every day, every subsystem has visibly done its work, and a world saved and restarted halfway through reaches the same future as one that was never interrupted | `WorldCompositionTest` |
| A cohort raises its settlement's count by exactly its own size — and that is the whole of its demographic effect: the name, capacity and ledger are untouched, nobody is quietly householded, no home is invented, no fact is recorded, and a refused cohort moves no count and consumes no identity | `PersonCohortTest`, `DemographicTransactionTest` |
| Creating a cohort is one bounded commit that allocates ids in request order and refuses the whole batch on an unknown settlement or an invalid name without consuming an identity or creating a member — and it creates identity and nothing else: no birth time, parent, spouse, household, home, occupation, projection or historical fact | `PersonCohortTest`, `MeasureCohortCreationCostTest` |
| Settlements never mix identities or membership; insertion order and shuffled restore order produce equal coverage; a save and reload produce an identical view; deriving the view five times rewrites no settlement, person or household and records no fact | `DemographicCoverageTest` |
| An unknown settlement answers an empty result rather than a zero-filled view, so a missing settlement cannot be reported as a real one containing nobody | `DemographicCoverageTest` |
| The settlement info prints the coverage block with the signed gap and the household food-demand coverage, a negative gap keeps its sign, and the food-stress section names the demographic representation its numbers can reach without changing any food number | `SimulationCommandsTest` |
| Two worlds whose households were created in a different order divide the same store the same way and end the day with the same remainder | `HouseholdConsumptionTest` |
| A commute changes nothing but the location — not household, kinship, birth, occupation, building state or history — and records no fact | `WorkRoutineTest` |
| The cohort commit moves everyone in one rebuild, keeps creation order, and refuses an unknown person without mutating anything | `WorkRoutineTest` |
| Death freezes the last semantic location: a dead person may not be placed at all, including at the location they already hold, and the refusal survives a reload; a living person repeating their location is still a no-op | `SemanticLocationTest`, `SimulationCommandsTest` |
| An at-home location resolves by identity to the home's logical anchor; unfinished, conflicted, unloaded or obstructed physical placement leaves it unchanged | `SemanticLocationTest`, `PersonInterestTest`, `PersonLocationGameTest` |
| A person holds at most one occupation of a closed kind vocabulary, and it is stored on the person with no settlement id, no coordinate and no entity UUID | `OccupationTest`, `SimulationDataCodecTest` |
| A workplace is a logical `BuildingId` that must exist, be workplace-capable and share the person's settlement; a home may serve as a workplace in V0, and there is no projection to contradict | `OccupationTest`, `SimulationDataCodecTest`, `SimulationCommandsTest` |
| A dead person cannot be given, re-roled or cleared an occupation whatever the requested value, death retains the last occupation as history, and the person is excluded from every labor query | `OccupationTest`, `SimulationCommandsTest` |
| Assigning or clearing an occupation changes nothing else on the person — not household, kinship, semantic location or any building — and the operation is idempotent and deterministic | `OccupationTest` |
| Settlement labor, workers by kind and workers at a workplace are all derived from the creation-ordered living people, never stored, and the kinds partition them exactly | `OccupationTest`, `SimulationDataRoundTripTest` |
| A schema 15 file loads with every person unassigned and no workplace, gains no employment history, and keeps every birth, death, kinship, household, location, building and history record exactly | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| An abstract person does not block simulation progression | `PersonLifecycleTest` |
| Only the current active projection epoch is valid; restart invalidates stored active projections | `PersonLifecycleTest`, `PersonProjectionMetadataTest` |
| Actual projection death changes only the exact current person; stale, inactive and duplicate notifications are harmless | `PersonLifecycleTest`, `PersonDeathGameTest` |
| One accepted logical death appends exactly one `PersonDied` fact and retains the exact person identity | `PersonLifecycleTest`, `PersonDeathGameTest` |
| Death is terminal across save/reload and a dead person cannot rematerialize | `PersonLifecycleTest`, `SimulationDataCodecTest`, `LogicalDeathTest` |
| A purely logical death commits the same terminal person and one `PersonDied` fact with no entity, chunk, player or household, and a repeated request appends nothing | `LogicalDeathTest`, `SimulationCommandsTest` |
| Logical death while a projection is active invalidates that generation in the same commit, so the stale notification the adapter may still deliver cannot append a second fact | `LogicalDeathTest` |
| Death, by either authority, keeps the birth time, the parent and spouse links, the household membership and the home, while an unknown birth stays unknown | `LogicalDeathTest` |
| A logical death at the current tick is the only change: settlements, buildings, other people and older facts are untouched | `LogicalDeathTest` |
| A birth transaction returns the exact records it committed — one identity, one membership and one fact, the fact carrying the stored record itself | `BirthTest` |
| Dematerialization invalidates a projection without killing its logical person | `PersonLifecycleTest` |
| Player interest excludes dead people; living people retain the V1 acquisition/retention policy | `PersonInterestTest` |
| Movement inside the hysteresis band cannot recreate a projection; teleport/dimension change/disconnect makes it irrelevant | `PersonInterestTest` |
| Automatic interest uses a once-per-second cadence, explicit ownership wins, and one poll has a hard physical-change budget | `PersonInterestTest` |
| Enumeration and processing order is creation order, never hash-map order | `SettlementsTest`, `SimulationDataCodecTest`, `BuildingsTest` |
| A logical building exists, is owned and persists with no block in existence; its id is allocated, never derived | `BuildingsTest`, `SimulationDataCodecTest` |
| A projection never exceeds its per-cycle cell budget, and a cycle that decides nothing is not a mutation | `BuildingProjectionTest`, `BuildingProjectionGameTest` |
| A batch of observations decides exactly what applying each building on its own decides, cell for cell and block for block | `BuildingProjectionBatchTest` |
| A batch's outcome does not depend on the order its requests arrive in, and the world's buildings stay in creation order | `BuildingProjectionBatchTest` |
| A batch that changes a building keeps every untouched building's instance, and a batch that changes nothing rebuilds nothing | `BuildingProjectionBatchTest` |
| A batch refuses an unfinished building, an unknown building, a repeated building and an observation outside the blueprint, and commits nothing when it refuses | `BuildingProjectionBatchTest` |
| A cell is confirmed by observation, never by the intent to write it, so an interrupted projection resumes safely | `BuildingProjectionTest` |
| A cell already holding its desired kind is confirmed and never rewritten; repeated cycles duplicate nothing | `BuildingProjectionTest`, `BuildingProjectionGameTest` |
| A block the projection did not place is preserved, recorded as a conflict, and pauses the building rather than being overwritten or retried | `BuildingProjectionTest`, `BuildingProjectionGameTest` |
| Re-requesting a conflicted projection resumes from the confirmed cells and does not discard progress | `BuildingProjectionTest`, `BuildingProjectionGameTest` |
| A cell in an unloaded chunk is skipped, confirms nothing, and is still unloaded afterwards | `BuildingProjectionTest`, `BuildingProjectionGameTest` |
| Buildings are state, not a system: a finished building costs one status check and is never polled | `BuildingProjectionTest` |
| A building's progress survives save/reload, and a v8 file migrates to the current schema with no building manufactured | `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| A building's construction starts at zero work, advances only on the hourly cadence, and completes with no world access at all | `BuildingConstructionTest` |
| A projection does no work — and no harm — before the construction is complete, and a record that says otherwise is rejected | `BuildingConstructionTest`, `BuildingProjectionGameTest` |
| Mid-construction and completed-but-unprojected progress both survive a save/reload exactly | `BuildingConstructionTest`, `SimulationDataCodecTest` |
| A real chunk that is not loaded is left unloaded through three in-game hours of construction, and blocks appear only once it is loaded | `BuildingConstructionGameTest` |
| The reported construction and projection breakdowns always cover every building | `BuildingSummaryTest` |
| A household exists, is owned and persists with no materialized member, no projected home and no loaded chunk | `HouseholdsTest` |
| A person belongs to at most one household, and membership order is join order and survives a reload | `HouseholdsTest`, `SimulationDataCodecTest` |
| A household's members and its home belong to its own settlement, every reference exists and restore rejects duplicate identities or reverse relations | `HouseholdsTest`, `SimulationDataCodecTest` |
| One building is the home of at most one household, and clearing a home releases it without touching the building | `HouseholdsTest` |
| A household names its members and its home; the reverse questions are derived, never stored | `HouseholdsTest` |
| Clearing or replacing a home is refused while a member semantically resides there; active projections cannot change semantic location | `SemanticLocationTest` |
| A dead person stays a household member, and a dead person cannot join one | `HouseholdsTest` |
| A pre-household file loads with zero households, and no member, home or household is manufactured | `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| The reported household breakdown always covers every household and every member | `HouseholdSummaryTest` |
| A person's parents are stored once, on the child, at most two, in assignment order; a self, duplicate or third parent is refused | `KinshipTest`, `SimulationDataCodecTest` |
| A spouse pair is one canonical link on the lower id, and either endpoint's `spouseOf` answers it; a second spouse is refused | `KinshipTest`, `SimulationDataCodecTest`, `SimulationCommandsTest` |
| An ancestry cycle is refused on assignment and rejected again on restore, whatever created it | `KinshipTest`, `SimulationDataCodecTest` |
| Death retains parents and spouse; a kinship operation leaves households untouched and a household operation leaves kinship untouched | `KinshipTest` |
| A pre-kinship file loads with no parents and no spouse, and a missing reference, a double claim or a persisted cycle is rejected rather than repaired | `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| A birth time is an optional point on the logical clock; a person that predates it has none, and never acquires one | `TemporalIdentityTest`, `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| An age is derived — the clock minus the birth, monotone, refused before birth — and never stored | `TemporalIdentityTest` |
| Advancing time does no per-person work: a large population is not rewritten, and no aging subsystem exists | `TemporalIdentityTest`, `MeasureTemporalCostTest` |
| Death preserves the birth time, and a dead person still has an age at any past tick | `TemporalIdentityTest` |
| Human time is one conversion — a human day is the clock's day, a year is 365 of them, an age is completed days and years, an unknown birth is never zero, and a query before a known birth is refused while advancing past a birthday rewrites nobody | `HumanTimeTest` |
| A life stage is a derived reading of that age — `CHILD`/`ADULT`/`ELDER` on exact whole-year boundaries at 16 and 60, unknown is never `CHILD` and is never inferred from household, kinship or occupation, an elder is not dependent, and crossing a boundary rewrites nobody, records no fact, dirties no saved byte and registers no subsystem | `LifeStageTest` |
| A demographic rule decides and only a canonical transaction commits: a proposal changes nothing until a tick commits it, a committed birth or death is exactly the canonical transaction and nothing else, and the seam hands a rule immutable records rather than the mutable collections | `DemographicSeamTest` |
| A refused demographic proposal leaves the world exactly as it was — no identity allocated, no count moved, no membership changed, no fact appended — and an invariant violation from the population contract is not swallowed as a refusal | `DemographicSeamTest` |
| A demographic window is settled by proposal order and never double-applied: a death proposed before a birth naming the dying parent refuses that birth, and the same proposals in the opposite order both commit | `DemographicSeamTest` |
| A demographic draw is addressed by subject, so the order a rule visits people in cannot change a number, and a reload at the same tick draws the same values | `DemographicSeamTest` |
| The demographic seam asks the physical world nothing and needs no subsystem: a world with none registered runs, and nothing a rule is handed can reach a chunk, an entity, a player, a persons list or a count | `DemographicSeamTest` |
| **Mortality is a proposal and not a mutation**: an evaluation changes nothing at all, a successful draw changes nothing until the tick's drain commits it, and a window that kills nobody writes no fact of any kind | `MortalityV1Test` |
| **Every band edge is exact** — 0, 1, 14/15, 44/45, 59/60, 74/75 — and the open-ended 75+ band is reachable, which a downward-versus-upward edge walk decides and which the edge test caught the first implementation getting wrong | `MortalityV1Test` |
| **An unknown age stays unknown**: it is not read as 0, not rounded to a band, and not inferred from a spouse link, a parenthood, an occupation, a household, a name or a biological classification; it gets its own explicit fallback hazard | `MortalityV1Test` |
| **Mortality is independent of everything but liveness and a known or unknown age** — name, biological classification, household role, occupation and loadedness all change nothing, and a person with no name and no classification can die | `MortalityV1Test` |
| **A draw is addressed, not consumed**: the same seed, person and boundary tick draw the same value, the order the rule visits people in cannot change a person's draw, and a restart preserves it | `MortalityV1Test` |
| **A committed death is the canonical one and writes exactly one causeless fact**: population moves by one, the identity count does not move, no identity is allocated, no household, spouse or parent link changes, and `PersonDied` still has exactly two components — asserted by counting them, so a later slice cannot quietly add a cause | `MortalityV1Test` |
| **The policy surface holds no state**: every field of `MortalityV1Policy` and of `MortalitySubsystem` is static, and both private constructors throw | `MortalityV1Test` |
| **The rule runs on its 30-day cadence and not on ordinary ticks**, once per boundary, and a restart either side of a boundary neither duplicates nor skips the opportunity | `MortalityV1Test` |
| **Over twelve and a half years of mortality alone, checked on every window**: the settlement counts exactly the living people, no identity is allocated or destroyed, no household is dissolved or moved, every parent and spouse link survives, nobody dies twice, and one death means one fact | `MortalityV1CompositionTest` |
| **A restart in the middle of a long mortality run lands on the uninterrupted world exactly** — same tick, same people, same counts, same facts in the same order | `MortalityV1CompositionTest` |
| **The first generational turnover runs with both rules registered as production**: births are real dated people with two parents and a household, deaths only ever name real living people, population equals the living after every shared boundary, no pair conceives twice inside the spacing interval, and a save mid-run produces the identical final world | `MortalityV1CompositionTest` |
| **Fertility runs before mortality, and the tie-break is pinned rather than assumed**: a seed is searched for the *first* window in which a parent both conceives and dies, and in it the birth commits, the death follows, the child keeps its parent link to a dead parent, and history reads "born, then died" | `MortalityV1CompositionTest` |
| **The other order cannot be constructed at all** — `WorldSimulation` refuses a registration list that is not non-decreasing in `order()`, naming both rules, so the tie-break cannot be reversed by a later editor | `MortalityV1CompositionTest` |
| A schema 12 file loads with unknown birth times, and a known birth later than the document's clock is rejected | `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| A birth commits one identity, an exact birth time, both parent links, a household membership and exactly one fact — or changes nothing at all | `BirthTest`, `SimulationCommandsTest` |
| A refused birth consumes no identity, writes no relation, moves no membership and appends no fact | `BirthTest` |
| Two distinct living parents are required, and a dead person cannot become the parent of somebody born later | `BirthTest` |
| A birth fact names a person the document holds, born at the fact's own tick, with at most one birth fact per person | `BirthTest`, `SimulationDataCodecTest` |
| A schema 13 world gains no birth facts, even for a person whose birth time is known | `SimulationDataCodecTest`, `SimulationDataMigrationsTest` |
| A person born through the transaction is exactly the person that comes back after a save, reload and restart | `BirthTest`, `SimulationDataCodecTest` |
| A birth committed by the focused one-record path is canonically identical to the create-then-assign-then-join composition it replaced, down to the next allocated id | `BirthTest` |
| A person's biological classification is one immutable optional fact: each value is creatable, cohortable and birthable, **unknown is creatable and birthable and is never a default**, and no `Persons` method contains the word "sex" | `ReproductiveIdentityTest` |
| Nothing infers a classification: not a name, a parent slot, a spouse position, a household role, an occupation, a settlement, an age or a creation order | `ReproductiveIdentityTest` |
| The value is carried through every existing transition — birth, occupation, placement, projection, death — and a `PersonBorn` fact snapshots the person **without a second representation**, so the fact still has exactly two components | `ReproductiveIdentityTest`, `BirthTest` |
| Canonical birth records the classification but **does not judge the parent pair by it**: two `FEMALE` parents and a `MALE` newborn commit, because compatibility is fertility's predicate | `ReproductiveIdentityTest` |
| A refused birth consumes no identity, no classification, no membership, no count and no fact, and a failed cohort consumes no id for any member | `ReproductiveIdentityTest`, `BirthTest` |
| A schema 20 world loads with **every** person unknown, and the migration changes no identity, no settlement and no history — even for a person carrying a spouse, parents, a household, a home, an occupation and a birth time, i.e. every tempting inference has material | `SimulationDataMigrationsTest` |
| A schema 21 file round-trips all three values **and** unknown, restore order is irrelevant, and a name this build does not know — `unknown`, `other`, `MALE`, empty — makes the file unreadable rather than something else | `SimulationDataCodecTest` |
| The vocabulary is exactly three values with no `UNKNOWN` constant, and `byPersistedId` refuses a name it does not know | `ReproductiveIdentityTest` |
| No capability method exists: `BiologicalSex` has no `canPregnant`, `canFertilize` or `isFertile` | `ReproductiveIdentityTest` |
| Every person-creation command requires a classification or the explicit `unknown` keyword, and `person info` reports it — unknown printed as unknown, never as a gender | `SimulationCommandsTest` |
| A name is a label and `PersonId` is the whole of identity: two people may share a name, no two distinct people are equal records, nothing addresses a person by name, and `PersonId` is `max(existing) + 1` | `PersonNameSemanticsTest` |
| A name is never derived and never revised: no transition moves it, and the model accepts a string that is not a human name at all — which is exactly why a generator cannot honestly supply one | `PersonNameSemanticsTest` |
| A name reaches history only inside the newborn's own snapshot, so `PersonBorn` still has two components and cannot hold a name that disagrees with the record | `PersonNameSemanticsTest` |
| A blank name is refused before anything is written, consuming no identity | `PersonNameSemanticsTest` |
| A person's human name is optional metadata: a known name and an unknown name are both creatable, cohortable and birthable, and `Optional.empty()` is a stated absence rather than a default | `OptionalPersonNameTest` |
| **`Optional.of("")`, `Optional.of(" ")`, an over-long name and a control-character name are each *refused*, never downgraded to unknown** — unknown is structural, so an upstream bug cannot present as a person the world simply has no name for | `OptionalPersonNameTest` |
| A refused creation consumes no identity and leaves no half-made person, and one invalid draft fails the whole cohort | `OptionalPersonNameTest` |
| An unnamed birth commits identity, classification, parents, household, count and fact exactly as a named one does, and **no birth condition requires a known name**; a refused unnamed birth consumes nothing, and a blank named birth is refused rather than becoming an unnamed one | `OptionalPersonNameTest` |
| No `Person #<id>` string ever reaches a record or a history fact, and `PersonBorn` still has exactly two components | `OptionalPersonNameTest` |
| The A3 seam proposes and commits a real unnamed child, and refuses the same births for the same reasons | `OptionalPersonNameTest`, `DemographicSeamTest` |
| A schema 21 world loads with **every** name known and exactly as written — the step touches no person — and a schema 22 file round-trips a known name *and* an absent one, writing the absence as no field at all | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| A name that is present but blank, over-long or control-bearing makes the file **unreadable** rather than decoding as unknown | `SimulationDataCodecTest` |
| **A settlement's name may be absent, and the absence survives a save and a load** — a known name round-trips, an unknown one is written as no field at all rather than as a blank or a derived label, and a present-but-blank settlement name is refused rather than read as unknown | `SimulationDataCodecTest`, `SettlementTest`, `SettlementsTest` |
| A schema 22 world loads with **every** settlement name known and exactly as written — the 22-to-23 step touches no settlement, including the two places that share one | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| A schema 23 world loads with **every dead-endpoint link archived undated and cleared**, every live-live link left exactly as it is, no tick taken from the history to date an end, and the people list untouched otherwise — while a document already at schema 24 passes through the chain unchanged | `SimulationDataMigrationsTest` |
| A schema 24 file round-trips an ended pair **dated and undated** beside a current one, writes the undated end as **no field at all** rather than as a zero, and an older file with no `ended_pairs` list loads with no ended relationships | `SimulationDataCodecTest` |
| **A pair is either current or ended and never both**; a pair ends once (either orientation); an ended pair names people the file holds; an end is not dated after the document's own clock; and at schema 24 a current link has **two living endpoints** — the rule that makes "current pair" a fact rather than a convention, checked only at 24+ so a legacy file is read in the old vocabulary and then migrated | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| **A death ends the pair its subject is in whichever endpoint carries the link**, a window that kills both endpoints ends it **once**, an unpaired death writes no record, and the survivor is available to the registered pairing rule afterwards with no policy change and no `if the partner is dead` branch | `RelationshipLifecycleTest`, `LogicalDeathTest`, `BatchedDeathCommitTest`, `BatchedPairCommitTest` |
| **A person's lifetime pairs are exactly their ended records plus their current link** — asserted at every boundary of a 150-year sweep — and a death at an annual boundary cannot make its survivor eligible at that same boundary while the next annual boundary can pair them; no person forms two pairs in one boundary; and a migrated schema-23 widow's undated end stays undated when she pairs again | `PairingAfterEndingTest`, `MeasurePairingRateTest` |
| **A world is bootstrapped exactly when it has no simulation document and no content, and never otherwise**: an unrecorded empty world answers yes; a legacy empty schema-22 world answers no *before and after* it is migrated, saved and restarted on the current schema; a fresh document on disk answers no; and a state holding anything answers no whatever the document question says | `FreshWorldTest` |
| **The world epoch is derived, not chosen**: it is non-negative, an exact multiple of the day and of the window both demographic rules dispatch on, and the smallest whole window that contains the oldest authorised founding age — so every such age has a representable birth time and `SimulationTime` still refuses a negative one | `FreshWorldTest` |
| **A fresh world's first tick is not a demographic boundary**, and neither is any tick inside its first window: the epoch is a multiple of the window and the clock is read after it advances, so no rule fires on the tick a world begins | `FreshWorldTest` |
| A bootstrap creates **one** settlement through the ordinary `max(existing) + 1` allocator, with no name, no history and no people, and refuses a world that already holds a settlement or whose clock has moved | `FreshWorldTest` |
| A world's initial settlement records **no founding fact**: `foundSettlement` is the observed transaction and still records one, and the bootstrap does not call it — so a bootstrapped world's history is empty and a later operator founding is its first fact | `FreshWorldTest`, `SettlementFoundedTest` |
| **A world begins with its settlement *and* its people in one operation, and there is no save request between them** — `FreshWorld.begin` is the epoch, the settlement and the founding population, so a world recorded as begun with nobody in it is not a state this code can be interrupted into | `FreshWorldFoundingTest` |
| **Every founder is dated, so mortality's unknown-age fallback carries none of them** — and every founder's age is derived from the stored birth time afterwards rather than stored | `FreshWorldFoundingTest` |
| **A new world begins with candidates the frozen rules can actually use**: living founders, known ages, `FertilityV1Policy`-eligible pairs, every pair sharing one household, and an empty history | `FreshWorldFoundingTest`, `CampaignATurnoverTest` |
| **Producing the founders runs no demographic window and writes no fact**: the clock is at the epoch when the beginning returns, `epoch + 1` after one tick changes nothing and records nothing, and the first boundary is exactly one window later | `CampaignATurnoverTest`, `FreshWorldFoundingTest` |
| **A founded world turns its population over by itself** — without an operator, a player or anything loaded, the production subsystems produce an autonomous birth *and* an autonomous death, and every population change is a real `Person` transition: persons = founders + births, dead identities = death facts, and no fact type other than `PersonBorn`/`PersonDied` exists | `CampaignATurnoverTest` |
| A restarted founded world continues rather than beginning again — no second bootstrap, no second settlement, no second founding — and ends byte-identical to the world that was never interrupted | `CampaignATurnoverTest` |
| **A founding plan is a pure function of its size and the epoch**, so two fresh worlds of the same size are byte-identical and the candidate comparison is a comparison of models rather than of seeds; **no two founders share a `birthAt`** and none of them crosses an age boundary in the same window | `FoundingPolicyTest` |
| **The age bands are apportioned exactly at every size**: the counts sum to the population, no founder is lost or invented in the rounding, and a small population still gets somebody old enough for mortality to act on | `FoundingPolicyTest` |
| **Every founder has known biology, and paired founders are one of each** — `INTERSEX` is representable and never generated, because no frequency was ever decided | `FoundingPolicyTest`, `FreshWorldFoundingTest` |
| **Pairs are eligible by the rule that will read them and always begin in one household**: the pairing satisfies `FertilityV1Policy`, every pair shares a household, no founder is in two, and households are four where four fit and never split a pair | `FoundingPolicyTest` |
| **The pairing produces no extreme age gaps** and leaves the older tail of the eligible population unpaired, so a founding world is not systematically marrying sixteen to forty-four because its input order happened to | `FoundingPolicyTest` |
| **The epoch's oldest authorised founding age is the policy's own constant**, so the clock a world begins at is always large enough to hold the oldest life the policy states, and a plan needing an earlier birth is refused rather than clamped | `FoundingPolicyTest` |
| The method that ensures the simulation file's **own directory exists** before writing is pinned, because a world that cannot record itself is the one failure a fresh world cannot recover from | `SimulationPersistenceServiceTest` |
| A projected entity's label is derived from `PersonId` at materialisation time, is not the person's name, and does not appear in the record it renders | `PersonProjectorLabelTest` |
| `person info` prints `name: unknown` in the name field, never an id-derived reference and never `Optional[`, and an id-derived reference elsewhere is derived at render time and stored nowhere | `SimulationCommandsTest` |
| **No rename exists**: `Person` has no `withName`, `rename` or `assignName`, and no transition revises a known name or fills in an absent one | `OptionalPersonNameTest` |
| The implemented name component is `Optional<String>` **exactly** as the A4.4.1 cost harness priced it, so the recorded figures still describe this code | `PersonNameRepresentationShapeTest` |
| **A batched birth window leaves the world identical to the same births committed one at a time** — people, ids, membership, counts and facts — because batching changes when the world is rebuilt, never what it contains | `BatchedBirthCommitTest` |
| A window returns **one outcome per proposal in proposal order**, mixing committed and refused, and a refused proposal consumes no identity so accepted ids are contiguous with no gap where it was | `BatchedBirthCommitTest` |
| An empty window touches nothing; a window of one is the canonical birth; a structural failure in one proposal leaves the **whole** window unpublished | `BatchedBirthCommitTest` |
| Births into one household keep the membership order single births would have produced, and births across households and settlements leave every count equal to its authoritative living-person count | `BatchedBirthCommitTest` |
| Every committed child earns **exactly one** `PersonBorn` fact in committed order — a window is never collapsed into an aggregate fact | `BatchedBirthCommitTest` |
| A batch still judges nobody by their biology: two recorded male parents and a female newborn commit | `BatchedBirthCommitTest` |
| Duplicate names, unknown names and stated-or-unknown biological sex are all carried through a batch unchanged | `BatchedBirthCommitTest` |
| A committed window survives save and restart with **no demographic reconciliation** afterwards | `BatchedBirthCommitTest` |
| **A3's mixed-window ordering survives batching**: `death(P)` then `birth(P)` still refuses the birth, `birth(P)` then `death(P)` still commits both, and a death between two runs decides the second run and not the first | `BatchedBirthCommitTest` |
| **A batched death window leaves the world identical to the same deaths committed one at a time** — records, counts, facts and refusals — and a window of one *is* the single canonical death, because the single method delegates rather than re-implementing | `BatchedDeathCommitTest` |
| **The same person proposed twice in one window dies once**: the second proposal is refused with the repeat message, decrements nothing, and writes no second fact, because a run is judged against the deaths already accepted in it and not only against the pre-batch world | `BatchedDeathCommitTest` |
| A person already dead before the window, an unknown person, and a duplicate inside one run each produce **one outcome per input** and mutate nothing; an empty window touches nothing; a partly-refused run stays internally consistent | `BatchedDeathCommitTest` |
| **Death allocates no identity**: an accepted death, a refused death and a whole batched window all leave the next identity exactly where it was, because death creates no person | `BatchedDeathCommitTest` |
| A death preserves everything the record held but liveness — name, sex, birth time, settlement, parents, **canonical spouse and household membership** — and a batch writes **no** household, spouse or parent record at all, so a hundred deaths rebuild the people once and leave every affiliation byte-identical | `BatchedDeathCommitTest` |
| Every accepted death earns **exactly one** `PersonDied` in accepted-input order, never a summary, and the fact still has **exactly two** components — so no cause can be added quietly | `BatchedDeathCommitTest` |
| **A death the history guard blocks publishes nothing**: the person is still alive, the count has not moved and no fact exists, which is the partial-publication hole the old single-death path had open | `BatchedDeathCommitTest` |
| A batched death window survives save and restart with **zero** population reconciliation corrections, dead state, affiliations and history intact | `BatchedDeathCommitTest` |
| **A3's mixed-window ordering survives death batching too**: `Death, Birth` still refuses the birth for a dead parent, `Birth, Death` still commits both, `Death, Death, Birth, Death` splits into three runs at the type boundaries, and a duplicate death split across two runs is still refused the second time | `BatchedDeathCommitTest` |
| **A founder is a person with a known `birthAt`, no parents, and no history at all** — no `PersonBorn` and no substitute under another name, because a founder predates the record. History before a founding commit equals history after it | `FoundingCommitTest` |
| Every founder carries **its own** birth time, so a population has heterogeneous ages rather than one shared timestamp; a name may be known or unknown and nothing is invented; all three biological classifications and unknown pass through unchanged; every founder is living, at their own settlement, unassigned, and unmaterialized | `FoundingCommitTest` |
| A birth time later than the current clock is **refused** — not clamped forward and not turned into an unknown age — and a time before the world's origin is *structurally* impossible, because `SimulationTime` refuses a negative tick. Age afterwards is derived, never stored | `FoundingCommitTest` |
| Identities are allocated **in founder order**, contiguously, and unaffected by household or pair ordering. **A refused plan consumes no identity**, so a corrected plan allocates the ids the failed one would have | `FoundingCommitTest` |
| **A founder reference never reaches the record.** The two expected `Person` records are built field by field and asserted equal, so a founder flag, a stored ordinal or a stored age would fail the test | `FoundingCommitTest` |
| Every referenced settlement must already exist, and each affected settlement's count moves by exactly the number of founders committed into it — the stored count equalling the authoritative living identities, with nothing to reconcile | `FoundingCommitTest` |
| Explicit household membership is exact and in order; a founder may not be in two households or added twice; a member of another settlement's household is refused; a household that names nobody is a plan defect; a population may begin with **no** households at all; and membership claims co-residence and neither kinship nor partnership | `FoundingCommitTest` |
| An explicit pair is stored once on the **lower id**, and **`pair(2, 5)` and `pair(5, 2)` produce byte-identical people** — the orientation a plan was typed in cannot change what is persisted. Self-spouse, a second spouse and a reference naming nobody are all refused | `FoundingCommitTest` |
| **The commit applies no fertility biology**: two men of fertile age, and two people whose sex is unknown, are both recorded as married without complaint | `FoundingCommitTest` |
| **Nine malformed plans** — a refused name, a future birth, an unknown settlement, a household naming nobody, a pair naming nobody, a founder in two households, a second spouse, a self-spouse, a cross-settlement member — each leave people, households, settlements, history **and the next identity** exactly as they were | `FoundingCommitTest` |
| The transaction **refuses a world that already has people**, so it cannot inject strangers into a living civilization. That is a safety invariant of the commit rather than the activation rule: the one automatic caller is a world's beginning, and a world with a settlement and nobody in it is still not founded | `FoundingCommitTest`, `FreshWorldFoundingTest` |
| A founded world survives save and restart with **exact** canonical equality — ids, names, birth times, households, spouse links, history — **zero population corrections**, and age still derived from the stored birth time on the other side | `FoundingCommitTest` |
| The batch pays **one rebuild per owning collection per window**, not one per death — asserted as an **allocation ratio** against *k* (1,234.75 MiB against 12.40 MiB at 100k identities, a ratio of 99.6 against a `k/2` threshold), so a refactor returning to per-death `replace` fails a measurement instead of passing silently, and with no production counter added for it | `MeasureDeathVolumeCostTest` |
| The timing tables in `PERFORMANCE.md` are **one run of three**, and the spread is recorded beside them: the 1M batched hundred-death window measured 174 / 563 / 235 ms and the one-at-a-time path 23,718 / 31,357 / 29,536 ms on the same host, so the honest claim is a **range** and no conclusion is drawn from a single run | `MeasureDeathVolumeCostTest` |
| A real server, driven by RCON on the same `world-coverage` world, killed two people in one settlement and one in another through the delegated path: the two settlements moved by exactly two and one, the others did not move, the identity count was unchanged, the fact count rose by exactly the accepted deaths, the repeated death and the unknown person each refused in their own words, the households kept their dead members in place, a surviving child still read both its dead parents, and the restart reloaded all of it with **zero** population corrections | recorded in the real-server section above |
| The batch pays **one rebuild per owning collection per window**, not one per child — asserted as an allocation ratio against *k*, so a refactor returning to k rebuilds fails a measurement rather than passing silently | `MeasureBirthWindowCostTest` |
| A pair is eligible only when **every** hard condition holds, and each condition has a case that fails only it: alive, known age, inside `[16, 45)`, biology the model can read, one shared household, and 730 days since the last child | `FertilityV1Test` |
| The age window is A4's own constant, **not** `LifeStage.ADULT`: they coincide at sixteen, and the test pins both the coincidence and the fact that adulthood ends at 60 while fertility ends at 45, so coupling the two would fail | `FertilityV1Test` |
| `INTERSEX` and an unknown classification are both refused as **`BIOLOGY_INSUFFICIENT`** — a statement about what the model records, never a claim that a person cannot reproduce — and the enum's own name is asserted, because a value called `INFERTILE` would have asserted the thing the model does not know | `FertilityV1Test` |
| An unknown age or an unknown biology is **never turned into a value** by an eligibility decision; the record still says unknown afterwards | `FertilityV1Test` |
| A birth dated after the window is refused by name rather than clamped into a newborn or turned into an arithmetic failure | `FertilityV1Test` |
| A pair is evaluated **once** per window even though both endpoints are visited, and the model refuses to store the link on the higher id — the invariant that makes "carries a link" mean "is the owner" | `FertilityV1Test` |
| **Two** pairs in one window each get one opportunity and neither reaches the other: the test recomputes both pairs' decisions from their own coordinates, so a rule that asked a pair twice, or let one pair's position in the pass change another's answer, would fail on the count | `FertilityV1Test` |
| The draw is addressed by the pair, the window and the seed and **nothing else**: the test recomputes both draws from their coordinates and asserts the proposal matches value for value, so an address that leaked a traversal index, a hash order or a counter would fail | `FertilityV1Test` |
| A person's **name** changes neither eligibility nor the draw, and unnamed parents are candidates like any other | `FertilityV1Test` |
| A committed child is a real **unnamed** `Person` with two parents, a stated biology of its own, exactly one `PersonBorn` fact, a household membership, and a count that moved by one — and the newborn's classification over a spread of seeds takes **both** values of the two-way split and never the third | `FertilityV1Test` |
| Eligibility writes **no history** whatever it refuses, and an ineligible pair, a failed draw and an evaluation itself each change nothing at all | `FertilityV1Test` |
| Cadence is a boundary, not a rate: two ordinary ticks run no pass, the boundary runs exactly one and the same tick commits it, and the child is dated at the boundary | `FertilityV1Test` |
| The next opportunity is the **first** window past the spacing interval, and a restart at a committed boundary does not repeat it | `FertilityV1Test` |
| The rule leaves **no** fertility index, age bucket or candidate list in the world, and asks the physical world nothing at all | `FertilityV1Test` |
| The **production subsystem set is what the harnesses and the composition test register** — eight subsystems, and a month of composed days containing real demographic and pairing rules still invents nobody and forms no pair, because no identity in that world is dated, paired or biologically described and no boundary it reaches is a pairing boundary | `WorldCompositionTest`, `MeasureIdentityDailyCostTest`, `MeasureDirtyStateCostTest` |
| Over thirty years and four seeds, checked on **every window**: the count equals the living identities, one `PersonBorn` fact per two-parented person and no other birth record, no child in a household that is gone, and no dangling parent edge | `FertilityLongRunTest` |
| **No pair ever produces two children inside the spacing interval**, checked over every pair in a thirty-year run rather than on the boundary a short test would look at | `FertilityLongRunTest` |
| A restart twelve years into a thirty-year run lands on the **uninterrupted world exactly** — same identities and ids, same memberships in order, same count, same facts in the same order | `FertilityLongRunTest` |
| A settlement is state, not a system: it receives no per-tick work | `SubsistenceDriftSubsystemTest` (object identity between boundaries) |
| Population and capacity stay within their validated ranges | `SettlementTest`, `SubsistenceDriftSubsystemTest` |
| Time passing moves no population: a year of logical days leaves the count at the identities | `SettlementPopulationAuthorityTest`, `SimulationDataRoundTripTest` |
| Logical identity is deterministic and independent of any external source | `SettlementsTest` |
| Migrations preserve identity, founding time and history | `SimulationDataMigrationsTest`, `SimulationDataRoundTripTest` |
| A migration never manufactures data or derives a value from the clock or contents | `SimulationDataMigrationsTest`, `SimulationDataCodecTest` |
| Save/reload without elapsed simulation preserves semantic state | `SimulationDataRoundTripTest`, `SimulationDataCodecTest` |
| Defaultable fields are written explicitly, even when they hold the default | `SimulationDataCodecTest` |
| Invalid data is rejected, never repaired into something plausible | `SettlementTest`, `SimulationDataCodecTest` |
| Ordinary state movement records no history facts | `SubsistenceDriftSubsystemTest`, `WorldSimulationTest` |
| The simulation owns its own mutation; no public setters | `SettlementTest`, `SubsistenceDriftSubsystemTest` |
| The core is free of Minecraft types | `:simulation:checkNoMinecraftReferences` |
| The world port cannot force-load a chunk or express a global scan | interface shape, documented in [adr/0002](adr/0002-module-boundaries.md) |
| A captured generation is frozen: it shares the world's lists rather than copying them, and sees nothing committed after it | `SimulationSnapshotTest` |
| A request is not a write; the file changes only at a flush | `SimulationPersistenceServiceTest`, `PreparedSaveFileTest` |
| A flush commits the newest requested generation or refuses — it never commits an older one, and never reports success for queued work | `SimulationPersistenceServiceTest` |
| An older preparation that finishes late can never become authoritative over a newer committed generation | `SimulationPersistenceServiceTest` |
| One active and one pending generation, with a third request coalescing the second away | `SimulationPersistenceServiceTest` |
| A failed preparation leaves the previous file valid and does not disable the fallback; a partial candidate is never promoted | `SimulationPersistenceServiceTest` |
| An abandoned candidate is deleted at startup and never treated as authority; only `simulation.dat` is read | `SimulationPersistenceServiceTest`, `PreparedSaveFileTest` |
| The prepared file is byte-identical to what the game's own writer produces, and reloads a birth or a day boundary whole | `PreparedSaveFileTest` |

Note the world-port row honestly: it is enforced by the *shape* of `WorldView` — two methods, no
collections — and by the boundary check on its one implementation using `hasChunk`. No simulation
subsystem calls `WorldView` at all. The separate V1 interest adapter uses `getChunkNow` plus explicit
FULL/entity-ticking/primed-heightmap checks; its no-force-load behavior is exercised on the real dev
server rather than mocked as a core result.

**A3 has no live-server subsection, and that is its result rather than an omission.** The demographic
seam changed no command, no diagnostic and no registered subsystem, so a dedicated server run would
print the same lines A2's run printed and claim nothing new. What the seam needed proved — that a
rule-shaped caller can decide without mutating, that a refusal writes nothing, that a committed
transition is exactly the canonical transaction, that proposing costs nothing — is asserted at the
fixture layer, against the same `WorldSimulation` transactions the live server calls.

### Not yet enforceable

These are the invariants the architecture is built to support, recorded so that the first feature
touching any of them is tested against the right property rather than inventing one afterwards.
**None has a test, and none should until the system exists** — a test for a system that does not
exist tests nothing and is worse than no test, because it looks like coverage.

| Invariant | Why it is not testable yet |
| --- | --- |
| Chunk unload alone cannot advance, kill, create or destroy a civilization object beyond the person slice | The person path is checked by core tests and dedicated-server verification, but the core still cannot read chunk state and no broader physical domain exists whose unload behaviour can be automated. |
| Labor availability is matched by demand, and work is bounded, resumable and server-authoritative | V0 derives only what exists today: an occupation label, the people who hold it, and a daily home/work alternation between two phases. There is no labor demand, no production, no work content and no physical work attached to a job, so the invariant has nothing to fail against yet. |
| A logical transaction commits at most once beyond the founding, birth, death and identity-cohort operations | Those four domain operations have invariant tests; there is no general cross-object transaction concept. |
| Exactly one fidelity level resolves an outcome | There is one fidelity level, so this is trivially true and not yet a distinction. |
| Player modifications are never silently destroyed unless an explicit policy permits it | **Now partly enforced for buildings**: an unexpected block is preserved and recorded rather than overwritten, and no operation can remove a block at all, because a blueprint cell may only name a placeable kind. Still unenforced for any future physical domain. |
| Large physical world work beyond bounded person projection is bounded, resumable and idempotent | **Now enforced for buildings**: an 8-cell per-cycle cap, a progress bitmask that is its own resume cursor, and observation-only confirmation. The *general* rule across every future physical domain is still unenforceable until a second such domain exists. |

See [MATERIALIZATION.md](MATERIALIZATION.md) for the model these describe.

## Core unit tests

The reason the core is a separate module: `SimulationTime`, `WorldSimulation`, `Settlements`,
`Settlement`, `WorldPosition`, `WorldDimension`, `WorldHistory`, `SettlementFounded`,
`SubsistenceDriftSubsystem`, `FreshWorld` (the epoch, the discriminator and the beginning),
`FoundingPolicy` (the founder count, the age bands, the biology, the pairs and the households),
`SimulationData` and the migration chain are all tested with no Minecraft on
the classpath, in a couple of seconds. Anything that can be tested here must be, because this is
the only layer that stays fast as the simulation grows.

The properties currently pinned:

- the clock advances exactly one tick per tick, and a restored clock neither repeats nor skips;
- **the foundation composes, rather than only passing one feature at a time**: the five subsystems the
  server registers, in the server's order, run for thirty logical days over a world with buildings,
  households, occupations and a store, and after *every* one of those days each settlement's count
  still equals its living identities with a zero gap; construction finishes on its own hourly cadence,
  drift moves capacity on its ten-day one, the routine walks the eligible workers out and back on the
  phase boundaries, harvest and consumption both run and exactly balance — and history gains not one
  fact, because ordinary state is not an event; and a world saved and restarted halfway through
  reaches exactly the same thirtieth day as one that was never interrupted, with the load reporting
  nothing to correct (`WorldCompositionTest`);
- **resource accounting is honest arithmetic**: exact credit and debit, a spent-to-zero quantity is
  legal and readable, an overdraft and an overflow and a non-positive amount are all refused, and
  every refusal leaves the settlement record unchanged because the ledger is finished before the
  record is replaced;
- **food production is a bounded, deterministic, whole-world operation**: the daily pass is
  `min(labor, capacity)` with both multipliers named, credits only `food`, spends nothing, records
  no fact, and runs on the day boundary and nowhere else;
- **the batched commit means what the single one means**: a batch equals the same credits applied in
  order one at a time, is atomic as a whole, preserves the creation order, and leaves an untouched
  settlement identical by identity;
- people receive deterministic ids, survive persistence with their settlement association, continue existing
  while abstract, and keep the same id through dematerialize/rematerialize;
- only the latest active projection epoch can report death; stale, inactive and duplicate reports are
  no-ops, and dematerialization is not death;
- one accepted death retains the same id/name/settlement/epoch, appends one `PersonDied` snapshot,
  blocks every later materialization and remains dead through save/reload;
- **semantic location is explicit and physical-neutral**: a home location is accepted only for a
  member of a household with a same-settlement home building; a household member without that state
  remains `AT_SETTLEMENT`; and neither an unloaded chunk nor a projection state changes the saved
  location;
- **a dead person's location is terminal in every direction**: both the same-location no-op and a
  change of variant are refused, death itself does not rewrite the location, the frozen reference
  survives save/reload, and the placement commands inherit the refusal rather than their own;
- **an occupation is one field on the person and nothing else**: assigning or clearing it leaves
  kinship, household, semantic location and every building untouched, a dead person can be neither
  assigned, re-roled nor cleared whatever the value requested, a workplace must exist, be a
  workplace-capable building and share the person's settlement, and clearing is idempotent;
- **labor is derived, never stored**: a settlement's workers, its workers by kind and a building's
  workers are all scans of the creation-ordered people, the dead are excluded, and a person
  assigned in one world is assigned in the other after a save/reload;
- **the daily routine is a function of the clock**: the phase comes from `tick % TICKS_PER_DAY`
  against two named constants, an eligible abstract worker moves home to work and back on the exact
  boundary ticks, each missing prerequisite means no movement, death freezes `AT_WORK`, a relocate
  ends the person's projection, a work anchor resolves through the workplace without touching the
  world, and a commute changes nothing but the location;
- **a purely logical death reaches the same terminal state with nothing physical anywhere**: the
  world fixture throws if asked about game time or chunks, and an abstract person still becomes dead
  with exactly one fact at the current tick, keeps their birth time, kinship, household membership
  and home, cannot materialize, and cannot die twice;
- **the two death authorities converge**: identical worlds killed physically and logically come back
  with equal canonical people, history and household lists, the only difference being the projection
  epoch of somebody who was never materialized;
- saved active projections are invalidated on restart, while a persisted corpse cannot be resurrected;
  the model has no entity UUID or whole-entity writeback;
- subsystems run in a fixed order and only on their declared cadence;
- duplicate subsystem ids and non-positive cadences are rejected;
- **settlements are reachable but never ticked** — 500 ticks leave a settlement untouched, which is
  the guard on "state is not a system";
- settlement validation: blank, overlong and control-character names, missing arguments, ids below
  1, coordinates outside the world, malformed dimension ids;
- allocation is deterministic, and two independently built worlds are indistinguishable;
- enumeration exposes no mutable collection and earlier snapshots never change;
- duplicate ids are rejected on the load path, names are not identity;
- **history is append-only in time order** — a fact dated before the newest one is refused, facts at
  the same tick keep their recorded order, and `restore` refuses an out-of-order stored history;
- a founding fact cannot disagree with the settlement it carries about when it was founded;
- **founding through the simulation records history; creating through the set does not** — the two
  paths are deliberately distinguishable, so the join that matters cannot be forgotten silently;
- the projection round trip (create → project → migrate → restore), the v1 → v2 upgrade, and the
  v2 → v3 upgrade that keeps settlements and **adds no history it never recorded**;
- **a world saved with a chosen seed reloads with that exact seed**, not the default — the
  foundation for restart continuity;
- **save and reload continues the random sequence rather than restarting it**: a world run straight
  through and a world saved and rebuilt partway must end in the same place, checked over a further
  thirty drift runs. A world that re-seeded itself on load, or replayed its generator, would repeat
  values it had already used and diverge here;
- history survives the same round trip, including a fact about a settlement in another dimension;
- **population is never negative**, is part of settlement equality, and a reloaded world resumes
  from the population it saved rather than the founding baseline;
- **population moves only at day boundaries** — 23,999 ticks change nothing, tick 24,000 adds one —
  and only when a subsystem is registered: the same world with no subsystem registered does not move;
- **population evolution is deterministic over a simulated year**: two independently built worlds,
  advanced 365 days each, end with identical populations, equal settlement lists and equal persisted
  data;
- population changes record **no history facts**, so a growing world does not accumulate a fact per
  day;
- the v3 → v4 upgrade keeps settlements and history and gives every settlement the founding
  population baseline, crediting no elapsed time.

Randomness and drift ([ADR-0010](adr/0010-deterministic-randomness.md)) are pinned as a group,
because each test corresponds to a way a seeded source could plausibly go wrong:

- **the same coordinates always give the same value**, in any instance — a draw is a pure function
  of seed, stream, tick and subject id, not of call order;
- **drawing the same coordinates twice is idempotent**, because the source is stateless and has no
  cursor to advance;
- **different seeds diverge** over hundreds of draws, and **adjacent seeds are uncorrelated**, so
  the mixer's avalanche is actually doing something;
- **every coordinate matters**: different tick, different subject, different stream each change the
  result, and two streams produce all nine outcome pairs rather than being the same number twice;
- **a subject's value does not depend on the order it was visited in**, which is what makes the
  drift pass safe to iterate;
- **two sources share no state**, so two simulations in one JVM cannot perturb each other;
- **every `long` is a usable seed**, including zero, negatives, `Long.MIN_VALUE` and `MAX_VALUE`;
- a non-positive bound is rejected rather than silently returning zero;
- **drift changes capacity by at most one per run**, and capacity moves in **both** directions over
  a long run — a drift that only ever grew would be a bug, not a model;
- **capacity never leaves `[0, MAX_CAPACITY]`**, checked over hundreds of runs from each edge, not
  just from the middle;
- **two worlds with the same seed evolve identically** over 150 drift runs, in capacity and in the
  population that reacts to it; **two worlds with different seeds diverge**;
- **nothing happens between drift boundaries**, asserted by object identity rather than by value: a
  settlement is not merely unchanged, it is the same object, so it cannot have been rewritten
  every tick;
- the drift interval is a whole number of days, and is rarer than the daily food and consumption
  boundaries;
- **drift alone changes no population**, because nothing moves a settlement's count except a Person
  transition;
- **drift records no history facts** — 200 drift runs leave history empty;
- an empty world drifts nothing and does not fail; a no-change draw does not replace the settlement;
- an earlier snapshot is unaffected by a later drift run;
- **capacity cannot be mutated from outside the package** — `withSubsistenceCapacity` is asserted
  non-public, and `withPopulation` is held to the same standard, so neither field can be set by a
  command.

The capacity rule ([ADR-0009](adr/0009-subsistence-capacity.md)) is pinned as a group, because
its value is that the *whole* rule is one story rather than a set of independent numbers:

- a newly founded settlement starts at **0** people with capacity 200: founding is not a demographic
  act, and capacity is an abstract limit rather than a target anyone grows towards;
- capacity moves by one, is clamped to its bounds rather than rejected, and a settlement at a bound
  simply does not move, without re-rolling the draw;
- population never becomes negative: the count is the living identities, and a decrement with no
  identity behind it is refused rather than clamped;
- two identical worlds advanced a year remain identical (populations, capacities and settlement lists);
- save → reload carries the stored population and capacity exactly, and the next load reconciles the
  count to the living identities;
- the v4 → v5 upgrade keeps saved populations exactly and gives every settlement the founding
  capacity baseline;
- drift preserves creation order, and a settlement whose capacity does not move is not even replaced.

The household rules ([ADR-0014](adr/0014-households.md)) are pinned as a group, because the whole
value of the slice is that a set of relations holds at once and independently of the world:

- a household is created with one id, one settlement, no members and no home, and its id is
  `max(existing) + 1` and continues after a reload rather than restarting;
- several people belong to one household **in the order they joined**, and the order is what comes
  back after a save — asserted as a list, not as a set;
- a person belongs to at most one household: joining a second one is refused and changes nothing;
  adding the same person to the same household twice is refused for the same reason;
- the household record itself rejects a duplicate member, so a corrupt record cannot be constructed
  even by a caller that bypassed the collection;
- a member must exist and live in the household's settlement, and an unknown household or an unknown
  person is refused rather than silently created;
- a **dead** person remains a member and is still found by the derived membership scan, while a dead
  person cannot join a household — a death is not something a household acquires afterwards;
- a household lives in a building without touching it: the building is not replaced, and it is still
  a valid home with no blocks, no projection and a chunk that has never been loaded;
- one building is the home of at most one household; assigning the same home twice changes nothing
  (identity, not equality — the record is returned unchanged); moving releases the previous home
  without touching that building; clearing a home leaves members and building alone;
- the reverse questions are answered by scanning the one canonical direction: a person's household,
  and a person's home reached through their household;
- households survive save/reload and a restart with **no** member materialized and no home projected,
  and `restore` refuses duplicate household ids;
- `SimulationData` refuses a household in a missing settlement, a missing or cross-settlement member,
  a missing or cross-settlement home, duplicate household ids, duplicate members, a person in two
  households and a building that is two households' home — the checks that need every list at once,
  made where the list is assembled for the writer;
- **restoring an empty list gives an empty world, not an invented one**, and a schema 10 document
  gains no households — the same "recorded, not deduced" rule history follows;
- and a household's creation, membership and residence leave settlements, people, buildings and
  history **object-identical**: nothing else in the world was perturbed by any of it.

The kinship rules ([ADR-0015](adr/0015-kinship.md)) are pinned as a group, because the value of the
slice is that one relation holds under every way it can be attacked:

- a person carries up to two parents **in the order they were assigned**, and the order is what comes
  back after a save — asserted as a list, not a set;
- the child's record refuses a self-parent, a duplicate parent and a third parent, and the collection
  refuses an assignment that would close an ancestry cycle, naming the person it would close through;
- a spouse pair is stored once, on the lower id, and `spouseOf` answers the same spouse from **both**
  endpoints — symmetry by construction rather than a field somebody has to remember to update on both
  sides;
- a person with a spouse cannot be given a second one from either side, and a self-spouse is refused
  by the record itself;
- death keeps every kinship fact: a dead person is still a parent of their children and still a
  spouse, and no household is touched by any of it;
- a kinship operation leaves households, settlements, buildings and history **object-identical**, and
  no household operation changes a parent or a spouse — the two relations are independent by
  construction, not by convention;
- save/reload returns the exact parent list, order included, and the same one canonical spouse link;
- `restore` refuses a missing parent or spouse, a person with two persisted links, two pairs claiming
  one person and a persisted ancestry cycle, and a schema 11 document loads with no parents and no
  spouse at all — the encoded form of "recorded, not deduced".

The temporal rules ([ADR-0016](adr/0016-temporal-identity.md)) are pinned as a group, because the
claim is not that time is stored but that **nothing has to happen** for a person to get older:

- a known birth time survives save/reload exactly, and an unknown one stays unknown forever — as the
  clock advances, as the world is saved, and across the migration that introduced the field;
- a person's lifetime at a time is the clock minus the birth, so it changes only because time moved;
  asking about a time before the birth is refused instead of answered with a negative age, and the
  answer is monotone in the time asked about;
- **advancing a large population does no per-person work**: 20,000 people cross day boundaries with
  every one of them still the same object afterwards, and no subsystem anywhere in the tick visits
  them;
- death keeps the birth time, and a dead person still has an age at any past tick, with the death
  snapshot carrying the exact birth;
- a birth later than the clock the document was written at is rejected at the document boundary,
  while a birth before a settlement's founding is accepted, because people can predate settlements;
- advancing time leaves kinship, household membership, projection state and history identical.

The birth rules ([ADR-0017](adr/0017-birth-transaction.md)) are pinned as a group, because the
transaction is the one place where several pieces of state must agree or none of them may exist:

- **one birth writes exactly five things** — one identity, the operation's own tick as the birth
  time, both parent links in the order they were named, the household membership and one `PersonBorn`
  fact whose snapshot carries the parent ids — so history can say who the parents were without
  joining into live state;
- **a refused birth changes nothing at all**: after a duplicate parent, a missing parent and a dead
  parent were each refused, the people, households and history lists were equal to what they were and
  the next successful birth took the identity the failures did not consume;
- **the time is the operation's, not the caller's**, and a world whose clock is behind its newest
  recorded fact refuses before writing anything, because the pre-checks are exactly the rules the
  individual operations would apply and they all run before the first write;
- **the parents need not be anything else** — not spouses, not members of the newborn's household,
  not even in its settlement — while the newborn's settlement is the household's;
- **the focused commit is behaviorally invisible**: a birth through the transaction and the same birth
  built by create, then one parent at a time, then joining, then recording produce equal people,
  households and history lists, the same final person and the same next allocated id — and a refused
  person-side commit consumes no identity;
- the refusals name what is missing: a dead parent, an unknown household, an unknown parent, two
  names for one parent;
- save/reload restores the exact person, the exact fact snapshot and the membership, and a reloaded
  world continues the sequence: the next birth takes the next id and appends the next fact;
- a document with a birth fact naming a missing person, a birth fact whose tick disagrees with the
  person's stored birth time, two birth facts for one person, or a death fact whose person is missing
  is rejected rather than repaired — and a schema 13 document, which has no birth facts, gains none
  even when a person's birth time is known.

Cohort identity creation ([ADR-0034](adr/0034-cohort-identity-creation.md)) is pinned as a group,
because it is the one operation that creates people in bulk and therefore the one that could fabricate
a history nobody wrote down:

- **a cohort is a batch, not a second kind of person**: a cohort of one produces the record
  `createPerson` produces, field for field, and ids are allocated contiguously in request order;
- **one refusal fails the whole request and consumes nothing**: an unknown settlement is refused
  before an identity is allocated and a refused name while the records are being built, and in both
  cases no member is created, no fact is recorded and the next identity created is the one the failed
  batch would have started at, so nothing is reused and no gap is left;
- **it creates identity and nothing else**: every created person is alive with an unknown birth time,
  no parents, no spouse, `UNASSIGNED` occupation, an `AT_SETTLEMENT` location and no active
  projection, and no household, building or fact is created with them;
- **no aggregate moves**: the settlement's population is identical afterwards, and the demographic
  coverage records the newly represented identities honestly — the explicit case of 100 aggregate,
  7 living identities and a cohort of 20 ends at 27 living, an unchanged 100 and a gap of `+73`, with
  nothing householded to hide it;
- **the identities persist**: save and reload preserves every one of them and the next free id, and a
  shuffled restore of the same records changes nothing derived — every id still resolves to the same
  person and the next identity allocated is the same one;
- **birth is unaffected**: an actual birth still writes its real tick, both parent links, the
  membership and one `PersonBorn` fact, with cohort-created people as its parents, and an identity
  created by a cohort cannot be the subject of a birth fact at all.

**Demographic authority is characterized before it is changed** ([ADR-0035](adr/0035-demographic-authority.md),
`SettlementPopulationAuthorityTest`). Slice E4.1's evidence is a test that executes the ownership map
rather than restating it, on a world whose `WorldView` throws from both methods so nothing can be
satisfied by a clock or a chunk:

- **who moves the aggregate**: founding initializes it to zero and every demographic operation moves it
  by exactly the identities it created or killed, while a household, a membership, an occupation, a
  resource movement and a location change each move it by exactly zero — so a later change that makes
  any of them move it fails the build;
- **nothing else moves it at all**: the legacy daily step is retired, and a year of logical days leaves
  the count exactly at the identities, with a save/reload that needs no correction;
- **no gameplay outcome reads the aggregate**: two worlds with identical identities and aggregates
  195 apart produce identical harvests, demand, allocation, food security, food-stress counts, worker
  lists and coverage buckets, and differ only in the number;
- **a negative gap is a finding, never a deletion**: more living identities than the aggregate claims
  leaves every identity exactly where it was;
- **the dead are never living population** on either side, and the corpse stays a retained identity;
- **a mismatch is a legal world, not corruption**: it loads, round-trips and reloads with the
  disagreement intact — which is the premise of any transition, because a transition has to be able to
  tell a stale count from a corrupt file.

There is no GameTest for kinship, for the same reason there is none for households: an abstract
relation reaches no level. It has no block, no entity and no chunk, so there is no seam between the
core and the world for an in-game test to cross. What the adapter contributes is the codec and the
command surface, and both are covered in the glue below. Neither is there a GameTest for temporal
identity, which is one more field on that same abstract record.

There is no GameTest for households, and the reason is worth stating rather than implying: a
household reaches no level. It has no block, no entity and no chunk, so there is no seam between the
core and the world for an in-game test to cross. What the adapter contributes is the codec and the
load path, and both are covered by the glue tests below.

## Glue integration tests

`:neoforge:test` runs JUnit against the Minecraft classpath, configured by ModDevGradle's
`unitTest { testedMod = ... }`. No game is launched, so this is still fast, but the code under test is
the *real* thing: `SimulationDataCodec` with real `Codec`s, real `NbtOps`, real NBT tags and the
real migration chain.

What it pins:

- settlement state, population, subsistence capacity, resource quantities, and founding history
  survive an NBT round trip unchanged;
- resource quantities reach the bytes as a list of `{kind, quantity}`, a zero is written as a row
  rather than dropped, an empty ledger is written as an empty list rather than omitted, and
  `entries()` reads back in the vocabulary's declaration order even when the file listed them in the
  reverse;
- an unknown resource `kind`, a negative `quantity` and a repeated `kind` each make the document
  undecodable, and a schema 17 document with the `resources` field removed decodes with every
  settlement holding nothing;
- the encoded document uses the field names the core declares in `PersistedFields`, and always
  contains `settlements` and `history` **even when they are empty** — a regression test for a defect
  that silently emptied the history field of every file this build wrote (see below);
- **a version 1 document with no `settlements` field at all still decodes and migrates**, a
  version 2 document with no `dimension` and no `history` decodes with the overworld and no facts,
  a version 3 document with no `population` and no `subsistence_capacity` decodes with the founding
  baselines everywhere, a version 4 document with no `subsistence_capacity` decodes with the
  founding capacity while keeping its saved populations exactly, and a version 5 document with no
  `seed` decodes with the documented legacy default — which is the compatibility guarantee the
  schema version exists for;
- re-saving a migrated document writes the defaulted capacity **and** the legacy seed
  **explicitly**, so the next build does not have to guess either again;
- the seed is always written, even when it is the default, and a negative seed round-trips because
  the whole `long` range is usable and nothing sorts or compares it;
- two worlds differing only in seed encode to different documents, so the seed is genuinely part of
  the saved state;
- invalid values (a negative tick, a negative population, a negative or over-large capacity, a fact
  that contradicts its settlement) are rejected rather than repaired into something plausible;
- **two independently built worlds, each simulated a year, encode to byte-identical documents** —
  the determinism claim asserted at the bytes rather than argued in prose;
- person interest is a pure decision over one immutable player snapshot and each creation-ordered
  person's semantic anchor: dead people are always excluded, while living people retain
  same-dimension 32-block acquisition, 48-block retention, any-player multiplayer semantics,
  hysteresis, teleport/dimension/disconnect irrelevance, explicit ownership, unloaded-projection
  retry intent, the 20-tick cadence and the 16-change cap;
- schema 8 writes person `life_state` and explicit `settlement_founded` / `person_died` fact types;
- schema 9 writes a `buildings` list with a per-cell confirmed bitmask, an explicit status, and a
  conflict only when the status is `conflicted`; a schema 8 document loads with an empty list;
- schema 10 writes a building's `construction_work` and `construction_required`; a real schema 9
  document with neither field loads every building as finished constructing and writes both fields
  back out, and a document claiming a complete projection on an unfinished building is rejected;
  a dead person and death fact round-trip, while a real schema 7 document with neither field loads
  every person as alive and every undiscriminated fact as the founding type, manufacturing no death;
- schema 11 writes a `households` list with each household's settlement, ordered members and home,
  and omits `home` entirely for a household that has none; an unknown member, duplicate household id,
  duplicate member, member or home outside the household's settlement, a person in two households and
  a building that is two households' home are all rejected rather than repaired; a real schema 10
  document with no `households` field loads with **zero households** and writes an empty list back out;
- schema 12 writes each person's ordered `parents` list — always, including when it is empty — and a
  `spouse` only on the pair's lower-id endpoint, so an absent `spouse` is a person with no spouse
  rather than a missing field; a real schema 11 document with neither field loads every person with
  no parents and no spouse and writes both back out, while a document with a missing parent or spouse
  reference, a person holding two spouse links, a person claimed by two pairs or a persisted ancestry
  cycle is rejected rather than repaired;
- schema 13 writes `birth_tick` only for a person who has a known birth and omits it entirely
  otherwise, so absence is the encoding of "unknown" rather than a default; a real schema 12 document
  with no such field loads every person with an unknown birth time, and a document whose known birth
  is later than the tick it was written at is rejected rather than repaired;
- schema 14 writes `person_born` as an explicit third fact type and round-trips the newborn snapshot,
  parent ids included, exactly; a birth fact naming a person the document does not hold, carrying a
  dead person, whose time disagrees with the person it carries, an unknown fact type, or two birth
  facts for one person are all rejected rather than repaired, and a real schema 13 document with no
  birth facts loads with the birth times it had and gains none;
- schema 15 writes the closed person location discriminator, with a household id only for `at_home`;
  schema 14 people default to `at_settlement` without inferring residence, while unknown variants,
  dangling/non-member/homeless/cross-settlement chains and contradictory optional references are
  rejected;
- schema 16 writes `occupation` and, only when there is one, `occupation_workplace`; a schema 15
  document with neither field loads every person `unassigned` with no workplace, while an unknown
  kind, a workplace on an `unassigned` person, a dangling workplace and a workplace in another
  settlement are all rejected rather than repaired;
- schema 17 writes `at_work` as a location with no companion reference, a schema 16 document loads
  every person exactly where they were, and a document claiming `at_work` for a person whose
  occupation names no workplace is rejected rather than repaired;
- **the prepared-save path is one generation, one file** (2026-09-27, Task 33). These are the
  invariants behind [ADR-0033](adr/0033-prepared-monolithic-persistence.md), and each is stated as
  the thing that must hold rather than as the code that holds it:
  - a captured generation hands over the list instances the world holds, and is blind to everything
    committed after it (`SimulationSnapshotTest`);
  - a request is not durability: it touches no file, and `commitForFlush` returns `NOTHING_REQUIRED`
    for a world nobody asked to persist;
  - a requested generation reaches the file at a flush, by promoting a prepared candidate; a flush
    with nothing fresh prepares the generation itself rather than committing an older world; a
    generation the file already holds is never written twice;
  - N preparing with N+1 and N+2 requested leaves N and N+2 prepared and N+1 coalesced away
    (asserted by counting what the preparer was actually asked to write, not by inspecting a queue);
  - a preparation that finishes after a newer generation was committed is never published, and its
    candidate is deleted rather than left where a later flush could promote it;
  - a failed preparation leaves the authoritative file exactly as it was, is reported, and does not
    disable the synchronous fallback; a candidate that was only partly written is never promoted and
    is reclaimed at the next close;
  - an abandoned candidate from a previous session is deleted at startup, never read, and never
    promoted; only `simulation.dat` is authority, and the generation counters begin again at zero;
  - a shutdown commits the newest required generation, or writes nothing and reports the failure,
    and stops its worker; a request after the drain is refused and counted;
  - a prepared file is **byte-for-byte** what the game's own saved-data writer produces, reloads
    through the game's own reader shape, and carries a birth's person, household membership and fact
    — and a day boundary's several changed collections — all or nothing (`PreparedSaveFileTest`);
  - the core still contains no Minecraft type: the generation the worker carries is a
    `SimulationSnapshot` in `:simulation`, and `checkNoMinecraftReferences` still passes.

## What the command tests cover, and what they cannot

The command surface is tested in the glue, without a server, in three groups:

- **Access control.** The real Brigadier tree is built and asked `canUse(...)` with real
  `CommandSourceStack`es carrying real `PermissionSet`s: a player and a moderator are refused, a
  gamemaster and an owner are allowed. This is the access-control boundary in full — Brigadier
  applies the predicate before parsing arguments, so a predicate bug *is* a security bug, and it is
  cheap to test here because the requirement is a pure function of the source's permissions.
- **What an operator types.** The literal command line an operator would type is parsed with
  Brigadier's own parser, and the arguments are read back. This exists because a dev server run
  found that Brigadier's `word()` argument type cannot parse `minecraft:the_nether`, and because the
  obvious future "simplification" back to `word()` would otherwise be invisible until someone
  typed the command. A second dev-server finding is pinned the same way: a literal whose name
  contains a space (`person place at home`) parses in a test that builds the context by hand and is
  unreachable from a command line, so `thePlacementCommandsParse` parses the typed string and the
  commands are `person place settlement` and `person place home`.
- **What the commands report.** Every line of output is asserted: the status block (including the
  read-only warning), the list, and an inspection with its own history and *not* another's. A birth
  shows up the same way: `person info` reports the birth tick, both parents in order and the
  household the person joined, the newborn's settlement lists the birth in its history, and the other
  settlement's history does not. A placement is reported the same way: the reply names the new
  semantic location and says what it does not contain, so a reply that quoted a coordinate would
  fail the test. An occupation is reported the same way: the reply names the role and says that
  nothing physical changed, and `labor <settlement-id>` prints derived counts that say the dead are
  not counted. A logical death is reported the same way, which is the point: the
  person reads `life: dead` with no projection, the settlement gains the same `person N died at
  tick T` line an entity death would write, and running the operation again leaves both outputs
  exactly as they were. These are static functions over a `WorldSimulation`, which is why they need
  neither a server nor a game.

**Not covered, and stated rather than implied:** the handlers' Brigadier plumbing (argument
extraction, `sendSuccess`/`sendFailure`, return codes) and the transition from a real
`CommandSourceStack` to the live simulation. Those are exercised on a dev server over RCON, because
a test of them would need a server anyway, and a server is the honest place to find that a blank
name is reported as a crash.

Note the deliberate split: the codec lives in the glue module only because `Codec` is a Minecraft
type. Everything it encodes — schema version, field names, migration chain, validation — lives in the
core, so the codec test is checking a translation table rather than a schema.

## In-game tests: the physical person-death boundary

The first simulation behaviour that genuinely crosses into Minecraft now has a real GameTest. In
26.2 the old annotation API is gone: `PersonDeathGameTest` and `PersonLocationGameTest` register their own namespaced
`TestEnvironmentDefinition` and `TestInstance` through `RegisterGameTestsEvent`, and
`:neoforge:runGameTestServer` loads the production mod plus the isolated test source set.

The test creates a settlement, a target and a bystander through the live simulation, materializes
only the target through the real adapter, and calls `Entity.kill(ServerLevel)`. It then waits for the
actual NeoForge death event and asserts that:

- only the target's exact current logical projection became dead and inactive;
- the bystander stayed alive;
- exactly one `PersonDied` fact was appended with the transition;
- a duplicate logical death notification returned `false` and changed nothing;
- materializing the retained dead person was rejected, so no second projection appeared.

The one-cube structure is generated as gzip-compressed NBT into `neoforge/build` by a small,
reviewable Gradle task rather than committed as an opaque binary fixture. Unit tests still own the
stale-epoch, inactive-projection and save/reload cases; the GameTest earns its cost by proving that
Minecraft's real death event reaches the adapter and the typed operation, which no pure JUnit test
can establish.

## In-game tests: semantic home projection

`PersonLocationGameTest` crosses the boundary that the pure-core location test cannot: it resolves
an `AT_HOME` person through a real household and building, materializes the existing person
projection at that anchor using loaded terrain, and checks that the physical Y comes from the ready
heightmap rather than persisted state. It also checks the separation in the other direction: a far
home remains unloaded after the adapter declines it, and a blocked home keeps its semantic location
and abstract life state when physical placement is refused. Materialize and dematerialize preserve the
same semantic location.

## In-game tests: the physical building projection

`BuildingProjectionGameTest` is the same kind of thing for the block half, and exists for the same
reason: the pure model can prove the reconciliation rule exactly, but only a real server can prove
that a cell the model has not confirmed really is a block in a real chunk, and that a chunk which is
not loaded really is left alone.

Three tests, because the three claims are separate and none implies the others:

- **Convergence.** A projection of a clean site ends with exactly the blueprint's seventeen cells,
  each holding its desired block, and leaves a block just outside the blueprint untouched. It also
  counts: with one cell already correct, the projection makes exactly sixteen placements, so no cell
  was written twice and the correct one was not written at all.
- **Divergence.** A block the projection did not place survives, is recorded as a conflict naming
  that exact cell, and pauses the building — the cells after it are never built around it, further
  cycles change nothing, and re-requesting resumes without discarding confirmed progress and
  conflicts again on the same block rather than getting past it.
- **Unloaded chunks.** A building anchored in an unloaded chunk places nothing, confirms nothing,
  does not become complete, and — the assertion that matters — the chunk is *still* unloaded
  afterwards, which is what distinguishes skipping from force-loading.

Each test drives `BuildingProjector.projectCycle` directly rather than waiting for the poll. That is
deliberate: in 26.2 a GameTest's deferred callbacks run outside the one place the framework catches
exceptions, so a condition that must wait for many poll cycles can only be expressed by polling, and
a poll bug would crash the server rather than fail the test. Driving the adapter synchronously keeps
every assertion inside `run()`, where a failure is reported as a failed test, and makes the
per-cycle work countable — which is what the budget claim needs anyway. The poll's own cadence is
covered by a unit test on `BuildingProjector.isProjectionTick` and by the dev-server run below.

**One thing about the test scene is not what it looks like.** The building structure is a one-cube
scene, and the seventeen cells of the blueprint extend past it. That is not sloppiness: a GameTest
position is a plain offset from the structure origin rather than a box that has to contain the work
(the person-death test already places an entity at (1, 2, 3) of a one-cube scene), and a larger scene
makes the framework force-load a wider block of chunks around every test instance. On 26.2 that is
what drove the light engine into an out-of-memory during test *setup* on this machine, before any
test body ran. Each test therefore states every one of its own cells rather than relying on whatever
the framework left around the structure.

All five required tests passed when this was written: `./gradlew :neoforge:runGameTestServer`
reported `All 5 required tests passed :)` — one vanilla, the person-death boundary, and these three.
The suite has grown since; the current total is stated at the end of this section.

## In-game tests: construction in an unloaded chunk

`BuildingConstructionGameTest` covers the seam the projection tests cannot: a building the simulation
*finishes* in a chunk that is genuinely not loaded, and blocks that appear only once that chunk is
there. The core already proves that construction needs nothing from the world, with a `WorldView`
whose every method throws; what only a real server can show is that a real chunk loader is never
asked, and that the projection's per-cell loadedness check is the only thing standing between a
finished building and a loaded one.

Three tests:

- **Finishing while unloaded.** Three in-game hours of hourly construction passes in an unloaded
  chunk, with the chunk asserted unloaded *after every pass* rather than only at the end, and with
  no projection cell confirmed — because confirming one would require reading the world. The
  projection is then requested there and places nothing, still without loading the chunk.
- **The transition.** The request comes first, while there is nothing to project, and a cycle
  places zero cells. The construction finishes anyway. The test then does the one thing the mod
  never does — explicitly loads the chunk, standing in for a player walking in — and the existing
  bounded projector catches up to exactly seventeen placements in cycles of at most eight, after
  which further cycles place nothing at all.
- **Divergence after construction.** A finished building that meets a player's block still stops,
  still preserves the block, still names the cell and what was in it, and still resumes onto the
  same block when re-requested. The construction is untouched by any of it.

These three bring the required total to eight: `./gradlew :neoforge:runGameTestServer` reports
`All 8 required tests passed :)` — one vanilla, the person-death boundary, the three projection
tests and these three.

## In-game tests: one poll, two buildings

The batched apply is the one change in this project that was made *for* a measured cost, so it needs
the one thing a unit test cannot give it: proof that the adapter really gathers a whole poll and
commits it once. `BuildingProjectionGameTest` grew a fourth test for that — the batched poll itself.

It declares two finished buildings a few blocks apart in the same loaded area, requests both
projections, then advances the simulation to a poll tick and calls `BuildingProjector.tick` exactly
as a running server does. One poll must leave eight of each building's cells correctly built — one
confirmed and seven placed, per building, which is the per-cycle budget of eight cells *per
building* rather than eight in total — and the poll then keeps advancing both on the real cadence
until two projections are complete and every cell of both holds what its blueprint wants.

The core already proves that a batch decides what a building-by-building cycle decides, compares the
two directly, and shows that the same cycle run forwards and backwards leaves identical worlds
(`BuildingProjectionBatchTest`). This test earns its cost by covering the seam the core cannot see:
that the poll places blocks for both buildings from a single call, and that its budget is still eight
per building inside it.

The required total was nine before semantic home coverage was added: one vanilla, the person-death
boundary, the four projection tests and the three construction tests. The semantic-home test is
registered as one additional required test, and `./gradlew :neoforge:runGameTestServer` on
2026-09-26 reported `10 tests are now running` and `All 10 required tests passed :)`. That run is
also what found the stale-record defect recorded under dev-server verification step 9: the first
version of the test passed the person record returned by `createPerson` to the adapter seam after
`placePersonAtHome` had committed a newer one, and the model refused it.

## Dev-server verification

The only layer that exercises the whole chain. The full recipe is in the README; the short version is
that `neoforge/run/server.properties` keeps the tick loop alive with nobody connected and enables
RCON, so `save-all flush` forces a real write and `stop` shuts down cleanly.

The fixtures are hand-written NBT, not files this mod produced, so the loader is exercised against
bytes it must interpret rather than bytes it can assume. Last performed on 2026-09-24:

1. **Migration of a real older schema.** A schema v1 file (clock only) was loaded and logged
   `Upgraded simulation data from schema v1 to v2`, with the file coming back as `  data_version: 2`.

2. **Migration of the previous schema, with content.** A hand-written schema v2 file — two
   settlements, no `dimension`, no `history` — loaded as `Upgraded simulation data from schema v2 to
   v3` and `2 settlement(s), 0 historical fact(s)`. Zero facts invented, and the next save wrote a v3
   document with an explicit `dimension: minecraft:overworld` on each location that had none.
3. **History across a restart.** A hand-written schema v3 file containing two settlements (one in the
   overworld, one in `minecraft:the_nether`) and two founding facts loaded as `2 settlement(s), 2
   historical fact(s)`; after `save-all flush` the file still carried both facts, with the nether
   dimension intact, and the clock had advanced 2390 → 2400. Load → write → same history, through the
   real `SavedData`, the real codec and the real world folder.
4. **Population, on a real server.** A hand-written schema v3 file with no population field and the
   clock parked one tick before a day boundary: the server logged the v3 → v4 upgrade, crossed tick
   24,000, and the file came back as `data_version: 4` with `population: 101` on both settlements and
   no new historical facts. A restart read the 101 back rather than re-baselining it.
5. **Commands, on a real server.** A world founded entirely from `/citystates found` over RCON —
   including a namespaced dimension and a quoted multi-word name — reached the file as an ordinary
   v4 save with one founding fact per settlement, and came back intact after a full stop and start.
   This is also the layer that found the three defects the unit tests could not: an unparseable
   dimension argument, a blank name reported as a crash, and non-ASCII output mangled in the console.
7. **Randomness and drift, on a real server.** Four server runs:
   - A hand-written schema v5 file — two settlements at `population: 180, subsistence_capacity:
     200`, no `seed` anywhere — loaded as `Upgraded simulation data from schema v5 to v6` and
     `2 settlement(s), 0 historical fact(s), 2 subsystem(s), seed=4857541737535792485`. That seed
     is `0x4369747953746565` in hex, which is exactly `SimulationData.DEFAULT_SEED`: the legacy
     policy applied, with nothing invented.
   - `/citystates status` showed the two subsystems (`population, subsistence-drift`) and the new
     `random seed:` line, and `/citystates list` showed `population 181 of 199`. The clock had been
     parked at tick 239,999, one tick before the first drift boundary at 240,000: the capacity
     moved **200 → 199** (a seeded −1 draw) and population moved 180 → 181 in reaction through the
     existing daily rule. Drift changed capacity; it did not touch population.
   - `save-all flush` wrote the legacy seed back explicitly alongside the drifted capacities, with
     `history: LIST[0]` — an ordinary fluctuation recorded no fact.
   - **Restart continuity.** A restart logged no further upgrade, resumed the saved seed, and kept
     `capacity 199`. A separate schema v6 fixture with a non-default seed (`424242`) and the clock
     parked at tick 479,999 loaded with `seed=424242` and crossed the next boundary at 480,000 to
     produce `population 199 of 198` — matching, to the digit, what the pure core produces for the
     same seed, tick and starting state, and what the single draw independently predicts (draw `0`
     → delta `−1` → 199 − 1 = 198). A restarted world therefore continues its sequence rather than
     restarting it.
   - All four runs stopped cleanly with `BUILD SUCCESSFUL` and **zero** error, exception or severe
     lines.

8. **Capacity, on a real server.** Four server runs:
   - A hand-written schema v4 file — two settlements with `population: 100` and no
     `subsistence_capacity` — loaded as `Upgraded simulation data from schema v4 to v5` and
     `2 settlement(s), 0 historical fact(s)`. `/citystates list` showed
     `population 101 of 200` and `/citystates info 1` showed `population: 101 of 200 supported`: the
     founding capacity was applied on upgrade and the day boundary moved the population by one.
     `save-all flush` wrote an explicit `subsistence_capacity: 200` on both settlements and
     `history: LIST[0]` — no facts invented for the migration.
   - A restart read the saved 101 back at v5 rather than re-baselining, and `list` still showed
     `population 101 of 200`.
   - A second schema v4 fixture with `population: 200` — already equal to the capacity it would be
     given — upgraded to `population 200 of 200` and then **stayed at 200** across a day boundary
     (the clock advanced 23,999 → 24,677 while the population did not move), and the saved file
     still read `population: LONG 200`. This is the real-server check of the at-capacity rule and of
     a world that resumes at equilibrium rather than resuming its old growth.
   - Every run stopped cleanly with `BUILD SUCCESSFUL` and **zero** error, exception or severe lines
     across all four logs.

   This layer is also the one that proves the admin output is readable over RCON: the capacity pair
   and the seed line survive the console's ASCII, which is why the format is plain ASCII.

9. **Semantic location: migration, placement, restart, projection.** Three dedicated-server runs on
   2026-09-26, against a copy of the previous slice's own world rather than a hand-written file, so
   the fixture is a real v14 document with two settlements, 34 people, one three-person household and
   nine facts:
   - **Migration of the previous schema, with content.** The first start logged
     `Upgraded simulation data from schema v14 to v15` and
     `2 settlement(s), 34 person(s), 0 building(s), 1 household(s), 9 historical fact(s)` with seed
     `424242` intact. After a save the file carried `location: at_settlement` on every person record.
   - **Placement, and its refusals, over RCON.** `person place home 32 1` answered *Person 32 is at
     the home of household 1* plus *semantic location: at home (household 1)*, and `person info 32`
     reported the same line. Four refusals each named their own rule: a dead member
     (*a dead person's last semantic location is retained*), a non-member (*person 1 is not a member of
     household 1*), an unknown household (*no household with id 2*), and clearing a home somebody is
     semantically at (*cannot clear household 1 home while person 32 is semantically at that home*).
   - **Restart.** The next start logged no upgrade and resumed `data schema v15, 2 settlement(s), 34
     person(s), 1 building(s), 1 household(s)`; the file held one `at_home` and one
     `location_household`, and `person info 32` still read `at home (household 1)` with the household's
     home still resolved to `building 1 (hall)`. The projection epoch survived at 2 with
     `invalidated projection(s)=1` and `projection: none` — the entity is gone, the location is not.
   - **Materialization from the location.** With the home's chunk unloaded,
     `person materialize 32 5000 64 5000` answered *That position is not loaded* and loaded nothing;
     after an operator `forceload add 4992 4992` the same command answered *Materialized person 32
     "Giulia", projection epoch 2, entity UUID … at 5000, 64, 5000* — the home building's anchor,
     reached through the household — while `person info 32` still reported
     `semantic location: at home (household 1)`.
   - All three runs stopped cleanly and logged **zero** error, exception or severe lines.

   This step earned its keep twice, and both were defects no unit test could have found. The first
   `person place at home 32 1` was answered *Incorrect argument for command* — a Brigadier literal is
   matched as a single token, so a literal whose name contains a space is unreachable from a typed
   command line and only parses in a test that builds the context by hand; the commands are now
   `person place settlement <id>` and `person place home <id> <household-id>`, with the typed-line
   parse pinned. The second was the GameTest below, which passed a person record captured before the
   placement that replaced it and was refused by the model with *person 1 is not the current record in
   this simulation* — a correct refusal of a stale record, found only because the test runs on a real
   server.

10. **Prepared persistence: autosave, `/save-all`, shutdown and restart.** Two dedicated-server runs
    on 2026-09-27 against the development world (`world-coverage`, `level-name` in
    `neoforge/run/server.properties`), holding 4 settlements, 143 people, 2 households and 12 facts
    at schema v20 with seed 424242, driven over RCON. The first run covered load, status, an explicit
    flush, a vanilla autosave and a shutdown; the second covered the restart and the shutdown flush
    that follows it.
    - **Load, with no parse errors and nothing lost.** The first start logged
      `City States simulation started at tick 578598 (data schema v20, 4 settlement(s), 143
      person(s), 0 building(s), 2 household(s), 12 historical fact(s), 6 subsystem(s), seed=424242,
      persistent=true, invalidated projection(s)=0, ...)`. No migration, no error, no exception.
    - **The new diagnostics, and a worker that is ahead of the file.** `/citystates status` reported
      `persistence: normal - prepared in the background and committed at each flush`,
      `persistence generations: 6 requested, 0 preparing, 6 prepared, 5 committed` and
      `persistence writes: 2 promoted, 0 prepared on the flushing thread, 0 failed` — that is, six
      generations asked for, six prepared, five committed, and two flushes that each promoted a
      candidate rather than encoding anything themselves. **No duplicate writes**, and the file was
      never ahead of the state that asked for it.
    - **`/save-all flush` promotes.** Before the command: `1 requested, 0 preparing, 1 prepared, 0
      committed`. After it: `0 prepared, 1 committed, 1 promoted, 0 failed`, with the log line
      `Simulation file committed at tick 580245 by promoting a prepared file (generation 1)`.
    - **Vanilla autosave, on the game's own cadence.** Five minutes in, with no `/save-all` involved,
      the game's autosave posted the flush hook and the log read
      `Simulation file committed at tick 584597 by promoting a prepared file (generation 5)`. The
      cadence is the game's, unchanged, and the preparation was already waiting for it.
    - **Shutdown commits the newest generation, and now says so.** The second run's `stop` produced
      `Simulation file committed at tick 588006 by a synchronous preparation, because nothing fresh
      was prepared (generation 3)`. That is the fallback working as designed: shutdown requests the
      world *as it is now* and flushes immediately, so nothing had been prepared for that generation
      yet, and the flush did the work itself rather than committing generation 2. Both runs ended with
      `BUILD SUCCESSFUL`, zero error/exception/severe lines, and a data directory holding **only**
      `simulation.dat` — every candidate and temporary file reclaimed. The generation the file held
      was `simulation.dat.<n>.prepared`'s promoted content, never the candidate itself.
    - **Restart reads exactly the committed generation.** The next start logged
      `City States simulation started at tick 586379 (data schema v20, 4 settlement(s), 143 person(s),
      0 building(s), 2 household(s), 12 historical fact(s), 6 subsystem(s), seed=424242, ...)` with no
      upgrade and no error: the tick the shutdown flush wrote, the same population, the same history
      and the same households. The generation counters began again at zero, as designed — they are a
      session's bookkeeping and nothing about them is read back from the directory.

    **This step found a defect no unit test had.** The first run's shutdown silently committed without
    logging: the drain inside `SimulationPersistenceService.close()` performs a promote-or-fall-back
    commit, and only `ServerSimulation.flushPersistence` reported one — so the most important write of
    a session was the only one that produced no line. The fix is that `onServerStopping` now requests
    the newest generation, flushes it explicitly (logged like any other flush) and then closes the
    service, which finds the generation already committed and writes nothing. The second run above is
    the run that shows the resulting line, and it is the run that made the fallback's real-server
    behaviour visible as well.

This layer earned its keep on the first run. Loading a real v2 world is what revealed that an empty
`history` was being omitted from every file the mod wrote, because DFU's `optionalFieldOf(name,
default)` drops a field whose value equals the default. No unit test could have caught it — the round
trip is symmetric, so absent-on-disk and empty-in-memory compare equal. The fix (write the field with
the `Optional`-returning overload) is now pinned by `alwaysWritesTheListFieldsEvenWhenTheyAreEmpty`,
and step 2 above is the check that would catch it again by hand.

## Person projection, on a real server

Verified against the NeoForge 26.2 dedicated development server on 2026-09-25. A throwaway
Mineflayer client was kept under ignored `build/tmp` only for this run and removed afterward. The
main person was `Lucia` (id 1), associated with the existing `Aquileia` settlement at
`minecraft:overworld (64, -32)`. The first pass retained
the existing V0 command checks (including idempotence and rematerialization with a new UUID) and then
exercised V1 through a real online player:

- With no entity, the simulation clock continued and `person info` still showed the logical person.
- A player at the settlement anchor caused exactly one `citystates:person_projection`; waiting and
  remaining near it retained the same UUID and projection epoch. The same explicit materialize
  command returned the existing entity and created no duplicate. A repeated explicit materialize
  remained idempotent, while the earlier dematerialize/rematerialize check changed the UUID but
preserved `PersonId`.
- Movement through the inner/outer hysteresis band (x/z points 92, 104, 80 and 100 around the
  anchor) retained one UUID and epoch. Moving beyond the outer threshold (x 120) dematerialized;
  the logical person and simulation clock continued. No force-load entry or loaded far chunk was
  observed at the 5,000-block fixture.
- Two online players near the anchor still produced one projection. Moving one beyond the outer
  threshold retained it while the other remained relevant; moving both away removed it. A
  same-dimension far teleport, a dimension change through the nether, and a disconnect each
  removed the projection without removing the logical person. With no projection, the clock still
  advanced.
- A 20-person backlog at a far, already-naturally-loaded anchor completed through the bounded poll;
  the per-poll 16-change cap itself is pinned by `PersonInterestTest` rather than inferred from
  client packet timing. After the batch left, the far chunk returned to unloaded and unforced.
- `save-all flush` was followed by a clean server stop. The next start logged schema v7 and
  `invalidated projection(s)=1`; before a client returned, person 1 was inactive and no stale
  projection entity existed. A nearby client then acquired epoch 33 with a new UUID, and leaving
  again dematerialized it while the logical person remained. The old UUID was never accepted.
- The dedicated server started and stopped cleanly. The temporary protocol client's RCON stop
  response timed out during harness shutdown, so a second explicit stop was used; this was
  harness/RCON cleanup behavior, not a mod failure.

A second dedicated-server pass on 2026-09-25 verified the terminal-death slice through the real
adapter and command surface:

- The server loaded schema v8 with three retained logical people. `/kill` targeted only the current
  `citystates:person_projection` entity; person 1 became `life: dead`, its projection disappeared,
  and rematerialization was refused. A repeated death report could not add a second fact.
- Explicitly dematerializing person 2 left it alive, and forceloading then unloading person 3's chunk
  did not call the death operation. `citystates status` reported three people and exactly two facts:
  the founding fact plus one `PersonDied` fact.
- `save-all flush` followed by a clean stop wrote the dead state and fact. Restart logged schema v8,
  kept person 1 dead, again refused rematerialization, and invalidated only the remaining living
  projection generation. The logical person and its history were not resurrected or duplicated.

A third dedicated-server pass on 2026-09-25 covered the building slice, and it is worth being
precise about what it could and could not reach, because that shapes the result:

- **The real v8 → v9 migration, with content.** The development world held 2 settlements, 31 people
  and 3 historical facts at schema v8. The real server logged `Upgraded simulation data from schema
  v8 to v9` and came back with all of them, plus `0 building(s)`: a schema that adds one collection
  changed nothing else. The migration is therefore exercised against bytes the previous build wrote,
  not a hand-written approximation.
- **Buildings and their progress across a real save and restart.** A schema v9 `simulation.dat`
  holding three buildings — one finished, one with eight of seventeen cells confirmed, one paused on
  a recorded conflict — was loaded by the real server, which logged `3 building(s)` and
  `building projections: 1 in_progress, 1 conflicted, 1 complete`. Every identity, owner, anchor and
  confirmed bit came back exactly. A second start, after the poll had run for forty seconds, reported
  the same three states and an advanced tick, with zero errors in either log.
- **The unloaded-chunk rule, on a real server.** The in-progress building sat in a chunk the server
  never loaded, and across both starts it neither progressed nor caused a load. That is the
  no-force-loading property observed where it matters, with a real world and a real chunk loader.
- **What this pass could not reach.** With nobody connected the server unloads the spawn chunks it
  loaded at startup, so no in-place resume could be driven to completion here; and the command
  surface could not be exercised, because this build's RCON rejected every login
  (`net.minecraft.server.rcon.thread.RconClient` answered a type-2 packet from an unauthenticated
  client with `sendAuthFailure` and closed) and the dev launcher does not forward stdin to the server
  console. The convergence, budget, no-rewrite and conflict paths are therefore verified on the real
  26.2 GameTest server instead, which runs the same mod against real chunks and real blocks, and the
  logical halves of the lifecycle are verified by the core, codec and migration tests. That split is
  a real limitation of this pass and is recorded rather than papered over.

**That RCON limitation was wrong, and the fourth dedicated-server pass on 2026-09-25 corrected it.**
A small Node client speaking the documented packet format — little-endian length, id, type 3 to log
in, type 2 to run a command — authenticated against the same build that had rejected every earlier
attempt, and drove the live command surface. The earlier failure was in the client, not the server,
and the lesson is the same one the empty-`history` field taught: a limitation recorded from one
failed attempt is a statement about the attempt. Recorded here so the next pass does not repeat the
detour, and the client was thrown away afterwards like every other harness in this project.

A fourth dedicated-server pass on 2026-09-25 verified the construction slice end to end:

- **The real v9 → v10 migration, with buildings in three states.** A schema v9 `simulation.dat` was
  written by backdating real schema 10 output — the construction fields stripped and the version
  stamped — so the server performed the actual upgrade rather than reading a file this build wrote.
  It logged `Upgraded simulation data from schema v9 to v10` and came back with its 2 settlements, 12
  people, 3 buildings and 2 facts, reporting `building construction: 3 complete` (absence read as
  finished, which is the only reading that keeps a v9 world loadable) and
  `building projections: 1 not_started, 1 conflicted, 1 complete`. Zero errors.
- **Exact progress across a restart, read back through the command surface.** A schema v10 save
  holding `1 of 3` and `2 of 3` units on two buildings and a complete, unprojected third was loaded by
  the real server. Before a single construction pass had run, `/citystates building info` reported
  `1 of 3 unit(s) (in progress)`, `2 of 3 unit(s) (in progress)` with `4 of 17 cell(s) confirmed`, and
  `3 of 3 unit(s) (complete)` with `not_started`. Both halves of both buildings came back exactly.
- **Logical completion on a real server, with the chunk never loaded.** The building at 1 of 3 was at
  2 of 3 about an in-game hour later, and `/citystates status` then reported `1 in progress, 2
  complete` — progress made by a simulation that had never been near the terrain. Zero errors across
  five server starts.
- **The live command surface.** `/citystates status`, `/citystates building create hall 1 -40 96 -96`,
  `/citystates building info 4` and `/citystates building project 4` all returned their full output
  over RCON, including the line that matters for this slice: *the construction is not complete, so
  nothing will be placed until it is; the request stands and the projection begins by itself
  afterwards*. The building created by the command was reported at `0 of 3 unit(s) (not started)` and
  then appeared in the next status as in progress.
- **No force-loading, and a real catch-up.** With no players online, a completed building's
  projection was requested and stayed at `0 of 17 cell(s) confirmed` for the rest of the session —
  the mod did not load the chunk to make progress. After an operator ran vanilla
  `forceload add 16 -96`, the next poll materialized the building in the real world:
  `execute if block 16 96 -96 minecraft:stone` reported `Test passed`, and the projection then
  stopped on a genuine `conflict: cell (0,1,0) already held unmanaged` with 9 of 17 cells confirmed,
  preserving the block that was in the way. The conservative rule, on real terrain, reached by the
  only route that can reach it.
- **A clean stop.** `stop` over RCON produced `Stopping server` and `All dimensions are saved`.

A fifth dedicated-server pass on 2026-09-25 covered the household slice, and it is the first pass
with a working RCON client, so the whole live command surface could be driven rather than inferred:

- **The real v9 → v11 migration, twice over.** The development world was still schema v9 with 2
  settlements, 31 people and 3 historical facts. The real server logged `Upgraded simulation data
  from schema v9 to v11` — two steps in one load — and came back with all of it, `0 building(s)` and
  `0 household(s)`: `households: none`. Nothing was invented for a world that predates households,
  which is the property the migration exists to have.
- **Households present on disk, loaded whole.** A schema v11 file holding three households — one with
  two members and a home, one with a member and no home, one empty — was loaded by the real server,
  which logged `3 household(s)` and `households: 1 with a home, 2 without, 3 member(s)`, and whose
  `/citystates household info` then returned both members **in join order** with the home reported as
  `building 1 (hall)`. A restart after the poll had run reported the identical three households.
- **The live model, including every refusal.** Over RCON: `household create 1` returned the new id and
  its "no members and no home" state; `household member add 4 1` was refused with *person 1 already
  belongs to household 1*; `member add 4 26` was refused with *person 26 is dead and cannot join a
  household*; `member add 4 2` and `member add 4 3` were refused as cross-settlement; and
  `home assign 4 1` was refused with *building 1 is already the home of household 1*. Each refusal is
  the operation's own message reaching an operator, with the world unchanged by the attempt.
- **Residence with no blocks, no projection and no construction.** `building create hall 1 -48 96
  -96` produced building 2 at `0 of 3 unit(s) (not started)` and `not_started (0 of 17 cell(s)
  confirmed)`, and `household home assign 4 2` succeeded against it — the reply saying in as many
  words that the building needs no blocks for this. `home clear 4` then released it, and the building
  was untouched by either.
- **A restart preserved identity, membership and residence.** After `save-all flush` and `stop`, the
  next start logged `4 household(s)` and `households: 2 with a home, 2 without, 3 member(s)`, and
  `/citystates household info 4` returned the household created by the command with its home
  `building 2 (hall)` intact — id, membership and residence all from disk, with zero errors and no
  second migration.

A sixth dedicated-server pass on 2026-09-25 covered the kinship slice. The development world was
still the schema v9 save with 2 settlements, 31 people and 3 historical facts, so the pass began by
exercising the whole migration chain in one load:

- **The real v9 → v12 migration, with nothing invented.** The server logged `Upgraded simulation data
  from schema v9 to v12` and then `2 settlement(s), 31 person(s), 0 building(s), 0 household(s), 3
  historical fact(s)`. `/citystates person info 2` returned `parents: none`, `children: none`,
  `spouse: none`: a world that recorded no kinship came back with none, and no relationship was
  deduced from a settlement, a household or a death fact.
- **The live commands, and symmetry reached from both ends.** `person parent 2 1` and
  `person parent 2 3` made two parents, in that order, and `person spouse 2 3` established the pair.
  `person info 2` then returned `parents: 1, 3`, `children: none`, `spouse: 3`, while `person info 3`
  returned `parents: none`, `children: 2`, `spouse: 2` — the same pair read from the other endpoint,
  and the child list derived rather than stored.
- **Every refusal, as the operation's own message.** `person parent 2 2` → *person 2 cannot be their
  own parent*; a repeated `person parent 2 1` → *person 1 is already a parent of person 2*;
  `person parent 2 4` → *person 2 already has 2 parents*; `person parent 1 2` → *assigning person 2 as
  a parent of 1 would create a direct ancestry cycle*; `person spouse 2 2` → *person 2 cannot be
  their own spouse*; and `person spouse 2 4` → *a person in a spouse pair cannot be assigned a second
  spouse (person 2: 3, person 4: none)*. Each refusal left the world unchanged.
- **Save, stop, restart.** `save-all flush` wrote the file and `stop` shut the server down; the next
  start logged `data schema v12` with no second upgrade. `person info 2` returned `parents: 1, 3` and
  `spouse: 3`, `person info 3` returned `children: 2` and `spouse: 2`, and re-running
  `person spouse 2 3` was refused as a second spouse from both endpoints. A one-sided result was not
  possible to produce because the file stores one field and the reverse direction is derived from
  it. Both sessions ended with zero error, exception or severe lines.

A seventh dedicated-server pass on 2026-09-25 covered the temporal slice, on that same development
world now holding v12 kinship:

- **The real v12 → v13 migration, with nothing invented.** The server logged `Upgraded simulation
  data from schema v12 to v13` and reported the same `2 settlement(s), 31 person(s), 3 historical
  fact(s)`. `/citystates person info 2` returned `birth: unknown` and `elapsed lifetime: unknown`,
  and so did person 3, whose kinship was intact beside it: a world that recorded no birth time came
  back with none.
- **A known birth time, loaded by the real server.** No command can create one yet, so one was
  written into the v13 file by hand — with a throwaway NBT round-trip tool that first proved it
  re-encoded the untouched document byte for byte, then set `birth_tick` on person 2 alone. The real
  server loaded it as `birth: tick 240000` with `elapsed lifetime: 288899 tick(s)` derived from its
  own clock, while person 3 still reported `birth: unknown`.
- **Save, restart, and the same birth.** `save-all flush` and `stop` wrote a v13 file containing
  exactly one `birth_tick`; the next start logged no upgrade and reported `birth: tick 240000` with
  an elapsed lifetime that had grown with the clock (`289145 tick(s)`). The three sessions ended with
  zero error, exception or severe lines.

**The gap that pass could not reach — a birth time created by gameplay — was closed the same day by
an eighth dedicated-server pass**, against the same development world at schema 13:

- **The real v13 → v14 migration, with nothing invented.** The server logged `Upgraded simulation
  data from schema v13 to v14` and reported the same `2 settlement(s), 31 person(s), 0 household(s),
  3 historical fact(s)`. `person info 2` still returned `birth: tick 240000`, and no `person_born`
  fact appeared anywhere, although a birth time existed that could have been turned into one.
- **A birth through the real transaction.** `household create 2` and then
  `person birth Giulia 2 3 1` returned person 32, born at the operation's own tick (529461) in
  settlement 2, with parents 2 and 3 and household 1 already recorded. `person info 32` showed the
  birth tick, both parents and the household; `household info 1` listed Giulia as its member;
  `person info 2` gained `children: 32`; and `info 2` gained
  `tick 529461 - person 32 born at tick 529461` in its history.
- **A refused birth left the world untouched.** `person birth Refused 2 2 1` — the same parent named
  twice — was refused with the model's own message, and the status that followed still reported 32
  people, 1 household with 1 member and 4 facts.
- **Save, restart, and a second birth.** After `save-all flush` and `stop`, the next start loaded
  32 people, 1 household and 4 facts with `person info 32` unchanged, and a second birth after the
  reload was allocated person 33 and appended the fifth fact. Both sessions ended with zero error,
  exception or severe lines.

**A ninth dedicated-server pass on 2026-09-25 closed the logical-death slice**, on the same
development world at schema 14 — 2 settlements, 34 people, 1 household and 6 facts, with the three
births the eighth pass had recorded already on file:

- **Three logical deaths, three facts, no migration.** `person die 33` (materialized at the time),
  `person die 34` and `person die 2` each answered with the person's name and the current tick, and
  `citystates status` then reported 34 people and 9 facts — three more than before, one per death.
  `info 2` listed exactly the three `person N died at tick T` lines, person 2 kept
  `birth: tick 240000` beside `life: dead`, and its spouse and three children were still reported.
- **A materialized person died without the entity being killed.** Marco (person 33) was materialized
  at a forceloaded position and `execute if entity @e[type=citystates:person_projection]` reported
  `Test passed. Count: 1`; after `person die 33` the next check reported `Test failed`. The entity had
  discarded itself through the existing stale-generation path — no `Villager ... died` line appeared
  in the log, no second fact was appended, and a repeated `person die 33` answered *already dead; no
  second death fact was recorded*.
- **The refusals are the model's own.** A dead person could not be materialized
  (`a dead person cannot materialize: PersonId[33]`), while a living neighbour at the same loaded
  position materialized immediately and dematerialized cleanly — the refusal is about death, not
  about the world.
- **Death changed nothing else.** `household info 1` still listed Marco as a member, now `(dead)`,
  with the membership count unchanged and both other members untouched.
- **Save and restart resurrected nobody.** `save-all flush` and `stop` were followed by a start that
  logged the same 34 people, one household and 9 facts — no upgrade — with all three dead people
  still `life: dead`, their birth times and kinship intact, a repeated death still refused, and no
  projection entity anywhere. The forceload entry used for the materialized check was removed
  afterwards. All three sessions ended with zero error, exception or severe lines.

### Resource accounting, on a real server (2026-09-26)

The dev world was copied aside and pointed at, so the real world was never at risk. A headless
dedicated server loads **no chunks at all**, which is exactly what this slice needed: every quantity
below was credited, debited, saved and reloaded in a world where nothing was resident and no entity
existed.

- **The whole chain, on a real v14 file.** The development world was at schema v14; the server logged
  `Upgraded simulation data from schema v14 to v18` in one load and came up with
  `data schema v18, 2 settlement(s), 34 person(s), 1 household(s), 9 historical fact(s)`. The v14→v15
  →v16→v17→v18 chain ran without a step being skipped or a fact invented.
- **A migrated settlement holds nothing.** `citystates resource info 1` printed `food: 0`,
  `timber: 0`, `nothing` — for a settlement with 100+ people, a subsistence capacity, a household and
  a full history behind it. Nothing was inferred from any of it.
- **Exact movements.** Credit 900 food → 900. Credit 5 timber → `900 food, 5 timber`. Debit 400 food
  → 500. The reported "it now holds" figure is the model's answer, not arithmetic repeated in the
  glue.
- **Six refusals, each with the model's own reason, and the state unchanged afterwards.** Debit 501
  from 500 → `cannot take 501 food from a settlement holding 500`; credit 0 → `a resource amount
  must be positive to be credited but was 0`; credit −5 → the same with −5; credit to settlement 99 →
  `no settlement with id 99`; credit kind `grain` → `unknown resource kind: grain`; debit 6 timber
  from 5 → `cannot take 6 timber from a settlement holding 5`. A following `resource info 1` read
  `food: 500, timber: 5` — every refusal was a no-op.
- **Spending to exactly zero is legal and readable.** Settlement 2 was credited 7 food and debited 7,
  reaching `food: 0` with a recorded zero rather than an empty ledger.
- **Save, restart, reload.** After `save-all flush` and a clean stop, the restart logged **no**
  upgrade and read back `food: 500, timber: 5` for settlement 1 and `food: 0` for settlement 2. A
  further credit of 3 read 503, and a 501 debit was refused against 500 across the reload — so
  refusal atomicity survives a restart, not just a process.
- **The bytes, read directly.** `gzip -dc simulation.dat` showed settlement 1's `resources` list as
  `food` then `timber` — the vocabulary's declaration order, even though timber was credited second —
  settlement 2's as a single `food` row holding zero, and the never-credited settlement's as an
  explicitly empty `resources` list rather than an absent field.

The temporary world copy and the `server.properties` backup were both removed afterwards.

### Autonomous food production, on a real server (2026-09-26)

The dev world was copied aside again and pointed at. A headless dedicated server loads **no chunks
at all**, which is exactly the property under test: a harvest that needed a world would have failed
here, and the real server logs a failed subsystem pass rather than quietly skipping it.

- **The migrated world had nothing to harvest with.** The v14 world upgraded to v18 in one load and
  reported **5 subsystem(s)**. `citystates resource info 1` showed `living laborers: 0` and
  `0 unit(s) per pass - labor is the limit`, for a settlement of 137 people with capacity 198 — a
  population that produces nothing, which is the population-is-not-an-input rule holding on a real
  server.
- **A settlement populated over RCON.** `citystates found Testburg 500 500` created settlement 3;
  seven `person create` calls made persons 35–41; six were given `occupation assign laborer` and one
  `craftsman`. The summary then read `living laborers: 6` and
  `12 unit(s) per pass - labor is the limit (12 unit(s) of labor)` — the craftsman excluded, the
  capacity ceiling of 200 named but not binding, and the figure being the core's own formula rather
  than a second copy in the glue.
- **A dead laborer stops producing.** `citystates person die 35` moved the count 6 → 5 and the yield
  12 → 10 on the next read, before any harvest had run. The rule is live, not theoretical.
- **The harvest happened with no chunk loaded, and matched the prediction exactly.** At the day
  boundary settlement 3 went from `food: 0` to `food: 10` — the 10 units the command had predicted
  five minutes earlier. Settlements 1 and 2 harvested 2 and 16 from their 1 and 8 living laborers.
  Every quantity was exactly `laborers x 2`, and `timber` stayed 0 in all three.
- **The harvest recorded nothing.** The world went from 9 facts to 11 across the whole session: one
  founding fact for Testburg and one `PersonDied` for person 35. The day boundary added **zero**.
- **Save, restart, reload, no replay.** After `save-all flush` and a clean stop, the restart logged no
  upgrade and read back `food: 2`, `16`, `10` for settlements 1, 2 and 3 — and the clock resumed
  mid-day 23, so the world had not been charged a second harvest for the day it restarted in. The
  next harvest is the next one, not a repeat of the last.

The temporary world copy and the `server.properties` backup were both removed afterwards after both
this pass and the one below.

**A tenth dedicated-server pass on 2026-09-26 covered the consumption slice**, on a copy of the
development world at schema 18, which needed no migration — the ledger it reads was already on disk,
which is the point of a derived demand. Six subsystems are now registered and the startup line reads
`... food-production, household-consumption`.

- **Two settlements with the arithmetic worked out by hand, and the day boundary matched it
  exactly.** *Testia* got a four-member household of whom three were laborers and the fourth a
  craftsman, and started on `food: 0`. `/citystates resource info 3` predicted
  `produces 6, spends 4 of the 6 available, leaves 2`. *Famine* got an eight-member household, no
  laborers at all, and was credited 3 food, predicting
  `produces 0, spends 3 of the 3 available, leaves 0, and is short by 5`.
  At the boundary **Testia read `food: 2` and Famine read `food: 0`**, with `timber` 0 in both.
  Testia is the sharper of the two: it began with nothing, so it could only end on 2 if production had
  run *before* consumption and the day's own harvest had been available to eat that same day. With the
  order the other way round it would have spent 0 and left 6.
- **A settlement that cannot feed itself did not fail.** Famine wanted 8 and held 3. It spent the 3,
  ended at 0 rather than below it, and the pass reported success. There is no error in the log, and
  no ledger anywhere in the world holds a negative quantity.
- **Eating and harvesting recorded nothing.** The world went from 9 facts to 11 across the whole
  session: one founding fact each for Testia and Famine. The two harvest passes and the two
  consumption passes added **zero** — daily eating is a state change, not an event.
- **Save, restart, reload, and no replay of a day already eaten.** After `save-all flush` and a clean
  stop the restart logged no upgrade and read back `food: 2` and `food: 0`, still mid-day 23. The
  restart fell inside a day whose consumption had already been applied, and it was neither charged
  again nor replayed — there is no marker in the file, because there is no accumulated state that
  could need one.

**An eleventh dedicated-server pass on 2026-09-26 covered the allocation slice**, on a copy of the
development world at schema 18, which again needed no migration: an allocation is a value, so there
is nothing to save. Three settlements were built by hand with arithmetic worked out in advance, and
the store was left deliberately too small for the demand.

- **A settlement whose harvest arrives in time is made whole; one whose harvest does not arrive in
  time is not.** *Plenty* was given two households of four and two living members — a demand of 6 —
  was credited **4** food and given **one laborer**, so the day boundary brings 2 more. The
  diagnostic predicted `produces 2, spends 6 of the 6 available, leaves 0`. It ended on `food: 0`.
  That zero is the whole point: only 4 were in the store, so **the harvest had to be credited before
  the meal was divided** for all 6 units to be spent. With the order reversed the settlement would
  have spent 4 and left 2 behind.
- **A tie is broken on the household id, in front of an operator.** *Squeeze* was given two
  households of **three and three**, a demand of 6, and was credited 5 food with no laborers at all.
  Both households asked for 3 of 6 and the floors are 2 each, so the single leftover unit goes to a
  **three-way-free exact tie** between two households with identical remainders. The command printed

  ```
    household 3: 3 of 3 (100%)
    household 7: 2 of 3 (67%), short 1
  ```

  before the boundary, naming the lower id as the one made whole, and `household info 3` showed the
  same household as `allocated: 3 unit(s), shortfall: 0 unit(s), 100% of what it asked for`. The
  settlement spent 5 and ended on `food: 0`, having produced nothing — the division of five, not the
  sum of five, is what the model holds.
- **A settlement with no food at all is not a failure and is not silent.** *Empty* had three
  households of four living members each, a demand of 12, no food and no laborers. The command named
  all three as `0 of 4 (0%), short 4`, and the boundary left it at `food: 0` with no error anywhere
  in the log and no ledger holding a negative quantity.
- **Nothing was recorded and nothing else moved.** The world went from 9 facts to 12 across the
  session: one founding fact each for *Plenty*, *Squeeze* and *Empty*. The harvest and the division
  passes added **zero**, people stayed at 58 and households at 27 members, and the three sessions
  ended with no error, exception or severe line.
- **Save, restart, and the same day.** After `save-all flush` and a clean stop the restart logged no
  upgrade, read all three settlements back on `food: 0` still mid-day 23, and reported the same 12
  facts and the same 27 members. A restart inside a day whose allocation had already been divided
  neither re-divided it nor charged the day twice.

The temporary world copy and the `server.properties` backup were both removed afterwards.

**A twelfth dedicated-server pass on 2026-09-26 covered the food-security slice**, on a copy of the
development world. This is the first pass that needed a real migration: the world loaded as
`data schema v19`, having been written at 18, and the startup line reported 6 subsystems and 8
households. Settlement 2 (*FarAnchor*, at 5000/5000, roughly 78 chunks from spawn and with no player
in it) was given two households with real membership — persons 35–38 in household 8, and 39–40 in
household 2 — so a demand of **6** against a store controlled by hand. The six empty households the
operator created alongside them stayed listed, which is the "a household wanting nothing is still a
household" case visible in the diagnostic.

- **A household that has never lived through a day says so, rather than reading as fed.** Before any
  boundary, `household info 8` printed
  `food security: no daily observation yet (a household has no food history until its first day
  boundary)`, and the settlement view printed `recorded food security: no household here has
  completed a daily allocation yet`. An earlier draft of that settlement line printed "0 currently
  short" here, which reads as an all-clear; a test now requires the sentence above instead.
- **Scarce → scarce → full, and the streak went 1 → 2 → 0.** Three boundaries were watched, each
  time with the store credited first and the split predicted in advance:

  | boundary | store | predicted | recorded afterwards |
  | ---: | ---: | --- | --- |
  | 1 | 3 of 6 | `household 2: 1 of 2`, `household 8: 2 of 4` | `partial - 2 / 4, short 2, streak 1` and `partial - 1 / 2, short 1, streak 1` |
  | 2 | 1 of 6 | `household 2: 0 of 2`, `household 8: 1 of 4` | `partial - 1 / 4, short 3, streak 2` and `none - 0 / 2, short 2, streak 2` |
  | 3 | 20 of 6 | both households `100%` | `full - 4 / 4, streak 0` and `full - 2 / 2, streak 0` |

  Boundary 2 is the one worth reading twice: household 2 went from `partial` to **`none`** and its
  streak went 1 → **2** anyway, because a streak counts days it was allocated less than it asked for
  and does not care how much less. Household 8's severity moved the other way, from `none` to
  `partial`, and also went to 2. The severity lives in the stored pair, which is exactly what the
  streak was built not to compress.
- **Each recorded allocation was the allocation the ledger paid.** Boundary 1 spent 3 of 3 and left
  `food: 0`; boundary 3 spent 7 of 20 and left **`food: 13`**, and `timber` was 0 throughout. The
  recorded pairs summed to what was debited, unit for unit, on a settlement whose every chunk was
  unloaded.
- **Save, restart, and no replay.** `save-all flush` and a clean stop, then a restart: the log
  reported `data schema v19` with no upgrade, 9 facts, 9 members, and `food: 20` still unspent, still
  mid-day 24, with both streaks still at 2. The day whose allocation had already been recorded was
  neither recorded again nor advanced.
- **A hundred shortage days would have done nothing, and the model says so on request.** The
  diagnostic states in the same breath as the number that the streak "is not days without food and it
  currently means nothing at all: no hunger, no health, no mortality, no effect on population", and
  `resource info` prints the same caveat under the per-household list. A streak a hundred days long
  must not read as a hundred days of damage the model has silently chosen not to simulate.

The temporary world copy and the `server.properties` backup were both removed afterwards, and the
world's 18-era file was restored.

### Cohort identity creation, on a real server (2026-09-27)

The pass ran on the `world-coverage` development world the prepared-persistence work used — the same
headless dedicated server, nobody connected, driven over RCON — because the command is the only
caller of the new operation and the seam between a bounded domain operation and a live
`ServerSimulation` is exactly what a unit test cannot reach.

- **A 25-identity cohort in one command.** `citystates person cohort Settler 1 25` answered
  `Created 25 people "Settler 1" to "Settler 25" in settlement 1, ids 144-168`, followed by what was
  deliberately *not* recorded: no birth, parent, household, occupation, home or history fact.
- **Coverage moved and the aggregate did not.** `citystates info 1` read an aggregate population of
  198 against 9 living identities and a gap of `+189` before, and 198 against 34 living identities and
  a gap of `+164` after. The command's own reply carried both numbers, so the widening gap is what an
  operator sees rather than something they have to infer.
- **No history was fabricated, and none was inferred.** 12 historical facts before, 12 after, and
  `person info 144` read `birth: unknown`, `occupation: unassigned`, `household: none`,
  `parents: none`, `spouse: none`, `projection: none`.
- **The durability path committed it, twice, by two different routes.** A `/save-all` logged
  `Simulation file committed at tick 590484 by promoting a prepared file (generation 3)`, and the
  clean stop logged `... committed at tick 590701 by a synchronous preparation, because nothing fresh
  was prepared (generation 4)` — the fallback, working, on a real shutdown. The data directory then
  held `simulation.dat` and nothing else: no candidate file was left behind to be mistaken for the
  save.
- **Restart read the cohort back exactly.** `City States simulation started at tick 590701 (data
  schema v20, 4 settlement(s), 168 person(s), 0 building(s), 2 household(s), 12 historical
  fact(s), ... )` with no schema upgrade, no parse error and no error line at all; `person info 168`
  still read `Settler 25` with `birth: unknown` and `projection: none`, and settlement 1 still read
  aggregate 198 against 34 living identities.
- **Nothing physical appeared for any of them.** No entity and no projection exists for the cohort,
  which is the same answer the identities' own records give.

### The population reconciliation, on a real server (2026-09-27)

Two server runs on the `world-coverage` development world copy, headless with nobody connected and
driven over RCON. The file was backed up first (`e42-simulation.dat.before`) so the mismatch could be
hand-built rather than hoped for: four settlements, `Aquileia` at a stored 198 (the kind of stale
count the retired legacy step produced) against
its 34 living identities, `FarAnchor` at 104 against 20, `GapPositive` at 102 against **nobody**, and
`GapEqual` at 102 against **108**. Both directions and both edges are in one file, and the whole
run is the load path rather than a fixture.

- **The load corrected every count and said so per settlement.** Four lines at startup, each naming
the settlement, both numbers and the rule: `Settlement 1 ("Aquileia") stored population 198 disagrees
with the 34 living identities recorded there; the identities are authoritative, so the count is now
34, and no person was created or removed.` The other three read `104 → 20`, `102 → 0` and `102 → 108`,
the last one an *upward* correction, which is the case a reader is most likely to assume is a bug.
- **The startup line carried the count.** `... population correction(s)=4 ...`, so a run that silently
did nothing would be visible as a zero.
- **Nothing was created, deleted or recorded.** `4 settlement(s), 168 person(s), 0 building(s),
2 household(s), 12 historical fact(s)` before and after, with the same id range: the transition moved
four numbers and touched no record.
- **No schema change and no migration.** `data schema v20` on load and v20 written back, with no
`Upgraded simulation data` line anywhere in either run.
- **Both routes committed it.** `/save-all` logged `Simulation file committed at tick 593626 by a
synchronous preparation, because nothing fresh was prepared (generation 1)`, and the corrected file
came back through the real codec.
- **The restart needed no correction.** The second run logged
`... population correction(s)=0 ...` with the same `4 settlement(s), 168 person(s), ... 12 historical
fact(s)` and committed at tick 593716. **A second load of a corrected world is a no-op**, which is the
idempotence the contract asks for, observed rather than asserted.
- **The transition ran before anything could be prepared from a stale world.** Both commits happened
*after* the startup line above, so the file the first run wrote carried the recomputed counts; there
is no window in which a preparation could have captured the 198.

The `server.properties` selection was restored to `world` afterwards, which is the original state; the
world copy, its corrected `simulation.dat` and both logs were left in place.

### Campaign E freeze, on a real server (2026-09-27)

Two consecutive runs on the same `world-coverage` copy, after the reconciliation above had already
corrected it, headless with nobody connected and driven over RCON. The question is E4.3's, and it is the
one a fixture cannot fully answer: with the legacy step gone, does anything in a running server move a
count on its own?

- **The server registers no demographic subsystem.** The startup line and `/citystates status` both list
five — `subsistence-drift, building-construction, work-routine, food-production,
household-consumption` — where a build before E4.3 listed six including `population`. The registered
order is asserted by id in `MeasureIdentityDailyCostTest` and `MeasureDirtyStateCostTest`, so a
subsystem reappearing silently fails the build.
- **Every demographic transaction held the equality, live.** On `Aquileia` (34 people, 34 living
identities) the operator created a cohort of five (ids 169–173), which reported `Population is now 39
with 39 living identities recorded here (representation gap 0)`; added two of them to a household;
recorded one birth (`Person 174 "Verifyborn"`, parents 170 and 171, household 3, at tick 593502); and
recorded one logical death (person 169, at tick 593504). After all four, `/citystates info 1` still read
`aggregate population: 39`, `living identities: 39`, `dead identities retained: 3`, `representation gap:
0`, and the history held exactly the 12 facts it started with plus the birth and the death.
- **An in-game day passed with no demographic event and nothing moved.** The world was then left running
from tick 593504 (day 24) to tick 601512 — past the `600000` day boundary into day 25, about eight
thousand ticks — with no command touching a person. The identity count read `168 → 174`, which is the
five cohort identities and the one birth and nothing else (the death retains its record rather than
removing one, so 174 is records and 173 is living); `Aquileia` was still `39 of 198 supported` with 39
living identities and a gap of 0; the fact count was still 14. **Time alone manufactured nobody and erased nobody**, which is the exact
behaviour the retired step used to have and the property this slice had to prove on a running server
rather than in a test process.
- **A restart needed zero correction.** The server was stopped after `save-all`, and came back at tick
601521 with `... population correction(s)=0 ...`, `4 settlement(s), 174 person(s), 3 household(s), 14
historical fact(s)`, and the same `39 of 198 supported` against 39 living identities. Every correction in
the earlier pass was a load fixing a file; this one is a world whose own operations never let the two
statements disagree.
- **No schema change and no migration, again.** Both runs loaded and wrote `data schema v20`, and neither
log contains an `Upgraded simulation data` line.
- **Persistence stayed healthy and honest.** The long run reported `13 requested, 13 prepared, 11
committed` with `1 promoted, 0 prepared on the flushing thread, 0 failed` and committed by promoting a
prepared file at tick 599471 and again at 601519 — the production path, not a fallback. The stopped
server's final `save-all` committed synchronously for the documented reason
(`nothing fresh was prepared`), exactly as the reconciliation run above did.

`world-coverage` was left in place with its prepared candidates and both logs; `server.properties` was
restored to `world`.

### The Roadmap I freeze pass, on a real server (2026-09-27)

Two further boots on the same `world-coverage` copy, after the E4.3 run above, headless with nobody
connected and driven over RCON. This is the era's closing run: it exists to check that a foundation
whose every campaign is finished still loads, advances, persists, restarts and stays silent about
things that are not defects. The file was backed up first (`f5-simulation.dat.before`).

- **It loaded as the schema it was written at.** `data schema v20` in the save state, `v20 written by
this build`, and no `Upgraded simulation data` line anywhere in either boot. Four settlements, 174
persons, 3 households, 14 historical facts, and **five** subsystems — `subsistence-drift,
building-construction, work-routine, food-production, household-consumption`.
- **It needed no demographic correction.** `... population correction(s)=0 ...` on both boots, with
`Aquileia` reading `39 of 198 supported` against 39 living identities and a representation gap of 0.
This is the same world E4.3 left, and it is still internally consistent after everything that landed.
- **Logical time advanced with nothing loaded and changed nothing about who exists.** Tick 601597 →
605733 → 605903, roughly four thousand ticks of an in-game day with no player, no entity and no chunk
anywhere near it: `174 person(s)` throughout, the same 14 facts, the same coverage. **Time is not a
demographic force**, observed on a running server rather than in a fixture.
- **Prepared persistence operated on the normal path.** Three generations were requested and three
prepared in the background; `/save-all` committed them with
`persistence writes: 1 promoted, 0 prepared on the flushing thread, 0 failed`, and the log line is
`Simulation file committed at tick 605737 by promoting a prepared file (generation 3)`. A second
`/save-all` immediately afterwards changed nothing — already durable — and `Saved the game` was the
truth both times.
- **The degraded path appeared exactly where the contract says it does, and said so.** On shutdown the
log reads `committed at tick 606019 by a synchronous preparation, because nothing fresh was prepared
(generation 5)`: the world had requested a generation after the last flush, the worker had not
finished it, and shutdown chose correctness over latency rather than committing a world one generation
old. The second boot's shutdown did the same at tick 606416. **Neither is a defect and neither is
hidden** — they are the mode [PERSISTENCE.md](PERSISTENCE.md#the-two-operating-modes-and-only-one-of-them-is-the-target)
names, and they are cheap here only because this world's file is 1.8 kB; at the era's declared target
the same path is the ≈12 s one in [PERFORMANCE.md](PERFORMANCE.md#the-roadmap-i-freeze-re-run-f5).
- **No candidate ever became authority.** After both boots the data directory holds exactly one file,
`simulation.dat`, and a search of the whole run tree finds no `simulation.dat.*.prepared` and no
`.fallback` anywhere. A prepared generation is a candidate until a flush renames it, and debris is
reclaimed rather than read.
- **A restart restored the same logical truth.** The second boot came up at tick 606019 with `4
settlement(s), 174 person(s), 3 household(s), 14 historical fact(s)`, the same five subsystems, the
same `39 of 198 supported` against 39 living identities, and `population correction(s)=0` — including
on a third read of the same file after a `/save-all` with nothing requested, which committed nothing
because nothing had changed.

`server.properties` was restored to `world`; the world copy, its file and both logs were left in place
beside the backup taken before the run.

### A1 human time, on a real server (2026-09-28)

One boot, one soak and one restart on the same `world-coverage` world, headless with nobody connected
and driven over RCON, after backing the file up (`simulation.dat.a1-backup`). This is the first real-server
check of Roadmap II, and it exists because A1 changed what an operator line says: the age the model
derives is now printed beside the ticks it stores. Everything else here is the era-transition check — a
frozen foundation with one new derivation on top of it.

- **It loaded as the schema it was written at.** `data schema v20` in, `v20 written by this build`, no
`Upgraded simulation data` line, 4 settlements, 174 persons, 3 households, 14 historical facts, the same
five subsystems, and **`population correction(s)=0`**.
- **A known birth is an age of zero, and an unknown birth is not an age at all.** Household 4 was created
and two parents and a child were added through the ordinary commands. The newborn's line read
`birth: tick 612715` and `elapsed lifetime: 353 tick(s) (age 0 year(s), 0 day(s))`; both parents, created
without a birth time, read `birth: unknown` and `elapsed lifetime: unknown` with **no age clause at all** —
the same for `Person 1`, which has been in this world since schema 12. Unknown is never zero, and the
operator surface makes the difference visible rather than documentary.
- **The world's day boundary ages nobody.** The clock crossed from day 25 to day 26 at tick 624000 while
the newborn was 11,975 ticks old, and it still read `age 0 year(s), 0 day(s)`: a simulated day passing is
not a birthday and does not touch anybody.
- **The person's first human day arrived on the boundary the contract names.** The birth is tick 612715, so
24,000 ticks later — 636,715 — is the child's first completed day. Two reads bracket it: tick 636,117
printed `23,404 tick(s) (age 0 year(s), 0 day(s))` and tick 637,130 printed
`24,416 tick(s) (age 0 year(s), 1 day(s))`. Across that whole window `people: 177` and
`historical facts: 15` never moved: **no person was rewritten and no history was invented because a
birthday passed**, which is the property `HumanTimeTest` asserts in the fixture and this run observed
on a live world. The year boundary is the same arithmetic and is not reachable in a soak (a year is
8,760,000 ticks), so it is proved below the adapter rather than waited for.
- **A day is not a year, and the operator line says both.** The same read reports `0 year(s), 1 day(s)`
rather than rounding a day up to an age, because the model carries days and years as two completed counts.
- **`/save-all` was durable on the normal path.** `persistence generations: 30 requested, 30 committed`
with `persistence writes: 6 promoted, 0 prepared on the flushing thread, 0 failed`, and the shutdown
immediately afterwards committed the newest generation synchronously at tick 638673 — the documented
degraded mode for a shutdown with nothing fresh prepared, reported rather than hidden.
- **The restart restored the same civilization, and the same ages.**
`City States simulation started at tick 638673 (data schema v20, 4 settlement(s), 177 person(s), 0
building(s), 4 household(s), 15 historical fact(s), 5 subsystem(s), seed=424242, persistent=true,
invalidated projection(s)=0, population correction(s)=0 ...)`. Person 177 kept `birth: tick 612715` and
read `27,975 tick(s) (age 0 year(s), 1 day(s))`; the unknown births were still unknown; and Aquileia read
`population: 42 of 198 supported` with `aggregate population: 42`, `living identities: 42`,
`dead identities retained: 3` and `representation gap: 0`. **Age survived a restart because nothing about
it was stored** — the birth tick came back and the clock came back, and the age was recomputed.
- **Only one file is authority.** The data directory holds `simulation.dat`, a prepared candidate
(`simulation.dat.1.prepared`) and the backup taken before the run; only `simulation.dat` is ever read.
- **What the world was left with.** The three named test persons and household 4 remain in the
`world-coverage` copy, as the E4.3 and F5 runs left their own fixtures; `server.properties` was restored
to `world`.

### A2 life stages, on a real server (2026-09-28)

One boot, two reads and one restart on the same `world-coverage` world, headless with nobody connected and
driven over RCON, after backing the file up (`simulation.dat.a2-backup`). It exists because A2 changed what
that same operator line says: the derived stage is now printed beside the derived age. Nothing else
changed, so nothing else is claimed here.

- **It loaded as the schema it was written at, and the stage cost the file nothing.** `data schema v20` in,
no `Upgraded simulation data` line, 4 settlements, 177 persons, 4 households, 15 historical facts, the same
five subsystems, and **`population correction(s)=0`** — there is no stage column, no dependency flag and no
schema change, because a stage is read from a birth tick that was already there.
- **A known child reads as a child.** `person info 177` — the person A1's run left born at tick 612715 —
printed `birth: tick 612715` and
`elapsed lifetime: 43795 tick(s) (age 0 year(s), 1 day(s), stage CHILD)`. The stage is the age that line
already printed, read by the one policy.
- **An unknown birth still has no age and no stage.** `person info 1` (in this world since schema 12) and
`person info 175` (created without a birth by A1's run) each printed `birth: unknown` and
`elapsed lifetime: unknown` with **no `(age …)` and no `stage` clause at all**. A stage is never inferred
from the household, the occupation, the parent link or the tick.
- **The restart returned the same stage.** After `/save-all flush` and a clean `stop`, the server came back
at tick 656630 with `177 person(s)`, `15 historical fact(s)`, the same five subsystems and
`population correction(s)=0`, and `person info 177` read the same birth tick and
`45257 tick(s) (age 0 year(s), 1 day(s), stage CHILD)`. **The stage survived because nothing about it was
stored** — the birth tick came back, and so did the clock.
- **What the world could not show, and did not pretend to.** Every other identity in this world has an
unknown birth, so no known `ADULT` or `ELDER` exists to print and none was fabricated for the command's
sake. The two boundaries are exact in `LifeStageTest`, which is where a boundary belongs; the live world
is here to show the line on real state, including the honest unknown.
- **Only one file is authority, and nothing else was left changed.** The data directory holds
`simulation.dat` plus the prepared candidate and this run's backup (`simulation.dat.a2-backup`, beside
A1's); only `simulation.dat` is ever read. `server.properties` was left exactly as it was found
(`level-name=world-coverage`) — this run did not move it.

### A4.3 reproductive identity, on a real server (2026-09-28)

Two boots and one restart on the same `world-coverage` world, headless with nobody connected and driven
over RCON, after backing the file up (`simulation.dat.a4.3-backup`, the pre-upgrade schema-20 file). It
exists because A4.3 is the **first slice in this era to change the schema and the operator surface at
once**, and because the property worth watching is a negative one: a migration that has to stamp a
version it cannot fill in honestly.

- **It upgraded once, and the legacy identities came through unknown rather than guessed.**
`Upgraded simulation data from schema v20 to v21`, then
`data schema v21, 4 settlement(s), 177 person(s), 0 building(s), 4 household(s), 15 historical fact(s),
5 subsystem(s), seed=424242, population correction(s)=0`. **`person info 175` and `person info 177`
both printed `biological sex: unknown`** — and 177 is the child A1's run born with a known birth tick,
so the field was not filled from the one person in this world that has the most material to infer from.
**The 177 identities, the 15 historical facts and the four settlements are unchanged**: the step stamped
the version and manufactured nothing.
- **A command with no classification is a parse error, not a guess.** `person create A4NoSex 1` was
refused with the command's own argument error, and `person create A4Bad 1 notasex` was refused for the
same reason — there is no spelling of "let the model decide".
- **Each value and the explicit unknown were created, and read back.** Persons 178–181 were created as
`male`, `female`, `intersex` and `unknown`, and each `person info` read its own value back, with
`unknown` printed as `unknown` rather than omitted or guessed.
- **A birth commits the value with everything else, and does not judge the parents.** Household 5 was
created; `person birth A4BornF female 178 183 5` committed person 184, and
`person birth A4BornU unknown 178 183 5` committed person 185 — and then
`person birth A4SameClass intersex 178 183 5` committed person 186 **from two recorded parents who are
both `male`**. That birth is the evidence the contract is real: the transaction records that two ids
are the parents of a third and does not own fertility
([ADR-0040](adr/0040-reproductive-identity.md)).
- **`/save-all` was durable and the restart upgraded nothing.** The status line read
`schema: v21 in the save state, v21 written by this build`; the shutdown promoted one candidate at tick
660533, generation 16; and the next boot reported
`data schema v21, 186 person(s), 5 household(s), 18 historical fact(s)` with **no second `Upgraded` line**
and `population correction(s)=0`. Every classification came back exactly, including the three legacy
unknowns and the deliberate `unknown` newborn — **unknown stayed unknown across the round trip**, which
is the one thing a save format most easily loses and the reason both the value and its absence are
tested.
- **The world's demographic truth did not move except where it was told to.** `citystates list` reported
Aquileia 51 of 198, FarAnchor 20 of 200, GapPositive 0 of 200 and GapEqual 108 of 200 — the counts the
pre-upgrade world had, plus exactly the fixtures created above.
- **What the world was left with, and what it was not.** Persons 178–186 and household 5 remain in the
`world-coverage` copy, as the E4.3, F5, A1 and A2 runs left their own; the pre-upgrade file is beside it
as `simulation.dat.a4.3-backup`; `server.properties` was left as found; the server was stopped cleanly.

### A4.4.2 optional human names, on a real server (2026-09-28)

Two boots and one restart on the same `world-coverage` world, headless with nobody connected and driven
over RCON, after backing the file up (`simulation.dat.a4.4.2-backup`, the pre-upgrade schema-21 file). It
exists because A4.4.2 changed the schema, the persistence shape and the presentation at once, and because
the property worth watching is again negative: **a migration that could have made 186 people unknown and
had to make none of them so.**

- **It upgraded once, and it changed no person.** `Upgraded simulation data from schema v21 to v22`, then
`data schema v22, 4 settlement(s), 186 person(s), 0 building(s), 5 household(s), 18 historical fact(s),
5 subsystem(s), seed=424242, population correction(s)=0`. The identity count, the fact count and every
settlement are the pre-upgrade world's, and **no population correction** — the check a change to a Person
field could most easily have caused.
- **Every one of the 186 legacy names was read back, and none was unknown.** All 186 were probed with
`person info` over RCON: **0 unknown**, 80 distinct names, with the duplicates intact — `Settler` ×99,
`Extra` ×5, `Mixed` ×4, `A4Male` ×2. That last line is the evidence for two claims at once: a migration
that "tidied" names would have had to resolve ninety-nine identical ones, and nothing in the model treats a
name as a key. **Zero accidental unknown conversions** is the direct negative result the step existed to
avoid.
- **A known name renders as itself and nothing prints a container.** `person info 178` reads
`name: A4Male` and `biological sex: male` under a `Person 178` heading, so identity and metadata stay
visibly separate. No output anywhere contained `Optional[`.
- **`/save-all` was durable and the restart upgraded nothing.** The status line read
`schema: v22 in the save state, v22 written by this build`; the shutdown committed by promoting a prepared
file (generation 2) and then by a synchronous preparation (generation 3); and the next boot reported
`data schema v22, 186 person(s), 18 historical fact(s)` with **no second `Upgraded` line** and
`population correction(s)=0`. The same 186 names came back: **0 unknown, 80 distinct, the same duplicate
counts**.
- **What this server could not show, and why that is the right answer.** No unnamed person exists in this
world, and **none was created for the occasion** — there is no operator command that makes one, and adding
one to demonstrate a schema feature would be exactly the ceremony this repository refuses. The unnamed
case is covered where it can actually be run: `OptionalPersonNameTest` for creation, birth, refusal and
history, the `SimulationDataCodecTest` schema-22 round trip, and `PersonProjectorLabelTest` for the
entity label. What the live world establishes is the half it alone can: that a real schema-21 file upgrades
to 22 with **every name intact** and survives a restart unchanged.
- **The label never reached the file.** Because no person is unnamed here, the strongest available check
is the negative one: after a full upgrade, save and restart cycle, the set of distinct names is the same 80
with the same multiplicities, so **no `Person #<id>` was written into any person** — a fallback that had
leaked into the record would have shown up as 186 new distinct names.
- **What the world was left with, and what it was not.** The world is unchanged except for the schema
stamp; the pre-upgrade file is beside it as `simulation.dat.a4.4.2-backup`; `server.properties` was left as
found; the server was stopped cleanly.

### A4.5 batched canonical birth, on a real server (2026-09-28)

Two boots and one restart on the same `world-coverage` world, headless with nobody connected and driven
over RCON, after backing the file up (`simulation.dat.a4.5-backup`). It exists because **canonical
demographic transactions changed shape** — and, just as honestly, because it can only cover half of what
this slice did.

**What the live server could and could not show, said first.** There is no operator command that commits a
*window* of births, and **none was added to make the demonstration possible**: a batch exists for a rule
that proposes births together, and A4.6 is the first caller that will. A command built purely to exercise
a schema or a mechanism is the ceremony this repository refuses. So the live world verifies the
**delegation** — that `birthPerson` now runs through `commitBirthBatch` and still behaves exactly as it
did — and the multi-birth window itself is covered by `BatchedBirthCommitTest` and by
`MeasureBirthWindowCostTest`, which is where a claim about *k* births can actually be made. A handful of
children were created rather than the hundreds that would have demonstrated nothing new.

- **Births through the delegated path commit exactly as before.** Persons 187 and 188 were created and
made household 6; `person birth` then committed 189, 190 and 191, each reporting *"the identity, both
parent links, the household membership and the birth fact were committed together"*. Every child
recorded both parents in the order the command named them, joined household 6, carried its stated
classification, and took the tick it was born at.
- **A refused birth still refuses with ADR-0017's own words, and still consumes nothing.**
`person birth A5Child2 male 187 187 6` answered *"a birth needs two distinct parents, but person 187
was named twice"*, and **the next birth took id 191, not a gapped one** — the refusal consumed no
identity, which is the contiguous-over-the-accepted-subset rule holding on real state.
- **Counts moved by exactly the committed number.** Aquileia went from 51 to **56**: the two parents and
the three children, and nothing else. The other three settlements did not move.
- **Household 6 lists its five members in the order they joined**, parents first, and the daily demand
line moved with them — so the membership the batch staged is the membership the world reports.
- **`/save-all` was durable and the restart changed nothing.** The shutdown promoted a prepared file
(generation 13) and then committed synchronously (generation 14); the next boot reported
`data schema v22, 191 person(s), 6 household(s), 21 historical fact(s)` with **no `Upgraded` line** and
`population correction(s)=0`. **The fact count is the check worth reading**: 18 before, 21 after, one per
committed child and **none for the refused one**. Every child's name, parents, household and stated
biology came back identical, including the one recorded as `unknown`.
- **What was left behind.** Household 6 and persons 187–191 remain in the `world-coverage` copy, as the
E4.3, F5, A1, A2, A4.3 and A4.4.2 runs left their own; the pre-run file is beside it as
`simulation.dat.a4.5-backup`; `server.properties` was left as found; the server was stopped cleanly.

### A4.6 fertility V1 — a real-server run was declined, and the refusal is the evidence

**No dedicated-server run was made for this slice, deliberately.** A4.5 could not demonstrate a
*window* of births on a live server and said so; A4.6 closes that gap by supplying the caller, and the
honest reason it still does not run on a live world is not a gap in evidence but a property of the
model:

- **The long-lived development world has zero candidates, and would have zero after any amount of
  setting it up honestly.** A fertility candidate needs a known birth time, a known biological
  classification, a canonical spouse link and a shared household. Every identity `person create` and
  `person cohort` makes has **no stored birth time** — A4.1 measured this before the rule existed — so
  no pair in that world can ever be eligible. Getting a demonstration would have meant writing birth
  times, classifications and spouse links into a long-lived canonical save **by hand**, which is
  fabricating a population the model has no operation for.
- **That fabrication is exactly what this repository refuses to do for a demonstration.** Every prior
  slice's real-server section exists to check that a real file round-trips through a real boot. Here
  there is nothing to round-trip: no schema changed, no migration ran, no codec field was added, and
  `FertilityV1` persists **nothing at all** — no cooldown, no candidate list, no counter, no refusal
  reason. A restart cannot lose fertility state, because there is none to lose.
- **What the live server could not have shown anyway.** That a child's id, parents, household, count
  and fact commit together is the A4.5 run above, already done on this world. That the rule is
  *registered* and fires on its cadence is a two-line assertion in `WorldSimulationTest` and a
  registered-id check in `ServerSimulation`, and it is exercised by every core test that builds a
  world with the subsystem in it.

**So the evidence is where it is stronger.** `FertilityV1Test` (38 tests) pins every hard condition,
the candidate identity, the randomness address and the cadence against a real `WorldSimulation` over
real restored collections; `FertilityLongRunTest` runs four seeds for thirty years, checks the
canonical invariants on **every window**, and proves a mid-run restart lands on the uninterrupted
world exactly; `MeasureFertilityHazardTest` and `MeasureFertilityWindowCostTest` price the policy and
the whole window at the capacity target. A real server would have added a boot log and nothing else.

### A6.3 fresh-world bootstrap — no real-server run was made, and that is this slice's gap

**Said plainly rather than implied:** A6.3's evidence is the core suite, the codec round trip and the
migration chain, and **a real server was not booted for it**. What that leaves uncovered is small but
not nothing — the glue's half of the discriminator, which is one `Files.exists` on the world's own
simulation file taken **before** the storage is consulted in `ServerSimulation.onServerStarting`, and
the two log lines that report a bootstrap. The core half is pinned hard: `FreshWorldTest` asserts the
law that a legacy empty world is never fresh on either side of a migration and a restart, the epoch's
three derived properties, the first-tick cadence, and every refusal the bootstrap makes.

**Why it was declined here:** the check that would prove it needs a *fresh* world — a booted server
whose simulation document does not yet exist — and the only cheap ways to get one in this checkout
either write into a development world this slice did not create or reset it. That is exactly the kind
of evidence A6.4 should collect, because A6.4 is the slice that will boot a genuine new world anyway
and read its first line.

**A6.4 collected it, and the gap is closed** — four boots of a disposable dedicated server, on the
same document, in the section below.

### A6.4 founding a world, on a real dedicated server (2026-09-28)

**A dedicated server on a disposable universe of its own**, named on the command line rather than
generated (`--universe a64-universe --world a64world`, supplied by a throwaway init script in
`build/`), booted four times. The development world was deliberately never used, and the in-game test
server was additionally booted three times. The reason for two harnesses is that **only the dedicated
run can be booted twice against the same document** — the in-game harness generates a fresh universe on
every run — and **only the in-game harness runs the in-game tests**.

Boot 1, with no simulation document on disk at all:

```
This world has never been simulated, so it begins at epoch tick 701280000: settlement 1 at
minecraft:overworld (784, 176), unnamed, hosting 100 founder(s) with recorded birth times and no names,
no parents and no history. The whole of it is written by the first flush, so that it is never begun again.
City States simulation started at tick 701280000 (data schema v23, 1 settlement(s), 100 person(s),
0 building(s), 25 household(s), 0 historical fact(s), 7 subsystem(s), seed=4857541737535792485,
persistent=true, invalidated projection(s)=0, population correction(s)=0, fresh bootstrap=true, ...)
Simulation file committed at tick 701280012 by promoting a prepared file (generation 1)
```

- **The beginning is detected, and the epoch is the derived one.** No operator command was used to
  create a person or a settlement: the settlement is created by the ordinary allocator at the level's
  own spawn point, **unnamed**, and the clock is tick 701,280,000 — the derived epoch, not a literal.
- **One hundred founders exist automatically, and they are dated.** `100 person(s)` and
  `25 household(s)` are in the same line as the schema, and `0 building(s)`.
- **History is empty immediately after founding**: `0 historical fact(s)`. The world's beginning is not
  an event and a founder is not a birth.
- **Zero population corrections**, so no aggregate had to be reconciled with the identities.
- **The first persistence generation is written after the founding state exists.** Generation 1 is
  committed at tick 701,280,012 with the founders already in it, because there is no save request
  between the settlement and the people. Before this slice that ordering is exactly what the code
  could not guarantee; A6.4 made the two halves one call.

Boot 2, reading the document boot 1 wrote:

```
City States simulation started at tick 701280014 (data schema v23, 1 settlement(s), 100 person(s),
0 building(s), 25 household(s), 0 historical fact(s), 7 subsystem(s), seed=4857541737535792485,
persistent=true, invalidated projection(s)=0, population correction(s)=0, fresh bootstrap=false, ...)
```

- **No fresh bootstrap, no second settlement, no second founding.** The tabular line is
  `1 settlement(s)`, `100 person(s)`, `25 household(s)`, `0 historical fact(s)` and
  **`fresh bootstrap=false`**, resuming at the tick the previous boot committed. The discriminator's
  file-existence half — the part A6.3 explicitly left untested end to end — is now observed rather than
  argued.
- **The live status confirms it over RCON**: `settlements: 1`, `people: 100`,
  `households: 25 (0 with a home, 25 without, 100 member(s))`, `historical facts: 0`, `schema: v23 in
  the save state, v23 written by this build`, `time: tick 701280030 (day 29220)`, and
  `persistence writes: 0 promoted, 0 prepared on the flushing thread, 0 failed`.
- **The epoch advanced rather than restarting**, which is the same rule `restoreTick` has always had:
  the founded world resumed its own clock. No run moved a clock to the epoch.

Boots 3 and 4 read the same document again and reported the same thing — `fresh bootstrap=false` at
ticks 701,280,047 and 701,286,000 with 100 persons, 25 households, 0 facts and 0 corrections — so the
exactly-once law is observed three times over, not inferred from one reload.

**What the run cost, and what it did not do.** Founding is one commit and one settlement: the measured
whole-operation cost is sub-millisecond at every candidate size
([PERFORMANCE.md](PERFORMANCE.md#measured-what-a-fresh-world-costs-to-begin)). Two of the four boots were
stopped cleanly with `BUILD SUCCESSFUL`; two were terminated after this harness's own timeout, so the
disposable universe is left holding one abandoned prepared candidate beside its document. No
founder-facing command was added, and no operator command was used anywhere in these runs.

**What the in-game runs added, and the one thing they did not prove.** The in-game test server began a
freshly generated world correctly on all three runs — the same beginning, the same epoch, the same
counts — and it is what exposed the defect below. One of the three runs had the unrelated
physical-projection test `citystates:person_home_anchor_materialization` fail with *the loaded workplace
anchor did not resolve to a surface*, while the other two passed all ten; that is why the dedicated
logs are the evidence quoted above.

**The defect: a brand-new world could not record itself.** The in-game run's first flush failed with
```
Simulation persistence: could not prepare simulation generation 1
java.nio.file.NoSuchFileException: ...\gametestworld\data\citystates\simulation.dat.1.prepared....neoforge-tmp
  at java.base/java.nio.file.TempFileHelper.createTempFile(TempFileHelper.java:150)
...
The simulation file was not written: citystates:simulation may be stale. could not prepare the
simulation file on the flushing thread: java.nio.file.NoSuchFileException: ...
```
and kept failing on **every** generation, from generation 1 through 31 — while all ten in-game tests
still passed. So the world ran perfectly and was never recorded. The simulation file lives under the world's own `data` directory, and the game creates
a namespace's directory only when *its own* saved-data storage writes there, which
[ADR-0033](adr/0033-prepared-monolithic-persistence.md)'s design deliberately prevents because this
service owns the file instead. `SimulationPersistenceService` now ensures its own directory before
every write, called before each write rather than once at construction because a gametest universe is
torn down around its run. Boot 2 above is the confirmation: the same flush path committed generation 1
and then generation 2 on the stop.

### A5.2 batched canonical death, on a real server (2026-09-28)

Two boots and one restart on the same `world-coverage` world, headless with nobody connected and driven
over RCON, after backing the file up (`simulation.dat.a5.2-backup`). It exists because **the canonical
death transaction now runs through a batch**, and — just as honestly, because it can only cover half of
what this slice did.

**What the live server could and could not show, said first.** There is no operator command that commits
a *window* of deaths, and **none was added to make the demonstration possible**, for the same reason
none was added for births: a batch exists for a rule that proposes deaths together, and A5.3 is the
first caller that will be. So the live world verifies the **delegation** — that `recordLogicalDeath`
now runs through `commitDeathBatch` and still behaves exactly as it did — and the multi-death window
itself is covered by `BatchedDeathCommitTest` and `MeasureDeathVolumeCostTest`, which is where a claim
about *k* deaths can actually be made.

The boot log read `data schema v22, 4 settlement(s), 191 person(s), 6 household(s), 21 historical
fact(s)`, `population correction(s)=0`, no `Upgraded` line. Before the deaths, Aquileia held **56**
and GapEqual **108**.

- **Three deaths through the delegated path, two settlements, exactly the counts asked for.** Persons
170 and 171 (both in Aquileia, both members of household 3) and 140 (GapEqual, household 2) each
answered *"...died at tick N. The death was logical: no entity, chunk or player was involved, and
exactly one death fact was recorded at the current tick."* Aquileia went **56 → 54**, GapEqual
**108 → 107**, and FarAnchor and GapPositive **did not move** — which is the per-settlement grouping
visible from outside.
- **The repeat still refuses, and the unknown still throws.** A second `person die 170` answered
*"Person 170 is already dead; no second death fact was recorded."* and `person die 9999` answered
*"no person with id 9999"* — the two outcomes the single method has always distinguished, restored
from the batch's own reason rather than re-implemented.
- **Exactly three facts, and the identity count did not move.** The status line read
`historical facts: 24`, up from 21 by exactly the three accepted deaths, with none for the refused
repeat and none for the unknown. `people: 191` was **unchanged**: death allocates no identity, so
nothing about the count could be inferred from the three deaths.
- **Household affiliation is untouched, and the dead are visibly still members.** Household 3 listed
its three members in the same order with `person 170 (dead)`, `person 171 (dead)`, `person 174
(alive)`, and household 2 gained `person 140 (dead)` beside the dead member it already held. The
status line's `6 household(s) ... 21 member(s)` is byte-for-byte what it was before.
- **Kinship survived both parents dying.** Person 174 still read `parents: 170, 171` after the batch
and after the restart, and person 170 still read `children: 174` — no widowhood, dissolution or
parent-edge cleanup reached in, which is the point.
- **Every other field on a dead person is the same record.** Person 170 after the batch: same name,
same settlement 1, same household 3, same `birth: unknown`, same `biological sex: unknown`, same
projection epoch 0 — only `life: alive → dead` and its projectability moved.
- **Save and restart, with no reconciliation and no schema change.** `/save-all flush` promoted
generation 4 and the shutdown committed generation 5 synchronously; the next boot reported
`191 person(s), 6 household(s), 24 historical fact(s)`, **`population correction(s)=0`**, and **no
`Upgraded` line**. Aquileia reloaded at 54, household 3 reloaded with the same three members in the
same order, person 174 reloaded with `parents: 170, 171`, and a further `person die 170` was **still
refused as already dead** — so the dead state itself, not just the counts, survived the file.
- **Both runs stopped cleanly with `BUILD SUCCESSFUL` and zero error, exception or severe lines**,
and the data directory holds only `simulation.dat` — every prepared candidate reclaimed.

**What the world was left with, and what it was not.** Persons 140, 170 and 171 are dead in the
`world-coverage` copy and the pre-run file is beside it as `simulation.dat.a5.2-backup`. That is the
smallest honest footprint a real-server check of this mechanism can leave: a death is a terminal
state and there is no operator command that revives a person, so the three were chosen deliberately
rather than by accident.

### B1.3 Pairing V1 — a real-server run was declined, and the refusal is the evidence

Reaching a pairing boundary on a dedicated server means crossing **8,640,000 simulation ticks** — one
pairing year. The simulation clock advances one tick per server tick, so that is five real days of wall
time at twenty ticks a second, and the only alternative is a new time-skipping command, which this slice
is not authorized to add and which would test the command rather than the rule. **No run was made.**

What stands in for it, and why it is the stronger evidence here: the rule's behaviour is asserted in
`PairingV1Test` at a boundary the test sets directly; its scheduling and its side-effect boundary — no
history, no household, no settlement, no identity, and no ordinary window — are asserted in
`PairingV1CompositionTest` through the real `WorldSimulation` dispatcher; and the century it is judged on
is `MeasurePairingContinuityTest`'s four seeds to year 100, an instrument that reaches a century in
seconds and could never be run on a server at all. The one thing a server adds that no test above does is
**registration on a real boot**, and that is covered rather than assumed:
`SimulationCommandsTest.theServerRegistersTheProductionSubsystemSetInOrder` asserts the server's own
production list against `ServerSimulation.productionSubsystems()`, which is the list the mod registers,
and `WorldSimulation` refuses an out-of-order list at construction.

**The gap is recorded rather than papered over: nothing in this slice has been observed forming a pair on
a running dedicated server.** A6.3's refusal is the precedent for saying so. The B1.2 *mechanism* was
checked on one — three RCON transcripts over a disposable world, [ADR-0052](adr/0052-batched-canonical-pair-commit.md)
§9 — because a single operator command reaches it, and a rule whose cadence is a year cannot be reached
that way.

### The falsification pass found a lie in a harness, and it was the day's real finding

Registering a sixth subsystem in the server silently falsified a claim two measurement harnesses and
one correctness test were making. All three listed the production set, `MeasureIdentityDailyCostTest`
and `MeasureDirtyStateCostTest` **asserted** their list against the world's registered ids, and
`WorldCompositionTest` called its fixture `productionWorld()` — and none of them gained `fertility`,
because nothing failed: the assertion compared a list with itself, and the list was the stale copy.

This is the failure mode the assertion was written to prevent, arriving through the assertion itself,
and it is worth stating plainly what it cost. The id check answers "does this harness measure the set
I wrote down?"; it cannot answer "is the set I wrote down the set the server runs?" — only one source
can. The fix here is the smallest of the three the pass considered: **the harnesses were corrected to
the production set**, not weakened, and not replaced by a shared registration source, because a
harness that constructs the subsystems it measures is the thing that keeps a measurement honest, and a
shared list would have made the same question unanswerable at the point it matters.

What it changes, and what it does not:

- **A one-day harness was measuring a composition, not a fertility policy.** A full in-game day is
  24,000 ticks and a fertility window is 720,000, so a one-day measurement contains **no fertility
  work at all**. Registering `FertilitySubsystem` in the harnesses is about mirroring the **production
  composition** — the set a server runs — and not about capturing its cost, which a 30-day policy does
  not incur inside a one-day interval. The first record of this slice described it as a day that was
  "missing 3.33 fertility windows"; the honest statement is the one above.
  `IdentityScaleFixture` holds no canonical pair, so even when the window does arrive it contributes
  only its floor — the measured 19.8 ms empty-world pass at a million identities, once per thirty
  in-game days — and the [re-run](PERFORMANCE.md#the-a46-re-run-a-day-that-includes-a-demographic-rule)
  is recorded beside the five-subsystem figures rather than over them.
- **`MeasureDirtyStateCostTest` gains the same sixth subsystem and the same reason.** It counts records
  that differ between saves, and fertility in a pairless fixture changes no record — which is itself
  the assertion worth having: a rule that runs and decides nothing dirties nothing.
- **`WorldCompositionTest`'s month of composed days now contains a demographic rule** and still asserts
  that nobody is invented. That assertion changed meaning: a world whose people are all undated and
  unpaired *has* a rule and still creates nobody, which is a different claim from a world with no rule
  in it, and it is the first of the two to be tested.
- **What was not done.** No shared subsystem registry, and no second use case for one: there are three
  call sites and they construct their own worlds for three different fixtures, so the "duplication" is
  three tests each needing their own list, and a registry would have coupled a measurement fixture to
  production wiring for no gain. The next slice that adds a seventh subsystem must add it to all three
  lists in the same change — which is a rule a person keeps, not one the build keeps, and is recorded
  here rather than in a comment.

**A6 owns the world this rule will actually run in.** A coherent starting population — dated, paired,
househeld and biologically described — is its subject, and until it exists there is deliberately
nothing for fertility to do in a live world.

## What these layers have already caught

**A thirteenth dedicated-server pass on 2026-09-26 covered the shortage episode**, again on a copy of
the development world. The copy loaded as `data schema v14` and the startup line reported
`Upgraded simulation data from schema v14 to v20` — so the whole chain including the new 19 → 20
step ran on a real file rather than in a fixture. The world came back with 2 settlements, 34 people
and 1 household, whose three members were two dead and one living, so it had no observation at all and
nothing to carry across the upgrade.

Settlement 2 (*FarAnchor*, unloaded, no player) was given four living members in household 1, giving
a demand of exactly **4**, and driven with hand-set stores across five boundaries. Settlement 2 has
no laborers, so nothing was ever produced and the store was exactly what the operator credited.

| boundary | store | household | after the boundary |
| ---: | ---: | --- | --- |
| 1 (day 23) | 2 of 4 | partial | `partial - 2 / 4, short 2, shortage streak 1 day(s), episode 2 / 4 supplied, short 2 (50%)` |
| 2 (day 24) | 0 of 4 | none | `none - 0 / 4, short 4, shortage streak 2 day(s), episode 2 / 8 supplied, short 6 (25%)` |
| 3 (day 25) | 3 of **5** | partial, demand changed | `partial - 3 / 5, short 2, shortage streak 3 day(s), episode 5 / 13 supplied, short 8 (38%)` |
| 4 (day 26) | 5 of 5 | full | `full - 5 / 5, shortage streak 0 day(s)` |
| 5 (day 27) | 0 of 5 | none, a **new** episode | `none - 0 / 5, short 5, shortage streak 1 day(s), episode 0 / 5 supplied, short 5 (0%)` |

Three of those rows are worth reading twice.

**Boundary 3 is the one that would be wrong if the totals were a baseline.** A fifth member was
created and added to household 1 partway through the episode, so the household went from four living
members to five. The episode after that boundary is **5 / 13** — the three days' real values of
`4/2`, `4/0` and `5/3` — and not the `15 / 9` a "last day times the streak" reading would give, and
not the `12 / 4` an earlier day retroactively restated as a five-member day would give. The earlier
two days are still the four-member days the allocation system actually priced.

**Boundary 4 prints nothing at all about an episode.** A fully supplied day ended the episode, and an
ended episode is not kept, so the line is `full - 5 / 5, shortage streak 0 day(s)` with no episode
clause. Silence is the honest form: printing `episode 0 / 0` would make a household whose episode
ended today indistinguishable from one that had never been short.

**Boundary 5 starts from zero.** The new episode is `0 / 5`, not the previous episode's `5 / 13`, and
the streak is 1 rather than 4. A completed episode is not history, and nothing of the first survives
into the second.

**Save, restart, and one boundary afterwards.** `save-all flush` and a clean stop at tick 648359, then
a restart reported `data schema v20` with no upgrade and 7 household members. The household still read
`episode 0 / 5 supplied, short 5 (0%)` with `shortage streak 1 day(s)` — the day before the restart
was **not** consumed twice. The next boundary then advanced it to exactly one more day:
`shortage streak 2 day(s), episode 0 / 10 supplied, short 10 (0%)`.

**Nothing followed, and the log said nothing.** Across five boundaries including two full-supplied
resets, the run finished with **zero** ERROR, SEVERE or exception lines. People went 34 → 41, which
is exactly the four created by command; the historical fact count was **9** before the run and **9**
after it, so not one fact was recorded for five days of eating and two episodes. Giulia, who spent the
whole first episode short and two days of the second on nothing at all, was still `life: alive` at the
end, and no population moved. The episode is a number the operator can read, and nothing else.

The world copy and the `server.properties` backup were both restored afterwards, and the RCON driver
used to send console commands was a throwaway script rather than a new dependency.

Worth keeping, because each one argues for a layer that looks like overhead until it pays:

1. **The empty `history` field, by the dev-server layer.** Unit and codec tests both round-tripped an
   empty history happily — absent-on-disk and empty-in-memory decode identically, so the round trip
   is symmetric and blind to it. Only reading a file the mod had written to a real world showed that
   the field was not being written at all.
2. **Non-deterministic settlement order, by the core layer — on a re-run.** The ordered snapshot was
   rebuilt from an immutable lookup map's values, and the immutable collections randomise iteration
   order per JVM, so enumeration order varied between *runs* while every property the tests asserted
   remained true within each run. The assertion that caught it had been passing by luck for several
   runs beforehand.
3. **A duplicate-kind guard that could never fire, by the core layer.** The ledger constructor rejected
   a repeated kind — but a `Map` cannot hold a key twice, so the guard was unreachable and a test
   asserting it was asserting something impossible. The check was removed rather than documented as
   defence in depth, and the rule was kept where a duplicate *can* exist: the decoder, which reads a
   list. Writing a test for a guard is how you find out whether it is load-bearing.
4. **A second quadratic, found by writing the production pass honestly, by the measurement layer.** The
   obvious way to count a settlement's laborers is `workersOfKind`, which scans every person — so
   asking every settlement is one full population scan per settlement. The harness timed the walk that
   replaces it (19.5 ms for a million people) alongside the one that does not, and the difference is
   the argument for the bucketing. Neither index nor query was added, because a once-a-day walk of
   nineteen milliseconds is not a bottleneck worth a data structure.
5. **A varargs fixture that silently made one member instead of four, by the core layer.** The
   household helper was written as `household(world, settlement, int... members)` and called as
   `household(world, 1, 4)`, so the `4` became a single-element array: every fixture had a one-person
   household, and the demand rule looked like it charged one unit per *household* when it charges one
   per member. Nineteen of the twenty-three tests failed, but they failed on quantities rather than on
   structure, and the shape of the failure — every result short by a constant — is what identified it.
   A fixture whose parameter list silently collapses two numbers into one is worth reading twice.
6. **A heap limit, by the build layer — after four harnesses rather than at the fourth.** The
   food-security harness is the fourth to build a 200,000-household fixture, and they share one test
   JVM, so their peaks *add up* rather than overlapping. With the default heap the suite stopped with
   `OutOfMemoryError: Java heap space` and Gradle reported a dead test executor — not a failing test,
   and not even a named one. Confirmed by bisecting the tree rather than guessed: the suite passes
   clean at `c24ea87`, fails with this harness added, and passes with `maxHeapSize` raised. The fix
   was the test task's heap, not a smaller workload, because a reduced scale would have been a
   measurement quietly reporting a different question.
7. **A duplicate `tasks.named('test')` block, by the build layer — found by asking the wrong
   question.** Splitting the harnesses out left the *old* 4 GB block on `test` still in the file: one
   `str_replace` in a multi-replacement call had reported success while skipping its second pair, and
   the result read as a clean edit in a diff. The verification then *appeared* to pass — `test`
   reported `-Xmx512m` — but only because a later `sed` probe had happened to neutralise the
   duplicate first. The build was correct by accident, and a single `grep -c` would have caught it.
   Reading the file after editing it, rather than reading the outcome of a later run, is the only
   check that distinguishes those two cases.

The shared lesson: a green test run is evidence about a run, not about the property. When a test
asserts something structural (an order, an invariant), it should assert it in a way that could not
pass by accident, and the suite is worth re-running — a cache makes it cheap, and a passing run is
the one place a flake hides.

## Scale measurements

The fertility window's cost is measured in
[PERFORMANCE.md § Measured: one complete fertility window, end to end](PERFORMANCE.md#measured-one-complete-fertility-window-end-to-end)
and recorded in [ADR-0043](adr/0043-fertility-v1-policy.md); the two harnesses that produce it are
`MeasureFertilityHazardTest` (the hazard sweep that chose the constant) and
`MeasureFertilityWindowCostTest` (one whole window at 10k, 100k and 1M, split into discovery, decision
and commit, against a world with no pairs and a world whose pairs are all ineligible).


**These are observations, not assertions.** There is no timing threshold, no JMH harness and no CI
timing budget, and adding one is not justified until there is a regression that a threshold
would actually catch. There *is* now a task — `performanceTest`, described in
[Correctness and measurement are different tasks](#correctness-and-measurement-are-different-tasks) —
but it exists to *re-run* the measurements and to enforce the correctness properties they assert, not
to fail on a number. Most figures below came from a throwaway `main` compiled against the already built `simulation`
classes and run from a scratch directory; the V1 relevance figure used a throwaway JUnit method
against the real NeoForge adapter. Those harnesses were deleted after use and their methods are
reproduced here so the numbers can be re-derived. Where a measurement is committed as a test instead,
it asserts the property it must and prints the rest, because a measurement whose method is a test in
the repository can be re-derived by anyone with one Gradle command. That set has grown well past the
first three it started with — kinship, temporal identity and the birth transaction — and
[the harness audit](#the-harnesses-assertions-audited) above is the current list of them and of what
each one establishes.

Environment for the 2026-09-25 run:

| | |
| --- | --- |
| CPU | Intel Core i5-10500H @ 2.50GHz, 6 cores / 12 threads |
| RAM | 15.8 GiB; JVM max heap 4,052 MiB |
| JDK | Eclipse Adoptium OpenJDK 25.0.4.1 |
| OS | Windows 11 (build 26200), x64 |
| Build | Gradle 9.2.1 |

### The daily population pass (retired in E4.3)

> **Historical.** This pass was retired by E4.3 ([ADR-0035](adr/0035-demographic-authority.md)); the
> numbers below are the recorded cost of the O(settlements) whole-world pass shape that
> `applySubsistenceDrift` still uses, kept rather than deleted.

A world of `n` settlements, bulk-loaded with `Settlements.restore` (the shape a real server load
takes), advanced 100 simulated days, settlements growing from 100 toward their capacity of 200. Best
of three runs:

| Settlements | ms per day | µs per settlement-day |
| --- | --- | --- |
| 12,500 | 1.84 | 0.15 |
| 25,000 | 4.09 | 0.16 |
| 50,000 | 8.98 | 0.18 |
| 100,000 | 28.43 | 0.28 |

Roughly linear in settlement count up to 50,000, with a visible superlinear tail at 100,000 that
tracks allocation pressure rather than the comparison itself: the pass rebuilds two immutable
snapshots and allocates one new `Settlement` per changed settlement per day. A full simulated year
(365 days) over 50,000 growing settlements is 1.5 s, or about 4 ms per day.

**At equilibrium the same pass is roughly 3–4× cheaper** — 7.85 ms/day at 100,000 settlements
versus 28.43 ms/day growing — because at capacity nothing is replaced, so no new records are
allocated and the candidate snapshots are discarded. The pass is still O(n); it just stops paying
for the copying it does not need. That difference is a direct consequence of the
`changed |= updated != settlement` guard in the now-retired `Settlements.applyDailyPopulationStep()`, and it is the
reason an at-capacity settlement is asserted to be the *same object* rather than merely an equal one.

### Per-Minecraft-tick cost

23,998 ticks from tick 0 cross no day boundary, so the daily subsystem the measurement registered —
the then-live `population` one, retired in E4.3 — is never dispatched:

| Settlements | Total for 23,998 ticks | ms per tick |
| --- | --- | --- |
| 50,000 | 0.65 ms | 0.000027 |
| 100,000 | 1.05 ms | 0.000044 |

Settlement count contributes nothing measurable: 24,000 ticks of a 100,000-settlement world cost
about a millisecond in total. This is the scale measurement of the "state is not a system"
invariant in [ADR-0004](adr/0004-settlements.md) — at 100,000 settlements it still holds.

### V1 player-interest relevance scan

The V1 server poll has two deliberately separate costs. This measurement covers its pure relevance
component: for every logical person, compare the settlement anchor with every immutable online-player
snapshot. It includes the dimension check, both squared-distance thresholds and the returned
`Relevance` value. It does **not** include settlement lookup, loaded-entity lookup, chunk/heightmap
readiness, entity creation/discard or disk flushing; those remain bounded physical work rather than
being hidden in this number.

A throwaway JUnit method was compiled against the real `PersonInterest` and run in the NeoForge test
worker on 2026-09-25. It used 1,000, 10,000 and 100,000 creation-ordered anchors, one or 16
same-dimension player snapshots, 20 untimed warm-up scans and the best of 11 timed scans. Every
anchor was deliberately outside both thresholds so every player comparison was evaluated. The test
worker used JDK 25, Gradle 9.2.1 and `-Xmx512m` on the environment above.

| People | Players | Best relevance scan |
| ---: | ---: | ---: |
| 1,000 | 1 | 0.178 ms |
| 1,000 | 16 | 0.245 ms |
| 10,000 | 1 | 0.380 ms |
| 10,000 | 16 | 0.766 ms |
| 100,000 | 1 | 1.909 ms |
| 100,000 | 16 | 6.688 ms |

This confirms the intended access pattern and its scale: one once-per-second O(players × people)
comparison pass, not a per-Minecraft-tick scan. It also gives the future index decision a concrete
trigger. A chunk-bucket/quadtree-style index would be justified if this measured server-thread pass
(or a second feature issuing the same repeated near-player query) becomes a demonstrated tick-budget
problem. The current 100,000-person/16-player result is small enough on this machine that adding an
index now would be speculative.

### Founding one settlement at a time is quadratic — a finding, not a gate

`Settlements.create` is copy-on-write, so founding `n` settlements one at a time is O(n²). Measured:

| Settlements | Total | ms each | settlements/s |
| --- | --- | --- | --- |
| 2,000 | 101 ms | 0.051 | 19,800 |
| 4,000 | 365 ms | 0.091 | 10,970 |
| 8,000 | 1,271 ms | 0.159 | 6,290 |
| 16,000 | 5,542 ms | 0.346 | 2,890 |

Doubling the count roughly quadruples the time. Extrapolating, 50,000 would take around a minute and
100,000 several minutes. **This does not affect a running server**, which loads a world in one bulk
`restore` and thereafter only adds settlements as players found them one at a time — a few thousand
over a world's life, where the whole sequence costs a few seconds in total. It is recorded because
it is the one place where settlement count could become visible, and because a future system that
founds settlements in bulk (a migration, a generator, an event-driven founding rule) would hit it.

The obvious fix, if it is ever needed, is a bulk operation on `Settlements` that builds the two
snapshots once — the same shape as the existing daily pass — rather than a per-create optimisation.
That is a decision for whoever first needs it, not a speculative change now.

### The coarse drift pass

The second subsystem's cost, measured the same way. A world of `n` settlements advanced 50 drift
boundaries (12,000,000 ticks, 500 in-game days), with and without `SubsistenceDriftSubsystem`
registered. Best of three:

| Settlements | Without drift | With drift | Extra cost |
| --- | --- | --- | --- |
| 50,000 | 1,988 ms | 3,340 ms | +68% |
| 100,000 | 6,793 ms | 9,151 ms | +35% |

**A measurement trap worth recording.** The first version of this comparison showed drift costing
2.4×, which was wrong. It started every settlement at its capacity, so the (then-live) daily population pass
computed its snapshots and discarded them (`changed == false`), while a drifting world left
equilibrium and made the daily pass do real work. The comparison was measuring "population at
equilibrium" against "population not at equilibrium", not drift. Starting both cases below capacity
— so both do the same daily work — gives the figures above, which are consistent with one extra
O(n) pass every 240,000 ticks. The lesson is the one this document already records about green runs:
a benchmark that is not controlled measures the wrong thing, and it will report a confident number
either way.

The honest summary: drift roughly a third more CPU at 50k–100k settlements, paid once every ten
in-game days, on top of a daily pass that already runs. It is linear in settlement count like every
other coarse pass here, and it is not a per-tick cost at all.

### The construction pass, and the projection's real cost

The third subsystem and the second half of the building projection, measured 2026-09-25 by one
throwaway JUnit method against the core. Worlds were built in one bulk `Buildings.restore` — the
shape a server load takes — because asking 10,000 buildings for their projections one at a time
would have spent the whole measurement in the collection's copy-on-write. Every measured state was
built as records directly, and each case was warmed before timing.

| Buildings | Unfinished pass | Idle pass (all finished) |
| ---: | ---: | ---: |
| 1,000 | 0.170 ms | 0.076 ms |
| 10,000 | 2.704 ms | 0.824 ms |
| 100,000 | 27.597 ms | 9.404 ms |

Both linear, and the idle pass about a third of the unfinished one because a finished building is
not replaced at all. Ticking a world with a city in it for a whole in-game hour — one construction
pass among 1,000 ticks — costs 0.44 ms, 5.79 ms and 23.99 ms at 1,000, 10,000 and 100,000
buildings, or 0.00044, 0.0058 and 0.024 ms per Minecraft tick. A hundred thousand buildings under
construction cost 24 µs per tick; there is no bottleneck to optimise.

The projection measurement is the one that found something. The work is identical in every row — one
building, seventeen cells, six cycles from an empty site to a finished one — and only the number of
*other* buildings in the world changes:

| Buildings in the world | Total for that one building | Per `applyWork` call |
| ---: | ---: | ---: |
| 1,000 | 1.45 ms | 0.24 ms |
| 10,000 | 14.58 ms | 2.43 ms |
| 100,000 | 127.69 ms | 21.28 ms |

`Buildings.applyWork` rebuilds the collection's index on every call, so one building's cycle is
charged for every building in the world. As an adapter poll — every building projecting, eight cells
each, once per second — that is 188 ms at 1,000 buildings and 15.2 **seconds** at 10,000, against
0.8 ms and 2.3 ms for the same poll when nothing is written. This predates the construction slice
and was not fixed by it: the fix is a batched apply rebuilding both collections once per cycle,
which belongs to the projection's contract, and the scale that makes it bite is a shape no feature
in this project reaches. Recorded in [PERFORMANCE.md](PERFORMANCE.md) so the next person to write a
city generator knows the number, and left alone on purpose.

**That fix has since landed** ([ADR-0013](adr/0013-batched-projection-apply.md)), and the same poll
was measured again: 11.5 seconds became 11.5 ms at ten thousand buildings, with per-building cost
flat in the world's size. The batch has its own tests, both core and in-game, in the invariant table
above; the figures stay here as they were recorded, with the new ones beside them in
[PERFORMANCE.md](PERFORMANCE.md).

### The household collection: a lookup, a load and a scan

Measured 2026-09-25 with a throwaway harness (deleted afterwards, like the others), at 1,000, 10,000
and 100,000 households. The question was what a household costs to find, to load and to change, and
the answer has one deliberate limitation in it — the reverse relations are derived by scanning:

| Households | `restore` (load) | `find` by id | `householdOf(person)` | one member/home mutation |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 1.04 ms | 0.022 µs | 39 µs | 0.42 ms |
| 10,000 | 3.52 ms | 0.008 µs | 104 µs | 1.93 ms |
| 100,000 | 16.01 ms | 0.016 µs | 1.37 ms | 46.3 ms |

Lookup by id is constant and the load path is linear, which is what a hash map and one pass give. The
mutation column is linear in the world because the collection is copy-on-write, exactly as
settlements and people are, and the scan column is linear because `householdOf` walks the households
rather than consulting a second copy of the relation. Neither is a bottleneck on any path that
exists — 1.4 ms is the worst case in a hundred-thousand-household world, on a question no subsystem
asks — and both are recorded rather than assumed, because a derived relation is only honest if its
cost is written down.

Creating households one at a time is O(n²) for the same reason founding settlements is: **204 ms for
1,000 and 8,050 ms for 10,000**, which puts 100,000 at roughly ten minutes and out of reach of a
harness that has to finish. This is recorded, not fixed: current operations create one household per
command, so the shape is not reachable at those sizes, and the fix for a future bulk rule is the one
already written down for bulk founding — an operation that builds both snapshots once. Full figures
and the reasoning are in [PERFORMANCE.md](PERFORMANCE.md#measured-households-are-a-lookup-a-load-and-a-scan).

### The kinship links: one field, one derived index, one validation pass

Measured 2026-09-25 by the committed `MeasureKinshipCostTest` (run with `--info`), at 1,000, 10,000
and 100,000 people, in a chain-shaped population where every person names the previous one as a
parent and every odd id is married to the next even id:

| People | `restore` + validation | `parentsOf` per call | reverse `spouseOf` per call | ancestry check at depth `min(n, 10,000)` |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 6.493 ms | 105.3 ns | 127.0 ns | 1,000 deep: 1.689 ms (rejected) |
| 10,000 | 15.907 ms | 41.5 ns | 21.7 ns | 10,000 deep: 4.984 ms (rejected) |
| 100,000 | 45.501 ms | 5.4 ns | 2.5 ns | 10,000 deep: 2.705 ms (rejected) |

**This measurement found a real bottleneck, and it is the one place in the slice where it changed
the design.** The first implementation stored the spouse link once — that part was never in doubt —
and answered the other endpoint by scanning the creation-ordered people. That scan measured
**4,600 ns at 1,000 people, 40,448 ns at 10,000 and 1,881,149 ns (1.88 ms) at 100,000**, and an
affordable answer on both endpoints is the whole point of a symmetric relation. `Persons` now keeps
a derived map from the upper id to the lower id, rebuilt by `restore` from the canonical field and
never persisted. The same harness re-measured it at 113.7 ns, 19.5 ns and 6.7 ns before being
reshaped into its committed form. The before figures, the intermediate ones and the reasoning are
all in [PERFORMANCE.md](PERFORMANCE.md#measured-kinship-is-a-lookup-a-derived-index-and-one-validation-pass)
and [ADR-0015](adr/0015-kinship.md); nothing was overwritten.

**What was deliberately not changed.** `childrenOf` still scans creation order, exactly like the
household reverse lookups: no subsystem asks it, and no measurement put it on a hot path. Parent
lookup was never slow — it is a field read. And the load column is dominated by allocation and JIT
(the same path measured 141 ms, 111 ms and 45.5 ms across three runs of code that differs only in
how the reverse direction is answered), so it is recorded as "tens of milliseconds at a hundred
thousand people", not as a precise regression.

### The temporal field: a stored tick and a free clock

Measured 2026-09-25 with the committed `MeasureTemporalCostTest` (run with `--info`), at 1,000,
10,000 and 100,000 people, all with a known birth, plus 4,000 ticks of the real tick loop with no
subsystem registered so that any per-person work would be the only thing in it:

| People | `restore` | document validation | `lifetimeAt` per call | 4,000 ticks | per tick |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 10.692 ms | 14.238 ms | 359.8 ns | 1.143 ms | 285.8 ns |
| 10,000 | 36.160 ms | 31.794 ms | 38.8 ns | 0.471 ms | 117.6 ns |
| 100,000 | 184.455 ms | 336.008 ms | 81.7 ns | 0.167 ms | 41.7 ns |

**This is the measurement that says aging needs no subsystem, and the harness asserts the same
thing rather than only timing it.** Advancing a hundred thousand people through four thousand ticks
costs 0.167 ms in total, and afterwards every single person is the *same object*: a person becomes
older because the clock moved, and nothing visited them. The per-tick figures fall down the table
because the JIT warms up as the rows run, not because a bigger world is faster; the property the
numbers support is that the cost does not follow the population at all. The query is a hash-map
lookup plus one comparison and one subtraction, so it is flat in the world's size.

The document-validation column is deliberately not this feature's cost, and the honest reading is
worth writing down: validating a hundred-thousand-person document costs 336 ms because it re-checks
the whole person graph the kinship slice introduced, not because of the birth comparison (one per
person). It happens once per save and once per load at a scale no operation can reach, so nothing
was changed for it; full figures and that argument are in
[PERFORMANCE.md](PERFORMANCE.md#measured-temporal-identity-is-one-subtraction).

**The measurement lesson repeats itself.** The earlier projection figure was a poll in which every
building was finished, so it never paid for writing a cell and reported 0.012 µs per building. That
was true and it was the wrong shape to generalise from, exactly as the first drift comparison was
wrong about what it held constant. A measurement of the *look* is not a measurement of the *work*.

### One birth transaction: the parts, the whole, and the world it writes

Measured 2026-09-25 with the committed `MeasureBirthCostTest` (run with `--info`), at 1,000, 10,000
and 100,000 people, with households grouped in tens and one founding fact in history. **The table
below is the first, single-shot version of the harness and is kept as the baseline.** The parts were
each measured on freshly restored state, because the collections are copy-on-write and a second
mutation on the same collection would pay for copying the first; the whole transaction and the
save/reload shape were measured on genuinely fresh worlds.

| People | person `create` | one `assignParent` | one `addMember` | history append | **whole birth** | document validation | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.741 ms | 1.731 ms | 0.487 ms | 14.4 µs | **1.381 ms** | 2.086 ms | 1.684 ms |
| 10,000 | 1.295 ms | 3.084 ms | 1.324 ms | 5.2 µs | **7.376 ms** | 8.885 ms | 8.351 ms |
| 100,000 | 12.682 ms | 18.120 ms | 5.305 ms | 9.0 µs | **54.205 ms** | 27.516 ms | 52.933 ms |

The shape is the one already recorded for founding a settlement and creating a household: each
mutation copies its collection, so one birth is O(people + households), and the history append is
constant-time noise. The harness asserts what it measured — the newborn exists with the operation's
tick as its birth time, both parents, the household membership, and a `person_born` fact as the
second fact — because a harness that measured a refused transaction would be worse than none.

**The birth path's first version carried three person-side rebuilds, and the harness found it.**
`birthPerson` composed four operations — `create`, one `assignParent` per parent, `addMember` — and
because every mutation of `Persons` rebuilds its immutable index and creation-ordered list, the
person side copied a hundred-thousand-entry map and list **three times** per birth. The focused fix
constructs the newborn's record once, already carrying both parents, and rebuilds the collection
once; the composition is still measured in the same run so the before numbers stay re-derivable. The
harness was also reworked to take the best of five warmed rounds per figure and to report the
allocation delta of each path, which is what makes the two-protocol comparison honest.

| People | person commit (`createBorn`) | composed person path (create + 2 assignments) | household commit | history append | **whole birth** | refusal |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.193 ms | 1.037 ms | 0.143 ms | 0.21 µs | **0.226 ms** | 35.0 µs |
| 10,000 | 0.625 ms | 3.813 ms | 0.454 ms | 0.15 µs | **1.091 ms** | 36.7 µs |
| 100,000 | 7.181 ms | 24.069 ms | 2.362 ms | 0.08 µs | **8.667 ms** | 42.9 µs |

**The person side is 3.35× faster and allocates 2.94× less at 100,000 people — 24.07 ms and
37.28 MiB became 7.18 ms and 12.68 MiB — and the whole birth measures 8.67 ms and 13.84 MiB.** The
remaining cost is exactly the one copy per collection the immutable design requires; removing it
would mean mutable canonical collections or a different layout, which is a decision no feature has
earned. Nothing about the result changed: an equivalence test beside the birth tests asserts that the
focused path produces the same canonical people, households and history lists, the same final person
and the same next allocated id as the composed operations, and the refusal path still consumes no
identity.

### One logical death: one person commit and one fact

Measured 2026-09-25 with the committed `MeasureLogicalDeathCostTest` (run with `--info`), at 1,000,
10,000 and 100,000 people, with one founding fact in history and no households at all — a logical
death needs none. Every figure is the best of five warmed rounds on freshly restored state, and the
harness asserts what it measured: one accepted death, one fact at the current tick, a repeated
request refused with no append, and the developer-created people keeping an unknown birth time.

| People | person commit (`markDead`) | **whole logical death** | repeated request | history append | person commit allocated | whole death allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.396 ms | **0.553 ms** | 1.9 µs | 0.18 µs | 0.12 MiB | 0.12 MiB |
| 10,000 | 2.261 ms | **1.361 ms** | 3.1 µs | 0.08 µs | 1.16 MiB | 1.16 MiB |
| 100,000 | 8.892 ms | **7.928 ms** | 5.6 µs | 0.06 µs | 12.30 MiB | 12.30 MiB |

The shape is the one already recorded for every mutation of `Persons`: the person commit is one
copy-on-write rebuild of the immutable index and the creation-ordered list, the fact append is
constant-time, and the whole-death column is the two together. The refused repeat is a map lookup
plus one aliveness check and stays in the microseconds, so a second command on a dead person costs
essentially nothing. The whole-death column coming out *below* the person-commit column at 10,000
people is runtime noise — the harness measures the part on a restored `Persons` and the whole on a
fresh `WorldSimulation`, and both are single-digit-millisecond figures; the property is the shape,
not the third digit. Nothing was changed for it: one death is one deliberate operation, and the point
where a second person's death joins the same commit is the point a bulk operation would earn its own
measurement.

### One semantic location: a field read, a three-hop resolve

Measured 2026-09-26 with the committed `MeasureSemanticLocationCostTest` (run with `--info`), at
1,000, 10,000 and 100,000 people in one settlement, one household per ten people with one home
building each, ten percent of the people at their household's home and the rest at the settlement,
and 16 same-dimension players placed outside every threshold so each comparison is evaluated. The
per-operation figures are 100,000 repetitions, best of five warmed rounds. The `WorldView` handed to
the world throws from both methods, so a resolution that reached for game time or a chunk would have
failed the run rather than quietly cost a lookup.

| People | location read | `AT_HOME` → anchor | legacy interest scan | semantic interest scan | save + validate | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 32.9 ns | 75.6 ns | 0.192 ms | 0.310 ms | 1.732 ms / 0.34 MiB | 1.407 ms / 0.35 MiB |
| 10,000 | 4.6 ns | 23.1 ns | 1.793 ms | 2.096 ms | 7.299 ms / 3.20 MiB | 8.753 ms / 3.21 MiB |
| 100,000 | 32.1 ns | 22.8 ns | 5.744 ms | 5.753 ms | 37.246 ms / 31.85 MiB | 20.017 ms / 32.30 MiB |

Reading a location is a `Persons.find` plus a record accessor, so it cannot grow with population; the
32.1 ns at 100,000 against 4.6 ns at 10,000 is cache behaviour on a larger map, not a change of
complexity. Resolving a home is the household lookup, the optional building reference, the building
lookup and the projection-status guard — three map lookups over maps that already existed — which is
why it stays in the same tens-of-nanoseconds band at every size. The first two columns are
per-operation costs and the next two are whole passes over the population, so they are not comparable
with each other.

The scan columns are the same pass with the same comparison loop and differ only in where each
person's anchor comes from, which is the comparison that matters: at 100,000 people the semantic path
is indistinguishable from the legacy one (5.753 ms against 5.744 ms) because a 10% minority take
three extra lookups. They are *not* comparable with the V1 relevance table above, which excluded
settlement lookup by design; this harness's legacy column includes one `Settlements.find` and one
`Optional` per person, which is why its 10,000-person figure reads higher.

Save and restore stay proportional to population with the two location fields riding the person
record, and the new `checkPersonLocations` pass is one extra traversal inside the document validation
that was already there. No restore-without-locations baseline was measured, so no saving is claimed
for the field. The harness asserts what it measured: the home chain still resolves to the same
building anchor after a full abstract restore from the saved records, the restored member's location
is still `AT_HOME` with the same household id, and no resolution touched the world.

### One occupation: a field read, three linear scans

Measured 2026-09-26 with the committed `MeasureOccupationCostTest` (run with `--info`), at 1,000,
10,000 and 100,000 people in one settlement, one role in two and one workplace building and one
household per two people. The per-operation figure is 100,000 repetitions, the scans and
save/restore are the best of five warmed rounds, and the `WorldView` handed to the world throws from
both methods so a resolution that consulted the game clock or a chunk would have failed the run.

| People | occupation read | workers in settlement | workers by kind | workers at workplace | save + validate | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 90.7 ns | 0.277 ms | 0.270 ms | 0.462 ms | 2.222 ms / 0.40 MiB | 1.737 ms / 0.45 MiB |
| 10,000 | 82.1 ns | 0.519 ms | 0.417 ms | 0.380 ms | 17.902 ms / 3.82 MiB | 12.162 ms / 4.33 MiB |
| 100,000 | 96.5 ns | 3.480 ms | 3.023 ms | 3.259 ms | 33.852 ms / 37.71 MiB | 35.810 ms / 42.43 MiB |

The read is flat because it is one map lookup and two record accessors; repeated runs move the
1,000-person figure between roughly 13 ns and 112 ns without changing the shape, which is why the
band and not the digit is the claim. The three queries are one pass over the creation-ordered people
each, so they differ only in their filter and sit on top of each other. They answer an operator
command, never a tick, so the single-digit-millisecond whole-population scan at 100,000 people is not a
bottleneck and no settlement index or per-workplace reverse list is justified — the latter would
additionally need invalidation on every assignment, clear and death, which is the second source of
truth this design refuses to keep. The save column is not comparable with the semantic-location table
above, because this fixture carries a building and a household per two people and that one carried
none; no delta is claimed between them.

### A daily routine: two boundaries a day, and a cohort commit

Measured 2026-09-26 with the committed `MeasureWorkRoutineCostTest` (run with `--info`), at 1,000,
10,000 and 100,000 people, one complete workplace building, households of four with their own homes,
and every person employed: half `AT_WORK` and half `AT_HOME`, so a scan sees both kinds of location.
Each round builds its own world outside the timer, because a pass mutates the population.

| People | transition pass | no-transition scan | no-transition, memo warm | work anchor, each | transition allocation |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2.373 ms | 824.0 us | 2.9 us | 166.5 us | 0.38 MiB |
| 10,000 | 3.670 ms | 744.0 us | 7.5 us | 2.353 ms | 2.47 MiB |
| 100,000 | 29.755 ms | 6.112 ms | 11.1 us | 1.935 ms | 25.94 MiB |

The number that matters is the one that is absent: the subsystem's interval is 8,000 ticks, so a pass
runs three times per 24,000-tick day and the other 23,997 ticks call nothing at any population. The
`memo warm` column is the day-rollover pass, where the phase has not changed and the memo returns
before the scan — about eleven microseconds. The 1,000-person transition figure exceeds the 10,000
one because it is the first round JIT sees; the band, not the ordering, is the result.

**The batch commit is measured, not assumed.** Moving the same half-cohort one person at a time
through the ordinary single-record path costs 34.249 ms at 1,000 people and 3,040.037 ms at 10,000,
against 422.2 us and 1.910 ms for the batched commit: 81.1x and 1,592.1x. At 100,000 people the
per-person path is tens of billions of element copies and is deliberately not measured. That is the
measurement that earned the one new commit shape in the model, and the full figures are in
[PERFORMANCE.md](PERFORMANCE.md).

The same harness caught a **pre-existing** quadratic: `Households.householdOf` scanned every
household's member list, and the routine is the first thing to call it per person per boundary. The
first run against a fixture with two 50,000-member households took 7,066 ms for a 100,000-person
pass; with the membership lookup it is 29.755 ms. The harness asserts what it measures — that a pass
moves the whole population, that an anchor resolves for every worker, and that the batch moved
exactly the cohort it was given.

### A daily harvest: two quadratics, and the batch that removed one

Measured 2026-09-26 with the committed `MeasureFoodProductionCostTest` (run with `--info`), at
1,000, 10,000 and 100,000 settlements of ten people each — ten thousand to a million people, every
third a laborer. Records are restored rather than created through the API.

| Settlements | people | derive labor | derive + formula | batched pass | naive pass | speedup |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 10,000 | 793.5 us | 851.8 us | 4.290 ms | 76.982 ms | 18x |
| 10,000 | 100,000 | 1.695 ms | 1.989 ms | 13.346 ms | 6.4 s | 476x |
| 100,000 | 1,000,000 | 19.545 ms | 21.180 ms | 307.305 ms | not measured | n/a |

The naive column is the pass as it would have been written without the batch commit: one
`creditResource` per settlement. It allocates 113 MiB at 1,000 settlements and **10.6 GiB** at 10,000,
and at 100,000 it did not finish inside a ten-minute budget — which is a finding, not a measurement,
so it is reported as not measured the same way the work routine harness reports its per-person path
at the same size.

The batched column is what the subsystem does, and its 307 ms at 100,000 settlements is the reason
`Settlements.creditResources` exists. The harness asserts both implementations produced the same
total, so the comparison is like-for-like and the speedup is a real one rather than a difference in
what was computed.

**What the second quadratic would have been.** `Persons.workersOfKind` scans every person per call, so
the obvious way to count labor is one full population scan per settlement. The `derive labor` column is
the alternative: one walk of the people, bucketing living laborers by settlement, 19.5 ms for a million
people. No per-settlement index was added, because a walk that costs tens of milliseconds once a day
is not a measured bottleneck and an index would be generalized infrastructure for it.

**This is a different shape from Task 22's measurement, and the difference is the argument for
batching.** The 34-second 10k accounting sweep there was a rare sweep through the single-operation
path — the shape a world-sweeping *command* would take, and it stands as historical evidence. A
harvest runs **every simulated day**, so the same quadratic is a permanent tax rather than a rare
cost. A 6.4-second pass at 10,000 settlements would be paid 10,000 times per simulated day.

### A resource ledger: a field read, and a mutation that copies the world

Measured 2026-09-26 with the committed `MeasureResourceLedgerCostTest` (run with `--info`), at
1,000, 10,000 and 100,000 settlements, half carrying a two-kind ledger and half empty, restored with
one bulk `Settlements.restore`. Timber is credited before food in the fixture so the file's own
order is the reverse of the declaration order.

| Settlements | one lookup | per lookup | one credit | one debit | one credit allocates |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 455.6 us | 456 ns | 608.0 us | 558.0 us | 0.92 MiB |
| 10,000 | 687.5 us | 69 ns | 4.370 ms | 2.726 ms | 8.50 MiB |
| 100,000 | 3.938 ms | 39 ns | 24.031 ms | 26.033 ms | 86.16 MiB |

The 86.16 MiB is the finding: one credit at 100,000 settlements allocates about 860 bytes per
settlement, which is the settlement record plus its index entry plus the new list. That is
`Settlements.commit` rebuilding both immutable snapshots, the copy-on-write shape every
single-record change in this model already has — `Persons` pays it for every placement and every
death — so the ledger inherited a cost rather than adding one. The ledger's own arithmetic is a
`Math.addExact` and a two-entry map.

**Persistence is free, and that is worth measuring.** The delta between restoring settlements with an
empty ledger and settlements with a two-kind ledger is 0 B, −199 B and +85 B per settlement at the
three sizes. The negative figure is the measurement's own noise, not a saving; the honest reading is
that a two-long map on a record that already exists does not register next to a bulk copy of 100,000
records.

**The shape is reported, not fixed.** A whole-world accounting pass — credit and debit every
settlement, the plausible many-settlement pass for a slice with no production — costs 355.9 ms at
1,000 settlements and 34,046.6 ms at 10,000. Per-settlement cost grows tenfold between those, which
is O(n²), and the extrapolated 100,000-settlement pass is about 35 minutes (labelled as an
extrapolation in the harness, because measuring it would be a 35-minute test).

It is not fixed because nothing in this slice sweeps settlements: a credit is one request against one
place, and 24 ms for a single one at 100,000 settlements is a command an operator waits for. The fix
for a sweep is the pattern `applySubsistenceDrift` already uses — rebuild
the snapshots once for the whole pass — and it will be written when a workload needs it. The harness
asserts what it measures: that a lookup is a read, that a credit applies exactly once, that a debit
removes exactly the amount asked, and that a credit/debit pass leaves every settlement holding what it
held.

### A daily meal: one linear walk, one batch, and a shortage that is not a failure

Measured 2026-09-26 with the committed `MeasureHouseholdConsumptionCostTest` (run with `--info`), at
1,000, 10,000 and 100,000 settlements, each holding two households of two people — small households
spread across settlements rather than one pathological membership shape, so 8,000 to 800,000 people
and 2,000 to 200,000 households. Records are restored rather than created through the API.

| Settlements | people | households | derive demand | aggregate | batched pass | naive pass | speedup |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 8,000 | 2,000 | 1.176 ms | 1.342 ms | 4.605 ms | 85.691 ms | 19x |
| 10,000 | 80,000 | 20,000 | 4.289 ms | 4.739 ms | 15.373 ms | 6.5 s | 421x |
| 100,000 | 800,000 | 200,000 | 17.434 ms | 21.818 ms | 378.091 ms | not measured | n/a |

The `derive demand` column is the whole walk of the world's households, consulting each member's
current liveness: 3.6x then 4.1x for each 10x, which is linear. That column is the answer to the
obvious quadratic — deriving demand by asking each settlement to find its own households and count
their members is O(settlements x households) and is easy to write by accident, because nothing on a
`Settlement` record points at its households. No per-settlement household index was added, because a
17 ms walk once a day for 200,000 households is not a measured bottleneck and the index would be
infrastructure for a diagnostic.

The naive column is the pass as it would have been written without the batch: one `debitResource` per
settlement, each rebuilding both immutable snapshots. It allocates 115 MiB at 1,000 settlements and
**10.6 GiB** at 10,000, and at 100,000 it did not finish inside a ten-minute budget — reported as not
measured, the same way the harvest harness reports the same shape at the same size.

The batched column is what the subsystem does, and it is the second real caller of the commit shape
`applyDailyPopulationStep` (retired in E4.3) earned. `Settlements.applyResourceChanges` was generalized to take any
change — increasing or decreasing — rather than a second batch architecture written beside it. The
harness asserts both implementations leave identical ledgers, so the speedup is a real one rather
than a difference in what was computed.

**The 100,000 figure is 25x for a 10x increase, and that is the garbage collector.** 754 MiB of
allocation puts the pass against the collector rather than into arithmetic; the arithmetic is the
21.8 ms `aggregate` column. The pass went from unusable to comfortably sub-second, which is the whole
result, and it is the same conclusion the harvest reached with the same mechanism.

### A daily allocation: a linear walk, a settlement-local sort, and no index

Measured 2026-09-26 with the committed `MeasureHouseholdFoodAllocationCostTest` (run with `--info`),
at 1,000, 10,000 and 100,000 settlements of two households of two **living** people — 2,000 to 200,000
households and 4,000 to 400,000 people. The store is deliberately **scarce** (3 against a demand of 4
per settlement) so the largest-remainder ranking genuinely runs; the abundant case skips it entirely.
The household and person records are shuffled before restore, so their ids do not follow the
iteration order and an order-dependent result could not pass by accident.

| Settlements | households | derive demand | allocate | batch | total | consumed | ns/household |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 0.197 ms | 0.454 ms | 9.013 ms | 9.664 ms | 3,000 | 226 ns |
| 10,000 | 20,000 | 6.857 ms | 5.926 ms | 33.343 ms | 46.126 ms | 30,000 | 296 ns |
| 100,000 | 200,000 | 91.853 ms | 73.531 ms | 86.328 ms | 251.712 ms | 300,000 | 367 ns |

`consumed` is `3 x settlements`, asserted rather than assumed, so every settlement spent exactly its
whole store and no food was lost or invented. The allocation is linear in the world's households —
13x then 12x for 10x — and the batch remains the dominant phase, as it was for the harvest and the
meal before it.

**`derive demand` is higher here than in the consumption section, and the fixture is why.** That
harness restored its person records in creation order; this one deliberately shuffles them, so
`Persons.find` walks a hash index with scattered buckets and loses the locality the ordered fixture
had. Both figures stand — one realistic, one pessimistic — and neither replaces the other.

**The ranking question the brief asks, answered by measurement rather than assumption.** The
interesting axis is households *per settlement*, not households in the world, because the ranking is
settlement-local. Holding the world at 200,000 households and growing a settlement from 2 to 128
households:

| households/settlement | settlements | allocate with ranking | ns/household |
| ---: | ---: | ---: | ---: |
| 2 | 100,000 | 66.824 ms | 334 ns |
| 8 | 25,000 | 38.809 ms | 194 ns |
| 32 | 6,250 | 39.777 ms | 198 ns |
| 128 | 1,562 | 46.855 ms | 234 ns |

A factor of **1.2, not 64**. The logarithmic factor is visible and it is not worth a data structure,
so **no ration index, cache, partial selection or counting sort was added** — that is the finding,
and the brief asked for it to be measured before optimizing. The 2-household row being the *most*
expensive per household is the opposite of a sort problem: it is the per-settlement fixed cost
amortized over two households.

The harness asserts the correctness half of the "uncontested settlements skip the sort" claim (every
household fulfilled, nothing short) and **does not assert a timing comparison**. A threshold on
wall-clock time turns a slow machine into a red build and stops meaning anything, which is the gap
this file already records.

### The food-security write, and the household batch it earned (2026-09-26)

`MeasureFoodSecurityCostTest`, same harness shape: two living members per household, two households
per settlement, a demand of four per settlement against a store of three, so the streak rule takes
its incrementing branch. Household and person records are shuffled before restore.

| settlements | households | derive demand | build results | streak arithmetic | batched commit | allocation | naive commit | naive allocation | speedup | total |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 2.488 ms | 3.775 ms | 0.843 ms | 20.655 ms | 2.51 MiB | 749.708 ms | 1,063.45 MiB | 36x | 27.761 ms |
| 10,000 | 20,000 | 6.188 ms | 4.882 ms | 0.925 ms | 60.582 ms | 21.42 MiB | 95,232.483 ms | 102,003.01 MiB | 1571x | 72.577 ms |
| 100,000 | 200,000 | 90.452 ms | 60.075 ms | 1.443 ms | 666.471 ms | 213.51 MiB | not measured | not measured | not measured | 818.441 ms |

The harness asserts that the result count equals the household count at every scale — a result is
written for **every** household, fed or not — and a second test drives the fixture and checks that the
streaks advanced, so the timing above is a timing of real work rather than of a no-op. It asserts
**no timing threshold**, for the reason above.

**The batch is earned a second time, and harder.** The naive path is the same copy-on-write quadratic
`Settlements` already pays for, now in a second collection: one full `Households` rebuild — ordered
list *and* membership index — per household, for every household in the world on every day. At 10,000
households that is **95.2 s and 99 GiB** against the batch's **60.6 ms and 21.4 MiB**, a factor of
**1571** and two orders of magnitude of memory rather than one. The 100,000 naive figure is
extrapolated and labelled, because the naive path does not fit a test run's heap or patience at that
size; the batched figure at 100,000 **is** measured.

**The streak rule is not a hot path, and the measurement says so.** `streak arithmetic` is 1.4 ms at
200,000 households, about 7 ns each, and the same figure at 1,000 and 100,000 because it is arithmetic
on a record with three fields. Recorded so nobody later proposes a smarter streak.

**The episode's arithmetic, re-measured beside it.** The same harness, after the household gained a
cumulative shortage episode. Two new columns, and the table above is left as recorded: its `streak
arithmetic` column is the same loop, so the pair is a like-for-like before-and-after.

| settlements | households | first-day arithmetic | accumulating arithmetic | the episode's share | batched commit | whole pass |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 0.240 ms | 0.339 ms | 0.099 ms | 22.768 ms | 32.462 ms |
| 10,000 | 20,000 | 0.968 ms | 1.277 ms | 0.309 ms | 58.520 ms | 107.118 ms |
| 100,000 | 200,000 | 3.338 ms | 6.525 ms | 3.187 ms | 449.150 ms | 1,218.644 ms |

`first-day arithmetic` starts an episode; `accumulating arithmetic` adds to one that is already
five days old. **Neither loop is timed on its first walk.** Measured in the order written, the first
came out about five times slower than the second — and swapping the two loops swapped the numbers
with them. That is the result list's cache, not the arithmetic: at 200,000 households it is several
megabytes, and whichever loop walks it first pays for it. A harness that reported the unwarmed
difference would have measured the cache, so both loops are walked once untimed before either is
timed, and the two figures are then stable and repeatable across runs (a second run gave 0.240 /
0.339, 0.968 / 1.277 and 3.640 / 7.261 ms).

**What the harness does not assert.** It asserts no timing threshold, for the reason above, and it
does not assert that the episode is cheap — a measurement is not a correctness property. What it
asserts is that the arithmetic actually ran: after a first commit every short household holds a
one-day episode equal to its own last day, and after a second commit every household still short
holds **twice** it. Without that, a timing of a branch that never executed would look like a good
result.

**Differencing the two commits would not have been a measurement**, and the harness deliberately does
not report that difference: the first commit into a fresh `Households` pays for its growth, the
first-touch of both snapshots and its own garbage, and a second commit into a warm one does not. The
second commit is still printed as the whole accumulating write, and came out faster than the first at
100,000 (412 ms against 500 ms on one run, 615 ms against 449 ms on another) — which says only that
warm is cheaper than cold.

**The four harnesses share one JVM, and the heap was raised rather than the workload shrunk.** This is
the fourth harness to build a 200,000-household fixture, they all run in the same worker, and with
the default heap the suite ran out mid-run — reporting a dead test executor rather than a test that
failed, which is a much harder thing to diagnose. Established by measurement rather than assumed: the
suite passes clean at the previous checkpoint, fails with this harness and the default heap, and
passes with `maxHeapSize = '4g'` set on the test task. The harness additionally scopes its read-only
world so only one fixture of a size is reachable at a time. A larger heap cannot make a wrong
assertion pass.

## What is not tested yet

Stated so that the gaps are visible rather than assumed. The invariant table above separates "not
tested" from "not testable yet"; this section is the former.

- no automated GameTest for chunk unloading or restart while a projection entity is loaded; the
  person death GameTest covers actual death, while dematerialization, chunk unload and restart are
  split between focused core tests and dedicated-server verification;
- no recurring scale measurement. The figures above are dated observations; the committed cost
  harnesses can be re-run on demand with `./gradlew performanceTest` and do enforce the correctness
  properties they assert, but there is no timing threshold, so a regression in the daily, drift or
  work-routine pass would not be caught automatically. That is an accepted gap until a change makes
  it matter, and
  the candidates are recorded in [research/large-scale-simulation.md](research/large-scale-simulation.md);
- no automated test that an arbitrary settlement-to-world relationship is correct. Semantic
  location uses the person's settlement or home-building anchor only for interest and surface
  resolution; population and logical location do not consult terrain, and `WorldPosition` is not an
  extent or building footprint;
- no test that history stays chronological under *concurrent* appends, because there is one thread
  and no concurrency to test;
- nothing checks the file's growth as history accumulates, because there is not yet enough history
  for the growth to mean anything;
- no test that founding stays affordable at large counts, because founding is currently O(n²) by
  design and the cost is measured and recorded in [PERFORMANCE.md](PERFORMANCE.md) rather than
  defended. A bulk-founding feature would need both;
- no test for household membership *removal*, because there is no operation that removes a member —
  the slice deliberately does not decide what happens to a household, its other members or its home
  when someone leaves. When something needs that transition, it needs the decision first and the test
  second, and the note is here so it is not discovered as an omission;
- no test for a whole-world resource sweep through the **single-operation** path, because both
  world-wide resource passes the model has — the daily harvest and the daily meal — use the batched
  commit. The per-record path is quadratic and that is measured and recorded for each of them
  ([PERFORMANCE.md](PERFORMANCE.md)); a future world-sweeping command would inherit the same shape,
  which is why the measurements are kept rather than deleted;
- no test for *removing or replacing* a kinship relation, because there is no such operation either:
  no divorce, no widowhood transition, no parent removal. The refusal to add a second spouse is
  tested; the transition from a spouse to an ex-spouse is not decided, and is deliberately deferred
  with the rest of the relationship lifecycle ([ADR-0015](adr/0015-kinship.md));
- no test for *what kills a person*, because nothing does: a logical death is one deliberate
  operation and no cadence, age, lifespan, health or cause reaches it. When a mortality rule exists,
  the rule owns the decision and the operation it calls already has its invariants here
  ([ADR-0018](adr/0018-logical-death.md));
- no test for *what grows a population*, because nothing does: a birth is one deliberate
  transaction, and pregnancy, conception, fertility, who may have children and when, age stages and
  infant mortality are not modelled. The operation itself — its refusals, its atomicity, its fact and
  its persistence — is tested (`BirthTest`, `SimulationDataCodecTest`, `SimulationCommandsTest`); the
  rules that would call it on their own do not exist yet
  ([ADR-0017](adr/0017-birth-transaction.md));
- no test for *what a shortage does*, because nothing does. A settlement can now end a day at zero
  food, the model can say **which households** went without and by how much, and each household can
  additionally **remember** its last allocation and how long it has been short — and then there is
  no health effect and no effect on population, birth or death to test. The accounting is tested at
  every level — the affordable debit, the refusal to go negative, the exact remainder, the
  proportional division, its tie-break and its determinism, the diagnostic naming each household's
  share, the recorded pair and streak, its increments and resets, its round trip and its refusals —
  and what follows from the streak is a modelling decision about people that has not been made
  ([ADR-0024](adr/0024-household-consumption.md),
  [ADR-0025](adr/0025-household-food-allocation.md),
  [ADR-0026](adr/0026-household-food-security.md));
- no test for *who gets a household*, because nothing creates one except an operator. A living person
  in no household demands no food at all, so a settlement's demand is a lower bound; the exclusion
  and the command's admission of it are tested, and household formation is not decided
  ([ADR-0024](adr/0024-household-consumption.md)). It is also the one open question about the
  allocation: a world with one enormous household would pay for the per-settlement ranking, and the
  model cannot currently produce such a world;
- no test for *which household wins a tie*, as a separate case, because there is nothing to win: the
  tie-break is on `HouseholdId` and is asserted through the allocations it produces rather than
  through the ranking itself, which is a private detail of one method
  ([ADR-0025](adr/0025-household-food-allocation.md));
- no test for *correcting a recorded classification*, because nothing repairs one. A fertility birth
  states its newborn's classification from the newborn stream's own draw and a cohort states one
  directly, so there **is** now a distribution to test and a compatibility predicate to test, and
  `FertilityV1Test` asserts both. What does not exist is repair: the field is immutable by decision, so
  a wrong value in a file stays wrong until a slice with a caller decides what repair means. What is
  tested besides that is that the value is stored, stated, carried, round-tripped, refused when
  malformed, never inferred, and never read as a claim about a person's capability
  ([ADR-0040](adr/0040-reproductive-identity.md), [0043](adr/0043-fertility-v1-policy.md));
- no test for *a name a rule invents*, because no rule invents one. Fertility is the first rule that
  creates a person, and it creates one with `Optional.empty()`: the honest unknown
  [ADR-0041](adr/0041-name-and-identity-label-semantics.md) decided is now load-bearing in production
  rather than only in a fixture, and `FertilityV1Test` asserts the newborn stays unnamed through commit,
  reload and a 30-year run. Still untested, because unauthorized, are cultural naming — any source of
  names, rules for them, or who may give one — and any command that would supply one. What *is* tested
  is every property the decision rests on — a name is a label, `PersonId` is the identity, names are not
  unique, nothing addresses a person by one, no transition revises one, and history carries it only
  inside the snapshot (`PersonNameSemanticsTest`), and the absent case in the core and the codec
  (`OptionalPersonNameTest`, `PersonNameRepresentationShapeTest`);

