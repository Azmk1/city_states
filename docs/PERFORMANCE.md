# Performance

What has actually been measured on this project, what has not, and the rule that keeps the
distinction from eroding.

**Nothing in this document is a performance target.** There is no benchmark task, no JMH harness
and no CI timing threshold, and there will not be one until there is a regression a threshold would
actually catch. The measured numbers below are observations with a date and an environment, recorded
so the next change has something to compare against. They are not gates, and a slow machine is not a
failing build.

The full narrative of these measurements, including how two of them were initially wrong, is in
[TESTING.md](TESTING.md#scale-measurements). This page is the summary and the rule.

## The maturity rule

Performance work on this project happens in this order, and an optimisation that skips a step is not
adopted:

1. **Avoid unnecessary work.** The cheapest optimisation is not doing the thing. State is not a
   system; a settlement does not tick. Cadence is declared, so nothing is computed per tick just
   because it exists. This is where most of the wins have been, and it is the step that needs no
   measurement to justify.
2. **Choose appropriate fidelity and cadence.** A world of distant settlements does not need the
   same update rate as one the player is standing in. Deciding *how often* something runs, and how
   precisely, usually beats making it faster.
3. **Measure.** On this workload, on this machine, with the date and environment written down.
4. **Identify the bottleneck.** A measurement that does not say what was slow is not a measurement.
5. **Apply the smallest optimisation that addresses the measured evidence.** Not the largest one
   available, and not one that is merely well known.
6. **Measure again.** An optimisation without a before-and-after is a guess that shipped.

Step 2's "fidelity" is north star — the model currently has one fidelity for everything, which is
itself the cheapest design available ([MATERIALIZATION.md](MATERIALIZATION.md)).

## What these numbers are judged against

Every figure on this page is descriptive until something is asked of it, and Roadmap I now declares what
is asked ([ADR-0035](adr/0035-demographic-authority.md), [ROADMAP.md §9a](ROADMAP.md#9a-the-target-scale-contract)):

| | |
| --- | --- |
| Capacity target | **1,000,000 persistent identities** in one world, living and dead together, in a world shaped like the identity fixture (≈0.84 non-person records per identity) |
| Server-thread stall budget | **≤ 50 ms** of server-thread work per flush, and **≤ 1%** (600 ms) of the 60 s autosave interval for a whole save's server-thread share — the two triggers [ADR-0031](adr/0031-persistence-scale.md) already named |
| Physical embodiment target | **none.** Zero embodied humans is a correct, complete world |

Measured at the capacity target in two recorded runs, the flush costs **4.47 ms and 5.40 ms** (capture
plus handoff) against a 50 ms budget, and one promotion 1.03 ms and 994 µs. That is the **prepared**
path: a flush with nothing fresh prepared takes the synchronous fallback instead, which is a different
operating mode at ≈ 11–12 s ([PERSISTENCE.md](PERSISTENCE.md#the-two-operating-modes-and-only-one-of-them-is-the-target)),
and no claim here is about a synchronous full-file save inside 50 ms. The contract claims no figure on
weaker hardware and no million simultaneously physical humans.

## The environment these numbers came from

Stated so a future comparison is meaningful, and because a number without its environment is not
evidence.

| | |
| --- | --- |
| CPU | Intel Core i5-10500H @ 2.50GHz, 6 cores / 12 threads |
| RAM | 15.8 GiB; JVM max heap 4,052 MiB |
| JDK | Eclipse Adoptium OpenJDK 25.0.4.1 |
| OS | Windows 11 (build 26200), x64 |
| Build | Gradle 9.2.1 |

The simulation figures below were measured 2026-09-25 on a pure-core world loaded with a single
bulk `Settlements.restore` (the shape a real server load takes), best of three or five runs. Their
throwaway `main` was compiled against the built core and run from a scratch directory. The V1
interest figure later in this page used a throwaway JUnit method against the real NeoForge adapter
with a 512 MiB test-worker heap, but no running world. The newest harnesses — kinship, temporal
identity, the birth transaction, the logical death, the semantic location, the occupation, the work
routine, the resource ledger, food production, household consumption, household allocation,
food security, settlement food stress, demographic coverage and identity scale — are
committed as tests (`MeasureKinshipCostTest`, `MeasureTemporalCostTest`, `MeasureBirthCostTest`,
`MeasureLogicalDeathCostTest`, `MeasureSemanticLocationCostTest`, `MeasureOccupationCostTest`,
`MeasureWorkRoutineCostTest`, `MeasureResourceLedgerCostTest`,
`MeasureFoodProductionCostTest`, `MeasureHouseholdConsumptionCostTest`,
`MeasureHouseholdFoodAllocationCostTest`, `MeasureFoodSecurityCostTest`,
`MeasureSettlementFoodStressCostTest`, `MeasureDemographicCoverageCostTest`,
`MeasureIdentityFootprintCostTest`, `MeasureIdentityPersistenceCostTest`,
`MeasureIdentityDailyCostTest`, `MeasureDirtyStateCostTest`,
`MeasureSnapshotCaptureCostTest`) that
assert the property they measure and print their figures through `--info`; the older throwaway methods
are reproduced in [TESTING.md](TESTING.md#scale-measurements) so their numbers can be re-derived. The
identity-scale harnesses share one fixture and one object census, `IdentityScaleFixture` and
`ReachableCensus`, and the heap-ceiling figures come from running that fixture's `main` under a chosen
`-Xmx`, which is a command rather than a test because it decides how a JVM is started.

**The persistence pipeline is measured in the adapter**, beside the codec, because a `Codec` cannot
live in the core: `MeasureSavePipelineCostTest`, `MeasureShardedSnapshotCostTest`,
`MeasurePreparedSaveCostTest` and `MeasurePreparedPersistenceCostTest` sit in
`neoforge/src/test/java/com/citystates/neoforge/persistence` with `SavePipelineFixture`,
`PreparedSaveWorker` (the Task 32 prototype of a background encoder, kept because the candidate
measurements were taken through it) and the older `MeasurePersonSaveSizeTest`. The last of those
measures the **production** service rather than a prototype, and reports capture, handoff, promotion
and fallback separately. They are ordinary unit tests, so they run on `build` at their committed
scale, which is deliberately small: the identity counts are a command line away, not a default, since
the whole point of the split is that an ordinary build does not carry a multi-gigabyte fixture. The
command is:

```bash
# the recorded runs: ten thousand, a hundred thousand and a million identities, on a 6 GB heap
./gradlew :neoforge:test --tests "*MeasurePreparedPersistenceCostTest*" \
    -I neoforge/build/tmp/save-scale.init.gradle \
    -Dcitystates.saveScale=10000,100000,1000000 --console=plain --info
```

## Running the harnesses

They are in their own source set, `simulation/src/performanceTest/java`, and have their own task:

```bash
./gradlew performanceTest                          # all twenty-two harnesses, ~5 min
./gradlew performanceTest --tests "*KinshipCost"  # one of them
./gradlew performanceTest --info                   # and read the printed figures
```

**`./gradlew build` does not run them.** That is the point of the split: these build
100,000-settlement and million-person fixtures, they need a 4 GB worker heap
(`maxHeapSize` on the task — with it removed they die with `OutOfMemoryError: Java heap space` at
Gradle's default 512 MB), and an ordinary build should not have to carry either. The correctness
suite in `src/test/java` runs on `build` at the default heap, and the Minecraft-reference boundary
check still runs on `check`.

**The adapter's pipeline harnesses take their scale from the command line**, and raise the test
worker's heap from an untracked init script rather than from the build:

```bash
# the committed run: ten thousand identities, the default heap, part of `build`
./gradlew :neoforge:test --tests "*MeasureSavePipelineCostTest*" --console=plain --info

# the recorded runs at a hundred thousand and a million
cat > neoforge/build/tmp/save-scale.init.gradle <<'EOF'
allprojects {
    tasks.withType(Test).configureEach {
        maxHeapSize = '6g'
        systemProperty 'citystates.saveScale', System.getProperty('citystates.saveScale') ?: ''
    }
}
EOF
./gradlew :neoforge:test --tests "*MeasureSavePipelineCostTest*" \
    -I neoforge/build/tmp/save-scale.init.gradle \
    -Dcitystates.saveScale=10000,100000,1000000 --console=plain --info
```

A scale that does not fit the heap is printed as unavailable rather than worked around, which is how
the ceilings in this page were taken.

A harness failure fails `performanceTest` and nothing else, which is deliberate: a timing figure
that moved is a reason to re-measure, not a reason to block someone else's commit. Several harnesses
assert real correctness properties as well as printing numbers, and those assertions *are* enforced —
the same run fails just as hard for a wrong answer as for a slow one.

**Every correctness invariant a harness asserts also has a small-form test on `build`**, so nothing
load-bearing left the ordinary build when the harnesses did. The full claim-by-claim mapping is in
[TESTING.md](TESTING.md#the-harnesses-assertions-audited); it was established by reading each
harness, not by assuming the symmetry between a harness and a test class of the same name.

## Measured: the daily population pass (retired in E4.3)

> **Historical, and deliberately not deleted or re-run.** The pass this section measures was retired by
> E4.3 ([ADR-0035](adr/0035-demographic-authority.md)): a settlement's population is a projection of its
> living identities and no cadence moves it. The numbers below stand as the recorded cost of the
> O(settlements) whole-world pass shape, which `applySubsistenceDrift` and the resource batches still
> use, and as the measurement that made the removed per-day work visible. Nothing re-measures it because
> nothing runs it.

A world of `n` settlements advanced 100 simulated days, growing from population 100 towards capacity
200.

| Settlements | ms per day | µs per settlement-day |
| --- | --- | --- |
| 12,500 | 1.84 | 0.15 |
| 25,000 | 4.09 | 0.16 |
| 50,000 | 8.98 | 0.18 |
| 100,000 | 28.43 | 0.28 |

Roughly linear to 50,000, with a superlinear tail at 100,000 tracking allocation pressure rather
than the comparison itself: the pass rebuilds two immutable snapshots and allocates one new
`Settlement` per changed settlement per day.

**At equilibrium the same pass is 3–4× cheaper** — 7.85 ms/day at 100,000 growing settlements
versus 28.43 ms/day — because at capacity nothing is replaced, so no records are allocated and the
candidate snapshots are discarded. That difference is a direct consequence of the
`changed |= updated != settlement` guard, and it is why an at-capacity settlement is asserted to be
the *same object* rather than merely an equal one.

## Measured: per-Minecraft-tick cost

23,998 ticks from tick 0 cross no day boundary, so the dispatch-free baseline is what this measures. It
was recorded with the one day-cadence subsystem that then existed registered — `PopulationSubsystem`,
retired in E4.3 ([ADR-0035](adr/0035-demographic-authority.md)) — so no dispatch happens inside the
window at all. The deployed set now dispatches on day and phase boundaries, which is charged to those
boundaries rather than to ticks, and this figure stays the cost of ticking with nothing due.

| Settlements | Total for 23,998 ticks | ms per tick |
| --- | --- | --- |
| 50,000 | 0.65 ms | 0.000027 |
| 100,000 | 1.05 ms | 0.000044 |

Settlement count contributes nothing measurable. This is the scale measurement of the
"state is not a system" invariant, and at 100,000 settlements it still holds: a quarter of a second
of wall clock for a full in-game day of ticking.

## Measured: V1 player-interest relevance scan

The once-per-second interest poll compares each person with each immutable online-player snapshot.
A throwaway JUnit method measured the real threshold component over deliberately far anchors, with
20 warm-ups and the best of 11 runs in a 512 MiB JDK 25 test worker. It included both distance
comparisons and the result allocation, but not Minecraft entity/chunk work:

| People | Players | Best scan | Cadence |
| ---: | ---: | ---: | ---: |
| 1,000 | 1 | 0.178 ms | 20 simulation ticks |
| 1,000 | 16 | 0.245 ms | 20 simulation ticks |
| 10,000 | 1 | 0.380 ms | 20 simulation ticks |
| 10,000 | 16 | 0.766 ms | 20 simulation ticks |
| 100,000 | 1 | 1.909 ms | 20 simulation ticks |
| 100,000 | 16 | 6.688 ms | 20 simulation ticks |

This is O(players × people) by design, not a hidden global world scan. At the largest synthetic
case it is 6.688 ms once per simulated second on the recorded machine, and no real bottleneck was
observed. A spatial index becomes justified when this server-thread query, or a second feature that
needs the same repeated “which people are near this player?” lookup, is measured against the tick
budget. It is not justified by population count alone.

## Measured: the coarse drift pass

A world advanced 50 drift boundaries (12,000,000 ticks, 500 in-game days), with and without
`SubsistenceDriftSubsystem` registered, starting both cases below capacity so both do the same daily
work.

| Settlements | Without drift | With drift | Extra cost |
| --- | --- | --- | --- |
| 50,000 | 1,988 ms | 3,340 ms | +68% |
| 100,000 | 6,793 ms | 9,151 ms | +35% |

Roughly a third more CPU, paid once every ten in-game days, on top of a daily pass that already
runs. Linear in settlement count like every other coarse pass here, and not a per-tick cost at all.

**This measurement was wrong the first time and the correction is the point.** The initial comparison
reported drift costing 2.4×, because it started every settlement at its capacity: the daily
population pass then computed its snapshots and discarded them, while the drifting world left
equilibrium and made the daily pass do real work. The harness was measuring "population at
equilibrium" against "population not at equilibrium", not drift. The numbers above control for it.

## Measured: founding is quadratic

`Settlements.create` is copy-on-write, so founding `n` settlements one at a time is O(n²).

| Settlements | Total | ms each | settlements/s |
| --- | --- | --- | --- |
| 2,000 | 101 ms | 0.051 | 19,800 |
| 4,000 | 365 ms | 0.091 | 10,970 |
| 8,000 | 1,271 ms | 0.159 | 6,290 |
| 16,000 | 5,542 ms | 0.346 | 2,890 |

Doubling the count roughly quadruples the time; 50,000 would take around a minute and 100,000
several minutes.

**This does not affect a running server**, which loads a world in one bulk `restore` and thereafter
adds settlements as players found them one at a time — a few thousand over a world's life, where the
whole sequence costs a few seconds. It is recorded because it is the one place where settlement
count could become visible, and because a future system that found settlements in bulk (a migration,
a generator, an event-driven founding rule) would hit it.

The obvious fix, if it is ever needed, is a bulk operation that builds the two snapshots once — the
same shape as the existing daily pass — rather than a per-create optimisation. That is a decision
for whoever first needs it.

## Measured: the building projection poll

Once every twenty ticks the adapter walks the world's buildings in creation order and, for each one
that is currently projecting, hands the model at most eight unconfirmed cells to examine. A
throwaway JUnit method measured the core's two halves over 10,000 buildings and 200 cycles on
2026-09-25 in the recorded environment: the busy pass, where every building had work left, and the
idle pass, where every building was finished.

| Pass over 10,000 buildings | Total for 200 cycles | Per once-per-second poll |
| --- | --- | --- |
| Every building in progress | 34.0 ms | 0.170 ms |
| Every building complete | 24.9 ms | 0.124 ms |

A completed building costs **0.012 µs**, which is the cost of looking at one record in a list and
finding it is not projecting. That is the whole point of the design: the poll's cost is proportional
to the buildings that still have work, not to the buildings that exist, so a world of finished
settlements costs what an empty one costs.

**No real bottleneck was found, and nothing was changed for it.** Two things are worth recording
about what this measurement does *not* cover. It is the core only: the adapter additionally does a
`Level.isLoaded` check and, for cells it decides to place, a `setBlock` per cell, and the numbers
above are a lower bound on the real poll. And the per-building work is bounded by construction — a
world with a million buildings would cost about 12 ms per poll at the measured 0.012 µs each, which
is the point at which "walk a list once a second" would deserve a second look, and not before. No
spatial index, worker pool or alternative data structure was added, because nothing measured
called for one.

**Corrected by a later measurement — the lookup half, not the apply half.** The table above measures
a poll in which every building is *finished*, so it never paid the cost of writing a cell. See
[the projection apply cost](#measured-the-projection-apply-cost-is-linear-in-the-world-not-the-building)
below: a poll in which every building still has eight cells to write is three orders of magnitude
more expensive, and it is that number, not the 0.012 µs, that describes the expensive shape. The
2026-09-25 figures above are left exactly as recorded.

## Measured: the construction pass

The hourly construction pass over a world of `n` buildings, measured 2026-09-25 in the recorded
environment by a throwaway JUnit method against the core, best of five runs, each world built in one
bulk `Buildings.restore` the way a server load builds it. An *unfinished* pass is the cost of the
first pass over a city that is still being built; an *idle* pass is the cost of every pass after
that, when there is nothing left to advance.

| Buildings | Unfinished pass | µs per building | Idle pass (all finished) | µs per building |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.170 ms | 0.170 | 0.076 ms | 0.076 |
| 10,000 | 2.704 ms | 0.270 | 0.824 ms | 0.082 |
| 100,000 | 27.597 ms | 0.276 | 9.404 ms | 0.094 |

Linear, and the idle pass is about a third of the unfinished one because a finished building is not
replaced at all — the pass returns without rebuilding either collection. That is the same
`changed == 0` property the now-retired daily population pass had, asserted there as object identity and
here as the absence of a replacement.

**The number that matters is the per-tick one.** One pass per 1,000 ticks, measured by ticking a
world with a city in it for a whole in-game hour:

| Buildings | One in-game hour of ticks | ms per Minecraft tick |
| ---: | ---: | ---: |
| 1,000 | 0.44 ms | 0.00044 |
| 10,000 | 5.79 ms | 0.0058 |
| 100,000 | 23.99 ms | 0.024 |

A world with a hundred thousand buildings under construction costs 24 µs per Minecraft tick. There
is no bottleneck here at any scale the project can reach, and nothing was changed to make it faster.

## Measured: the projection apply cost is linear in the world, not the building

A later measurement, 2026-09-25, same environment, same throwaway-harness rule. It looked for the
cost of physical catch-up, and found the one real bottleneck in the building projection — which
**predates the construction slice and was not introduced by it.**

The work is identical in all three rows below: one building, seventeen cells, six projection
cycles from an empty site to a finished one. Only the number of *other* buildings in the world
changes.

| Buildings in the world | Total for one building's catch-up | Per `applyWork` call |
| ---: | ---: | ---: |
| 1,000 | 1.45 ms | 0.24 ms |
| 10,000 | 14.58 ms | 2.43 ms |
| 100,000 | 127.69 ms | 21.28 ms |

Ten times the buildings is ten times the cost of a cycle for one of them, because
`Buildings.applyWork` rebuilds the collection's index (`byId` and the creation-ordered list) on
every call. A projection cycle for one building is therefore charged for every building in the
world. Expressed as the adapter's poll — every building projecting, eight cells each, once per
second — this is 188 ms for 1,000 buildings and **15.2 seconds for 10,000**, against 0.8 ms and
2.3 ms for the same poll when every building is finished and nothing is written.

That is a real bottleneck, found by measurement rather than by inspection, and it is **deliberately
not fixed here.** The fix is a batched apply that rebuilds both collections once per cycle, which
is a change to the projection slice's contract rather than to the construction slice's, and the
scale that makes it bite — ten thousand buildings all projecting in the same second — is a shape
this project has not reached and has no feature that would reach it. It is recorded so the next
person to add a city generator knows the number. What the construction gating does do is reduce
exposure to it: a building does not project at all until it is finished, so a city still being
built is not in the poll's expensive path.

The lesson generalises past buildings and is already written down in
[the maturity rule](#the-maturity-rule): a measurement of the *look* is not a measurement of the
*work*, and the earlier poll figure was confident and wrong about the shape it covered.

**Fixed later the same day.** The section above is kept exactly as it was recorded; what follows is
the measurement taken after the batched apply landed, and it supersedes the conclusion, not the
figures.

## Measured: one poll, one commit

`Buildings.applyWorkBatch` takes every building's observations for one cycle, decides each of them
with the same rule, and replaces both immutable snapshots **once**. `BuildingProjector.tick` now
gathers a whole poll and hands it over in one call, so the adapter's per-cycle cost follows the
buildings that have work rather than the buildings that exist. `Buildings.applyWork` and
`BuildingProjector.projectCycle` still exist, are still used for a single building, and are the same
decision — a batch of one. See [ADR-0013](adr/0013-batched-projection-apply.md).

2026-09-25, same environment as every row above, same throwaway-harness rule, same world shape:
every building projecting, a full budget of eight cells each, all of them reported empty, so every
building in every poll changes state and is committed. Before is the adapter's old loop, one
`applyWork` per building; after is one `applyWorkBatch` for the whole poll.

| Buildings in the world | One poll, before | One poll, after | Speedup | Before, per building | After, per building |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 0.80 µs | 0.75 µs | 1.1× | 0.80 µs | 0.75 µs |
| 100 | 1.22 ms | 0.088 ms | 13.8× | 12.2 µs | 0.88 µs |
| 1,000 | 103.9 ms | 0.87 ms | 119× | 104 µs | 0.87 µs |
| 10,000 | 11.50 s | 11.5 ms | 997× | 1.15 ms | 1.15 µs |
| 100,000 | ≈27 min (derived) | 180.5 ms | ≈9,000× (derived) | 16.5 ms | 1.81 µs |

Every row but the last is a direct measurement of a whole poll. The hundred-thousand row is
arithmetic — the measured cost of one building's apply at that size, times the number of buildings —
because a direct poll there would have taken the better part of half an hour; the per-apply basis
itself measured 16.5–26 ms across runs at that size, and the after figure is direct.

**The headline is the ten-thousand row, and it is not an estimate: one poll was 11.5 seconds and is
now 11.5 milliseconds.** A finished ten-thousand-building city is unchanged at about 0.5 ms.

### The cost is now the work, not the world

Per-building cost is flat in the world's size, which is the property the old shape could not have:
0.87 µs at a thousand, 1.15 µs at ten thousand, 1.81 µs at a hundred thousand. Those microseconds are
the eight observations of one building — a pending cell, an observation, a request and a step per
cycle — not the commit, which is one copy of the world amortised over every building in it.

The same measurement, counting allocation instead of time, by the JDK's per-thread counter:

| Buildings in the world | One poll, before | One poll, after | Ratio |
| ---: | ---: | ---: | ---: |
| 1 | 1.7 KB | 2.0 KB | 0.8× |
| 100 | 1.4 MB | 142 KB | 10× less |
| 1,000 | 126 MB | 1.4 MB | 89× less |
| 10,000 | 12.6 GB (derived) | 14.2 MB | 890× less |
| 100,000 | 1.26 TB (derived) | 141.6 MB | 8,900× less |

Per apply, the old shape allocated 14.4 KB in a hundred-building world and 1.26 MB in a ten-thousand
one: linear in the world, because it copied the lookup map and the creation-ordered list. The new
shape allocates about 1.4 KB per building whatever the world's size, because it copies the world
once and nothing else.

### What did not change

One building's whole catch-up — seventeen cells, six cycles — is the same either way: 1.01× at a
thousand buildings, 1.03× at ten thousand, where both paths are dominated by the same once-per-cycle
commit. At one building the batch is 1.1× *faster* (0.75 µs against 0.80 µs) and allocates 336 bytes
more, which is the request and the step, and nothing to act on.

The idle poll is also unchanged, as it must be: it is a filter over the world's buildings and no
apply at all.

| Buildings, all finished | Poll before | Poll after | After, per building |
| ---: | ---: | ---: | ---: |
| 1,000 | 0.096 ms | 0.100 ms | 0.100 µs |
| 10,000 | 0.49 ms | 0.33 ms | 0.033 µs |
| 100,000 | 2.21 ms | 2.35 ms | 0.024 µs |

The batch does have a cost the old loop did not, and it is worth recording where the boundary is:
handing it a request per building when none of them has anything to decide costs 5.6 ms at ten
thousand buildings and 20 ms at a hundred thousand, because it builds one request object per
building before finding out there is no work for any of them. That is not a defect and it is not the
adapter's shape — `BuildingProjector.tick` filters for projecting, finished buildings first and
submits only those — but it is the reason the filter is not optional, and it is the number to
remember for anyone who calls `applyWorkBatch` from somewhere new.

### What is left

The remaining per-poll cost at a hundred thousand *projecting* buildings is 1.8 µs and 1.4 KB per
building, and it is not the commit: it is eight cells' worth of temporary objects per building per
second — a pending cell and an observation each, plus the request and the step that carry them. That
is where a next lever would be, and it would be a change to the observation shape rather than to the
model. It is not worth pulling now: nothing in this project produces a hundred thousand buildings
that are all simultaneously projecting, and the poll for a hundred thousand *finished* ones is 2.4 ms.

## Measured: households are a lookup, a load and a scan

2026-09-25, same environment, same throwaway-harness rule (the third and last one, deleted like the
others). The question was what a household costs to find, to load and to change, because the model
derives every reverse relation instead of storing one — `Household` names its members and its home,
and "which household is this person in" and "who lives here" are linear scans by design. A derived
relation is only honest if its cost is written down.

The shapes: `lookup` is one `find(HouseholdId)` against a world loaded with `restore`, a million of
them per row; `householdOf` is a scan for a person in the **last** household of the world, the worst
case, a hundred of them; `restore` is the load path in bulk; `mutate` is a hundred member additions
and home assignments against a world built by `restore`, so the loop is not itself the quadratic
path; `addMember` is one addition in a world of that size.

| Households | `restore` | `lookup` per call | `householdOf` per call | `mutate` per call | `addMember` (one call) |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 1.04 ms | 0.022 µs | 39 µs | 0.42 ms | 0.06 ms |
| 10,000 | 3.52 ms | 0.008 µs | 104 µs | 1.93 ms | 0.63 ms |
| 100,000 | 16.01 ms | 0.016 µs | 1.37 ms | 46.3 ms | 26.39 ms |

Three things are worth taking from this table, and one of them is a limitation rather than a win.

**Lookup is a hash map and stays constant.** Eighteen nanoseconds at a hundred thousand
households, and the differences between the rows are smaller than the harness's own noise: a lookup
does not know how big the world is.

**The load path is linear and cheap.** A hundred thousand households restore in 16 ms, which is the
same one-pass shape as settlements, people and buildings.

**A mutation copies the world, and a derived scan reads it.** `addMember` in a hundred-thousand
household world is 26.4 ms because the collection is copy-on-write — and `householdOf` is 1.4 ms
because it walks up to every household. Both are linear in the world and independent of the
household, which is the deliberate shape of these collections rather than an oversight: one
canonical direction, no index to keep in step, no second copy of a relationship that can disagree
with the first.

### The bulk-create path is quadratic, and is not fixed here

Creating households one at a time is O(n²) for the same reason founding settlements one at a time is
([above](#measured-founding-is-quadratic)):

| Households | Total to create, with one member each | Per household |
| ---: | ---: | ---: |
| 1,000 | 204 ms | 204 µs |
| 10,000 | 8,050 ms | 805 µs |
| 100,000 | not attempted — the 10,000 row says it is roughly ten minutes | — |

Ten times the households is thirty-nine times the cost, and the per-household figure grows with the
world, which is the signature. **This is recorded, not fixed**, and the reason is which operations
exist: a household is created by an operator command and by whatever future rule gives a settlement
their households, one household per event and a handful per settlement — hundreds over a world's
life, where even the ten-thousand row's shape costs milliseconds in total. The fix, if a future
feature creates households in bulk, is the same one already written down for settlements: an
operation that builds both snapshots once, rather than a per-create optimisation. The same argument
covers member and home mutation, which have the identical shape and the identical answer.

What would change the conclusion is a feature that gives a settlement its starting households in one
pass — a founding rule, a generator, or a bulk allocation — and the number to compare against is
in the table above.

## Measured: kinship is a lookup, a derived index and one validation pass

2026-09-25, same environment, and the same throwaway-harness rule with one difference worth stating:
this harness is committed as `MeasureKinshipCostTest` — a test that asserts the one thing that must
stay true (a deep ancestry cycle is still refused) and prints the rest, read with `--info`. The
earlier benchmarks were deleted after use because a `main` under a scratch directory is not something
anyone can re-run; a measurement whose method is a test in the repository can be re-derived by
anyone with the same Gradle command, and it costs about a second. There is still no threshold, no
CI timing gate and no benchmark dependency.

**The first version was measured and one number was a real bottleneck.** A person's spouse is stored
once, on the lower-id endpoint, so the first implementation answered the upper endpoint by scanning
the creation-ordered people. At 100,000 people that is 1.88 ms per spouse lookup:

| People | `restore` (raw `Persons.restore`) | `parentsOf` per call | reverse `spouseOf` per call (scan) |
| ---: | ---: | ---: | ---: |
| 1,000 | 2.304 ms | 130.1 ns | 4,600.3 ns |
| 10,000 | 12.149 ms | 48.7 ns | 40,448.3 ns |
| 100,000 | 141.468 ms | 6.8 ns | **1,881,148.7 ns** |

**This measurement changed the design, and it is the one place in the slice where it did.**
`Persons` now keeps a derived map from the upper id to the lower id, rebuilt by `Persons.restore`
from the canonical field and never persisted ([ADR-0015](adr/0015-kinship.md)). The same harness
re-run after the change, with the canonical and reverse endpoints probed separately, measured
113.7 ns and 64.7 ns at 1,000 people, 19.5 ns and 19.1 ns at 10,000, and 6.7 ns and 3.5 ns at
100,000.

The harness was then reshaped for the committed form — the canonical probe was dropped (it is the
same field read), and `restore` now exercises the whole load-side shape, `Persons.restore` plus
`Households.restore` plus `WorldHistory.restore`, because that is what a server load does. Its final
figures:

| People | `restore` + validation | `parentsOf` per call | reverse `spouseOf` per call (indexed) | ancestry check, lineage of `min(n, 10,000)` |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 6.493 ms | 105.3 ns | 127.0 ns | 1,000 deep: 1.689 ms (rejected) |
| 10,000 | 15.907 ms | 41.5 ns | 21.7 ns | 10,000 deep: 4.984 ms (rejected) |
| 100,000 | 45.501 ms | 5.4 ns | 2.5 ns | 10,000 deep: 2.705 ms (rejected) |

The population shape is a chain (person `i` names `i-1` as a parent) with every odd id married to the
next even id, so lookup, index build and validation are all paid on the same data the measurement
reports.

**Read the lookup column, not the load column.** The per-call figures are flat in the world's size,
which is the property the indexed shape has and the scan did not: 127 ns at a thousand people versus
2.5 ns at a hundred thousand is the harness warming up, not the world getting faster. The `restore`
figure is dominated by allocation and JIT: the same load path measured 141 ms, 111 ms and 45.5 ms in
three runs of code that differs only in how the reverse direction is answered, so the honest claim is
"a hundred thousand people load and validate in tens of milliseconds", not any one of those numbers.

**What was deliberately not changed.** `childrenOf` still scans creation-ordered people, because no
operation consults it and no measurement put it on a hot path; the same is true of the household
reverse lookups. Nothing was added for parent lookup: it is a field read on a record the caller
already has. No graph index, closure cache or relationship framework was introduced, and the derived
spouse index is a cache over one persisted field built at load, not a second source of truth.

## Measured: temporal identity is one subtraction

2026-09-25, same environment and the same committed-harness rule as the kinship figures above:
`MeasureTemporalCostTest`, run with `--info`. The question was whether an age could be derived
cheaply enough that nobody would ever want to store one. The population is 1,000, 10,000 and 100,000
people, every one of them with a known birth at tick 1,000, a world at tick 2,000; `advanceTicks` is
4,000 ticks of the real tick loop with no subsystem registered at all, so any per-person work would
be the only thing in the measurement.

| People | `restore` | document validation | `lifetimeAt` per call | 4,000 ticks | per tick |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 10.692 ms | 14.238 ms | 359.8 ns | 1.143 ms | 285.8 ns |
| 10,000 | 36.160 ms | 31.794 ms | 38.8 ns | 0.471 ms | 117.6 ns |
| 100,000 | 184.455 ms | 336.008 ms | 81.7 ns | 0.167 ms | 41.7 ns |

A second run, 2026-09-27, on a differently loaded machine and after one deliberate fixture change:
the settlement the fixture's people name is now **restored with the world** rather than founded after
it, because the load reconciles a settlement against the identities that name it and refuses an
identity whose settlement is not there. It printed `restore` 5.830 / 17.392 / 74.986 ms, document
validation 3.558 / 16.213 / 172.130 ms, `lifetimeAt` 158.2 / 24.6 / 13.1 ns and per tick 224.9 /
28.5 / 35.8 ns. Every figure is faster than the run above and the conclusion is unchanged — the
per-tick cost still does not follow the population — so the earlier run is left as it was measured
rather than replaced by a faster machine.

**The number that matters is the last one, and it is the wrong way round on purpose.** Advancing
100,000 people through 4,000 ticks costs **0.167 ms in total** — about 42 ns per tick — and the
harness asserts the stronger property beside it: every person is the *same object* afterwards. The
per-tick figures fall as the rows run because the JIT warms up, not because a larger world is
faster; what the table shows is that the cost does not follow the population at all. If aging were a
sweep, this is the measurement that would have found it, and there is nothing to find: a person
becomes older because the clock moved.

**The query is a field read plus a subtraction.** Tens of nanoseconds per call, and it does not
grow with the world for the same reason `find` by id does not — the person is a hash-map lookup away
and the arithmetic is one comparison and one subtraction. Nothing was added for it: no cache, no
index, no stored duration, no primitive collections.

**2026-09-28 — the human reading of that duration changed nothing about the cost.** Roadmap II's A1
added `HumanTime`, which turns the elapsed ticks this section measures into completed days and
years ([ADR-0036](adr/0036-human-time.md)): the same lookup, one extra division per unit, and an
`Age` value validated by one more. No new measurement is recorded here and none is owed, for the
reason this section's own table gives — the property under test is that **time passing does no
per-person work**, and that property is unchanged, because an age is still derived from a clock that
has already moved rather than written by anything that moves it. The assertion that would fail if
this became a system is the existing one in `MeasureTemporalCostTest` and `HumanTimeTest`: every
person is still the *same object* after a birthday and a day boundary pass, and no historical fact
is appended. A benchmark of two integer divisions against a hash-map lookup would be noise presented
as evidence, so none was taken.

**The document-validation column is not this feature's cost, and it is worth being explicit about
that.** It measures `new SimulationData(...)` — the shape a save builds — which copies five lists and
re-validates the whole person graph (references, spouse claims, ancestry). At 100,000 people that is
336 ms, and it is dominated by the schema-12 graph validation the kinship slice already owned, not
by the birth check, which is one comparison per person. It is once per save and once per load, at a
scale no operation in this project can reach (a hundred thousand people would be a hundred thousand
creation commands), so nothing was changed for it. It is recorded because it is the largest single
pass on the save path, and the next person who needs the save path to be faster should start here.

## Measured: a birth is one transaction

2026-09-25, same environment and the same committed-harness rule as the figures above:
`MeasureBirthCostTest`, run with `--info`. The question was what one birth costs in a world that
already holds its people and households, and whether the transaction's five writes are one cost or
five. The population is 1,000, 10,000 and 100,000 people, households grouped in tens, one founding
fact in history; the parts are each measured on freshly restored state, because the collections are
copy-on-write and a second mutation would pay for copying the first.

| People | person `create` | one `assignParent` | one `addMember` | history append | **whole birth** | document validation | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.741 ms | 1.731 ms | 0.487 ms | 14.4 µs | **1.381 ms** | 2.086 ms | 1.684 ms |
| 10,000 | 1.295 ms | 3.084 ms | 1.324 ms | 5.2 µs | **7.376 ms** | 8.885 ms | 8.351 ms |
| 100,000 | 12.682 ms | 18.120 ms | 5.305 ms | 9.0 µs | **54.205 ms** | 27.516 ms | 52.933 ms |

**The parts are the costs already on record, and that is the finding.** Each of `Persons.create`,
`assignParent` and `Households.addMember` is a copy-on-write mutation of a collection, so it scales
with the world exactly as founding a settlement and creating a household do; the fact append is an
`ArrayList` add and stays flat at single-digit microseconds; the validation and restore columns are
the same document graph pass and hash-map rebuild the temporal and kinship measurements recorded.
A birth needs no performance model of its own beyond the identity allocation it shares with every
other person.

**The whole-transaction column is smaller than the sum of its parts at the small end, and that is
noise rather than a trick.** These are single-shot millisecond figures and the 1,000-person row runs
with the least warmed code; the harness prints the parts beside the whole so the comparison is
visible. The property the numbers support is the shape, not the third digit.

**Nothing was changed for it at the time.** Fifty-four milliseconds is the worst case in a
hundred-thousand-person world, a birth is one deliberate command or story beat, and the
second-use-case rule applies exactly as it did to founding and households: a feature that brings a
settlement's children into the world in one pass is the one that would need a bulk operation
([ADR-0017](adr/0017-birth-transaction.md)).

### The birth path's focused fix: one person rebuild instead of three

2026-09-25, later the same day, same environment; `MeasureBirthCostTest` reworked to take the best of
five warmed rounds on freshly restored state per figure. The table above is kept as the baseline,
measured single-shot on the earlier harness. The finding: the person side of the transaction rebuilt
the immutable index and creation-ordered list three times — once for `create`, once per
`assignParent` — and measured accordingly. The fix is a birth-specific commit on `Persons`: the
newborn's record is constructed once with both parents already present, and the collection is rebuilt
once. The reworked harness measures the composed path beside the focused one in the same run, so the
before figures stay re-derivable, and reports the allocation delta of each.

| People | person commit (`createBorn`) | composed person path (create + 2 assignments) | household commit | history append | **whole birth** | refusal |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.193 ms | 1.037 ms | 0.143 ms | 0.21 µs | **0.226 ms** | 35.0 µs |
| 10,000 | 0.625 ms | 3.813 ms | 0.454 ms | 0.15 µs | **1.091 ms** | 36.7 µs |
| 100,000 | 7.181 ms | 24.069 ms | 2.362 ms | 0.08 µs | **8.667 ms** | 42.9 µs |

| People | person commit allocated | composed person path allocated | whole birth allocated |
| ---: | ---: | ---: | ---: |
| 1,000 | 0.12 MiB | 0.36 MiB | 0.14 MiB |
| 10,000 | 1.19 MiB | 3.51 MiB | 1.31 MiB |
| 100,000 | 12.68 MiB | 37.28 MiB | 13.84 MiB |

**The person side is 3.35× faster and allocates 2.94× less at 100,000 people, and the arithmetic
explains why: three snapshot rebuilds became one.** Under this harness's own protocol the composed
person path (24.1 ms) plus the household commit (2.4 ms) is what one birth paid before, and the
whole birth now measures 8.7 ms. The historical single-shot figure from the baseline table is
54.2 ms at the same size; the two protocols differ — best of five warmed rounds against one unwarmed
run — so both are on record rather than one replacing the other. The refusal path is unchanged and
O(1): about 40 µs, dominated by constructing the exception, and it writes nothing.

**The remaining cost is exactly the one copy the immutable design requires, and it is reported
rather than engineered around.** A person commit copies the identity index and the creation-ordered
list once each; a household commit copies its collection once; together they are the 13.84 MiB and
8.7 ms above. Removing that would mean mutable canonical collections, a structure-of-arrays layout
or a persistent tree, none of which this project adopts without a feature that needs it. The
small-world case did not regress: the 1,000-person whole birth measures 0.226 ms against the
composed path's 1.037 ms plus a household commit.

**Validation was not weakened for the speed.** The parent-existence check moved into the
birth-specific commit and still runs before any mutation, so a refusal consumes no identity. The
ancestry walk it skips is unnecessary for a freshly allocated id — no stored parent edge can name an
identity that did not exist when the edge was written — and the record itself still refuses more
than two parents, a repeated parent and a self-parent. An equivalence test asserts that the focused
path produces exactly the canonical people, households and history lists, the final person and the
next allocated id that the composed operations produce
([TESTING.md](TESTING.md#one-birth-transaction-the-parts-the-whole-and-the-world-it-writes)).

## Measured: a logical death is one person commit, and one fact

2026-09-25, same environment and the same committed-harness rule as the figures above:
`MeasureLogicalDeathCostTest`, run with `--info`. The question was what one logical death costs in a
world that already holds its people, and whether the two authorities — the fenced physical one and
the one with nothing to fence — cost anything different at the model boundary. The population is
1,000, 10,000 and 100,000 people, one founding fact in history, no households at all because a
logical death needs none, and every figure is the best of five warmed rounds on freshly restored
state. The fenced path is unchanged and already measured by the birth and death tests; what is new is
that a death no longer needs an entity to happen.

| People | person commit (`markDead`) | **whole logical death** | repeated request | history append | person commit allocated | whole death allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 0.396 ms | **0.553 ms** | 1.9 µs | 0.18 µs | 0.12 MiB | 0.12 MiB |
| 10,000 | 2.261 ms | **1.361 ms** | 3.1 µs | 0.08 µs | 1.16 MiB | 1.16 MiB |
| 100,000 | 8.892 ms | **7.928 ms** | 5.6 µs | 0.06 µs | 12.30 MiB | 12.30 MiB |

**Death is one copy-on-write person commit plus one constant-time append, and the two death paths
share it.** `recordLogicalDeath` is `Persons.markDead(id)` — one `replace`, the same terminal
record the fenced path writes, including clearing the projection-active field when one was active —
followed by one history append. The allocation column is the person commit's alone at every size,
which is the append's contribution being invisible; the refused repeat is a map lookup and an
aliveness check, so the second command an operator types costs microseconds and writes nothing.

**Nothing was changed for it.** The one measured candidate is the copy-on-write rebuild every person
mutation pays; removing it would mean mutable canonical collections or a different layout, which is
the decision the birth slice already declined to make without a feature that needs it. A future
mortality system that kills many people in one pass would be the second use case that earns a bulk
operation — and it would be measured then, against these figures.

**2026-09-28: that second use case arrived, and it was measured against these figures.** A5.2 added
`commitDeathBatch`, which commits a whole window of deaths with **one** `Persons` rebuild and **one**
`applyLivingPopulationChanges`, and the same task run re-measured the one-at-a-time column for
comparison — see [a window of deaths is one rebuild of the people](#measured-a-window-of-deaths-is-one-rebuild-of-the-people).
The copy-on-write rebuild is still the cost, and it is still not something this era removes.

**The composition is asserted, not assumed.** The harness checks the identities it measured: one
accepted death, one `PersonDied` fact at the harness's tick, a repeated request refused with the fact
count unchanged, the person retained at the same size, no projection involved (epoch 0), and the
unknown-birth person still unknown. A timing harness that silently measured a refusal would be worse
than no harness.

**2026-09-28 — the demographic seam changed nothing about the cost.** It is recorded here because the
sentences above are what it was built on, and because a reader of them should know who owns the trigger
they name. The seam adds one list to a context, one drain at the end of a tick and a loop around the two
transactions measured above: with no rule registered and no proposal made, the drain returns an empty
list before it allocates, so a tick costs exactly what it cost before this slice, and a proposal that is
refused costs the canonical transaction's own pre-write checks and writes nothing. A window of *k*
committed transitions therefore costs *k* times the 8.7 ms birth or the 7.9 ms death, which is linear in
the window and linear in the world — so no batch primitive, no cohort list and no index was added, and
**the trigger for one is now recorded with an owner** rather than left as an expectation in a
measurement note: a rule whose cadence requires more than a few hundred transitions in one window earns
it, with a measurement of that run ([ADR-0038](adr/0038-demographic-seam.md)). No new figure was taken
here, because no new code runs; the property that matters — evaluating a rule writes nothing, and a
world with no rule is unchanged — is asserted in `DemographicSeamTest` rather than benchmarked.

## Measured: a fertility window, and what it costs

2026-09-28, this machine, the committed `MeasureFertilityCandidateCostTest` run with `--info`. The
question was A4's: how does a rule that is about a few percent of the population find those subjects, at
the era's target scale? **No policy is implemented** — this is a characterisation of the shapes a policy
would have to choose between, taken before one is written, and the record it belongs to is
[ADR-0039](adr/0039-fertility-v1.md).

The fixture is the committed realistic mixture — a fifth of the living in a canonical spouse pair, two
thirds with a known birth, three quarters of the living householded four to a household — with its known
births respread over 0–84 completed years so an age window selects something. The window used is 16–45
completed years, which is a harness parameter rather than a decision; **what is measured is what a pass
costs, and that does not depend on the numbers**. Every shape runs on a world restored through the real
load paths before the timer starts, and the best of three rounds is reported because none of them mutates.

**Two runs of the same harness are recorded, minutes apart on the same machine**, in the same convention
the cohort harness uses below, because the passes disagree by up to 2× on absolute time and because what is
being observed is the machine's throughput that minute. Each cell is *first run / second run*:

| identities | ordered person pass | + spacing aggregation | household-first (same-household pairs only) | decision (draws + proposals) |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 2.7 / 2.6 ms | 5.2 / 6.6 ms | 2.5 / 4.4 ms | 0.5 / 0.6 ms |
| 100,000 | 6.3 / 9.6 ms | 10.7 / 31.9 ms | 10.7 / 14.0 ms | 2.9 / 3.5 ms |
| 1,000,000 | **36.5 / 77.1 ms** | **58.7 / 71.1 ms** | 37.6 / 84.7 ms | 16.3 / 22.9 ms |

**The candidate fraction is small and the pass is what costs.** At a million identities the fixture holds
200,000 canonical pairs and the age window admits **25,002** of them — 2.5% of identities — so a rule's
real work is proportional to the population it walks rather than to the subjects it is about, and the
spacing aggregation's extra 10–30 ms and 9.3 MiB are the price of not asking `childrenOf` per candidate,
which scans every person and would make the window quadratic. The decision phase is measured separately
and follows the candidate count, not the population.

**Household-first is not cheaper, and this is the measurement that retires the index question.** Walking
households and looking each member up costs 37.6 / 84.7 ms at a million — never below the ordered pass, and
above it in the second run — while
finding only **8,334** pairs against the person pass's 25,002, because "the pair shares a household" is an
extra condition rather than a better traversal. So no index, no bucket and no cohort list is earned: the
ordered pass is the broader shape and is never the more expensive one. What makes an O(identities) pass
acceptable at all is
the cadence, not the traversal — 37–77 ms once every thirty days, beside a day boundary measured at
973–1,113 ms at the same scale **every day**; the worst reading here is still under a tenth of one day's
boundary, spent once a month.

## Measured: a window of births is hundreds, and one transaction at a time cannot carry it

**This section measured the problem. A4.5 built the fix, and the numbers below were taken twice: once
through the path that existed when this was first recorded, and once through the batched path that now
exists. Both columns are on record, and the one-at-a-time column is now the *baseline* rather than the
answer.** The one-at-a-time figures are unchanged from the original 2026-09-28 run and are kept exactly
as first measured.

2026-09-28, same environment, the committed `MeasureBirthWindowCostTest` run with `--info`. The original
question was whether the batch primitive ADR-0038 recorded a trigger for is earned; the answer was yes,
and [ADR-0042](adr/0042-batched-canonical-birth.md) is the slice that fired it. The harness now measures
the **same window twice on the same fixture** — once as one `commitDemographicTransitions` call, once as a
loop of `birthPerson` — and asserts both produce the same world. Best of three warmed rounds:

| identities | births in the window | one at a time | batched | speedup | allocated one at a time | batched | allocation ratio |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1 | 5.2 ms | 7.8 ms | 0.7× | 1.8 MiB | 1.8 MiB | 1.0× |
| 10,000 | 10 | 48.6 ms | 3.4 ms | 14.2× | 17.8 MiB | 1.8 MiB | 9.9× |
| 10,000 | 100 | 282.6 ms | 3.6 ms | 77.5× | 178.6 MiB | 2.0 MiB | 91.6× |
| 10,000 | 1,000 | 2,270.7 ms | 14.6 ms | 155.7× | 1,913.6 MiB | 3.6 MiB | 533.6× |
| 100,000 | 1 | 24.0 ms | 31.0 ms | 0.8× | 19.0 MiB | 19.0 MiB | 1.0× |
| 100,000 | 10 | 311.5 ms | 32.0 ms | 9.7× | 189.6 MiB | 19.0 MiB | 10.0× |
| 100,000 | 100 | 4,787.3 ms | 53.1 ms | 90.2× | 1,896.7 MiB | 19.1 MiB | 99.2× |
| 100,000 | 1,000 | 44,370.5 ms | 51.0 ms | 870.0× | 19,041.2 MiB | 20.7 MiB | 921.3× |
| 1,000,000 | 1 | 392.8 ms | 587.1 ms | 0.7× | 183.0 MiB | 183.0 MiB | 1.0× |
| 1,000,000 | 10 | 5,257.5 ms | 471.5 ms | 11.2× | 1,830.4 MiB | 183.1 MiB | 10.0× |
| 1,000,000 | 100 | 48,937.1 ms | 650.0 ms | 75.3× | 18,305.0 MiB | 183.2 MiB | 99.9× |

The earlier run of this harness, on the one-at-a-time path only, read as follows and is preserved
verbatim as the record of the problem:

| identities | births in the window | window | per birth | allocated | one cohort of *k* |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1 / 10 / 100 / 1,000 | 3.7 / 6.7, 33.7 / 46.2, 138.6 / 212.1, 1,219 / 1,413 ms | 1.4–6.7 ms | up to 1.9 GiB | 1.2–2.9 ms |
| 100,000 | 1 / 10 / 100 / 1,000 | 34.6 / 20.2, 582 / 299, 5,220 / 3,498, 28,997 / 31,612 ms | 20–58 ms | up to 19 GiB | 16–42 ms |
| 1,000,000 | 1 / 10 | 194 / 452, 3,095 / 3,612 ms | 194–452 ms | 183 MiB / 1.8 GiB | *not run* |

**Every birth rebuilt the world it landed in, so a window was a product and not a sum.** The per-birth
cost rose with the identity count because one canonical birth copied the person index, the
creation-ordered list and the household collection, and allocated 19 MiB per birth at a hundred thousand
identities. Nothing here contradicts the older single-birth figure of 8.7 ms: the two measure different
worlds, and both are on record.

**The arithmetic that decided the slice, and what it decided.** A million identities hold 25,002
eligible pairs. At one child per pair per four fertile years — a rate chosen to be order-of-magnitude
plausible, not measured — a thirty-day window produces ~500 births, which one at a time is ~150–225
seconds in one tick. That is what made the batch a **prerequisite** rather than an optimisation, and
A4.5 built it: the same window at a hundred thousand identities went from **44.4 seconds to 51
milliseconds**, and a hundred births at a million from **48.9 seconds to 650 milliseconds**.

**The allocation ratio is the structural claim, and the harness asserts it.** A world-sized snapshot
costs world-sized bytes, so a run that rebuilt *k* times would allocate about *k* times one rebuild. The
measured ratios are 9.9, 91.6, 533.6, 10.0, 99.2, 921.3 and 99.9 against *k* of 10, 100, 1,000, 10, 100,
1,000 and 100: **one rebuild per owning collection per window.** The harness fails below *k*/2, so a
refactor that returned to a per-child rebuild would break a measurement rather than pass silently. No
production counter was added for this — the allocation the harness already recorded is the seam, and a
telemetry field in `Persons` would have been production state existing only to watch a test.

**At k=1 the batch is very slightly slower** (0.7–0.8× at all three sizes) and is reported rather than
hidden. There is nothing to batch in a window of one, so both paths do the same work and the spread is
the harness's own run-to-run variance. It is the price of `birthPerson` delegating rather than holding
its own copy of the rules, and that price is worth paying for having one implementation.

**The remaining bottleneck, stated rather than hidden.** A batched window at a million identities costs
roughly half a second regardless of *k* — 587 ms, 472 ms and 650 ms at k=1, 10 and 100 — and allocates
183 MiB, because the single person and household rebuild is irreducible under the current immutable
snapshot design. **That is the number A4.6 has to design a fertility cadence around.** Roadmap I's 50 ms
persistence request budget is explicitly not the budget for a demographic transaction and is not
claimed here; what matters is that a window is a half-second of server thread at a million identities
rather than the minutes A4.1 projected.

See [ADR-0039](adr/0039-fertility-v1.md) point 10, which specified the batch and implemented nothing, and
[ADR-0042](adr/0042-batched-canonical-birth.md), which is the batch.

### Re-measured 2026-09-28, same machine, and the figures above stand

Running the same harness again for A4.6 gave a **faster** million-identity batch than the paragraph above
records for the same day. Nothing about the environment changed — same CPU, same 4 GiB heap, same
harness, same code — so this is machine state, and it is recorded here rather than substituted for
anything, because a measurement that gets overwritten when it disagrees with a later one is worth
nothing.

| 1M window | recorded above, A4.5 | re-measured for A4.6 | allocation, both |
| ---: | ---: | ---: | ---: |
| k = 1 | 587.1 ms | 229.6 ms | 183.0 MiB |
| k = 10 | 471.5 ms | 315.8 ms | 183.1 MiB |
| k = 100 | 650.0 ms | 212.3 ms | 183.2 MiB |

The **allocation** figures reproduce exactly and so does the ratio the harness asserts (1.0 / 10.0 /
99.9), because those are structural rather than temporal; the 100k k=1,000 speedup reproduces closely
too (834× against 870×). Only the wall-clock moved, and it moved in the direction that makes the
bottleneck *smaller*. The honest summary is **0.2–0.6 seconds at a million identities depending on the
day**, a stable 183 MiB either way, and no conclusion in either record turning on the difference.
[ADR-0043](adr/0043-fertility-v1-policy.md) takes its snapshot-rebuild decision on the current figure,
and says so.

## Measured: one complete fertility window, end to end

2026-09-28, same environment: `MeasureFertilityWindowCostTest`, best of three timed rounds after one
untimed warm-up, 4 GiB heap. A4.1 measured the discovery pass and A4.5 measured the commit; **neither
measured the thing the era now has**, which is a whole window — the population walk, the eligibility
judgements, the draws, the proposals and the one batched commit that lands them — at the capacity
target, with the real hazard.

The fixture is the committed `IdentityScaleFixture` aged and sexed the way a real population is: a
fifth of the people in a canonical pair, two thirds with a known birth, ages spread per settlement so a
pair's two members land within a year of each other. **Biological sex is what this harness adds**,
because the base fixture leaves it unset and a pair the model cannot describe biologically is not a
candidate — measuring without it would have measured a rule finding nothing.

| identities | pairs | eligible | births | discovery + decision | commit | **total window** | commit allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 2,000 | 84 | 4 | 2.2 ms | 2.9 ms | **5.1 ms** | 1.8 MiB |
| 100,000 | 20,000 | 834 | 32 | 7.0 ms | 43.7 ms | **50.7 ms** | 19.5 MiB |
| 1,000,000 | 200,000 | 8,334 | 398 | 69.3 ms | 196.0 ms | **265.3 ms** | 183.7 MiB |

**398 real children in one window at a million identities**, committed through the A4.5 batch in one
rebuild. The same 398 committed one at a time through `birthPerson` would be roughly two minutes on
this machine, which is the whole point ADR-0042 exists to record.

Discovery and decision are timed separately from the commit because they have different shapes — the
first two are linear in the population, the third is one immutable rebuild plus its per-child records —
and a single total would hide which one moved. And the two floors are what make the third row
readable, because a window in a world with nothing to decide, and a window that finds every pair and
refuses every one of them, cost very different amounts:

| identities | no canonical pairs at all | every pair found, none eligible | full window |
| ---: | ---: | ---: | ---: |
| 10,000 | 2.4 ms | 4.1 ms | 5.1 ms |
| 100,000 | 2.2 ms | 11.3 ms | 50.7 ms |
| 1,000,000 | 19.8 ms | 89.6 ms | 265.3 ms |

**The empty world's floor is the 19.8 ms**, and it is what most real worlds cost today: an identity
created by an operator command has no birth time, so it is never a candidate, and the long-lived
development world will run this rule every thirty days to decide nothing.

**The snapshot rebuild is acceptable debt, with a named trigger.** One window every 30 logical days is
one every **10 real hours** — 720,000 ticks, which is 36,000 real seconds at twenty ticks a second —
so 265.3 ms per window amortises to **0.0074 ms per real second** (7.4 µs/s) and 0.00037 ms per server
tick, and the worst case is a quarter of a second every ten hours. The
50 ms figure in this document is a *persistence request* budget and is not this one; conflating them
would either condemn a four-hundred-birth commit or quietly relax a number decided for something else.
The trigger that reopens the representation is recorded in
[ADR-0043](adr/0043-fertility-v1-policy.md): a demographic commit over 1 s at the target scale, or
**more than one non-empty demographic commit in a single 30-day window** — which is the shape that would
actually waste the rebuild, and which a future mortality rule proposing deaths alongside fertility
would create.

### The same window, measured three times on the same day

Re-running the identical harness later the same evening, twice more, on the same idle machine, with
nothing else changed:

| identities | run 1, 2026-09-28 | run 2, 2026-09-28 | run 3, 2026-09-28 | pairs | eligible | committed | commit allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 5.1 ms | 12.6 ms | 14.1 ms | 2,000 | 84 | 4 | 1.8 MiB |
| 100,000 | 50.7 ms | 65.5 ms | 54.0 ms | 20,000 | 834 | 32 | 19.5 MiB |
| 1,000,000 | 265.3 ms | 490.3 ms | 529.5 ms | 200,000 | 8,334 | 398 | 183.7 MiB |

**The counts and the allocations reproduce exactly on all three; the timings do not, and the spread is
1.3× to 2.8×.** Every structural figure — 8,334 eligible pairs, 398 committed children, 183.7 MiB of
commit allocation, and both floors' shape — is identical, so these are the same decision measured
three times and not three different worlds. The variance is the 1.2×–1.6× run-to-run spread this page
already records for mutating passes, at its wider end, and it is the same phenomenon as the A4.5
commit correction below: **a timed figure on this machine is a property of the day as much as of the
code.** The three runs also trend upward, which is what a machine getting busier looks like.

**No run is replaced, and the decision is taken on the slowest.** 529.5 ms still sits under the 1 s
trigger, and over 36,000 real seconds it amortises to **0.0147 ms per real second** and
0.00074 ms per server tick — so a million-identity world's demographic cadence is affordable at every
figure, and the conclusion does not depend on which one was recorded first. What a reader should carry
is the range: **a whole fertility window at the capacity target is 0.27–0.53 seconds on this
machine**, and a plan that assumes 0.27 s is planning with
the luckiest of three same-day measurements.

## Measured: a death costs what a person costs to rewrite

2026-09-28, same environment and the same committed-harness rule as the figures above:
`MeasureDeathVolumeCostTest`, production `recordLogicalDeath` on the identity-scale fixture, 80% of
identities living, no batching and no policy. **This is the A5.1 measurement that decided the next
slice**, and it is recorded here rather than in a research note because the mechanism it prices is the
same `Persons.replace` a birth reaches.

Candidate discovery first, because it is the half that decides whether an index is earned. The pass is
a walk of every identity reading liveness and completed age — it allocates nothing and builds no map:

| identities | living | pass | per 1,000 identities |
| ---: | ---: | ---: | ---: |
| 10,000 | 8,000 | 2.0 ms | 0.196 ms |
| 100,000 | 80,000 | 4.8 ms | 0.048 ms |
| 1,000,000 | 800,000 | **50.4 ms** | 0.050 ms |

**50 ms once per thirty logical days is not a hot path, and that is the measurement that answers the
indexing question with a no.** A persistent age index, life-stage bucket or cohort table would be a
second structure maintained on every birth and every death, forever, to save 50 ms that nobody pays
twice.

The commit is the other half, and it is the finding:

| identities | 1 death | 10 deaths | 100 deaths | 1,000 deaths |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 4.5 ms | 27.3 ms | 133 ms | 783 ms |
| 100,000 | 19.5 ms | 318 ms | 2,622 ms | **19,827 ms** |
| 1,000,000 | 150 ms | 1,997 ms | **19,074 ms** | **≈198,000 ms** |

**The per-death cost is flat in k** — 0.2 ms, 20 ms and 190 ms at the three sizes, with a single death
and a thousand costing the same each — so a window is *linear* in its deaths with a ruinous constant.
That is the same shape A4.1 found for births and the same lesson A4.5 answered: the constant is the
whole cost. The 1,000-death row at a million identities is derived from the measured per-death cost
rather than run, because it is three minutes of runtime to confirm a multiplication.

**Why the volume decides the roadmap.** A mortality policy does not occasionally kill one person:
[the whole-window figure above](#measured-one-complete-fertility-window-end-to-end) measured 398 births
per 30-day window at a million identities, so a world that size produces multi-death windows of this
order whether or not its births and deaths balance — Campaign A has established neither equilibrium nor
its absence, and the batch does not need it. At 190 ms a death, a hundred deaths in one window is a
**19-second stall on the server thread** and a thousand is over three minutes. Cadence does not rescue
it — a rarer window has the identical stall — and the amortised figure is not the number that matters
when the whole cost lands on one tick. **This is why ADR-0044 puts a batched canonical death commit
before any mortality policy**, and it is a volume argument rather than a threshold: a hundred deaths in
one window is already measured to be ruinous, so every policy that produces tens of deaths produces
hundreds.

**2026-09-28, re-measured on the same fixture in the same task run as the batch below:** the discovery
pass came out at 2.2 / 5.5 / **22.8 ms** at 10k / 100k / 1M, and at 2.2 / 8.6 / 32.9 ms on a third run,
against the 2.0 / 4.8 / 50.4 ms above. All three sets are kept rather than one replacing the other: a
fertility window already costs a quarter of a second to commit at this size, so twenty or fifty
milliseconds of read pass changes no decision here, and the earlier figure remains the one this
repository was decided on. What is *not* in doubt is the commit, which dominates by three orders of
magnitude.

## Measured: a window of deaths is one rebuild of the people

2026-09-28, the same harness extended rather than replaced: `MeasureDeathVolumeCostTest` now measures
the *same window twice on the same fixture* — once one death at a time through `recordLogicalDeath`,
once as a single `commitDeathBatch` — and asserts both leave the same world, so this is a
semantics-checked comparison rather than a timing comparison between two different things.

| identities | deaths | one at a time | batched | speedup |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1 / 10 / 100 / 1,000 | 2.4 / 26.9 / 177 / 2,029 ms | 1.0 / 1.0 / 0.8 / 2.9 ms | 2.4× / 26.9× / 221× / 700× |
| 100,000 | 1 / 10 / 100 / 1,000 | 20.8 / 270 / 2,950 / 22,113 ms | 29.1 / 15.3 / 23.8 / 23.9 ms | 0.7× / 17.6× / 124× / 925× |
| 1,000,000 | 1 / 10 / 100 / 500 / 1,000 | 153 / 2,453 / **23,718** ms / ≈237 s / ≈2,370 s (derived) | 168 / 143 / **174** / **368** / **213** ms | 0.9× / 17.2× / **136×** / 644× / ≈1,100× |

**The structural result is that a death window stopped costing one rebuild per death.** At a million
identities the batched figure is 143–368 ms whether the window holds ten deaths or a thousand, because
there is one `Persons` rebuild and one `applyLivingPopulationChanges` regardless of *k*; the old path
grew linearly with a constant of ~190 ms. **A single death is not faster and was not made faster** —
168 ms against 153 ms is a ~10% difference, inside this page's recorded run-to-run spread, and both are
the same one rebuild. Paying that to keep one implementation of a terminal transition is the right
trade; optimising the one-death path would mean duplicating the rule.

**The rows that look wrong are real and are the reason both columns are here.** At 10k and 100k the
batched *one*-death and *ten*-death windows measure below the *100*-death window, and at 1M the
*1,000*-death window is faster than the *500*-death one. Every one of those is a single rebuild plus
work proportional to *k* against a fixed ~150 ms copy, so at these ratios the fixture's own noise and
JIT state dominate the *k* term. The k = 500 row was not run at the two smaller sizes for the same
reason, and no row here is smoothed, dropped or re-tried for looking untidy.

**Three runs of the same harness on the same machine, kept side by side rather than the best one
quoted.** The table above is one run; this environment is a shared Windows host and its throughput
moves by a factor of two between runs, so the two figures that decide the slice were re-measured twice
more rather than settled for the first one that came out well:

| 1M identities | run 1 | run 2 | run 3 |
| --- | ---: | ---: | ---: |
| one at a time, 100 deaths | 23,718 ms | 31,357 ms | 29,536 ms |
| batched, 100 deaths | 174 ms | 563 ms | 235 ms |
| speedup | **136×** | 56× | 126× |
| one at a time, 1 death | 153 ms | 481 ms | 260 ms |
| batched, 1 death | 168 ms | 420 ms | 545 ms |
| discovery pass | 22.8 ms | 49.1 ms | 32.9 ms |

**What survives the spread and what does not.** The *structural* result is the same in all three: a
batched window costs one rebuild whatever *k* is, and the old path costs *k* of them — the batched
100-death figure is within 1.3–3.2× of the batched **one**-death figure in every run, while the
one-at-a-time figure is 100× its own. **The headline ratio is not stable** and should be read as
**roughly 60–140×** rather than as a single number; quoting 136× alone would have been a measurement of
the host, not of the mechanism.

**So the shape is checked with an instrument the host cannot move: allocated bytes.** The same
harness's structural test measures per-thread allocation for the same hundred deaths on a 100,000
identity world, and **asserts** `one-at-a-time / batched >= k/2` — the threshold A4.5 wrote for births,
and it skips rather than fails on a JVM with no allocation counter. Measured here:
**1,234.75 MiB against 12.40 MiB, a ratio of 99.6.** A hundred rebuilds of a hundred-thousand-person
index against one, which is what the mechanism says it should be, and a refactor back to per-death
`replace` cannot pass a ratio of 100 against a threshold of 50 on any machine. The timing tables above
are the ones that move between runs; this is the one that does not.

**What the next slice now has to calibrate inside**, at a million identities per 30-day window: a
discovery pass of 23–50 ms, and a commit of 143 ms for ten deaths, 174 ms for a hundred, 368 ms for
five hundred and 213 ms for a thousand. **None of those is a per-death cost** — they are all one
rebuild — so the question a mortality policy has to answer is *how many people a window kills*, not
what a death costs. The remaining bottleneck is the one this era has named twice already: the
per-window rebuild still copies the whole people index, which is why even a single death is ~150 ms
here. The batch removed the *k*, not the copy, and
[ADR-0043](adr/0043-fertility-v1-policy.md)'s trigger for reopening that representation is unchanged.

## Measured: a mortality window and what it costs

2026-09-28, a new harness: `MeasureMortalityWindowCostTest` runs the **production**
`MortalitySubsystem` over the production collections at 10k / 100k / 1M identities, and attributes a
window to its parts rather than reporting one number for it. The band mixture is 20% undated and 80%
dated spread across all six bands; **it is a fixture parameter, and the death counts below are a
consequence of the frozen hazards rather than a prediction about any population.**

**A window, phase by phase** (milliseconds, fastest of three runs; every figure is timed over a world
that already exists, because building a million identities costs more than running a window over them
and a figure that included construction would be a figure about the fixture).

| identities | scan | classify | draws | evaluate | A5.2 commit | whole tick | per identity | deaths |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1.2 | 2.1 | 4.2 | 1.4 | 3.6 | 5.9 | 0.59 µs | 17 |
| 100,000 | 4.1 | 13.6 | 15.3 | 15.2 | 28.8 | 35.0 | 0.35 µs | 158 |
| 1,000,000 | 7.7 | 32.1 | 87.0 | 133.5 | 341.4 | 434.5 | 0.43 µs | 1,451 |

Columns are cumulative except `evaluate` and `commit`, which are measured directly: `classify` is the
scan plus the band lookup, `draw` adds one addressed draw per living person, and `evaluate` is the
production rule, whose extra 46 ms over `draw` is the window's own bookkeeping — the two censuses and
the proposal list. The phases are attributed by subtraction and that is stated rather than hidden,
because the alternative is a single number that could have been anything.

**Per-identity cost is flat at roughly 0.4 µs across a hundredfold range of world sizes.** The rule is
linear in the population and one pass in creation order is the right shape, which is what A5.1's
discovery measurement predicted and what no index has to improve. Nothing in the traversal is a
bottleneck, so the persistent age index, living set and candidate cache this era has repeatedly
declined to build stay declined — **on measurement, not on principle.**

**The commit is the boundary and the draws are not.** At a million identities the addressed draws are
87 ms against a 341 ms commit. The randomness this slice exists to get exactly right is a fifth of the
cost of the window that uses it; the cost is the whole-people rebuild A5.2 already identified.

**Allocations**, same harness, per-thread counter, each column measured over a pre-built world:

| identities | deaths | evaluate | commit | whole tick |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 17 | 1.1 MiB | 1.2 MiB | 2.2 MiB |
| 100,000 | 158 | 10.8 MiB | 12.4 MiB | 23.3 MiB |
| 1,000,000 | 1,451 | 108.0 MiB | 120.1 MiB | 228.5 MiB |

**A zero-death window is arithmetically unreachable at any size worth running.** At 10,000 identities
a window commits 17 deaths and at a million 1,451, so a quiet window there is not rare, it cannot
happen. The zero-death and nonempty cases are therefore measured at **200 identities**, where both
occur, and the difference between them is the entire commit:

| boundary | deaths | evaluate | commit | whole tick |
| ---: | ---: | ---: | ---: | ---: |
| 1,440,000,000 | 0 | 0.0 ms | 0.0 ms | 0.1 ms |
| 1,442,160,000 | 1 | 0.0 ms | 0.1 ms | 0.1 ms |

**A shared boundary is two rebuilds, and the birth one is the larger.** This is the measurement that
changed the A4.6 snapshot-debt decision, and it is measured through the real dispatcher with both rules
registered exactly as `ServerSimulation` registers them, not by adding two numbers together.

| identities | births | deaths | mortality only | combined | difference |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 15 | 17 | 6.1 ms | 24.0 ms | 18.0 ms |
| 100,000 | 152 | 158 | 47.6 ms | 100.0 ms | 52.4 ms |
| 1,000,000 | 1,453 | 1,451 | 372.2 ms | 957.1 ms | 584.9 ms |

**The decision is B — a named trigger for a future unified `Person` mutation batch, and not a
blocker.** It is not A, because 957 ms on the server thread against a 50 ms tick budget at 20 TPS is
not a fair price for how rarely it happens. It is not C, because no world in this repository is near a
million identities, and the stall is bounded, periodic and recovered by the next tick. The full argument
is ADR-0044 [§12.1](adr/0044-mortality-v1-research.md#121-the-snapshot-debt-decision); **merging birth
and death into one transaction would reopen A3, A4.5 and A5.2 semantics and is not authorized here.**

**Both figures that would mislead are recorded rather than dropped.** The cadence is
`30 * SimulationTime.TICKS_PER_DAY` = 720,000 ticks, which at 20 TPS is 36,000 real seconds: **once
every ten real hours**. Amortised over those 36,000 seconds the 957 ms shared boundary is twelve
hundredths of a microsecond per second, and **that number is quoted only to be dismissed** — it is
precisely the figure that would hide a near-second stall in a single tick if it were the only one
reported. The worst-boundary stall is the one that matters and it is 957 ms.

**A correction to the amortised figure, added beside it by A6.5 rather than substituted for it.** 957 ms
over 36,000 s is **26.6 µs per second**, not twelve hundredths of one — the arithmetic recorded here is
200× smaller than the arithmetic it describes, while the sibling figure in
[ADR-0043](adr/0043-fertility-v1-policy.md) (265.3 ms over the same 36,000 s → 7.4 µs/s) is right. The
decision above does not move, and the paragraph's own rule is why: the amortised figure is not the one a
reader should carry, and 27 µs/s is as irrelevant to the question as 0.12 µs/s is. The decade's figures
below are amortised with the same arithmetic, stated where they are stated.

**One redundancy was found and deliberately not fixed.** The subsystem looks the band up once for its
census and then asks the policy for the same person's hazard, which looks the band up again — a second
branch and an array index against a 32 ms classification phase. The era's law is that nothing is
restructured for performance without a measurement that says so, and this one does not, so it is
recorded here instead.

**What this measurement is not.** It says nothing about whether the hazards are right. It says what one
pass over one synthetic population costs, and the two are independent questions: a rule that is
demographically wrong and cheap is still wrong, and this table would not notice.

## Measured: what a founding population would cost, and what it would then do

2026-09-28, A6.1 research: `MeasureFoundingPopulationTest`. It changes no production code, creates no
founder, and runs candidate populations through the **real** `FertilitySubsystem` and
`MortalitySubsystem` over the real seam and the real commits. Every proportion it uses is a City States
baseline model parameter and none is an observed human age distribution.

**Identity creation, one commit against a loop of single creations** (fastest of five runs; 1,000
exceeds `Settlement.MAX_CAPACITY` of 500 and is the cost of the mechanism, not a proposed world):

| founders | one commit | a loop | ratio | allocations |
| ---: | ---: | ---: | ---: | ---: |
| 20 | 0.22 ms | 0.84 ms | 3.8× | 0.0 MiB |
| 50 | 0.23 ms | 1.22 ms | 5.4× | 0.0 MiB |
| 100 | 0.39 ms | 2.75 ms | 7.0× | 0.1 MiB |
| 200 | 0.82 ms | 2.64 ms | 3.2× | 0.1 MiB |
| 1,000 | 3.04 ms | 39.95 ms | **13.1×** | 0.5 MiB |

The "one commit" column is the shape A6.2 needs, measured through the one-commit load path because that
primitive **does not exist yet** — it is the shape's cost, not a claim about an API. The ratio is the
number that would decide if the size ever grew, and at 200 founders the loop is already three times the
batched cost over a few milliseconds, so this is a small, one-time bill either way.

**Households and spouse links are the rest of the cost, and they are not worth batching** (fastest of
five runs, same world each time):

| founders | households | create | membership | spouse links |
| ---: | ---: | ---: | ---: | ---: |
| 20 | 5 | 0.01 ms | 0.26 ms | 0.03 ms |
| 100 | 25 | 0.07 ms | 0.89 ms | 0.14 ms |
| 200 | 50 | 0.11 ms | 3.21 ms | 0.50 ms |
| 1,000 | 250 | 1.84 ms | 47.58 ms | 10.85 ms |

`Households.addMember` and `Persons.establishSpouse` both rebuild the collection they change on every
call, so this is O(k × n) in principle — and at 1,000 founders the membership column is 47 ms. **That is
below the threshold at which a batched form earns its keep**, because founding is a one-time event on a
population a settlement cannot hold, and [PERFORMANCE.md §The maturity rule](#the-maturity-rule) says
measure first and change second. Only the identity commit is authorised, and only because it is the one
the policy's own size could plausibly reach.

**What the loop then does to a founded world**, thirty-two deterministic seeds, means:

| size | living y0 | y10 | y25 | y45 | y75 | y100 | fertile pairs y45 | extinct at y100 |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 20 | 20.0 | 25.8 | 28.1 | 20.7 | 6.7 | 0.2 | 0.0 | 27/32 |
| 50 | 50.0 | 63.4 | 68.2 | 51.9 | 18.6 | 0.6 | 0.0 | 17/32 |
| 100 | 100.0 | 129.9 | 140.0 | 107.5 | 37.0 | 1.5 | 0.0 | 7/32 |
| 200 | 200.0 | 259.3 | 282.8 | 216.3 | 75.6 | 3.5 | 0.0 | 1/32 |

Two numbers here are different in kind and conflating them would be the error. **Fertile pairs reach zero
at about year forty-five at every size**, and that is arithmetic rather than measurement: Fertility V1
accepts ages 16..44, the youngest founding reproductive age is fifteen, and the last founding pair
therefore ages out thirty years later whatever the population is. **Extinction is size-dependent** and
arrives around year seventy-five, from 84% of runs at twenty founders to 3% at two hundred.

A founded world therefore **grows for about twenty-five years, becomes demographically inert at about
forty-five, and may or may not empty by a century.** Neither "it dies out" nor "it sustains itself"
describes it, and a world of living, fertile-aged people who cannot reproduce is a different condition
from an empty one. The full argument, and why it is Campaign B's to fix, is
[ADR-0046 §7](adr/0046-founding-population-research.md#7-what-the-loop-then-does-and-the-characterization-that-matters).

**This section is not a founding cost that has been paid.** No production code creates a founder, and
nothing here should be quoted as the cost of a shipped feature. The primitive that section priced by
proxy now exists, and the next section measures it.

## Measured: founding a population is one commit, not one per founder

2026-09-28, A6.2: `MeasureFoundingCommitCostTest`. This measures `WorldSimulation.commitFounding` as
built, end to end, against the shape it replaces — one single-person commit per founder. The same
machine, environment and sizes as the section above, so the two are comparable.

| founders | one commit | a loop | ratio | one commit allocates | a loop allocates |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 20 | 0.18 ms | 0.94 ms | 5.2× | 0.03 MiB | 0.1 MiB |
| 50 | 0.34 ms | 1.56 ms | 4.6× | 0.05 MiB | 0.2 MiB |
| 100 | 0.45 ms | 2.58 ms | 5.7× | 0.06 MiB | 0.8 MiB |
| 200 | 0.84 ms | 3.78 ms | 4.5× | 0.2 MiB | 2.7 MiB |
| 1 000 | 2.72 ms | 74.26 ms | **27.3×** | **1.2 MiB** | **62.4 MiB** |

**At a thousand founders the loop allocates 53.9× what one commit does**, and that ratio is the
harness's *assertion* rather than a printed number. It is the robust form of the structural claim —
*k* founders rebuild the people collection once, not *k* times — because it does not depend on the
machine's clock. The small sizes show the same shape: one commit's allocation is dominated by a
single map copy, so it grows linearly where the loop's grows quadratically.

**Each owning domain on its own**, so the total above is attributable:

| founders | people | households | membership | spouse links | population |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 20 | 0.09 ms | 0.04 ms | 0.18 ms | 0.09 ms | 0.06 ms |
| 50 | 0.15 ms | 0.05 ms | 0.31 ms | 0.14 ms | 0.04 ms |
| 100 | 0.23 ms | 0.06 ms | 0.54 ms | 0.30 ms | 0.05 ms |
| 200 | 0.44 ms | 0.08 ms | 0.79 ms | 0.34 ms | 0.05 ms |
| 1 000 | 1.37 ms | 0.23 ms | 2.56 ms | 1.46 ms | 0.03 ms |

**Only the people were worth batching, and only people would have been quadratic.** A6.1's verdict
that household creation, membership and spouse wiring are cheap and do not need a batched form for
latency **stands unchanged** — and the one new method this slice did add to `Households`,
`createBatch`, is the evidence: it exists because a loop of `create` is only *individually* atomic,
which is a correctness requirement for an all-or-nothing founding transaction, and it costs 0.23 ms at
a thousand founders. Batch-for-speed and stage-for-atomicity are different questions, and only the
second one is a reason that method exists.

**Assembling the plan is the cheaper half, and that is worth knowing**: 0.66 ms to build a
thousand-founder plan against 5.94 ms to commit it. A request is not free, and the measurement is
recorded so that nobody later reads a cheap commit as evidence that founding is free.

Nothing here is a budget and nothing is tuned. Founding is a one-time event on a population
`Settlement.MAX_CAPACITY` caps at 500; these numbers are recorded to make the shape legible and to
keep the quadratic path from returning unnoticed.

## Measured: what a fresh world costs to begin

2026-09-28, A6.4: `MeasureFoundingPopulationPolicyTest`. It answers the question the slice had to
settle — *which founding population* — on the **production** policy and the **production** rules
rather than on a second model in a harness: `FoundingPolicy.plan` builds each candidate, the real
founding transaction commits it into a world bootstrapped by the real `FreshWorld.bootstrap`, and the
real `FertilitySubsystem` and `MortalitySubsystem` run it through the real seam and the real commits.
Sixteen deterministic seeds per row. Every proportion below is a City States baseline model parameter
and none is an observed human age distribution.

**What each candidate contains at year 0** (the selected size is 100):

| size | children | 16–44 | 45–59 | 60–74 | 75+ | pairs | **fertile pairs** | households |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 50 | 16 | 22 | 6 | 4 | 2 | 8 | **8** | 13 |
| **100** | **32** | **44** | **12** | **8** | **4** | **17** | **17** | **25** |
| 200 | 64 | 88 | 24 | 16 | 8 | 35 | **35** | 50 |

"Fertile" is asked of `FertilityV1Policy` itself — `whyNotEligible`, with the pair's shared household
included — rather than restated, because **the number that must not be zero is that one**: a founded
world with no eligible pair is a world the demographic loop cannot start in. Each pair is one male and
one female sharing a household, and the oldest band is bounded by the epoch rather than by taste.

**What the frozen loop does to each candidate** (means over the same sixteen seeds; births and deaths
are canonical history facts, children are living people under sixteen, peak is the largest living
population any seed reached up to that year):

| size | year | living | births | deaths | children | fertile pairs | peak | empty |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 50 | 0 | 50.0 | 0.0 | 0.0 | 16.0 | 8.0 | 50 | 0 |
| 50 | 10 | 62.9 | 21.6 | 8.6 | 29.1 | 6.3 | 67 | 0 |
| 50 | 25 | 67.7 | 37.9 | 20.2 | 17.8 | **0.9** | 79 | 0 |
| 50 | 50 | 46.1 | 38.4 | 42.4 | 0.0 | 0.0 | 79 | 0 |
| **100** | **0** | **100.0** | 0.0 | 0.0 | 32.0 | **17.0** | **100** | 0 |
| **100** | **10** | **128.0** | 45.1 | 17.1 | 60.0 | **12.8** | **139** | 0 |
| **100** | **25** | **136.0** | 76.6 | 40.6 | 34.7 | **2.5** | **148** | 0 |
| **100** | **50** | **92.4** | 77.9 | 85.5 | 0.0 | 0.0 | **148** | 0 |
| 200 | 0 | 200.0 | 0.0 | 0.0 | 64.0 | 35.0 | 200 | 0 |
| 200 | 10 | 257.8 | 93.9 | 36.2 | 123.8 | 26.8 | 271 | 0 |
| 200 | 25 | 279.2 | 159.0 | 79.8 | 71.3 | 5.1 | 305 | 0 |
| 200 | 50 | 190.1 | 161.4 | 171.3 | 0.0 | 0.0 | 305 | 0 |

**The read grid differs from A6.1's, so the small differences from the section above are sampling and
not a changed model** — a different seed set (sixteen from `DEFAULT_SEED` rather than thirty-two) and
different years. The shape is identical, including the finding that decides the selection: **eligible
pairs reach zero at about year forty-five at every size**, because the fertility window binds and
density does not, and the population therefore grows for about twenty-five years and then becomes
demographically inert. No run is reported as self-sustaining.

**Capacity headroom and the cost of beginning a world** (the whole fresh-world operation — context,
world, `FreshWorld.bootstrap` with its settlement, and the founding commit — best of five):

| size | largest living over 50 years | settlement's own capacity | seeds over it | ceiling | fresh-world initialization |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 50 | 79 | 200 | 0 / 16 | 500 | 0.17 ms |
| **100** | **148** | **200** | **0 / 16** | **500** | **0.20 ms** |
| 200 | 305 | 200 | **16 / 16** | 500 | 0.14 ms |

**Capacity is not enforced on a birth.** `Settlement.MAX_CAPACITY` is the ceiling the subsistence drift
clamps to and the term food production reads; nothing refuses a person for it. So the property a size
must satisfy is not "it fails to crash" but "the population it grows stays under the capacity the
settlement actually has", because a world founded already past its own capacity is a world whose food
term was never about it — and that, not taste, is what excludes two hundred. **The three costs are
indistinguishable at this resolution** (they are sub-millisecond, and the ordering is not monotone in
the size), because founding a hundred people is one commit and one settlement: the initialization is
not what this slice's cost is about, and the structural proof that *k* founders are one rebuild rather
than *k* is measured in the section above.

**Century extinction, reported for the record only, and deliberately not an input to the selection**:
6 / 16 runs empty at year 100 at fifty founders, 4 / 16 at one hundred, 1 / 16 at two hundred. A larger
founding population buys more people, not more generations.

## Measured: a decade at the target scale, and what the exit gate's clause costs

2026-09-28, same environment and the same committed-harness rule as every figure above:
`MeasureDecadeAtTargetScaleTest`, 4 GiB heap, `performanceTest` executor. This is the measurement
Campaign A's fifth exit clause named and A6.4 had never taken — *a decade of unattended running at the
target scale stays inside the recorded budgets* — and what the budgets are is
[ADR-0050](adr/0050-target-scale-decade-gate.md)'s decision rather than this page's: the demographic
transaction's own recorded trigger of **1 s at a million identities**, with the 50 ms figure above being a
prepared-path *persistence* budget that its own records say is not invoked for a demographic boundary.

**The fixture is the committed one, at 1,000,000 persistent identities**, which is Roadmap I §9a's
capacity target and means living and dead records rather than a million living people: 800,000 living,
200,000 dead records, 640,000 dated and 160,000 undated, 4,167 settlements inside
`Settlement.MAX_CAPACITY`, 150,000 households and 200,000 canonical pairs of which 30,000 are eligible
for Fertility V1. Nothing about it is physical; the fixture's world view throws if a rule reads it.

**The horizon is derived, not written down.** A decade is `ceil(10 × 365 / 30)` windows of the
policies' own cadence, both policies asserted to agree on it: **122 windows = 3,660 days = 87,840,000
ticks = 10.03 logical years.** The run starts a whole window before its first boundary, so every
boundary it passes is one, and each tick is timed by the kind of boundary it is — the worst stall is
never averaged into a mean.

Five executions of the identical horizon, one of them the first run of the harness and four of it
unchanged:

| execution | boundary min | median | p95 | max | mean | total server-thread | quiet tick |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| first run | 457.9 ms | 661.0 ms | 867.4 ms | **933.6 ms** | 665.2 ms | 83.3 s | 24.6 ns |
| run 1 | 393.6 ms | 567.4 ms | 672.4 ms | 730.1 ms | 548.8 ms | 69.2 s | 24.6 ns |
| run 2 | 387.9 ms | 570.6 ms | 685.5 ms | 761.9 ms | 556.5 ms | 69.2 s | 14.0 ns |
| run 3 | 399.6 ms | 580.8 ms | 678.7 ms | 714.2 ms | 557.4 ms | 69.6 s | 17.9 ns |
| run 4 | 436.3 ms | 610.3 ms | 720.9 ms | 802.5 ms | 600.2 ms | 75.0 s | 17.8 ns |

**Every structural figure is identical in all five executions and no timing is**, which is the fourth
time this page has recorded that split. Births **93,420**, deaths **101,385**, living 800,000 →
**792,035**, identities 1,000,000 → **1,093,420**, history 644,167 → **838,972** facts, pairs 200,000 →
200,000, eligible pairs 30,000 → 46,821, a flat 58,748–58,752 MiB allocated, retained heap 474 → 513
MiB. The worst boundary spans **714.2–933.6 ms across the five runs (1.31×)**, inside the 1.2×–1.6×
spread this machine has recorded for mutating passes since A4.5, and it is the *whole* boundary — the
population walk, the judgements, the draws and both batched commits — so the trigger's own subject, the
demographic commit, is smaller than the number measured against it.

**The stall does not grow with the decade.** The run that reports where its worst boundary fell puts it
in **window 113 of 122** — 80,640,000 ticks in, where the decade's largest birth cohort is committing —
and that run's last quarter averages **616.2 ms** against its first quarter's **582.8 ms**, a 5.7% rise
over ten years. What moves is a cohort effect, not a population effect: the 200,000 people aged seven
become eligible, eligible pairs rise 30,000 → 46,821, and births rise from around 600 a window mid-decade
to 1,643 in window 111 against 575 deaths in window 122. **The quiet tick under this composition is
14.0–24.6 ns**, against the 0.09–0.12 µs recorded above with six and seven subsystems registered, which
is what two `isDue` checks cost instead of seven.

**Amortised, and quoted for the same reason the 957 ms figure is.** 933.6 ms per 720,000 ticks is one
boundary per 36,000 real seconds, or **25.9 µs per real second** and 1.3 µs per server tick. The decade
in total is **69.2–83.3 s** of server-thread time over 87,840,000 ticks, which is 0.79–0.95 µs per tick
— and the stall, not the amortisation, is the number a planner should use, because 25.9 µs/s would remain
true of a stall that had doubled.

**A decade run twice, once straight through and once interrupted halfway by a capture and a real load,
ends byte-identical.** 1,093,420 identities, 838,972 facts and 4,167 settlements agree record for record,
the resumed world needed **zero** population corrections, and the capture of a 1.05-million-identity world
took 683.3 ms against a 788.1 ms load. Both are whole-document figures on the synchronous path the §9a
contract explicitly does not budget; **Campaign A changed no persistence path, so the prepared flush's
4.47–5.40 ms against the 50 ms budget stands as recorded and was not re-measured here.**

Every boundary of every run also asserts, per settlement, that its stored population is still the
projection of the living identities beside it, and per window that identities grew by exactly the births
committed, that living moved by exactly births minus deaths, and that the boundary wrote nothing but
`PersonBorn` and `PersonDied`. **No correction was needed, in 122 boundaries and 194,805 facts, in any
run** — and no identity a birth fact names is missing, misdated or born twice.

### The daily share, measured for thirty days rather than assumed for ten years

A decade of the *whole* production composition is not run here, and the arithmetic is the reason: at the
target scale a full in-game day is recorded above at 1,450–1,872 ms, so 3,660 of them are roughly ninety
minutes of server-thread work per run, and the gate needs several runs and a save/restart run. The
demographic horizon is measured end to end and the daily share is measured beside it, with the exact
seven-subsystem production composition — its ids asserted against the server's own registration before
anything is timed:

| | run 1 | run 2 | run 3 | run 4 |
| --- | ---: | ---: | ---: | ---: |
| day boundaries, median (of the 29) | 264.0 ms | 246.6 ms | 251.8 ms | 251.2 ms |
| day boundaries, worst | 453.8 ms | 482.3 ms | 518.4 ms | 470.7 ms |
| the shared boundary, whole world | **1,185.5 ms** | 980.8 ms | 1,080.8 ms | 1,077.9 ms |
| the same boundary, demographic rules alone | 534.5 ms | 544.5 ms | 494.5 ms | 592.5 ms |
| births · deaths at that boundary | 1,453 · 1,451 | 1,453 · 1,451 | 1,453 · 1,451 | 1,453 · 1,451 |
| a whole 30-day window | 10.2 s | 9.8 s | 10.0 s | 9.8 s |
| mean day | 339.0 ms | 327.5 ms | 334.0 ms | 327.3 ms |

**The same boundary commits the same people with the whole world registered as with the two rules alone**
— 1,453 births and 1,451 deaths, asserted rather than observed — which is what makes the decade run a
demographic measurement rather than a measurement of a different world. The daily work is *not* free of
the boundary, though: it costs 451–651 ms on top of it.

**The measured day is three to five times cheaper than the recorded one, and both are on the page.**
The fixture credits its settlements no food (`detailed(size, 0L)`), so the consumption and production
passes run their arithmetic over targets that never actually move a quantity, and this page's own note
above says mutating day figures read higher in the full suite, where seventeen harnesses share one heap.
Neither explanation is a measurement, so the **recorded 1,450–1,872 ms stays the conservative bound** and
the decade's daily share is quoted against both:

- **measured day**: 3,660 × 327.3–339.0 ms = **20.0–20.7 minutes** of server-thread time per decade;
- **recorded day**: 3,660 × 1,450–1,872 ms = **88.5–114.2 minutes**.

**That arithmetic is labelled as arithmetic.** It multiplies a measured day by 3,660; it is not a
measurement of 3,660 days, and no row above may be read as one. What *was* measured end to end is the
demographic horizon, at 69.2–83.3 s, and what the campaign's gate was judged on is
[ADR-0050](adr/0050-target-scale-decade-gate.md).

**What this is not.** It is not an equilibrium result: the decade's population falls from 800,000 to
792,035 because the elderly bands die faster than the young ones reproduce, and nothing was tuned to make
those two numbers meet. It is not a claim about a million-identity *server*: the target-scale contract
claims a world of that size is supported, and this measures the rules that run in one. And it does not
reopen the snapshot debt — the shared boundary still commits twice per window, which is the second
recorded trigger, crossed before this slice and owned by [ADR-0044](adr/0044-mortality-v1-research.md)
§12.1 as named debt rather than a blocker. The trigger that governs the gate is the other one, and the
worst boundary of five executions is 933.6 ms against it.

## Measured: one persistent reproductive attribute on `Person`

2026-09-28, same environment and the same committed-harness rule as the figures above:
`MeasureReproductiveIdentityCostTest`, run with `--info`. The question was A4.2's, and it is the
question a person on a roadmap ought to ask before agreeing to change a frozen record: **what does one more
piece of a person's identity cost, in a representation `ROADMAP-II.md` §10 records as object-heavy at ≈420 B
per identity?** No field existed when this was measured — this prices a representation that
[ADR-0040](adr/0040-reproductive-identity.md) decided, and A4.3 has since built exactly that field
(`Optional<BiologicalSex>`, the twelfth `Person` component) without changing the numbers below. The
figures are re-confirmed against the built record; no policy exists.

**What is measured, and what is not.** The attribute does not exist, so there is no real `Person` to measure.
Each shape below reproduces `Person`'s component list exactly and the variants differ from that anchor by
exactly one component, so a difference between two rows is the attribute and not the record. Everything a
record points at is shared — a settlement id, a name, a parent list, a location, an occupation — because those
are shared in the model too. **These rows are therefore increments, not absolute per-identity costs**; the
absolute anchors are the recorded ≈420 B and the 1,271 MiB prepared candidate, and the arithmetic against
them is below. A warm-up build of each shape is discarded first, and the figure is the heap delta of the
build, because a heap *level* at ten thousand records is dominated by the harness's own fixed cost.

| shape | retained, per identity (10k / 100k / 1M) | added at 1M |
| --- | ---: | ---: |
| `Person` component list, unchanged (the anchor) | 60.0 / 59.8 / 60.4 B | — |
| + a **bare reference** to a three-value class | +7.9 / +7.6 / +8.7 B | **+8.3 MiB** |
| + a stored `Optional` whose value is **present** | +23.9 / +23.4 / +24.7 B | **+23.6 MiB** |
| + a stored `Optional` that is **empty** (the unknown world) | +7.9 / +7.6 / +8.0 B | +7.6 MiB |

Per-record construction allocation agrees exactly, and is the sharper form of the finding because it does not
depend on measurement order: **+8 B** for a bare reference and **+24 B** for a stored present `Optional` —
`Optional` is a class, so a present value is a *second object* for every person, and the record itself also
moves to the allocator's next size class.

**The arithmetic that decides it.** A stored present `Optional` costs **24 B against the recorded ≈420 B per
identity — 5.7% of a person — and 23.6 MiB against the 1,271 MiB prepared candidate at a million identities,
1.9%.** A bare reference would cost 8 B and 8.3 MiB, or 1.9% and 0.7%. Two conclusions, both recorded rather
than assumed: **ADR-0030's sparse-storage trigger does not fire** — that trigger is sparse *detail* becoming
necessary, and a field every person carries is the opposite of sparse, so this is a field addition and not the
storage redesign; and **the declared heap capacity does not change.** The `Optional` shape is recommended
anyway, because it matches the two optional fields already in the record and makes the unknown reading the
same one the model already has for a birth tick, and 15 MiB out of 1,271 MiB does not justify the first
nullable component in a frozen record. The cheaper shape is recorded *with its number* so a later decision
can revisit it rather than rediscover it.

**Two things this section does not claim.** The **on-disk** cost is not measured: the save file is written
compressed, so the uncompressed arithmetic (a 3-character key plus a 5-to-11-character value per person) is
not the figure that reaches a disk, and a guess is recorded as a guess rather than dressed as a measurement.
And the harness asserts its own vocabulary property — every record reaches the *same shared* instance, and
the row that exercises a present value reaches all three constants — so a million identities holding a million
copies of the class, which would make every figure above stale, fails the run instead.

**As built, this is the cost the model now pays, and it did not fire a trigger.** A4.3 added the field as
decided, and the arithmetic above is unchanged: a person costs 24 B more than it did, 5.7% of the recorded
≈420 B and 1.9% of the 1,271 MiB prepared candidate at a million identities. The declared heap capacity does
not change, and ADR-0030's sparse-storage trigger still does not fire. The *unknown* world is the cheaper
one at +7.6–8.0 B, which is worth knowing as a second reason a migration must not fill this field in.

## Measured: what a person's name costs, and what its absence saves

2026-09-28, same environment and the same committed-harness rule as the figures above:
`MeasureOptionalPersonNameCostTest`, run with `--info`. The question was A4.4.1's, and it is the question
the obvious answer invites: **a fertility rule creates a child and must say what the child is called —
so what does refusing to say it cost?** The objection to letting a person's name be unknown is a storage
objection, and a storage objection deserves a number.

**What is measured, and what is not.** `Person.name` is a required string today, so there is no optional
shape to measure on the real record. Each shape below reproduces `Person`'s component list **exactly as it
stands** — twelve components, including the biological classification A4.3 added — and the variants differ
from that anchor by the `name` component and nothing else, so a difference between two rows is the name and
not the record. **These rows are increments, not absolute per-identity costs**; the absolute anchors are the
recorded ≈420 B and the 1,271 MiB prepared candidate, and the arithmetic against them is below.

| shape | retained, per identity (10k / 100k / 1M) | added at 1M |
| --- | ---: | ---: |
| anchor: `String name`, one per person (today) | 116.0 / 117.4 / 117.2 B | — |
| one **shared** string for every person | 68.0 / 68.4 / 68.4 B | **−48.9 B / −46.60 MiB** |
| `Optional<String>`, **present** | 132.0 / 134.1 / 133.3 B | **+16.1 B / +15.32 MiB** |
| `Optional<String>`, **empty** — the unnamed world | 68.0 / 67.4 / 68.4 B | **−48.9 B / −46.60 MiB** |

**Why this harness does not share the name, and why that is the whole measurement.**
`MeasureReproductiveIdentityCostTest` deliberately shares every name across every record, on the grounds
that "they are shared in the model too". That is true of a settlement id, a parent list and a location, and
it is **not true of a name**: two people called Aulus are two strings, and a decoder produces a distinct
`String` per person rather than one interned constant. A world sharing one name object across a million
people has already thrown away the thing being measured. So this harness gives every record **its own
8-character name**, and keeps the shared row — and **asserts** the distinct-string count each row reaches — so
that the difference between the two is a number in the record rather than an assumption in a comment. **If
names ever did become shared, the 48.9 B saving would disappear and the run would say so.**

**The arithmetic that decides it, and it is the opposite of the objection.** A present `Optional<String>`
costs **+16.1 B against the recorded ≈420 B per identity — 3.8% of a person — and +15.32 MiB against the
1,271 MiB prepared candidate at a million identities, 1.2%.** An empty one **removes 48.9 B, which is 11.6%
of a person and 3.7% of the candidate**, because a person with no name carries no string. **A world in which
nobody has a name is cheaper than the world this build has today.** Per-record construction allocation
corroborates the wrapper independently: 936 B → 952 B for a present value, **+16 B**, the same figure
ADR-0040 measured for the same `Optional` on a different field.

So the question was never "is absence affordable" — it plainly is — but **"is a fabricated name affordable"**,
and that one has no price at any scale, because the thing being bought is not bytes. ADR-0030's
sparse-storage trigger does not fire here either, and for the opposite reason it did not fire there: a name is
not sparse *detail*, it is one field every person either has or honestly lacks.

**What this section does not claim.** The **on-disk** cost is not measured: the file is written compressed,
so the uncompressed arithmetic (a 4-character key plus a name per person) is not the figure that reaches a
disk, and a guess is recorded as a guess rather than dressed as a measurement.

**A4.4.2 built the shape these rows priced, and did not re-measure.** The figures stand as written, and
`PersonNameRepresentationShapeTest` now **asserts** that the record component really is `Optional<String>`
— so if a later slice changes how a name is held, the run fails and these numbers must be re-measured
rather than quoted. The implemented arithmetic is therefore: a world in which every person is named costs
**+16.1 B per identity, +15.32 MiB at a million** against what it cost last era; a world in which a
meaningful share of people are unnamed is **cheaper than the world this build had before A4.4.2**, by
48.9 B each. The declared heap capacity is unchanged and ADR-0030's sparse-storage trigger still does not
fire.

## Measured: a semantic location is a field read and a three-hop resolve

2026-09-26, same environment and the same committed-harness rule as the figures above:
`MeasureSemanticLocationCostTest`, run with `--info`. The question was what a stored semantic location
costs to read and to resolve, whether resolving `AT_HOME` through person → household → home building
costs more than reading the settlement anchor did, and what that does to the interest poll and to
save/restore. The fixture is one settlement of 1,000, 10,000 or 100,000 people, one household per ten
people, one home building per household, ten percent of the people located at their household's home
and the rest at the settlement, and 16 same-dimension players at deliberately out-of-range positions so
every threshold comparison is evaluated. Best of five warmed rounds, 100,000 repetitions for the two
per-operation figures, and a `WorldView` whose every method throws — a location that read the world
would have failed the run rather than quietly costing a chunk lookup.

| People | location read | `AT_HOME` → anchor | legacy interest scan | semantic interest scan | save + validate | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 32.9 ns | 75.6 ns | 0.192 ms | 0.310 ms | 1.732 ms / 0.34 MiB | 1.407 ms / 0.35 MiB |
| 10,000 | 4.6 ns | 23.1 ns | 1.793 ms | 2.096 ms | 7.299 ms / 3.20 MiB | 8.753 ms / 3.21 MiB |
| 100,000 | 32.1 ns | 22.8 ns | 5.744 ms | 5.753 ms | 37.246 ms / 31.85 MiB | 20.017 ms / 32.30 MiB |

**Both per-operation figures are flat, and the read is one map lookup.** Reading a location is
`Persons.find` plus a record accessor, so population size cannot appear in it; the 32.1 ns at
100,000 against 4.6 ns at 10,000 is cache behaviour on a much larger map, not a change of complexity.
Resolving a home is the household lookup, the `Optional` building reference, the building lookup and
the projection-status guard — three map lookups and no allocation that reaches the result — which is
why it lands in the same tens-of-nanoseconds band as the read at every size. The first two columns are
per-operation costs and the next two are whole passes over the population, so they are not comparable
with each other.

**The interest scan stays O(players × people) and stays the same order of magnitude it already was.**
The legacy and semantic columns are the same pass over the same people, differing only in how each
person's anchor is obtained: a settlement lookup, or a location resolution. These numbers are not
comparable with the V1 relevance table above, which deliberately excluded settlement lookup — this
harness's legacy column includes one `Settlements.find` and one `Optional` per person, which is why
10,000 people reads 1.793 ms here against 0.766 ms there. Read against each other they are the
answer that matters: at 100,000 people the semantic path is within measurement noise of the legacy one
(5.753 ms against 5.744 ms), because a 10% minority of people take three extra map lookups and the
comparison loop dominates. The poll remains once per simulated second and remains the only O(players ×
people) query in the project.

**The bottleneck is still the poll and save/restore, and the location is not it.** The save cost is
proportional to population with the two location fields riding the person record that already
existed, and validation is one extra O(n) pass over the creation-ordered people inside the document
check that was already there. Restore of a world whose people are located at homes is 20.017 ms at
100,000 people; no baseline without locations was measured in this harness, so no saving is claimed
for the field. A reverse household index — "which people are at this household" — was the one
measured candidate, and the poll shows why it is not justified: the poll asks per person, not per
household, so the index would not be read.

**The composition is asserted, not assumed.** The harness asserts the identities it measured: the
last household's first member still resolves to the same shared home anchor through the whole
`person → household → home building` chain; after a full `Persons.restore` of the saved records that
member's location is still `AT_HOME` with the same household id and the anchor still resolves without
touching the world; and `WorldView` is never called during a resolution.

## Measured: an occupation is a field read, and labor is three linear scans

2026-09-26, same environment and the same committed-harness rule as the figures above:
`MeasureOccupationCostTest`, run with `--info`. The fixture is one settlement of 1,000, 10,000 or
100,000 people, one role in two, and one workplace building and one household per two people, so the
by-kind query answers half the population while the busiest workplace holds exactly two workers. The
per-operation figure is 100,000 repetitions; the scans and the save/restore figures are the best of
five warmed rounds. A `WorldView` whose every method throws is handed to the world, so a resolution
that reached for the game clock or a chunk would have failed the run rather than quietly cost a
lookup.

| People | occupation read | workers in settlement | workers by kind | workers at workplace | save + validate | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 90.7 ns | 0.277 ms | 0.270 ms | 0.462 ms | 2.222 ms / 0.40 MiB | 1.737 ms / 0.45 MiB |
| 10,000 | 82.1 ns | 0.519 ms | 0.417 ms | 0.380 ms | 17.902 ms / 3.82 MiB | 12.162 ms / 4.33 MiB |
| 100,000 | 96.5 ns | 3.480 ms | 3.023 ms | 3.259 ms | 33.852 ms / 37.71 MiB | 35.810 ms / 42.43 MiB |

Re-measured 2026-09-26 after the terminal-occupation fix (the liveness test moved ahead of the
idempotence test in `Persons.assignOccupation`), same machine, same harness, quiet machine:

| People | occupation read | workers in settlement | workers by kind | workers at workplace | save + validate | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 94.6 ns | 0.171 ms | 0.169 ms | 0.303 ms | 2.402 ms / 0.40 MiB | 1.990 ms / 0.45 MiB |
| 10,000 | 9.8 ns | 0.652 ms | 0.615 ms | 0.623 ms | 19.523 ms / 3.82 MiB | 14.816 ms / 4.33 MiB |
| 100,000 | 118.2 ns | 3.830 ms | 3.326 ms | 3.222 ms | 39.662 ms / 37.71 MiB | 57.888 ms / 42.43 MiB |

**The two tables are the same code path measured twice, and the difference is the machine, not the
change.** A dev-server verification session had just finished, and the first re-run of this harness
came back at roughly twice these figures across every column — 4.9 ms and 4.2 ms for the 1,000-person
save and restore, 77 ms and 65 ms at 100,000 — on a build whose changed method is a branch reorder
that no column above exercises. The allocation columns are byte-identical in all three runs, because
the document does not depend on how busy the machine is. Treat the timing columns as one band, not
two results; nothing here changes the argument that follows.

**The read is flat and the scans are linear, which is the shape, not the digits.** An occupation read
is `Persons.find` plus two record accessors, so population cannot appear in it: the 82–97 ns band
across three orders of magnitude is cache and JIT noise around a constant, and repeated runs of this
harness move the 1,000-person figure between roughly 13 ns and 112 ns without changing anything. The
three queries each make one pass over the creation-ordered people, and their figures are the same
pass with a different filter — which is why by-kind and by-workplace sit on top of the all-workers
column rather than below it. None of the three is on a tick path: they answer an operator command.

**Save and restore are the only costs that scale with the new data, and they scale because the
fixture is heavier, not because an occupation is expensive.** This fixture carries a building and a
household for every two people where the semantic-location fixture carried none, so its save column is
not comparable with that table's and no delta is claimed from the two. What the numbers do show is
that one enum discriminator and one optional `BuildingId` per person ride along inside a record the
file already had: the allocation column is the document, not the occupation.

**No index is justified, and the measurement says why.** The one candidate a "derived labor" design
invites is a settlement index or a per-workplace reverse list, which would make `workersIn` O(1)
instead of O(people). The query is an operator command, not a subsystem pass; the whole population
scan at 100,000 people is single-digit milliseconds and never runs per tick; and a reverse workplace
index would additionally need invalidation on every assignment, clear and death, which is exactly the
second source of truth this design refuses to keep. The measurement earns the scan.

**The composition is asserted, not assumed.** The harness checks the identities it measured: the last
person's craftsman and workplace, the first laborer's, that the by-kind query answers half the world,
that the busiest workplace answers exactly two, that an unknown kind and an unknown workplace answer
empty, and that a full `Persons.restore` of the saved records still reads the same two occupations
back with the same workplace ids.

## Measured: the daily routine, and the batch commit it earned

2026-09-26, same environment and committed-harness rule as the figures above:
`MeasureWorkRoutineCostTest`, run with `--info`. The fixture is one settlement, one complete
workplace building, households of four each with their own home, and every person employed at that
one workplace; half the population is `AT_WORK` and half is `AT_HOME`, so a scan over it sees both
kinds of location. The best of five warmed rounds is reported for the passes, and each round builds
its own world outside the timer — a pass mutates the population, so timing two things on one fixture
would time the second against a world the first had already moved. A `WorldView` whose every method
throws is handed in, so a pass that reached for the clock or a chunk would have failed the run.

| People | transition pass | no-transition scan | no-transition, memo warm | work anchor, each | transition allocation |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2.373 ms | 824.0 us | 2.9 us | 166.5 us | 0.38 MiB |
| 10,000 | 3.670 ms | 744.0 us | 7.5 us | 2.353 ms | 2.47 MiB |
| 100,000 | 29.755 ms | 6.112 ms | 11.1 us | 1.935 ms | 25.94 MiB |

**The per-tick cost is zero, and that is the number that matters most.** The subsystem's interval is
8,000 ticks, so a boundary pass runs three times in a 24,000-tick day and the other 23,997 ticks call
nothing at all. The `memo warm` column is the third pass, at the day rollover, where the phase has
not changed: about eleven microseconds, because the memo returns before the scan rather than after
it. The 1,000-person transition figure is above the 10,000 one because it is the first round JIT
sees; the band, not the ordering, is the result.

**The batch commit was earned, and the measurement is the reason rather than the argument.** Every
single-record commit in this model rebuilds the whole collection, so moving a cohort one person at a
time is quadratic. The harness measures that path on the same half-cohort the batch moves:

| People | batched half-cohort | per person, half-cohort | ratio |
| ---: | ---: | ---: | ---: |
| 1,000 | 422.2 us | 34.249 ms | 81.1x |
| 10,000 | 1.910 ms | 3,040.037 ms | 1,592.1x |

At 100,000 people the per-person path is tens of billions of element copies, so it is deliberately
not measured: that is not a slow benchmark, it is a wrong thing to spend minutes on, and the
quadratic is already unambiguous at 10,000. `Persons.relocateForRoutine` is the one new commit shape
in the model, it exists for this one workload, and it is a batch — not a transaction engine, not a
mutable collection, and not a second way to change a person.

**The measurement also caught a pre-existing quadratic, and fixing it is part of the same story.**
`Households.householdOf` was a linear scan of every household's member list. Nothing had called it
in a loop, so it had never shown up; the routine asks it once per person per boundary, and the first
run of this harness against a fixture with two 50,000-member households took **7,066 ms** for a
100,000-person pass. That figure is a measurement of a fixture nobody would build, and the real
fixture is households of four — but the scan is real, and so is the fix: `Households` now keeps the
member-to-household lookup it already built during restore and rebuilds it in the same commit that
changes membership. The same 100,000-person pass is now **29.755 ms**, a 237x change to a query that
was already wrong before this feature existed, and it is a lookup rather than a scan.

**The anchor cost is flat, as it must be.** Resolving a work anchor is the occupation's optional
`BuildingId`, one map lookup, and a filter — the same shape as `AT_HOME` with one reference fewer.
The 1,935 us at 100,000 people is 19 nanoseconds per worker, and the figure is *lower* than the
10,000 one because it is the same constant work per person and the people are the same people: the
columns are a population scan's throughput, not a per-person cost.

## Measured: the resource ledger is a field read, and a single mutation copies the world

`MeasureResourceLedgerCostTest`, run with `--info` on 2026-09-26. The fixture is 1,000, 10,000 or
100,000 settlements, half of them carrying a two-kind ledger, restored with one bulk
`Settlements.restore` (the shape a real load takes) so that the fixture's own construction is not
what is being timed. Half the settlements carry timber-first deliberately, so the write order is the
reverse of the declaration order and a reader that trusted the file's order would be caught.

| Settlements | One lookup | Per lookup | One credit | One debit | One credit allocates |
| --- | --- | --- | --- | --- | --- |
| 1,000 | 455.6 us | 456 ns | 608.0 us | 558.0 us | 0.92 MiB |
| 10,000 | 687.5 us | 69 ns | 4.370 ms | 2.726 ms | 8.50 MiB |
| 100,000 | 3.938 ms | 39 ns | 24.031 ms | 26.033 ms | 86.16 MiB |

**A lookup is a hash-map read and nothing else.** `resourceQuantity` is `settlements.find(id)` and one
`Map.getOrDefault` on an enum-keyed map. The per-lookup column is 39–69 ns for the two large sizes,
which is the honest number; the 456 ns at 1,000 is JIT warmup inside a best-of-nine that never gets
warm at that size. The whole column is a throughput figure rather than a per-lookup cost, so it
*falls* as the world grows — more lookups per millisecond, not a slower lookup.

**One credit and one debit copy the whole collection, and the allocation says so.** 86.16 MiB for a
single credit at 100,000 settlements is about 860 bytes per settlement: the settlement record, its map
entry in the index, and the new list. That is `Settlements.commit` rebuilding both immutable
snapshots, which is the copy-on-write shape *every* single-record change in this model already has —
`Persons` pays it for every placement, occupation and death — so this feature did not introduce a
new cost, it inherited one. The arithmetic the ledger actually performs is a `Math.addExact` and a
two-entry map: a rounding error in the table, not the operation.

**Save and restore: the ledger is free.** A settlement record and a `{kind, quantity}` list are
restored in the same load path, and the delta between restoring settlements with an empty ledger and
settlements with a two-kind ledger is **0 B, −199 B and +85 B** per settlement at the three sizes. The
middle one is negative, which is the measurement's own noise and not a saving: a two-long map on a
record that already exists does not show up next to a bulk copy of 100,000 records. A resource ledger
costs nothing to persist, and that is the property worth having here.

**The shape, stated plainly: a whole-world accounting pass is quadratic.** Crediting and debiting
every settlement is the plausible many-settlement accounting pass for a slice that has no production,
and it is the operation count that makes the shape visible:

| Settlements | Credit + debit each | Per settlement |
| --- | --- | --- |
| 1,000 | 355.9 ms | 355.9 us |
| 10,000 | 34,046.6 ms | 3,404.7 us |
| 100,000 | ~35 min (extrapolated from the measured single credit) | ~21 ms |

Per-settlement cost grows tenfold from 1,000 to 10,000 settlements, which is what O(n²) looks like, and
the extrapolated 100,000-settlement pass is about **35 minutes**. The extrapolation is labelled as one
in the harness output because it is one: measuring it end to end would have been a 35-minute test.

**This is reported and not fixed, and the reason is that nothing in this slice sweeps settlements.**
A credit or a debit is one request against one place — an operator command today, a production
system's per-settlement write later — and a single credit at 100,000 settlements is 24 ms, which is a
command an operator waits for rather than a tick a server pays. The fix for a sweep is not new work:
it is the pattern `applySubsistenceDrift` already uses, rebuilding the two snapshots **once** for the
whole pass instead of once per settlement (`applyDailyPopulationStep`, which shared it, was retired in
E4.3 — see [ADR-0035](adr/0035-demographic-authority.md)), which is exactly what turned
the work routine's cohort boundary from 3,040 ms into 1.9 ms. It will be written when a workload that
needs it exists.

Adding it now would have been the wrong call, and it is worth recording why. A batched credit/debit API
with no caller but a benchmark is precisely the speculative infrastructure
[AGENTS.md](../AGENTS.md) rules out, and it is a *second* way to move resources to be maintained in
parallel with the first — the failure mode the rule names. The measurement is what the next slice
needs, not a mechanism this one does not.

## Measured: the daily food production pass, and the batch commit it earned

`MeasureFoodProductionCostTest`, run with `--info` on 2026-09-26. The fixture is 1,000, 10,000 or
100,000 settlements, each with ten people of whom every third is a laborer — a real occupied place
rather than a settlement with nobody in it — which is 10,000 to 1,000,000 people. Records are restored
rather than created through the API, so the fixture is not what is being timed. The harness measures
both implementations and asserts that they produce identical totals, so the comparison is like-for-like.

| Settlements | people | derive labor | derive + formula | **batched pass** | batch allocates | **naive pass** | naive allocates | speedup |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 10,000 | 793.5 us | 851.8 us | **4.290 ms** | 6.42 MiB | **76.982 ms** | 113.13 MiB | **18x** |
| 10,000 | 100,000 | 1.695 ms | 1.989 ms | **13.346 ms** | 62.14 MiB | **6.4 s** | 10,606.07 MiB | **476x** |
| 100,000 | 1,000,000 | 19.545 ms | 21.180 ms | **307.305 ms** | 610.51 MiB | not measured | n/a | n/a |

**Two quadratics were available, and both were avoided with a measurement behind the choice.**

The first was the labor lookup. `Persons.workersOfKind` scans every person for every call, so asking
each settlement how many laborers it has is one full population scan per settlement. The pass instead
walks the people once and buckets them, and the `derive labor` column is that walk on its own: 19.5 ms
for a million people. The 1,000-settlement figure (793.5 us) is higher than the 10,000 one for the same
reason the routine's 1,000-person figure is — it is the size at which JIT has not warmed, so the band
is the result rather than the ordering. No index was added: the alternative would be a per-settlement
labor index, which is generalized infrastructure for a query that one O(people) walk already answers
in tens of milliseconds.

The second was the apply step, and it is the one that mattered. The naive pass — one
`creditResource` per settlement, each rebuilding both immutable snapshots — costs 77.0 ms at 1,000
settlements and **6.4 s at 10,000**, allocating **10.6 GiB**. That is 83x for a 10x increase in
settlements, which is what the quadratic looks like. Extrapolated to 100,000 settlements it is roughly
**ten minutes and a terabyte per simulated day**, and the run did not complete inside a ten-minute
budget on this machine — so the 100,000 naive figure is reported as not measured, exactly as the work
routine harness treats the same shape at the same size. That number is the finding: not a slow path but
an unusable one.

So `Settlements.applyResourceChanges` computes every delta, validates every resulting ledger, and rebuilds
the two snapshots **once**: **4.29 ms, 13.3 ms, 307 ms** at the three sizes, an **18x** and then a
**476x** improvement where both were measurable. The added machinery is one record and one method. The
single-settlement `creditResource` is untouched and still serves commands.

**The batched pass is not quite linear at the largest size** — 13.3 ms to 307 ms is 23x for 10x — and
the reason is the 610 MiB the pass allocates for a million people, which puts it against the garbage
collector rather than into arithmetic. The arithmetic itself is the 21 ms `derive + formula` column.
The honest summary is that the pass went from unusable to comfortably sub-second, and the next
question is whether the labor bucketing deserves an index, which is not yet worth asking.

**Task 22's ~34-second 10k accounting sweep stands as historical evidence** and is not replaced by
these figures: that measurement was a credit and a debit against every settlement through the
single-operation path, and it is the shape a future *command* sweeping a world would take. This
section is the real production workload, and it needed the batch for a different reason: it runs
**every simulated day**, so an O(n²) cost is not a rare operation but a permanent tax on the server.
That distinction — a rare sweep versus a per-day pass — is the whole argument for earning a batch
commit rather than living with the quadratic.

## Measured: the daily consumption pass, and the batch commit's second real caller

`MeasureHouseholdConsumptionCostTest`, run with `--info` on 2026-09-26. The fixture is 1,000, 10,000
or 100,000 settlements, each holding two households of two people, so 8,000 to 800,000 people and
2,000 to 200,000 households — small households spread across settlements, not one pathological
membership shape. Records are restored rather than created through the API, so the fixture is not
what is being timed. The harness runs both the batched pass and a naive per-settlement debit, asserts
they leave identical ledgers, and prints the same machine as the two preceding sections.

| Settlements | people | households | derive demand | aggregate | **batched pass** | batch allocates | **naive pass** | naive allocates | speedup |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 8,000 | 2,000 | 1.176 ms | 1.342 ms | **4.605 ms** | 7.85 MiB | **85.691 ms** | 114.56 MiB | **19x** |
| 10,000 | 80,000 | 20,000 | 4.289 ms | 4.739 ms | **15.373 ms** | 73.18 MiB | **6.5 s** | 10,616.88 MiB | **421x** |
| 100,000 | 800,000 | 200,000 | 17.434 ms | 21.818 ms | **378.091 ms** | 754.20 MiB | not measured | n/a | n/a |

**The read side is linear, and no new index was earned.** `derive demand` is the whole walk of the
world's households, consulting each member's current liveness: 1.18 ms, 4.29 ms, 17.43 ms — 3.6x then
4.1x for each 10x, which is linear, and the fact that the smallest figure is not the fastest is the
absence of the JIT artifact the production and routine sections recorded.

That column is the answer to the obvious quadratic. Deriving demand by asking each settlement to find
its own households and count their members would be O(settlements x households), and it is easy to
write by accident because nothing on a `Settlement` record points at its households. Walking the
households once and bucketing by settlement is linear and needs no structure at all. A
per-settlement household index would be a data structure serving a query that one 17 ms walk answers
for 200,000 households, once a day, and it is not added. `aggregate` — the loop that turns per-
settlement demand into affordable debits — is 4 ms on top at the largest size.

**The write side earned the batch a second time, harder.** The naive path — one `debitResource` per
settlement, each rebuilding both immutable snapshots — costs 85.7 ms at 1,000 settlements and **6.5 s
at 10,000**, allocating **10.6 GiB**. The 100,000 case was not run, for the reason the production
section gives: extrapolating the same shape puts it in the region of ten minutes and a terabyte per
simulated day, and the run does not complete inside a ten-minute budget on this machine. Reporting it
as not measured is the honest form of the finding.

The batch is **19x** faster where both fit in a sane run and **421x** at 10,000. Both subsystems that
touch a resource ledger every day now commit through the same `Settlements.applyResourceChanges`, so
there is still exactly one resource batch architecture in the model — and the generalization it needed
was small, because the second caller turned out to want the same three things: compute every change,
validate every resulting ledger, rebuild both snapshots once.

**The batched pass is not linear at the largest size** — 15.4 ms to 378 ms is 25x for 10x — and the
reason is the same as production's: 754 MiB of allocation puts the pass against the garbage
collector rather than into arithmetic. The arithmetic is the 21.8 ms `aggregate` column. The pass went
from unusable to comfortably sub-second, which is the whole result.

**Two earlier measurements stand and are not replaced by this one.** Task 22's ~34-second 10k
accounting sweep is the shape a *command* sweeping a world would take, and the production section's
6.4 s naive 10k figure is a credit rather than a debit — both were the same quadratic and both
remain the record for their own workload. The useful comparison is between the two daily passes and
their batch: production went 476x and consumption 421x, which is what two callers of the same
mechanism earning the same shape looks like.

## Measured: the daily allocation, and the largest-remainder ranking the brief asked about

`MeasureHouseholdFoodAllocationCostTest`, run with `--info` on 2026-09-26. The fixture is 1,000, 10,000
or 100,000 settlements, each holding two households of **two living people**, so 2,000 to 200,000
households and 4,000 to 400,000 people. Records are restored rather than created through the API, and
both the household and the person records are **shuffled** before restore, so their ids do not
follow the iteration order and a result that leaked order into the answer could not pass by accident.
The demand walk is measured *with* the per-member `Persons.find` liveness lookup, so this is
comparable with the consumption section above rather than flattering it.

**The store is deliberately scarce** — three units against a demand of four per settlement — because
measuring the abundant case would skip the ranking entirely and hide the cost that actually happens
in a famine. Each phase is timed on its own against a world that is not mutated between rounds, and
the batch gets a settlements-only world of its own, because the batch spends the world's food and the
other two phases must not be affected by that.

| Settlements | households | derive demand | allocate | batch | **total** | consumed | batch allocates | ns/household |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 0.197 ms | 0.454 ms | 9.013 ms | **9.664 ms** | 3,000 | 0.78 MiB | 226 ns |
| 10,000 | 20,000 | 6.857 ms | 5.926 ms | 33.343 ms | **46.126 ms** | 30,000 | 7.28 MiB | 296 ns |
| 100,000 | 200,000 | 91.853 ms | 73.531 ms | 86.328 ms | **251.712 ms** | 300,000 | 63.43 MiB | 367 ns |

The allocation is linear in the world's households: 0.45 ms, 5.9 ms, 73.5 ms — 13x then 12x for 10x.
The `consumed` column is `3 x settlements`, so every settlement consumed exactly its whole store and
none of it was lost or invented, which the harness asserts rather than assuming.

**`derive demand` is much higher here than in the section above, and the reason is the fixture, not
the code.** That section restored its person records in creation order; this one deliberately shuffles
them, so `Persons.find` walks a hash index with scattered buckets and loses the cache locality the
ordered fixture had. Both figures stand: the ordered one is the realistic shape, and this one is the
pessimistic one. Neither is a bug and neither replaces the other.

**The batch is the dominant phase, as it has been for both callers before this one** — and at
100,000 settlements the whole pass is 252 ms with 63 MiB allocated, which is the same
against-the-garbage-collector story the harvest and the meal both reported. The allocation's own
73.5 ms is 30% of the pass.

### The ranking: measured, and then not optimized

The brief asks whether the largest-remainder ranking's `O(H log H)` matters at scale, and asks for it
to be measured before optimizing. The useful experiment holds the **world's total** at 200,000
households and varies the households **per settlement** from 2 to 128, because the ranking is
settlement-local and never sorts across settlements — so the per-settlement size is the only axis it
can possibly be sensitive to. Every settlement is short by one unit, so no settlement's remainders
are all zero and the ranking genuinely runs.

| households/settlement | settlements | total households | allocate with ranking | ns/household |
| ---: | ---: | ---: | ---: | ---: |
| 2 | 100,000 | 200,000 | 66.824 ms | 334 ns |
| 8 | 25,000 | 200,000 | 38.809 ms | 194 ns |
| 32 | 6,250 | 200,000 | 39.777 ms | 198 ns |
| 128 | 1,562 | 199,936 | 46.855 ms | 234 ns |

**A factor of 1.2, not a factor of 64.** Growing the per-settlement household count 64x moves the
per-household cost from 194 ns to 234 ns. The sort's logarithmic factor is visible and it is not
worth a data structure. The 2-household row is the *most* expensive per household, which is the
opposite of a sort problem and is simply the per-settlement fixed cost of building the lists and
records amortized over only two households.

**Nothing was optimized as a result, and that is the finding.** No ration index, no cache, no partial
selection, no counting sort, and no global sort. The one thing that *is* structural — the ranking is
per settlement rather than over the world — is already true of the implementation, and a world of
many small settlements, which is the only shape the model can currently produce since it has no
household-formation policy, cannot be hurt by it. The shape that would hurt is one settlement with a
very large number of households, and that needs a household-formation policy before it can exist.

**An uncontested settlement skips the ranking entirely.** With a store that covers the demand, every
remainder is zero, `remaining` is zero, and the sort is never reached — 6.0 ms for 10,000 settlements
against 17.0 ms one unit short. The abundant case is not paying for an ordering it does not need.
That is a structural claim about the algorithm, and the harness asserts the *correctness* half of it
(every household fulfilled, nothing short) rather than asserting a timing threshold, which is what
[TESTING.md](TESTING.md) says a committed harness should and should not do.

## Measured: the daily food-security write, and the household batch the second caller earned

Recorded 2026-09-26, `MeasureFoodSecurityCostTest`, from the same harness shape as the consumption
and allocation measurements above. Two living members per household and two households per
settlement, so each settlement demands four against a store of three: short, which takes the streak
rule's incrementing branch rather than its resetting one. Household and person records are shuffled
before they are restored, so no id follows iteration order.

Two settlements per thousand is the realistic small-household shape the brief asked for. Each row is
the best of five rounds after warm-up.

| settlements | households | derive demand | build results | streak arithmetic | batched commit | allocation | naive commit | naive allocation | speedup | total pass |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 2.488 ms | 3.775 ms | 0.843 ms | 20.655 ms | 2.51 MiB | 749.708 ms | 1,063.45 MiB | 36x | 27.761 ms |
| 10,000 | 20,000 | 6.188 ms | 4.882 ms | 0.925 ms | 60.582 ms | 21.42 MiB | 95,232.483 ms | 102,003.01 MiB | 1571x | 72.577 ms |
| 100,000 | 200,000 | 90.452 ms | 60.075 ms | 1.443 ms | 666.471 ms | 213.51 MiB | not measured | not measured | not measured | 818.441 ms |

The `results` count equals the household count at every scale, which the harness asserts: a result is
written for every household, fed or not, and a second test drives the fixture and checks that the
streaks really did advance so the timing above is a timing of real work rather than of a no-op.

### The batch is earned a second time, and harder

The naive shape is the same copy-on-write quadratic `Settlements` already pays for in resource
changes, now in a second collection: a loop of single-record household updates rebuilds the whole
`Households` snapshot — the ordered list *and* the membership index — once per household, for
**every** household in the world on **every** day.

At 10,000 households that is **95.2 seconds and 99 GiB** of allocation against the batch's
**60.6 ms and 21.4 MiB**: a factor of **1571**, and two orders of magnitude of memory rather than
one. This is the second real caller of that shape, so `Households.recordDailyFoodResults` is
justified on its own measurements rather than by analogy with the settlement batch.

The 100,000 naive figure is extrapolated and labelled as such rather than measured. It is quadratic,
so it is on the order of hours and a terabyte there, which does not fit in a test run's heap or its
patience — the same treatment the harvest and consumption harnesses give the same shape at the same
size. The batched figure at 100,000 **is** measured, and it is the one that matters.

### Where the cost is, at the largest scale

At 200,000 households the whole pass is 818 ms, and it splits as:

- **666 ms in the commit**, 81%. That is one rebuild of both snapshots, not 200,000.
- **150 ms deriving demand and building results**, 18%. Linear in membership, as measured in
  [ADR-0024](adr/0024-household-consumption.md).
- **1.4 ms of streak arithmetic**, 0.2%. The update rule itself is arithmetic on three fields and is
  never the thing to optimize.

The commit is also the only part that scales with *both* settlement and household count, so it is the
part to look at first if this ever becomes a problem. It is not one now: a full world day at
200,000 households costs less than a second, and the model's other daily passes are the same order.

### The streak rule is not a hot path and the measurement says so

`updateArithmetic` — `afterDay` on every result, with no collection involved at all — is **1.4 ms at
200,000 households**, or about 7 ns per household. It is the same figure at 1,000 and at 100,000
because it is arithmetic on a record with three fields. Worth recording so that nobody later
proposes a smarter streak: there is nothing there to be smarter about.

### The harness's own peak

`restoredWorld` builds 200,000 households and 400,000 people at the largest scale, and this is the
fourth harness in the module to build a fixture that size. They share one test JVM, so their peaks
add up rather than overlapping, and with the default heap the worker ran out mid-suite — reporting a
dead test executor rather than a test that failed, which is a much harder thing to diagnose. The
test task now sets `maxHeapSize = '4g'`, and the harness additionally scopes its read-only world so
only one fixture of a size is reachable at a time. Confirmed by measurement rather than assumed: the
suite passes clean at the previous checkpoint, fails with this harness and the default heap, and
passes with the heap raised. A larger heap cannot make a wrong assertion pass.

## Measured: the shortage episode's arithmetic, added to the same write

Recorded 2026-09-26, the same `MeasureFoodSecurityCostTest` and the same fixture as the section
above, after the household gained a cumulative shortage episode. The table above is left as it was
recorded: it is the same harness, so its `streak arithmetic` column is a like-for-like reading of the
loop that existed before the episode did, and the new table below is the same measurement again with
the episode's cost separated out. Neither replaces the other.

Two columns are new, and the reason for two is that the obvious way to measure this is wrong.

**What does not work: differencing the two commits.** Committing twice to one world, a day apart,
looks like the clean comparison — same world, same data, one of the days accumulates and one starts.
It is not. The first commit into a fresh `Households` pays for the collection's growth, the
first-touch of its two snapshots and the garbage the first pass creates, and a second commit into an
already-warm one does not. The second commit is still printed as the whole accumulating write, and
is deliberately **not** differenced against the first. The numbers show why: at 100,000 the second
commit came out *faster* than the first (412 ms against 500 ms on one run, 615 ms against 449 ms on
another), which says only that warm is cheaper than cold.

**What does work: two loops of the same shape, both walked before either is timed.** `updateArithmetic`
applies each day's result to a household short for the first time, which *starts* an episode;
`accumulateArithmetic` applies the same results to households already carrying a five-day episode,
which *adds* two exact sums and one record. Same call count, same loop, same phase.

Both loops are walked once untimed before either is measured, and that is not tidiness. Measured in
the order written, the first loop came out about **five times** slower than the second — and swapping
the two loops swapped the numbers with them. The cause is the result list, not the arithmetic: at
200,000 households it is several megabytes of records, and whichever loop walks it first pays to pull
it in. Warm each first, and the two figures become stable, correctly signed, and repeatable across
runs. A harness that reported the unwarmed difference would have reported the cache.

| settlements | households | first-day arithmetic | accumulating arithmetic | the episode's share | batched commit | whole pass |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 0.240 ms | 0.339 ms | 0.099 ms | 22.768 ms | 32.462 ms |
| 10,000 | 20,000 | 0.968 ms | 1.277 ms | 0.309 ms | 58.520 ms | 107.118 ms |
| 100,000 | 200,000 | 3.338 ms | 6.525 ms | 3.187 ms | 449.150 ms | 1,218.644 ms |

A second run of the same command gave 0.240/0.339, 0.968/1.277 and 3.640/7.261 ms for the two
arithmetic columns, so the last row is repeatable to within about 10% and the first two to within
noise. The first-day column is also the same column the table above records, and it has not moved:
before the episode existed it read 0.843, 0.925 and 1.443 ms.

### The expectation held, and it held for a boring reason

The brief's expectation was that the episode's arithmetic would be negligible against the immutable
batch commit. It is, and by more than the arithmetic itself explains:

- At 200,000 households the **whole** accumulating update is **6.5 ms**, against a **449 ms** commit —
  1.4% of the commit, and 0.5% of the 1,219 ms daily pass.
- The episode's **additional** cost over the starting branch is **3.2 ms**, or **0.26%** of the pass.
- Per household that is about **16 ns** for the two `addExact` sums and the extra record.

The batch is still the thing to look at, and it is still one rebuild rather than 200,000, and the
naive shape is still three orders of magnitude worse. The episode did not change that, and no index,
cache or second batch mechanism was added — there was nothing to justify one. **The architecture is
unchanged because the measurement said it should be**, which is the only reason it is unchanged.

## Measured: the settlement food-stress view, and the index it did not earn

Recorded 2026-09-26, `MeasureSettlementFoodStressCostTest`. Two households per settlement with two
living members each, one short and one fed so the walk takes both branches of the membership rule,
records shuffled before restore. The figure of interest is the **shipped** query —
`foodStressOf`, what the operator command pays — against the **same derivation handed only the
settlement's own households**, which is the input a settlement-to-household index would provide.

| settlements | households | shipped query | settlement-local derivation | world-wide filter walk alone | allocated |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 2,000 | 108.0–188.5 us | 13.2–22.5 us | 166.2–295.9 us | 1,104 B |
| 10,000 | 20,000 | 458.7–2,869.5 us | 9.1–29.4 us | 174.3–629.7 us | 1,104 B |
| 100,000 | 200,000 | 9.99–21.0 ms | 13.2–21.4 us | 3.25–6.03 ms | 1,104 B |

The shipped-query rows are ranges across four runs because a single query over a 200,000-household
list is small enough to sit inside cache noise; the settlement-local column is the honest one, and
it is **flat**: the derivation is a walk over a handful of households and does not know how big the
world is. 1,104 bytes is one view's allocation, dominated by the drill-down list.

### The conclusion the numbers force

The shipped query's cost is the **world-wide filter**, not the derivation: filtering 200,000
households to find one settlement's two is what turns 20 us of arithmetic into 10–20 ms of query.
An index would remove exactly that filter — and no index was added, because of who calls this.

The only caller is an operator command that asks one settlement once, behind a console command a
human types. Ten to twenty milliseconds there is not a bottleneck, and a settlement-to-household
index would need invalidation on every create, restore and membership change to save a query
nothing else makes. **If a future consequence subsystem needs every settlement's stress every day**,
that caller — a whole-world derivation, per day — is what would earn a batched derivation, and the
settlement-local column is the number it would be compared against. No subsystem reads the view
today, so no whole-world figure is printed: measuring a caller nobody has written is how a number
becomes an argument.

One figure was measured and deliberately **not** printed: the liveness share. It was isolated as the
gap between two derivations differing only in their liveness function, and at min-of-rounds it came
out negative as often as positive — a single query is smaller than the run-to-run noise, so the two
derivations traded places between rounds. The honest statement is that liveness is inside the walk
and not separately measurable at this scale, not a number that changes sign.

## Measured: the demographic-coverage view, and the two indexes it did not earn

Recorded 2026-09-26, `MeasureDemographicCoverageCostTest`. Each settlement carries six identities —
two living members and a dead one in the first household, one living member in the second, an
unhouseholded living identity and an unhouseholded dead one — so every bucket of the view is
non-empty, and the person and household records are shuffled before restore so their ids do not
follow iteration order. The **shipped** query (`demographicCoverageOf`, what the operator command
pays) is timed against its two halves — the world-wide **person filter** by settlement and liveness,
and the world-wide **household walk** that collects the membership classification's input — and
against the same **derivation** handed only the settlement's own people and households, which is the
input a settlement-to-person and settlement-to-household index would provide. Ranges are across two
runs.

| settlements | people | shipped query | person filter alone | household walk alone | settlement-local derivation | allocated |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 6,000 | 137.1–235.6 us | 96.4–169.1 us | 37.0–67.8 us | 3.0–4.8 us | 1,352 B |
| 10,000 | 60,000 | 2.96–3.12 ms | 2.44–2.49 ms | 712.6–765.0 us | 4.2–4.3 us | 1,352 B |
| 100,000 | 600,000 | 59.9–60.2 ms | 45.0–45.9 ms | 14.2–14.5 ms | 7.5–7.8 us | 1,352 B |

The columns add up, which is why they are printed separately: at 100,000 settlements the shipped
query is 45.0 + 14.2 + 0.008 ms, so the world-wide person filter is three quarters of it, the
household walk and member-set build is another quarter, and the derivation itself is single
microseconds at every scale. 1,352 bytes is one view's allocation, and notably it does not grow with
the world: the two walks do not materialize a list, and the member set holds the probe settlement's
own handful of ids rather than the world's.

A third run, 2026-09-27, is recorded rather than folded into the ranges above because its
environment differed: the headless dev server was running in the same session, so the machine was
loaded. It printed 165.1 / 114.1 / 42.8 / 3.0 us at 1,000 settlements, 4.02 ms / 2.91 ms /
1.12 ms / 7.0 us at 10,000, and 52.2 ms / 36.0 ms / 13.7 ms / 7.9 us at 100,000, with the same
1,352 B and the same asserted gap of 96. The widest excursion is the 10,000-settlement shipped
query, above the range above; that is the reason these figures are stated as ranges over runs rather
than as a single number, and it is why an added run is reported beside the old ones instead of
replacing them.

**A third run of the same harness, 2026-09-27, and one recorded change to what it asserts.** The
identity-authority transition ([ADR-0035](adr/0035-demographic-authority.md)) means a world reconciles
its settlements' counts against the living identities as it loads, so the fixture's stale
`population: 100` is now replaced at construction by the four living identities it holds and the view
reads a gap of **0** where it used to read 96. The timings of the query are unchanged in shape —
149.0 us / 3.57 ms / 61.0 ms shipped, 106.1 us / 2.71 ms / 45.1 ms person filter, 40.4 us /
1.01 ms / 15.6 ms household walk, 3.4 us / 8.3 us / 11.4 us settlement-local, and the same 1,352 B
per view — and the assertion that moved is the aggregate, which is now the identity count rather than
the number the file carried. The run is recorded here rather than folded into the ranges above because
the fixture changed, and the row above it is left as it was measured under the old shape.

### Why the filters were not indexed, and who would earn the index

Same conclusion as the settlement food-stress view, and for the same reason. The only caller is an
operator command that asks one settlement, behind a console command a human types, and sixty
milliseconds there is not a bottleneck. A settlement-to-person index and a settlement-to-household
index would each need invalidation on every person commit, create, restore and membership change to
save a query nothing else makes, and [AGENTS.md](../AGENTS.md) rules out carrying one for a future
subsystem that has not been written. **If a future whole-world reconciliation or demographic
subsystem needs every settlement's coverage per day**, that caller and its batched shape are what
would earn the architecture. No whole-world figure is printed here, because no whole-world caller
exists to measure.

## The load-time population reconciliation

Recorded 2026-09-27, `MeasurePopulationReconciliationCostTest`, best of three rounds on the
performance task's 4 GB heap. This is the cost the identity-authority transition added to a load: the
counts a file holds are a projection of the identities beside them, so every load recomputes them
([ADR-0035](adr/0035-demographic-authority.md)). The fixture is the realistic identity mixture with
**every settlement's stored count stale** — each claims `MAX_CAPACITY` while its identities account for
about two hundred people — which is the worst case for the settlement side, because every settlement
disagrees and the reconciliation has to rebuild and report all of them.

Each column is taken with everything else outside the timer: `restore` is the collections built from
the file, `grouping` is `Persons.livingCountsBySettlement()`, `settlementsReconcile` is
`Settlements.reconcileLivingPopulations` over a fresh restore, `transition` is those two, `totalLoad`
is `new WorldSimulation(...)` with the transition inside it beside the *same* load of the same world
with nothing to correct, and `capture` is the persisted document a flush would build.

| identities | settlements | restore | grouping | per identity | settlements reconcile | transition | total load | agreeing load | delta | capture |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 42 | 2.2–2.4 ms | 0.15–0.17 ms | 14.9–16.7 ns | 0.05 ms | 0.20–0.22 ms | 2.6–2.9 ms | 2.5–2.7 ms | +0.1…+0.2 ms | 3.1–3.2 ms |
| 100,000 | 417 | 38.8–42.5 ms | 2.13–2.20 ms | 21.3–22.0 ns | 0.44–0.46 ms | 2.58–2.63 ms | 35.7–40.2 ms | 34.9–41.3 ms | −2.7…+0.8 ms | 37.0–40.6 ms |
| 1,000,000 | 4,167 | 520.8–669.9 ms | 21.0–23.2 ms | 21.0–23.2 ns | 1.65–3.12 ms | 22.7–26.2 ms | 423.4–670.9 ms | 486.5–616.1 ms | −143.5…+67.3 ms | 394.6–608.0 ms |

**The shape is the point, and allocation states it exactly where the clock cannot.** The grouped pass
is linear in identities at a flat ~21 ns each, and the settlement side is linear in *settlements*:

| identities | settlements | allocated by the grouping pass | allocated by the settlement rebuild |
| ---: | ---: | ---: | ---: |
| 10,000 | 42 | 0.06 MiB (**+1,578 B/settlement**) | 0.02 MiB (**+506 B/settlement**) |
| 100,000 | 417 | 0.64 MiB (**+1,616 B/settlement**) | 0.20 MiB (**+500 B/settlement**) |
| 1,000,000 | 4,167 | 6.42 MiB (**+1,615 B/settlement**) | 1.77 MiB (**+446 B/settlement**) |

The per-settlement figures are flat across a hundredfold identity range, which is the acceptance
property: **a cohort of any size costs one settlement record and one map entry per settlement touched,
not one per identity.** The whole transition is 22.7–26.2 ms at the era's declared million-identity
target, against a 617–671 ms load and a 50 ms *flush* budget it does not enter — it is load-time work.

Three things about the columns are worth being explicit about rather than rounding away.

- **The `delta` column is noise, and at two of three scales it is the wrong sign.** It compares two
  nearly identical loads of the same world and is dominated by collection timing: at a million
  identities it reports a *negative* 143 ms, which cannot be a cost. The direct `transition` figure
  above is the measurement; the delta is recorded because leaving it out would have made the table read
  as a clean before-and-after that the run did not produce.
- **The retained-heap comparison is a noise floor, not a number.** A corrected load retains exactly the
  records an agreeing one does — one settlement record *replaced* rather than added — so the difference
  came back −37 KB, +38 KB and +383 KB across the three scales, its sign changing between runs. Printed
  as "0 B" it would be an assertion wearing a measurement's clothes; the exact structural statement
  (same settlement, person, household and history counts, one correction reported per settlement) is
  asserted instead.
- **The capture column is 394.6–608.0 ms at a million identities and contains no part of this work.**
  It is the same order as the load beside it because it is the same amount of document; it is here to
  show the transition is not in it.

## Identity scale: what one identity costs

Recorded 2026-09-27. `MeasureIdentityFootprintCostTest`, `MeasureIdentityPersistenceCostTest` and
`MeasureIdentityDailyCostTest` in the core's performance set, and `MeasurePersonSaveSizeTest` beside
the codec in the adapter's unit tests — see
[the harness audit](TESTING.md#the-harnesses-assertions-audited) for why that one lives there. The measurements exist to answer one question before any architectural direction is
chosen: whether the persistent-person representation can plausibly carry one identity per human at
the scale the project wants. The comparison and the recommendation are in
[ADR-0030](adr/0030-identity-scale-and-demographic-authority.md); this section is the evidence.

**The fixture.** A realistic mixture, held constant across scales: one in five identities dead, three
quarters of the living householded four to a household, two thirds with a known birth — and a birth
fact carrying its own person snapshot for the living among them — a third of the living holding an
occupation with a fifth of those at a workplace building, a fifth in a spouse pair, and a quarter of
the known-birth people naming a parent. Settlements hold
240 identities each. **Built through the real restore path**, because `Persons` is copy-on-write and
a fixture assembled through `create` would spend the whole measurement copying — which is itself one
of the findings below.

**Methodology, and its limits.** Retained footprint is the process's used heap after settling the
collector, read immediately before and after one fixture and nothing else, with the fixture held
alive across the second reading. That is the only retained-size measurement a test process has without
a size-instrumentation library, and it carries the caveats: it includes whatever the allocator and the
collector retained, it cannot separate two structures built in the same step (so the steps are
separated instead), and it is one machine, one JVM and one fixture. The object census counts what is
held, not how much it weighs, and reports counts only — the bytes are the heap deltas beside it. The
heap ceilings were taken by running the same fixture under different `-Xmx` values; the failure points
are recorded because they bound the conclusion better than the passing ones do. Every duration is the
best of several rounds on a freshly restored fixture, or the best of several fresh fixtures where the
measurement consumes the day it measures. **The recorded runs were taken with the headless dev server
stopped**; runs taken with it up are 1.2×–2× slower on the mutating passes, which is why these figures
are best-of-N and why the environment is stated.

### Retained footprint

| identities | records | indexes over them | total | per identity | index share |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 3.0–3.1 MiB | 0.8–0.9 MiB | 3.8–4.0 MiB | 401–417 B | 21–22% |
| 100,000 | 30.7–30.8 MiB | 9.7–10.5 MiB | 40.4–41.3 MiB | 424–433 B | 24–25% |
| 1,000,000 | 307.4–307.5 MiB | 94.6–94.7 MiB | 402.0–402.3 MiB | 421–422 B | 24% |

Linear across the range: the per-identity cost is within 8% of the same figure at ten thousand and at a
million, so the growth shape justifies linear extrapolation and nothing more exotic. The ranges are
across runs, and the million-identity row is the stable one — 402.0 to 402.3 MiB in every run — because
a few hundred kilobytes the collector had not yet released is noise at four hundred mebibytes and is a
couple of percent at four. "Records" is the persisted lists — settlements, people, buildings,
households and history — and "indexes" is everything the collections build over them: the lookup maps,
the creation-ordered copies, the spouse and membership indexes.

### What the content of an identity costs

The same identity count with nothing but an id, a name and a settlement, against the realistic
mixture, and against the mixture with its history and its households removed:

| identities | bare (`sparse`) | no history | no households | detailed | content over bare | history share | household share |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1.9 MiB | 3.3–3.4 MiB | 3.0–3.1 MiB | 3.8 MiB | 196–200 B | 11–12% | 19–20% |
| 100,000 | 21.0–21.2 MiB | 35.5–35.6 MiB | 32.4–32.5 MiB | 39.7–39.9 MiB | 194–196 B | 10–11% | 18–20% |

An identity is roughly half skeleton and half the state hanging off it — and the skeleton is not small
on its own: 211 B for an id, a name, a settlement and the index entry that holds them.

### Where the objects are

Reachable objects from the world's collections, at 100,000 identities. Counts, not bytes: the census
reports what is held and the heap deltas above say what it weighs.

| collection | objects | per identity | largest classes |
| --- | ---: | ---: | --- |
| `Persons` | 675,015 | 6.75 | `Person` 100,000, `PersonId` 145,001, `SettlementId` 100,000, `String` 100,000, `Optional` 93,335, `SimulationTime` 66,667, `Occupation` 26,668, `List12` 16,667, `AtHome` 10,000, `HouseholdId` 10,000, `BuildingId` 6,667 |
| `Households` | 150,006 | 1.50 | `PersonId` 60,000 (members), `ListN` 15,001, `Optional` 15,001, `BuildingId` 15,000, `Household` 15,000 |
| `WorldHistory` | 449,177 | 4.49 | `PersonId` 86,667, `Optional` 66,668, `String` 53,751, `Person` 53,333 (one retained snapshot per birth fact), `PersonBorn` 53,333 |

`PersonId` exceeds `Person` because records do not share by value: a parent list, a spouse link and a
membership list each hold their own instance for the same number. **The record itself is the smallest
thing an identity costs.** The census cannot see inside `java.base` containers — their arrays, nodes
and string bytes are the heap delta rather than the count — and it skips primitive fields, because
reflection would box each one into a phantom object that was never retained.

### What creating one identity at a time costs

One `Persons.create` call per identity, the only shape the model offers a caller that creates as it
goes:

| identities | per identity | total | growth per doubling |
| ---: | ---: | ---: | ---: |
| 1,000 | 27.5 µs | 27.4 ms | — |
| 2,000 | 65.4 µs | 130.8 ms | 2.38× |
| 4,000 | 137.5 µs | 550.1 ms | 2.10× |
| 8,000 | 239.8 µs | 1,918.2 ms | 1.74× |

The per-identity cost grows roughly linearly with the count, which makes the total roughly quadratic:
every single-record commit rebuilds the lookup map and the creation-ordered list. **Extrapolated**
from this shape, a million identities created one call at a time is hours, against 0.49 s for the same
million restored in one pass. That is why the birth transaction, the work routine and the daily food
records are all batched commits, and it is the strongest single constraint on any future demographic
growth pass.

### Creating a cohort in one commit

Measured 2026-09-27 by the committed `MeasureCohortCreationCostTest` (run with `--info`), the best of
three rounds on a freshly built world, with the drafts and the fixture built outside the timer. Both
columns create the same people; only the number of commits differs.

**Two runs of the same harness are recorded, minutes apart on the same machine**, because they
disagreed by up to 2× on absolute time — and because they disagreed by the same factor on both paths,
which is what makes the ratio the finding rather than the milliseconds. Each cell is *first run /
second run*; there is no third number hidden anywhere else.

| | 1,000 | 10,000 | 100,000 | 1,000,000 |
| --- | ---: | ---: | ---: | ---: |
| one cohort, total wall time | 0.2 / 0.1 ms | 2.4 / 1.2 ms | — | **383 / 246 ms** |
| one cohort, per identity | 0.19 / 0.11 µs | 0.24 / 0.12 µs | — | 0.38 / 0.25 µs |
| repeated single creation, total | 71.6 / 34.8 ms | **5,643 / 2,684 ms** | *extrapolated* | *extrapolated* |
| repeated single creation, per identity | 71.6 / 34.8 µs | 564 / 268 µs | *extrapolated* | *extrapolated* |
| ratio between the two paths | 358× / 348× | 2,351× / 2,237× | *extrapolated* | *extrapolated* |
| canonical `Persons` rebuilds | 1 vs 1,000 | 1 vs 10,000 | 1 vs 100,000 | 1 vs 1,000,000 |
| elements those rebuilds carry (derived) | 3.0e3 vs 1.5e6 | 3.0e4 vs 1.5e8 | 3.0e5 vs 1.5e10 | 3.0e6 vs 1.5e12 |
| transient bytes allocated per identity | 317 / 365 B | 309 / 357 B | — | 317 / 365 B |

The absolute figures moved by about 2× between the two runs and the ratios did not move at all (358×
and 348× at a thousand, 2,351× and 2,237× at ten thousand): what is being observed is the machine's
throughput on the day, and the property being measured is how many commits the work costs. That is
also why the baseline stops at 10,000 — the single-record path is quadratic, so 100,000 of them is
five billion element copies — and the larger rows are marked **extrapolated** rather than run. One
row is neither measured nor extrapolated but **derived** from the commit shape: one index entry per
existing person plus two list slots per element, the rebuilt creation-ordered list and the immutable
snapshot taken of it. It is printed beside the measurement so the shape of the curve can be read from
the code as well as from the clock, and at 1,000,000 the two derived counts differ by a factor of
500,000.

Creating a cohort into a world that already holds the same number of people, which is the case the
quadratic path cannot survive at all (first run / second run again):

| existing | cohort | total wall time | per new identity |
| ---: | ---: | ---: | ---: |
| 1,000 | 1,000 | 0.9 / 0.2 ms | 0.86 / 0.25 µs |
| 10,000 | 10,000 | 4.2 / 2.3 ms | 0.42 / 0.23 µs |
| 100,000 | 100,000 | 54.4 / 34.3 ms | 0.54 / 0.34 µs |

The per-identity cost does not grow with the size of the world it lands in, which is the acceptance
property: a hundred thousand new identities in a hundred-thousand-identity world cost 54.4 ms in the
run where ten thousand identities created one at a time cost 5,643 ms. The harness asserts the
property that makes this true — one commit, ids contiguous above the population that was already
there, creation order preserved — rather than a duration, and there is no threshold on the clock.

The harness also asserts what the operation is *not*: every created identity is alive with an unknown
birth time, no parents, no spouse, `UNASSIGNED` occupation, `AT_SETTLEMENT` location and no active
projection, so a harness that measured an operation which had invented a birth or a household would
fail rather than print a number.

### Persistence

Core side, per family of records, best of three rounds:

| identities | document build + validation | `Persons` restore | `Households` restore | history restore | all restore |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1.9 ms | 1.7 ms | 0.4 ms | 0.1 ms | 2.9 ms |
| 100,000 | 39.4 ms | 24.7 ms | 6.9 ms | 1.5 ms | 32.7 ms |
| 1,000,000 | 431 ms | 350 ms | 93 ms | 17 ms | 494 ms |

A save **retains** essentially nothing per identity — 0.01 B, and 2.0–4.4 B where one document wrapper
and its small arrays were not collected before the second reading — because `List.copyOf` returns the
already-immutable list the live model hands it, so the document adds reference holders and no second
copy of anybody. It **allocates** 340–400 B per identity of transient garbage in one validation pass,
which the collector takes straight back. A document that copied a million identities on every save
would be a real cost; it does not.

Adapter side, through the real codec, from the marginal between a 100- and a 1,100-identity document:

| name shape | raw NBT per identity | compressed per identity | encode per identity | decode per identity |
| --- | ---: | ---: | ---: | ---: |
| unique names (`Aulus Verus 1234`) | 201.8 B | 8.5 B | 5.5 µs | 11.4 µs |
| shared short names (`P1`) | 189.3 B | 7.7 B | 6.7 µs | 9.6 µs |

Both encodings are reported because they answer different questions: the raw figure is what the shape
costs to represent and the compressed figure is what a world actually holds, and NBT field names —
which repeat identically in every record — make the second one much the smaller. A string per identity
is the largest single variable, and it is worth only about 13 raw bytes between a unique name and a
shared one at this length. **Cross-checked against a real save**: the development world's
`simulation.dat` is 1,543 bytes compressed and 30,157 bytes uncompressed for 143 identities plus 4
settlements, 2 households and 12 facts — 211 raw and 10.8 compressed bytes per identity, which is
where the two encodings of the fixture land, independently. **Extrapolated** for a world of a million
identities: roughly 200 MB of raw NBT, 9–11 MB compressed, several seconds to encode and a few seconds
more to decode.

### What a day costs

With the production subsystems registered — asserted by id, not assumed. These figures were recorded
with **six**, including the retired `population` step; [the E4.3 re-run](#the-e43-re-run-what-removing-the-legacy-pass-did)
measures the same workload with the five daily subsystems that remain and finds no figure outside its
recorded range, and [the A4.6 re-run](#the-a46-re-run-a-day-that-includes-a-demographic-rule) measures it
with those five plus `fertility`, so the table stands as recorded rather than being rewritten.

| identities | quiet tick | day boundary | work boundary | full in-game day | day per tick | save + load |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 0.09 µs | 3.8–4.1 ms | 0.7–0.8 ms | 8–11 ms | 0.3–0.5 µs | 3.6–7.7 ms |
| 100,000 | 0.09–0.15 µs | 65.8–93.7 ms | 13.4–17.1 ms | 86–139 ms | 3.6–5.8 µs | 62–105 ms |
| 1,000,000 | 0.09–0.12 µs | 973–1,113 ms | 133–152 ms | 1,450–1,613 ms | 60–67 µs | 1,005–1,034 ms |

**A quiet tick costs 0.09 µs at every scale.** Identity count contributes nothing to a tick on which no
subsystem is due, which is the property the whole architectural direction depends on. A whole in-game
day at a million identities is 1.5 seconds, 65 µs amortized over each of its 24,000 ticks, againsta 50 ms tick budget — the day's work is charged to boundaries, not to ticks.

**Ranges are across runs, and the two tables below deserve their spread read honestly.** The quiet-tick
figure is stable to a hundredth of a microsecond because it is the best of five rounds on an unmutated
world. The mutating passes are measured once per freshly restored world, because a consumed day cannot
be measured twice, and they vary by 1.2×–1.6× between runs on the same idle machine — and read higher
still in the full performance suite, where seventeen harnesses share one JVM and one heap. The wide row
is the no-households variant's full day, 40–160 ms, which is a collector pause landing inside a
best-of-two measurement rather than a property of the world; the boundary and work-pass columns beside
it are the stable part of that row.

### What a day scales with

At a fixed 100,000 identities, three variants of the same population:

| variant | households | laborers | day boundary | work boundary | full day |
| --- | ---: | ---: | ---: | ---: | ---: |
| realistic | 15,000 | 16,667 | 65.8–93.7 ms | 13.4–17.1 ms | 86–139 ms |
| no households, same people and occupations | 0 | 16,667 | 43.0–64.1 ms | 1.7–2.8 ms | 40–160 ms |
| no households and no occupations | 0 | 0 | 17.1–33.2 ms | 0.9–1.4 ms | 20–31 ms |

The identity count is identical in all three rows. Removing households halves the day boundary and cuts
the work-routine pass by a factor of eight; removing occupations as well takes the day down to a
quarter. **A day scales with households, settlement structure and living members, not with identity
count** — a demographic model that adds identities without adding households adds no daily cost at all.

### The E4.3 re-run: what removing the legacy pass did

Recorded 2026-09-27, the whole `:simulation:performanceTest` task on the same idle machine as the
sections above, with the development server stopped. E4.3 retired `PopulationSubsystem`, so the
deployed set **as of that date** was `subsistence-drift`, `building-construction`, `work-routine`,
`food-production`, `household-consumption` — five, asserted by id in `MeasureIdentityDailyCostTest` and
`MeasureDirtyStateCostTest` exactly as before, so the comparison below is the removed subsystem and
nothing else. A4.6 later added a sixth to both the server and the harnesses; the table here is left
reading as the five-subsystem measurement it was, and the sixth is measured in the next section. This
is a re-run of two harnesses, not a campaign: the one question is whether deleting a daily pass left
work behind that nothing replaced.

| identities | quiet tick | day boundary | work boundary | full in-game day | day per tick | save + load |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 0.08 µs | 3.9 ms | 1.0 ms | 8 ms | 0.3 µs | 3.6 ms |
| 100,000 | 0.09 µs | 65.3–93.8 ms | 2.4–23.5 ms | 62–129 ms | 2.6–5.4 µs | 35.2–60.8 ms |
| 1,000,000 | 0.11 µs | 1,059.8 ms | 173.6 ms | 1,694 ms | 70.6 µs | 927.7 ms |

**The honest reading: this removes work and the removal is not measurable against the run-to-run
spread.** Every figure above lands inside or at the edge of the range recorded with six subsystems —
the million-identity day boundary at 1,059.8 ms against a recorded 973–1,113 ms, the full day at
1,694 ms against 1,450–1,613 ms, which is the 1.2×–1.6× variance this page already states for
mutating passes rather than a signal. The reason is structural, not statistical: the retired step was
O(settlements) with no per-identity work, and the page's own finding is that **a day scales with
households, settlement structure and living members, not with identity count** — 4,167 settlements
beside a million identities are a rounding error in a day boundary already spent on 150,000
households. No new work appeared: the quiet tick is still tenths of a microsecond, and nothing else
runs at a day boundary that did not run before.

**The dirty-state table is unchanged, which is the more precise statement.** `MeasureDirtyStateCostTest`
still reports a day boundary dirtying **2,125 / 21,250 / 212,500** records at 10,000 / 100,000 /
1,000,000 identities, because the settlements the retired step rewrote were already dirty from
subsistence drift and the families this workload touches are households and people, neither of which
the step ever moved. The table's row label drops `population` accordingly; the number does not move.

**The million-identity target is unaffected.** E4.3 adds no allocation, no per-tick work and no
load-time work — the load reconciliation it leaves alone is unchanged — so the era's declared
million-identity target remains supported by the evidence already recorded here.

### The A4.6 re-run: a day that includes a demographic rule

Recorded 2026-09-28, `MeasureIdentityDailyCostTest` on the same machine and the same 4 GiB heap, after
A4.6 registered `fertility` in the server **and in both harnesses**. Until this run the harnesses'
asserted id list had drifted to five while the server registered six, so the page's "the production
subsystems registered — asserted by id, not assumed" had quietly stopped being true of the set that
actually runs; the assertion is restored to the production list rather than the production list being
described down to the harnesses.

A full in-game day is 24,000 ticks and a fertility window is **720,000**, so a one-day measurement
contains no fertility work at all and the sixth subsystem does not appear in this table. That is the
correct result, not a missing row: the rule is due once per thirty in-game days, and the only place
its cost is visible is in
[the whole-window measurement](#measured-one-complete-fertility-window-end-to-end). `IdentityScaleFixture`
holds no canonical pair, so even when the window does arrive it adds only its floor — a
whole-population discovery pass that finds nothing and proposes nothing.

| identities | quiet tick | day boundary | work boundary | full in-game day | day per tick | save + load |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 0.15 µs | 6.0 ms | 1.6 ms | 15 ms | 0.6 µs | 6.5 ms |
| 100,000 | 0.10–0.11 µs | 75.6–85.5 ms | 14.6–18.9 ms | 94–137 ms | 3.9–5.7 µs | 67–96 ms |
| 1,000,000 | 0.10 µs | 1,079.1 ms | 161.6 ms | 1,872 ms | 78.0 µs | 1,033.8 ms |

**The sixth subsystem is invisible to a one-day measurement, and that is the finding.** At a million
identities its floor is 19.8 ms per window and a window is thirty in-game days, so the true daily
amortisation is **≈ 0.66 ms per in-game day** — 0.03% of a 1,872 ms day, and two orders of magnitude
below the 1.2×–1.6× run-to-run variance stated above. A world with real candidate pairs pays more at
the boundary itself: the same 1M population with a fifth of its people paired measured a whole window
at [265.3–529.5 ms](#measured-one-complete-fertility-window-end-to-end) across three same-day runs.
**The number to plan against is the boundary figure, not the daily one**, because the cost is charged
entirely to a tick that happens once every ten real hours.

**A confirming re-run of this same table after the correction read 1M full day = 2,323 ms** against the
1,872 ms above — the 1.2×–1.6× spread this page already records, and a useful check on the claim above:
the sixth subsystem is in both runs and neither one contains any fertility work, because a 720,000-tick
cadence does not fall inside a 24,000-tick day.

**The quiet tick is unchanged at 0.10 µs**, which is the property that matters: a demographic rule
that only runs on its own boundary costs an ordinary tick nothing, and that is why the cadence was
chosen before the constant was.

`MeasureDirtyStateCostTest` was corrected the same way, and its table is **unchanged to the record**:
the day boundary still dirties 2,125 / 21,250 / 212,500 records at 10,000 / 100,000 / 1,000,000
identities, exactly as [the E4.3 re-run](#the-e43-re-run-what-removing-the-legacy-pass-did) recorded.
That is a positive result rather than a null one — a rule that runs on its cadence, walks a million
people and decides to create nobody dirties nothing at all, which is the property a save-interval
design needs.

### The practical ceiling on this machine

The fixture built under a fixed heap, which is how a heap budget becomes an identity budget:

| `-Xmx` | built | retained | outcome |
| ---: | ---: | ---: | --- |
| 512 MiB | 1,000,000 | 400 MiB | built |
| 512 MiB | 1,500,000 | — | `OutOfMemoryError` |
| 1 GiB | 2,000,000 | 792 MiB | built |
| 1 GiB | 3,000,000 | — | `OutOfMemoryError` |
| 2 GiB | 4,000,000 | 1,574 MiB | built |
| 2 GiB | 5,000,000 | — | `OutOfMemoryError` |

Between 413 and 422 B per identity at every one of those sizes, so the ceiling is linear and the
boundary is where the retained world plus one build's transient allocation stops fitting. The pattern
is about 2,000 identities per MiB of heap, or **~500 B of heap headroom per identity**, measured rather
than assumed. For scale, a live development server with 143 identities, no players and 25 loaded
chunks holds 320 MiB of a 4 GiB heap — **derived**, not measured on hardware that was not tested, the
arithmetic that leaves is: a 1 GiB heap about 1.4 million identities, 2 GiB about 3.6 million, 4 GiB
about 7.5 million, each before the rest of the server's own use is counted. Those are arithmetic on two
measured numbers and are labelled as such.

### Deriving a settlement's population two ways

Recorded 2026-09-27, `MeasurePopulationDerivationCostTest`. [ADR-0035](adr/0035-demographic-authority.md)
decides that a settlement's aggregate population becomes a derived count of the living identities that
belong to it, which leaves one question to the transition: how the derivation is computed. Two shapes are
possible, and the fixture is the realistic mixture restored through the real load path at each scale. The
**grouped** shape walks the identities once and looks up each one's settlement; the **per-settlement**
shape is what the only query that exists today, `demographicCoverageOf`, does — walk every identity,
count the living ones naming this settlement — applied to every settlement in turn. Ranges are across two
runs; the per-settlement shape is measured to 100,000 identities and its last row is arithmetic from the
measured cost per comparison, labelled as such.

| identities | settlements | grouped | per identity | per-settlement | per identity | ratio |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1,000 | 5 | 17.3 / 17.0 µs | 17 / 17 ns | 40 / 29 µs | 40 / 29 ns | 2× |
| 10,000 | 42 | 117 / 89 µs | 12 / 9 ns | 1.4 / 2.0 ms | 145 / 200 ns | 12–22× |
| 100,000 | 417 | 3.5 / 2.0 ms | 35 / 20 ns | 812 / 543 ms | 8.1 / 5.4 µs | **232–272×** |
| 1,000,000 | 4,167 | **32.1 / 19.7 ms** | 32 / 20 ns | **~92 / ~40 s** *(extrapolated)* | — | ~2,000–2,900× |

The two shapes agree settlement by settlement and both equal the settlements' own stored populations, at
every scale, and the dead are counted nowhere — asserted, not printed, so a pass that counted the dead or
skipped a settlement fails the run. The per-identity cost of the grouped shape settles around 20–32 ns,
which is a memory-latency figure rather than an arithmetic one: at the largest scale the walk is chasing
`Person` records and their settlement ids through a heap far larger than any cache.

**What the numbers force.** The per-settlement shape costs the world once per settlement, and at the era's
declared capacity target that is tens of seconds against the grouped shape's few tens of milliseconds — so
it stays where it already is, an operator command that asks about one settlement, and a whole-world
derivation must be one traversal. The grouped shape's ~20–32 ms is a *load-time* cost, which is where the
transition put it — [`new WorldSimulation(...)` recomputes every count as it loads](#the-load-time-population-reconciliation) — and it belongs there:
added to the save path's capture it would be four to six times the 4.47 ms capture and would eat 40–64% of
the declared 50 ms flush budget for a number the flush does not need, since the flush already captures the
identities themselves.

**No index is proposed by this and none is needed.** The grouped shape holds one position index per
*settlement* — 4,167 entries at the target — and no per-person structure at all. The settlement-to-person
index stays deferred on its recorded trigger ([ADR-0029](adr/0029-demographic-coverage.md),
[0035](adr/0035-demographic-authority.md)).

### Why nothing was indexed and nothing was optimized

The same conclusion as the two views before this one, with more force behind it. There is no
production caller that scans a million identities on a tick: the model's per-tick cost is zero at every
scale measured, the daily passes are charged to households and settlements, and the operator command
that reads one settlement's coverage is a human typing. A settlement-to-person index would need
invalidating on every person commit — which, as the commit table shows, is already the expensive shape
— to save a query nothing makes. **If a whole-world demographic or reconciliation pass is built, that
caller earns the index**, and the settlement-local figure in the earlier section is the number it would
be compared against. No prediction, no structure-of-arrays, no primitive collections, no alternative
GC: the measurement says the cost is in the representation and the persistence cadence, and neither is
fixed by a faster collection.

What the evidence does say should change, in order, is [ADR-0030](adr/0030-identity-scale-and-demographic-authority.md):
identity creation in cohorts (already the pattern, now with a size attached), sparse rather than
universal detail, and incremental persistence before the identity count reaches the millions — because
the whole-world save every minute is the first thing that breaks, and it breaks before memory does.

## The durability pipeline, and what one save rewrites

Recorded 2026-09-27 with no development server running. `MeasureDirtyStateCostTest` in the core's
performance set, `MeasureSavePipelineCostTest` and `MeasureShardedSnapshotCostTest` beside the codec in
the adapter's unit tests, all over one shared realistic mixture (one in five identities dead, three
quarters of the living householded four to a household with a home, two thirds with a known birth and a
birth fact, a third with an occupation). This answers the question ADR-0030 left open — *how much of a
world is logically different between two autosaves, and what does the whole-world format pay to write
it?* The architecture this implies, and the thresholds that should trigger it, are in
[ADR-0031](adr/0031-persistence-scale.md); this section is the evidence.

**Method, and its limits.** The codec stages use the real codec, the real gzip and the real durable
write — `IOUtilities.writeNbtCompressed`, a temporary file, a force and an atomic rename, which is the
same call the server makes. The dirty counts come from the core driving the deployed production subsystems
on a restored world and comparing the canonical collections element by element afterwards, which is
exactly the comparison a delta format would have to make. The shard prototype is a *model of a format*,
not a format: the shard key, the manifest contents and the fact that only the person family is sharded
are modelled, while the payloads, the gzip and every write are real. Durations are the best of several
rounds; the recorded runs are ranges across runs because a single round is not a number. One machine,
one JVM, one fixture, and one filesystem whose fsync cost turns out to matter — all of which bound the
conclusions.

### One save, stage by stage

Each stage is what production actually does at that point: the document is `SimulationData`'s
construction and cross-validation, the encode and the document together are what blocks the server
thread in `collectDirtyTagsToSave`, and the durable write is the temporary-file-plus-rename that runs
on NeoForge's I/O pool and does not block the tick.

| identities | records | document | encode | raw bytes | compressed | durable write | read + decode | restore |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 18,393 | 12.9–25.0 ms | 20.1–43.1 ms | 3.99 MB | 232 KB | 73–102 ms | 77–138 ms | 18–35 ms |
| 100,000 | 183,933 | 52–76 ms | 316–322 ms | 39.9 MB | 2.28 MB | 720–799 ms | 645–725 ms | 48–53 ms |
| 1,000,000 | 1,839,333 | 524.9 ms | 3,784.0 ms | 398.9 MB | **22.78 MB** | 6,772.5 ms | 9,584.0 ms | 400.0 ms |

| identities | whole save | per identity | raw bytes per identity | compressed per identity | allocation per save |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 115–156 ms | 11.5–15.6 µs | 398.9 B | 23.21 B | 58.9–60.4 MiB |
| 100,000 | 1,088–1,197 ms | 10.9–12.0 µs | 398.9 B | 22.83 B | 594–598 MiB |
| 1,000,000 | **11,081 ms** | **11.08 µs** | 398.9 B | **22.78 B** | **6,054 MiB** |

Linear across the range, which is what justifies extrapolating it and nothing more. Three things stand
out. **The server-thread half is 4.31 s at a million identities** (524.9 ms of document plus 3,784 ms
of encode), so a single 50 ms tick of stall is already reached at about **11,600 identities** — today's
development world has 143 and pays 0.6 ms. **One save allocates 6.05 GiB of transient garbage** at a
million identities, fifteen times the raw payload, because the world becomes an NBT tree and is then
compressed. And **a restart reads and decodes in 9.58 s**, which is a load-time cost the same
representation pays.

The marginal cost of one record of each family, measured as the difference between two documents that
differ by a thousand of them (so gzip's own header and block structure cancel):

| family | raw bytes | compressed bytes | encode | decode |
| --- | ---: | ---: | ---: | ---: |
| person (id, name, settlement, life state, location, occupation) | 188.0 | 4.97 | 1.6–5.0 µs | 1.9–15.9 µs |
| household (four members, no home) | 111.0 | 15.74 | 1.3–3.4 µs | 3.3–5.8 µs |
| settlement (with its resource ledger) | 210.0 | 10.96 | 1.3–4.2 µs | 3.6–9.2 µs |
| birth fact (carrying its own person snapshot) | 250.9 | 5.51 | 1.8–2.7 µs | 3.2–4.7 µs |

These are *record* costs, not the whole-identity cost the earlier table gives: the earlier
`MeasurePersonSaveSizeTest` marginal of 201.8 raw / 8.5 compressed bytes per identity is a person-only
document whose people carry the optional content (birth times, parents, occupations) this family figure
deliberately strips out. Read them together, not interchangeably.

### What one save rewrites, and what actually changed

`MeasureDirtyStateCostTest` ticks a restored world through each workload and counts how many records
are logically different afterwards, by family. The quiet case is the control and is asserted to change
nothing; every other case is asserted to dirty the family it exists to exercise.

| workload | 10,000 | 100,000 | 1,000,000 | share of all records |
| --- | ---: | ---: | ---: | ---: |
| quiet interval (1,200 ticks, no person-touching boundary) | 0 | 0 | **0** | 0% |
| routine boundary — the population goes to work | 84 | 834 | 8,334 | 0.45% |
| routine boundary — the population goes home | 583 | 5,833 | 58,333 | 3.16% |
| day boundary — drift, production, consumption, food security | 2,125 | 21,250 | **212,500** | **11.51%** |
| birth | 3 | 3 | 3 | 0.0002% |
| death | 2 | 2 | 2 | |
| occupation change, location change, resource credit | 1 each | 1 each | 1 each | |

The world behind the dirty-state table holds 1,845,834 records at a million identities — 1,000,000
people, 537,500 history facts, 150,000 households, 154,167 buildings and 4,167 settlements — and the
current format rewrites **all of them, in full, for any change at all**. (The pipeline table's
1,839,333 is the adapter fixture's own count for the same identity count; the two differ because the
two fixtures pack identities into settlements at different densities, which is exactly why every
figure in this page names the fixture it came from.) The amplification column below is **arithmetic over two measured
columns**, the whole-file size and the marginal bytes of what changed; it is not itself a measurement:

| at 1,000,000 identities | records changed | bytes the change occupies | bytes rewritten | amplification |
| --- | ---: | ---: | ---: | ---: |
| one occupation change | 1 | 5 B | 22.78 MB | ~4.6 × 10⁶ |
| a work-start boundary | 8,334 | 41 KB | 22.78 MB | ~550 × |
| a day boundary | 212,500 | 2.70 MB | 22.78 MB | ~8.4 × |
| a quiet interval | 0 | 0 B | 22.78 MB | undefined |

The same table is what a dirty-region format would be measured against, and it is the reason to care:
the amplification grows with the world, so a bigger world pays *more* per change, not less.

### What bounded shards cost and buy

`MeasureShardedSnapshotCostTest` shards the person family of a 10,000-identity world — real encoded
records, real durable writes, a real manifest — and measures what a save of a changed subset rewrites.
The whole person payload is 112.9 KB compressed. "Touched" is how many distinct shard files a change
lands in; the worst case is one changed record per shard, and the expected column is the measured
complement of every record landing in a different shard.

| records per shard | shards | files | payload | manifest | one dirty record | 100 dirty | 1,000 dirty |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 100 | 101 | 163.6 KB | 548 B | **2.2 KB · 52×** | 164 KB · 0.7× | 164 KB · 0.7× |
| 1,000 | 10 | 11 | 118.8 KB | 157 B | 12.0 KB · 9.4× | 119 KB · 0.9× | 119 KB · 0.9× |
| 10,000 | 1 | 2 | 112.9 KB | 104 B | 113 KB · 1.0× | 113 KB · 1.0× | 113 KB · 1.0× |

The ratio is against the whole person payload in one file, and below it are three measured costs that
together pick the shard size:

- **Small shards compress worse.** The same records as one payload are 112.9 KB; as a hundred shards,
  163.6 KB — **+45%**, because each shard pays its own gzip header and loses the shared dictionary. At
  a thousand records per shard the loss is +5%.
- **A durable write costs the same whatever its size.** Writing all 101 files takes 538 ms; writing
  the 11 of the larger layout takes 97 ms. The ~4.5 ms per file is fsync and rename, so 100 touched
  shards is ~450 ms against ~50 ms for the same bytes in one file — at a day boundary, where most
  shards are touched, that is *worse* than the single file.
- **The manifest is nearly free**: 157 bytes for 10 shards, 548 for 100 — and it is the commit point
  that makes a sharded format crash-consistent without a log.

Read side, for completeness: reading and parsing every shard of the 1,000-record layout takes 13.8 ms
and of the 100-record layout 31.9 ms, against 11.4 ms for the same records in one file. Files cost on
the way in as well as the way out.

### When the current cadence stops being acceptable

**Extrapolated** linearly from the measured 11.08 µs per identity for a whole save and 4.31 µs of
server-thread stall per identity. The growth shape is linear across three measured scales, which is what
justifies extending it; the numbers below are not measured at those identity counts.

| identities | server-thread stall | whole save | share of a 300 s autosave interval |
| ---: | ---: | ---: | ---: |
| 11,600 | 50 ms — one tick | 129 ms | 0.04% |
| 270,000 | 1.16 s | 3.0 s | 1% |
| 1,000,000 | 4.31 s | 11.08 s | 3.7% |
| 1,350,000 | 5.8 s | 15 s | 5% |
| 2,700,000 | 11.6 s | 30 s | 10% |
| 5,400,000 | 23.3 s | 60 s — the glue's own interval | 20% |
| 27,000,000 | 116 s | 300 s — the autosave interval | 100% |

Saving less often is not one of the remedies on the table: it trades a measured cost for an unstated
crash-loss policy, and the current cadence exists precisely because losing a few minutes of simulation
is acceptable and losing more would not be.

### The server-thread stall, and what removing it costs

Recorded 2026-09-27 with no development server running. `MeasureSnapshotCaptureCostTest` in the core's
performance set, and `MeasurePreparedSaveCostTest` with its prototype worker beside the codec in the
adapter's unit tests, at 10,000, 100,000 and 1,000,000 identities. This is the evidence behind
[ADR-0032](adr/0032-save-stall.md): the server-thread encode is the first persistence limit, and the
question is whether it can leave the thread without the file changing.

**Can one generation be captured, and is it really frozen?** Capturing is taking the list instances
the world is holding, the clock and the seed — no record is copied. Against the same run's full save:

| identities | capture | records | per record | validate the document | encode (server thread) | encode ÷ capture |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 12.3–29.3 µs | 18,459 | 0.7–1.6 ns | 3.4–47.7 ms | 26.4 ms | ~900–2,100× |
| 100,000 | 146.4–275.1 µs | 184,584 | 0.8–1.5 ns | 44.8–123.4 ms | 310.6 ms | ~1,100–2,100× |
| 1,000,000 | **4.2–5.0 ms** | 1,845,834 | 2.3–2.7 ns | 416.1–763.0 ms | 3,557.2 ms | ~700–850× |

The capture and validation columns are ranges across runs; the encode column is the adapter's recorded
run at the same identity counts. Validation varies more than the work itself does because it is the
stage that allocates the most, so it inherits the collector's timing.

Every collection is handed over by reference — the harness asserts the captured lists *are* the
instances the world holds — except **history**, whose `all()` is a defensive `List.copyOf`: at a
million identities the fact list alone is 4.6 ms of the 4.2 ms, so capture is constant for every family
but history and is where a future change would make it constant everywhere.

Immutability is asserted, not assumed. A structural fingerprint over every reachable record is taken,
the world then runs a full in-game day plus one of every domain change the model has (birth, death,
occupation, location, resource credit), and the fingerprint is unchanged — while a capture taken
afterwards differs, and the person born after the capture is absent from it. The outer lists, nested
parent and member lists and a settlement's ledger are all asserted to refuse mutation.

**What holding a generation costs is the records that were superseded, and that is counted by
identity.** One in-game day leaves the capture pointing at **2,209 records the world has moved past at
10,000 identities and 22,084 at 100,000** — 12% of all records, which is the same day-boundary figure
the dirty-state table reports, arrived at by reference rather than by equality.The byte cost of that set is **only weakly resolvable** by this harness's process-level heap delta, and
the attempt is recorded rather than dressed up: the same day run twice without a held generation differs
by ±64–73 KB, and the run *with* one has come out as much as 995 KB *below* the baseline — a physically
impossible result, which says the method's error dominates the effect at ten thousand identities. At a
hundred thousand the delta does clear the band (781 KB, 35.4 bytes per superseded record), and it is
reported as corroboration rather than as a measurement, because the same method has already produced an
impossible sign at the smaller scale. The cost is therefore bounded by
arithmetic over the per-record sizes measured above (110–210 bytes for the families a day touches)
against a 40 MB live model at 100,000 identities: single-digit megabytes, not a second copy of the
world. A GC-accurate retained-size tool is what would replace this, and the project has not adopted one
([ADR-0030](adr/0030-identity-scale-and-demographic-authority.md)).

**What each candidate pays on the server thread, per save.** A is today's path; B hands a background
encoder a frozen generation and keeps the encoded tag; D writes a candidate file in the background and
promotes it by rename; E is the encoded-record cache ADR-0031 left open.

| identities | **A** build + encode | **B** hand off *(handoff only)* | **D** hand off + promote *(capture excluded)* | **E** scan + assemble |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 43.7 ms | 0.6 µs | 0.6 µs + **836 µs** | 6.9 ms |
| 100,000 | 393.0 ms | 0.5 µs | 0.5 µs + **1,029 µs** | 8.6 ms |
| 1,000,000 | **4,126.4 ms** | **1.0 µs** | 1.0 µs + **1,096 µs** | **55 ms** |

**Correction, 2026-09-27 — those two rows measure the handoff and not the capture.** The harness timed
`PreparedSaveWorker.request` on a trivial encoder with a one-record fixture, and handed over a
`SimulationData` it had *already built*, so the generation capture was in neither figure. The capture is
the table three sections up: **12–29 µs at 10,000, 146–275 µs at 100,000, 4.2–5.0 ms at 1,000,000**
identities. The complete server-thread share of B and D is therefore the capture plus the handoff —
**4.5 ms at a million identities**, not 1.0 µs, and the omitted stage is about four thousand times the
number the rows reported. The recommendation is unaffected, and it is worth being explicit about why:
4.5 ms against 4,126 ms of encode is still 9% of one 50 ms tick against 82 ticks of stall, and the
capture is still about a thousandth of the encode it replaces. What the correction sets is the *floor*:
the capture cannot leave the authoritative thread, so 3.9–4.5 ms at a million identities is the least a
non-flushing save can cost until history's defensive copy is removed — which is why the production
figures below report capture and handoff separately rather than as one number.

The handoff is a synchronised field assignment and a wake-up, and the promotion is one atomic rename —
neither grows with the world. What the worker pays instead is the same as today's whole save minus the
stall: document 569.2 ms, encode 3,557.2 ms and a durable write of 6,575.2 ms at a million identities,
all off the tick. The promoted file is asserted byte-identical to what the synchronous path writes and
asserted to decode to the world that prepared it; `commitAtomic=true` records that the rename was a
real atomic move on the measured machine.

**What each candidate retains**, which is what disqualifies two of them:

| identities | prepared document retained | per identity | **E** cache retained | per identity |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 12.3 MiB | 1,286 B | 6.6 MiB | 687 B |
| 100,000 | 124.4 MiB | 1,304 B | 66.1 MiB | 693 B |
| 1,000,000 | **1,271.2 MiB** | **1,333 B** | **673.9 MiB** | **707 B** |

For scale: this fixture's *live* records cost 421–433 bytes per identity (ADR-0030) and its raw document
is 398.9 bytes per identity, so a retained encoded document is **three times the model** and a retained
record cache is another 674 MiB on top. The decoded document is a tree of 22.5 nodes per identity. The
cache's other two measured costs are smaller: a reference-comparison invalidation scan is 0.021–0.116 µs
per identity (21.3 ms at a million) and assembling the document from cached tags is 34.1 ms — both
proportional to the world, which is why the cache removes neither the pass nor the memory.

**Queue, fencing and shutdown**, with the encoder deliberately held open: fifty generations fired at a
worker stuck on its first encode leave it holding **two** (the active one and the newest request), with
**48 coalesced away** and only two encodes performed — the newest request is the one published. A drain
with nothing outstanding costs **0.07 ms**; the three policies for a newest generation that is not ready
are measured separately, and the one the prototype takes (encode it on the caller's thread) costs one
full encode — 29–42 ms at 10,000 identities, and the measured 3,557 ms of encode at a million — in
exchange for not committing a world one generation old.

### What the production path costs, capture included

Recorded 2026-09-27 with no development server running, by `MeasurePreparedPersistenceCostTest` in the
adapter's unit tests: the **production** `SimulationPersistenceService` over the production
`CodecSavePreparer`, on the same `SavePipelineFixture`, at the same three identity counts, with a real
`WorldSimulation` behind the capture rather than a pre-built document. This is the evidence behind
[ADR-0033](adr/0033-prepared-monolithic-persistence.md), and it is the corrected accounting of the
table above: capture and handoff are separate rows because conflating them is exactly the error that
made the previous table's server-thread share wrong by four thousand times at a million identities.

| identities | records | capture | capture + validate | **request** (capture + handoff) | handoff alone | prepare (validate + encode + gzip + force + write) | promote (rename) | fallback (prepare here + rename) |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 18,393 | 10.9 µs | 18.4 ms | **15.8 µs** | 4.9 µs | 123.5 ms | 922 µs | 132.3 ms |
| 100,000 | 183,933 | 175.4 µs | 38.4 ms | **157.7 µs** | −17.7 µs | 1,170.2 ms | 1,034.5 µs | 981.7 ms |
| 1,000,000 | 1,839,333 | **3,927 µs** | 350.9 ms | **4,467.5 µs** | 540.3 µs | **14,676.4 ms** | **1,025.8 µs** | 10,932.9 ms prepare + 3,715.9 µs rename |

How to read it:

- **The server thread's share of a request is the capture.** 15.8 µs at 10,000 identities, 157.7 µs at
100,000, 4.47 ms at 1,000,000 — against 4,126 ms of encode that no longer happens there. The handoff's
own cost is in the noise, and the negative entry at 100,000 is two independent microsecond-scale
measurements subtracted from each other, which is a statement about the fixture's resolution rather
than about the code.
- **The flush's share is one rename, and it does not grow.** 922 µs / 1,034 µs / 1,026 µs at the three
scales: a promoted candidate is the same operation whatever the file weighs, because it is a move and
not a copy. The `fallback` column is what a flush pays when nothing fresh was prepared — one
preparation on the calling thread plus the same rename — and it is the price of never committing a
stale world by accident.
- **The capture is now the floor, and history is the reason.** 3.9 ms of the 4.47 ms request at a
million identities is history's defensive `List.copyOf` (the section above attributes 4.6 ms of the
4.2–5.0 ms capture to it). A read-only view instead of a copy would make the authoritative thread's
share of a save independent of the world; it is a core accessor change, it is not in this checkpoint,
and it is recorded as the first item that would update ADR-0033.
- **Nothing here says total save throughput improved.** The worker does the same validation, encoding,
compression, `force` and write as before, and the file is the same size; the capture and the promotion
are the only server-thread stages left. Write amplification remains untouched and deferred to
sharding ([ADR-0031](adr/0031-persistence-scale.md)), which should reuse this capture/prepare/commit
boundary rather than bypass it.

A world can also see how its own persistence is doing: `/citystates status` reports the four
generations plus promoted / fallback / failed counts, so a world where the worker is behind (`prepared`
behind `requested`) or where every flush is falling back (`fallbacks` growing) is visible rather than
inferred from a slow save.

### The Roadmap I freeze re-run (F5)

Recorded 2026-09-27 by the same harness, with no development server running, after every campaign's
work had landed: `MeasurePreparedPersistenceCostTest` at all three identity counts, on the documented
6 GB worker heap. This is the closing measurement of the era's criterion 7, and it is here to check
that a claim first measured while Campaign E was still open is still true of the code the era closes
with. The recorded figures above are kept rather than replaced; the two sets are the same
measurement at two moments.

| identities | request (capture + handoff) | promote (rename) | prepare (background) | fallback (prepare here + rename) |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | **12.5 µs** (was 15.8) | 823.1 µs (was 922) | 227.5 ms (was 123.5) | 103.3 ms + 643.0 µs (was 132.3 ms) |
| 100,000 | **105.3 µs** (was 157.7) | 997.2 µs (was 1,034.5) | 1,125.1 ms (was 1,170.2) | 1,086.4 ms + 889.3 µs (was 981.7 ms) |
| 1,000,000 | **5,401.0 µs** (was 4,467.5) | **994.4 µs** (was 1,025.8) | 17,231.5 ms (was 14,676.4) | 12,107.5 ms + 3,564.8 µs ≈ **12.11 s** (was 10.94 s) |

The reading, stated in the order it matters:

- **The authoritative thread is still well inside the declared budget at the target.** 5.40 ms at a
million identities against the 50 ms flush budget — 11%, where the recorded run was 9%. The
progression 12.5 µs → 105.3 µs → 5.40 ms is the capture, and nothing else: the handoff alone is
sub-microsecond below a million.
- **The commit is still one rename, and still flat.** 823 µs / 997 µs / 994 µs. A promoted candidate
costs the same whatever the file weighs, because it is a move rather than a copy, so this column is
the one the era can state most confidently.
- **The two larger numbers moved by 1.17× and 1.21×, which is the variance this page already states
  rather than a regression.** The background preparation (14.7 s → 17.2 s) and the fallback
  (10.9 s → 12.1 s) are single mutating measurements on a shared machine, and the page's own rule is
  that such passes vary by 1.2×–1.6× between runs. Both are still the same operations at the same
  order of magnitude, and the direction of the difference is not attributable to any change in the
  code the campaigns landed: E4.3 *removed* the only per-day whole-world pass there was.
- **The fallback is still the fallback.** ≈ 12.1 s for a flush that has nothing fresh prepared, which
  is one full validation, encode, compression, `force` and write on the calling thread. The era's
  guarantee is about the *prepared* path; this figure is why the mode is named, measured and
  counted rather than assumed away.

**One limit of this evidence, recorded rather than glossed.** The service's own synchronous fallback
branch — `commitForFlush` returning `SYNCHRONOUS` with the real preparer — is asserted through the
live service at 10,000 and 100,000 identities, where the harness holds the worker out of the way and
checks what the flush does (it printed `fallbackThroughService=true` at both). At 1,000,000 that
assertion is deliberately **not** run: it would need a second full generation held alive beside the
first, and the harness prints `fallbackThroughService=false` for that scale rather than pretending
otherwise. At a million identities the fallback is measured as its two real steps — the production
preparer on the calling thread, and the same rename — not end to end through the service. The
outcome is asserted where it can be and measured where it cannot.

## Measured: what a pairing window would cost, and what a century of one does

Taken 2026-09-28 for `Roadmap II / Campaign B / B1.1`, by `MeasurePairingCostTest` and
`MeasurePairingContinuityTest` in `:simulation:performanceTest`, on the same machine the Campaign A
figures above were taken on (4 GB harness heap, JDK 21, Windows). **Nothing in this section is
production work**: the rule measured is `PairingResearch`, a hypothesis in the performance source
set, and no subsystem registers it. The measurements are here because B1's own decomposition is
what they decide ([ADR-0051](adr/0051-pairing-from-a-cause.md)).

> **Taken as written, and two things about it have since changed.** `PairingResearch` has been deleted:
> B1.3 shipped the rule as `PairingSubsystem`, and a harness-only copy of a policy that a world now
> runs is the composition-drift defect rather than a second opinion. And this section's figures are the
> **hypothesis's** — the shipped rule's own window and century are the next section but two. What has
> not changed is the decision this section produced: the k × N product below is what earned the batched
> commit, and the co-residence finding is what put descendants in B2.


### The commit: one pair costs the whole world, so k pairs cost k worlds

`establishSpouse` writes one canonical link on the lower id and replaces the people collection, its
lookup and the derived spouse index — the same k × N shape a birth and a death had before they were
batched. The comparison column stages the same k links into one list and takes the real restore path
once, which is a lower bound on the commit B1.2 would build rather than an implementation of one.

| Identities | Pairs | Per pair | Total, one at a time | One-pass staged | Speed-up | Allocated, one at a time |
| --- | --- | --- | --- | --- | --- | --- |
| 10,000 | 1,000 | 0.84–0.98 ms | 0.84–0.98 s | 6.2–6.6 ms | 127–158× | 1,416 MiB |
| 100,000 | 1,000 | 19.1–19.8 ms | 19.1–19.8 s | 32–89 ms | 214–617× | 14,428 MiB |
| 1,000,000 | 100 | 223.9–224.4 ms | 22.4 s | 322–457 ms | 49–70× | 14,131 MiB |

Every figure is a range across the two executions rather than one run, because **the constants vary
materially and the shape does not**: the deciding quantity is that the one-at-a-time column is
k × the world and the staged column is one world. At one to ten pairs the two columns are within noise
of each other, which is why the row that decides anything is a hundred or a thousand. **A pairing
window that forms dozens of pairs cannot pay this**, so B1.2 (mechanism) precedes B1.3 (policy) — the
order A6.2 → A6.4 and A5.2 → A5.3 already took.

### The discovery: one scan and one pass, and no index

| Identities | Living | Settlements | Largest pool | Candidate pairs considered | Scan | Pass | Exhaustive pairs, as a number only |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 10,000 | 8,000 | 42 | 192 | 934 | 2.2–3.9 ms | 2.6–7.0 ms | 3.2 × 10⁷ |
| 100,000 | 80,000 | 417 | 192 | 9,334 | 4.1–12.5 ms | 10.6–19.1 ms | 3.2 × 10⁹ |
| 1,000,000 | 800,000 | 4,167 | 192 | 93,334 | 35.5–47.9 ms | 45.7–69.4 ms | 3.2 × 10¹¹ |

Both passes are linear in the living population and the exhaustive alternative is five to nine orders
of magnitude more work, which is why it is computed as a number and never enumerated. Timing varies
run to run; the **candidate counts do not** — 934 / 9,334 / 93,334 are the same in every execution,
and they are the structural evidence. **No index was added**: 81–117 ms of discovery at the target
scale is affordable on an annual cadence and does not obviously earn a maintained per-settlement index,
a question B2 will re-open when it needs the reverse lookup anyway. One limit is recorded rather than hidden: the pool is walked in creation order,
so a person whose immediate neighbour is incompatible is passed over even when a later person would
have suited.

### The century: the cliff, and what one rule does to it

A real founded world — 100 dated founders, the production fertility and mortality rules, one
settlement, pairing after each 30-day window — run for a century at three hazards, at an annual
cadence, and with no pairing at all. Figures are `living / births / deaths` at years 25 / 50 / 75 / 100.

| Run | Year 25 | Year 50 | Year 75 | Year 100 | Pairs formed | Of those, both partners born after the world began |
| --- | --- | --- | --- | --- | --- | --- |
| no pairing | 138 / 75 / 37 | 95 / 77 / 82 | 34 / 77 / 143 | **2 / 77 / 175** | 0 | 0 |
| 0.02 per window | 160 / 98 / 38 | 161 / 148 / 87 | 89 / 150 / 161 | 32 / 153 / 221 | 91 | 62 |
| 0.05 per window | 171 / 110 / 39 | 173 / 161 / 88 | 115 / 182 / 167 | 45 / 182 / 237 | 112 | 82 |
| 0.10 per window | 177 / 120 / 43 | 192 / 186 / 94 | 121 / 199 / 178 | 39 / 199 / 260 | 113 | 83 |
| 0.05, once a year | 146 / 83 / 37 | 116 / 100 / 84 | 47 / 100 / 153 | 12 / 101 / 189 | 53 | 32 |

The pairing pass itself costs 2.8–48.4 ms over the whole 1,200-window century. Four things to read
out of the table rather than out of the prose elsewhere: the cliff moves (2 living people → 12–45);
the rate is not the binding constraint (153 / 182 / 199 births at three hazards, a spread far smaller
than the cliff they all move); **co-residence is** — pairs whose partner is alive reach 0 co-resident
at year 100 in every hazard, so no formed pair can conceive late in a century; and **the cadence is
part of the rate** — the same 0.05 hazard evaluated every twelfth window produces 101 births instead
of 182. No run here reaches an equilibrium, and none is claimed.

### What this obliges the campaign to do, in performance terms

| Finding | What it obliges |
| --- | --- |
| 224 ms per pair at the target scale, 22.4 s for a hundred | a batched pair commit before any policy — **B1.2** |
| 81–117 ms of discovery at the target scale, linear, no index needed yet | an annual cadence rather than the demographic one, stated as a rate per year |
| zero co-resident formed pairs at year 100 | household formation for a formed pair is a **B2** requirement, measured before B2 starts |
| 9 of 45 living people carrying a dead partner's pair at year 100 | the relationship-state decision (**B1.4**) is a real requirement, not a nicety |

## Measured: the batched pair commit, and the window it was built for

Taken 2026-09-28 for `Roadmap II / Campaign B / B1.2` by `MeasurePairingCostTest`, on the machine the
Campaign A figures were taken on (4 GB harness heap, JDK 21, Windows). **Both columns are production
code paths**: the loop calls the canonical single-pair operation and the batch column calls
`establishSpousesBatch`, so this is the cost of the thing that ships rather than of a stand-in. The
B1.1 stand-in that staged links through `Persons.restore` has been replaced by the real operation, and
the real one is cheaper than it was (190 ms against 322–457 ms for a hundred pairs at the target scale),
because `restore` validates the whole world and this commit validates only what it touches.

| Identities | Pairs | One at a time | Batched commit | Speed-up | Allocated: loop → batch |
| --- | --- | --- | --- | --- | --- |
| 10,000 | 1,000 | 1.04–1.12 s | **1.27–1.32 ms** | 787–881× | 1,416.9 MiB → **1.9 MiB** |
| 100,000 | 1,000 | 19.77–22.71 s | **18.48–21.90 ms** | 1,037–1,070× | 14,428.3 MiB → **14.9 MiB** |
| 1,000,000 | 100 | 23.38–24.14 s | **177.22–190.46 ms** | 127–132× | 14,131.4 MiB → **141.4 MiB** |

Every figure is a range across the executions rather than one run, because the timings move and the
shape does not. **k = 1 is the same code, and that is recorded rather than optimised away**: at 10,000
identities the two have measured 0.90–3.01 ms (batch) against 0.99–4.36 ms (loop), and at a million
187.8–342.9 ms against 310.4–342.0 ms — the difference is noise in both directions, and one canonical
implementation is worth more than a fast path that could disagree with it.

### One window's envelope at the target scale

Batch only, 800,000 living people, one fixture per row built outside the timed region:

| Pairs in the window | Batch | Allocated |
| --- | --- | --- |
| 1 | 238–274 ms | 141.3 MiB |
| 10 | 180–302 ms | 141.3 MiB |
| 100 | 168–292 ms | 141.4 MiB |
| 1,000 | 175–183 ms | 141.8 MiB |
| 10,000 | 220–288 ms | 146.5 MiB |

**Hypothetical when it was taken, and no longer**: B1.3 has since chosen both — one year, and `50/1,000`
per candidate — so the real window at the target scale is **4,648 pairs**, between this table's 1,000 and
10,000 rows. The series is kept as recorded rather than replaced, because it is what earned the shape the
later rule was written against; the real window's figures are the next section. What the series shows is
the shape — the rebuild is the whole world and is paid **once per
window whatever the window holds**, so ten thousand pairs add about 50 ms and 5 MiB to it and the
marginal cost of another pair is a staged list entry. The timings vary run to run (the marginal column
is negative at the small end because the rebuild's variance exceeds what it is measuring); the
**allocation column is the structural evidence**, and the harness fails if a batch of ten pairs or more
ever allocates as much as the loop does for the same window.

## Measured: one pairing year, end to end

Taken 2026-09-29 for `Roadmap II / Campaign B / B1.3` by `MeasurePairingPolicyCostTest`, same machine as
the figures above. **This is the shipped rule, not a stand-in**: `PairingSubsystem.evaluate` is the
production entry point the subsystem calls, and the commit it reports is the real
`establishSpousesBatch`. Each window is measured on its own copy of the identity-scale fixture after a
discarded window of the same size, because a rule's first boundary at a million identities is measuring
compilation as much as the rule; the harness asserts the discarded run and the measured run report
identical counts, so what is compared is the same deterministic window and not two different worlds.

| Identities | Living visited | Eligible | Candidates | Draws | Committed | Refused | Window | Allocated |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 10,000 | 8,000 | 2,000 | 934 | 41 | 41 | 0 | 5.1–10.3 ms | 2.0–2.2 MiB |
| 100,000 | 80,000 | 20,000 | 9,334 | 443 | 443 | 0 | 48.3–48.9 ms | 20.2–21.1 MiB |
| 1,000,000 | 800,000 | 200,000 | 93,334 | 4,648 | 4,648 | 0 | **280.3–291.5 ms** | **194.6–198.9 MiB** |

Draws are 5% of candidates because that is the selected hazard, and **no canonical refusal occurs**: the
matcher already gives each person at most one pair, so the transaction's exclusivity has nothing to
refuse. The harness asserts candidates exist at every scale, that no endpoint was consumed twice, and
that committed plus refused equals draws.

### Where the window goes, and why nothing is indexed

Each phase timed on its own, on a fresh fixture, against the window it is part of at the same scale:

| Identities | Scan | Eligibility filter | Per-adjacency judgement | Draws | One canonical rebuild | Window |
| --- | --- | --- | --- | --- | --- | --- |
| 10,000 | 0.3–0.5 ms | 0.9–1.4 ms | 0.3–0.4 ms | 0.0–0.1 ms | 1.2–2.3 ms | 5.1–10.3 ms |
| 100,000 | 2.6–4.5 ms | 3.5–8.7 ms | 2.2–3.6 ms | 0.2–0.6 ms | 17.4–20.9 ms | 48.3–48.9 ms |
| 1,000,000 | 36.2–36.3 ms | 43.4–45.5 ms | 22.4–24.2 ms | 1.8–2.2 ms | **254.6–373.5 ms** | 280.3–291.5 ms |

The rebuild is the widest range because it is one publication of the whole world: it carries the
allocation of eight hundred thousand records and whatever garbage collection that provokes, and it is
timed here on a fixture of its own rather than inside the window it belongs to.

The phases measured separately do not add up to the window — each run pays its own allocation and
cache costs — so the table identifies where the work is rather than decomposing the total. **The bound is
the population and not the candidates**: one scan, one eligibility filter per living person, and **one**
rebuild of the people however many pairs the window holds. The per-candidate kinship judgment is the
smallest named part, which is why the R&D's bounded ancestor walk with no index, no lineage cache and no
genealogy service is supported by this measurement rather than challenged by it, and why **nothing was
indexed or cached** for it ([ADR-0051](adr/0051-pairing-from-a-cause.md) §10). Ninety-odd thousand draws
are noise beside one rebuild: the draw is a counter-based function, not a cost.### The boundary pairing shares, attributed rule by rule

At a million identities, each rule registered **alone** and then all together — each row its own fixture
and its own world, ticked once at a discarded boundary and then once at the boundary it reports, so no row
measures compilation and no row measures a world another row already changed:

| Registered | Facts | Boundary | Allocated |
| --- | --- | --- | --- |
| nothing (an ordinary tick) | 0 | 0.0 ms | 0.0 MiB |
| fertility alone | 1,409 | 674.1 ms | 222.3 MiB |
| mortality alone | 1,367 | 429.5 ms | 233.6 MiB |
| **pairing alone** | **0** | **322.0 ms** | **193.6 MiB** |
| fertility + mortality | 2,777 | 639.1 ms | 447.0 MiB |
| pairing + fertility + mortality | 2,881 | **1,326.1 ms** | **633.5 MiB** |

And on a running world, ticked forward through the timeline: an ordinary tick 0.00 ms, a thirty-day
boundary 881–1,004 ms, the annual boundary 993–1,030 ms, and the pairing rule's own window, measured warm
outside the boundary, 267–315 ms.

**Both methods are recorded because they disagree, and the disagreement is the finding.** Four runs of the
difference method put the annual-minus-thirty-day gap at −164, −8, +107 and +113 ms against a rule whose
own window is a third of a second — a difference whose sign moves is not a measurement, and the reason is
that the two rows are *different worlds*: the later tick has already run the earlier boundaries, and a
world cannot re-run a boundary it has crossed. Isolation is the honest attribution, and it says pairing is
**about 0.32 s**, fertility about 0.67 s and mortality about 0.43 s of a boundary that is **about 1.3 s** on
this fixture. Pairing is real work and it is a fifth to a quarter of the boundary — not nothing, and not
the whole of it.

### A decade at the target scale with the rule registered

`MeasureDecadeAtTargetScaleTest`, `B1.3` — the run that did not exist before this slice, because A6.5's gate
decade runs the two demographic rules and the production-composition test runs one thirty-day window on
which pairing is never due:

| what | figure |
| --- | --- |
| the rule's first annual boundary through the whole production composition | 800,000 visited, 200,000 eligible, **93,334 candidates**, **4,549 pairs committed** |
| annual boundaries crossed | 10 |
| pairs formed over the decade | **39,108** |
| living / identities / history | 800,000 → **800,000**; 1,000,000 → **1,000,000**; 644,167 → **644,167 facts** |
| an annual boundary, warm, in a running decade | p95 **358.6 ms**, max **541.5 ms** (mean 33.1 ms over the 122 windows, 112 of which have nothing due) |
| a thirty-day boundary | max 0.006 ms — the rule is not due on one |
| **the whole decade's server-thread time** | **11.4 s, amortised 0.130 µs per tick** |

The harness asserts candidates existed, that pairs committed, and that the decade moved no count, changed
nobody's liveness and appended no fact. **The rule's own annual window is therefore 358–542 ms at the
target scale in a running decade** — well inside 1 s — and the 1,326 ms in the isolation table is a *cold
first call* on a fixture that has never run the rule. Both are recorded, because the difference between
"this rule's window" and "this tick" is the whole argument below.

### What the 1 s trigger actually names, and whether it is crossed

Quoted rather than assumed, in three parts:

* [ADR-0043 §B](adr/0043-fertility-v1-policy.md) wrote the trigger about **"the demographic commit"**
  exceeding 1 s at the target scale — a 3.8× regression from the fertility window's recorded figure.
* [ADR-0044 §12.1](adr/0044-mortality-v1-research.md) measured the **shared boundary** against it — 957 ms
  — and decided **B: "a named trigger for a future unified `Person` mutation batch, and not a blocker"**.
* [ADR-0050 §2](adr/0050-target-scale-decade-gate.md) settled its use: the clause is judged on the
  demographic transaction's 1 s trigger, and **"the 50 ms prepared-path budget is not applied to a
  demographic boundary"**; its own 933.6 ms figure "is the *whole* boundary", so the commit the trigger
  names is smaller than the number compared to it.

So the subject is a demographic commit, the instrument in practice is the whole shared boundary with 1 s,
and the 50 ms figure — a *persistence* budget, [§9a](ROADMAP.md#9a-the-target-scale-contract) — is not part
of this judgement. **By its literal subject B1.3 cannot cross it**: it changes no birth, no death, no seam,
no batch and no cadence, so the code the trigger names is byte-for-byte what Campaign A froze, and
ADR-0043's second trigger (more than one non-empty **demographic** commit in a window) is untouched because
pairing writes no demographic transition. **By the conservative instrument it is crossed, and it was at the
line before this slice**: 714–934 ms across A6.5's five decade runs, 957 ms in ADR-0044 §12.1, and
993–1,030 ms here.

**Classification: accepted debt, not a blocker** — the doctrine for exactly this result was written in
advance by ADR-0044 §12.1, and B1.3 records the debt's new shape rather than dissolving it: the annual
window now holds **three** publications (one canonical pair commit, one contiguous birth run, one
contiguous death run) and this slice **does not merge them**. Both readings of its weight are on the record
— a **~1.3 s stall once per 360 model days**, which is 8,640,000 ticks, or roughly once per five real days
of uptime, and therefore about **3 µs per real second** — because a stall is a stall even when it is rare.
**Nothing was optimized and nothing was amortized away**: no rate, cadence, kinship check, candidate pool or
target scale was moved, and the smallest known fix (one publication per window) is named for a later
slice.

### The century, and what it does not say

`MeasurePairingContinuityTest`, run for `B1.3`, is not a timing harness and is not quoted as one: it is
the long-run evidence that the rule does what it was built for, four seeds to year 100 on the production
composition, with a control arm running the same world with no pairing rule. The control's live pairs
never leave the founding cohort's 17 and the century ends with one living person; with the rule every seed
ends holding live pairs **whose partners were both born after the world began**. It also measures the
limit rather than hiding it: fertility-eligible pairs fall to zero while live pairs stay in the dozens,
because the pairs this rule forms are cross-household and it moves nobody. **Relationship continuity is
what it restores; co-residential continuity is B2's.** No equilibrium is claimed and none is shown.

## Measured: what a relationship lifecycle would cost (B1.4.1, superseded)

`MeasureRelationshipLifecycleTest` measured, for `B1.4.1`, the *shape* of the fix that
[ADR-0054](adr/0054-relationship-lifecycle.md) proposed, beside the two shapes it rejected, because the
number that decides it is not whether a store can exist but what it costs to keep and what it costs to
commit. **At the time no production behaviour changed for any figure here** — the store, the migration
and the projection lived in the performance source set — and the section is kept for exactly that
reason: it is the pre-implementation measurement, and its 29–32 B/record figure is what the production
migration then reproduced. B1.4.2 shipped the model, deleted the research copy and re-pointed the same
harness at production; its figures are
[below](#measured-what-both-steps-that-end-a-pair-cost).

### The store: three shapes, one record count

A record is two person ids and an optional end tick. **The ids are built outside the measured region**, so
the columns differ by shape and not by identity, and every shape holds the same number of records.

| ends | the chosen flat store | a symmetric copy at both endpoints | one container on every `Person` |
| --- | --- | --- | --- |
| 100,000 | **2.74 MiB** (29 B/record) | 29.04 MiB (305 B/endpoint) | 8.50 MiB |
| 500,000 | **15.33 MiB** (32 B/record) | 135.91 MiB (285 B/endpoint) | 26.72 MiB |
| 1,000,000 | **28.89 MiB** (30 B/record) | 269.86 MiB (283 B/endpoint) | 49.38 MiB |

The symmetric column is the same fact written twice — the failure [ADR-0015](adr/0015-kinship.md) exists
to prevent, and nine to ten times the memory. The per-person column is a container on all *n*
identities whether or not they ever held a pair, plus the records: **more than the flat store at every
size, for a field nothing reads.**

### The transition: linear in the ends, inside one publication

| ends staged at 1,000,000 identities | staged | per end | allocated |
| --- | --- | --- | --- |
| 1 | 0.083 ms | 83.0 µs (a single sample) | 664 B |
| 100 | 0.286 ms | **2.9 µs** | 384 B |
| 1,000 | 2.686 ms | **2.7 µs** | 386 B |
| 10,000 | 13.849 ms | **1.4 µs** | 386 B |

Flat in *k*: the append path is O(<i>k</i>) and the store's whole-store `validate()` is not on it. **The
publication the ends ride inside already exists** — `recordDeathsBatch` of 100 deaths at the same scale
measured **250.9–357.9 ms** (2.5–3.6 ms per death, one rebuild of the people) — so ending a pair adds
staging to a commit that was happening anyway, and the current pair's own read is unchanged:
`spouseOf` at a million identities and 200,000 links answers in **0.078–0.088 µs** from the owning
endpoint and **0.116–0.140 µs** from the derived one, with the whole load-side restore (record
validation and index rebuild together) at **0.75–1.03 s**.

### The migration: one pass, and nothing invented

| identities | links | left current | archived | dated | probe |
| --- | --- | --- | --- | --- | --- |
| 10,000 | 2,000 | 1,800 | 200 | **0** | 5.4 ms |
| 100,000 | 20,000 | 18,000 | 2,000 | **0** | 28.7 ms |
| 1,000,000 | 200,000 | 180,000 | 20,000 | **0** | 174.1 ms (57.5 B/identity) |

A link whose endpoints are both alive is left exactly as it is; a link with a dead endpoint is archived
**with no end tick**, because `Person` carries no death tick and the model does not invent one.

### The century: an availability projection, and its two limits

Three seeds of the production century, with the counterfactual asked at every annual boundary and never
committed. Seed 1: **11 of 149 living people at year 25, 5 of 150 at year 50, 11 of 89 at year 75 and 4
of 23 at year 100 hold a link to a dead partner** — every one of them available under a cleared link,
and **29–38 second pairs projected per century** against the 45–70 the real rule formed, with 0–1 of
them sharing a household. Two limits are stated rather than smoothed: the projection commits nothing, so
each boundary sees the world as it is rather than a world plus its own pairs; and the frozen draw is
addressed by the boundary and the pair, so a pair the real rule already considered at that boundary gets
the *same* verdict — what the projection adds is what the enlarged pool actually changes, and its
effective rate is **not** the 5% hazard applied to a bigger pool. **The real century needs the ends
committed, which B1.4.2 did** — its simulated century is
[below](#measured-what-both-steps-that-end-a-pair-cost) — and the rate that century was to re-validate
was B1.4.3's, which re-ran it and **kept it** ([ADR-0053](adr/0053-pairing-v1-policy.md) §20).

### Two methodology findings, recorded because they changed the work

- **A scan before every append made the store quadratic.** The first version refused a duplicate pair by
  scanning the list, and the harness showed it: **5.6 µs per end at a hundred ends against 26.9 µs at a
  thousand**, because each record paid for every record before it. The guard moved to a whole-store
  check the restore and save paths run, and the append path became the flat column above.
- **A footprint table can read negative, and did.** The first attempt read **−9.17 MiB** for one shape at
  half a million ends — collector noise, made worse by comparing shapes that held different numbers of
  records. Every shape is now built twice (a warm-up that is dropped, then the measured build) and holds
  the same record count. The number was not published; the fix is.

## Measured: what both steps that end a pair cost

`MeasureRelationshipLifecycleTest` now measures the **production** code: the shipped
`EndedPair`/`EndedPairs`, the shipped staging inside `Persons.recordDeathsBatch`, and the shipped
`archiveEndedPairs` migration step. The figures that differ from §B1.4.1's are the ones that depend on
what a record *owns*.

### The store, by what a record owns

| identities | ends | migration shape (ids the world holds, undated) | runtime shape (ids the world holds, dated) | counterfactual (the store owns its ids, dated) | one container per identity |
| --- | --- | --- | --- | --- | --- |
| 100,000 | 50,000 | **29.7 B** (1.42 MiB) | 68.9 B (3.28 MiB) | 116.9 B (5.58 MiB) | 375.8 B (17.92 MiB) |
| 500,000 | 250,000 | **32.4 B** (7.72 MiB) | 72.4 B (17.27 MiB) | 120.4 B (28.72 MiB) | 361.4 B (86.15 MiB) |
| 1,000,000 | 500,000 | **32.4 B** (15.45 MiB) | 72.4 B (34.53 MiB) | 120.5 B (57.44 MiB) | 357.2 B (170.31 MiB) |

The first column reproduces §B1.4.1's 29–32 B/record and is the honest cost of a *migrated* store (an
earlier run of the same harness read 27.3 B at 100,000). A record the simulation commits also carries a `SimulationTime`, and a fixture that allocates a
fresh `PersonId` per endpoint pays for two more objects; at a million ends the slice is therefore
**~32 MiB migrated / ~72 MiB committed**, not 29 and not 120. The counterfactual column is §B1.4.1's
measurement error corrected and kept as a column rather than as a conclusion.

### The death window: flat in the number of ends

| at 1,000,000 identities | window | per end |
| --- | --- | --- |
| 100 deaths, no pair ended | 141.04 ms | — |
| 100 deaths, 100 pairs ended, **survivor** carries the link | 149.74 ms | ~15.7 KiB by the ten-thousandth end |
| 100 deaths, 100 pairs ended, **corpse** carries the link | 141.45 ms | ~15.7 KiB by the ten-thousandth end |
| 1,000 deaths and 1,000 pairs | 142.19 – 147.63 ms | ~15.7 KiB by the ten-thousandth end |
| 10,000 pairs ended | 137.20 ms | ~0.014 ms, ~15.7 KiB |

The total does not grow with the number of ends — the per-end figure at small *k* is dominated by the
window's own constant, and the marginal cost is the 10,000-end row. An earlier run of the same harness
read these totals ~10–20 ms lower (128.9 / 126.1 / 129.5 / 121.8 / 132.2 ms); the shape is the claim,
not the millisecond.

Ending pairs is invisible beside the publication it rides in, whichever endpoint is rewritten, and
A5.2's own harness on its own fixture still reads **258.8 / 272.1 / 381.9 ms** for 100 / 500 / 1,000
deaths at the same scale — inside the 250.9–357.9 ms §B1.4.1 recorded — so the death batch's own cost
did not move.

### The 23 → 24 migration, and the load

| identities | links | archived | dated | step |
| --- | --- | --- | --- | --- |
| 10,000 | 5,000 | 500 | **0** | 2.8 ms |
| 100,000 | 50,000 | 5,000 | **0** | 31.7 ms |
| 1,000,000 | 500,000 | 50,000 | **0** | **468.4 ms** |

Slower than §B1.4.1's isolated probe (174.1 ms) because the production step builds the whole people
list and validates a new document where the probe only archived, and because this fixture is 2.5× as
large; both numbers stay on the record rather than one replacing the other (an earlier run of the same
harness read 2.8 / 31.7 / 443.2 ms). Loading a million
identities with 300,000 current links and 100,000 ended pairs pays `Persons.restore` **298.7 ms**, the
whole-document validation **292.7 ms**, and `EndedPairs.restore` **6.87 / 47.62 / 177.68 ms** at 100k /
500k / 1M — the one part of a load that grows faster than its record count, because its uniqueness
check is a hash set of boxed keys. It is paid once per boot and is recorded rather than optimized, on
the maturity rule.

### The century, simulated rather than projected

Three deterministic seeds of the **registered** production composition — founding, subsistence,
construction, work, food, consumption, pairing, fertility, mortality — for 100 years. At year 100:
**23 / 13 / 12 living**, 240 / 208 / 227 identities, **91 / 70 / 96 ended relationships**, 3 / 3 / 3
widows **all available to the pairing rule**, 1 / 0 / 0 living people **paired again after an earlier
pair ended** (none holding two ended pairs), **0 / 0 / 0 living people whose link names a dead
partner**, 6 / 1 / 3 live pairs whose partners were both born after the world began, and **zero
relationship facts**. People do pair twice in these centuries rather than merely being able to — 5 / 0 /
4 are on a second pair at year 75. The end column and the population column both
moved once the widowed stopped being locked out, which is why the rate is re-validated by `B1.4.3`
rather than re-tuned here.

## Measured: the rate re-validated on a lifecycle world (B1.4.3)

`MeasurePairingRateTest` now runs the three calibration candidates on the **schema-24 production
lifecycle** — the registered composition with the pairing rule's own order and cadence at a stated
hazard, Fertility V1, Mortality V1, and a death that clears the link and archives one ended record —
three seeds, 150 annual boundaries. Every boundary asserts the lifetime-pair identity (`ended pairs
about a person + their current link = their lifetime pairs`), zero same-boundary end-and-reform, zero
stale links and zero relationship facts, and two identical runs are compared row-for-row and
summary-for-summary.

**Year 100 at the three candidates, seed 1** (the other seeds are in the harness output and in
[ADR-0053](adr/0053-pairing-v1-policy.md) §20):

| rate | living | current pairs | ended records | episodes ever | rule-formed | descendant current | max lifetime |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 20/1,000 | 10 | 1 | 47 | 48 | 31 | 1 | 2 |
| **50/1,000** | **23** | **6** | **91** | **97** | **80** | **6** | **3** |
| 100/1,000 | 32 | 9 | 120 | 129 | 112 | 9 | **6** |

The rate is kept, and the reason is not a figure: 2% leaves one live pair in one seed and none in the
other two, 5% keeps descendant-descendant pairs current at year 100 in **every** seed, and 10% is larger
everywhere and reaches a sixth lifetime pair in one seed. The population is essentially B1.3's — seed 1
living at 25 / 50 / 75 / 100 years is 149 / 151 / 92 / 23 against 150 / 151 / 92 / 23 — so what the
lifecycle moved is **episodes** (97 ever formed, 80 by this rule, against the 63 B1.3's same seed
formed), not a demographic re-tune. Repeat pairing is not a mechanism: a survivor re-pairs within 3 years
in 37 / 21 / 17% of cases and within 5 years in 56 / 43 / 40%, median 5–8 years, against first-pair
medians of 9–15 years — waits the same 5% draw produces. The control (the rule left out, the lifecycle
still running) reaches one living person at year 100 with its last current pair gone by year 75.

**Ended-store growth, at the same checkpoints.** By the end of the 150-year horizon the store holds
**97 / 72 / 99 records** at 5% — 0.404 / 0.346 / 0.436 per remaining identity — and 131 / 117 / 148 at
10%; at year 100 the counts are 91 / 70 / 96 and 120 / 105 / 131. At B1.4.2's recorded
68.9–72.4 B per runtime record that is roughly 7–11 KiB per century at these sizes; the cost is linear
in ends and paid at load, which is
[measured above](#measured-what-both-steps-that-end-a-pair-cost). No compaction policy is invented:
ended relationships are canonical truth.

**The lifecycle-shaped target-scale window.** `MeasurePairingPolicyCostTest` adds one run on a
million-identity state shaped like a migrated world — every second current pair archived as one undated
record, so its endpoints are unpaired and eligible with ended history:

| state (1,000,000 identities) | visited | eligible | of those with ended history | candidates | commits | window | allocated |
| --- | --- | --- | --- | --- | --- | --- | --- |
| static fixture (B1.3's shape) | 800,000 | 200,000 | 0 | 93,334 | 4,648 | 626.5–701.3 ms | 194.4 MiB |
| **lifecycle-shaped** | 800,000 | **300,000** | **95,322** | 133,333 | 6,620 | **538.2–624.0 ms** | 202.1 MiB |

The shaped state is *larger* in the pool and the commit batch and **not slower** in either recorded run,
so the lifecycle changes the envelope's inputs without changing its shape: the window is still bounded by
one scan, one eligibility filter and one canonical rebuild. Eligibility reads the current link and never
the ended store — the store's cost is load and memory, not a per-window tax. The shared annual boundary
with all three rules was **1,524–1,637 ms** on the shaped state against **1,331–1,345 ms** for the static
all-three row in the same runs (a separate timeline test on the static fixture reads 1,802 ms in the
second run and 1,382 ms in the first, which is the instrument's own documented instability, not a
lifecycle effect). The crossing remains the same accepted debt
[ADR-0044](adr/0044-mortality-v1-research.md) §12.1 owns, roughly 0.2–0.3 s larger because the pool and
the batch are, and nothing was optimized here.

## What we know is fast, and why

Not a benchmark — a list of properties the code has by construction, each with a test:

- **Settlements are never ticked.** A world with 100,000 settlements costs the same to tick as an
  empty one except when a subsystem chooses otherwise. This is the single largest performance
  property in the project and it costs nothing to maintain, because "state is not a system" is also
  what makes the model simple.
- **No forced chunk loading.** `WorldView` exposes no collection, so a core global scan is not
  expressible; V1 interest uses `getChunkNow` and ready-state checks rather than a loading API.
- **Coarse passes are one O(n) traversal each**, rebuilding both immutable snapshots together rather
  than doing n copy-on-write insertions.
- **Snapshots are immutable and immutable collections are rebuilt, never re-derived.** Enumeration
  order is carried by a creation-ordered list, because `Map.copyOf` randomises iteration per JVM.
- **Randomness is stateless.** A draw is a pure function of four values, so there is no generator
  state to serialise, snapshot or restore on load.
- **Writes are on the game's schedule**, not per tick: the simulation marks data dirty and the game
  decides when to flush.
- **Buildings are never ticked, and a finished building is never projected.** A building's progress
  is its own resume cursor, so confirming a cell removes it from every future cycle. The cost of
  finishing a building is proportional to the work left, not to the structure's size
  ([PERFORMANCE.md](PERFORMANCE.md#measured-the-building-projection-poll)).
- **Construction is not a per-tick cost, and it reads nothing.** One pass per in-game hour, 0.02 ms
  per Minecraft tick with 100,000 buildings under construction, and a finished city costs a scan
  and no allocation. It is a function of simulated time alone, so a building in an unloaded chunk
  progresses exactly as fast as one under a player's feet
  ([PERFORMANCE.md](PERFORMANCE.md#measured-the-construction-pass)).
- **Households are never ticked either, and every relation about them is a lookup or a scan over
  state that exists with no chunk, entity or block.** No subsystem reads them, so their whole cost
  is the operator commands that change them and the one-pass load  ([PERFORMANCE.md](PERFORMANCE.md#measured-households-are-a-lookup-a-load-and-a-scan)).
- **A birth is one transaction with one rebuild per collection.**
 Its identity, two parent links,
  household membership and one fact are written together; the newborn's record is constructed once
  and the people collection is rebuilt once, then the household once. Best-of-five warmed figures:
  0.226 ms, 1.091 ms and 8.667 ms for the whole birth in worlds of 1,000, 10,000 and 100,000 people,
  allocating 0.14 MiB, 1.31 MiB and 13.84 MiB, with the fact append flat and a refused birth writing
  nothing at all. The same run measures the composition it replaced at 1.037 ms, 3.813 ms and
  24.069 ms on the person side alone
  ([PERFORMANCE.md](PERFORMANCE.md#measured-a-birth-is-one-transaction)).

- **Death is one commit, with or without a world.** A logical death is one copy-on-write person
  commit plus one constant-time fact append — 0.553 ms, 1.361 ms and 7.928 ms at 1,000, 10,000 and
  100,000 people — and a repeated request is a lookup and an aliveness check that writes nothing.
  The fenced physical path commits the same record through the same mutation, so neither authority
  costs more than the other
  ([PERFORMANCE.md](PERFORMANCE.md#measured-a-logical-death-is-one-person-commit-and-one-fact)).
- **Age is a subtraction, not a system.** A person's birth is one optional tick and their lifetime
  at any time is one comparison and one subtraction; there is no aging subsystem, no stored age and
  no sweep, so advancing a hundred thousand people through thousands of ticks costs 0.167 ms and
  replaces nobody
  ([PERFORMANCE.md](PERFORMANCE.md#measured-temporal-identity-is-one-subtraction)).
- **Kinship is a field read and one bounded walk, never a graph query.** A person's parents are ids
  on the record and their spouse is one canonical link, so both directions are lookups whose cost
  does not follow the world's size; the only derived index in the project is the spouse reverse map,
  rebuilt from that one field at load and never persisted. A cycle check walks parent edges once with
  a visited set, so it is bounded by the lineage it walks, and restore validates every stored edge
  and refuses a cycle in one linear pass
  ([PERFORMANCE.md](PERFORMANCE.md#measured-kinship-is-a-lookup-a-derived-index-and-one-validation-pass)).

## Deferred: candidate techniques, not policy

None of the following is in the project. They are listed so that when a bottleneck is actually
measured, the candidate is already written down — and so that nobody adopts one of them as a
refactor in passing. **Every one of them needs a measurement on this workload, or a concrete
feature that makes it necessary, before adoption.** A concrete feature can earn future architecture;
a performance treatment remains research until profiling identifies the bottleneck it addresses.

| Candidate | Would address | What would have to be true first |
| --- | --- | --- |
| **Primitive collections** (fastutil or similar) | Allocation and boxing in hot settlement paths | A measured allocation bottleneck *and* a dependency with a provenance entry |
| **Structure-of-arrays layout** | Cache locality over tens of thousands of settlements | A settlement population that actually hurts, and evidence that objects are the problem rather than the passes |
| **Spatial index** (chunk buckets, quadtree) | Repeated O(players × people) “which people/settlements are near this player?” queries | The V1 interest poll now performs the first such query once per second. Add an index only after that measured server-thread cost becomes a demonstrated tick-budget problem, or a second feature needs the same query; growing `WorldView` remains prohibited |
| **Sparse deterministic events** | A genuinely sparse delayed feature without scanning everything | A concrete feature that benefits from it, such as a caravan arrival, project completion, treaty expiry, or life transition. Coarse cadence remains the default; the queue must define deterministic total ordering rather than rely on priority-queue tie behaviour |
| **Timing wheels / hierarchical buckets** | Scheduling millions of delayed events cheaply | A real queue whose measured ordering or scan cost is a bottleneck |
| **Persistence sharding** (per-subsystem or per-region files) | Save/load time and the blast radius of a schema change | A second subsystem with genuinely independent persisted state, or save/load time measured as a problem. [ADR-0003](adr/0003-persistence.md) already defers per-subsystem files for this reason |
| **Parallel coarse passes** | A coarse pass becoming the tick's bottleneck | A measurement, *and* a plan that preserves determinism — deterministic work sharding or ordered reduction, not racing threads |
| **Worker pools / async persistence** | Overlapping I/O with simulation | A measurement of I/O in the tick. Currently there is none: saves are the game's job |
| **JFR custom events / profiling instrumentation** | Seeing where time actually goes | A concrete profiling question. This is profiling-driven infrastructure, not an optimisation to adopt on contact |
| **Alternative GC (Shenandoah, ZGC)** | Pause behaviour at large heaps | A measured pause problem. The core's heap is small and the game owns the rest |
| **Dirty queues / incremental rebuilds** | Avoiding full snapshot rebuilds | A measured rebuild cost, and a correctness argument for what "dirty" means — which is easy to get subtly wrong |

Two of these deserve a note because they are easy to mistake for settled:

- **Concurrency is not a current optimisation.** The simulation is single-threaded and
  server-thread-only by design, and `Settlements` is documented as not synchronised. Parallel coarse
  passes appear above only as a future, measurement-backed architectural decision, not a performance
  tweak; they would have to preserve determinism.
- **A spatial index is not a prerequisite for scale.** The simulation figures are linear coarse
  passes, while V1 interest has one deliberately measured O(players × people) query. An index would
  only pay off if that query or a second consumer of the same access pattern is measured becoming a
  server-thread bottleneck.

## How to add a measurement

A new harness goes in `simulation/src/performanceTest/java`, named `Measure<Thing>CostTest`, and is
picked up by `performanceTest` automatically — the source set is the registration, so there is no
list to forget to update. It is not part of `build`; that is what keeps a large fixture off an
ordinary contributor's critical path.

When a new measurement is taken:

1. **Never overwrite an existing one.** Add the new figure beside the old, with its date and
   environment. A number that disappears is a regression nobody can investigate.
2. **Record the environment.** CPU, cores, RAM and heap, JDK, OS. A number without it is not
   evidence.
3. **Record the method** well enough that it can be re-derived, and say what the harness was. The
   two benchmarks in this project were throwaway programs precisely so that adding them does not
   become a reason to build infrastructure.
4. **Say what it was measuring and what it was not.** The drift measurement's first version was
   confidently wrong about what it measured, and the fix was writing down the control, not the
   number.
5. **If it contradicts an earlier measurement, explain why.** Both are then on record, which is
   more useful than either alone.
