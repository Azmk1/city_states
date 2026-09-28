# ADR-0045: A death is one rule, and a window of them is one rebuild of the people

Date: 2026-09-28
Status: accepted (implemented by A5.2 — the batched death mechanism; **no mortality policy is
implemented and no mortality subsystem is registered**)

## Context

[ADR-0044](0044-mortality-v1-research.md) measured the mechanism a mortality rule would have to call
and found it unfit for the job. `recordLogicalDeath` reaches `Persons.replace`, which copies the
person index and rebuilds the creation-ordered list in full, so a window of *k* deaths performs *k*
rebuilds of an *n*-person structure. At a million identities that is a flat **~190 ms per death**:
a hundred deaths is a nineteen-second stall on the server thread and a thousand is over three
minutes. Candidate discovery is 23–50 ms for the same population, so the read half of a mortality
window was never the problem — the commit was, and no cadence change helps, because a rarer window
has an identical stall.

That measurement is the whole reason this slice exists, and it is worth being precise about what it
does **not** assume: Campaign A has not established demographic equilibrium, and this record does not
argue that deaths will match births. The trigger is simpler and survives any population shape —
**a hundred deaths in one window at the capacity target is a nineteen-second stall today.**

## The decision

### 1. There is one death rule, and a single death is a batch of one

`commitDeathBatch(List<DemographicTransition.Death>)` is the rule. `recordLogicalDeath(PersonId)` is
that method with a list of one, so the two are **entry shapes into one validation and one commit**
rather than two implementations that could drift — the same law ADR-0042 established for birth, and
the reason it is repeated here rather than assumed.

The single-death method keeps its exact contract, because callers depend on it and no caller should be
forced to understand outcomes to ask for one death: `true` for a newly recorded death, `false` for
somebody already dead, and an `IllegalArgumentException` for somebody who is not there. A batch
reports all three as refusals, so the one-element path restores the distinction from the batch's own
reason — and the *reason*, not a flag, is what keeps the two shapes from drifting apart.

**A batch allocates no identity.** Death creates no person, so there is no id to hand out, no gap to
leave, and a refused death consumes nothing at all. The contiguity question a birth batch has to
answer does not arise here, and asserting that no id is allocated is cheaper than asserting a
consequence of it.

### 2. A batch is judged against the pre-batch world **and** the deaths already taken in it

This is the one place a death batch is not the birth batch's twin, and the difference is the bug
class batching newly creates.

A birth's validity can never depend on an earlier accepted birth, so a birth run is judged against a
single pre-batch world. **A death's validity absolutely can**: a person killed earlier in the same
run is already dead by the time their second proposal is judged. Judging every proposal against
liveness as it was *before the call* would accept the same person twice, write two `PersonDied` facts
for one human, and decrement the settlement twice.

So the batch keeps a staged set of accepted ids, and a repeat is refused with the same message a
repeat across separate calls receives. `Death(10), Death(10), Death(11)` therefore answers
**Committed, Refused, Committed** with a net `-2` and two facts — exactly what three separate single
deaths would have produced. The set is local to one call; nothing about it is persisted, and a person
whose second proposal falls in a *different* run is caught by the first run having actually reached
the world.

### 3. The refusal vocabulary is exactly the one that already existed

Domain invalidity stays a `DemographicOutcome.Refused` carrying the transaction's own message, and
**the exception-catching scope does not widen**. An unknown person is refused; an already-dead person
is refused; a `IllegalStateException` from the population contract — a count that would go below zero
— still propagates rather than being converted into a refusal that looks like a policy disagreement.
A batch that swallowed invariant failures would hide exactly the divergence ADR-0035 exists to make
impossible.

### 4. Publication is staged, and this closes a hole the single-death path had

Three phases: **judge** every proposal (no mutation), **build** the dead records, the per-settlement
deltas and the facts, then **publish** once.

The reason the history guard is consulted *before* the first mutation is a real defect this slice
fixed rather than a precaution. `WorldHistory.record` refuses a fact dated before its newest entry, and
it does so by **throwing** — so the old single-death path, which marked the person dead and decremented
the settlement *before* calling `record`, could leave a world containing a dead person and no fact for
them. The guard is now asked once for the whole run, exactly as the birth batch does, and a run it
blocks is refused as a whole.

**Why publication cannot fail halfway.** After the guard, what remains is: `Persons.recordDeathsBatch`,
which resolves and checks every id and builds every record before replacing either snapshot, so it is
snapshot replacement; `applyLivingPopulationChanges`, whose settlements and non-negative result were
pre-checked; and `history().record` of facts dated at the current tick — the one value the guard has
already cleared. There is no transaction manager here and none is needed: the proof is that each
remaining step is either non-refusing or pre-validated, not that some framework would roll back.

