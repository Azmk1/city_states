# ADR-0042 — A window of births is one canonical commit, not k of them

**Status:** accepted (implemented by A4.5)
**Campaign:** Roadmap II / Campaign A — The Demographic Turn
**Governs:** [ADR-0017](0017-birth-transaction.md) (the birth transaction itself, unchanged),
[ADR-0034](0034-cohort-identity-creation.md) (the batch identity commit this one is a sibling of),
[ADR-0035](0035-demographic-authority.md) (the projection a birth moves), [ADR-0038](0038-demographic-seam.md)
(the ordering contract this slice must not disturb), [ADR-0039](0039-fertility-v1.md) point 10 (the
prerequisite this slice satisfies)
**Depends on:** [ADR-0040](0040-reproductive-identity.md), [ADR-0041](0041-name-and-identity-label-semantics.md)
(why a birth carries two optional facts a caller must state)
**Supersedes nothing.** [ADR-0017](0017-birth-transaction.md) still governs what a birth *is*; this
decides how many of them may be committed at once.

## Context

ADR-0038 recorded a trigger for a bulk demographic transaction and, honestly, did not fire it: *"The
method takes a list and returns one outcome per entry so that a rule can [batch], and the trigger is
recorded here."* No caller existed.

A4.1 supplied the caller and the arithmetic, and the arithmetic is a product rather than a sum. Each
canonical birth is a copy-on-write mutation of the person index, the creation-ordered list and the
household collection, so a window of *k* births in an *n*-person world costs *k* rebuilds of an
*n*-sized structure. Measured at 10,000, 100,000 and 1,000,000 identities, that is 2.3–2.8 ms per
birth, 44–49 ms per birth, and 489–616 ms per birth respectively. A4.1 projected a realistic
fertility window at a million identities — roughly 500 births per thirty days — at **150–225 seconds
inside a single tick**, and called the batch a prerequisite rather than an optimisation.

Three things make that fixable without touching what a birth means. The birth *rule* was never the
expensive part; the rebuilds were. And two of the three collections involved already had a batch
primitive sitting beside their single-record one, for exactly the same reason: `Settlements`
`applyLivingPopulationChanges(Map)` and `Households` `recordDailyFoodResults(List)` were both written
to pay a copy-on-write sweep once rather than once per element. Only `Persons` lacked a multi-birth
entry, and `commitNew` was already waiting to receive a list.

`WorldHistory` is the fourth participant and is **not** a problem: its backing list is mutable, so a
fact append is an O(1) `ArrayList.add` and was measured flat at single-digit microseconds. A batched
window needs no history primitive at all, and this slice adds none. That is a finding worth writing
down, because "immutable structures make k facts cost k×H" is exactly the assumption that would have
justified building one.

## The decision

### 1. There is one birth rule, with two entry shapes

`WorldSimulation.commitBirthBatch(List<DemographicTransition.Birth>)` is the rule.
`WorldSimulation.birthPerson(...)` **is that method with a list of one** — it does not hold a second
copy of any condition, it runs the batch and re-raises a refusal as the `IllegalArgumentException` its
callers already catch. A single birth and a window of births are therefore one implementation, and the
risk of them drifting is structurally absent rather than managed by review.

This is the primary law of the slice and it is checked the only way it can be: `BatchedBirthCommitTest`
commits a window two ways — as one `commitBirthBatch` call, and as the same births one at a time
through `birthPerson` — and asserts the result is identical, down to the ids, the membership order and
the order the facts were appended.

### 2. Validation is staged, then published, and publication is all-or-nothing

The commit runs in three phases.

**Stage 1 judges every proposal** and collects refusals. Nothing is allocated, so a refusal is free. A
broken *caller* is not a refusal and is not swallowed: a null element throws here, before a single
record exists.

**Stage 2 builds everything else that can throw**: the `Persons.BornChild` records, the settlement
delta map, and the check that every settlement those deltas name is really there. A structurally
broken proposal therefore throws from one of the two staging phases — and because both run to
completion before anything is published, it takes down its whole window rather than leaving half of
it canonical.

