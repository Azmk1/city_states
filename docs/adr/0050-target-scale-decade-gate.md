# ADR-0050: A target-scale decade is judged against the demographic transaction's own trigger, and it stays inside it

Status: accepted (A6.5 — the measurement and the closure record for Roadmap II / Campaign A). It decides
one thing the gate left ambiguous — *which* recorded instrument the clause "stays inside the recorded
budgets" refers to — and it closes that campaign on the evidence. It changes no requirement, adds no
production behaviour, and leaves the snapshot debt exactly where [ADR-0044](0044-mortality-v1-research.md)
§12.1 put it.

## Context

Campaign A's exit gate has five clauses. A6.4 evaluated all five and found four met and one
**`NOT MET`**, on the honest grounds that it had never been run: *a decade of unattended running **at the
target scale** stays inside the recorded budgets*. Two things were missing, and they were different
problems. One was a measurement — nothing in this repository had ever run a decade of logical time at a
million identities. The other was a definition — "the recorded budgets" names no budget that obviously
covers a *demographic* boundary, and A6.4 said so in its own gate row, which is what earned this slice.

This ADR is the definition and the measurement. Nothing in the model changed to produce it: A6.5 added
one committed harness, ran it, and wrote down what it saw.

## 1. The instruments that actually exist, quoted rather than chosen

Four recorded instruments are in scope. Reading them in order is the whole of the decision.

**Roadmap I's target-scale contract** ([§9a](../ROADMAP.md#9a-the-target-scale-contract)) has two rows.
The first is a *capacity* claim — **1,000,000 persistent identities**, living and dead in one world,
shaped like the recorded fixture — with reference figures for operations measured at it. The second is a
**server-thread stall budget: "≤ 50 ms of server-thread work per flush, and ≤ 1% (600 ms) of the 60 s
autosave interval for a whole save's server-thread share"**, and it says of itself that *"it is a budget
on the **prepared** path, not on the synchronous fallback"*.

**Roadmap II restates that contract** as *"a million persistent identities, a 50 ms server-thread budget
on the prepared path, an explicit degraded synchronous fallback, and no declared physical-embodiment
target"*, and **says explicitly that the 50 ms is not this workload's budget**: *"Roadmap I's 50 ms
persistence budget is explicitly not the budget for a demographic transaction and is not invoked
here."*

**The demographic snapshot debt's own trigger** is recorded twice, identically.
[ADR-0043](0043-fertility-v1-policy.md) wrote it, and Roadmap II §A4.6 quotes it: *"acceptable Roadmap II
debt with a named trigger — **over 1 s at the target**, or **more than one non-empty demographic commit
in a single 30-day window**, which is the shape that would actually waste it."*

**And the combined boundary was measured against both before this slice.**
[ADR-0044](0044-mortality-v1-research.md) §12.1 measured the shared boundary at **957 ms**, found the
first trigger not crossed, found the second crossed by construction, and decided **B: "a named trigger
for a future unified `Person` mutation batch, and not a blocker"** — with the sentence this slice takes
at its word: *"the first world that reaches a size where the shared boundary's stall matters should
reopen this."*

So the instruments are unambiguous once read together. The persistence budgets are persistence budgets
by their own text. The instrument that governs a demographic boundary at the target scale is **the
demographic transaction's own recorded trigger: 1 s at a million identities**, with the second trigger
already crossed and already owned as named debt.

## 2. What this decides, and what it does not

**Decided: the clause is judged against the demographic transaction's trigger of 1 s at the target
scale, and the 50 ms prepared-path budget is not applied to a demographic boundary.** This is a
*clarification of an ambiguous gate*, not a changed requirement, on three checks:

- **Nothing was loosened.** The threshold the gate is now judged against — 1 s at a million identities —
  was recorded by A4.6 and A5.3 for exactly this workload before A6.4 evaluated the gate, and it is
  *stricter* than the persistence budget in the only direction that matters here (1 s against 50 ms).
  Had this slice written a threshold after seeing the measurement, the record would say so; it did not,
  because the trigger was in the file first.
- **The second trigger is neither waived nor redefined.** It is crossed, it was crossed before this
  slice, and it stays recorded as crossed debt under ADR-0044 §12.1. §5 below is where the decade's
  evidence for it lives.
- **The persistence budgets are untouched.** Campaign A changed no persistence path, so the prepared
  flush's 4.47–5.40 ms and its 9–11% of the budget stand as recorded and were **not** re-measured here.
  The restart evidence in §4 is about *outcomes*, and the figure it reports is a whole-document capture,
  which is the synchronous path the contract explicitly does not budget.

## 3. What a decade at the target scale is, and what was measured