### 5. One rebuild of the people, however many die

`Persons.recordDeathsBatch` is a narrow, death-shaped primitive — not a generic record-replacement
framework. It resolves each id, refuses a repeated id as a structural guard, requires each to name a
living person, builds every dead record, and only then copies the index and rebuilds the ordered list
**once**. The dead records go into the new index *before* the ordered list is rebuilt from it, because
a world where `byId` holds a corpse while `ordered` holds a living person is the split-brain the
method exists to make impossible — and that exact bug was written and caught during this slice's own
implementation, which is why the order is now a comment rather than an accident.

**No identity is allocated, no order changes, and an unrelated person is not rewritten** — the loop
replaces the dying records and carries every other record across by reference.

### 6. Settlements move once each; households, spouses and kinship are not touched at all

Accepted deaths are grouped by settlement into a `SettlementId -> -count` map and applied through the
existing `applyLivingPopulationChanges`, so each affected settlement is updated **once** however many
of its people died, and a settlement nobody died in does not move. Afterwards `population` equals the
authoritative living identities — which the tests assert directly rather than inferring from a
reconciliation report.

**Zero household writes.** A dead person keeps their place in `Household.members`, because that
collection is a historical affiliation rather than a roster, and the one place a household is counted
asks `HouseholdConsumptionSubsystem.livingMembers` rather than trusting the roster. **Zero spouse and
parent mutation**: the canonical link is kinship of the same kind as a parent edge, and a mortality
rule that cleared it would destroy a fact about a person. Widowhood, dissolution and remarriage are
Campaign B's and Campaign C's subjects, and this slice leaves all three alone.

### 7. One `PersonDied` per accepted death, in accepted-input order

A hundred people who died are a hundred facts and never a summary of them. Each accepted proposal
appends exactly one fact carrying the retained dead record, appended in the order the proposals were
accepted, so a reader of history sees the same sequence the window decided. `WorldHistory` was already
an O(1) append and is unmodified.

**No cause and no killer**, per ADR-0044: `PersonDied` still has exactly two components, a time and a
person, and a test asserts the component count so a future slice cannot quietly add a third.

### 8. The A3 seam batches contiguous Death runs, and does not reorder anything

`commitDemographicTransitions` now takes a **maximal contiguous run of deaths** exactly as it takes a
maximal contiguous run of births. A transition of the other type splits the run. **The window is not
partitioned by type**, and this is the part that must not be optimised away: proposal order is frozen
A3 semantics, and a birth proposed after a death must be judged against the state that death left
behind, which means it cannot be hoisted into a batch with the births before the death.

- `Birth(parent), Death(parent)` → the birth commits first, then the death. The child is born.
- `Death(parent), Birth(parent)` → the death commits first, so the birth **refuses** for a dead parent.
- `Death(a), Death(b), Birth, Death(c)` → the two deaths batch, the birth forms its own run judged
  against the state they left, and the last death starts a new run.

A5.3 will register mortality *after* fertility on the shared 30-day boundary, so the common case is a
birth run followed by a death run. **This record encodes no subsystem policy**: the batch does not
know or care which rule proposed what.

## What it costs

Measured 2026-09-28 on the committed identity-scale fixture, 80% of identities living, production
path. **These tables are one run of three**, and the spread of the two figures that matter is set out
underneath them rather than averaged away.

**Before — one death at a time:**

| identities | 1 | 10 | 100 | 1,000 |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 2.4 ms | 26.9 ms | 177 ms | 2,029 ms |
| 100,000 | 20.8 ms | 270 ms | 2,950 ms | 22,113 ms |
| 1,000,000 | 153 ms | 2,453 ms | **23,718 ms** | ≈237 s (derived) |

**After — one batch per window:**

| identities | 1 | 10 | 100 | 500 | 1,000 |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 10,000 | 1.0 ms | 1.0 ms | 0.8 ms | — | 2.9 ms |
| 100,000 | 29.1 ms | 15.3 ms | 23.8 ms | — | 23.9 ms |
| 1,000,000 | 168 ms | 143 ms | **174 ms** | **368 ms** | **213 ms** |

**The structural result is that cost stopped tracking the identity count.** At a million identities the
batched window is 143–368 ms for 1 to 1,000 deaths — one rebuild, so the figure barely moves — where
the old path grew linearly with a constant of ~190 ms. Concretely at the capacity target:

- **100 deaths: 23,718 ms → 174 ms**, and a nineteen-second stall becomes a one-fifth-of-a-second one.
- **1,000 deaths: ≈237 s → 213 ms.** This row is now *measured* rather than derived, which it could
  not be before.
- Per-death cost falls from ~190 ms to **0.21 ms** at k = 1,000.