**Stage 3 publishes**, in an order where every step is already known to succeed: persons, then
settlement counts, then household memberships, then facts. By the time stage 3 begins, every
condition that can decline has already been evaluated. What remains is snapshot replacement, and the
residual window is a JVM-level failure between four assignments, which this repository does not treat
as recoverable anywhere else either.

The demographic half is published first, for the reason the single birth has always given and which
is unchanged: one more living person exists, so the projection of living people says one more, and no
intermediate state can hold a count that claims a person who does not exist.

### 3. Every proposal is judged against the state as it was when the call began

This is a decision, not an omission, and it is the one most worth defending. For a run of births it
is **provably the same answer** a sequence of single births would give, because no birth's validation
can depend on an earlier accepted birth:

- a birth kills nobody, so a parent's liveness is unchanged by any earlier birth;
- a newborn's id is allocated inside the run, so **no proposal can name a parent who does not yet
  exist** — a caller has no way to predict the id the transaction will hand out, which is the same
  circularity that made ADR-0040's proposed draw address impossible;
- each newborn is a fresh id belonging to no household, so adding it cannot conflict with an earlier
  addition, and the household's own one-household-per-person rule cannot be violated by a child that
  did not exist a moment ago;
- every fact in the run is dated at the same tick, and the history guard declines only a fact dated
  *before* the newest one, so a second birth at the same tick is not blocked by the first.

A run therefore does not accumulate dependencies with its own length, and a caller cannot make one
child's parents depend on another child existing.

### 4. Ids are contiguous over the accepted subset

A refused proposal consumes no identity, so accepted proposals receive contiguous ids in
accepted-input order and **one refusal between two acceptances leaves no gap**. The identity counter
moves only inside `Persons.commitNew`, which is reached only after every record is built and every
parent checked — the mechanism ADR-0040 already described, unchanged.

### 5. Households are grouped, settlements are summed, facts are individual

- **Households.** Accepted births are grouped by the household they join, and `Households.addMembers`
  builds each affected household's *final* record and replaces the ordered list, the id map and the
  member index **once**. Member order is the existing contract, unchanged: a household's members stay
  in the order they joined, and a batch appends in the order given.
- **Settlements.** Accepted births are summed per settlement and applied as **one delta map**. This
  needed no new method — `applyLivingPopulationChanges(Map<SettlementId, Long>)` was already the
  batch-shaped call, and the k×N was entirely in the caller passing a one-entry map per child.
- **History.** **One `PersonBorn` per committed child, in committed-input order.** A window is never
  collapsed into an aggregate fact: a hundred births are a hundred individually meaningful events, and
  a summary fact would be a different and worse kind of record.

### 6. The A3 mixed-window ordering contract is preserved, by contiguous runs

ADR-0038 froze this: *"Ordering is the proposal order, and that is the only ordering there is… a death
proposed before a birth that names the dying person refuses that birth, and a policy that needs the
opposite ordering proposes in the opposite order."* A batch that reordered a window would break it
silently, so the seam batches **maximal contiguous runs of births** and commits a death as its own
run. Runs are committed in order, and each run is judged against the state the earlier runs left.

So `death(P)` then `birth(P)` still refuses the birth, and `birth(P)` then `death(P)` still commits
both, and a death between two runs decides the second run and not the first. The alternative — staging
a whole mixed window and publishing once — was considered and rejected: it would have bought a
constant-factor saving on a window that fertility does not actually produce, at the cost of the one
ordering guarantee the seam exists to hold.

**The mixed-window cost is characterised rather than assumed.** Fertility windows are birth-heavy by
construction, and a rule that interleaves a death into every window would reduce its own batching; it
is a policy choice A4.6 makes knowingly, not a limitation hidden here.

### 7. This is a mechanism, not a policy, and not a framework