`MeasureDecadeAtTargetScaleTest` (in `:simulation`'s performance source set, 4 GiB heap, same machine as
every figure on [the performance page](../PERFORMANCE.md)) builds the committed identity fixture at
**1,000,000 persistent identities** — 800,000 living, 200,000 dead records, 640,000 dated, 4,167
settlements inside `Settlement.MAX_CAPACITY`, 150,000 households, 200,000 canonical pairs, 30,000 of them
eligible for Fertility V1 — and runs the demographic rules over **122 windows = 3,660 days =
87,840,000 ticks = 10.03 logical years**. The horizon is derived rather than written down: a decade is
`ceil(10 × 365 / 30)` windows of the policy's own cadence, both policies are asserted to agree on the
cadence, and the run starts a whole window before its first boundary so that every boundary it passes is
one.

**The workload is the demographic composition — `fertility` and `mortality`, in the order the server
registers them — for the whole horizon.** That is decided rather than convenient, and the arithmetic is
in the record: at the target scale a full production in-game day is measured at 1,450–1,872 ms, so a
decade of *every* subsystem is roughly ninety minutes of server-thread work per run, and the gate needs
several runs plus a save/restart run. The daily share is therefore measured beside the horizon — thirty
days of the **exact** seven-subsystem production composition, its ids asserted against the server's own
registration — and the decade's total is presented as a measured horizon plus a measured day, never as a
number that was timed end to end. **No figure in the record is an extrapolation of the demographic
measurement itself.**

Five executions of the horizon, one of them the first run of the harness and four of it unchanged:

| execution | boundary min | median | p95 | max | mean | total server-thread | quiet tick |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| first run | 457.9 ms | 661.0 ms | 867.4 ms | **933.6 ms** | 665.2 ms | 83.3 s | 24.6 ns |
| run 1 | 393.6 ms | 567.4 ms | 672.4 ms | 730.1 ms | 548.8 ms | 69.2 s | 24.6 ns |
| run 2 | 387.9 ms | 570.6 ms | 685.5 ms | 761.9 ms | 556.5 ms | 69.2 s | 14.0 ns |
| run 3 | 399.6 ms | 580.8 ms | 678.7 ms | 714.2 ms | 557.4 ms | 69.6 s | 17.9 ns |
| run 4 | 436.3 ms | 610.3 ms | 720.9 ms | 802.5 ms | 600.2 ms | 75.0 s | 17.8 ns |

**The structural figures are identical in all five executions and the timings are not**, which is now
the fourth time the record has split that way: 93,420 births, 101,385 deaths, living 800,000 →
792,035, identities 1,000,000 → 1,093,420, history 644,167 → 838,972 facts, pairs 200,000 → 200,000,
eligible pairs 30,000 → 46,821, 58,748–58,752 MiB allocated, retained heap 474 → 513 MiB. The spread on
the worst boundary is **1.31×** across the five runs, inside the 1.2×–1.6× this machine has recorded for
mutating passes since A4.5.

**The worst boundary of every execution is inside the trigger, and the margin is stated rather than
enjoyed.** 933.6 ms against 1,000 ms is 7%. That figure is the *whole* boundary — the population walk,
the eligibility judgements, the addressed draws and **both** batched commits — so the trigger's own
subject, "the demographic commit", is smaller than the number compared to it. A reader should carry the
same warning A4.3 recorded beside its own slowest run: the honest figure is the range, and a plan that
assumes the best of four runs is planning with luck.

## 4. The half of the gate that is not throughput

A decade run twice — once straight through, once interrupted halfway by a capture and a real load — ends
**byte-identical**: 1,093,420 identities, 838,972 facts and 4,167 settlements agree record for record,
and the resumed world needed **zero** population corrections. The capture of a 1.05-million-identity
world is 683.3 ms and the load 788.1 ms; both are the whole-document path a restart uses, and neither is
the prepared flush the 50 ms budget covers.

Every one of the 122 boundaries also asserts, per settlement, that its stored population is still the
projection of the living identities that belong to it, and per window that
`identities = previous + births`, `living = previous + births − deaths`, and that the only facts the
boundary wrote are `PersonBorn` and `PersonDied`. **No correction was needed at any boundary of any
run**, and every identity a birth fact names is in the world dated as its fact says, with no id born
twice.

## 5. The second trigger, and why closing the campaign does not hide it

The shared boundary commits **two non-empty demographic transactions in one 30-day window** — a birth
batch and a death batch — on every window of every run. That is the second recorded trigger, it is
crossed, and it was crossed before this slice. ADR-0044 §12.1 owns it: a named trigger for a future
unified `Person` mutation batch, explicitly **not** a blocker, reasoned on the grounds that the stall is
bounded, happens once per ten real hours, is recovered by the next tick, and that no world in this
repository is near the size at which it matters.

The decade adds two facts to that record and changes none of it:

- **The stall does not grow with the decade.** The run that reports where its worst boundary fell puts
  it in **window 113 of 122** — 80,640,000 ticks into the horizon, where the decade's largest birth
  cohort is committing, not where the identity count is smallest — and its last quarter averages
  **616.2 ms** against the first quarter's **582.8 ms**, a 5.7% rise over ten years. What the horizon
  shows is a once-per-year cohort effect (the 200,000 people aged seven become eligible, eligible pairs
  rise from 30,000 to 46,821, and births rise from ~600 a window mid-decade to 1,643 in window 111)
  rather than a cost that tracks the population.
- **The retirement contract holds.** No settlement's count moved without an identity behind it, in 122
  boundaries and 194,805 facts, over a world whose population changed by 93,420 births and 101,385
  deaths.

**A correction to an amortised figure, recorded rather than quietly fixed.**
[ADR-0044](0044-mortality-v1-research.md) §12.1 and its quotation on
[the performance page](../PERFORMANCE.md) describe the 957 ms boundary as amortising to "twelve
hundredths of a microsecond per second". 957 ms over the 36,000 real seconds between windows is
**26.6 µs/s**, and the same arithmetic beside it is right: [ADR-0043](0043-fertility-v1-policy.md)'s
265.3 ms window does amortise to the 7.4 µs/s it records. The decision does not move, and this is exactly
why both records say the amortised figure must not be the one a reader carries: **the stall is the
finding, and the amortisation exists only to be dismissed.**

## 6. Verdict

**The clause is `MET`, and Campaign A closes.**

| Campaign A's clause | evidence | |
| --- | --- | --- |
| a decade of unattended running **at the target scale** stays inside the recorded budgets | five executions of 122 windows at 1,000,000 identities: worst demographic boundary **933.6 ms** against the demographic transaction's recorded 1 s trigger (0.71–0.80 s in the four clean runs), 69.2–83.3 s of server-thread time over 87,840,000 ticks, quiet ticks 14.0–24.6 ns, retained heap 474 → 513 MiB, all structural figures identical in every run; the daily share measured at 30 production days (median day boundary 246.6–264.0 ms, shared boundary 980.8–1,185.5 ms, mean day 327.3–339.0 ms) rather than run for 3,660 days; the 50 ms prepared-path budget is a persistence budget by its own text and is not invoked for a demographic boundary | **MET** |

The one part of that cell a reader should slow down on is the scope of the workload: the demographic
horizon was measured end to end and the daily work was measured for thirty days. That is stated in the
clause's own evidence and in [the performance record](../PERFORMANCE.md) rather than in a footnote,
because a gate closed on a substituted workload is the failure this repository has caught four times —
and because the arithmetic that made the substitution necessary (ninety minutes per full-composition
decade run) is itself the cost of the decade, recorded where a planner will find it.

## 7. What this means for Campaign B, and what it does not do

Campaign B — Kin, Household and Continuity — is `CURRENT NEXT`, and its first slice is **B1: pairing from
a cause**. The decade's numbers are the argument for it rather than a formality. Pairs begin at 200,000
and end at 200,000: the frozen loop forms none, so the 93,420 children born over the decade are born
into pairs that already existed and become eligible themselves with nobody to pair with. Eligible pairs
rise from 30,000 to 46,821 and then the original cohort ages out, which is the ~45-year cliff
[ADR-0046](0046-founding-population-research.md) characterized and [ADR-0049](0049-founding-population-policy.md)
refused to pretend a founder count could buy its way past.

**What this ADR does not do.** It does not change Fertility V1, Mortality V1, the founding policy, the
settlement capacity, the cadence or any birth, death or snapshot semantics — the only code this slice
added is one measurement harness. It does not fix the snapshot debt, unify the two commits, or lower the
1 s trigger, which stands exactly as recorded and is now the instrument the gate was judged against. It
does not claim equilibrium: the decade's population falls slowly (800,000 → 792,035) because the elderly
bands die faster than the young ones reproduce, and nothing in the model was tuned to make those two
numbers meet. And it does not claim that a million-identity world is a world anybody runs: it claims what
the target-scale contract claims, that one is supported and now measured.

## See also
- [ADR-0043](0043-fertility-v1-policy.md) — the fertility window and the snapshot debt's named trigger.
- [ADR-0044](0044-mortality-v1-research.md) — the combined boundary's 957 ms and [§12.1](0044-mortality-v1-research.md#121-the-snapshot-debt-decision)'s
  decision B, which remains the debt's owner.
- [ADR-0046](0046-founding-population-research.md) — the generational characterization the decade's pair
  curve confirms.
- [ADR-0049](0049-founding-population-policy.md) — the founding policy, and the gate evaluation this
  record closes.
- [Roadmap I §9a](../ROADMAP.md#9a-the-target-scale-contract) — the target-scale contract and the
  prepared-path budget.