**The headline ratio is a range, and the range is recorded rather than hidden.** The harness was run
three times on the same shared Windows host and the two figures above moved with the machine:

| 1M identities | run 1 | run 2 | run 3 |
| --- | ---: | ---: | ---: |
| one at a time, 100 deaths | 23,718 ms | 31,357 ms | 29,536 ms |
| batched, 100 deaths | 174 ms | 563 ms | 235 ms |
| speedup | 136× | 56× | 126× |

So the honest claim is **roughly 60–140× at a hundred deaths**, not one ratio. What is invariant across
all three runs — and the only thing this record actually rests on — is the *shape*: a batched window
costs one rebuild whatever *k* is, and the one-at-a-time path costs *k* of them. That is why no
conclusion here, and none in ADR-0044, is drawn from a single number.

**The shape is therefore checked with an instrument the host cannot move.** The same harness asserts an
**allocation ratio**, the same check ADR-0042's birth harness uses: a hundred deaths at a hundred
thousand identities, measured on the thread that ran them. Measured here, **1,234.75 MiB one at a time
against 12.40 MiB in one batch — a ratio of 99.6**, against an assertion of `>= k/2`. That is a
hundred rebuilds of a hundred-thousand-person index against exactly one, and **a refactor back to
per-death `replace` cannot pass a ratio of 100 against a threshold of 50 on any machine at all.** The
timing tables move between runs; this number does not, which is exactly why the slice rests on it.

**The k = 1 regression, reported honestly.** A single death through the batch measured 168 ms at a
million identities against 153 ms for the old single path in the run above — a ~10% difference. The
other two runs did not agree even on that ordering (420 ms against 481 ms, then 545 ms against
260 ms), which is the clearest evidence in this record that **a single-window figure on a shared host
is not a property of the mechanism**. Both paths are one rebuild of the people and neither can be
made cheaper without duplicating the death rule, so nothing was tuned for the one-death case: a faster
one-death path is not worth a second implementation of a terminal transition. The allocation ratio
above is the check that does not move; the timings are not, and no conclusion rests on them.

**What remains the bottleneck is unchanged and is not addressed here.** The per-window rebuild still
copies the whole people index once, which is why a single death at a million identities is still
~150 ms rather than instant. The batch removes the *k*; it does not remove the rebuild. Reopening the
snapshot representation remains the named future trigger from ADR-0043, with the same two conditions,
and this record does not authorise touching it.

**The cost envelope A5.3 may calibrate inside**, at a million identities and per 30-day window:
candidate discovery 23–50 ms, plus a batched commit of 143 ms for ten deaths, 174 ms for a hundred,
368 ms for five hundred and 213 ms for a thousand — all from run 1, and the two further runs put the
same window between 174 and 563 ms. Every one of those is a single measured rebuild, and none of them
is a per-death cost — so a mortality policy is now bounded by *how often* the world kills people in
one window rather than by how expensive each death is.

## What this slice deliberately does not do

- **No mortality policy, no subsystem, no autonomous death.** Nothing here can end a person without an
  operator command or a rule that does not yet exist.
- **No cause of death, no hazard, no age band.** ADR-0044's constants are research, and this slice
  adds none of them to production.
- **No household, spouse or parent mutation**, and no cleanup of a corpse's affiliations.
- **No schema change.** A death was already fully representable; the batch changes how it is
  committed, not what is stored.
- **No change to the projection-fenced `recordPersonDeath`**, which is the other death authority and
  answers a physical notification rather than a logical decision.
- **No threading, no worker-thread mutation, no transaction manager.** The commit is server-thread and
  single-threaded, as every mutation in this model is.

## Consequences

- **A mortality policy is now affordable at the capacity target**, which is the precondition A5.1 set
  and could not satisfy. A5.3 can calibrate a hazard without first asking whether a window of deaths
  would stop the server.
- **The A3 ordering contract survived being made faster**, and the two rules' interaction is now
  covered by tests rather than by the argument in ADR-0044 — including the case batching made newly
  dangerous, a person proposed for death twice in one window.
- **A latent partial-publication hole in the single-death path is closed.** A world that recorded a
  death it could not write a fact for is no longer reachable, and the fix is asserted by a test rather
  than left to a comment.

## See also

- [ADR-0018](0018-logical-death.md) — the logical death contract this preserves.
- [ADR-0035](0035-demographic-authority.md) — the population invariant a batched death must hold.
- [ADR-0038](0038-demographic-seam.md) — propose-and-commit and the proposal-order semantics.
- [ADR-0042](0042-batched-canonical-birth.md) — the birth batch whose shape this mirrors.
- [ADR-0044](0044-mortality-v1-research.md) — the research that measured the problem and set the
  policy shapes A5.3 will use.