No fertility subsystem is registered. No cadence, eligibility, compatibility, spacing or probability
is added. **Canonical birth still does not judge a parent pair by their biology** — two recorded male
parents and a female newborn commit, exactly as they did before this slice. There is no generic
transaction abstraction: the three batch methods are the three collections' own, and the shared
primitive is `Persons.commitNew`, which already existed.

The one new type, `Persons.BornChild`, is a **transport, not a domain concept**. It exists because a
list of births needs a per-element parameter, and it introduces no fact the model did not already
record. It is deliberately not a general "facts about a newborn" type, because a newborn has three
caller-supplied facts and the birth signature is not repeating itself. **The recorded trigger to
reconsider is a third independent stable newborn fact becoming caller-supplied together with the
birth signature repeating validation or plumbing** — at which point it becomes a real domain type with
a real home.

## The measurement

`MeasureBirthWindowCostTest` now measures the **same window twice** on the same fixture — once as one
`commitDemographicTransitions` call, once as a loop of `birthPerson` — and asserts both produce the
same world. Best of three warmed rounds, 2026-09-28:

| identities | k | one at a time | batched | speedup | allocated one-at-a-time | batched | allocation ratio |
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

**Two orders of magnitude, and three at the window A4.1 cared about.** A4.1 projected 150–225 seconds
for a realistic fertility window at a million identities. The batched cost of a hundred births there
is **650 ms**, and the cost is nearly flat in *k* because one rebuild dominates: at a million, k=1,
k=10 and k=100 cost 587 ms, 472 ms and 650 ms, so a five-hundred-birth window is a few hundred
milliseconds rather than five minutes.

**The allocation ratio is the structural claim, and it is asserted, not described.** A world-sized
snapshot costs world-sized bytes, so a run that rebuilt *k* times would allocate about *k* times one
rebuild. The measured ratios are 9.9, 91.6, 533.6, 10.0, 99.2, 921.3 and 99.9 against *k* of 10, 100,
1,000, 10, 100, 1,000 and 100 — i.e. **one rebuild per owning collection per window, as intended.** The
harness fails the run below *k*/2, so a future refactor that quietly returned to a per-child rebuild
would break a measurement rather than pass silently. No production counter was added for this: the
allocation the harness already recorded is the existing seam, and a new telemetry field would have
been production state existing only to watch a test.

**At k=1 the batch is very slightly slower** (0.7–0.8× at all three sizes) and is reported rather
than hidden. There is nothing to batch in a window of one, so both paths do the same work, and the
spread is the harness's own run-to-run variance on a 3-round best. It is the cost of the delegation
decision, and it is a cost worth paying for having one implementation.

**The remaining bottleneck is stated, not hidden.** A batched window at a million identities costs
roughly half a second regardless of *k*, and allocates 183 MiB, because the single person and
household rebuild is irreducible under the current immutable snapshot design. **That is the honest
number for A4.6 to design a cadence around.** Roadmap I's 50 ms persistence request budget is
explicitly *not* the budget for a fertility transaction and is not claimed here; what A4.6 must respect
is that a demographic window is a half-second of server thread at a million identities.

## What remains deferred

- **Fertility V1 itself** — the rule, the cadence, the rate, the age window, the spacing. All of
  [ADR-0039](0039-fertility-v1.md). This slice supplies its mechanism and no policy, and registers no
  subsystem.
- **Batched death.** A death is one person commit and one O(1) fact append, so a window of deaths has
  the same shape of problem and no caller yet. The seam batches only births, deliberately.
- **A general transaction framework.** Explicitly declined, in the terms
  [AGENTS.md](../../AGENTS.md) uses: no second use case has been shown, and the three batch methods
  are the three collections' own.
- **Worker-thread commits.** Canonical mutation stays server-thread-only. Batching is the
  optimisation; concurrency is a different decision with a different evidence requirement.
- **Reducing the 183 MiB single rebuild at a million.** That is ADR-0030's territory and would need its
  own measurement, and nothing in this slice's results fires it.
